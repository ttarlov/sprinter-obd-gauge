package com.revel.obdgauge.app.van

import java.util.Locale
import kotlin.math.roundToInt

// OBD-97: number formatting; null is always [VAN_NO_VALUE], never zero.

private const val COORD_DECIMALS = 5

fun formatDecimal(
    value: Double?,
    decimals: Int = 1,
): String = if (value == null) VAN_NO_VALUE else String.format(Locale.US, "%.${decimals}f", value)

/** "13.10 V"; null → [VAN_NO_VALUE] with no unit dangling after it. */
fun formatVolts(
    volts: Double?,
    decimals: Int,
): String = if (volts == null) VAN_NO_VALUE else "${formatDecimal(volts, decimals)} V"

fun formatWhole(value: Double?): String = if (value == null) VAN_NO_VALUE else value.roundToInt().toString()

internal fun errorText(error: VanError?): String? =
    when (error) {
        null -> null
        VanError.UNAUTHORIZED -> "Token rejected — check Settings"
        VanError.NETWORK -> "Can't reach the tracker. Check your connection."
        VanError.BAD_VERSION -> "The tracker sent a newer data format than this app understands. Update the app."
    }

internal fun degrees(tempF: Double?): String = if (tempF == null) VAN_NO_VALUE else "${formatWhole(tempF)}°F"

internal fun formatCoords(
    lat: Double,
    lon: Double,
): String = "${formatDecimal(lat, COORD_DECIMALS)}, ${formatDecimal(lon, COORD_DECIMALS)}"
