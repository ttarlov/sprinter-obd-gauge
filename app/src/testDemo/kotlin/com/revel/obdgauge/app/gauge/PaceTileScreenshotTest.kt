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
 * OBD-102's Roborazzi reference for the paceometer numeric tile at a representative 70 mph highway
 * reading (pace 8.6, +5 mph time delta, fuel trade). Same real-[GaugeDashboard] discipline and
 * "captureRoboImage no-ops outside the Roborazzi tasks" note as [MpgTileScreenshotTest].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaceTileScreenshotTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `pace tile at 70 mph - pace big, time delta mid, fuel trade small`() {
        capture("pace_tile_70mph_landscape.png")
    }

    private fun capture(fileName: String) {
        val now = Instant.EPOCH

        fun reading(
            id: String,
            value: Double,
        ) = Reading(id, value, now, stale = false)
        val readings =
            mapOf(
                PACE_PID_ID to reading(PACE_PID_ID, 600.0 / 70.0),
                INSTANT_MPG_PID_ID to reading(INSTANT_MPG_PID_ID, 19.0),
                PidIds.COOLANT to reading(PidIds.COOLANT, 180.0),
                PidIds.TRANS_TEMP to reading(PidIds.TRANS_TEMP, 180.0),
                PidIds.OIL_TEMP to reading(PidIds.OIL_TEMP, 200.0),
            )
        val grid =
            GridEngine.repack(
                columns = GRID_CANONICAL_COLUMNS,
                ordered =
                    listOf(
                        GridPlacement(PACE_PID_ID, 0, 0),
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
        composeTestRule.onRoot().captureRoboImage("src/testDemo/screenshots/$fileName")
    }
}
