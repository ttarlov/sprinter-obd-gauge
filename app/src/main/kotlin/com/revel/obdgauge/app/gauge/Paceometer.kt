// One small pure function per readout/format step keeps each unit-testable.
@file:Suppress("TooManyFunctions")

package com.revel.obdgauge.app.gauge

import com.revel.obdgauge.model.Reading
import java.util.Locale
import kotlin.math.abs

// OBD-102: the paceometer's pure math. No Compose/Android so the pace, marginal-time and fuel-trade
// numbers (and their ABSENCE guards) unit-test as plain JUnit, the same split FuelRange.kt uses.

/** Minutes to cover 10 miles at 1 mph, i.e. `pace = 600 / mph` (60 mph -> 10.0 min / 10 mi). */
internal const val PACE_MINUTES_PER_MPH_10MI: Double = 600.0

/** The distance the pace and fuel readouts are expressed per, in miles. */
internal const val PACE_DISTANCE_MILES: Double = 10.0

/** The marginal speed step the paceometer evaluates (+5 mph shown; the model takes any signed step). */
const val PACE_STEP_MPH: Double = 5.0

/**
 * Below this speed the `MPG ~ MPG_now x (v_now / v)^2` law doesn't hold (road load is no longer
 * drag-dominated and economy peaks, so the law inverts) -> the fuel projection is flagged unreliable.
 */
const val PACE_FUEL_MIN_RELIABLE_MPH: Double = 45.0

/** Minutes per 10 miles at [speedMph], or `null` when stopped / non-finite / negative (pace is infinite). */
fun paceMinutesPer10Mi(speedMph: Double): Double? =
    if (speedMph.isFinite() && speedMph > 0.0) PACE_MINUTES_PER_MPH_10MI / speedMph else null

/**
 * Minutes SAVED per 10 miles by changing speed from [speedMph] to `speedMph + stepMph`:
 * `600/v - 600/(v+step)`. Positive = saves time (faster), negative = costs time (slower). `null`
 * when either speed is not strictly positive (no divide-by-zero going slower than a stop).
 */
fun timeSavedMinutes(
    speedMph: Double,
    stepMph: Double = PACE_STEP_MPH,
): Double? {
    val now = paceMinutesPer10Mi(speedMph)
    val then = paceMinutesPer10Mi(speedMph + stepMph)
    return if (now != null && then != null) now - then else null
}

/**
 * The drag-dominated highway projection `MPG(v) = MPG_now x (v_now / v)^2`, or `null` for any
 * non-positive / non-finite input.
 */
fun projectedMpg(
    mpgNow: Double,
    speedNowMph: Double,
    speedMph: Double,
): Double? {
    val valid = listOf(mpgNow, speedNowMph, speedMph).all { it.isFinite() && it > 0.0 }
    return if (valid) mpgNow * (speedNowMph / speedMph).let { it * it } else null
}

/**
 * Gallons SAVED per 10 miles by changing speed by [stepMph]: `10/MPG(v) - 10/MPG(v+step)`. Negative
 * = costs fuel (the usual case going faster). `null` when the projection is undefined. Does NOT
 * apply the [PACE_FUEL_MIN_RELIABLE_MPH] gate - that is [paceReadout]'s job.
 */
fun fuelSavedGallons(
    mpgNow: Double,
    speedMph: Double,
    stepMph: Double = PACE_STEP_MPH,
): Double? {
    val here = projectedMpg(mpgNow, speedMph, speedMph)
    val there = projectedMpg(mpgNow, speedMph, speedMph + stepMph)
    return if (here != null && there != null) {
        PACE_DISTANCE_MILES / here - PACE_DISTANCE_MILES / there
    } else {
        null
    }
}

/**
 * The economy anchor: [instantMpg] if usable, else [dayAvgMpg] (instant is null while coasting /
 * fuel-cut), else `null` (no fuel line). "Usable" = finite and > 0.
 */
fun paceMpgAnchor(
    instantMpg: Double?,
    dayAvgMpg: Double?,
): Double? = listOf(instantMpg, dayAvgMpg).firstOrNull { it != null && it.isFinite() && it > 0.0 }

/** The three paceometer readouts; a `null` field means "no line" (never a fabricated number). */
data class PaceReadout(
    val paceMinutes: Double?,
    /** Minutes saved per 10 mi at [PACE_STEP_MPH] faster (positive). */
    val timeSavedMinutes: Double?,
    /** Gallons saved per 10 mi at [PACE_STEP_MPH] faster (negative = costs fuel); null if unreliable/no MPG. */
    val fuelSavedGallons: Double?,
)

/** speed + MPG in -> the three readouts out. Stopped -> all null; < 45 mph or no MPG -> no fuel. */
fun paceReadout(
    speedMph: Double,
    instantMpg: Double?,
    dayAvgMpg: Double?,
    stepMph: Double = PACE_STEP_MPH,
): PaceReadout {
    val pace = paceMinutesPer10Mi(speedMph) ?: return PaceReadout(null, null, null)
    val anchor = paceMpgAnchor(instantMpg, dayAvgMpg)
    val fuel =
        if (anchor != null && speedMph >= PACE_FUEL_MIN_RELIABLE_MPH) {
            fuelSavedGallons(anchor, speedMph, stepMph)
        } else {
            null
        }
    return PaceReadout(pace, timeSavedMinutes(speedMph, stepMph), fuel)
}

private const val MINUS = '−'

private fun signed(
    value: Double,
    decimals: Int,
): String {
    val body = String.format(Locale.US, "%.${decimals}f", abs(value))
    // A value that rounds to zero carries no sign.
    val isZero = body.all { it == '0' || it == '.' }
    return when {
        isZero -> body
        value < 0 -> "$MINUS$body"
        else -> "+$body"
    }
}

private fun stepLabel(stepMph: Double): String = signed(stepMph, 0) + " mph"

/** "8.6 min" - the headline. */
fun formatPace(paceMinutes: Double): String = String.format(Locale.US, "%.1f min", paceMinutes)

/**
 * The mid line, from the driver's view of the pace NUMBER: "+5 mph → −0.6 min" (faster = pace
 * falls). [timeSavedMinutes] is the spec's saved-time (positive = saves), so the shown change is its negation.
 */
fun formatTimeDelta(
    timeSavedMinutes: Double,
    stepMph: Double = PACE_STEP_MPH,
): String = "${stepLabel(stepMph)} → ${signed(-timeSavedMinutes, 1)} min"

/** The fuel line: "+5 mph → +0.07 gal" (positive = burns more per 10 mi). Negation of [fuelSavedGallons]. */
fun formatFuelDelta(
    fuelSavedGallons: Double,
    stepMph: Double = PACE_STEP_MPH,
): String = "${stepLabel(stepMph)} → ${signed(-fuelSavedGallons, 2)} gal"

/**
 * The paceometer tile's text, off the injected [PACE_PID_ID] reading (min / 10 mi, from corrected
 * speed - see `InstantMpgDataSource`) plus the instant / day-avg MPG anchors. Speed is recovered as
 * `600 / pace`. Absent pace -> all `null` (the tile shows `-`); stale pace -> value only.
 */
data class PaceTileText(
    val value: String?,
    val timeLine: String?,
    val fuelLine: String?,
)

fun paceTileText(readings: Map<String, Reading>): PaceTileText {
    val pace = readings[PACE_PID_ID]?.takeIf { it.value > 0.0 && it.value.isFinite() }
    val readout =
        pace?.let {
            paceReadout(
                speedMph = PACE_MINUTES_PER_MPH_10MI / it.value,
                instantMpg = readings[INSTANT_MPG_PID_ID]?.takeUnless { m -> m.stale }?.value,
                dayAvgMpg = readings[DAY_AVG_MPG_PID_ID]?.value,
            )
        }
    // A stale pace still shows its last number (dimmed by the tile) but drops the marginal lines.
    val live = pace?.stale == false
    return PaceTileText(
        value = readout?.paceMinutes?.let(::formatPace),
        timeLine = readout?.timeSavedMinutes?.takeIf { live }?.let { formatTimeDelta(it) },
        fuelLine = readout?.fuelSavedGallons?.takeIf { live }?.let { formatFuelDelta(it) },
    )
}
