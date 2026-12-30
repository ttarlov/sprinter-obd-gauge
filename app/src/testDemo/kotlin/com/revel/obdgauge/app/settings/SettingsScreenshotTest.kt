package com.revel.obdgauge.app.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import com.revel.obdgauge.app.ui.theme.ObdGaugeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * OBD-91 Roborazzi ref: the Settings screen's new "Preflight checklist" section — the enable
 * switch, the three seed default items each with their own Remove button, and the add-item row.
 * Scrolled into view first, same "scroll like a real user" discipline `SettingsScreenTest`'s own
 * KDoc documents for this screen's below-the-fold controls.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreenshotTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `settings screen, preflight checklist section`() {
        composeTestRule.setContent {
            ObdGaugeTheme {
                SettingsScreen(
                    settings = AppSettings(),
                    onSetGaugeVisible = { _, _ -> },
                    onMoveGauge = { _, _ -> },
                    onSetThresholdOverride = { _, _ -> },
                    onResetThresholds = {},
                    onSetUnits = {},
                    onSetKeepScreenOn = {},
                    onSetShowConnectionStatus = {},
                    onSetImmersiveMode = {},
                    onSetPreflightChecklistEnabled = {},
                    onAddPreflightChecklistItem = {},
                    onRemovePreflightChecklistItem = {},
                    onSetPollRate = {},
                    onSetTankCapacityGallons = {},
                    onOpenRecordings = {},
                    onBack = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("preflight-add-item-button").performScrollTo()

        composeTestRule.onRoot().captureRoboImage(SCREENSHOT_DIR + "settings_preflight_section.png")
    }

    private companion object {
        const val SCREENSHOT_DIR = "src/testDemo/screenshots/"
    }
}
