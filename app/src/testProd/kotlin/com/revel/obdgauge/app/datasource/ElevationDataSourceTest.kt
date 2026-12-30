package com.revel.obdgauge.app.datasource

import com.revel.obdgauge.app.gauge.ELEVATION_PID_ID
import com.revel.obdgauge.app.settings.AppSettings
import com.revel.obdgauge.app.settings.SettingsRepository
import com.revel.obdgauge.app.speed.ElevationSeries
import com.revel.obdgauge.app.speed.GeoidSource
import com.revel.obdgauge.app.speed.GpsSpeedSample
import com.revel.obdgauge.app.speed.SpeedSource
import com.revel.obdgauge.model.LinkState
import com.revel.obdgauge.model.MeasurementUnit
import com.revel.obdgauge.model.PidDefinition
import com.revel.obdgauge.model.PidIds
import com.revel.obdgauge.model.Reading
import com.revel.obdgauge.model.VehicleDataSource
import com.revel.obdgauge.protocol.PidCatalog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class ElevationDataSourceTest {
    private val clock = ElevClock(Instant.EPOCH)

    @Test
    fun `the local elevation id has no protocol counterpart - it is computed here, not on the wire`() {
        assertNull(PidCatalog.byId(ELEVATION_PID_ID))
    }

    @Test
    fun `a GPS altitude sample appears as a smoothed feet reading and other channels pass through`() =
        runTest(UnconfinedTestDispatcher()) {
            val coolant = Reading(PidIds.COOLANT, 201.2, Instant.EPOCH, stale = false)
            val gps = ElevSpeedSource(sample(1000.0, fix = 1))
            val source = ElevationDataSource(ElevFakeSource(coolant), gps, clock, ElevFakeSettings(), backgroundScope)
            advanceUntilIdle()

            val elevation = source.readings.value.getValue(ELEVATION_PID_ID)

            assertEquals(3280.839895, elevation.value, 1e-6)
            assertEquals(coolant, source.readings.value.getValue(PidIds.COOLANT))
        }

    @Test
    fun `a fix with lat lon is corrected to MSL feet by the geoid, and without lat lon falls back to raw`() =
        runTest(UnconfinedTestDispatcher()) {
            val geoid = GeoidSource { _, _ -> -17.0 }
            val gps = ElevSpeedSource(positioned(1592.0, fix = 1))
            val source = ElevationDataSource(ElevFakeSource(), gps, clock, ElevFakeSettings(), backgroundScope, geoid)
            advanceUntilIdle()

            assertEquals(
                1609.0 * 3.280839895,
                source.readings.value
                    .getValue(ELEVATION_PID_ID)
                    .value,
                1e-6,
            )

            // A new fix with no position: same pipeline, N = 0, so the smoothed value moves toward the raw one.
            clock.advance(Duration.ofSeconds(10))
            gps.set(sample(1592.0, fix = 2))
            advanceUntilIdle()

            assertEquals(
                1592.0 * 3.280839895,
                source.readings.value
                    .getValue(ELEVATION_PID_ID)
                    .value,
                1e-6,
            )
        }

    @Test
    fun `a geoid that cannot answer falls back to the raw ellipsoidal reading`() =
        runTest(UnconfinedTestDispatcher()) {
            val gps = ElevSpeedSource(positioned(1000.0, fix = 1))
            val source =
                ElevationDataSource(
                    ElevFakeSource(),
                    gps,
                    clock,
                    ElevFakeSettings(),
                    backgroundScope,
                    GeoidSource {
                        _,
                        _,
                        ->
                        null
                    },
                )
            advanceUntilIdle()

            assertEquals(
                3280.839895,
                source.readings.value
                    .getValue(ELEVATION_PID_ID)
                    .value,
                1e-6,
            )
        }

    @Test
    fun `elevation is not unit-converted by DisplayUnitDataSource and its declared unit is FEET`() {
        assertEquals(MeasurementUnit.FEET, com.revel.obdgauge.app.gauge.ELEVATION_PID_DEFINITION.unit)
        // The decorator sits ABOVE DisplayUnitDataSource, so the injected value is exactly m->ft.
        runTest(UnconfinedTestDispatcher()) {
            val display = DisplayUnitDataSource(ElevFakeSource(), backgroundScope)
            val source =
                ElevationDataSource(
                    display,
                    ElevSpeedSource(sample(2000.0, fix = 1)),
                    clock,
                    ElevFakeSettings(),
                    backgroundScope,
                )
            advanceUntilIdle()

            assertEquals(
                6561.67979,
                source.readings.value
                    .getValue(ELEVATION_PID_ID)
                    .value,
                1e-4,
            )
        }
    }

    @Test
    fun `no GPS sample, no altitude, or a non-finite altitude is absence`() =
        runTest(UnconfinedTestDispatcher()) {
            val gps = ElevSpeedSource(null)
            val source = ElevationDataSource(ElevFakeSource(), gps, clock, ElevFakeSettings(), backgroundScope)
            advanceUntilIdle()
            assertNull(source.readings.value[ELEVATION_PID_ID])

            gps.set(GpsSpeedSample(1.0, null, altitudeMeters = null, fixTimeMillis = 1))
            assertNull(source.readings.value[ELEVATION_PID_ID])

            clock.advance(Duration.ofSeconds(10))
            gps.set(sample(Double.NaN, fix = 2))
            assertNull(source.readings.value[ELEVATION_PID_ID])
        }

    @Test
    fun `a GPS feed that stops producing fixes goes absent instead of being re-stamped live forever`() =
        runTest(UnconfinedTestDispatcher()) {
            val upstream = ElevFakeSource()
            val source =
                ElevationDataSource(
                    upstream,
                    ElevSpeedSource(sample(1000.0, fix = 1)),
                    clock,
                    ElevFakeSettings(),
                    backgroundScope,
                )
            advanceUntilIdle()
            assertTrue(source.readings.value.containsKey(ELEVATION_PID_ID))

            clock.advance(Duration.ofSeconds(10))
            upstream.push(Reading(PidIds.COOLANT, 1.0, clock.instant(), stale = false))

            assertNull(source.readings.value[ELEVATION_PID_ID])
        }

    @Test
    fun `the day series is persisted when a bucket closes, and cleared when seeded after a 6h park`() =
        runTest(UnconfinedTestDispatcher()) {
            val settings = ElevFakeSettings()
            val gps = ElevSpeedSource(sample(1000.0, fix = 0))
            val upstream = ElevFakeSource()
            val source = ElevationDataSource(upstream, gps, clock, settings, backgroundScope)
            advanceUntilIdle()
            repeat(32) { i ->
                clock.advance(Duration.ofSeconds(1))
                gps.set(sample(1000.0, fix = i + 1L))
            }

            assertEquals(listOf(3281), settings.current.dayElevationSeries.feet)
            assertTrue(settings.current.dayElevationLastActivityMillis > 0)
            assertTrue(source.readings.value.containsKey(ELEVATION_PID_ID))

            val parked =
                ElevFakeSettings(
                    AppSettings(
                        dayElevationSeries = ElevationSeries(feet = listOf(1, 2, 3)),
                        dayElevationLastActivityMillis = 1L,
                    ),
                )
            val later = ElevClock(Instant.ofEpochMilli(1L).plus(Duration.ofHours(7)))
            ElevationDataSource(ElevFakeSource(), ElevSpeedSource(null), later, parked, backgroundScope)
            advanceUntilIdle()

            assertTrue(
                parked.current.dayElevationSeries.feet
                    .isEmpty(),
            )
        }

    @Test
    fun `a short stop keeps the persisted series on seed`() =
        runTest(UnconfinedTestDispatcher()) {
            val saved = ElevationSeries(feet = listOf(1, 2, 3))
            val settings =
                ElevFakeSettings(AppSettings(dayElevationSeries = saved, dayElevationLastActivityMillis = 1L))
            val soon = ElevClock(Instant.ofEpochMilli(1L).plus(Duration.ofHours(1)))
            ElevationDataSource(ElevFakeSource(), ElevSpeedSource(null), soon, settings, backgroundScope)
            advanceUntilIdle()

            assertEquals(saved, settings.current.dayElevationSeries)
        }

    private fun positioned(
        meters: Double,
        fix: Long,
    ) = sample(meters, fix).copy(latitudeDegrees = 39.7, longitudeDegrees = -105.0)

    private fun sample(
        meters: Double,
        fix: Long,
    ) = GpsSpeedSample(speedMps = 10.0, accuracyMps = null, altitudeMeters = meters, fixTimeMillis = fix)
}

private class ElevSpeedSource(
    initial: GpsSpeedSample?,
) : SpeedSource {
    private val state = MutableStateFlow(initial)
    override val samples: StateFlow<GpsSpeedSample?> = state.asStateFlow()

    fun set(sample: GpsSpeedSample?) {
        state.value = sample
    }

    override fun start() = Unit

    override fun stop() = Unit
}

private class ElevFakeSource(
    vararg initial: Reading,
) : VehicleDataSource {
    private val mutableReadings = MutableStateFlow(initial.associateBy(Reading::id))
    override val readings: StateFlow<Map<String, Reading>> = mutableReadings.asStateFlow()
    override val connection: StateFlow<LinkState> = MutableStateFlow<LinkState>(LinkState.Disconnected)

    override fun start(pids: List<PidDefinition>) = Unit

    override fun stop() = Unit

    fun push(vararg updates: Reading) {
        mutableReadings.value = mutableReadings.value + updates.associateBy(Reading::id)
    }
}

private class ElevClock(
    start: Instant,
) : Clock() {
    private var current: Instant = start

    override fun instant(): Instant = current

    override fun withZone(zone: ZoneId): Clock = this

    override fun getZone(): ZoneId = ZoneOffset.UTC

    fun advance(by: Duration) {
        current = current.plus(by)
    }
}

private class ElevFakeSettings(
    initial: AppSettings = AppSettings(),
) : SettingsRepository {
    private val state = MutableStateFlow(initial)
    override val settings: Flow<AppSettings> = state

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        state.value = transform(state.value)
    }

    val current: AppSettings get() = state.value
}
