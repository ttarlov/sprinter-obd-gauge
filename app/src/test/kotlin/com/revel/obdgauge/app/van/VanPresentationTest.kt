package com.revel.obdgauge.app.van

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

class VanPresentationTest {
    private val now = Instant.parse("2026-10-18T12:00:00Z")

    private fun levelAgo(d: Duration) = checkInLevel(now.minus(d), now)

    @Test
    fun `check-in is normal through exactly 90 minutes, amber just past`() {
        assertEquals(VanLevel.NORMAL, levelAgo(Duration.ofMinutes(5)))
        assertEquals(VanLevel.NORMAL, levelAgo(Duration.ofMinutes(90)))
        assertEquals(VanLevel.AMBER, levelAgo(Duration.ofMinutes(90).plusSeconds(1)))
    }

    @Test
    fun `check-in is amber through exactly 6 hours, red just past`() {
        assertEquals(VanLevel.AMBER, levelAgo(Duration.ofHours(6)))
        assertEquals(VanLevel.RED, levelAgo(Duration.ofHours(6).plusSeconds(1)))
    }

    @Test
    fun `missing check-in is unknown and a future stamp is not red`() {
        assertEquals(VanLevel.UNKNOWN, checkInLevel(null, now))
        assertEquals(VanLevel.NORMAL, checkInLevel(now.plusSeconds(120), now))
    }

    @Test
    fun `age labels`() {
        assertEquals("checked in 12m ago", checkInLabel(now.minusSeconds(12 * 60), now))
        assertEquals("checked in 2h ago", checkInLabel(now.minusSeconds(2 * 3600), now))
        assertEquals("checked in 2h 5m ago", checkInLabel(now.minusSeconds(2 * 3600 + 5 * 60), now))
        assertEquals("checked in 3d ago", checkInLabel(now.minusSeconds(3 * 86_400L), now))
        assertEquals("checked in just now", checkInLabel(now.minusSeconds(20), now))
        assertEquals("no check-in time", checkInLabel(null, now))
    }

    @Test
    fun `amps are signed and labelled`() {
        assertEquals("+8.1 A charging", formatAmps(8.1))
        assertEquals("−3.2 A discharging", formatAmps(-3.2))
        assertEquals("0.0 A idle", formatAmps(0.0))
        assertEquals("0.0 A idle", formatAmps(-0.04))
        assertEquals(VAN_NO_VALUE, formatAmps(null))
    }

    @Test
    fun `forecast line prefers shore, then sustainable, then days`() {
        assertEquals("Shore power", forecastLine(VanForecast(shorePlugged = true, sustainable = true, noSunDays = 3.0)))
        assertEquals("Sustainable", forecastLine(VanForecast(sustainable = true, noSunDays = 3.0)))
        assertEquals("≈ 3.5 days without sun", forecastLine(VanForecast(sustainable = false, noSunDays = 3.5)))
        assertEquals("≈ 4 days without sun", forecastLine(VanForecast(noSunDays = 4.0)))
        assertEquals("≈ 1 day without sun", forecastLine(VanForecast(noSunDays = 1.0)))
        assertNull(forecastLine(VanForecast()))
        assertNull(forecastLine(VanForecast(sustainable = false, shorePlugged = false)))
    }

    @Test
    fun `starter is red only below 12 volts`() {
        assertEquals(VanLevel.RED, starterLevel(11.99))
        assertEquals(VanLevel.NORMAL, starterLevel(12.0))
        assertEquals(VanLevel.UNKNOWN, starterLevel(null))
    }

    @Test
    fun `fridge is amber above 40 and red from 45`() {
        assertEquals(VanLevel.NORMAL, fridgeLevel(40.0))
        assertEquals(VanLevel.AMBER, fridgeLevel(40.1))
        assertEquals(VanLevel.AMBER, fridgeLevel(44.9))
        assertEquals(VanLevel.RED, fridgeLevel(45.0))
        assertEquals(VanLevel.UNKNOWN, fridgeLevel(null))
    }

    @Test
    fun `null never formats as zero`() {
        assertEquals(VAN_NO_VALUE, formatWhole(null))
        assertEquals(VAN_NO_VALUE, formatDecimal(null))
        assertEquals("0", formatWhole(0.0))
    }

    @Test
    fun `maps uris`() {
        assertEquals("geo:39.063900,-108.550600?q=39.063900,-108.550600(Van)", mapsGeoUri(39.0639, -108.5506))
        assertEquals("https://maps.google.com/?q=39.063900,-108.550600", mapsWebUri(39.0639, -108.5506))
    }

    @Test
    fun `soc fractions skip nulls and never stretch a flat day`() {
        val flat = socFractions(listOf(50.0, 50.0, null, 50.0).map { VanSeriesPoint(null, it) })
        assertEquals(3, flat.size)
        flat.forEach { assertEquals(0.5f, it, 1e-6f) }
        assertEquals(emptyList<Float>(), socFractions(listOf(VanSeriesPoint(null, null))))
        val ramp = socFractions(listOf(0.0, 100.0).map { VanSeriesPoint(null, it) })
        assertEquals(listOf(0f, 1f), ramp)
    }
}
