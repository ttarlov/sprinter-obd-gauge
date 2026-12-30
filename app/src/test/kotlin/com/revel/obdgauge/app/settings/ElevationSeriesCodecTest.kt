package com.revel.obdgauge.app.settings

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.revel.obdgauge.app.speed.ELEVATION_SERIES_MAX_POINTS
import com.revel.obdgauge.app.speed.ElevationSeries
import org.junit.Assert.assertEquals
import org.junit.Test

class ElevationSeriesCodecTest {
    @Test
    fun `a series round-trips through the string codec`() {
        val series = ElevationSeries(bucketSeconds = 60, feet = listOf(5000, 5012, -85, 10150))

        assertEquals("60|5000,5012,-85,10150", encodeElevationSeries(series))
        assertEquals(series, decodeElevationSeries(encodeElevationSeries(series)))
    }

    @Test
    fun `an empty series round-trips`() {
        assertEquals(ElevationSeries(), decodeElevationSeries(encodeElevationSeries(ElevationSeries())))
    }

    @Test
    fun `an over-cap string keeps only the newest points`() {
        val raw = "30|" + (1..ELEVATION_SERIES_MAX_POINTS + 50).joinToString(",")

        val decoded = decodeElevationSeries(raw)

        assertEquals(ELEVATION_SERIES_MAX_POINTS, decoded.feet.size)
        assertEquals(ELEVATION_SERIES_MAX_POINTS + 50, decoded.feet.last())
        assertEquals(51, decoded.feet.first())
    }

    @Test
    fun `malformed input degrades without throwing`() {
        assertEquals(ElevationSeries(), decodeElevationSeries(""))
        assertEquals(ElevationSeries(), decodeElevationSeries("garbage"))
        assertEquals(ElevationSeries(), decodeElevationSeries("0|1,2"))
        assertEquals(ElevationSeries(30, listOf(1, 3)), decodeElevationSeries("30|1,x,3,,"))
    }

    @Test
    fun `the elevation fields round-trip through AppSettings and default when missing`() {
        val settings =
            AppSettings(
                dayElevationSeries = ElevationSeries(60, List(ELEVATION_SERIES_MAX_POINTS) { 4000 + it }),
                dayElevationLastActivityMillis = 1_700_000_000_000L,
            )
        val prefs = mutablePreferencesOf()
        encodeAppSettings(settings, prefs)

        assertEquals(settings, decodeAppSettings(prefs))
        assertEquals(AppSettings().dayElevationSeries, decodeAppSettings(emptyPreferences()).dayElevationSeries)
        assertEquals(0L, decodeAppSettings(emptyPreferences()).dayElevationLastActivityMillis)
    }

    @Test
    fun `a missing series with a present timestamp defaults per field`() {
        val prefs = mutablePreferencesOf(KEY_DAY_ELEVATION_LAST_ACTIVITY_MILLIS to 42L)

        val decoded = decodeAppSettings(prefs)

        assertEquals(ElevationSeries(), decoded.dayElevationSeries)
        assertEquals(42L, decoded.dayElevationLastActivityMillis)
    }

    @Test
    fun `encoded size stays small at the cap`() {
        val worst = ElevationSeries(240, List(ELEVATION_SERIES_MAX_POINTS) { -10_000 })

        assertEquals(true, encodeElevationSeries(worst).length < 1_000)
    }
}
