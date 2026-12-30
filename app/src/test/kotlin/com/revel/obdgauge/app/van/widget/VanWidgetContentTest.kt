package com.revel.obdgauge.app.van.widget

import android.content.Intent
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.testing.unit.GlanceAppWidgetUnitTest
import androidx.glance.appwidget.testing.unit.hasStartActivityClickAction
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.revel.obdgauge.app.van.CachedVanStatus
import com.revel.obdgauge.app.van.VanBattery
import com.revel.obdgauge.app.van.VanFridge
import com.revel.obdgauge.app.van.VanLocation
import com.revel.obdgauge.app.van.VanStatus
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class VanWidgetContentTest {
    private val now = Instant.parse("2026-10-18T18:00:00Z")
    private val compact = DpSize(110.dp, 40.dp)
    private val large = DpSize(250.dp, 110.dp)
    private val actions = VanWidgetActions(actionStartActivity(Intent("open")), actionStartActivity(Intent("maps")))

    private fun status(minutesAgo: Long?) =
        VanStatus(
            checkedInAt = minutesAgo?.let { now.minusSeconds(it * 60) },
            location = VanLocation(lat = 39.06, lon = -108.55, place = "Grand Junction, CO"),
            battery = VanBattery(soc = 78.0, amps = -3.2, starter = 12.7),
            fridge = VanFridge(tempF = 37.0),
        )

    private fun data(
        minutesAgo: Long? = 12,
        failed: Boolean = false,
        status: VanStatus = status(minutesAgo),
    ) = VanWidgetState.Data(CachedVanStatus(status, now.toEpochMilli()), failed, now)

    private fun render(
        state: VanWidgetState,
        size: DpSize,
        layout: VanWidgetLayout,
        assertions: GlanceAppWidgetUnitTest.() -> Unit,
    ) = runGlanceAppWidgetUnitTest {
        setAppWidgetSize(size)
        provideComposable { VanWidgetContent(state, layout, actions) }
        assertions()
    }

    @Test
    fun `compact shows SoC and age`() =
        render(data(), compact, VanWidgetLayout.COMPACT) {
            onNode(hasText("78%")).assertExists()
            onNode(hasText("12m")).assertExists()
        }

    @Test
    fun `large shows place, signed amps, starter volts and fridge`() =
        render(data(), large, VanWidgetLayout.LARGE) {
            onNode(hasText("Grand Junction, CO")).assertExists()
            onNode(hasText("78%")).assertExists()
            onNode(hasText("−3.2 A")).assertExists()
            onNode(hasText("12.7 V")).assertExists()
            onNode(hasText("37°F")).assertExists()
            onNode(hasText("12m")).assertExists()
        }

    @Test
    fun `stale cache shows its real age in both sizes`() {
        for ((size, layout) in listOf(compact to VanWidgetLayout.COMPACT, large to VanWidgetLayout.LARGE)) {
            render(data(minutesAgo = 7 * 60 + 20), size, layout) { onNode(hasText("7h 20m")).assertExists() }
        }
    }

    @Test
    fun `error with a cache still shows the cached values`() {
        for ((size, layout) in listOf(compact to VanWidgetLayout.COMPACT, large to VanWidgetLayout.LARGE)) {
            render(data(failed = true), size, layout) {
                onNode(hasText("78%")).assertExists()
                onNode(hasText("12m")).assertExists()
            }
        }
    }

    @Test
    fun `null readings render as a dash, never zero`() {
        val empty = VanStatus(checkedInAt = now.minusSeconds(60 * 30L))
        render(data(status = empty), large, VanWidgetLayout.LARGE) {
            // place, SoC, amps, starter, fridge
            onAllNodes(hasText("—")).assertCountEquals(5)
            onNode(hasText("0%")).assertDoesNotExist()
        }
    }

    @Test
    fun `place name taps to Maps, the rest of the widget opens the app`() =
        render(data(), large, VanWidgetLayout.LARGE) {
            onNode(hasText("Grand Junction, CO") and hasStartActivityClickAction(Intent("maps"))).assertExists()
            onNode(hasText("78%")).assertExists()
        }

    @Test
    fun `no token says set up in app`() {
        for ((size, layout) in listOf(compact to VanWidgetLayout.COMPACT, large to VanWidgetLayout.LARGE)) {
            render(VanWidgetState.NeedsSetup, size, layout) { onNode(hasText("Set up in app")).assertExists() }
        }
    }

    @Test
    fun `never fetched renders a dash`() {
        for ((size, layout) in listOf(compact to VanWidgetLayout.COMPACT, large to VanWidgetLayout.LARGE)) {
            render(VanWidgetState.NoData, size, layout) { onNode(hasText("—")).assertExists() }
        }
    }

    private val allExtras =
        VanStatus(
            checkedInAt = now.minusSeconds(12 * 60L),
            location = VanLocation(lat = 39.06, lon = -108.55, place = "Grand Junction, CO"),
            battery = VanBattery(soc = 78.0, volts = 13.1, amps = -3.2, starter = 12.7, consumedAh = -45.3),
            forecast =
                com.revel.obdgauge.app.van
                    .VanForecast(sustainable = true),
            fridge = VanFridge(tempF = 37.0),
            cabin =
                com.revel.obdgauge.app.van
                    .VanCabin(tempF = 68.0, rh = 41.0),
        )

    private fun mapBitmap() = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)

    private fun renderConfigured(
        config: VanWidgetConfig,
        map: android.graphics.Bitmap?,
        assertions: GlanceAppWidgetUnitTest.() -> Unit,
    ) = runGlanceAppWidgetUnitTest {
        setAppWidgetSize(DpSize(250.dp, 170.dp))
        provideComposable { VanWidgetContent(data(status = allExtras), VanWidgetLayout.LARGE, actions, config, map) }
        assertions()
    }

    @Test
    fun `large shows the chosen extra fields and hides the unchosen ones`() =
        renderConfigured(
            VanWidgetConfig(
                setOf(VanWidgetField.VOLTS, VanWidgetField.CABIN, VanWidgetField.HUMIDITY, VanWidgetField.FORECAST),
            ),
            map = null,
        ) {
            onNode(hasText("13.10 V")).assertExists()
            onNode(hasText("68°F")).assertExists()
            onNode(hasText("41%")).assertExists()
            onNode(hasText("Sustainable")).assertExists()
            onNode(hasText("12.7 V")).assertDoesNotExist() // starter not chosen
            onNode(hasText("Grand Junction, CO")).assertDoesNotExist() // place not chosen
            onNode(hasText("78%")).assertExists() // SoC is always on
        }

    @Test
    fun `map image shows only when chosen and cached`() {
        val mapDescription =
            androidx.glance.testing.unit
                .hasContentDescription("Map of the van's last location")
        renderConfigured(VanWidgetConfig(), mapBitmap()) { onNode(mapDescription).assertExists() }
        renderConfigured(VanWidgetConfig(), null) { onNode(mapDescription).assertDoesNotExist() }
        renderConfigured(VanWidgetConfig(VanWidgetField.DEFAULTS - VanWidgetField.MAP), mapBitmap()) {
            onNode(mapDescription).assertDoesNotExist()
        }
    }

    @Test
    fun `compact ignores the map and field choices`() =
        runGlanceAppWidgetUnitTest {
            setAppWidgetSize(compact)
            provideComposable {
                VanWidgetContent(
                    data(status = allExtras),
                    VanWidgetLayout.COMPACT,
                    actions,
                    VanWidgetConfig(emptySet()),
                    mapBitmap(),
                )
            }
            onNode(hasText("78%")).assertExists()
            onNode(hasText("12m")).assertExists()
        }
}
