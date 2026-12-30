package com.revel.obdgauge.app.gauge

// OBD-73 "dumb mode": pure value→mood mapping, kept Compose-free (like GaugeRenderMath.kt) so it
// unit-tests as plain JUnit. FaceGauge.kt does the drawing off this.

/** A gauge's mood in "dumb mode", best-to-worst (coarsest-to-hottest for a temp; fullest-to-emptiest for fuel). */
enum class FaceExpression {
    HAPPY,
    CONCERNED,
    SAD,
    CRYING,
}

/**
 * Maps [value] to a [FaceExpression] from the gauge's own [thresholds]:
 * - RED zone (≥ danger) → [FaceExpression.CRYING]
 * - AMBER zone (≥ caution, < danger) → [FaceExpression.SAD]
 * - GREEN but within a caution-band's width **below** the yellow line → [FaceExpression.CONCERNED]
 * - GREEN, comfortably below → [FaceExpression.HAPPY]
 *
 * OBD-96: for a [GaugeThresholds.lowerIsWorse] gauge (fuel) every direction above is mirrored —
 * the mood still tracks the BAND, so a full tank is HAPPY, the 25–40 % approach is CONCERNED, the
 * amber 10–25 % band is SAD, and ≤10 % is CRYING (worst mood at the lowest fuel).
 *
 * The "concerned" approach band mirrors the amber band's own width (`redMin − greenMax`), so a
 * gauge with tight caution→danger spacing frets sooner and a loosely-spaced one frets later — no
 * magic constant, and it scales with whatever the user sets the thresholds to. A gauge with no
 * thresholds ([ThresholdZone.NEUTRAL], e.g. boost) is always HAPPY, though FACE isn't offered
 * there anyway (the style picker gates it on having thresholds).
 */
fun faceExpression(
    thresholds: GaugeThresholds,
    value: Double,
): FaceExpression =
    when (thresholds.classify(value)) {
        ThresholdZone.RED -> FaceExpression.CRYING
        ThresholdZone.AMBER -> FaceExpression.SAD
        ThresholdZone.GREEN -> {
            // Worked in "badness" coordinates (see [badnessSign]) so a lowerIsWorse gauge's approach
            // band sits ABOVE its green boundary instead of below it.
            val sign = thresholds.badnessSign()
            val greenMax = thresholds.greenMax
            val concernBand = thresholds.concernBand()
            if (greenMax != null && sign * value >= sign * greenMax - concernBand) {
                FaceExpression.CONCERNED
            } else {
                FaceExpression.HAPPY
            }
        }
        ThresholdZone.NEUTRAL -> FaceExpression.HAPPY
    }

/** `+1` when a higher reading is worse (temperatures), `-1` when a lower one is (OBD-96 fuel). */
private fun GaugeThresholds.badnessSign(): Double = if (lowerIsWorse) -1.0 else 1.0

/**
 * The width of the amber band measured in the bad direction (`redMin − greenMax` ascending,
 * `greenMax − redMin` descending), floored at 0 — also the width of the "concerned" approach band.
 */
private fun GaugeThresholds.concernBand(): Double {
    val g = greenMax
    val r = redMin
    return if (g != null && r != null) (badnessSign() * (r - g)).coerceAtLeast(0.0) else 0.0
}

/**
 * OBD-73: a continuous "heat" `0f..1f` for a temp face — `0` at the top of
 * the happy band (where "concerned" begins), ramping to `1` at the danger line and beyond. Drives
 * the face's flush (yellow → hot red) and how much it sweats, INDEPENDENTLY of the discrete
 * expression, so the face reddens smoothly while the mouth/brows snap at the threshold boundaries.
 * A gauge with no thresholds returns `0` (never reddens — e.g. boost's excitement face stays yellow).
 */
fun faceHeat(
    thresholds: GaugeThresholds,
    value: Double,
): Float {
    val greenMax = thresholds.greenMax
    val redMin = thresholds.redMin
    if (greenMax == null || redMin == null) return 0f
    // "Badness" coordinates: for a lowerIsWorse gauge (fuel) the axis is flipped, so the ramp runs
    // from the top of the happy band DOWN to the red boundary — a full tank stays 0, empty is 1.
    val sign = thresholds.badnessSign()
    val start = sign * greenMax - thresholds.concernBand()
    val end = sign * redMin
    val span = end - start
    val x = sign * value
    return if (span <= 0.0) {
        if (x >= end) 1f else 0f
    } else {
        ((x - start) / span).coerceIn(0.0, 1.0).toFloat()
    }
}
