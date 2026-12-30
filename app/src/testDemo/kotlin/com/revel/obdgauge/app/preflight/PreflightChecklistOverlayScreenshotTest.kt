package com.revel.obdgauge.app.preflight

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import com.revel.obdgauge.app.settings.DEFAULT_PREFLIGHT_ITEMS
import com.revel.obdgauge.app.ui.theme.ObdGaugeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * OBD-91 Roborazzi refs: the preflight checklist overlay — all-red (fresh show), some-green (one
 * item tapped), and the dim backdrop + "✕" visible in both. Rendered directly (not through
 * `GaugeDashboard`/`MainActivity`) over a plain colored `Surface` standing in for the gauge grid —
 * the scrim's dim and the card itself are what these references pin, not the real dashboard
 * content behind it (that's `DashboardScreenshotTest`'s job, and the API-31+ blur layered on top
 * by `MainActivity` is a device-only bonus effect Robolectric can't meaningfully capture anyway —
 * see `PreflightChecklistController`'s KDoc on "dim is load-bearing, blur is bonus").
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreflightChecklistOverlayScreenshotTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `preflight checklist, all items red`() {
        composeTestRule.setContent {
            ObdGaugeTheme {
                DashboardStandIn()
                PreflightChecklistOverlay(items = DEFAULT_PREFLIGHT_ITEMS, onDismiss = {})
            }
        }

        composeTestRule.onRoot().captureRoboImage(SCREENSHOT_DIR + "preflight_checklist_all_red.png")
    }

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `preflight checklist, one item checked green`() {
        composeTestRule.setContent {
            ObdGaugeTheme {
                DashboardStandIn()
                PreflightChecklistOverlay(items = DEFAULT_PREFLIGHT_ITEMS, onDismiss = {})
            }
        }

        composeTestRule.onNodeWithTag("preflight-item-check-cabinets").performTouchInput { click() }
        composeTestRule.waitForIdle()

        composeTestRule.onRoot().captureRoboImage(SCREENSHOT_DIR + "preflight_checklist_one_checked.png")
    }

    /** A plain filled Surface standing in for the gauge grid — see this file's own class KDoc. */
    @Composable
    private fun DashboardStandIn() {
        Surface(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {}
    }

    private companion object {
        const val SCREENSHOT_DIR = "src/testDemo/screenshots/"
    }
}
