package com.revel.obdgauge.app.van.widget

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// OBD-101: the widget's circular map snapshot. Fetched ONLY by the existing 15-min worker (VanRefreshJob),
// ONLY when the van moved more than MAP_MOVE_THRESHOLD_M since the cached image. The widget never fetches.

/** ~the tracker's own 30 m "moved" idea: a parked van's GPS jitter stays under it, so no fetch while parked. */
const val MAP_MOVE_THRESHOLD_M = 30.0

data class VanMapPoint(
    val lat: Double,
    val lon: Double,
)

private const val EARTH_RADIUS_M = 6_371_000.0

fun distanceMeters(
    a: VanMapPoint,
    b: VanMapPoint,
): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val h =
        sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * EARTH_RADIUS_M * asin(sqrt(h))
}

/**
 * The fetch-on-move decision (pure). No current fix → never fetch. No cached image yet → fetch. Otherwise
 * fetch only when the van is farther than [thresholdM] from where the cached image was taken.
 */
fun shouldFetchMap(
    cachedAt: VanMapPoint?,
    current: VanMapPoint?,
    thresholdM: Double = MAP_MOVE_THRESHOLD_M,
): Boolean =
    when {
        current == null -> false
        cachedAt == null -> true
        else -> distanceMeters(cachedAt, current) > thresholdM
    }

/**
 * Static Maps request styled like OBD-100's `van_map_style.json` (dark). No Google marker: the van is always
 * the map centre, so [normalizeMapPng] draws our own teal dot there (Google's dot sizes are a pin, not a dot).
 */
object VanStaticMapUrl {
    private const val BASE = "https://maps.googleapis.com/maps/api/staticmap"
    const val ZOOM = 15
    const val SIZE_PX = 256

    // Mirrors res/raw/van_map_style.json entry for entry; the Static API takes one `style=` per rule.
    val STYLE_RULES: List<String> =
        listOf(
            "element:geometry|color:0x11151c",
            "element:labels.icon|visibility:off",
            "element:labels.text.fill|color:0x8b95a5",
            "element:labels.text.stroke|color:0x11151c",
            "feature:administrative.land_parcel|visibility:off",
            "feature:administrative.neighborhood|visibility:off",
            "feature:poi|visibility:off",
            "feature:transit|visibility:off",
            "feature:landscape.natural|element:geometry|color:0x141a22",
            "feature:road|element:geometry|color:0x2b3340",
            "feature:road|element:labels.text.fill|color:0xb4bdca",
            "feature:road|element:labels.text.stroke|color:0x11151c|weight:3",
            "feature:road.arterial|element:geometry|color:0x37404f",
            "feature:road.highway|element:geometry|color:0x4a5668",
            "feature:road.local|element:labels|visibility:on",
            "feature:water|element:geometry|color:0x0a0d12",
        )

    fun build(
        point: VanMapPoint,
        key: String,
    ): String {
        val center = "${point.lat},${point.lon}"
        val styles = STYLE_RULES.joinToString("") { "&style=" + it.replace("|", "%7C") }
        return "$BASE?center=$center&zoom=$ZOOM&size=${SIZE_PX}x$SIZE_PX&scale=2&maptype=roadmap$styles&key=$key"
    }
}

/** Seam over the network so the snapshotter is unit-testable. Returns the PNG bytes, or null on any failure. */
fun interface VanStaticMapApi {
    suspend fun fetch(point: VanMapPoint): ByteArray?
}

/** Plain [HttpURLConnection] on `Dispatchers.IO` — can never touch the main thread. Never throws. */
class HttpUrlVanStaticMapApi(
    private val key: String,
    private val androidPackage: String? = null,
    private val certSha1: String? = null,
) : VanStaticMapApi {
    override suspend fun fetch(point: VanMapPoint): ByteArray? =
        withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                connection = URL(VanStaticMapUrl.build(point, key)).openConnection() as HttpURLConnection
                connection.connectTimeout = TIMEOUT_MILLIS
                connection.readTimeout = TIMEOUT_MILLIS
                // An app-restricted key only authorizes web-service calls that identify the app.
                if (androidPackage != null && certSha1 != null) {
                    connection.setRequestProperty("X-Android-Package", androidPackage)
                    connection.setRequestProperty("X-Android-Cert", certSha1)
                }
                if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                    connection.inputStream.use { it.readBytes() }
                } else {
                    null
                }
            } catch (_: IOException) {
                null
            } finally {
                connection?.disconnect()
            }
        }

    private companion object {
        const val TIMEOUT_MILLIS = 15_000
    }
}

/** Where the last (already circle-masked) map PNG lives and which point it was taken at. */
interface VanMapStore {
    suspend fun cachedAt(): VanMapPoint?

    suspend fun save(
        png: ByteArray,
        point: VanMapPoint,
    )

    /** The cached circular bitmap for the widget to draw, or null. */
    suspend fun loadBitmap(): Bitmap?

    /** Last widget removed: drop the image (it is the van's location). Disk work, so off the main thread. */
    suspend fun clear()
}

/** App-private files (`filesDir/van_widget_map/`): `map.png` + `point.txt`. Excluded from backup. */
class FileVanMapStore(
    private val dir: File,
) : VanMapStore {
    private val png get() = File(dir, "map.png")
    private val pointFile get() = File(dir, "point.txt")

    override suspend fun cachedAt(): VanMapPoint? =
        withContext(Dispatchers.IO) {
            if (!png.exists()) return@withContext null
            runCatching {
                val (lat, lon) = pointFile.readText().split(',')
                VanMapPoint(lat.toDouble(), lon.toDouble())
            }.getOrNull()
        }

    override suspend fun save(
        png: ByteArray,
        point: VanMapPoint,
    ) {
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            // Image first, point last: a torn write leaves the NEW image with the OLD (or no) point, so the
            // next decision sees the van as moved/uncached and re-fetches, and the shown image is never a
            // wrong location. (Point-first would pin the old image under the new point.)
            this@FileVanMapStore.png.writeBytes(png)
            pointFile.writeText("${point.lat},${point.lon}")
        }
    }

    override suspend fun loadBitmap(): Bitmap? =
        withContext(Dispatchers.IO) { if (png.exists()) BitmapFactory.decodeFile(png.path) else null }

    override suspend fun clear() {
        withContext(Dispatchers.IO) { dir.deleteRecursively() }
    }
}

/**
 * Decode the static map, draw the teal van dot at the centre (the van is always the map centre), and
 * re-encode as a plain ARGB PNG. The re-encode matters: Google returns a palette-indexed PNG that some
 * launchers' image decoders reject ('unimplemented') when the widget draws it full-bleed. Null if [png]
 * won't decode. This is the production [VanMapSnapshotter] mask.
 */
fun normalizeMapPng(png: ByteArray): ByteArray? {
    val out = BitmapFactory.decodeByteArray(png, 0, png.size)?.copy(Bitmap.Config.ARGB_8888, true) ?: return null
    val canvas = Canvas(out)
    val cx = out.width / HALF
    val cy = out.height / HALF
    val r = out.width * DOT_RADIUS_FRACTION
    // Dark halo under the dot so it reads on light streets, then the teal dot (a touch brighter than the
    // border teal, not full brightness), then a thin lighter rim for a crisp edge.
    canvas.drawCircle(cx, cy, r + DOT_HALO_PX, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DOT_HALO_ARGB })
    canvas.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = DOT_TEAL_ARGB })
    canvas.drawCircle(
        cx,
        cy,
        r,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = DOT_RIM_PX
            color = DOT_RIM_ARGB
        },
    )
    return ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, it) }.toByteArray()
}

private const val DOT_RADIUS_FRACTION = 0.03f
private const val DOT_HALO_PX = 5f
private const val DOT_RIM_PX = 2f
private const val DOT_TEAL_ARGB = 0xFF5CC4BA.toInt()
private const val DOT_HALO_ARGB = 0x99000000.toInt()
private const val DOT_RIM_ARGB = 0xFFBFEFE8.toInt()

/**
 * Center-crop to a square, scale, and clip to an anti-aliased circle with a teal ring. Done per pixel (no
 * Canvas/PorterDuff) so it is deterministic and unit-testable. Null if [png] won't decode. Kept for
 * reference / the in-app circular map lineage; the widget's ghost background uses [normalizeMapPng].
 */
fun circleMask(png: ByteArray): ByteArray? {
    val src = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
    val side = min(src.width, src.height)
    val square = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
    val out = Bitmap.createScaledBitmap(square, MASK_PX, MASK_PX, true).copy(Bitmap.Config.ARGB_8888, true)
    val pixels = IntArray(MASK_PX * MASK_PX)
    out.getPixels(pixels, 0, MASK_PX, 0, 0, MASK_PX, MASK_PX)
    val radius = MASK_PX / HALF
    for (y in 0 until MASK_PX) {
        for (x in 0 until MASK_PX) {
            val d = hypot(x + HALF_PIXEL - radius, y + HALF_PIXEL - radius)
            val i = y * MASK_PX + x
            val inside = (radius - d + HALF_PIXEL).coerceIn(0f, 1f)
            // Outside the circle gets the WIDGET BACKGROUND colour, not black/teal: some launchers drop the
            // image's alpha when drawing it, so transparent corners render opaque — matching the widget bg
            // makes that square invisible (if alpha IS honoured, these pixels are transparent anyway).
            val base =
                when {
                    d > radius -> BG_RGB
                    d >= radius - RING_PX -> RING_ARGB
                    else -> pixels[i]
                }
            pixels[i] = ((OPAQUE * inside).toInt() shl ALPHA_SHIFT) or (base and RGB_MASK)
        }
    }
    out.setPixels(pixels, 0, MASK_PX, 0, 0, MASK_PX, MASK_PX)
    return ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, it) }.toByteArray()
}

private const val MASK_PX = 256
private const val RING_PX = 6f
private const val RING_ARGB = 0xFF4FA8A0.toInt()

/** The widget background (VanWidgetBackground, 0xFF10131A) so dropped-alpha corners blend in, no square. */
private const val BG_RGB = 0x10131A
private const val HALF = 2f
private const val HALF_PIXEL = 0.5f
private const val OPAQUE = 255
private const val PNG_QUALITY = 100
private const val ALPHA_SHIFT = 24
private const val RGB_MASK = 0x00FFFFFF

/**
 * The worker-side snapshotter. [refreshIfMoved] is a no-op without a key ([api] null), without a fix, or
 * while the van sits within [MAP_MOVE_THRESHOLD_M] of the cached image. Never throws for a failed fetch.
 */
class VanMapSnapshotter(
    private val store: VanMapStore,
    private val api: VanStaticMapApi?,
    // The widget draws the map full-bleed as a dimmed background layer (scrim + rounding done in Glance).
    // Google's static PNG is palette-indexed, which some launchers' image decoders reject ('unimplemented')
    // when it is drawn full size; [normalizeMapPng] re-encodes it to a plain ARGB PNG they can draw.
    private val mask: (ByteArray) -> ByteArray? = ::normalizeMapPng,
) {
    suspend fun refreshIfMoved(
        lat: Double?,
        lon: Double?,
    ) {
        val current = if (lat != null && lon != null) VanMapPoint(lat, lon) else null
        if (api == null || current == null || !shouldFetchMap(store.cachedAt(), current)) return
        val masked = api.fetch(current)?.let(mask)
        if (masked != null) store.save(masked, current)
    }
}
