package com.revel.obdgauge.app.van.widget

import com.revel.obdgauge.app.van.CachedVanStatus
import com.revel.obdgauge.app.van.VanRefreshResult
import com.revel.obdgauge.app.van.VanStatus
import com.revel.obdgauge.app.van.VanStatusRepository
import com.revel.obdgauge.app.van.VanTokenStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VanRefreshJobTest {
    private class FakeRepository(
        var result: VanRefreshResult,
    ) : VanStatusRepository {
        var refreshCalls = 0
        override val cached: Flow<CachedVanStatus?> = MutableStateFlow(null)

        override suspend fun refresh(): VanRefreshResult {
            refreshCalls++
            return result
        }

        override suspend fun testConnection(token: String): VanRefreshResult = result
    }

    private class FakeTokens(
        initial: String,
    ) : VanTokenStore {
        override val token = MutableStateFlow(initial)

        override suspend fun setToken(token: String) {
            this.token.value = token
        }
    }

    private class FakeStatus : VanWidgetStatusStore {
        val failed = MutableStateFlow<Boolean?>(null)
        override val lastRefreshFailed: Flow<Boolean> get() = throw UnsupportedOperationException()

        override suspend fun setLastRefreshFailed(failed: Boolean) {
            this.failed.value = failed
        }
    }

    private val status = FakeStatus()
    private var widgetUpdates = 0

    private fun job(
        repository: FakeRepository,
        token: String = "tok",
    ) = VanRefreshJob(repository, FakeTokens(token), status) { widgetUpdates++ }

    @Test
    fun `success fetches then updates widgets and clears the failure flag`() =
        runTest {
            val repo = FakeRepository(VanRefreshResult.Success(VanStatus()))
            assertEquals(VanRefreshOutcome.DONE, job(repo).run())
            assertEquals(1, repo.refreshCalls)
            assertEquals(1, widgetUpdates)
            assertEquals(false, status.failed.value)
        }

    @Test
    fun `no token short-circuits before the repository but still redraws the widget`() =
        runTest {
            val repo = FakeRepository(VanRefreshResult.Success(VanStatus()))
            assertEquals(VanRefreshOutcome.DONE, job(repo, token = "  ").run())
            assertEquals(0, repo.refreshCalls)
            assertEquals(1, widgetUpdates)
            assertEquals(null, status.failed.value)
        }

    @Test
    fun `network error flags failure, redraws, and asks for a backoff retry`() =
        runTest {
            val repo = FakeRepository(VanRefreshResult.NetworkError("offline"))
            assertEquals(VanRefreshOutcome.RETRY, job(repo).run())
            assertEquals(true, status.failed.value)
            assertEquals(1, widgetUpdates)
        }

    @Test
    fun `rejected token and bad version flag failure but do not retry`() =
        runTest {
            for (result in listOf(VanRefreshResult.Unauthorized, VanRefreshResult.BadVersion(2))) {
                status.failed.value = null
                val repo = FakeRepository(result)
                assertEquals(VanRefreshOutcome.DONE, job(repo).run())
                assertEquals(true, status.failed.value)
            }
            assertEquals(2, widgetUpdates)
        }

    @Test
    fun `no widgets placed cancels the schedule and succeeds without fetching`() =
        runTest {
            val repo = FakeRepository(VanRefreshResult.Success(VanStatus()))
            var cancelled = 0
            val job =
                VanRefreshJob(
                    repo,
                    FakeTokens("tok"),
                    status,
                    hasWidgets = { false },
                    onNoWidgets = { cancelled++ },
                    updateWidgets = { widgetUpdates++ },
                )
            val outcome = job.run()
            assertEquals(VanRefreshOutcome.DONE, outcome)
            assertEquals(1, cancelled)
            assertEquals(0, repo.refreshCalls)
            assertEquals(0, widgetUpdates)
        }

    @Test
    fun `widget state derivation, token beats cache and failure rides along`() {
        val now = java.time.Instant.parse("2026-10-18T12:00:00Z")
        val cached = CachedVanStatus(VanStatus(), now.toEpochMilli())
        assertEquals(VanWidgetState.NeedsSetup, vanWidgetState("", cached, false, now))
        assertEquals(VanWidgetState.NoData, vanWidgetState("t", null, false, now))
        val data = vanWidgetState("t", cached, true, now) as VanWidgetState.Data
        assertTrue(data.refreshFailed)
        assertFalse((vanWidgetState("t", cached, false, now) as VanWidgetState.Data).refreshFailed)
    }

    @Test
    fun `map refresh rides a successful run with the cached location, and never breaks the data refresh`() =
        runTest {
            val location =
                com.revel.obdgauge.app.van
                    .VanLocation(lat = 39.0, lon = -108.5)
            val repo = FakeRepository(VanRefreshResult.Success(VanStatus(location = location)))
            val calls = mutableListOf<Pair<Double?, Double?>>()
            val job =
                VanRefreshJob(
                    repo,
                    FakeTokens("tok"),
                    status,
                    refreshMap = { lat, lon ->
                        calls += lat to lon
                        error("boom")
                    },
                    updateWidgets = { widgetUpdates++ },
                )
            assertEquals(VanRefreshOutcome.DONE, job.run())
            assertEquals(listOf<Pair<Double?, Double?>>(39.0 to -108.5), calls)
            assertEquals(1, widgetUpdates)
        }

    @Test
    fun `map is not touched on failure, no token, or no widgets`() =
        runTest {
            var mapCalls = 0

            fun job(
                result: VanRefreshResult,
                token: String = "tok",
                widgets: Boolean = true,
            ) = VanRefreshJob(
                FakeRepository(result),
                FakeTokens(token),
                status,
                hasWidgets = { widgets },
                refreshMap = { _, _ -> mapCalls++ },
                updateWidgets = {},
            )
            job(VanRefreshResult.NetworkError("x")).run()
            job(VanRefreshResult.Success(VanStatus()), token = "").run()
            job(VanRefreshResult.Success(VanStatus()), widgets = false).run()
            assertEquals(0, mapCalls)
        }
}
