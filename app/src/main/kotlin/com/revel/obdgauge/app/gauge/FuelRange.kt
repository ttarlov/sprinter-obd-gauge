package com.revel.obdgauge.app.gauge

import com.revel.obdgauge.model.Reading
import kotlin.math.roundToInt

// OBD-96 Part B: distance-to-empty. Pure (no Compose/Android) so the maths and its ABSENCE guards
// unit-test as plain JUnit, the same split GaugeFormatting.kt/FaceExpression.kt use.

/**
 * The seeded tank capacity (US gallons) behind [estimateRangeMiles]. ~24.5 gal is the
 * commonly-cited NCV3 Sprinter figure — a TO-CONFIRM default, NOT a verified spec: the user sets the
 * real usable capacity in Settings (`AppSettings.tankCapacityGallons`), exactly like the
 * maintenance-interval seeds. Tank capacity is not available over OBD, hence a user setting.
 */
const val DEFAULT_TANK_CAPACITY_GALLONS: Double = 24.5

private const val PERCENT_FULL = 100.0

/**
 * Estimated miles of range: `(fuelPercent / 100) × tankCapacityGallons × avgMpg`. Returns `null`
 * — ABSENCE, never a fabricated number — when any input is missing, non-finite, or can't produce a
 * meaningful estimate (non-positive capacity or MPG: zero/negative average economy is "no data
 * yet", not "zero range"). [fuelPercent] is clamped to 0–100 (a hair over 100 from `A × 100 / 255`
 * rounding must not inflate the estimate); an empty tank (0 %) is a real, honest 0.
 */
fun estimateRangeMiles(
    fuelPercent: Double?,
    tankCapacityGallons: Double,
    avgMpg: Double?,
): Double? {
    val usable =
        tankCapacityGallons.isFinite() &&
            tankCapacityGallons > 0.0 &&
            fuelPercent?.isFinite() == true &&
            avgMpg?.isFinite() == true &&
            avgMpg > 0.0
    val percent = fuelPercent?.coerceIn(0.0, PERCENT_FULL)
    return if (usable &&
        percent != null &&
        avgMpg != null
    ) {
        percent / PERCENT_FULL * tankCapacityGallons * avgMpg
    } else {
        null
    }
}

/**
 * The fuel tile's secondary readout, e.g. "~180 mi": [estimateRangeMiles] off the live (non-stale)
 * [FUEL_LEVEL_PID_ID] reading and OBD-90's DAY-AVERAGE MPG ([DAY_AVG_MPG_PID_ID] — the stable
 * accumulator, deliberately not the jumpy instant MPG). `null` (no line at all, never "~— mi")
 * when either reading is absent, a stale fuel level is on screen, or the estimate itself is absent.
 * The "~" is the estimate label: tank capacity is a user-supplied figure and economy is a day average.
 */
fun fuelRangeSecondaryText(
    readings: Map<String, Reading>,
    tankCapacityGallons: Double,
): String? {
    val fuel = readings[FUEL_LEVEL_PID_ID]?.takeUnless { it.stale }
    val miles = estimateRangeMiles(fuel?.value, tankCapacityGallons, readings[DAY_AVG_MPG_PID_ID]?.value)
    return miles?.let { "~${it.roundToInt()} mi" }
}
