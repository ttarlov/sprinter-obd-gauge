package com.revel.obdgauge.app.gauge

import com.revel.obdgauge.app.speed.ElevationSeries
import com.revel.obdgauge.model.LinkState
import com.revel.obdgauge.model.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ElevationSparklineTest {
    @Test
    fun `fractions span 0 to 1 for a real climb`() {
        val f = sparklineFractions(listOf(5000f, 5500f, 6000f))

        assertEquals(listOf(0f, 0.5f, 1f), f)
    }

    @Test
    fun `a flat trace is centred, not stretched to full height`() {
        val f = sparklineFractions(listOf(5000f, 5000f, 5000f))

        assertTrue(f.all { it == 0.5f })
    }

    @Test
    fun `a trace narrower than the minimum span stays proportionally small`() {
        val f = sparklineFractions(listOf(5000f, 5006f))

        assertEquals(0.45f, f[0], 1e-4f)
        assertEquals(0.55f, f[1], 1e-4f)
    }

    @Test
    fun `empty and single-point series are handled`() {
        assertTrue(sparklineFractions(emptyList()).isEmpty())
        assertEquals(listOf(0.5f), sparklineFractions(listOf(1234f)))
    }

    @Test
    fun `the elevation tile formats feet and carries the series plus the live point`() {
        val readings = mapOf(ELEVATION_PID_ID to Reading(ELEVATION_PID_ID, 10_150.4, Instant.EPOCH, stale = false))
        val ui =
            toDashboardUiState(
                readings,
                LinkState.Ready,
                Instant.EPOCH,
                elevationSeries = ElevationSeries(feet = listOf(9000, 9500)),
            )

        val tile = ui.tileFor(ELEVATION_PID_ID)!!

        assertEquals("10,150 ft", tile.valueText)
        assertEquals(listOf(9000f, 9500f, 10_150.4f), tile.sparklineSeries)
    }

    @Test
    fun `no live elevation reading means no sparkline even with a persisted series`() {
        val ui =
            toDashboardUiState(
                emptyMap(),
                LinkState.Ready,
                Instant.EPOCH,
                elevationSeries = ElevationSeries(feet = listOf(9000, 9500)),
            )

        assertNull(ui.tileFor(ELEVATION_PID_ID)!!.sparklineSeries)
    }

    @Test
    fun `other gauges never get a sparkline`() {
        assertNull(toDashboardUiState(emptyMap(), LinkState.Ready, Instant.EPOCH).coolant.sparklineSeries)
    }
}
