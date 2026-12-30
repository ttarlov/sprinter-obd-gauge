package com.revel.obdgauge.app.van

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.net.HttpURLConnection
import java.time.Clock

/**
 * OBD-97: the Van screen's (and, later, OBD-98's widget's) one door to van data. An interface so the
 * `demo` flavor binds a no-network fake (`src/demo/.../van/di`) and `prod` the real thing.
 */
interface VanStatusRepository {
    /** Last-good response, or null before the first successful fetch. Emits on every cache write. */
    val cached: Flow<CachedVanStatus?>

    /** Fetches with the saved token, caches a good response, and reports what happened. */
    suspend fun refresh(): VanRefreshResult

    /** Settings' "Test connection": fetches with [token] (not yet saved) and does NOT touch the cache. */
    suspend fun testConnection(token: String): VanRefreshResult
}

/**
 * The real repository. Only a valid `v:1` body is ever cached, so a 401 / network error / bad version
 * leaves the previous good cache intact. A body that can't be parsed is reported as a [NetworkError]
 * (the server answered with something unusable — same "try again later" outcome for the user).
 */
class NetworkVanStatusRepository(
    private val api: VanApi,
    private val tokenStore: VanTokenStore,
    private val cacheStore: VanCacheStore,
    private val clock: Clock,
) : VanStatusRepository {
    override val cached: Flow<CachedVanStatus?> = cacheStore.cached

    override suspend fun refresh(): VanRefreshResult {
        val token = tokenStore.token.first()
        if (token.isBlank()) return VanRefreshResult.Unauthorized
        return fetch(token, cache = true)
    }

    override suspend fun testConnection(token: String): VanRefreshResult {
        if (token.isBlank()) return VanRefreshResult.Unauthorized
        return fetch(token.trim(), cache = false)
    }

    private suspend fun fetch(
        token: String,
        cache: Boolean,
    ): VanRefreshResult =
        when (val response = api.fetch(token, HISTORY_HOURS)) {
            is VanApiResponse.IoFailure -> VanRefreshResult.NetworkError(response.message)
            is VanApiResponse.HttpError ->
                if (response.code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                    VanRefreshResult.Unauthorized
                } else {
                    VanRefreshResult.NetworkError("HTTP ${response.code}")
                }
            is VanApiResponse.Ok ->
                when (val parsed = VanStatusParser.parse(response.body)) {
                    is VanParseResult.BadVersion -> VanRefreshResult.BadVersion(parsed.version)
                    is VanParseResult.Malformed ->
                        VanRefreshResult.NetworkError(
                            "unreadable response: ${parsed.reason}",
                        )
                    is VanParseResult.Parsed -> {
                        if (cache) cacheStore.save(response.body, clock.millis())
                        VanRefreshResult.Success(parsed.status)
                    }
                }
        }

    companion object {
        /** The sparkline's window; the cache always holds the 24 h series so offline render has it. */
        const val HISTORY_HOURS = 24
    }
}
