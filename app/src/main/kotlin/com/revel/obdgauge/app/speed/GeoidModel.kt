package com.revel.obdgauge.app.speed

import java.nio.ByteBuffer
import kotlin.math.floor

/** Geoid undulation lookup — the seam [ElevationCompute] depends on, so pure tests supply their own N. */
fun interface GeoidSource {
    /** Geoid height N (metres above the WGS84 ellipsoid) at the given position, or `null` if unavailable. */
    fun undulationMeters(
        latitudeDegrees: Double,
        longitudeDegrees: Double,
    ): Double?
}

/**
 * OBD-95's pure EGM96 geoid-height model: a global regular grid of undulation N (whole centimetres,
 * row 0 = 90N, last row = 90S, column 0 = 0E running east, last column wrapping back to column 0)
 * with bilinear interpolation. No Android types, so it unit-tests against a tiny synthetic grid and
 * the real bundled asset alike; opening the asset is prod-side glue (`GeoidAssetSource`).
 *
 * The grid's provenance and byte layout are documented in `tools/make-geoid-asset.py`, which
 * generates `assets/geoid/egm96-15.bin` from NGA's EGM96 15' data.
 *
 * Sign convention: N is the geoid height ABOVE the ellipsoid (negative over most of the US), and
 * MSL height H = h_ellipsoidal − N.
 */
class GeoidModel(
    private val rows: Int,
    private val cols: Int,
    private val centimeters: ShortArray,
) : GeoidSource {
    init {
        require(rows >= 2 && cols >= 1 && centimeters.size == rows * cols) { "bad geoid grid ${rows}x$cols" }
    }

    private val latStepDegrees = (2 * MAX_LATITUDE) / (rows - 1)
    private val lonStepDegrees = FULL_CIRCLE / cols

    /** Bilinear N in metres; `null` for a non-finite coordinate. Latitude clamps to ±90, longitude wraps mod 360. */
    override fun undulationMeters(
        latitudeDegrees: Double,
        longitudeDegrees: Double,
    ): Double? {
        if (!latitudeDegrees.isFinite() || !longitudeDegrees.isFinite()) return null
        val row = (MAX_LATITUDE - latitudeDegrees.coerceIn(-MAX_LATITUDE, MAX_LATITUDE)) / latStepDegrees
        val row0 = floor(row).toInt().coerceAtMost(rows - 2)
        val rowFrac = row - row0
        val col = (longitudeDegrees - FULL_CIRCLE * floor(longitudeDegrees / FULL_CIRCLE)) / lonStepDegrees
        val colFloor = floor(col).toInt()
        val colFrac = col - colFloor
        val col0 = colFloor % cols
        val col1 = (col0 + 1) % cols
        val top = lerp(at(row0, col0), at(row0, col1), colFrac)
        val bottom = lerp(at(row0 + 1, col0), at(row0 + 1, col1), colFrac)
        return lerp(top, bottom, rowFrac) / CM_PER_METER
    }

    private fun at(
        row: Int,
        col: Int,
    ): Double = centimeters[row * cols + col].toDouble()

    private fun lerp(
        a: Double,
        b: Double,
        t: Double,
    ): Double = a + (b - a) * t

    companion object {
        private const val MAX_LATITUDE = 90.0
        private const val FULL_CIRCLE = 360.0
        private const val BYTES_PER_CELL = 2
        private const val UINT16_MASK = 0xFFFF
        private const val CM_PER_METER = 100.0
        private const val HEADER_BYTES = 8
        private val MAGIC = byteArrayOf('G'.code.toByte(), 'E'.code.toByte(), 'O'.code.toByte(), '1'.code.toByte())

        /**
         * Parses the bundled asset: magic `GEO1`, big-endian uint16 rows + cols, then rows×cols
         * big-endian int16 centimetres. `null` (never a throw) for anything malformed or truncated.
         */
        @Suppress("ReturnCount")
        fun decode(bytes: ByteArray): GeoidModel? {
            if (bytes.size < HEADER_BYTES || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) return null
            val buffer = ByteBuffer.wrap(bytes, MAGIC.size, bytes.size - MAGIC.size)
            val rows = buffer.short.toInt() and UINT16_MASK
            val cols = buffer.short.toInt() and UINT16_MASK
            val wellFormed = rows >= 2 && cols >= 1 && bytes.size == HEADER_BYTES + rows * cols * BYTES_PER_CELL
            if (!wellFormed) return null
            val grid = ShortArray(rows * cols)
            buffer.asShortBuffer().get(grid)
            return GeoidModel(rows, cols, grid)
        }
    }
}
