package com.revel.obdgauge.app.datasource

import com.revel.obdgauge.app.gauge.DAY_AVG_MPG_PID_ID
import com.revel.obdgauge.app.gauge.INSTANT_MPG_PID_ID
import com.revel.obdgauge.app.settings.AppSettings
import com.revel.obdgauge.app.settings.SettingsRepository
import com.revel.obdgauge.model.LinkState
import com.revel.obdgauge.model.PidDefinition
import com.revel.obdgauge.model.PidIds
import com.revel.obdgauge.model.Reading
import com.revel.obdgauge.model.VehicleDataSource
import com.revel.obdgauge.protocol.PidCatalog
import com.revel.obdgauge.protocol.ProtocolPidIds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * [InstantMpgCompute]: the pure `mpg = speed_mph / (fuelRate_Lph / 3.785411784)` formula plus its
 * absence guards. No coroutine, no `Clock`, no `VehicleDataSource` — exactly the split
 * `ComputedChannelsTest` uses for boost in `:core:protocol`.
 */
class InstantMpgComputeTest {
    @Test
    fun `a realistic cruise sample computes the expected mpg`() {
        // 65 mph at 3.2 L/h — a deliberately round, arithmetically-checkable pair, not a claim
        // about this van's real economy. gph = 3.2 / 3.785411784 = 0.845488...;
        // mpg = 65 / 0.845488... = 76.891176...
        val speed = reading(SPEED_ID, 65.0)
        val fuelRate = reading(FUEL_RATE_ID, 3.2)

        val result = InstantMpgCompute.compute(speed, fuelRate)!!

        assertEquals(INSTANT_MPG_PID_ID, result.id)
        assertEquals(76.891177, result.value, TOLERANCE)
    }

    @Test
    fun `freshness is the NEWER of the two inputs' timestamps - OBD-89 hardening`() {
        // Unlike ComputedChannels' boost (which has no polling-cadence mismatch between its two
        // inputs), instantMpg's inputs can refresh at different rates. Stamping with the older
        // timestamp let a slow-refreshing input freeze the InstantMpgSmoother's window even while
        // the other input kept ticking fresh samples in - see OBD-89. Stamping with the newer one
        // instead means the window is always driven by whichever input last advanced.
        val older = Instant.EPOCH
        val newer = Instant.EPOCH.plusSeconds(5)
        val speed = Reading(SPEED_ID, 50.0, newer, stale = false)
        val fuelRate = Reading(FUEL_RATE_ID, 2.0, older, stale = false)

        val result = InstantMpgCompute.compute(speed, fuelRate)!!

        assertEquals(newer, result.timestamp)
    }

    @Test
    fun `stale if EITHER input is stale`() {
        val speed = Reading(SPEED_ID, 50.0, Instant.EPOCH, stale = true)
        val fuelRate = Reading(FUEL_RATE_ID, 2.0, Instant.EPOCH, stale = false)

        assertTrue(InstantMpgCompute.compute(speed, fuelRate)!!.stale)
    }

    @Test
    fun `absent speed yields no reading`() {
        assertNull(InstantMpgCompute.compute(null, reading(FUEL_RATE_ID, 2.0)))
    }

    @Test
    fun `absent fuel rate yields no reading`() {
        assertNull(InstantMpgCompute.compute(reading(SPEED_ID, 50.0), null))
    }

    @Test
    fun `fuel-cut (fuelRate zero) yields no reading, never a fabricated infinity`() {
        assertNull(InstantMpgCompute.compute(reading(SPEED_ID, 50.0), reading(FUEL_RATE_ID, 0.0)))
    }

    @Test
    fun `a negative fuel rate - a sensor dropout, not a real reading - also yields no reading`() {
        assertNull(InstantMpgCompute.compute(reading(SPEED_ID, 50.0), reading(FUEL_RATE_ID, -1.0)))
    }

    @Test
    fun `idle - stopped but fuel still flowing - is a well-defined zero, not an absence`() {
        val result = InstantMpgCompute.compute(reading(SPEED_ID, 0.0), reading(FUEL_RATE_ID, 0.8))

        assertEquals(0.0, result!!.value, TOLERANCE)
    }

    private fun reading(
        id: String,
        value: Double,
    ) = Reading(id = id, value = value, timestamp = Instant.EPOCH, stale = false)

    private companion object {
        const val SPEED_ID = "speed"
        const val FUEL_RATE_ID = "fuelRate"
        const val TOLERANCE = 0.001
    }
}

/**
 * [InstantMpgSmoother]: the ~2-3 s rolling average over successive raw samples. Deterministic —
 * every [InstantMpgSmoother.accept] call takes its `now` explicitly, so the window is driven
 * entirely by the [Instant]s a test chooses, exactly like `WedgeInputsTest` drives
 * `wedgeInputs`/`wedgeReconnectDecision` with explicit `nowMillis` values.
 */
class InstantMpgSmootherTest {
    @Test
    fun `a single sample smooths to itself`() {
        val smoother = InstantMpgSmoother()
        val now = Instant.EPOCH

        val result = smoother.accept(reading(20.0, now), now)!!

        assertEquals(20.0, result.value, TOLERANCE)
    }

    @Test
    fun `two samples within the window average together`() {
        val smoother = InstantMpgSmoother()
        val t0 = Instant.EPOCH
        val t1 = t0.plusMillis(1_000)

        smoother.accept(reading(10.0, t0), t0)
        val result = smoother.accept(reading(20.0, t1), t1)!!

        assertEquals(15.0, result.value, TOLERANCE)
    }

    @Test
    fun `a sample older than the window is evicted before averaging`() {
        val smoother = InstantMpgSmoother(window = Duration.ofMillis(2_500))
        val t0 = Instant.EPOCH
        val t1 = t0.plusMillis(3_000) // outside the 2.5s window relative to t2 below
        val t2 = t0.plusMillis(3_100)

        smoother.accept(reading(0.0, t0), t0)
        smoother.accept(reading(30.0, t1), t1) // t0 is already 3s behind t1 (> the 2.5s window) - evicted here
        val result = smoother.accept(reading(30.0, t2), t2)!!

        // t0's 0.0 sample never survives past the t1 call - only the two 30.0 samples remain by
        // t2, so the average is exactly 30.0, not skewed toward the stale zero.
        assertEquals(30.0, result.value, TOLERANCE)
    }

    @Test
    fun `a null sample (fuel-cut or dropout) is skipped, not treated as a zero and not resetting the window`() {
        val smoother = InstantMpgSmoother()
        val t0 = Instant.EPOCH
        val t1 = t0.plusMillis(500)
        val t2 = t0.plusMillis(1_000)

        smoother.accept(reading(20.0, t0), t0)
        val duringGap = smoother.accept(null, t1)!!
        val afterGap = smoother.accept(reading(20.0, t2), t2)!!

        // The gap tick still answers from the surviving window (just the t0 sample) - not null,
        // and not 0.0 - and the later real sample rejoins the same running average.
        assertEquals(20.0, duringGap.value, TOLERANCE)
        assertEquals(20.0, afterGap.value, TOLERANCE)
    }

    @Test
    fun `no valid samples in-window is absence, not a zero or a stale echo`() {
        val smoother = InstantMpgSmoother(window = Duration.ofMillis(2_500))
        val t0 = Instant.EPOCH
        val t1 = t0.plusMillis(3_000)

        smoother.accept(reading(20.0, t0), t0)
        // t1 is past the window with no new sample to replace the evicted one.
        val result = smoother.accept(null, t1)

        assertNull(result)
    }

    @Test
    fun `never having received a sample is absence`() {
        val smoother = InstantMpgSmoother()

        assertNull(smoother.accept(null, Instant.EPOCH))
    }

    @Test
    fun `a repeated sample at the exact same timestamp replaces rather than double-counts`() {
        // The decorator's stateIn seed value and the upstream flow's own replay of the delegate's
        // current StateFlow value can both process the identical Reading — see
        // InstantMpgDataSource.readings' KDoc. The smoother must not let that inflate the average.
        val smoother = InstantMpgSmoother()
        val t0 = Instant.EPOCH

        smoother.accept(reading(10.0, t0), t0)
        smoother.accept(reading(10.0, t0), t0) // exact same timestamp, simulating the double-invoke
        val result = smoother.accept(reading(20.0, t0.plusMillis(100)), t0.plusMillis(100))!!

        // If the first sample had been double-counted, the average would skew toward 10.0
        // (10, 10, 20 -> 13.33) instead of the correct two-distinct-sample average.
        assertEquals(15.0, result.value, TOLERANCE)
    }

    @Test
    fun `stale if any surviving in-window sample is stale`() {
        val smoother = InstantMpgSmoother()
        val t0 = Instant.EPOCH
        val t1 = t0.plusMillis(500)

        smoother.accept(Reading(INSTANT_MPG_PID_ID, 10.0, t0, stale = true), t0)
        val result = smoother.accept(Reading(INSTANT_MPG_PID_ID, 20.0, t1, stale = false), t1)!!

        assertTrue(result.stale)
    }

    private fun reading(
        value: Double,
        timestamp: Instant,
    ) = Reading(id = INSTANT_MPG_PID_ID, value = value, timestamp = timestamp, stale = false)

    private companion object {
        const val TOLERANCE = 0.001
    }
}

/**
 * [InstantMpgDataSource]'s decorator wiring: it multiplexes [InstantMpgCompute] and
 * [InstantMpgSmoother] over the delegate's live `readings`, and is otherwise a pass-through —
 * same shape as `SpeedCorrectionDataSourceTest`/`DisplayUnitDataSourceTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InstantMpgDataSourceTest {
    @Test
    fun `the local instant mpg id has no protocol counterpart - it is computed here, not on the wire`() {
        // Unlike SPEED_PID_ID/FUEL_RATE_PID_ID (which pin equal to a ProtocolPidIds constant),
        // INSTANT_MPG_PID_ID is purely local: PidCatalog (the protocol layer's registry) has no
        // entry for it at all, by design - it never goes out over the wire as a PID.
        assertTrue(PidCatalog.byId(INSTANT_MPG_PID_ID) == null)
    }

    @Test
    fun `speed and fuel rate together produce a smoothed instant mpg reading`() =
        runTest {
            val upstream =
                InstantMpgFakeSource(
                    reading(ProtocolPidIds.SPEED, 60.0),
                    reading(ProtocolPidIds.FUEL_RATE, 3.0),
                )
            val source = InstantMpgDataSource(upstream, fixedClock, fakeSettingsRepository(), backgroundScope)
            advanceUntilIdle()

            val mpg = source.readings.value.getValue(INSTANT_MPG_PID_ID)
            // gph = 3.0 / 3.785411784 = 0.792516...; mpg = 60 / 0.792516... = 75.708236...
            assertEquals(75.708236, mpg.value, TOLERANCE)
        }

    @Test
    fun `every other channel passes through untouched`() {
        runTest {
            val coolant = reading(PidIds.COOLANT, 201.2)
            val upstream = InstantMpgFakeSource(coolant)
            val source = InstantMpgDataSource(upstream, fixedClock, fakeSettingsRepository(), backgroundScope)
            advanceUntilIdle()

            assertEquals(coolant, source.readings.value.getValue(PidIds.COOLANT))
        }
    }

    @Test
    fun `no speed and no fuel rate is absence - no instantMpg key at all`() =
        runTest {
            val source =
                InstantMpgDataSource(InstantMpgFakeSource(), fixedClock, fakeSettingsRepository(), backgroundScope)
            advanceUntilIdle()

            assertNull(source.readings.value[INSTANT_MPG_PID_ID])
        }

    @Test
    fun `fuel rate present but zero (fuel-cut) is absence too`() =
        runTest {
            val upstream =
                InstantMpgFakeSource(
                    reading(ProtocolPidIds.SPEED, 55.0),
                    reading(ProtocolPidIds.FUEL_RATE, 0.0),
                )
            val source = InstantMpgDataSource(upstream, fixedClock, fakeSettingsRepository(), backgroundScope)
            advanceUntilIdle()

            assertNull(source.readings.value[INSTANT_MPG_PID_ID])
        }

    @Test
    fun `OBD-89 regression - a slow-refreshing fuelRate no longer freezes the window and empties it`() =
        runTest(UnconfinedTestDispatcher()) {
            // Unconfined so the stateIn map collector starts eagerly and `.value` tracks live
            // emissions on every push below, mirroring `SpeedCorrectionDataSourceTest`'s "a
            // factor change re-emits a freshly corrected speed" test.
            //
            // Reproduces the pre-fix cadence directly at the compute+smoother level, independent
            // of GaugeCatalog's pollPriority: speed refreshes (a fresh timestamp) every 500ms
            // cycle, fuelRate only every 7th cycle - 3.5s apart, matching the issue's measured
            // "~3-4s apart at cruise" - the same mismatch a missed or delayed BLE round-trip can
            // still produce even with fuelRate now polled FAST. Under the old
            // `minOf(speed, fuelRate)` timestamp, the in-between cycles never advanced the
            // stamped timestamp past fuelRate's frozen one, so once more than the 2.5s window
            // elapsed since that frozen timestamp (guaranteed here, since 3.5s > 2.5s), the sole
            // surviving sample was evicted and the window emptied - exactly the flicker seen
            // on the road. Under the fix (`maxOf`), speed's fresher timestamp re-stamps the reading
            // every single cycle, so a fresh sample always lands before the window can empty.
            val clock = MutableClock(Instant.EPOCH)
            val upstream =
                InstantMpgFakeSource(
                    reading(ProtocolPidIds.SPEED, 60.0, clock.instant()),
                    reading(ProtocolPidIds.FUEL_RATE, 3.0, clock.instant()),
                )
            val source = InstantMpgDataSource(upstream, clock, fakeSettingsRepository(), backgroundScope)
            advanceUntilIdle()

            var fuelRateValue = 3.0
            var fuelRateTimestamp = clock.instant()
            for (cycle in 1..16) { // 16 * 500ms = 8s, spanning more than two fuelRate refreshes
                clock.advance(Duration.ofMillis(500))
                if (cycle % 7 == 0) {
                    fuelRateValue += 0.01 // a genuinely new sample on its slow refresh cycle
                    fuelRateTimestamp = clock.instant()
                }
                upstream.push(
                    reading(ProtocolPidIds.SPEED, 60.0, clock.instant()),
                    reading(ProtocolPidIds.FUEL_RATE, fuelRateValue, fuelRateTimestamp),
                )
                advanceUntilIdle()

                assertTrue(
                    "cycle $cycle: instantMpg went absent - the smoother window emptied",
                    source.readings.value[INSTANT_MPG_PID_ID] != null,
                )
            }
        }

    @Test
    fun `start, stop and connection are pass-throughs`() =
        runTest {
            val upstream = InstantMpgFakeSource()
            val source = InstantMpgDataSource(upstream, fixedClock, fakeSettingsRepository(), backgroundScope)

            source.start(PidCatalog.definitions)
            source.stop()
            upstream.setConnection(LinkState.Ready)

            assertEquals(1, upstream.startCallCount)
            assertEquals(1, upstream.stopCallCount)
            assertEquals(PidCatalog.definitions.map { it.id }, upstream.lastRequested.map { it.id })
            assertEquals(LinkState.Ready, source.connection.value)
        }

    private fun reading(
        id: String,
        value: Double,
        timestamp: Instant = Instant.EPOCH,
    ) = Reading(id = id, value = value, timestamp = timestamp, stale = false)

    private companion object {
        const val TOLERANCE = 0.001
        val fixedClock: Clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)
    }
}

/** Minimal upstream double — `:core:testing` is `demo`-only and must not reach a prod classpath. */
private class InstantMpgFakeSource(
    vararg initial: Reading,
) : VehicleDataSource {
    private val mutableReadings = MutableStateFlow(initial.associateBy(Reading::id))
    override val readings: StateFlow<Map<String, Reading>> = mutableReadings.asStateFlow()

    private val mutableConnection = MutableStateFlow<LinkState>(LinkState.Disconnected)
    override val connection: StateFlow<LinkState> = mutableConnection.asStateFlow()

    var startCallCount = 0
        private set
    var stopCallCount = 0
        private set
    var lastRequested: List<PidDefinition> = emptyList()
        private set

    override fun start(pids: List<PidDefinition>) {
        startCallCount++
        lastRequested = pids
    }

    override fun stop() {
        stopCallCount++
    }

    fun setConnection(state: LinkState) {
        mutableConnection.value = state
    }

    /** Simulates the next upstream poll cycle's emission — merges into the current readings. */
    fun push(vararg updates: Reading) {
        mutableReadings.value = mutableReadings.value + updates.associateBy(Reading::id)
    }
}

/**
 * A settable [Clock] for driving [InstantMpgDataSource] tick-by-tick in tests — the decorator
 * samples `clock.instant()` once per upstream emission, so advancing this between [push] calls
 * simulates real poll-cycle cadence without a coroutine test scheduler's virtual time.
 */
private class MutableClock(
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

/** A fresh in-memory [SettingsRepository] seeded with [settings] — no DataStore/file IO. */
private fun fakeSettingsRepository(settings: AppSettings = AppSettings()) = FakeSettingsRepository(settings)

/**
 * Non-persisting [SettingsRepository] double, same shape as `ProdChainEndToEndTest`'s own
 * `FixedSettingsRepository` — but exposes [current] so a test can peek at what
 * [InstantMpgDataSource]'s throttled persistence actually wrote, not just what it read.
 */
private class FakeSettingsRepository(
    initial: AppSettings,
) : SettingsRepository {
    private val state = MutableStateFlow(initial)
    override val settings: Flow<AppSettings> = state

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        state.value = transform(state.value)
    }

    val current: AppSettings get() = state.value
}

/**
 * [DayAvgMpgAccumulator]: the pure `total distance / total fuel` integration, isolated from
 * [InstantMpgDataSource]'s coroutine/`SettingsRepository` scaffolding — same split
 * [InstantMpgSmootherTest] uses for the instant-value smoother.
 */
class DayAvgMpgAccumulatorTest {
    @Test
    fun `the first valid tick anchors the clock but integrates no distance or fuel - there is no prior sample`() {
        val result = DayAvgMpgAccumulator.accept(DayAvgMpgState(), speed(60.0), fuelRate(3.0), Instant.EPOCH)

        assertEquals(0.0, result.dayMiles, TOLERANCE)
        assertEquals(0.0, result.dayGallons, TOLERANCE)
        assertEquals(Instant.EPOCH, result.lastSampleAt)
        assertNull(result.dayAvgMpg)
    }

    @Test
    fun `a 10s tick at 60 mph burning exactly a gallon an hour integrates the correct partial distance and fuel`() {
        // Ticks 10s apart - comfortably inside MAX_INTEGRATION_GAP (15s), unlike a real hour-long
        // jump would be (that's the "phantom reconnect distance" case the gap guard exists for -
        // see MAX_INTEGRATION_GAP's own KDoc and the dedicated re-anchor test below).
        val t0 = Instant.EPOCH
        val t1 = t0.plusSeconds(TICK_SECONDS)
        val anchored = DayAvgMpgAccumulator.accept(DayAvgMpgState(), speed(60.0), fuelRate(GALLON_PER_HOUR_LPH), t0)

        val result = DayAvgMpgAccumulator.accept(anchored, speed(60.0), fuelRate(GALLON_PER_HOUR_LPH), t1)

        val dtHours = TICK_SECONDS / SECONDS_PER_HOUR
        assertEquals(60.0 * dtHours, result.dayMiles, TOLERANCE)
        assertEquals(1.0 * dtHours, result.dayGallons, TOLERANCE)
        // The RATIO is dt-independent - 60mph / 1gal-per-hour is 60mpg whether integrated over
        // 10s or a full hour, which is exactly what "distance over fuel" as opposed to a
        // mean-of-instantaneous-samples buys: no bias from how finely the ticks are sliced.
        assertEquals(60.0, result.dayAvgMpg!!, TOLERANCE)
    }

    @Test
    fun `totals accumulate cumulatively across more than two ticks`() {
        val t0 = Instant.EPOCH
        val t1 = t0.plusSeconds(TICK_SECONDS)
        val t2 = t1.plusSeconds(TICK_SECONDS)
        var state = DayAvgMpgAccumulator.accept(DayAvgMpgState(), speed(60.0), fuelRate(GALLON_PER_HOUR_LPH), t0)
        state = DayAvgMpgAccumulator.accept(state, speed(60.0), fuelRate(GALLON_PER_HOUR_LPH), t1)

        state = DayAvgMpgAccumulator.accept(state, speed(60.0), fuelRate(GALLON_PER_HOUR_LPH), t2)

        // Two TICK_SECONDS legs at the same 60mph/1gal-per-hour rate - twice one leg's contribution.
        val dtHours = 2 * TICK_SECONDS / SECONDS_PER_HOUR
        assertEquals(60.0 * dtHours, state.dayMiles, TOLERANCE)
        assertEquals(1.0 * dtHours, state.dayGallons, TOLERANCE)
    }

    @Test
    fun `absent speed leaves the state unchanged - same reference, not a copy`() {
        val state = DayAvgMpgState(dayMiles = 5.0, dayGallons = 1.0, lastSampleAt = Instant.EPOCH)

        val result = DayAvgMpgAccumulator.accept(state, null, fuelRate(3.0), Instant.EPOCH.plusSeconds(1))

        assertTrue(result === state)
    }

    @Test
    fun `absent fuel rate leaves the state unchanged`() {
        val state = DayAvgMpgState(dayMiles = 5.0, dayGallons = 1.0, lastSampleAt = Instant.EPOCH)

        val result = DayAvgMpgAccumulator.accept(state, speed(60.0), null, Instant.EPOCH.plusSeconds(1))

        assertTrue(result === state)
    }

    @Test
    fun `a stale speed leaves the state unchanged`() {
        val state = DayAvgMpgState(lastSampleAt = Instant.EPOCH)
        val staleSpeed = Reading(ProtocolPidIds.SPEED, 60.0, Instant.EPOCH, stale = true)

        val result = DayAvgMpgAccumulator.accept(state, staleSpeed, fuelRate(3.0), Instant.EPOCH.plusSeconds(1))

        assertTrue(result === state)
    }

    @Test
    fun `fuel-cut (fuelRate zero or negative) leaves the state unchanged - never fabricates distance`() {
        val state = DayAvgMpgState(lastSampleAt = Instant.EPOCH)

        val result = DayAvgMpgAccumulator.accept(state, speed(60.0), fuelRate(0.0), Instant.EPOCH.plusSeconds(1))

        assertTrue(result === state)
    }

    @Test
    fun `a gap wider than MAX_INTEGRATION_GAP re-anchors without integrating - no phantom reconnect distance`() {
        val t0 = Instant.EPOCH
        val anchored = DayAvgMpgAccumulator.accept(DayAvgMpgState(), speed(60.0), fuelRate(3.0), t0)
        val afterGap = t0.plus(DayAvgMpgAccumulator.MAX_INTEGRATION_GAP).plusSeconds(1)

        val result = DayAvgMpgAccumulator.accept(anchored, speed(60.0), fuelRate(3.0), afterGap)

        assertEquals(0.0, result.dayMiles, TOLERANCE)
        assertEquals(0.0, result.dayGallons, TOLERANCE)
        // Still re-anchored to the NEW now, not left dangling at the old timestamp — the very next
        // tick (assuming it's within the window again) integrates normally from here.
        assertEquals(afterGap, result.lastSampleAt)
    }

    @Test
    fun `dayAvgMpg is null whenever dayGallons is not positive, regardless of dayMiles`() {
        assertNull(DayAvgMpgState(dayMiles = 10.0, dayGallons = 0.0).dayAvgMpg)
        assertNull(DayAvgMpgState(dayMiles = 10.0, dayGallons = -1.0).dayAvgMpg)
    }

    // Round-1 review B1: InstantMpgDataSource is an app-scoped @Singleton that is NOT torn down
    // on engine-off, so a >=6h park can happen entirely within one still-alive accumulator
    // instance — dayAvgMpgResetNeeded (evaluated only once, at construction) never sees it. These
    // two tests drive the SAME live DayAvgMpgState/DayAvgMpgAccumulator across a >=6h in-memory
    // gap, with no reconstruction in between, to pin the in-process half of the reset.
    @Test
    fun `a gap of DAY_RESET_GAP or more since the last IN-MEMORY sample zeroes the day, mid-session`() {
        val t0 = Instant.EPOCH
        val lastDriveAt = t0.plusSeconds(TICK_SECONDS)
        val overnight = lastDriveAt.plus(DAY_RESET_GAP) // exactly DAY_RESET_GAP past the LAST sample
        val drivenBeforePark = DayAvgMpgAccumulator.accept(DayAvgMpgState(), speed(60.0), fuelRate(3.0), t0)
        val drivenAgain = DayAvgMpgAccumulator.accept(drivenBeforePark, speed(60.0), fuelRate(3.0), lastDriveAt)
        check(drivenAgain.dayMiles > 0.0) { "test setup: pre-park driving should have integrated something" }

        val result = DayAvgMpgAccumulator.accept(drivenAgain, speed(60.0), fuelRate(3.0), overnight)

        // The reset tick itself only re-anchors (same as MAX_INTEGRATION_GAP's own re-anchor
        // tick) - it does NOT also integrate a fresh leg's worth of distance in the same call.
        assertEquals(0.0, result.dayMiles, TOLERANCE)
        assertEquals(0.0, result.dayGallons, TOLERANCE)
        assertEquals(overnight, result.lastSampleAt)
    }

    @Test
    fun `driving after an in-process overnight reset starts a fresh average - not blended with the pre-park totals`() {
        val t0 = Instant.EPOCH
        var state = DayAvgMpgAccumulator.accept(DayAvgMpgState(), speed(60.0), fuelRate(GALLON_PER_HOUR_LPH), t0)
        // A long pre-park drive at a DIFFERENT (worse) economy than the fresh leg below - if this
        // ever leaked into the post-reset average, the result would drift toward it instead of
        // landing on the fresh leg's own clean 60 mpg.
        val badLegAt = t0.plusSeconds(TICK_SECONDS)
        state = DayAvgMpgAccumulator.accept(state, speed(20.0), fuelRate(GALLON_PER_HOUR_LPH), badLegAt)
        val overnight = badLegAt.plus(DAY_RESET_GAP) // exactly DAY_RESET_GAP past the LAST sample
        state = DayAvgMpgAccumulator.accept(state, speed(60.0), fuelRate(GALLON_PER_HOUR_LPH), overnight) // reset tick

        val freshLegAt = overnight.plusSeconds(TICK_SECONDS)
        state = DayAvgMpgAccumulator.accept(state, speed(60.0), fuelRate(GALLON_PER_HOUR_LPH), freshLegAt)

        assertEquals(60.0, state.dayAvgMpg!!, TOLERANCE)
    }

    @Test
    fun `a gap just under DAY_RESET_GAP does NOT zero the day - only the exact threshold does`() {
        val t0 = Instant.EPOCH
        val justUnder = t0.plus(DAY_RESET_GAP).minusSeconds(1)
        val anchored = DayAvgMpgState(dayMiles = 5.0, dayGallons = 1.0, lastSampleAt = t0)

        val result = DayAvgMpgAccumulator.accept(anchored, speed(60.0), fuelRate(3.0), justUnder)

        // Still past MAX_INTEGRATION_GAP, so this is a re-anchor (no NEW distance) - but the OLD
        // totals must survive, unlike the >=DAY_RESET_GAP case above.
        assertEquals(5.0, result.dayMiles, TOLERANCE)
        assertEquals(1.0, result.dayGallons, TOLERANCE)
    }

    private fun speed(mph: Double) = Reading(ProtocolPidIds.SPEED, mph, Instant.EPOCH, stale = false)

    private fun fuelRate(lph: Double) = Reading(ProtocolPidIds.FUEL_RATE, lph, Instant.EPOCH, stale = false)

    private companion object {
        const val TOLERANCE = 0.0001
        const val GALLON_PER_HOUR_LPH = 3.785411784

        // Under DayAvgMpgAccumulator.MAX_INTEGRATION_GAP (15s) - a REAL poll-cycle-scale gap, not
        // the "BLE reconnect after a stall" gap the re-anchor-without-integrating test below covers.
        const val TICK_SECONDS = 10L
        const val SECONDS_PER_HOUR = 3_600.0
    }
}

/**
 * [dayAvgMpgResetNeeded]: the pure gap-since-last-drive reset decision, driven entirely by
 * explicit millis — no `Clock`, exactly [WedgeInputsTest]'s own style for `wedgeInputs`.
 */
class DayAvgMpgResetDecisionTest {
    @Test
    fun `a gap under 6h keeps accumulating - no reset`() {
        val lastActivity = BASELINE_MILLIS
        val now = BASELINE_MILLIS + Duration.ofHours(5).toMillis()

        assertFalse(dayAvgMpgResetNeeded(now, lastActivity))
    }

    @Test
    fun `a gap of exactly 6h resets`() {
        val lastActivity = BASELINE_MILLIS
        val now = BASELINE_MILLIS + Duration.ofHours(6).toMillis()

        assertTrue(dayAvgMpgResetNeeded(now, lastActivity))
    }

    @Test
    fun `a gap well past 6h resets`() {
        val lastActivity = BASELINE_MILLIS
        val now = BASELINE_MILLIS + Duration.ofHours(20).toMillis()

        assertTrue(dayAvgMpgResetNeeded(now, lastActivity))
    }

    @Test
    fun `never having driven - the 0 sentinel - never resets, since the totals are already zero`() {
        assertFalse(dayAvgMpgResetNeeded(Duration.ofDays(30).toMillis(), 0L))
    }

    @Test
    fun `crossing midnight with a short gap keeps accumulating - gap-since-last-drive only, no calendar logic`() {
        // 23:30 the first day to 00:15 the next - a 45-minute gap that happens to cross midnight.
        val day1At2330 = BASELINE_MILLIS - Duration.ofMinutes(30).toMillis()
        val day2At0015 = BASELINE_MILLIS + Duration.ofMinutes(15).toMillis()

        assertFalse(dayAvgMpgResetNeeded(day2At0015, day1At2330))
    }

    @Test
    fun `a custom gap threshold is honored`() {
        val shortGap = Duration.ofMinutes(30)
        val lastActivity = BASELINE_MILLIS
        val past = lastActivity + Duration.ofMinutes(31).toMillis()
        val under = lastActivity + Duration.ofMinutes(29).toMillis()

        assertTrue(dayAvgMpgResetNeeded(past, lastActivity, gap = shortGap))
        assertFalse(dayAvgMpgResetNeeded(under, lastActivity, gap = shortGap))
    }

    private companion object {
        // An arbitrary nonzero epoch millis - every test above computes its `now`/`lastActivity`
        // relative to this, so none of them accidentally exercise the `lastDriveActivityMillis ==
        // 0L` ("never driven") sentinel branch instead of the real gap-comparison logic (that
        // sentinel gets its own dedicated test below). Far enough from 0 that subtracting 30
        // minutes stays positive - the tests only care about the GAP, not what calendar date this is.
        const val BASELINE_MILLIS = 100_000_000_000L
    }
}

/**
 * [shouldPersistDayAvgMpg]: the pure persist-throttle decision — mirrors
 * `WedgeReconnectDecisionTest`'s style for `wedgeReconnectDecision`.
 */
class DayAvgMpgPersistThrottleTest {
    @Test
    fun `neither threshold crossed - does not persist`() {
        assertFalse(shouldPersistDayAvgMpg(nowMillis = 10_000, lastPersistedAtMillis = 0, milesSinceLastPersist = 0.01))
    }

    @Test
    fun `the time interval alone triggers a persist`() {
        assertTrue(shouldPersistDayAvgMpg(nowMillis = 30_000, lastPersistedAtMillis = 0, milesSinceLastPersist = 0.0))
    }

    @Test
    fun `the miles threshold alone triggers a persist, even with almost no time elapsed`() {
        assertTrue(shouldPersistDayAvgMpg(nowMillis = 1_000, lastPersistedAtMillis = 0, milesSinceLastPersist = 0.1))
    }

    @Test
    fun `custom thresholds are honored`() {
        assertTrue(
            shouldPersistDayAvgMpg(
                nowMillis = 5_000,
                lastPersistedAtMillis = 0,
                milesSinceLastPersist = 0.0,
                interval = Duration.ofSeconds(5),
            ),
        )
    }
}

/**
 * [InstantMpgDataSource]'s OBD-90 day-average-MPG wiring: the accumulator composed onto the
 * decorator, seeded/reset off [SettingsRepository], and persisted through it — same decorator-
 * wiring split [InstantMpgDataSourceTest] itself uses for the instant value.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InstantMpgDataSourceDayAvgMpgTest {
    @Test
    fun `no dayAvgMpg reading before the accumulator has integrated any fuel`() =
        runTest {
            val upstream = InstantMpgFakeSource()
            val source = InstantMpgDataSource(upstream, fixedClock, fakeSettingsRepository(), backgroundScope)
            advanceUntilIdle()

            assertNull(source.readings.value[DAY_AVG_MPG_PID_ID])
        }

    // Every test below PUSHES new readings AFTER construction and expects `.readings.value` to
    // reflect them — that needs UnconfinedTestDispatcher, not the plain StandardTestDispatcher
    // `runTest` uses by default, exactly per the OBD-89 regression test's own KDoc note above
    // ("Unconfined so the stateIn map collector starts eagerly and .value tracks live emissions
    // on every push below").

    @Test
    fun `two valid ticks produce the expected day-average mpg - distance over fuel, not a mean`() =
        runTest(UnconfinedTestDispatcher()) {
            val clock = MutableClock(Instant.EPOCH)
            val upstream = InstantMpgFakeSource()
            val source = InstantMpgDataSource(upstream, clock, fakeSettingsRepository(), backgroundScope)
            advanceUntilIdle()

            upstream.pushTick(clock, speedMph = 60.0, fuelRateLph = GALLON_PER_HOUR_LPH)
            advanceUntilIdle() // anchor tick - no prior sample to integrate a dt against yet

            clock.advance(Duration.ofSeconds(TICK_SECONDS)) // well under MAX_INTEGRATION_GAP (15s)
            upstream.pushTick(clock, speedMph = 60.0, fuelRateLph = GALLON_PER_HOUR_LPH)
            advanceUntilIdle()

            val dayAvg = source.readings.value.getValue(DAY_AVG_MPG_PID_ID)
            // The ratio is dt-independent - 60mph / 1gal-per-hour is 60mpg over any tick length.
            assertEquals(60.0, dayAvg.value, TOLERANCE)
        }

    @Test
    fun `persistence is throttled - a small quick tick does not write, crossing the interval does`() =
        runTest(UnconfinedTestDispatcher()) {
            val clock = MutableClock(Instant.EPOCH)
            val repo = fakeSettingsRepository()
            val upstream = InstantMpgFakeSource()
            val source = InstantMpgDataSource(upstream, clock, repo, backgroundScope)
            advanceUntilIdle()

            upstream.pushTick(clock, speedMph = 30.0, fuelRateLph = 2.0)
            advanceUntilIdle() // anchor tick

            clock.advance(Duration.ofSeconds(5))
            upstream.pushTick(clock, speedMph = 30.0, fuelRateLph = 2.0)
            advanceUntilIdle()

            assertEquals(0.0, repo.current.dayMiles, TOLERANCE) // under both thresholds - not yet written

            clock.advance(Duration.ofSeconds(30)) // crosses the 30s interval since the last write
            upstream.pushTick(clock, speedMph = 30.0, fuelRateLph = 2.0)
            advanceUntilIdle()

            assertTrue(repo.current.dayMiles > 0.0)
            assertEquals(clock.instant().toEpochMilli(), repo.current.lastDriveActivityMillis)
        }

    @Test
    fun `a short gap since the last persisted drive continues accumulating - not a reset`() =
        runTest(UnconfinedTestDispatcher()) {
            val clock = MutableClock(Instant.EPOCH.plus(Duration.ofHours(2)))
            val priorActivity = clock.instant().minus(Duration.ofHours(1)).toEpochMilli() // well under 6h
            val seed = AppSettings(dayMiles = 40.0, dayGallons = 2.0, lastDriveActivityMillis = priorActivity)
            val repo = fakeSettingsRepository(seed)
            val upstream = InstantMpgFakeSource()
            val source = InstantMpgDataSource(upstream, clock, repo, backgroundScope)
            advanceUntilIdle()

            upstream.pushTick(clock, speedMph = 60.0, fuelRateLph = GALLON_PER_HOUR_LPH)
            advanceUntilIdle() // anchor tick
            clock.advance(Duration.ofSeconds(TICK_SECONDS))
            upstream.pushTick(clock, speedMph = 60.0, fuelRateLph = GALLON_PER_HOUR_LPH)
            advanceUntilIdle()

            val dayAvg = source.readings.value.getValue(DAY_AVG_MPG_PID_ID)
            val dtHours = TICK_SECONDS / SECONDS_PER_HOUR
            val freshMiles = 60.0 * dtHours
            val freshGallons = dtHours // GALLON_PER_HOUR_LPH is exactly 1 gal/h
            // 40 persisted + a TICK_SECONDS-worth of fresh miles, over 2 persisted + a
            // TICK_SECONDS-worth of fresh gallons - proof the persisted totals were CARRIED
            // FORWARD, not dropped (a reset would read exactly 60, the fresh leg's own ratio).
            assertEquals((40.0 + freshMiles) / (2.0 + freshGallons), dayAvg.value, TOLERANCE)
        }

    @Test
    fun `a gap of 6h or more since the last persisted drive resets the day session`() =
        runTest(UnconfinedTestDispatcher()) {
            val clock = MutableClock(Instant.EPOCH.plus(Duration.ofHours(10)))
            val priorActivity = clock.instant().minus(Duration.ofHours(6)).toEpochMilli() // exactly the reset gap
            val seed = AppSettings(dayMiles = 500.0, dayGallons = 20.0, lastDriveActivityMillis = priorActivity)
            val repo = fakeSettingsRepository(seed)
            val upstream = InstantMpgFakeSource()
            val source = InstantMpgDataSource(upstream, clock, repo, backgroundScope)
            advanceUntilIdle()

            upstream.pushTick(clock, speedMph = 60.0, fuelRateLph = GALLON_PER_HOUR_LPH)
            advanceUntilIdle() // anchor tick
            clock.advance(Duration.ofSeconds(TICK_SECONDS))
            upstream.pushTick(clock, speedMph = 60.0, fuelRateLph = GALLON_PER_HOUR_LPH)
            advanceUntilIdle()

            val dayAvg = source.readings.value.getValue(DAY_AVG_MPG_PID_ID)
            // A pure 60mph/1gal-per-hour leg averages exactly 60 regardless of its length - proof
            // the stale 500mi/20gal baseline was dropped, not folded in (which would read a very
            // different number, dominated by the old totals).
            assertEquals(60.0, dayAvg.value, TOLERANCE)
        }

    // Round-1 review B1: InstantMpgDataSource is an app-scoped @Singleton, never reconstructed on
    // engine-off — the two tests above only cover the reset firing at CONSTRUCTION time (a process
    // restart). This one drives the SAME live `source` across a >=6h in-memory gap with no
    // reconstruction at all, to pin the in-process half (DayAvgMpgAccumulator.accept's own
    // DAY_RESET_GAP branch) end to end through the real decorator, not just the pure accumulator.
    @Test
    fun `an in-process park of 6h or more resets the day WITHOUT reconstructing the data source`() =
        runTest(UnconfinedTestDispatcher()) {
            val clock = MutableClock(Instant.EPOCH)
            val upstream = InstantMpgFakeSource()
            val source = InstantMpgDataSource(upstream, clock, fakeSettingsRepository(), backgroundScope)
            advanceUntilIdle()

            // Drive a bit before the park, at a DIFFERENT economy than the fresh leg below - if
            // this ever leaked past the park into the new day, the final average would drift
            // toward it instead of landing on the fresh leg's own clean 60 mpg.
            upstream.pushTick(clock, speedMph = 60.0, fuelRateLph = GALLON_PER_HOUR_LPH)
            advanceUntilIdle() // anchor tick
            clock.advance(Duration.ofSeconds(TICK_SECONDS))
            upstream.pushTick(clock, speedMph = 20.0, fuelRateLph = GALLON_PER_HOUR_LPH)
            advanceUntilIdle()
            check(
                source.readings.value
                    .getValue(DAY_AVG_MPG_PID_ID)
                    .value != FRESH_LEG_MPH,
            ) {
                "test setup: pre-park driving should have produced a reading distinct from the fresh leg's"
            }

            clock.advance(DAY_RESET_GAP) // the overnight park - source instance never rebuilt
            upstream.pushTick(clock, speedMph = FRESH_LEG_MPH, fuelRateLph = GALLON_PER_HOUR_LPH)
            advanceUntilIdle() // the reset tick: re-anchors and zeroes, no dayAvgMpg reading yet

            assertNull(source.readings.value[DAY_AVG_MPG_PID_ID])

            clock.advance(Duration.ofSeconds(TICK_SECONDS))
            upstream.pushTick(clock, speedMph = FRESH_LEG_MPH, fuelRateLph = GALLON_PER_HOUR_LPH)
            advanceUntilIdle()

            val dayAvg = source.readings.value.getValue(DAY_AVG_MPG_PID_ID)
            // Exactly the fresh leg's own ratio - proof the pre-park driving was dropped, not
            // blended in (a blend would read something between 20 and 60, not exactly 60).
            assertEquals(FRESH_LEG_MPH, dayAvg.value, TOLERANCE)
        }

    /** Pushes one speed+fuelRate sample pair stamped at [clock]'s current instant. */
    private fun InstantMpgFakeSource.pushTick(
        clock: Clock,
        speedMph: Double,
        fuelRateLph: Double,
    ) {
        push(
            Reading(ProtocolPidIds.SPEED, speedMph, clock.instant(), stale = false),
            Reading(ProtocolPidIds.FUEL_RATE, fuelRateLph, clock.instant(), stale = false),
        )
    }

    private companion object {
        const val TOLERANCE = 0.001
        const val GALLON_PER_HOUR_LPH = 3.785411784

        // Under DayAvgMpgAccumulator.MAX_INTEGRATION_GAP (15s), same reasoning as
        // DayAvgMpgAccumulatorTest's own TICK_SECONDS.
        const val TICK_SECONDS = 10L
        const val SECONDS_PER_HOUR = 3_600.0

        // The fresh post-reset leg's speed - numerically doubles as its expected mpg since
        // GALLON_PER_HOUR_LPH is exactly 1 gal/h (mpg = mph / 1 gal/h = mph).
        const val FRESH_LEG_MPH = 60.0

        val fixedClock: Clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)
    }
}
