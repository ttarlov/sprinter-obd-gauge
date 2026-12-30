package com.revel.obdgauge.app.van.widget

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.revel.obdgauge.app.van.VanBattery
import com.revel.obdgauge.app.van.VanCabin
import com.revel.obdgauge.app.van.VanForecast
import com.revel.obdgauge.app.van.VanFridge
import com.revel.obdgauge.app.van.VanStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VanWidgetFieldsTest {
    @Test
    fun `fresh widget gets the defaults`() {
        assertEquals(VanWidgetField.DEFAULTS, VanWidgetFieldSelection.read(mutablePreferencesOf()))
        assertEquals(
            setOf(
                VanWidgetField.PLACE,
                VanWidgetField.AMPS,
                VanWidgetField.STARTER,
                VanWidgetField.FRIDGE,
                VanWidgetField.MAP,
            ),
            VanWidgetField.DEFAULTS,
        )
    }

    @Test
    fun `selection round-trips through widget state, including empty`() {
        val chosen = setOf(VanWidgetField.VOLTS, VanWidgetField.FORECAST, VanWidgetField.MAP)
        val prefs = mutablePreferencesOf(VanWidgetFieldSelection.KEY to VanWidgetFieldSelection.encode(chosen))
        assertEquals(chosen, VanWidgetFieldSelection.read(prefs))
        val none = mutablePreferencesOf(VanWidgetFieldSelection.KEY to VanWidgetFieldSelection.encode(emptySet()))
        assertEquals(emptySet<VanWidgetField>(), VanWidgetFieldSelection.read(none))
    }

    @Test
    fun `two widgets keep independent selections`() {
        val a =
            mutablePreferencesOf(
                VanWidgetFieldSelection.KEY to VanWidgetFieldSelection.encode(setOf(VanWidgetField.CABIN)),
            )
        val b =
            mutablePreferencesOf(
                VanWidgetFieldSelection.KEY to VanWidgetFieldSelection.encode(setOf(VanWidgetField.VOLTS)),
            )
        assertEquals(setOf(VanWidgetField.CABIN), VanWidgetFieldSelection.read(a))
        assertEquals(setOf(VanWidgetField.VOLTS), VanWidgetFieldSelection.read(b))
    }

    @Test
    fun `unknown ids are ignored and toggle flips membership`() {
        assertEquals(setOf(VanWidgetField.CABIN), VanWidgetFieldSelection.decode("bogus,cabin"))
        val on = VanWidgetFieldSelection.toggle(emptySet(), VanWidgetField.HUMIDITY)
        assertEquals(setOf(VanWidgetField.HUMIDITY), on)
        assertEquals(emptySet<VanWidgetField>(), VanWidgetFieldSelection.toggle(on, VanWidgetField.HUMIDITY))
    }

    @Test
    fun `fields map to Van screen formatting, null is a dash`() {
        val status =
            VanStatus(
                battery = VanBattery(volts = 13.1, consumedAh = -45.3, starter = 12.7),
                fridge = VanFridge(tempF = 37.0),
                cabin = VanCabin(tempF = 68.4, rh = 41.2),
                forecast = VanForecast(noSunDays = 2.5),
            )

        fun value(f: VanWidgetField) = fieldCell(f, status)?.value
        assertEquals("13.10 V", value(VanWidgetField.VOLTS))
        assertEquals("-45.3 Ah", value(VanWidgetField.CONSUMED_AH))
        assertEquals("68°F", value(VanWidgetField.CABIN))
        assertEquals("41%", value(VanWidgetField.HUMIDITY))
        assertEquals("≈ 2.5 days without sun", value(VanWidgetField.FORECAST))
        assertEquals("12.7 V", value(VanWidgetField.STARTER))
        assertEquals("37°F", value(VanWidgetField.FRIDGE))
        val empty = VanStatus()
        assertEquals("—", fieldCell(VanWidgetField.VOLTS, empty)?.value)
        assertEquals("—", fieldCell(VanWidgetField.HUMIDITY, empty)?.value)
        assertEquals("—", fieldCell(VanWidgetField.FORECAST, empty)?.value)
        assertNull(fieldCell(VanWidgetField.PLACE, status))
        assertNull(fieldCell(VanWidgetField.MAP, status))
    }

    @Test
    fun `short amps drops the state word`() {
        assertEquals("−3.2 A", shortAmps(-3.2))
        assertEquals("+8.1 A", shortAmps(8.1))
        assertEquals("0.0 A", shortAmps(0.0))
        assertEquals("—", shortAmps(null))
    }
}
