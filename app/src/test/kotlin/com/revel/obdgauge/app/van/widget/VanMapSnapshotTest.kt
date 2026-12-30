package com.revel.obdgauge.app.van.widget

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VanMapSnapshotTest {
    private val home = VanMapPoint(39.0639, -108.5506)

    // ~0.0001 deg lat is about 11 m; 0.0005 about 55 m.
    private fun north(meters: Double) = VanMapPoint(home.lat + meters / 111_000.0, home.lon)

    @Test
    fun `fetch decision, moved beyond threshold fetches, within reuses, no fix never fetches`() {
        assertTrue(shouldFetchMap(home, north(55.0)))
        assertFalse(shouldFetchMap(home, north(10.0)))
        assertFalse(shouldFetchMap(home, home))
        assertFalse(shouldFetchMap(home, null))
        assertFalse(shouldFetchMap(null, null))
        assertTrue(shouldFetchMap(null, home)) // nothing cached yet
    }

    @Test
    fun `distance is roughly right`() {
        assertEquals(111.0, distanceMeters(home, VanMapPoint(home.lat + 0.001, home.lon)), 1.0)
    }

    private class FakeStore : VanMapStore {
        var at: VanMapPoint? = null
        var saves = 0

        override suspend fun cachedAt() = at

        override suspend fun save(
            png: ByteArray,
            point: VanMapPoint,
        ) {
            at = point
            saves++
        }

        override suspend fun loadBitmap(): Bitmap? = null

        override suspend fun clear() {
            at = null
        }
    }

    private class FakeApi(
        var result: ByteArray? = byteArrayOf(1),
    ) : VanStaticMapApi {
        var calls = 0

        override suspend fun fetch(point: VanMapPoint): ByteArray? {
            calls++
            return result
        }
    }

    private fun snapshotter(
        store: FakeStore,
        api: FakeApi?,
    ) = VanMapSnapshotter(store, api, mask = { it })

    @Test
    fun `parked van fetches once then never again`() =
        runTest {
            val store = FakeStore()
            val api = FakeApi()
            val s = snapshotter(store, api)
            s.refreshIfMoved(home.lat, home.lon)
            repeat(5) { s.refreshIfMoved(north(5.0).lat, home.lon) }
            assertEquals(1, api.calls)
            assertEquals(1, store.saves)
            s.refreshIfMoved(north(200.0).lat, home.lon)
            assertEquals(2, api.calls)
        }

    @Test
    fun `no key, no fix, or a failed fetch never fetches or never caches`() =
        runTest {
            val store = FakeStore()
            snapshotter(store, null).refreshIfMoved(home.lat, home.lon)
            val api = FakeApi()
            snapshotter(store, api).refreshIfMoved(null, home.lon)
            assertEquals(0, api.calls)
            api.result = null
            snapshotter(store, api).refreshIfMoved(home.lat, home.lon)
            assertEquals(1, api.calls)
            assertEquals(0, store.saves)
            assertNull(store.at)
        }

    @Test
    fun `static map url carries the dark style and key, no google marker`() {
        val url = VanStaticMapUrl.build(home, "KEY123")
        assertTrue(url.startsWith("https://maps.googleapis.com/maps/api/staticmap?center=39.0639,-108.5506"))
        assertTrue(url.contains("style=element:geometry%7Ccolor:0x11151c"))
        // The van dot is drawn by normalizeMapPng at the map centre, not by Google's marker param.
        assertFalse(url.contains("markers="))
        assertTrue(url.endsWith("&key=KEY123"))
        assertFalse(url.contains("|"))
    }

    @Test
    fun `normalizeMapPng re-encodes and draws a centre dot`() {
        val src = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF11151C.toInt()) }
        val png = ByteArrayOutputStream().also { src.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val out = normalizeMapPng(png)
        assertNotNull(out)
        val bmp = android.graphics.BitmapFactory.decodeByteArray(out, 0, out!!.size)
        // Centre is the teal dot (changed from the dark background); a corner is untouched background.
        assertNotEquals(0xFF11151C.toInt(), bmp.getPixel(bmp.width / 2, bmp.height / 2))
        assertEquals(0xFF11151C.toInt(), bmp.getPixel(1, 1))
        assertNull(normalizeMapPng(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun `circle mask clears the corners and keeps the centre`() {
        val src = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF112233.toInt()) }
        val png = ByteArrayOutputStream().also { src.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val out = circleMask(png)
        assertNotNull(out)
        val bmp = android.graphics.BitmapFactory.decodeByteArray(out, 0, out!!.size)
        assertEquals(0, bmp.getPixel(2, 2) ushr 24)
        assertEquals(255, bmp.getPixel(bmp.width / 2, bmp.height / 2) ushr 24)
        assertNull(circleMask(byteArrayOf(1, 2, 3)))
    }

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `real store round-trips, and a torn re-fetch write re-fetches instead of pinning a stale map`() =
        runTest {
            val dir = tmp.newFolder("map")
            val store = FileVanMapStore(dir)
            assertNull(store.cachedAt())
            store.save(byteArrayOf(1), home)
            assertEquals(home, store.cachedAt())

            // Kill between the two writes of a RE-fetch at a new spot: save() writes the image first, so the
            // torn state is NEW image + OLD point. The decision must see the van as moved, not as cached.
            val moved = north(500.0)
            java.io.File(dir, "map.png").writeBytes(byteArrayOf(2))
            assertEquals(home, store.cachedAt())
            assertTrue(shouldFetchMap(store.cachedAt(), moved))

            // Torn FIRST fetch: image without a point -> treated as uncached -> fetch.
            val fresh = FileVanMapStore(tmp.newFolder("fresh"))
            java.io.File(tmp.root, "fresh/map.png").writeBytes(byteArrayOf(3))
            assertNull(fresh.cachedAt())
            assertTrue(shouldFetchMap(fresh.cachedAt(), moved))

            store.clear()
            assertNull(store.cachedAt())
        }
}
