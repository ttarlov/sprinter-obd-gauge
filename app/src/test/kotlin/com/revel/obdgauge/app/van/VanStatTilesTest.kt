package com.revel.obdgauge.app.van

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class VanStatTilesTest {
    private val now = Instant.parse("2026-10-18T12:00:00Z")

    private fun valueOf(
        tiles: List<VanTile>,
        tag: String,
    ) = tiles.first { it.tag == tag }.value

    @Test
    fun `power is volts times amps rounded, signed`() {
        assertEquals("−72", formatPowerWatts(13.28, -5.4))
        assertEquals("106", formatPowerWatts(13.1, 8.1))
        assertEquals(VAN_NO_VALUE, formatPowerWatts(null, 1.0))
        assertEquals(VAN_NO_VALUE, formatPowerWatts(13.0, null))
    }

    @Test
    fun `all-null status gives nine em-dash tiles except nothing invented`() {
        val tiles = vanTiles(VanStatus(), now)
        assertEquals(9, tiles.size)
        assertEquals(List(9) { VAN_NO_VALUE }, tiles.map { it.value })
    }

    @Test
    fun `populated tiles in admin order`() {
        val status =
            VanStatus(
                checkedInAt = now.minusSeconds(9 * 60),
                battery = VanBattery(soc = 78.0, volts = 13.28, amps = -5.4, starter = 12.7),
                forecast = VanForecast(sustainable = true),
                fridge = VanFridge(tempF = 37.0),
                cabin = VanCabin(tempF = 68.0, rh = 41.0),
            )
        val tiles = vanTiles(status, now)
        assertEquals("78", valueOf(tiles, "van-soc"))
        assertEquals("∞", valueOf(tiles, "van-solar"))
        assertEquals("13.28", valueOf(tiles, "van-volts"))
        assertEquals("−5.4", valueOf(tiles, "van-amps"))
        assertEquals("12.7", valueOf(tiles, "van-starter"))
        assertEquals("68·41", valueOf(tiles, "van-inside"))
        assertEquals("9m ago", valueOf(tiles, "van-last-read"))
    }
}
