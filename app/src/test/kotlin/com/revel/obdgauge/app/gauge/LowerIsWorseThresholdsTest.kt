package com.revel.obdgauge.app.gauge

import com.revel.obdgauge.model.PidIds
import com.revel.obdgauge.model.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * OBD-96: the descending / low-is-bad threshold direction (fuel) across classify, the needle's zone
 * spans, the bar-arc segments, the FACE mood, and the editor's step bounds; proof the ascending
 * temperature gauges are untouched; and the pure distance-to-empty maths with its ABSENCE guards.
 */
class LowerIsWorseThresholdsTest {
    private val fuel = ThresholdConfig.seed.getValue(FUEL_LEVEL_PID_ID)
    private val percentScale = GaugeScaleDefaults.forId(FUEL_LEVEL_PID_ID)

    // --- seed + classify ---

    @Test
    fun `fuel seed is green above 25, amber 10 to 25, red at or below 10`() {
        assertTrue(fuel.lowerIsWorse)
        assertEquals(ThresholdZone.GREEN, fuel.classify(100.0))
        assertEquals(ThresholdZone.GREEN, fuel.classify(25.1))
        assertEquals(ThresholdZone.AMBER, fuel.classify(25.0)) // green is exclusive, like the temps
        assertEquals(ThresholdZone.AMBER, fuel.classify(10.1))
        assertEquals(ThresholdZone.RED, fuel.classify(10.0)) // red is inclusive
        assertEquals(ThresholdZone.RED, fuel.classify(0.0))
    }

    @Test
    fun `descending inclusive green flips the 25 boundary to green`() {
        val band = GaugeThresholds(greenMax = 25.0, greenInclusive = true, redMin = 10.0, lowerIsWorse = true)
        assertEquals(ThresholdZone.GREEN, band.classify(25.0))
        assertEquals(ThresholdZone.AMBER, band.classify(10.0)) // red exclusive here
        assertEquals(ThresholdZone.RED, band.classify(9.9))
    }

    @Test
    fun `ascending temperature gauges classify exactly as the pre-OBD-96 rule at every boundary`() {
        // The pre-change classify, copied verbatim as the oracle.
        fun legacy(
            t: GaugeThresholds,
            v: Double,
        ): ThresholdZone {
            val g = t.greenMax
            val r = t.redMin
            val isGreen = g != null && (if (t.greenInclusive) v <= g else v < g)
            val isRed = r != null && (if (t.redInclusive) v >= r else v > r)
            return when {
                g == null && r == null -> ThresholdZone.NEUTRAL
                isGreen -> ThresholdZone.GREEN
                isRed -> ThresholdZone.RED
                else -> ThresholdZone.AMBER
            }
        }
        listOf(PidIds.COOLANT, PidIds.TRANS_TEMP, PidIds.OIL_TEMP, PidIds.BOOST).forEach { id ->
            val t = ThresholdConfig.seed.getValue(id)
            assertFalse(id, t.lowerIsWorse)
            var v = 0.0
            while (v <= 320.0) {
                assertEquals("$id@$v", legacy(t, v), t.classify(v))
                v += 0.5
            }
        }
    }

    // --- needle zone spans + bar-arc segments ---

    @Test
    fun `needle zone spans put RED at the low end and GREEN at the high end for fuel`() {
        val spans = thresholdZoneSpans(percentScale, fuel)
        assertEquals(
            listOf(
                ThresholdZoneSpan(0f, 0.10f, ThresholdZone.RED),
                ThresholdZoneSpan(0.10f, 0.25f, ThresholdZone.AMBER),
                ThresholdZoneSpan(0.25f, 1f, ThresholdZone.GREEN),
            ),
            spans,
        )
    }

    @Test
    fun `ascending zone spans are unchanged - GREEN low, RED high`() {
        val spans =
            thresholdZoneSpans(GaugeScaleDefaults.forId(PidIds.COOLANT), ThresholdConfig.seed.getValue(PidIds.COOLANT))
        assertEquals(ThresholdZone.GREEN, spans.first().zone)
        assertEquals(ThresholdZone.RED, spans.last().zone)
    }

    @Test
    fun `bar-arc segments light red low and green high for fuel`() {
        val total = BAR_ARC_SEGMENTS_DEFAULT
        assertEquals(ThresholdZone.RED, segmentZone(percentScale, fuel, 0, total))
        assertEquals(ThresholdZone.AMBER, segmentZone(percentScale, fuel, 3, total))
        assertEquals(ThresholdZone.GREEN, segmentZone(percentScale, fuel, total - 1, total))
    }

    // --- FACE ---

    @Test
    fun `fuel face goes happy to crying as the tank empties`() {
        assertEquals(FaceExpression.HAPPY, faceExpression(fuel, 100.0))
        assertEquals(FaceExpression.HAPPY, faceExpression(fuel, 41.0))
        assertEquals(FaceExpression.CONCERNED, faceExpression(fuel, 40.0)) // 15-wide approach above 25
        assertEquals(FaceExpression.CONCERNED, faceExpression(fuel, 25.1))
        assertEquals(FaceExpression.SAD, faceExpression(fuel, 18.0))
        assertEquals(FaceExpression.CRYING, faceExpression(fuel, 10.0))
        assertEquals(FaceExpression.CRYING, faceExpression(fuel, 0.0))
    }

    @Test
    fun `fuel face heat is 0 when comfortably full and ramps to 1 at the red boundary`() {
        assertEquals(0f, faceHeat(fuel, 100.0), 0f)
        assertEquals(0f, faceHeat(fuel, 40.0), 0f)
        assertEquals(0.5f, faceHeat(fuel, 25.0), 1e-6f)
        assertEquals(1f, faceHeat(fuel, 10.0), 0f)
        assertEquals(1f, faceHeat(fuel, 0.0), 0f)
    }

    // --- editor ---

    @Test
    fun `step bounds keep a descending band ordered and inside 0 to 100, ascending unchanged`() {
        assertEquals(10.0..100.0, thresholdStepBounds(fuel, ThresholdColor.YELLOW))
        assertEquals(0.0..25.0, thresholdStepBounds(fuel, ThresholdColor.RED))
        val coolant = ThresholdConfig.seed.getValue(PidIds.COOLANT)
        assertEquals(THRESHOLD_MIN..THRESHOLD_MAX, thresholdStepBounds(coolant, ThresholdColor.YELLOW))
        assertEquals(THRESHOLD_MIN..THRESHOLD_MAX, thresholdStepBounds(coolant, ThresholdColor.RED))
    }

    @Test
    fun `only threshold-coded gauges are editor-eligible`() {
        assertTrue(ThresholdConfig.isThresholdCoded(FUEL_LEVEL_PID_ID))
        assertTrue(ThresholdConfig.isThresholdCoded(PidIds.COOLANT))
        assertFalse(ThresholdConfig.isThresholdCoded(PidIds.BOOST))
        assertFalse(ThresholdConfig.isThresholdCoded(ENGINE_LOAD_PID_ID))
    }

    // --- range ---

    @Test
    fun `range is percent times capacity times average mpg`() {
        // 40 % of 25 gal at 18 mpg = 180 mi.
        assertEquals(180.0, estimateRangeMiles(40.0, 25.0, 18.0)!!, 1e-9)
        assertEquals(0.0, estimateRangeMiles(0.0, 25.0, 18.0)!!, 0.0)
        assertEquals(450.0, estimateRangeMiles(100.0, 25.0, 18.0)!!, 1e-9)
        assertEquals(450.0, estimateRangeMiles(100.4, 25.0, 18.0)!!, 1e-9) // rounding overshoot clamps
    }

    @Test
    fun `range is ABSENT for missing, non-finite or non-positive inputs`() {
        assertNull(estimateRangeMiles(null, 25.0, 18.0))
        assertNull(estimateRangeMiles(40.0, 25.0, null))
        assertNull(estimateRangeMiles(Double.NaN, 25.0, 18.0))
        assertNull(estimateRangeMiles(40.0, Double.POSITIVE_INFINITY, 18.0))
        assertNull(estimateRangeMiles(40.0, 25.0, Double.NaN))
        assertNull(estimateRangeMiles(40.0, 0.0, 18.0))
        assertNull(estimateRangeMiles(40.0, 25.0, 0.0))
        assertNull(estimateRangeMiles(40.0, 25.0, -5.0))
    }

    @Test
    fun `range text is estimate-labelled and absent without a fresh fuel level or day-average mpg`() {
        val now = Instant.EPOCH

        fun r(
            id: String,
            v: Double,
            stale: Boolean = false,
        ) = id to Reading(id, v, now, stale)
        val full = mapOf(r(FUEL_LEVEL_PID_ID, 40.0), r(DAY_AVG_MPG_PID_ID, 18.0))
        assertEquals("~180 mi", fuelRangeSecondaryText(full, 25.0))
        assertNull(fuelRangeSecondaryText(mapOf(r(FUEL_LEVEL_PID_ID, 40.0)), 25.0))
        assertNull(fuelRangeSecondaryText(mapOf(r(DAY_AVG_MPG_PID_ID, 18.0)), 25.0))
        assertNull(
            fuelRangeSecondaryText(mapOf(r(FUEL_LEVEL_PID_ID, 40.0, stale = true), r(DAY_AVG_MPG_PID_ID, 18.0)), 25.0),
        )
        assertNull(fuelRangeSecondaryText(mapOf(r(FUEL_LEVEL_PID_ID, 40.0), r(DAY_AVG_MPG_PID_ID, Double.NaN)), 25.0))
    }

    @Test
    fun `the fuel tile carries the range as its secondary line, other tiles do not`() {
        val now = Instant.EPOCH
        val readings =
            mapOf(
                FUEL_LEVEL_PID_ID to Reading(FUEL_LEVEL_PID_ID, 40.0, now, false),
                DAY_AVG_MPG_PID_ID to Reading(DAY_AVG_MPG_PID_ID, 18.0, now, false),
                ENGINE_LOAD_PID_ID to Reading(ENGINE_LOAD_PID_ID, 50.0, now, false),
            )
        val ui = toDashboardUiState(readings, com.revel.obdgauge.model.LinkState.Ready, now, tankCapacityGallons = 25.0)
        assertEquals("~180 mi", ui.tileFor(FUEL_LEVEL_PID_ID)!!.secondaryValueText)
        assertEquals("40%", ui.tileFor(FUEL_LEVEL_PID_ID)!!.valueText)
        assertEquals(ThresholdZone.GREEN, ui.tileFor(FUEL_LEVEL_PID_ID)!!.zone)
        assertNull(ui.tileFor(ENGINE_LOAD_PID_ID)!!.secondaryValueText)
    }
}
