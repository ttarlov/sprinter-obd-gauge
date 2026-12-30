package com.revel.obdgauge.app.van

import java.util.Locale

// OBD-97: location-tap URIs and the SoC trace's scaling — pure, so JVM-tested (VanPresentationTest).

/** `geo:` URI that drops a labelled pin; the primary location-tap target. */
fun mapsGeoUri(
    lat: Double,
    lon: Double,
): String = String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f(Van)", lat, lon, lat, lon)

/** Browser fallback when no app handles `geo:`. */
fun mapsWebUri(
    lat: Double,
    lon: Double,
): String = String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", lat, lon)

/** SoC history → plot heights `0..1`; non-null points only, auto-scaled but never tighter than [SOC_MIN_SPAN]. */
fun socFractions(series: List<VanSeriesPoint>): List<Float> {
    val values = series.mapNotNull { it.soc?.toFloat() }
    if (values.isEmpty()) return emptyList()
    val low = values.min()
    val high = values.max()
    val span = maxOf(high - low, SOC_MIN_SPAN)
    val floor = (low + high) / 2f - span / 2f
    return values.map { ((it - floor) / span).coerceIn(0f, 1f) }
}

/** A flat day shouldn't be stretched to full height; 10 percentage points is the tightest scale. */
const val SOC_MIN_SPAN = 10f
