package com.revel.obdgauge.app.van

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * OBD-97: the read-only widget token, in its OWN app-private DataStore file (`van_token`) rather than
 * `AppSettings`' file — so the backup rules (`res/xml/backup_rules.xml`) can exclude exactly the
 * secret without also dropping every user setting on a restore. An interface so tests (and the
 * demo fake) never touch disk.
 */
interface VanTokenStore {
    /** The saved token, trimmed; empty when none is set. */
    val token: Flow<String>

    suspend fun setToken(token: String)
}

class DataStoreVanTokenStore(
    private val dataStore: DataStore<Preferences>,
) : VanTokenStore {
    override val token: Flow<String> = dataStore.data.map { it[KEY_TOKEN].orEmpty() }

    override suspend fun setToken(token: String) {
        dataStore.edit { it[KEY_TOKEN] = token.trim() }
    }

    private companion object {
        val KEY_TOKEN = stringPreferencesKey("widget_token")
    }
}

/**
 * OBD-97: last-good response for instant/offline render (and OBD-98's widget). Stores the RAW v1 body
 * + fetch time, not a second serialization format: [VanStatusParser] is the one reader, so a cache
 * written by an older app build is re-validated (and `v`-gated) on every read.
 */
interface VanCacheStore {
    val cached: Flow<CachedVanStatus?>

    suspend fun save(
        body: String,
        fetchedAtEpochMillis: Long,
    )
}

class DataStoreVanCacheStore(
    private val dataStore: DataStore<Preferences>,
) : VanCacheStore {
    override val cached: Flow<CachedVanStatus?> = dataStore.data.map(::decode)

    override suspend fun save(
        body: String,
        fetchedAtEpochMillis: Long,
    ) {
        dataStore.edit {
            it[KEY_BODY] = body
            it[KEY_FETCHED_AT] = fetchedAtEpochMillis
        }
    }

    private fun decode(preferences: Preferences): CachedVanStatus? {
        val body = preferences[KEY_BODY]
        val fetchedAt = preferences[KEY_FETCHED_AT]
        // A cache that no longer parses (or is a different version) is treated as empty, never an error.
        return if (body == null || fetchedAt == null) {
            null
        } else {
            (VanStatusParser.parse(body) as? VanParseResult.Parsed)?.let { CachedVanStatus(it.status, fetchedAt) }
        }
    }

    private companion object {
        val KEY_BODY = stringPreferencesKey("body")
        val KEY_FETCHED_AT = longPreferencesKey("fetched_at_epoch_millis")
    }
}
