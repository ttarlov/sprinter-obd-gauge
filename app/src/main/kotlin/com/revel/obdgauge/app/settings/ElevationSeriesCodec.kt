package com.revel.obdgauge.app.settings

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.revel.obdgauge.app.speed.ELEVATION_SERIES_MAX_POINTS
import com.revel.obdgauge.app.speed.ElevationSeries

// OBD-93: [AppSettings.dayElevationSeries] encoding, split out of SettingsCodec.kt for the same
// reason PreflightChecklistCodec.kt is (per-file function count, and the format lives next to what
// it encodes). Format: "bucketSeconds|ft,ft,ft" — at most ELEVATION_SERIES_MAX_POINTS whole-feet
// ints, so the worst case is ~120 x 7 chars (~1 KB) however long the day runs.

private const val HEADER_SEPARATOR = "|"
private const val POINT_SEPARATOR = ","

internal val KEY_DAY_ELEVATION_SERIES = stringPreferencesKey("day_elevation_series")
internal val KEY_DAY_ELEVATION_LAST_ACTIVITY_MILLIS = longPreferencesKey("day_elevation_last_activity_millis")

internal fun encodeElevationSeries(series: ElevationSeries): String =
    series.bucketSeconds.toString() + HEADER_SEPARATOR + series.feet.joinToString(POINT_SEPARATOR)

/**
 * Malformed header → an empty default series (never throws). Malformed points are skipped, and an
 * over-cap string keeps only the newest [ELEVATION_SERIES_MAX_POINTS] — the cap is enforced here,
 * not trusted from disk.
 */
internal fun decodeElevationSeries(raw: String): ElevationSeries {
    val header = raw.substringBefore(HEADER_SEPARATOR, missingDelimiterValue = "")
    val bucketSeconds = header.toIntOrNull()?.takeIf { it > 0 } ?: return ElevationSeries()
    val feet =
        raw
            .substringAfter(HEADER_SEPARATOR)
            .split(POINT_SEPARATOR)
            .mapNotNull { it.toIntOrNull() }
            .takeLast(ELEVATION_SERIES_MAX_POINTS)
    return ElevationSeries(bucketSeconds, feet)
}

/**
 * [AppSettings.dayElevationSeries]/[AppSettings.dayElevationLastActivityMillis], decoded in their
 * own step and called from [decodeAppSettings]'s `.let` chain (see [applyPreflightChecklist] for
 * why the groups are split out). Absent → each field's own default, per-field.
 */
internal fun applyElevationSeries(
    settings: AppSettings,
    preferences: Preferences,
    defaults: AppSettings,
): AppSettings =
    settings.copy(
        dayElevationSeries =
            preferences[KEY_DAY_ELEVATION_SERIES]?.let(::decodeElevationSeries) ?: defaults.dayElevationSeries,
        dayElevationLastActivityMillis =
            preferences[KEY_DAY_ELEVATION_LAST_ACTIVITY_MILLIS] ?: defaults.dayElevationLastActivityMillis,
    )

internal fun encodeElevationFields(
    settings: AppSettings,
    preferences: MutablePreferences,
) {
    preferences[KEY_DAY_ELEVATION_SERIES] = encodeElevationSeries(settings.dayElevationSeries)
    preferences[KEY_DAY_ELEVATION_LAST_ACTIVITY_MILLIS] = settings.dayElevationLastActivityMillis
}
