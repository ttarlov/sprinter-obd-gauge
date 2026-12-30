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
 * OBD-96's Roborazzi references for the fuel-level tile in all four render styles, each with a LOW
 * (red / crying, 8 %) and a HEALTHY (green / happy, 72 %) sample so the low-is-bad band inversion is
 * visually pinned: the needle's RED arc sits at the LOW end of the dial, the bar-arc's low segments
 * are red, and the FACE cries as the tank empties. DIGITAL and the numeric styles also show the
 * "~NNN mi" range line (24.5 gal x 18 mpg day-average); FACE omits it by design.
 *
 * Fuel is swap-only (absent from the default grid), so each capture places it explicitly via
 * [GridEngine.repack], the same technique `MpgTileScreenshotTest` uses. The add-palette entry is
 * pinned by `GaugePickerScreenshotTest`'s `gauge_add_palette.png`, which now lists the Fuel mini-card.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FuelTileScreenshotTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `fuel digital, low`() {
        capture("fuel_digital_low_landscape.png", GaugeRenderStyle.DIGITAL, LOW_FUEL)
    }

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `fuel digital, healthy`() {
        capture("fuel_digital_healthy_landscape.png", GaugeRenderStyle.DIGITAL, HEALTHY_FUEL)
    }

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `fuel needle, low - red zone at the low end`() {
        capture("fuel_needle_low_landscape.png", GaugeRenderStyle.NEEDLE, LOW_FUEL)
    }

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `fuel needle, healthy`() {
        capture("fuel_needle_healthy_landscape.png", GaugeRenderStyle.NEEDLE, HEALTHY_FUEL)
    }

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `fuel bar-arc, low`() {
        capture("fuel_bar_arc_low_landscape.png", GaugeRenderStyle.BAR_ARC, LOW_FUEL)
    }

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `fuel bar-arc, healthy`() {
        capture("fuel_bar_arc_healthy_landscape.png", GaugeRenderStyle.BAR_ARC, HEALTHY_FUEL)
    }

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `fuel face, low - crying`() {
        capture("fuel_face_low_landscape.png", GaugeRenderStyle.FACE, LOW_FUEL)
    }

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `fuel face, healthy - happy`() {
        capture("fuel_face_healthy_landscape.png", GaugeRenderStyle.FACE, HEALTHY_FUEL)
    }

    private fun capture(
        fileName: String,
        style: GaugeRenderStyle,
        fuelPercent: Double,
    ) {
        val now = Instant.EPOCH
        val readings =
            mapOf(
                FUEL_LEVEL_PID_ID to Reading(FUEL_LEVEL_PID_ID, fuelPercent, now, stale = false),
                DAY_AVG_MPG_PID_ID to Reading(DAY_AVG_MPG_PID_ID, DAY_AVG_MPG, now, stale = false),
                PidIds.COOLANT to Reading(PidIds.COOLANT, SAFE_COOLANT, now, stale = false),
                PidIds.TRANS_TEMP to Reading(PidIds.TRANS_TEMP, SAFE_TRANS, now, stale = false),
                PidIds.OIL_TEMP to Reading(PidIds.OIL_TEMP, SAFE_OIL, now, stale = false),
            )
        val grid =
            GridEngine.repack(
                columns = GRID_CANONICAL_COLUMNS,
                ordered =
                    listOf(
                        GridPlacement(FUEL_LEVEL_PID_ID, 0, 0),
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
                    renderStyles = mapOf(FUEL_LEVEL_PID_ID to style),
                    dangerPulseEnabled = false,
                )
            }
        }
        composeTestRule.onRoot().captureRoboImage(SCREENSHOT_DIR + fileName)
    }

    private companion object {
        const val SCREENSHOT_DIR = "src/testDemo/screenshots/"
        const val LOW_FUEL = 8.0
        const val HEALTHY_FUEL = 72.0
        const val DAY_AVG_MPG = 18.0
        const val SAFE_COOLANT = 180.0
        const val SAFE_TRANS = 180.0
        const val SAFE_OIL = 200.0
    }
}
