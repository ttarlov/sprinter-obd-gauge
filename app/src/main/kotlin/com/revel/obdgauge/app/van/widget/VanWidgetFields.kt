package com.revel.obdgauge.app.van.widget

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.revel.obdgauge.app.van.VAN_NO_VALUE
import com.revel.obdgauge.app.van.VanStatus
import com.revel.obdgauge.app.van.degrees
import com.revel.obdgauge.app.van.forecastLine
import com.revel.obdgauge.app.van.formatAmps
import com.revel.obdgauge.app.van.formatDecimal
import com.revel.obdgauge.app.van.formatVolts
import com.revel.obdgauge.app.van.formatWhole

// OBD-101: which extra readings a widget shows. SoC, its bar and the age dot are always on (they are the
// "is this alive" signal); everything else is a per-widget choice stored in Glance state.

enum class VanWidgetField(
    val id: String,
    val label: String,
    val default: Boolean,
) {
    PLACE("place", "Place name", true),
    AMPS("amps", "Charge / discharge current", true),
    STARTER("starter", "Starter battery", true),
    FRIDGE("fridge", "Fridge temperature", true),
    VOLTS("volts", "House battery volts", false),
    CONSUMED_AH("consumed_ah", "Consumed amp-hours", false),
    CABIN("cabin", "Cabin temperature", false),
    HUMIDITY("rh", "Cabin humidity", false),
    FORECAST("forecast", "Power forecast", false),
    MAP("map", "Map snapshot", true),
    ;

    companion object {
        val DEFAULTS: Set<VanWidgetField> = entries.filterTo(linkedSetOf()) { it.default }
    }
}

/** Per-widget selection, round-tripped through the widget's own Glance [Preferences]. */
object VanWidgetFieldSelection {
    val KEY = stringPreferencesKey("van_widget_fields")

    /** Absent key = fresh widget → defaults. A present-but-empty value is a deliberate "nothing extra". */
    fun read(prefs: Preferences): Set<VanWidgetField> = decode(prefs[KEY])

    fun decode(raw: String?): Set<VanWidgetField> {
        if (raw == null) return VanWidgetField.DEFAULTS
        val ids = raw.split(',').filter { it.isNotBlank() }.toSet()
        return VanWidgetField.entries.filterTo(linkedSetOf()) { it.id in ids }
    }

    fun encode(fields: Set<VanWidgetField>): String =
        VanWidgetField.entries
            .filter {
                it in fields
            }.joinToString(",") { it.id }

    fun toggle(
        fields: Set<VanWidgetField>,
        field: VanWidgetField,
    ): Set<VanWidgetField> = if (field in fields) fields - field else fields + field
}

/** What a widget renders: the chosen fields (the map additionally needs a cached image). */
data class VanWidgetConfig(
    val fields: Set<VanWidgetField> = VanWidgetField.DEFAULTS,
)

/** Label + value for a grid cell. Values come from the Van screen's own formatters; null → "—". */
data class VanFieldCell(
    val field: VanWidgetField,
    val label: String,
    val value: String,
)

/** Field → display mapping (pure). PLACE/AMPS/MAP are laid out specially, so they have no cell here. */
fun fieldCell(
    field: VanWidgetField,
    status: VanStatus,
): VanFieldCell? {
    val value =
        when (field) {
            VanWidgetField.STARTER -> "Starter" to formatVolts(status.battery.starter, decimals = 1)
            VanWidgetField.FRIDGE -> "Fridge" to degrees(status.fridge.tempF)
            VanWidgetField.VOLTS -> "House" to formatVolts(status.battery.volts, decimals = 2)
            VanWidgetField.CONSUMED_AH ->
                "Used" to (status.battery.consumedAh?.let { "${formatDecimal(it, 1)} Ah" } ?: VAN_NO_VALUE)
            VanWidgetField.CABIN -> "Cabin" to degrees(status.cabin.tempF)
            VanWidgetField.HUMIDITY ->
                "Humidity" to (status.cabin.rh?.let { "${formatWhole(it)}%" } ?: VAN_NO_VALUE)
            VanWidgetField.FORECAST -> "Forecast" to (forecastLine(status.forecast) ?: VAN_NO_VALUE)
            VanWidgetField.PLACE, VanWidgetField.AMPS, VanWidgetField.MAP -> return null
        }
    return VanFieldCell(field, value.first, value.second)
}

/** "−3.2 A discharging" → "−3.2 A" for tight rows (derived from [formatAmps], not re-implemented). */
fun shortAmps(amps: Double?): String {
    val full = formatAmps(amps)
    return if (full == VAN_NO_VALUE) full else full.substringBefore(" A") + " A"
}
