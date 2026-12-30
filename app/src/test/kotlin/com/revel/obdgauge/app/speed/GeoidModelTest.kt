package com.revel.obdgauge.app.speed

import com.revel.obdgauge.app.gauge.ELEVATION_PID_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant

// OBD-95. A 3x4 synthetic grid (lat 90/0/-90, lon 0/90/180/270), whole centimetres:
//   90N: 1000 1000 1000 1000   (a pole row is one value all the way round)
//    0 : 0    400  800  1200
//   90S: -2000 -2000 -2000 -2000
private val SYNTHETIC =
    GeoidModel(
        rows = 3,
        cols = 4,
        centimeters =
            shortArrayOf(
                1000,
                1000,
                1000,
                1000,
                0,
                400,
                800,
                1200,
                -2000,
                -2000,
                -2000,
                -2000,
            ),
    )

class GeoidModelInterpolationTest {
    private fun n(
        lat: Double,
        lon: Double,
    ) = SYNTHETIC.undulationMeters(lat, lon)!!

    @Test
    fun `grid nodes return their own value in metres`() {
        assertEquals(0.0, n(0.0, 0.0), 1e-9)
        assertEquals(4.0, n(0.0, 90.0), 1e-9)
        assertEquals(12.0, n(0.0, 270.0), 1e-9)
        assertEquals(10.0, n(90.0, 123.0), 1e-9)
        assertEquals(-20.0, n(-90.0, 45.0), 1e-9)
    }

    @Test
    fun `mid-cell is the bilinear blend`() {
        assertEquals(2.0, n(0.0, 45.0), 1e-9) // halfway between 0 and 4 m along the equator
        assertEquals(5.0, n(45.0, 0.0), 1e-9) // halfway between 10 m (90N) and 0 m (equator)
        assertEquals(6.0, n(45.0, 45.0), 1e-9) // 90N row is 10 m, equator row at 45E is 2 m -> 6
    }

    @Test
    fun `longitude wraps across 360 and accepts negative and over-range longitudes`() {
        assertEquals(6.0, n(0.0, 315.0), 1e-9) // between col 3 (12 m) and col 0 (0 m)
        assertEquals(n(0.0, 315.0), n(0.0, -45.0), 1e-9)
        assertEquals(n(0.0, 315.0), n(0.0, 675.0), 1e-9)
        assertEquals(n(0.0, 180.0), n(0.0, -180.0), 1e-9)
    }

    @Test
    fun `pole latitudes and out-of-range latitudes clamp instead of reading past the grid`() {
        assertEquals(10.0, n(90.0, 0.0), 1e-9)
        assertEquals(-20.0, n(-90.0, 359.9), 1e-9)
        assertEquals(10.0, n(95.0, 0.0), 1e-9)
        assertEquals(-20.0, n(-123.0, 0.0), 1e-9)
        // one degree inside the south pole row blends 1/90 of the way toward the equator row (0 m)
        assertEquals(-20.0 + 20.0 / 90.0, n(-89.0, 0.0), 1e-9)
    }

    @Test
    fun `a non-finite coordinate has no undulation`() {
        assertNull(SYNTHETIC.undulationMeters(Double.NaN, 0.0))
        assertNull(SYNTHETIC.undulationMeters(0.0, Double.POSITIVE_INFINITY))
    }
}

class GeoidModelDecodeTest {
    private fun encode(
        rows: Int,
        cols: Int,
        values: List<Int>,
    ): ByteArray {
        val buffer = ByteBuffer.allocate(8 + values.size * 2)
        buffer.put("GEO1".toByteArray(Charsets.US_ASCII)).putShort(rows.toShort()).putShort(cols.toShort())
        values.forEach { buffer.putShort(it.toShort()) }
        return buffer.array()
    }

    @Test
    fun `big-endian signed centimetres round-trip a tiny fixture in row-major order`() {
        val model = GeoidModel.decode(encode(3, 2, listOf(150, -150, 0, 32767, -32768, 1)))!!

        assertEquals(1.5, model.undulationMeters(90.0, 0.0)!!, 1e-9)
        assertEquals(-1.5, model.undulationMeters(90.0, 180.0)!!, 1e-9)
        assertEquals(0.0, model.undulationMeters(0.0, 0.0)!!, 1e-9)
        assertEquals(327.67, model.undulationMeters(0.0, 180.0)!!, 1e-9)
        assertEquals(-327.68, model.undulationMeters(-90.0, 0.0)!!, 1e-9)
    }

    @Test
    fun `bad magic, truncation, trailing bytes, or a degenerate size decode to null`() {
        val good = encode(3, 2, listOf(1, 2, 3, 4, 5, 6))
        assertNotNull(GeoidModel.decode(good))
        assertNull(GeoidModel.decode(good.copyOf(good.size - 1)))
        assertNull(GeoidModel.decode(good + byteArrayOf(0)))
        assertNull(GeoidModel.decode(good.also { it[0] = 'X'.code.toByte() }.copyOf()))
        assertNull(GeoidModel.decode(ByteArray(3)))
        assertNull(GeoidModel.decode(encode(1, 2, listOf(1, 2))))
    }
}

/**
 * The shipped asset against PUBLISHED EGM96 values. The references are lines of GeographicLib's
 * `GeoidHeights.dat` test data (500,000 EGM96 heights computed independently of the 15' grid; the
 * column order is lat, lon(E), EGM84, EGM96, EGM2008 — we use the 4th). Download:
 * https://sourceforge.net/projects/geographiclib/files/testdata/GeoidHeights.dat.gz/download
 * Nothing below is derived from `egm96-15.bin`.
 */
class GeoidModelBundledAssetTest {
    private val model: GeoidModel =
        GeoidModel.decode(File("src/main/assets/geoid/egm96-15.bin").readBytes())
            ?: error("bundled geoid asset did not decode")

    private fun assertN(
        expectedMeters: Double,
        lat: Double,
        lon: Double,
    ) = assertEquals(expectedMeters, model.undulationMeters(lat, lon)!!, 2.0)

    @Test
    fun `coastal sea-level point off Los Angeles matches published EGM96`() =
        assertN(-36.157678, 34.023321, 241.419267) // GeoidHeights.dat line 167820

    @Test
    fun `Colorado point near Denver matches published EGM96`() =
        assertN(-17.244583, 39.730025, 255.060418) // line 479263

    @Test
    fun `southern-hemisphere point near Sydney matches published EGM96`() =
        assertN(20.319804, -34.055364, 151.519869) // line 372390

    @Test
    fun `a positive-N mid-ocean point near Hawaii matches published EGM96`() =
        assertN(15.139324, 21.220603, 202.146843) // line 423083

    @Test
    fun `negative longitude is the same place as its 0 to 360 form`() {
        assertEquals(
            model.undulationMeters(39.730025, 255.060418)!!,
            model.undulationMeters(39.730025, -104.939582)!!,
            1e-6,
        )
    }
}

class ElevationComputeGeoidTest {
    private val now: Instant = Instant.EPOCH
    private val denver = GeoidSource { _, _ -> -17.0 }

    private fun sample(
        altitude: Double?,
        lat: Double? = 39.7,
        lon: Double? = -105.0,
    ) = GpsSpeedSample(0.0, null, altitudeMeters = altitude, latitudeDegrees = lat, longitudeDegrees = lon)

    @Test
    fun `MSL height is ellipsoidal minus N, then feet - a negative N raises the reading`() {
        // h = 1592 m, N = -17 m -> H = 1609 m = 5279.2 ft (Denver's mile-high, not 5223 ft).
        val result = ElevationCompute.compute(sample(1592.0), now, denver)!!

        assertEquals(ELEVATION_PID_ID, result.id)
        assertEquals(1609.0 * 3.280839895, result.value, 1e-6)
    }

    @Test
    fun `sea level reads about zero, not minus 160 or plus 160 feet`() {
        // Pacific coast N ~ -36 m: the ellipsoid sits 36 m BELOW the geoid, so true sea level has h = -36 m.
        val result = ElevationCompute.compute(sample(-36.0), now, { _, _ -> -36.0 })!!

        assertEquals(0.0, result.value, 1e-9)
    }

    @Test
    fun `no geoid, no lat or lon, or a non-finite N all fall back to the raw ellipsoidal value`() {
        val raw = 1000.0 * 3.280839895
        assertEquals(raw, ElevationCompute.compute(sample(1000.0), now, null)!!.value, 1e-6)
        assertEquals(raw, ElevationCompute.compute(sample(1000.0, lat = null), now, denver)!!.value, 1e-6)
        assertEquals(raw, ElevationCompute.compute(sample(1000.0, lon = null), now, denver)!!.value, 1e-6)
        assertEquals(raw, ElevationCompute.compute(sample(1000.0), now, { _, _ -> Double.NaN })!!.value, 1e-6)
        assertEquals(raw, ElevationCompute.compute(sample(1000.0), now, { _, _ -> null })!!.value, 1e-6)
    }

    @Test
    fun `absent altitude stays absent even with a geoid`() {
        assertNull(ElevationCompute.compute(sample(null), now, denver))
    }
}
