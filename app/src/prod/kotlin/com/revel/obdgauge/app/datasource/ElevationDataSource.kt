package com.revel.obdgauge.app.datasource

import com.revel.obdgauge.app.gauge.ELEVATION_PID_ID
import com.revel.obdgauge.app.settings.SettingsRepository
import com.revel.obdgauge.app.speed.DayElevationAccumulator
import com.revel.obdgauge.app.speed.DayElevationState
import com.revel.obdgauge.app.speed.ElevationCompute
import com.revel.obdgauge.app.speed.ElevationSeries
import com.revel.obdgauge.app.speed.ElevationSmoother
import com.revel.obdgauge.app.speed.GeoidSource
import com.revel.obdgauge.app.speed.GpsSpeedSample
import com.revel.obdgauge.app.speed.SpeedSource
import com.revel.obdgauge.app.speed.dayElevationResetNeeded
import com.revel.obdgauge.model.LinkState
import com.revel.obdgauge.model.PidDefinition
import com.revel.obdgauge.model.Reading
import com.revel.obdgauge.model.VehicleDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * OBD-93's elevation seam: the **outermost** prod decorator (wrapping [InstantMpgDataSource]),
 * injecting an [ELEVATION_PID_ID] feet reading computed from the phone's GPS altitude
 * ([SpeedSource.samples]) — OBD has no elevation PID.
 *
 * ## MSL correction (OBD-95)
 * The altitude is converted from WGS84 ellipsoidal to mean sea level (`H = h − N`) using [geoid],
 * the bundled EGM96 model (`GeoidAssetSource` in prod). `null` [geoid], a fix without lat/lon, or a
 * failed lookup falls back to N = 0 — the raw ellipsoidal value, never a blank tile.
 *
 * ## Why outermost
 * The injected value is already in feet and has no OBD-side unit to convert, so it must sit
 * ABOVE [DisplayUnitDataSource] (which would otherwise see an unknown id — harmless, but
 * outermost makes "not re-touched" structural rather than incidental). Elevation is
 * `UnitKind.OTHER` pass-through there anyway.
 *
 * ## Guards — emit ABSENCE, never a fabricated number
 * No GPS sample, a fix with no altitude, a non-finite conversion, or a GPS feed that has stopped
 * producing new fixes ([isFresh] — the backgrounded-with-Maps-in-front case, where the last sample
 * would otherwise be re-stamped "now" forever) → no [ELEVATION_PID_ID] key; the tile shows `—`.
 * Everything else passes through untouched, and [start]/[stop]/[connection] are pass-throughs.
 * Combining with [SpeedSource.samples] (not just the delegate) means elevation still updates with
 * the OBD link down.
 *
 * ## Smoothing and the day sparkline
 * [smoother] averages ~2.5 s of altitude; the SMOOTHED value also feeds [DayElevationAccumulator],
 * whose [ElevationSeries] is persisted through [settingsRepository] on every change (a bucket
 * closing, or a reset) and read back by `DashboardViewModel` for the tile — the seed/persist/reset
 * wiring mirrors [InstantMpgDataSource]'s OBD-90 day-average MPG (see its KDoc for the
 * `daySeeded` gate and the two complementary reset triggers).
 */
class ElevationDataSource(
    private val delegate: VehicleDataSource,
    private val speedSource: SpeedSource,
    private val clock: Clock,
    private val settingsRepository: SettingsRepository,
    private val scope: CoroutineScope,
    private val geoid: GeoidSource? = null,
) : VehicleDataSource {
    private val smoother = ElevationSmoother()

    @Volatile
    private var dayState = DayElevationState()

    @Volatile
    private var daySeeded = false

    @Volatile
    private var lastFixTimeMillis = 0L

    @Volatile
    private var lastFixSeenAt: Instant? = null

    init {
        seedDayState()
    }

    override val readings: StateFlow<Map<String, Reading>> =
        combine(delegate.readings, speedSource.samples, ::withElevation)
            .stateIn(scope, SharingStarted.Eagerly, withElevation(delegate.readings.value, speedSource.samples.value))

    override val connection: StateFlow<LinkState> get() = delegate.connection

    override fun start(pids: List<PidDefinition>) = delegate.start(pids)

    override fun stop() = delegate.stop()

    private fun withElevation(
        readings: Map<String, Reading>,
        sample: GpsSpeedSample?,
    ): Map<String, Reading> {
        val now = clock.instant()
        val raw = ElevationCompute.compute(sample?.takeIf { isFresh(it, now) }, now, geoid)
        val smoothed = smoother.accept(raw, now)
        trackDay(smoothed, now)
        return if (smoothed == null) readings else readings + (ELEVATION_PID_ID to smoothed)
    }

    /**
     * A sample is fresh while a NEW fix ([GpsSpeedSample.fixTimeMillis] changed) was last seen
     * within [GPS_FRESH_WINDOW] of [now] — measured on the injected [clock], so a device-vs-GPS
     * clock skew can never blank the tile.
     */
    private fun isFresh(
        sample: GpsSpeedSample,
        now: Instant,
    ): Boolean {
        val seenAt = lastFixSeenAt
        if (seenAt == null || sample.fixTimeMillis != lastFixTimeMillis) {
            lastFixTimeMillis = sample.fixTimeMillis
            lastFixSeenAt = now
            return true
        }
        return Duration.between(seenAt, now) <= GPS_FRESH_WINDOW
    }

    /**
     * Seeds [dayState] from persisted settings ONCE (the process-restart half of the long-park
     * reset, off `dayElevationLastActivityMillis`); [daySeeded] gates [trackDay] until then so an
     * empty not-yet-seeded state can never be persisted over the real one. A reset also clears the
     * PERSISTED series right away, so the tile can't flash yesterday's line before the first bucket.
     */
    private fun seedDayState() {
        scope.launch {
            val settings = settingsRepository.settings.first()
            val nowMillis = clock.millis()
            if (dayElevationResetNeeded(nowMillis, settings.dayElevationLastActivityMillis)) {
                dayState = DayElevationState()
                settingsRepository.update { it.copy(dayElevationSeries = ElevationSeries()) }
            } else {
                dayState = DayElevationState(series = settings.dayElevationSeries)
            }
            daySeeded = true
        }
    }

    private fun trackDay(
        smoothed: Reading?,
        now: Instant,
    ) {
        if (!daySeeded) return
        val previous = dayState
        val next = DayElevationAccumulator.accept(previous, smoothed, now)
        dayState = next
        // Reference inequality, same as InstantMpgDataSource.withDayAvgMpg: the accumulator hands
        // back the SAME series instance unless a bucket closed or the day reset.
        if (next.series === previous.series) return
        val nowMillis = now.toEpochMilli()
        scope.launch {
            settingsRepository.update {
                it.copy(dayElevationSeries = next.series, dayElevationLastActivityMillis = nowMillis)
            }
        }
    }

    private companion object {
        /** A GPS feed that produced no new fix for this long is treated as gone (fixes arrive at ~1 Hz). */
        val GPS_FRESH_WINDOW: Duration = Duration.ofSeconds(5)
    }
}
