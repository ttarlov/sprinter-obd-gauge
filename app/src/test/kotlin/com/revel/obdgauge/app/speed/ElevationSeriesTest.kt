package com.revel.obdgauge.app.speed

import com.revel.obdgauge.app.gauge.ELEVATION_PID_ID
import com.revel.obdgauge.model.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

private val T0: Instant = Instant.EPOCH

private fun feet(
    value: Double,
    at: Instant = T0,
    stale: Boolean = false,
) = Reading(ELEVATION_PID_ID, value, at, stale)

class ElevationComputeTest {
    @Test
    fun `meters convert to feet`() {
        // 1000 m = 3280.839895 ft; Mt Evans summit-ish 4348 m = 14,264.8 ft.
        val result = ElevationCompute.compute(GpsSpeedSample(0.0, null, altitudeMeters = 1000.0), T0)!!

        assertEquals(ELEVATION_PID_ID, result.id)
        assertEquals(3280.839895, result.value, 1e-6)
        assertEquals(T0, result.timestamp)
    }

    @Test
    fun `below sea level converts to negative feet, not an absence`() {
        assertEquals(
            -282.0,
            ElevationCompute.compute(GpsSpeedSample(0.0, null, altitudeMeters = -85.9), T0)!!.value,
            0.3,
        )
    }

    @Test
    fun `no sample, no altitude, or a non-finite altitude is absence`() {
        assertNull(ElevationCompute.compute(null, T0))
        assertNull(ElevationCompute.compute(GpsSpeedSample(1.0, null), T0))
        assertNull(ElevationCompute.compute(GpsSpeedSample(1.0, null, altitudeMeters = Double.NaN), T0))
        assertNull(ElevationCompute.compute(GpsSpeedSample(1.0, null, altitudeMeters = Double.POSITIVE_INFINITY), T0))
    }
}

class ElevationSmootherTest {
    @Test
    fun `two samples inside the window average`() {
        val smoother = ElevationSmoother()
        smoother.accept(feet(5000.0, T0), T0)
        val t1 = T0.plusMillis(1_000)

        assertEquals(5100.0, smoother.accept(feet(5200.0, t1), t1)!!.value, 1e-9)
    }

    @Test
    fun `a sample older than the window is evicted`() {
        val smoother = ElevationSmoother()
        smoother.accept(feet(0.0, T0), T0)
        val t1 = T0.plusMillis(3_000)

        assertEquals(6000.0, smoother.accept(feet(6000.0, t1), t1)!!.value, 1e-9)
    }

    @Test
    fun `a null sample is skipped and an emptied window is absence`() {
        val smoother = ElevationSmoother()
        smoother.accept(feet(5000.0, T0), T0)

        assertEquals(5000.0, smoother.accept(null, T0.plusMillis(500))!!.value, 1e-9)
        assertNull(smoother.accept(null, T0.plusMillis(3_000)))
    }

    @Test
    fun `a repeat of the same timestamp replaces rather than double-counts`() {
        val smoother = ElevationSmoother()
        smoother.accept(feet(100.0, T0), T0)
        smoother.accept(feet(100.0, T0), T0)
        val t1 = T0.plusMillis(100)

        assertEquals(150.0, smoother.accept(feet(200.0, t1), t1)!!.value, 1e-9)
    }
}

class DayElevationAccumulatorTest {
    private fun at(seconds: Long) = T0.plusSeconds(seconds)

    /** Feeds one 1 Hz sample per second for [seconds], all at [value]. */
    private fun run(
        start: DayElevationState,
        from: Long,
        seconds: Long,
        value: Double,
    ): DayElevationState =
        (from until from + seconds).fold(start) { s, t -> DayElevationAccumulator.accept(s, feet(value, at(t)), at(t)) }

    @Test
    fun `absent or stale input returns the same state reference`() {
        val state = DayElevationState(lastSampleAt = T0)

        assertSame(state, DayElevationAccumulator.accept(state, null, at(1)))
        assertSame(state, DayElevationAccumulator.accept(state, feet(1.0, stale = true), at(1)))
    }

    @Test
    fun `one point is appended per bucket, as the bucket average`() {
        val state = run(DayElevationState(), from = 0, seconds = 31, value = 5000.0)

        assertEquals(listOf(5000), state.series.feet)
    }

    @Test
    fun `an open bucket appends nothing and keeps the series reference`() {
        val before = run(DayElevationState(), from = 0, seconds = 5, value = 5000.0)
        val after = run(before, from = 5, seconds = 5, value = 5000.0)

        assertSame(before.series, after.series)
    }

    @Test
    fun `a gap over MAX_INTEGRATION_GAP re-anchors, drops the partial bucket and keeps the series`() {
        val withPoint = run(DayElevationState(), from = 0, seconds = 31, value = 5000.0)
        val gapAt = 30L + DayElevationAccumulator.MAX_INTEGRATION_GAP.seconds + 5
        val after = DayElevationAccumulator.accept(withPoint, feet(9000.0, at(gapAt)), at(gapAt))

        assertEquals(listOf(5000), after.series.feet)
        assertEquals(at(gapAt), after.lastSampleAt)
        assertEquals(1, after.bucketCount)
    }

    @Test
    fun `a gap of exactly DAY_RESET_GAP clears the series to empty`() {
        val withPoint = run(DayElevationState(), from = 0, seconds = 31, value = 5000.0)
        val later = at(30).plus(ELEVATION_DAY_RESET_GAP)
        val after = DayElevationAccumulator.accept(withPoint, feet(7000.0, later), later)

        assertTrue(after.series.feet.isEmpty())
        assertEquals(later, after.lastSampleAt)
    }

    @Test
    fun `a gap just under DAY_RESET_GAP keeps the series`() {
        val withPoint = run(DayElevationState(), from = 0, seconds = 31, value = 5000.0)
        val later = at(30).plus(ELEVATION_DAY_RESET_GAP).minusSeconds(1)
        val after = DayElevationAccumulator.accept(withPoint, feet(7000.0, later), later)

        assertEquals(listOf(5000), after.series.feet)
    }

    @Test
    fun `the series never exceeds the cap - it halves resolution instead of dropping the start`() {
        val bucket = 30L
        var series = ElevationSeries()
        repeat(ELEVATION_SERIES_MAX_POINTS) { series = series.appended(1000 + it) }
        assertEquals(ELEVATION_SERIES_MAX_POINTS, series.feet.size)
        assertEquals(bucket.toInt(), series.bucketSeconds)

        val decimated = series.appended(9999)

        assertTrue(decimated.feet.size <= ELEVATION_SERIES_MAX_POINTS)
        assertEquals(61, decimated.feet.size)
        assertEquals(60, decimated.bucketSeconds)
        // First pair (1000, 1001) averages to 1000.5 -> 1001; the day's start is still there.
        assertEquals(1001, decimated.feet.first())
        assertEquals(9999, decimated.feet.last())
    }

    @Test
    fun `driving past the cap through the accumulator stays capped`() {
        var state = DayElevationState(series = ElevationSeries(feet = List(ELEVATION_SERIES_MAX_POINTS) { 100 }))
        state = run(state, from = 0, seconds = 31, value = 200.0)

        assertTrue(state.series.feet.size <= ELEVATION_SERIES_MAX_POINTS)
        assertEquals(60, state.series.bucketSeconds)
    }

    @Test
    fun `sparkline appends the live reading as the trailing point`() {
        assertEquals(listOf(1f, 2f, 3.5f), ElevationSeries(feet = listOf(1, 2)).sparkline(3.5))
        assertEquals(listOf(1f, 2f), ElevationSeries(feet = listOf(1, 2)).sparkline(null))
    }
}

class DayElevationResetDecisionTest {
    private val sixHours = Duration.ofHours(6).toMillis()

    @Test
    fun `under 6h keeps, 6h or more resets, never-recorded never resets`() {
        assertEquals(false, dayElevationResetNeeded(10_000 + sixHours - 1, 10_000))
        assertEquals(true, dayElevationResetNeeded(10_000 + sixHours, 10_000))
        assertEquals(false, dayElevationResetNeeded(Long.MAX_VALUE, 0))
    }
}
