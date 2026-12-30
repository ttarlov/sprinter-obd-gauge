package com.revel.obdgauge.app.gauge

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.revel.obdgauge.app.gauge.grid.GridEngine
import com.revel.obdgauge.app.gauge.grid.GridPlacement
import com.revel.obdgauge.app.speed.ElevationSeries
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
import kotlin.math.PI
import kotlin.math.sin

/**
 * OBD-93's Roborazzi references for the elevation tile: the number big, the day sparkline under it.
 * The demo flavor binds no `SpeedSource` (so elevation is a blank `—` tile in the running demo
 * app), so these feed a CANNED day series straight into [toDashboardUiState]'s `elevationSeries`
 * parameter — the same argument `DashboardViewModel` fills from `AppSettings.dayElevationSeries`
 * — rather than faking GPS in the demo DI chain. Placement via a custom [GridEngine.repack]
 * layout, same technique as `MpgTileScreenshotTest`.
 *
 * Same "captureRoboImage no-ops outside the dedicated Roborazzi tasks" note as
 * `DashboardScreenshotTest`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ElevationTileScreenshotTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `elevation tile - number big with the day sparkline underneath`() {
        capture("elevation_tile.png", DAY_SERIES, withNeighbours = true)
        composeTestRule.onNodeWithTag("gauge-$ELEVATION_PID_ID-sparkline").assertIsDisplayed()
    }

    @Config(qualifiers = "w360dp-h640dp-port")
    @Test
    fun `elevation tile, portrait`() {
        capture("elevation_tile_portrait.png", DAY_SERIES, withNeighbours = true)
    }

    // The empty and one-point states render without a line and without crashing.
    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `elevation tile with a brand-new day - zero persisted points, no line yet`() {
        capture("elevation_tile_new_day.png", ElevationSeries(), withNeighbours = false)
    }

    private fun capture(
        fileName: String,
        series: ElevationSeries,
        withNeighbours: Boolean,
    ) {
        val now = Instant.EPOCH
        val readings =
            buildMap {
                put(ELEVATION_PID_ID, Reading(ELEVATION_PID_ID, CURRENT_FEET, now, stale = false))
                put(PidIds.COOLANT, Reading(PidIds.COOLANT, 180.0, now, stale = false))
                put(PidIds.OIL_TEMP, Reading(PidIds.OIL_TEMP, 200.0, now, stale = false))
                put(PidIds.TRANS_TEMP, Reading(PidIds.TRANS_TEMP, 180.0, now, stale = false))
            }
        val ids =
            if (withNeighbours) {
                listOf(ELEVATION_PID_ID, PidIds.COOLANT, PidIds.OIL_TEMP, PidIds.TRANS_TEMP)
            } else {
                listOf(ELEVATION_PID_ID, PidIds.COOLANT)
            }
        val grid = GridEngine.repack(GRID_CANONICAL_COLUMNS, ids.map { GridPlacement(it, 0, 0) })
        composeTestRule.setContent {
            ObdGaugeTheme {
                GaugeDashboard(
                    toDashboardUiState(readings, LinkState.Ready, now, elevationSeries = series),
                    gridLayoutsByColumns = mapOf(GRID_CANONICAL_COLUMNS to grid),
                    dangerPulseEnabled = false,
                )
            }
        }
        composeTestRule.onRoot().captureRoboImage(SCREENSHOT_DIR + fileName)
    }

    private companion object {
        const val SCREENSHOT_DIR = "src/testDemo/screenshots/"
        const val CURRENT_FEET = 10_150.0

        // A deterministic climb from the Front Range foothills toward CURRENT_FEET with a little
        // road ripple (a mid-climb dip included), 96 points at the default 30 s cadence.
        val DAY_SERIES =
            ElevationSeries(
                feet =
                    List(96) { i ->
                        val t = i / 95.0
                        (5_300 + 4_800 * sin(PI / 2 * t) + 150 * sin(PI * t * 9)).toInt()
                    },
            )
    }
}
