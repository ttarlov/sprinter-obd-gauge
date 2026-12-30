package com.revel.obdgauge.app.gauge

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.revel.obdgauge.app.gauge.grid.GridEngine
import com.revel.obdgauge.app.gauge.grid.GridPlacement
import com.revel.obdgauge.app.ui.theme.ObdGaugeTheme
import com.revel.obdgauge.model.LinkState
import com.revel.obdgauge.model.PidIds
import com.revel.obdgauge.model.Reading
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/**
 * OBD-90's Roborazzi references for the MPG tile's dual readout — instant MPG big, day-average
 * MPG ("avg NN") smaller underneath. Same "render inside the REAL [GaugeDashboard]" discipline
 * `GaugeRenderStyleScreenshotTest` already uses, so these double as proof the dual-readout body
 * ([DualReadoutDigitalBody] in `DashboardScreen.kt`) sits correctly inside the ordinary tile shell
 * (threshold background, corner radius, padding) rather than just looking right in isolation.
 *
 * [INSTANT_MPG_PID_ID] is swap-only (absent from [DASHBOARD_PIDS]/the default grid — see
 * `GaugeCatalog.kt`), so these captures place it explicitly via a custom [GridEngine.repack]
 * layout, the same technique `GaugeRenderStyleScreenshotTest#captureCompact` already uses for a
 * non-default arrangement.
 *
 * Same "captureRoboImage no-ops outside the dedicated Roborazzi tasks" note as
 * `DashboardScreenshotTest` applies here — see its KDoc.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MpgTileScreenshotTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `MPG tile WITH a day-average - instant value big, avg line small underneath`() {
        capture("mpg_tile_with_day_avg_landscape.png", dayAvgMpg = DAY_AVG_VALUE)
    }

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `MPG tile with NO day-average yet - only the instant value, no secondary line`() {
        capture("mpg_tile_no_day_avg_landscape.png", dayAvgMpg = null)
    }

    @Config(qualifiers = "w360dp-h640dp-port")
    @Test
    fun `MPG tile WITH a day-average, portrait`() {
        capture("mpg_tile_with_day_avg_portrait.png", dayAvgMpg = DAY_AVG_VALUE)
    }

    // A squeezed 1x1 cell — same "legible at the smallest tile size" bar
    // `GaugeRenderStyleScreenshotTest#captureCompact` holds every other style to (OBD-72).
    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `MPG tile WITH a day-average, compact 1x1 tile alongside three other gauges`() {
        val now = Instant.EPOCH
        val readings = readingsFor(dayAvgMpg = DAY_AVG_VALUE, now = now)
        val grid =
            GridEngine.repack(
                columns = GRID_CANONICAL_COLUMNS,
                ordered =
                    listOf(
                        GridPlacement(INSTANT_MPG_PID_ID, 0, 0),
                        GridPlacement(PidIds.COOLANT, 0, 0),
                        GridPlacement(PidIds.OIL_TEMP, 0, 0),
                        GridPlacement(PidIds.TRANS_TEMP, 0, 0),
                        GridPlacement(PidIds.BOOST, 0, 0),
                    ),
            )
        composeTestRule.setContent {
            ObdGaugeTheme {
                GaugeDashboard(
                    toDashboardUiState(readings, LinkState.Ready, now),
                    gridLayoutsByColumns = mapOf(GRID_CANONICAL_COLUMNS to grid),
                    dangerPulseEnabled = false,
                )
            }
        }
        composeTestRule.onRoot().captureRoboImage(SCREENSHOT_DIR + "mpg_tile_compact_landscape.png")
    }

    private fun capture(
        fileName: String,
        dayAvgMpg: Double?,
    ) {
        val now = Instant.EPOCH
        val readings = readingsFor(dayAvgMpg, now)
        val grid =
            GridEngine.repack(
                columns = GRID_CANONICAL_COLUMNS,
                ordered =
                    listOf(
                        GridPlacement(INSTANT_MPG_PID_ID, 0, 0),
                        GridPlacement(PidIds.COOLANT, 0, 0),
                        GridPlacement(PidIds.OIL_TEMP, 0, 0),
                        GridPlacement(PidIds.TRANS_TEMP, 0, 0),
                    ),
            )
        composeTestRule.setContent {
            ObdGaugeTheme {
                GaugeDashboard(
                    toDashboardUiState(readings, LinkState.Ready, now),
                    gridLayoutsByColumns = mapOf(GRID_CANONICAL_COLUMNS to grid),
                    dangerPulseEnabled = false,
                )
            }
        }
        composeTestRule.onRoot().captureRoboImage(SCREENSHOT_DIR + fileName)
    }

    private fun readingsFor(
        dayAvgMpg: Double?,
        now: Instant,
    ): Map<String, Reading> =
        buildMap {
            put(INSTANT_MPG_PID_ID, Reading(INSTANT_MPG_PID_ID, INSTANT_MPG_VALUE, now, stale = false))
            put(PidIds.COOLANT, Reading(PidIds.COOLANT, SAFE_COOLANT, now, stale = false))
            put(PidIds.TRANS_TEMP, Reading(PidIds.TRANS_TEMP, SAFE_TRANS, now, stale = false))
            put(PidIds.OIL_TEMP, Reading(PidIds.OIL_TEMP, SAFE_OIL, now, stale = false))
            put(PidIds.BOOST, Reading(PidIds.BOOST, SAFE_BOOST, now, stale = false))
            if (dayAvgMpg != null) {
                put(DAY_AVG_MPG_PID_ID, Reading(DAY_AVG_MPG_PID_ID, dayAvgMpg, now, stale = false))
            }
        }

    private companion object {
        // Same path-resolution note as DashboardScreenshotTest.SCREENSHOT_DIR.
        const val SCREENSHOT_DIR = "src/testDemo/screenshots/"

        const val INSTANT_MPG_VALUE = 28.4
        const val DAY_AVG_VALUE = 24.6
        const val SAFE_COOLANT = 180.0
        const val SAFE_TRANS = 180.0
        const val SAFE_OIL = 200.0
        const val SAFE_BOOST = 8.0
    }
}
