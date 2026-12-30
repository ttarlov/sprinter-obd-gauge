package com.revel.obdgauge.app.van

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class NetworkVanStatusRepositoryTest {
    private class MemoryTokenStore(
        initial: String,
    ) : VanTokenStore {
        private val state = MutableStateFlow(initial)
        override val token: Flow<String> = state

        override suspend fun setToken(token: String) {
            state.value = token
        }
    }

    private class MemoryCacheStore : VanCacheStore {
        private val state = MutableStateFlow<Pair<String, Long>?>(null)
        override val cached: Flow<CachedVanStatus?> =
            state.map { entry ->
                entry?.let { (body, at) ->
                    CachedVanStatus((VanStatusParser.parse(body) as VanParseResult.Parsed).status, at)
                }
            }

        override suspend fun save(
            body: String,
            fetchedAtEpochMillis: Long,
        ) {
            state.value = body to fetchedAtEpochMillis
        }
    }

    private val clock = Clock.fixed(Instant.parse("2026-10-18T12:00:00Z"), ZoneOffset.UTC)
    private val good = """{"v":1,"battery":{"soc":80}}"""
    private val cache = MemoryCacheStore()
    private var calls = 0

    private fun repo(
        token: String = "tok",
        response: VanApiResponse,
    ) = NetworkVanStatusRepository(
        api = { _, _ ->
            calls++
            response
        },
        tokenStore = MemoryTokenStore(token),
        cacheStore = cache,
        clock = clock,
    )

    @Test
    fun `success caches the body with fetch time`() =
        runTest {
            val result = repo(response = VanApiResponse.Ok(good)).refresh()
            assertEquals(80.0, (result as VanRefreshResult.Success).status.battery.soc!!, 0.0)
            val cached = cache.cached.first()!!
            assertEquals(clock.millis(), cached.fetchedAtEpochMillis)
            assertEquals(80.0, cached.status.battery.soc!!, 0.0)
        }

    @Test
    fun `401 maps to Unauthorized and leaves the cache alone`() =
        runTest {
            cache.save(good, 1L)
            assertEquals(VanRefreshResult.Unauthorized, repo(response = VanApiResponse.HttpError(401)).refresh())
            assertEquals(1L, cache.cached.first()!!.fetchedAtEpochMillis)
        }

    @Test
    fun `blank token is Unauthorized without touching the network`() =
        runTest {
            assertEquals(
                VanRefreshResult.Unauthorized,
                repo(token = "  ", response = VanApiResponse.Ok(good)).refresh(),
            )
            assertEquals(0, calls)
        }

    @Test
    fun `io failure and 5xx are network errors`() =
        runTest {
            assertTrue(repo(response = VanApiResponse.IoFailure("timeout")).refresh() is VanRefreshResult.NetworkError)
            assertTrue(repo(response = VanApiResponse.HttpError(503)).refresh() is VanRefreshResult.NetworkError)
        }

    @Test
    fun `v2 is BadVersion and is never cached`() =
        runTest {
            assertEquals(VanRefreshResult.BadVersion(2), repo(response = VanApiResponse.Ok("""{"v":2}""")).refresh())
            assertNull(cache.cached.first())
        }

    @Test
    fun `garbage body is a network error and is never cached`() =
        runTest {
            assertTrue(repo(response = VanApiResponse.Ok("<html>")).refresh() is VanRefreshResult.NetworkError)
            assertNull(cache.cached.first())
        }

    @Test
    fun `test connection uses the given token and does not cache`() =
        runTest {
            val result = repo(token = "", response = VanApiResponse.Ok(good)).testConnection("typed-token")
            assertTrue(result is VanRefreshResult.Success)
            assertNull(cache.cached.first())
        }
}
