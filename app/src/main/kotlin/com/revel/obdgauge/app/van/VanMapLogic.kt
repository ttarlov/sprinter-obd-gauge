package com.revel.obdgauge.app.van

// OBD-100: the Van map's decisions, kept pure (no Maps SDK types) so they're JVM-tested in VanMapLogicTest
// and shared by the real GoogleMap and the placeholder stub.

private const val FULL_TURN_DEG = 360f

/** Neighbourhood-level zoom: cross streets legible, the van's block in frame. */
const val VAN_MAP_ZOOM = 15f

/** Where the map is centred. */
data class VanMapCenter(
    val lat: Double,
    val lon: Double,
    val zoom: Float = VAN_MAP_ZOOM,
)

/** The marker to draw; [bearingDeg] null = plain dot (heading unknown), else degrees clockwise from north. */
data class VanMapMarker(
    val lat: Double,
    val lon: Double,
    val bearingDeg: Float?,
)

/** Heading in degrees clockwise from north, normalised to `[0, 360)`; null (or non-finite) = unknown, no rotation. */
fun markerBearing(course: Double?): Float? {
    if (course == null || !course.isFinite()) return null
    val deg = (course % FULL_TURN_DEG + FULL_TURN_DEG) % FULL_TURN_DEG
    return deg.toFloat()
}

/** Centre on the van's fix; null unless BOTH coordinates are present (a lone one can't place a pin). */
fun mapCenter(location: VanLocation): VanMapCenter? = mapMarker(location)?.let { VanMapCenter(it.lat, it.lon) }

/** No fix -> no marker (the UI shows the muted "No GPS fix" state). */
fun mapMarker(location: VanLocation): VanMapMarker? {
    val lat = location.lat
    val lon = location.lon
    return if (lat == null || lon == null) null else VanMapMarker(lat, lon, markerBearing(location.course))
}
