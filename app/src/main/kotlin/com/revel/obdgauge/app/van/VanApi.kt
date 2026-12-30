package com.revel.obdgauge.app.van

import com.revel.obdgauge.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** One HTTP exchange's outcome — transport only, no JSON knowledge. */
sealed interface VanApiResponse {
    data class Ok(
        val body: String,
    ) : VanApiResponse

    data class HttpError(
        val code: Int,
    ) : VanApiResponse

    data class IoFailure(
        val message: String,
    ) : VanApiResponse
}

/** Seam over the network so [NetworkVanStatusRepository] is unit-testable without sockets. */
fun interface VanApi {
    suspend fun fetch(
        token: String,
        hours: Int,
    ): VanApiResponse
}

/**
 * OBD-97: `GET <VAN_STATUS_URL>?hours=N` with `x-widget-token` (see the README). Plain
 * [HttpURLConnection] (no HTTP-client dependency). The whole exchange runs in `withContext(IO)` so
 * it can never touch the main thread, whatever dispatcher the caller is on.
 */
class HttpUrlVanApi(
    private val baseUrl: String = BuildConfig.VAN_STATUS_URL,
) : VanApi {
    override suspend fun fetch(
        token: String,
        hours: Int,
    ): VanApiResponse =
        withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                connection = URL("$baseUrl?hours=$hours").openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = TIMEOUT_MILLIS
                connection.readTimeout = TIMEOUT_MILLIS
                connection.setRequestProperty("x-widget-token", token)
                connection.setRequestProperty("Accept", "application/json")
                val code = connection.responseCode
                if (code == HttpURLConnection.HTTP_OK) {
                    VanApiResponse.Ok(connection.inputStream.bufferedReader().use { it.readText() })
                } else {
                    VanApiResponse.HttpError(code)
                }
            } catch (e: IOException) {
                VanApiResponse.IoFailure(e.message ?: e.javaClass.simpleName)
            } finally {
                connection?.disconnect()
            }
        }

    companion object {
        // 15s: Vercel cold start + reverse-geocode can top 10s on first load,
        // which flashed a false "can't reach tracker".
        private const val TIMEOUT_MILLIS = 15_000
    }
}
