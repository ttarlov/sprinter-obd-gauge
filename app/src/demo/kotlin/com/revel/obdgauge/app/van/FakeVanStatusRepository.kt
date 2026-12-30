@file:Suppress("MagicNumber") // canned demo data: literal readings ARE the point.

package com.revel.obdgauge.app.van

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Clock
import java.time.Instant

/**
 * OBD-97 `demo` fake: serves [canned] with NO network. Seeded on construction so the Van screen is
 * populated instantly; [refresh] re-stamps it (checked in "just now") so pull-to-refresh visibly
 * works. Any non-blank token passes [testConnection].
 */
class FakeVanStatusRepository(
    private val clock: Clock,
) : VanStatusRepository {
    private val state = MutableStateFlow<CachedVanStatus?>(snapshot())

    override val cached: Flow<CachedVanStatus?> = state

    override suspend fun refresh(): VanRefreshResult {
        val fresh = snapshot()
        state.value = fresh
        return VanRefreshResult.Success(fresh.status)
    }

    override suspend fun testConnection(token: String): VanRefreshResult =
        if (token.isBlank()) VanRefreshResult.Unauthorized else VanRefreshResult.Success(canned(clock.instant()))

    private fun snapshot(): CachedVanStatus = CachedVanStatus(canned(clock.instant()), clock.millis())

    companion object {
        private const val CHECKED_IN_MINUTES_AGO = 12L
        private const val SERIES_POINTS = 24

        /** The canned v1 payload as a [VanStatus]; also what the Roborazzi "normal" ref renders. */
        fun canned(now: Instant): VanStatus =
            VanStatus(
                checkedInAt = now.minusSeconds(CHECKED_IN_MINUTES_AGO * 60),
                fixAt = now.minusSeconds(60L * 60 * 9),
                location =
                    VanLocation(
                        lat = 39.0639,
                        lon = -108.5506,
                        place = "Grand Junction, CO",
                        speedMph = 0.0,
                        course = 0.0,
                    ),
                battery = VanBattery(soc = 78.0, volts = 13.1, amps = 8.1, starter = 12.7, consumedAh = 44.0),
                forecast =
                    VanForecast(
                        noSunDays = 3.5,
                        parkedDays = 2.0,
                        sustainable = false,
                        shorePlugged = false,
                        socGuarded = false,
                    ),
                fridge = VanFridge(tempF = 37.0, setC = 3.0, err = null, power = true),
                cabin = VanCabin(tempF = 68.0, rh = 41.0),
                series =
                    List(SERIES_POINTS) { i ->
                        VanSeriesPoint(
                            t = now.minusSeconds(60L * 60 * (SERIES_POINTS - 1 - i)),
                            soc = 62.0 + 16.0 * Math.sin(i / 4.0).coerceAtLeast(-0.2) + i * 0.3,
                        )
                    },
            )
    }
}
