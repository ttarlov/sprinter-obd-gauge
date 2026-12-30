package com.revel.obdgauge.app.gauge

import com.revel.obdgauge.model.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** OBD-102: pure pace / marginal-time / v^2 fuel-projection math. Plain JVM. */
class PaceometerTest {
    private val eps = 1e-9

    @Test
    fun `pace is 600 over mph`() {
        assertEquals(10.0, paceMinutesPer10Mi(60.0)!!, eps)
        assertEquals(600.0 / 65.0, paceMinutesPer10Mi(65.0)!!, eps)
        assertEquals(8.0, paceMinutesPer10Mi(75.0)!!, eps)
    }

    @Test
    fun `pace is undefined when stopped, negative or non-finite`() {
        assertNull(paceMinutesPer10Mi(0.0))
        assertNull(paceMinutesPer10Mi(-3.0))
        assertNull(paceMinutesPer10Mi(Double.NaN))
    }

    @Test
    fun `time saved going 5 mph faster is positive and shows diminishing returns`() {
        assertEquals(600.0 / 70.0 - 600.0 / 75.0, timeSavedMinutes(70.0)!!, eps)
        assertTrue(timeSavedMinutes(70.0)!! > 0.0)
        assertTrue(timeSavedMinutes(60.0)!! > timeSavedMinutes(70.0)!!)
        assertTrue(timeSavedMinutes(70.0)!! > timeSavedMinutes(80.0)!!)
    }

    @Test
    fun `time saved going 5 mph slower is negative, and undefined at or below a stop`() {
        assertEquals(600.0 / 70.0 - 600.0 / 65.0, timeSavedMinutes(70.0, -PACE_STEP_MPH)!!, eps)
        assertTrue(timeSavedMinutes(70.0, -PACE_STEP_MPH)!! < 0.0)
        assertNull(timeSavedMinutes(5.0, -PACE_STEP_MPH))
        assertNull(timeSavedMinutes(0.0))
    }

    @Test
    fun `mpg projection follows the v-squared law`() {
        assertEquals(20.0, projectedMpg(20.0, 65.0, 65.0)!!, eps)
        assertEquals(20.0 * (65.0 / 70.0) * (65.0 / 70.0), projectedMpg(20.0, 65.0, 70.0)!!, eps)
        assertTrue(projectedMpg(20.0, 65.0, 60.0)!! > 20.0)
        assertNull(projectedMpg(0.0, 65.0, 70.0))
        assertNull(projectedMpg(20.0, 65.0, 0.0))
    }

    @Test
    fun `fuel saved going faster is negative - it costs fuel`() {
        val expected = 10.0 / 20.0 - 10.0 / (20.0 * (65.0 / 70.0) * (65.0 / 70.0))
        assertEquals(expected, fuelSavedGallons(20.0, 65.0)!!, eps)
        assertTrue(fuelSavedGallons(20.0, 65.0)!! < 0.0)
        assertTrue(fuelSavedGallons(20.0, 65.0, -PACE_STEP_MPH)!! > 0.0)
        assertNull(fuelSavedGallons(20.0, 0.0))
    }

    @Test
    fun `anchor prefers instant mpg, falls back to day average, else null`() {
        assertEquals(22.0, paceMpgAnchor(22.0, 18.0)!!, eps)
        assertEquals(18.0, paceMpgAnchor(null, 18.0)!!, eps)
        assertEquals(18.0, paceMpgAnchor(0.0, 18.0)!!, eps)
        assertNull(paceMpgAnchor(null, null))
    }

    @Test
    fun `readout at highway speed has all three lines`() {
        val r = paceReadout(70.0, instantMpg = 19.0, dayAvgMpg = null)
        assertEquals(600.0 / 70.0, r.paceMinutes!!, eps)
        assertNotNull(r.timeSavedMinutes)
        assertTrue(r.fuelSavedGallons!! < 0.0)
    }

    @Test
    fun `below 45 mph the fuel line is suppressed but pace and time stay`() {
        val r = paceReadout(40.0, instantMpg = 19.0, dayAvgMpg = 18.0)
        assertNotNull(r.paceMinutes)
        assertNotNull(r.timeSavedMinutes)
        assertNull(r.fuelSavedGallons)
        assertNotNull(paceReadout(PACE_FUEL_MIN_RELIABLE_MPH, 19.0, null).fuelSavedGallons)
    }

    @Test
    fun `null instant mpg falls back to day avg, both null means no fuel line`() {
        val withDayAvg = paceReadout(70.0, null, 18.0)
        assertEquals(fuelSavedGallons(18.0, 70.0), withDayAvg.fuelSavedGallons)
        val none = paceReadout(70.0, null, null)
        assertNull(none.fuelSavedGallons)
        assertNotNull(none.timeSavedMinutes)
    }

    @Test
    fun `stopped gives no readouts at all`() {
        assertEquals(PaceReadout(null, null, null), paceReadout(0.0, 19.0, 18.0))
    }

    @Test
    fun `formatting uses signed deltas from the pace-number point of view`() {
        assertEquals("8.6 min", formatPace(600.0 / 70.0))
        assertEquals("+5 mph → −0.6 min", formatTimeDelta(0.6))
        assertEquals("+5 mph → +0.07 gal", formatFuelDelta(-0.07))
        assertEquals("+5 mph → 0.00 gal", formatFuelDelta(0.0))
    }

    @Test
    fun `tile text from readings - fresh, stale, absent`() {
        val now = Instant.EPOCH

        fun r(
            id: String,
            v: Double,
            stale: Boolean = false,
        ) = Reading(id, v, now, stale)
        val fresh =
            paceTileText(
                mapOf(
                    PACE_PID_ID to r(PACE_PID_ID, 600.0 / 70.0),
                    INSTANT_MPG_PID_ID to r(INSTANT_MPG_PID_ID, 19.0),
                ),
            )
        assertEquals("8.6 min", fresh.value)
        assertNotNull(fresh.timeLine)
        assertNotNull(fresh.fuelLine)
        val stale = paceTileText(mapOf(PACE_PID_ID to r(PACE_PID_ID, 600.0 / 70.0, stale = true)))
        assertEquals("8.6 min", stale.value)
        assertNull(stale.timeLine)
        assertFalse(stale.fuelLine != null)
        assertEquals(PaceTileText(null, null, null), paceTileText(emptyMap()))
    }
}
