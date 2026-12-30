package com.revel.obdgauge.app.van

import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// OBD-97: the Van screen's pure display rules — thresholds, labels, and formatting — kept out of
// the composables so each rule is a JVM unit test (VanPresentationTest). Null in → em dash / null
// out; nothing here ever turns a missing reading into 0.

/** Rendered in place of any value the tracker has no fresh reading for. */
const val VAN_NO_VALUE = "—"

/** U+2212, not a hyphen-minus — matches the "−3.2 A discharging" spec string. */
private const val MINUS = "−"

/** LTE cadence is ~1 h, so 90 min is one missed report; 6 h is a real outage. */
const val VAN_AMBER_AFTER_MINUTES = 90L
const val VAN_RED_AFTER_HOURS = 6L
val VAN_AMBER_AFTER: Duration = Duration.ofMinutes(VAN_AMBER_AFTER_MINUTES)
val VAN_RED_AFTER: Duration = Duration.ofHours(VAN_RED_AFTER_HOURS)

/** Starter battery below this is red (a healthy rested lead-acid/AGM sits ~12.4-12.8 V). */
const val STARTER_RED_BELOW_VOLTS = 12.0

/** Fridge food-safety bands: amber above 40 °F, red at 45 °F and over. */
const val FRIDGE_AMBER_ABOVE_F = 40.0
const val FRIDGE_RED_AT_OR_ABOVE_F = 45.0

/** Below this magnitude (after rounding to 0.1 A) the bank is neither charging nor discharging. */
private const val AMPS_IDLE_BELOW = 0.05

enum class VanLevel { NORMAL, AMBER, RED, UNKNOWN }

/**
 * Liveness from [checkedInAt] — deliberately NOT `fixAt`, which freezes while the van is parked.
 * Strictly greater-than at both boundaries: exactly 90 min is still normal, exactly 6 h is still
 * amber. A missing or future (clock-skew) stamp: missing is [VanLevel.UNKNOWN], future counts as age 0.
 */
fun checkInLevel(
    checkedInAt: Instant?,
    now: Instant,
): VanLevel {
    if (checkedInAt == null) return VanLevel.UNKNOWN
    val age = Duration.between(checkedInAt, now)
    return when {
        age > VAN_RED_AFTER -> VanLevel.RED
        age > VAN_AMBER_AFTER -> VanLevel.AMBER
        else -> VanLevel.NORMAL
    }
}

/** "just now", "12m", "2h 5m", "3d" — a compact age; negative (skew) reads as just now. */
fun formatAge(age: Duration): String {
    val minutes = age.toMinutes()
    return when {
        minutes < 1 -> "just now"
        minutes < MINUTES_PER_HOUR -> "${minutes}m"
        minutes < MINUTES_PER_DAY -> "${minutes / MINUTES_PER_HOUR}h ${minutes % MINUTES_PER_HOUR}m".replace(" 0m", "")
        else -> "${minutes / MINUTES_PER_DAY}d"
    }
}

private const val TENTHS = 10.0
private const val MINUTES_PER_HOUR = 60L
private const val MINUTES_PER_DAY = 24 * 60L

/** "checked in 12m ago" / "checked in just now" / "no check-in time". */
fun checkInLabel(
    checkedInAt: Instant?,
    now: Instant,
): String {
    if (checkedInAt == null) return "no check-in time"
    val age = formatAge(Duration.between(checkedInAt, now))
    return if (age == "just now") "checked in just now" else "checked in $age ago"
}

/** "+8.1 A charging" / "−3.2 A discharging" / "0.0 A idle"; null → [VAN_NO_VALUE]. */
fun formatAmps(amps: Double?): String {
    if (amps == null) return VAN_NO_VALUE
    val magnitude = String.format(Locale.US, "%.1f", abs(amps))
    return when {
        abs(amps) < AMPS_IDLE_BELOW -> "$magnitude A idle"
        amps > 0 -> "+$magnitude A charging"
        else -> "$MINUS$magnitude A discharging"
    }
}

/**
 * The battery card's forecast line: shore power wins (the bank isn't being drawn down), then
 * "Sustainable", then "≈ N days without sun". All absent → null (no line, not a made-up one).
 */
fun forecastLine(forecast: VanForecast): String? =
    when {
        forecast.shorePlugged == true -> "Shore power"
        forecast.sustainable == true -> "Sustainable"
        forecast.noSunDays != null -> "≈ ${formatDays(forecast.noSunDays)} without sun"
        else -> null
    }

private fun formatDays(days: Double): String {
    val rounded = (days * TENTHS).roundToInt() / TENTHS
    val whole = rounded.toInt()
    val text = if (rounded == whole.toDouble()) "$whole" else String.format(Locale.US, "%.1f", rounded)
    return if (rounded == 1.0) "$text day" else "$text days"
}

fun starterLevel(volts: Double?): VanLevel =
    when {
        volts == null -> VanLevel.UNKNOWN
        volts < STARTER_RED_BELOW_VOLTS -> VanLevel.RED
        else -> VanLevel.NORMAL
    }

fun fridgeLevel(tempF: Double?): VanLevel =
    when {
        tempF == null -> VanLevel.UNKNOWN
        tempF >= FRIDGE_RED_AT_OR_ABOVE_F -> VanLevel.RED
        tempF > FRIDGE_AMBER_ABOVE_F -> VanLevel.AMBER
        else -> VanLevel.NORMAL
    }
