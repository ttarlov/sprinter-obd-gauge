package com.revel.obdgauge.app.van.widget

import com.revel.obdgauge.app.van.VanRefreshResult
import com.revel.obdgauge.app.van.VanStatusRepository
import com.revel.obdgauge.app.van.VanTokenStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/** What the worker should tell WorkManager. */
enum class VanRefreshOutcome {
    /** Done (fresh data, or a failure retrying can't fix): wait for the next periodic slot. */
    DONE,

    /** Transient network failure: let WorkManager back off exponentially and try again. */
    RETRY,
}

/**
 * OBD-98: the worker's logic with no WorkManager types, so it is unit-testable against fakes. Fetch via
 * the repository (which writes the cache on success) → record success/failure → [refreshMap] (OBD-101,
 * fetch-on-move) → [updateWidgets].
 * With no token it short-circuits before the repository is touched; nothing here blocks the main thread
 * (the repository does its I/O on `Dispatchers.IO`).
 */
@Suppress("LongParameterList") // each is a distinct seam faked in VanRefreshJobTest; the trailing lambda stays last.
class VanRefreshJob(
    private val repository: VanStatusRepository,
    private val tokenStore: VanTokenStore,
    private val statusStore: VanWidgetStatusStore,
    private val hasWidgets: () -> Boolean = { true },
    private val onNoWidgets: () -> Unit = {},
    private val refreshMap: suspend (lat: Double?, lon: Double?) -> Unit = { _, _ -> },
    private val updateWidgets: suspend () -> Unit,
) {
    suspend fun run(): VanRefreshOutcome {
        // Self-terminating: if the host never delivered onDisabled, don't poll forever for nothing.
        if (!hasWidgets()) {
            onNoWidgets()
            return VanRefreshOutcome.DONE
        }
        return refresh()
    }

    private suspend fun refresh(): VanRefreshOutcome {
        if (tokenStore.token.first().isBlank()) {
            updateWidgets()
            return VanRefreshOutcome.DONE
        }
        val result = repository.refresh()
        statusStore.setLastRefreshFailed(result !is VanRefreshResult.Success)
        // OBD-101: rides this same run (no extra wake source); only after a good fetch, only if the van moved.
        if (result is VanRefreshResult.Success) {
            val location = result.status.location
            try {
                refreshMap(location.lat, location.lon)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A map is decoration: never let it fail the data refresh.
            }
        }
        updateWidgets()
        return if (result is VanRefreshResult.NetworkError) VanRefreshOutcome.RETRY else VanRefreshOutcome.DONE
    }
}
