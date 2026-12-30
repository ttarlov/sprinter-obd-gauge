package com.revel.obdgauge.app.recording

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.revel.obdgauge.app.ui.theme.ObdGaugeTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.util.Locale
import java.util.TimeZone

/** OBD-70 Roborazzi refs: the Recordings screen, empty and populated. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecordingsScreenshotTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    // OBD-94: the Recordings screen formats session timestamps in the JVM default timezone/locale.
    // The committed refs were recorded in Mountain time (US locale), so pin both for this test —
    // otherwise verifyRoborazzi fails by a one-hour text shift on any machine not set to Mountain
    // (e.g. a Pacific-time laptop). Captured and restored so no other test inherits the override.
    private val originalTimeZone: TimeZone = TimeZone.getDefault()
    private val originalLocale: Locale = Locale.getDefault()

    @Before
    fun pinTimeZoneAndLocale() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Denver"))
        Locale.setDefault(Locale.US)
    }

    @After
    fun restoreTimeZoneAndLocale() {
        TimeZone.setDefault(originalTimeZone)
        Locale.setDefault(originalLocale)
    }

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `recordings screen, empty`() {
        composeTestRule.setContent {
            ObdGaugeTheme {
                RecordingsScreen(sessions = emptyList(), onShare = {}, onDelete = {}, onBack = {})
            }
        }

        composeTestRule.onRoot().captureRoboImage(SCREENSHOT_DIR + "recordings_empty.png")
    }

    @Config(qualifiers = "w800dp-h360dp-land")
    @Test
    fun `recordings screen, populated`() {
        composeTestRule.setContent {
            ObdGaugeTheme {
                RecordingsScreen(sessions = sampleSessions(), onShare = {}, onDelete = {}, onBack = {})
            }
        }

        composeTestRule.onRoot().captureRoboImage(SCREENSHOT_DIR + "recordings_populated.png")
    }

    private fun sampleSessions(): List<RecordingSummary> =
        listOf(
            RecordingSummary(
                SessionIndexEntry(
                    file = "obdlog_2026-08-18_2207.csv",
                    startedAt = Instant.parse("2026-08-19T04:07:58Z"),
                    endedAt = Instant.parse("2026-08-19T04:23:12Z"),
                    rows = 914,
                    pidCount = 5,
                ),
                sizeBytes = 84_200,
            ),
            RecordingSummary(
                SessionIndexEntry(
                    file = "obdlog_2026-08-17_1830.csv",
                    startedAt = Instant.parse("2026-08-18T00:30:00Z"),
                    endedAt = Instant.parse("2026-08-18T00:41:20Z"),
                    rows = 680,
                    pidCount = 5,
                ),
                sizeBytes = 61_500,
            ),
        )

    private companion object {
        const val SCREENSHOT_DIR = "src/testDemo/screenshots/"
    }
}
