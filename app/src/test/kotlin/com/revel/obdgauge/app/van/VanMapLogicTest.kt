package com.revel.obdgauge.app.van

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VanMapLogicTest {
    @Test
    fun `bearing passes course through, normalised to 0-360`() {
        assertEquals(0f, markerBearing(0.0)!!, 0f)
        assertEquals(90f, markerBearing(90.0)!!, 0f)
        assertEquals(359.5f, markerBearing(359.5)!!, 0f)
        assertEquals(0f, markerBearing(360.0)!!, 0f)
        assertEquals(10f, markerBearing(370.0)!!, 0f)
        assertEquals(350f, markerBearing(-10.0)!!, 0f)
    }

    @Test
    fun `null or non-finite course means no rotation`() {
        assertNull(markerBearing(null))
        assertNull(markerBearing(Double.NaN))
        assertNull(markerBearing(Double.POSITIVE_INFINITY))
    }

    @Test
    fun `null location yields no marker and no center`() {
        assertNull(mapMarker(VanLocation()))
        assertNull(mapCenter(VanLocation()))
    }

    @Test
    fun `a lone coordinate is not a fix`() {
        assertNull(mapMarker(VanLocation(lat = 39.7)))
        assertNull(mapCenter(VanLocation(lon = -105.0)))
    }

    @Test
    fun `fix with course gives a rotated marker, without gives a dot`() {
        assertEquals(VanMapMarker(39.7, -105.0, 135f), mapMarker(VanLocation(39.7, -105.0, course = 135.0)))
        assertEquals(VanMapMarker(39.7, -105.0, null), mapMarker(VanLocation(39.7, -105.0)))
    }

    @Test
    fun `center is the fix at the neighbourhood zoom`() {
        assertEquals(VanMapCenter(39.7, -105.0, VAN_MAP_ZOOM), mapCenter(VanLocation(39.7, -105.0, course = 10.0)))
    }
}
