package com.revel.obdgauge.app.van

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.revel.obdgauge.app.ui.theme.ObdGaugeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/**
 * OBD-97 Roborazzi refs: the Van screen in normal (the demo fake's canned payload), stale (cached,
 * not live, check-in past 6 h), all-null (every reading missing), and error (401, nothing cached)
 * states. A fixed [now] keeps every "Xm ago" deterministic.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h900dp")
class VanScreenshotTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val now = Instant.parse("2026-10-18T18:00:00Z")

    private fun show(state: VanUiState) {
        composeTestRule.setContent {
            ObdGaugeTheme { VanScreen(state = state, onRefresh = {}, onBack = {}) }
        }
        composeTestRule.onRoot().captureRoboImage(SCREENSHOT_DIR + name)
    }

    private var name = ""

    private fun showFixed(state: VanUiState) {
        composeTestRule.setContent {
            ObdGaugeTheme { VanScreen(state = state, onRefresh = {}, onBack = {}) }
        }
        composeTestRule.onRoot().captureRoboImage(SCREENSHOT_DIR + name)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun `van screen, tablet landscape grid`() {
        name = "van_tablet_landscape.png"
        val status = FakeVanStatusRepository.canned(now)
        showFixed(VanUiState(CachedVanStatus(status, now.toEpochMilli()), now.toEpochMilli(), live = true))
    }

    @Test
    fun `van screen, phone portrait grid`() {
        name = "van_phone_portrait.png"
        val status = FakeVanStatusRepository.canned(now)
        showFixed(VanUiState(CachedVanStatus(status, now.toEpochMilli()), now.toEpochMilli(), live = true))
    }

    @Test
    fun `van screen, normal`() {
        name = "van_normal.png"
        val status = FakeVanStatusRepository.canned(now)
        show(VanUiState(CachedVanStatus(status, now.toEpochMilli()), now.toEpochMilli(), live = true))
    }

    @Test
    fun `van screen, stale cache greyed with age`() {
        name = "van_stale.png"
        val base = FakeVanStatusRepository.canned(now)
        val status = base.copy(checkedInAt = now.minusSeconds(7 * 3600L + 20 * 60))
        val fetchedAt = now.minusSeconds(7 * 3600L).toEpochMilli()
        show(VanUiState(CachedVanStatus(status, fetchedAt), now.toEpochMilli(), live = false, error = VanError.NETWORK))
    }

    @Test
    fun `van screen, every reading null`() {
        name = "van_all_null.png"
        val status = VanStatus(checkedInAt = now.minusSeconds(30 * 60L))
        show(VanUiState(CachedVanStatus(status, now.toEpochMilli()), now.toEpochMilli(), live = true))
    }

    @Test
    fun `van screen, token rejected with no cache`() {
        name = "van_error.png"
        show(VanUiState(cached = null, nowMillis = now.toEpochMilli(), error = VanError.UNAUTHORIZED))
    }

    private companion object {
        const val SCREENSHOT_DIR = "src/testDemo/screenshots/"
    }
}
