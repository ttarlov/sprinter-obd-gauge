package com.revel.obdgauge.app.datasource

import com.revel.obdgauge.app.gauge.DAY_AVG_MPG_PID_ID
import com.revel.obdgauge.app.gauge.INSTANT_MPG_PID_ID
import com.revel.obdgauge.app.gauge.PACE_PID_ID
import com.revel.obdgauge.app.gauge.paceMinutesPer10Mi
import com.revel.obdgauge.app.settings.SettingsRepository
import com.revel.obdgauge.model.LinkState
import com.revel.obdgauge.model.PidDefinition
import com.revel.obdgauge.model.Reading
import com.revel.obdgauge.model.VehicleDataSource
import com.revel.obdgauge.protocol.ProtocolPidIds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * OBD-87's instant-fuel-economy seam: the **outermost** prod decorator, computing
 * `mpg = corrected_speed_mph / (fuelRate_Lph / GALLONS_TO_LITERS)` from two channels that only
 * coexist at this point in the chain.
 *
 * ## Why here, and not `RealVehicleDataSource` (where boost is computed)
 * Boost is computed at the innermost layer because both its inputs (MAP, baro) are absolute
 * pressures in the protocol's own kPa — no unit conversion or GPS correction ever touches them.
 * Speed is different: `:core:protocol` parses it in raw ECU km/h, [DisplayUnitDataSource]
 * re-expresses it in the mph [com.revel.obdgauge.app.gauge.GAUGE_CATALOG] declares, and
 * [SpeedCorrectionDataSource] then multiplies it by the GPS-learned correction factor. The
 * **GPS-corrected mph** value — the only speed worth dividing fuel rate into for a dash-mounted
 * MPG readout — exists nowhere before [SpeedCorrectionDataSource]'s own output. So this class
 * wraps *that*, becoming the new outermost link the `prod` DI chain returns
 * (`DataSourceModule.provideVehicleDataSource`).
 *
 * ## Guards — emit ABSENCE, never a fabricated number (mirrors `ComputedChannels`' discipline)
 * - [speed] or [fuelRate] absent → no raw sample this tick.
 * - `fuelRate.value <= 0` (decel fuel-cut, or engine off) → no raw sample. A fuel-cut instant is
 *   momentary — the smoothing window below is what keeps the tile from blanking every time the
 *   van coasts, by carrying the last valid samples until they age out.
 * - `speed.value == 0` (idle/stopped, fuel still flowing) → MPG **is** 0, a well-defined answer,
 *   not an absence.
 * - A non-finite result (backstop; the guards above should make this unreachable) → no sample.
 *
 * ## Smoothing
 * Raw instant MPG is a mathematically correct but visually useless number — it pins high the
 * instant fuel-cut zeroes the denominator's numerator effect and craters to 0 at every stop —
 * so [smoother] folds each valid raw sample into a short rolling average
 * ([InstantMpgSmoother.WINDOW], ~2-3 s) before it is published. [clock] is the same
 * `Clock.systemDefaultZone()` singleton `DataSourceModule` already threads through
 * `RealVehicleDataSource`/`DashboardViewModel`, sampled once per upstream emission as the
 * window's "now" — deterministic in tests via `Clock.fixed`/an adjustable fake, exactly the
 * seam `WedgeDecision.kt`'s `nowMillis` parameter uses for the same reason.
 *
 * ## Degrades to absence
 * No speed, no fuel rate, or a fuel-cut/absence long enough to empty the window: no `instantMpg`
 * key is injected at all — the tile shows [com.revel.obdgauge.app.gauge.NO_READING_TEXT], the
 * same as boost with no MAF. Every other channel passes through completely untouched.
 * [start]/[stop]/[connection] are pass-throughs, so the frozen `VehicleDataSource` lifecycle
 * contract stays the delegate's.
 *
 * ## OBD-90: day-average MPG, composed alongside the instant smoother
 * The SAME guarded speed/fuelRate pair also feeds [DayAvgMpgAccumulator] — a `total distance /
 * total fuel` running total, the correct day-average math (never a mean of successive instant
 * samples, which would over-weight time spent idling/near a stop). Its result is injected as a
 * SEPARATE [DAY_AVG_MPG_PID_ID] key (absent until the first gallon is integrated), which
 * `DashboardUiState.tileState` reads to fill the MPG tile's secondary "avg NN" line — see
 * [DayAvgMpgAccumulator]'s own KDoc for the integration/guard details and [withDayAvgMpg] for the
 * seed/persist/reset wiring around it. The overnight-park reset itself has TWO complementary
 * triggers, since this class is an app-scoped `@Singleton` that survives engine-off (see
 * `DataSourceModule.provideVehicleDataSource`) — [seedDayState] catches a park that spans a
 * process RESTART (off the persisted `lastDriveActivityMillis`), [DayAvgMpgAccumulator.accept]
 * catches one that happens entirely within one still-alive PROCESS (off its own in-memory
 * [DayAvgMpgState.lastSampleAt]) — see [DayAvgMpgAccumulator.accept]'s KDoc for why the two never
 * double-fire.
 */
class InstantMpgDataSource(
    private val delegate: VehicleDataSource,
    private val clock: Clock,
    private val settingsRepository: SettingsRepository,
    private val scope: CoroutineScope,
) : VehicleDataSource {
    private val smoother = InstantMpgSmoother()

    // OBD-90: @Volatile for cross-thread visibility — mirrors SpeedCalibrator's own
    // `persistedFactor`/`state` fields (same "one seed write, then a single stream of ticks,
    // never truly concurrent, but on a multi-threaded Dispatchers.Default scope" shape). `daySeeded`
    // gates every read of the other three below: it is written LAST in the seed coroutine and
    // checked FIRST in [withDayAvgMpg], which is the standard safe-publication pattern for a
    // volatile guard flag — see [seedDayState]'s KDoc for why the gate exists at all.
    @Volatile
    private var dayState = DayAvgMpgState()

    @Volatile
    private var daySeeded = false

    @Volatile
    private var lastPersistedAtMillis = 0L

    @Volatile
    private var lastPersistedMiles = 0.0

    init {
        seedDayState()
    }

    override val readings: StateFlow<Map<String, Reading>> =
        delegate.readings
            .map(::withInstantMpg)
            .stateIn(scope, SharingStarted.Eagerly, withInstantMpg(delegate.readings.value))

    override val connection: StateFlow<LinkState> get() = delegate.connection

    override fun start(pids: List<PidDefinition>) = delegate.start(pids)

    override fun stop() = delegate.stop()

    private fun withInstantMpg(readings: Map<String, Reading>): Map<String, Reading> {
        val raw = InstantMpgCompute.compute(readings[SPEED_ID], readings[FUEL_RATE_ID])
        val smoothed = smoother.accept(raw, clock.instant())
        val withInstant = if (smoothed == null) readings else readings + (INSTANT_MPG_PID_ID to smoothed)
        return withPace(withDayAvgMpg(withInstant))
    }

    /**
     * OBD-102: injects the paceometer's [PACE_PID_ID] reading (min / 10 mi = `600 / mph`) off the same
     * GPS-corrected speed. Stopped (`speed <= 0`) or absent speed -> no key, the tile shows `—`. The
     * marginal-time and fuel-trade lines are derived from this plus the MPG readings at render time
     * (`paceTileText`), keeping the math pure and out of this stateful class.
     */
    @Suppress("ReturnCount") // absent speed / stopped: two named absence guards, like withDayAvgMpg.
    private fun withPace(readings: Map<String, Reading>): Map<String, Reading> {
        val speed = readings[SPEED_ID] ?: return readings
        val pace = paceMinutesPer10Mi(speed.value) ?: return readings
        return readings + (PACE_PID_ID to Reading(PACE_PID_ID, pace, speed.timestamp, speed.stale))
    }

    /**
     * OBD-90: seeds [dayState] from persisted [com.revel.obdgauge.app.settings.AppSettings] ONCE,
     * applying [dayAvgMpgResetNeeded] against `clock.instant()` "now" at construction time — i.e.
     * app/service (re)start, exactly the issue's "resume" trigger. This is the PROCESS-RESTART
     * half of the overnight-park reset: it is the only place `lastDriveActivityMillis` (the
     * persisted clock a park survives across process death) ever gets read — the complementary
     * IN-PROCESS half lives in [DayAvgMpgAccumulator.accept] itself, for a park that never tears
     * the (app-scoped `@Singleton`) process down at all — see that function's own KDoc, and this
     * class's KDoc for why both exist.
     *
     * Async (a `DataStore` read), so it races the constructor's own EAGER
     * `withInstantMpg(delegate.readings.value)` seed call above — [daySeeded] is what makes that
     * race harmless: until this coroutine finishes, [withDayAvgMpg] does nothing at all (no
     * integration, no persistence, no `dayAvgMpg` reading), so there is no window where a
     * not-yet-seeded zero [dayState] could itself get persisted and clobber the very settings
     * this coroutine is about to read. In practice this completes long before any real
     * speed/fuelRate sample can arrive anyway — that needs an active BLE link, which is always
     * established later — the same timing assumption
     * [com.revel.obdgauge.app.speed.SpeedCalibrator]'s own persisted-factor seed already relies
     * on.
     */
    private fun seedDayState() {
        scope.launch {
            val settings = settingsRepository.settings.first()
            val now = clock.instant()
            dayState =
                if (dayAvgMpgResetNeeded(now.toEpochMilli(), settings.lastDriveActivityMillis)) {
                    DayAvgMpgState()
                } else {
                    DayAvgMpgState(dayMiles = settings.dayMiles, dayGallons = settings.dayGallons)
                }
            lastPersistedAtMillis = now.toEpochMilli()
            lastPersistedMiles = dayState.dayMiles
            daySeeded = true
        }
    }

    // ReturnCount: the "not seeded yet" / "no average yet" guards, same multi-early-return shape
    // (and same suppression) InstantMpgCompute.compute uses above.
    @Suppress("ReturnCount")
    private fun withDayAvgMpg(readings: Map<String, Reading>): Map<String, Reading> {
        if (!daySeeded) return readings
        val now = clock.instant()
        val previous = dayState
        val next = DayAvgMpgAccumulator.accept(previous, readings[SPEED_ID], readings[FUEL_RATE_ID], now)
        dayState = next
        // Reference inequality, not structural: DayAvgMpgAccumulator.accept returns the SAME
        // `previous` instance (not a `.copy()`) on every guard-fail path, so this is exactly
        // "did a valid drive tick just happen" — never true for an absent/stale/fuel-cut tick,
        // which is what keeps a parked-but-app-open session from drifting lastDriveActivityMillis
        // forward on wall-clock time alone.
        if (next !== previous) maybePersist(next, now)
        val avg = next.dayAvgMpg ?: return readings
        val dayAvgReading = Reading(id = DAY_AVG_MPG_PID_ID, value = avg, timestamp = now, stale = false)
        return readings + (DAY_AVG_MPG_PID_ID to dayAvgReading)
    }

    /**
     * OBD-90: throttled persistence — [shouldPersistDayAvgMpg] mirrors OBD-78's wedge-persistence
     * discipline (~30 s / 0.1 mi) so a live drive doesn't hit `DataStore` on every single poll
     * tick. Only ever called from a tick where [next] actually changed (see [withDayAvgMpg]), so
     * [now] IS the latest valid drive-activity timestamp — persisting it is exactly what lets the
     * NEXT app/service start's [seedDayState] tell "still today's drive" from "parked overnight"
     * apart.
     */
    private fun maybePersist(
        next: DayAvgMpgState,
        now: Instant,
    ) {
        val nowMillis = now.toEpochMilli()
        if (!shouldPersistDayAvgMpg(nowMillis, lastPersistedAtMillis, next.dayMiles - lastPersistedMiles)) return
        lastPersistedAtMillis = nowMillis
        lastPersistedMiles = next.dayMiles
        scope.launch {
            settingsRepository.update {
                it.copy(dayMiles = next.dayMiles, dayGallons = next.dayGallons, lastDriveActivityMillis = nowMillis)
            }
        }
    }

    private companion object {
        val SPEED_ID: String = ProtocolPidIds.SPEED
        val FUEL_RATE_ID: String = ProtocolPidIds.FUEL_RATE
    }
}

/**
 * The pure `mpg = speed_mph / (fuelRate_Lph / GALLONS_TO_LITERS)` computation plus its guards —
 * kept as a standalone object (not a private method) so it is unit-testable with zero coroutine
 * or `Clock` scaffolding, the same split `ComputedChannels.boost` uses in `:core:protocol`.
 */
object InstantMpgCompute {
    /** 1 US gallon = 3.785411784 litres, exactly (the legal US definition). */
    const val LITERS_PER_US_GALLON: Double = 3.785411784

    /**
     * @return the raw (unsmoothed) instant-MPG [Reading], or `null` per the guards documented on
     *   [InstantMpgDataSource].
     *
     * The two early returns ARE the safety contract — each degenerate case (absent/fuel-cut
     * inputs, then the non-finite backstop) is its own named, auditable guard that collapses to
     * null before continuing, the same shape `ComputedChannels.manifoldPressureFromAirflow` uses
     * in `:core:protocol` (hence the same `ReturnCount` suppression).
     */
    @Suppress("ReturnCount")
    fun compute(
        speed: Reading?,
        fuelRate: Reading?,
    ): Reading? {
        if (speed == null || fuelRate == null || fuelRate.value <= 0.0) {
            return null
        }
        val timestamp = maxOf(speed.timestamp, fuelRate.timestamp)
        val stale = speed.stale || fuelRate.stale
        val mpg =
            if (speed.value == 0.0) {
                0.0
            } else {
                speed.value / (fuelRate.value / LITERS_PER_US_GALLON)
            }
        if (!mpg.isFinite()) {
            return null
        }
        return Reading(id = INSTANT_MPG_PID_ID, value = mpg, timestamp = timestamp, stale = stale)
    }
}

/**
 * A ~2-3 s time-windowed rolling average over successive [InstantMpgCompute.compute] outputs.
 *
 * Stateful (a small ring of recent samples) but deterministic: every call takes [now] explicitly
 * rather than reading a wall clock itself, so a test drives the window purely by choosing
 * [Instant]s — no coroutine, no real or virtual-time scheduler, exactly like `WedgeInputs`'
 * `nowMillis` parameter in `WedgeDecision.kt`.
 *
 * @param window how far back from [now] a sample is still averaged in; the default is the
 *   midpoint of the issue's "~2-3 s" spec.
 */
class InstantMpgSmoother(
    private val window: Duration = WINDOW,
) {
    private val samples = ArrayDeque<Sample>()

    /**
     * Folds [raw] into the window (skipped if `null` — a fuel-cut/absence tick does not reset
     * the average, it just contributes nothing new) and evicts anything older than [window]
     * relative to [now], then returns the average of what remains, or `null` if nothing is left
     * in-window — the "no valid samples" absence case.
     *
     * A repeat call with the exact same [raw] timestamp (the `stateIn` seed value replaying the
     * upstream flow's current value into the collector on subscribe — see
     * [InstantMpgDataSource.readings]) replaces rather than double-counts that sample, so the
     * window's sample count reflects distinct upstream ticks, not how many times this function
     * happened to be invoked for the same one.
     */
    fun accept(
        raw: Reading?,
        now: Instant,
    ): Reading? {
        if (raw != null) {
            if (samples.lastOrNull()?.timestamp == raw.timestamp) {
                samples.removeLast()
            }
            samples.addLast(Sample(raw.timestamp, raw.value, raw.stale))
        }
        while (samples.isNotEmpty() && Duration.between(samples.first().timestamp, now) > window) {
            samples.removeFirst()
        }
        if (samples.isEmpty()) {
            return null
        }
        val average = samples.sumOf { it.value } / samples.size
        val stale = samples.any { it.stale }
        return Reading(id = INSTANT_MPG_PID_ID, value = average, timestamp = now, stale = stale)
    }

    private data class Sample(
        val timestamp: Instant,
        val value: Double,
        val stale: Boolean,
    )

    companion object {
        val WINDOW: Duration = Duration.ofMillis(WINDOW_MILLIS)
        private const val WINDOW_MILLIS = 2_500L
    }
}

/**
 * OBD-90's day-average MPG running totals: `dayMiles`/`dayGallons` since the last reset, plus
 * [lastSampleAt] — the anchor [DayAvgMpgAccumulator.accept] integrates the NEXT tick's `dt`
 * against, and (persisted as [com.revel.obdgauge.app.settings.AppSettings.lastDriveActivityMillis])
 * what [dayAvgMpgResetNeeded] compares the NEXT app/service start's `now` against.
 */
internal data class DayAvgMpgState(
    val dayMiles: Double = 0.0,
    val dayGallons: Double = 0.0,
    val lastSampleAt: Instant? = null,
) {
    /** `dayMiles / dayGallons`, or `null` before any fuel has been integrated ([dayGallons] `<= 0`). */
    val dayAvgMpg: Double? get() = if (dayGallons <= 0.0) null else dayMiles / dayGallons
}

/**
 * OBD-90's `total distance / total fuel` accumulator — the CORRECT day-average MPG math, not a
 * mean of successive [InstantMpgCompute] samples (which would over-weight the many ticks spent
 * near a stop, where instant MPG craters toward zero independent of how little fuel that actually
 * burned). A sibling to [InstantMpgSmoother] (same "pure, `now`-driven, zero coroutine/Clock
 * scaffolding" split [com.revel.obdgauge.protocol.ComputedChannels] uses for boost), composed by
 * [InstantMpgDataSource] alongside it rather than folded into it.
 */
internal object DayAvgMpgAccumulator {
    /**
     * A tick more than this far past [DayAvgMpgState.lastSampleAt] (but under [DAY_RESET_GAP])
     * re-anchors the clock WITHOUT integrating any distance for the gap — a BLE stall/reconnect
     * (or the app simply having been backgrounded with the link alive but no fresh samples) must
     * never integrate a chunk of phantom distance at whatever speed the reconnect tick happens to
     * read, over however long the gap actually was. Comfortably larger than any real poll cadence
     * (`PollRate`'s slowest is 1 s) but far smaller than [DAY_RESET_GAP] — a genuinely long park
     * zeroes the day instead (see [accept]'s own KDoc on the two-threshold ladder).
     */
    val MAX_INTEGRATION_GAP: Duration = Duration.ofSeconds(MAX_INTEGRATION_GAP_SECONDS)

    private const val MAX_INTEGRATION_GAP_SECONDS = 15L
    private const val MILLIS_PER_HOUR = 3_600_000.0

    /**
     * Folds one tick into [state]. Guards mirror [InstantMpgCompute.compute]'s own exactly — this
     * accumulator sees the same two raw channels, before smoothing, so it must agree with the
     * instant computation about what counts as a valid sample:
     * - [speed]/[fuelRate] absent, either stale, or `fuelRate.value <= 0.0` (fuel-cut/engine off)
     *   → returns [state] UNCHANGED (same reference — see [InstantMpgDataSource.withDayAvgMpg]'s
     *   own KDoc on why that reference equality is load-bearing, not incidental).
     * - No prior sample ([DayAvgMpgState.lastSampleAt] `null`, the very first valid tick this
     *   accumulator has ever seen) → anchors [DayAvgMpgState.lastSampleAt] to [now] without
     *   adding any distance/fuel — there is no trustworthy `dt` to integrate over yet.
     * - A prior sample [DAY_RESET_GAP] (6 h) or longer ago → **zeroes the day**: returns a fresh
     *   [DayAvgMpgState] anchored at [now], discarding [state]'s old totals. This is the
     *   IN-PROCESS twin of [dayAvgMpgResetNeeded]'s construction-time check
     *   ([InstantMpgDataSource.seedDayState]) — `InstantMpgDataSource` is an app-scoped
     *   `@Singleton` that is NOT torn down on engine-off, so an overnight (or longer) park can
     *   happen entirely within one process's lifetime, never touching `seedDayState` at all. Both
     *   checks share the one [DAY_RESET_GAP] threshold but read different clocks — this one the
     *   in-memory [DayAvgMpgState.lastSampleAt], `seedDayState`'s the persisted
     *   `lastDriveActivityMillis` — and never double-fire: right after EITHER resets, the next
     *   tick always lands on the "no prior sample" branch above first ([DayAvgMpgState.lastSampleAt]
     *   is `null` post-construction-reset, freshly non-`null` post-in-process-reset — either way
     *   the FOLLOWING tick's gap is small), so this branch cannot re-trigger back to back.
     * - A prior sample longer than [MAX_INTEGRATION_GAP] ago but under [DAY_RESET_GAP] →
     *   re-anchors [DayAvgMpgState.lastSampleAt] to [now] without adding any distance/fuel — see
     *   [MAX_INTEGRATION_GAP]'s own KDoc.
     * - Otherwise: `dayMiles += speed.value * dtHours`, `dayGallons += (fuelRate.value /
     *   [InstantMpgCompute.LITERS_PER_US_GALLON]) * dtHours`, where `dtHours` is the elapsed time
     *   since [DayAvgMpgState.lastSampleAt] in hours.
     *
     * `@Suppress`ed for `ReturnCount`/`ComplexCondition`: a handful of named guards in a row is
     * the same shape (and the same suppression) [InstantMpgCompute.compute] above uses for its
     * own absence guards.
     */
    @Suppress("ReturnCount", "ComplexCondition")
    fun accept(
        state: DayAvgMpgState,
        speed: Reading?,
        fuelRate: Reading?,
        now: Instant,
    ): DayAvgMpgState {
        if (speed == null || fuelRate == null || speed.stale || fuelRate.stale || fuelRate.value <= 0.0) {
            return state
        }
        val last = state.lastSampleAt ?: return state.copy(lastSampleAt = now)
        val gapSinceLast = Duration.between(last, now)
        if (gapSinceLast >= DAY_RESET_GAP) {
            return DayAvgMpgState(lastSampleAt = now)
        }
        if (gapSinceLast > MAX_INTEGRATION_GAP) {
            return state.copy(lastSampleAt = now)
        }
        val dtHours = gapSinceLast.toMillis() / MILLIS_PER_HOUR
        if (dtHours <= 0.0) {
            return state
        }
        return state.copy(
            dayMiles = state.dayMiles + speed.value * dtHours,
            dayGallons = state.dayGallons + (fuelRate.value / InstantMpgCompute.LITERS_PER_US_GALLON) * dtHours,
            lastSampleAt = now,
        )
    }
}

private const val DAY_RESET_GAP_HOURS = 6L

/** The default day-session reset gap — a park at least this long resets [DayAvgMpgState]. */
internal val DAY_RESET_GAP: Duration = Duration.ofHours(DAY_RESET_GAP_HOURS)

/**
 * OBD-90's pure reset decision: `true` once [nowMillis] is at least [gap] past
 * [lastDriveActivityMillis] — a park long enough to call the day over. Gap-since-last-drive
 * ONLY — no calendar logic — so a drive that happens to cross midnight with a short gap keeps
 * accumulating as one day session, while a park that never leaves a single calendar day still
 * resets once it runs [gap] or longer. `0` (never driven — [com.revel.obdgauge.app.settings.AppSettings]'s
 * own fresh-install default) never resets: the totals it would be resetting are already zero.
 */
internal fun dayAvgMpgResetNeeded(
    nowMillis: Long,
    lastDriveActivityMillis: Long,
    gap: Duration = DAY_RESET_GAP,
): Boolean = lastDriveActivityMillis != 0L && nowMillis - lastDriveActivityMillis >= gap.toMillis()

private const val PERSIST_INTERVAL_SECONDS = 30L

/** How often/how far [InstantMpgDataSource] writes [DayAvgMpgState] to `DataStore`. */
internal val PERSIST_INTERVAL: Duration = Duration.ofSeconds(PERSIST_INTERVAL_SECONDS)
internal const val PERSIST_MILES_THRESHOLD = 0.1

/**
 * OBD-90's persist-throttle decision — mirrors OBD-78's wedge-persistence discipline (a pure,
 * time/threshold-driven "should I write now" check) so a live drive doesn't hit `DataStore` on
 * every single poll tick. `true` when either [interval] has elapsed since the last write or the
 * day total has moved at least [milesThreshold] miles since then — whichever condition is hit
 * first triggers a write, so a fast highway drive persists on distance and a slow-idle/stop-and-go
 * session still persists periodically on time.
 */
internal fun shouldPersistDayAvgMpg(
    nowMillis: Long,
    lastPersistedAtMillis: Long,
    milesSinceLastPersist: Double,
    interval: Duration = PERSIST_INTERVAL,
    milesThreshold: Double = PERSIST_MILES_THRESHOLD,
): Boolean = nowMillis - lastPersistedAtMillis >= interval.toMillis() || milesSinceLastPersist >= milesThreshold
