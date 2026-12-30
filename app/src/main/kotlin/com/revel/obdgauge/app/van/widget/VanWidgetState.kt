package com.revel.obdgauge.app.van.widget

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.revel.obdgauge.app.van.CachedVanStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant

/**
 * OBD-98: what the home-screen widget renders. Derived ONLY from the OBD-97 DataStore cache, the saved
 * token, and the worker's last-outcome flag — the widget never touches the network.
 */
sealed interface VanWidgetState {
    /** No token saved: the widget can't ever fetch, so it says where to fix that. */
    data object NeedsSetup : VanWidgetState

    /** A token exists but nothing has ever been fetched (or the cache no longer parses): renders "—". */
    data object NoData : VanWidgetState

    /**
     * The last-good response. [refreshFailed] = the most recent worker run couldn't refresh it, so the
     * age dot goes red regardless of how recent the check-in looks. [now] is render time, for the age.
     */
    data class Data(
        val cached: CachedVanStatus,
        val refreshFailed: Boolean,
        val now: Instant,
    ) : VanWidgetState
}

/** Pure mapping so every state rule is a JVM unit test. A blank token wins over any cache. */
fun vanWidgetState(
    token: String,
    cached: CachedVanStatus?,
    refreshFailed: Boolean,
    now: Instant,
): VanWidgetState =
    when {
        token.isBlank() -> VanWidgetState.NeedsSetup
        cached == null -> VanWidgetState.NoData
        else -> VanWidgetState.Data(cached, refreshFailed, now)
    }

/**
 * OBD-98: whether the last background refresh failed (offline, 401, bad version) — the one fact the
 * OBD-97 cache can't carry, since a failure never overwrites the last-good body. Own tiny DataStore
 * file (`van_widget`), no secret in it. An interface so worker tests never touch disk.
 */
interface VanWidgetStatusStore {
    val lastRefreshFailed: Flow<Boolean>

    suspend fun setLastRefreshFailed(failed: Boolean)
}

class DataStoreVanWidgetStatusStore(
    private val dataStore: DataStore<Preferences>,
) : VanWidgetStatusStore {
    override val lastRefreshFailed: Flow<Boolean> = dataStore.data.map { it[KEY_FAILED] ?: false }

    override suspend fun setLastRefreshFailed(failed: Boolean) {
        dataStore.edit { it[KEY_FAILED] = failed }
    }

    private companion object {
        val KEY_FAILED = booleanPreferencesKey("last_refresh_failed")
    }
}
