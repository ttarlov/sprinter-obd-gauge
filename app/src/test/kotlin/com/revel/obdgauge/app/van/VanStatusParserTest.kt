package com.revel.obdgauge.app.van

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class VanStatusParserTest {
    private val full =
        """
        {"v":1,"checkedInAt":"2026-10-18T12:00:00Z","fixAt":"2026-10-18T03:00:00.500Z",
         "location":{"lat":39.0639,"lon":-108.5506,"place":"Grand Junction, CO","speedMph":0,"course":270},
         "battery":{"soc":78,"volts":13.12,"amps":-3.2,"starter":12.7,"consumedAh":44.5},
         "forecast":{"noSunDays":3.5,"parkedDays":2,"sustainable":false,"shorePlugged":false,"socGuarded":true},
         "fridge":{"tempF":37,"setC":3,"err":null,"power":true},
         "cabin":{"tempF":68.2,"rh":41},
         "series":[{"t":"2026-10-18T10:00:00Z","soc":70,"battA":1.0,"fridgeF":36,"cabinF":67},
                   {"t":"2026-10-18T11:00:00Z","soc":null}],
         "somethingNew":{"ignored":true}}
        """.trimIndent()

    private fun parsed(body: String) = (VanStatusParser.parse(body) as VanParseResult.Parsed).status

    @Test
    fun `full payload maps every field`() {
        val s = parsed(full)
        assertEquals(Instant.parse("2026-10-18T12:00:00Z"), s.checkedInAt)
        assertEquals(Instant.parse("2026-10-18T03:00:00.500Z"), s.fixAt)
        assertEquals("Grand Junction, CO", s.location.place)
        assertEquals(39.0639, s.location.lat!!, 1e-9)
        assertEquals(0.0, s.location.speedMph!!, 0.0)
        assertEquals(78.0, s.battery.soc!!, 0.0)
        assertEquals(-3.2, s.battery.amps!!, 0.0)
        assertEquals(12.7, s.battery.starter!!, 0.0)
        assertEquals(3.5, s.forecast.noSunDays!!, 0.0)
        assertEquals(true, s.forecast.socGuarded)
        assertEquals(false, s.forecast.sustainable)
        assertEquals(37.0, s.fridge.tempF!!, 0.0)
        assertNull(s.fridge.err)
        assertEquals(true, s.fridge.power)
        assertEquals(41.0, s.cabin.rh!!, 0.0)
        assertEquals(2, s.series.size)
        assertNull(s.series[1].soc)
    }

    @Test
    fun `all-null payload keeps every value null and never zero`() {
        val s =
            parsed(
                """{"v":1,"checkedInAt":null,"fixAt":null,"location":{"lat":null,"lon":null,"place":null},
                   "battery":{"soc":null,"volts":null,"amps":null,"starter":null,"consumedAh":null},
                   "forecast":null,"fridge":{"tempF":null,"power":null},"cabin":{"tempF":null,"rh":null},"series":null}""",
            )
        assertNull(s.checkedInAt)
        assertNull(s.battery.soc)
        assertNull(s.battery.amps)
        assertNull(s.battery.starter)
        assertNull(s.location.lat)
        assertNull(s.forecast.noSunDays)
        assertNull(s.fridge.tempF)
        assertNull(s.fridge.power)
        assertNull(s.cabin.tempF)
        assertTrue(s.series.isEmpty())
    }

    @Test
    fun `missing keys parse as null, not zero`() {
        val s = parsed("""{"v":1}""")
        assertEquals(VanStatus(), s)
        assertNull(s.battery.soc)
    }

    @Test
    fun `v2 is rejected with the version, even if the rest is reshaped`() {
        val result = VanStatusParser.parse("""{"v":2,"battery":"reshaped"}""")
        assertEquals(VanParseResult.BadVersion(2), result)
    }

    @Test
    fun `missing or non-integer version is rejected`() {
        assertEquals(VanParseResult.BadVersion(null), VanStatusParser.parse("""{"battery":{"soc":50}}"""))
        assertEquals(VanParseResult.BadVersion(null), VanStatusParser.parse("""{"v":"1"}"""))
    }

    @Test
    fun `malformed input is a typed error, never a crash`() {
        listOf("", "not json", "{", "[]", "null", """{"v":1,"battery":{"soc":"high"}}""", """{"v":1,"series":5}""")
            .forEach { body ->
                assertTrue(
                    "'$body' -> ${VanStatusParser.parse(body)}",
                    VanStatusParser.parse(body) is VanParseResult.Malformed,
                )
            }
    }

    @Test
    fun `an unparseable timestamp is null, not epoch zero`() {
        val s = parsed("""{"v":1,"checkedInAt":"yesterday","fixAt":""}""")
        assertNull(s.checkedInAt)
        assertNull(s.fixAt)
    }

    @Test
    fun `fridge err and power coerce leniently`() {
        assertEquals("E3", parsed("""{"v":1,"fridge":{"err":"E3"}}""").fridge.err)
        assertEquals("7", parsed("""{"v":1,"fridge":{"err":7}}""").fridge.err)
        assertNull(parsed("""{"v":1,"fridge":{"err":0}}""").fridge.err)
        assertNull(parsed("""{"v":1,"fridge":{"err":false}}""").fridge.err)
        assertEquals(false, parsed("""{"v":1,"fridge":{"power":0}}""").fridge.power)
        assertEquals(true, parsed("""{"v":1,"fridge":{"power":1}}""").fridge.power)
    }
}
