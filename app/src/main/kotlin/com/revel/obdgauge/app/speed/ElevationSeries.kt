package com.revel.obdgauge.app.speed

import com.revel.obdgauge.app.gauge.ELEVATION_PID_ID
import com.revel.obdgauge.model.Reading
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt

// OBD-93's pure elevation math: m→ft, the ~2-3 s smoother, and the day-sparkline accumulator.
// Lives in flavor-common `src/main/` (not beside ElevationDataSource in `src/prod/`) purely so it
// is plain-JUnit testable and so AppSettings/SettingsCodec can name [ElevationSeries] — the same
// "pure, `now`-driven, zero coroutine/Clock scaffolding" split InstantMpgDataSource.kt uses.
//
// ### Accuracy
// `Location.getAltitude()` is WGS84 *ellipsoidal* height `h`, which differs from the MSL height on a
// map by the geoid undulation N (about −17 m near Denver, so raw readings sit ~57 ft LOW and go
// negative at the beach). The platform's MSL altitude is API 34+ and the Garmin target is API 23, so
// OBD-95 corrects it here: `H = h − N(lat, lon)` with N from the bundled EGM96 [GeoidModel]. Still a
// GPS estimate (±10-30 ft vertical noise), so the gauge stays `verified = false`.

/** 1 metre = 3.280839895 international feet, exactly (1 / 0.3048). */
const val FEET_PER_METER: Double = 3.280839895

object ElevationCompute {
    /**
     * @return the raw (unsmoothed) MSL elevation [Reading] in feet (`(h − N) × 3.28084`), or `null` —
     *   ABSENCE, never a fabricated sea-level 0 — when there is no GPS [sample], the fix carried no
     *   altitude, or the converted value is not finite. [geoid] supplies N; with no [geoid], no
     *   lat/lon, or a non-finite N the correction falls back to N = 0 (the raw ellipsoidal value).
     */
    fun compute(
        sample: GpsSpeedSample?,
        now: Instant,
        geoid: GeoidSource? = null,
    ): Reading? {
        val feet =
            sample
                ?.altitudeMeters
                ?.let { (it - undulationMeters(sample, geoid)) * FEET_PER_METER }
                ?.takeIf { it.isFinite() }
                ?: return null
        return Reading(id = ELEVATION_PID_ID, value = feet, timestamp = now, stale = false)
    }

    /** N for [sample]'s position, or `0.0` (no correction) whenever it can't be had as a finite number. */
    private fun undulationMeters(
        sample: GpsSpeedSample,
        geoid: GeoidSource?,
    ): Double {
        val lat = sample.latitudeDegrees
        val lon = sample.longitudeDegrees
        if (geoid == null || lat == null || lon == null) return 0.0
        return geoid.undulationMeters(lat, lon)?.takeIf { it.isFinite() } ?: 0.0
    }
}

/**
 * A ~2-3 s time-windowed rolling average over successive [ElevationCompute.compute] outputs —
 * the same shape as `InstantMpgSmoother` (see its KDoc), for GPS altitude's vertical jitter.
 * Every call takes [now] explicitly, so a test drives the window purely by choosing [Instant]s.
 */
class ElevationSmoother(
    private val window: Duration = WINDOW,
) {
    private val samples = ArrayDeque<Pair<Instant, Double>>()

    /** Folds [raw] in (skipped if `null`), evicts anything older than [window], returns the average or `null`. */
    fun accept(
        raw: Reading?,
        now: Instant,
    ): Reading? {
        if (raw != null) {
            if (samples.lastOrNull()?.first == raw.timestamp) samples.removeLast()
            samples.addLast(raw.timestamp to raw.value)
        }
        while (samples.isNotEmpty() && Duration.between(samples.first().first, now) > window) {
            samples.removeFirst()
        }
        if (samples.isEmpty()) return null
        val average = samples.sumOf { it.second } / samples.size
        return Reading(id = ELEVATION_PID_ID, value = average, timestamp = now, stale = false)
    }

    companion object {
        val WINDOW: Duration = Duration.ofMillis(2_500L)
    }
}

private const val DEFAULT_BUCKET_SECONDS = 30
private const val MAX_POINTS = 120
private const val MAX_INTEGRATION_GAP_SECONDS = 15L
private const val DAY_RESET_GAP_HOURS = 6L

/** Cap on [ElevationSeries.feet] — also enforced on decode, so a corrupt string can't balloon the sparkline. */
const val ELEVATION_SERIES_MAX_POINTS: Int = MAX_POINTS

/** The default day-session reset gap — a park at least this long clears the sparkline. */
internal val ELEVATION_DAY_RESET_GAP: Duration = Duration.ofHours(DAY_RESET_GAP_HOURS)

/**
 * The day's downsampled elevation trace: one whole-feet point per [bucketSeconds] of driving,
 * at most [ELEVATION_SERIES_MAX_POINTS] of them. When the cap is hit, [appended] halves the
 * resolution (averages adjacent pairs, doubles [bucketSeconds]) instead of dropping the start of
 * the day — so a full day always fits a tile-width sparkline at a fixed, small encoded size.
 */
data class ElevationSeries(
    val bucketSeconds: Int = DEFAULT_BUCKET_SECONDS,
    val feet: List<Int> = emptyList(),
) {
    fun appended(point: Int): ElevationSeries {
        val next = feet + point
        if (next.size <= MAX_POINTS) return copy(feet = next)
        return ElevationSeries(
            bucketSeconds = bucketSeconds * 2,
            feet = next.chunked(2).map { pair -> pair.average().roundToInt() },
        )
    }

    /** [feet] as the sparkline's `Float` series, with the live [current] reading as the trailing point. */
    fun sparkline(current: Double?): List<Float> = (feet.map { it.toFloat() } + listOfNotNull(current?.toFloat()))
}

/**
 * Running state for [DayElevationAccumulator]: the persisted [series], the in-memory
 * [lastSampleAt] anchor (what the gap ladder compares against), and the still-open bucket.
 */
internal data class DayElevationState(
    val series: ElevationSeries = ElevationSeries(),
    val lastSampleAt: Instant? = null,
    val bucketStart: Instant? = null,
    val bucketSumFeet: Double = 0.0,
    val bucketCount: Int = 0,
) {
    fun startingBucket(
        feet: Double,
        now: Instant,
    ) = copy(lastSampleAt = now, bucketStart = now, bucketSumFeet = feet, bucketCount = 1)
}

/**
 * OBD-93's day sparkline accumulator — the `DayAvgMpgAccumulator` twin, same three-timer ladder:
 * - [feet] absent or stale → [state] UNCHANGED (same reference; the data source's persist check
 *   is reference equality on [DayElevationState.series]).
 * - no prior sample → anchor and open a bucket.
 * - prior sample [ELEVATION_DAY_RESET_GAP] (6 h) or longer ago → **clear to an empty series**
 *   (the long-park reset), then open a bucket at [now].
 * - prior sample longer than [MAX_INTEGRATION_GAP] ago → re-anchor, discarding the partial
 *   bucket (a GPS/app stall must not smear one point across the gap); the series keeps what it has.
 * - otherwise fold into the open bucket; once it spans [ElevationSeries.bucketSeconds], close it
 *   into one appended point.
 */
internal object DayElevationAccumulator {
    val MAX_INTEGRATION_GAP: Duration = Duration.ofSeconds(MAX_INTEGRATION_GAP_SECONDS)

    @Suppress("ReturnCount")
    fun accept(
        state: DayElevationState,
        feet: Reading?,
        now: Instant,
    ): DayElevationState {
        if (feet == null || feet.stale) return state
        val last = state.lastSampleAt ?: return state.startingBucket(feet.value, now)
        val gap = Duration.between(last, now)
        if (gap >= ELEVATION_DAY_RESET_GAP) return DayElevationState().startingBucket(feet.value, now)
        if (gap > MAX_INTEGRATION_GAP) return state.startingBucket(feet.value, now)
        val start = state.bucketStart ?: return state.startingBucket(feet.value, now)
        val folded =
            state.copy(
                lastSampleAt = now,
                bucketSumFeet = state.bucketSumFeet + feet.value,
                bucketCount = state.bucketCount + 1,
            )
        if (Duration.between(start, now).seconds < state.series.bucketSeconds) return folded
        val point = (folded.bucketSumFeet / folded.bucketCount).roundToInt()
        return folded.copy(
            series = state.series.appended(point),
            bucketStart = null,
            bucketSumFeet = 0.0,
            bucketCount = 0,
        )
    }
}

/**
 * Pure reset decision for a process (re)start — `true` once [nowMillis] is at least [gap] past
 * [lastActivityMillis]. `0` (never recorded) never resets: the series is already empty.
 */
internal fun dayElevationResetNeeded(
    nowMillis: Long,
    lastActivityMillis: Long,
    gap: Duration = ELEVATION_DAY_RESET_GAP,
): Boolean = lastActivityMillis != 0L && nowMillis - lastActivityMillis >= gap.toMillis()
