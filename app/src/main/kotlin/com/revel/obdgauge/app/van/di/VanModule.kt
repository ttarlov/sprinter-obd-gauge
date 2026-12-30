package com.revel.obdgauge.app.van.di

import android.content.Context
import android.content.pm.PackageManager
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import com.revel.obdgauge.app.BuildConfig
import com.revel.obdgauge.app.van.DataStoreVanCacheStore
import com.revel.obdgauge.app.van.DataStoreVanTokenStore
import com.revel.obdgauge.app.van.VanCacheStore
import com.revel.obdgauge.app.van.VanTokenStore
import com.revel.obdgauge.app.van.widget.DataStoreVanWidgetStatusStore
import com.revel.obdgauge.app.van.widget.FileVanMapStore
import com.revel.obdgauge.app.van.widget.HttpUrlVanStaticMapApi
import com.revel.obdgauge.app.van.widget.VanMapSnapshotter
import com.revel.obdgauge.app.van.widget.VanMapStore
import com.revel.obdgauge.app.van.widget.VanWidgetStatusStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.security.MessageDigest
import java.time.Clock
import javax.inject.Qualifier
import javax.inject.Singleton

/**
 * OBD-97: the real wall-clock [Clock] for "checked in Xm ago" — same reason as `MaintenanceClock`:
 * the app's unqualified [Clock] is an epoch-anchored FAKE on `demo`, which would make every
 * check-in look 56 years old.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class VanClock

/**
 * OBD-97 van-data persistence: two tiny DataStore files, separate from `obd_app_settings` so the
 * backup rules can exclude exactly these two — `datastore/van_token.preferences_pb` (the secret) and
 * `datastore/van_status_cache.preferences_pb` — without losing user settings on restore. The names
 * here MUST match `res/xml/backup_rules.xml` / `data_extraction_rules.xml`.
 *
 * Flavor-common; the repository binding itself is per-flavor (`src/demo|prod/.../van/di`).
 */
@Module
@InstallIn(SingletonComponent::class)
object VanModule {
    @Provides
    @Singleton
    fun provideVanTokenStore(
        @ApplicationContext context: Context,
    ): VanTokenStore = DataStoreVanTokenStore(dataStore(context, TOKEN_STORE_NAME))

    @Provides
    @Singleton
    fun provideVanCacheStore(
        @ApplicationContext context: Context,
    ): VanCacheStore = DataStoreVanCacheStore(dataStore(context, CACHE_STORE_NAME))

    /** OBD-98: the widget worker's last-outcome flag; no secret, so it isn't in the backup exclusions. */
    @Provides
    @Singleton
    fun provideVanWidgetStatusStore(
        @ApplicationContext context: Context,
    ): VanWidgetStatusStore = DataStoreVanWidgetStatusStore(dataStore(context, WIDGET_STORE_NAME))

    @Provides
    @Singleton
    fun provideVanMapStore(
        @ApplicationContext context: Context,
    ): VanMapStore = FileVanMapStore(File(context.filesDir, MAP_DIR_NAME))

    /** OBD-101: no key (CI, the gate) or the network-free `demo` flavor → null api → the snapshotter no-ops. */
    @Provides
    @Singleton
    fun provideVanMapSnapshotter(
        @ApplicationContext context: Context,
        store: VanMapStore,
    ): VanMapSnapshotter {
        val key = BuildConfig.MAPS_API_KEY
        val api =
            if (key.isBlank() || BuildConfig.FLAVOR == "demo") {
                null
            } else {
                HttpUrlVanStaticMapApi(key, context.packageName, signingCertSha1(context))
            }
        return VanMapSnapshotter(store, api)
    }

    @Suppress("DEPRECATION")
    private fun signingCertSha1(context: Context): String? =
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            val cert = info.signatures?.firstOrNull()?.toByteArray() ?: return null
            MessageDigest.getInstance("SHA-1").digest(cert).joinToString("") { "%02X".format(it) }
        }.getOrNull()

    @Provides
    @VanClock
    fun provideVanClock(): Clock = Clock.systemDefaultZone()

    private fun dataStore(
        context: Context,
        name: String,
    ): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            produceFile = { context.preferencesDataStoreFile(name) },
        )

    private const val TOKEN_STORE_NAME = "van_token"
    private const val CACHE_STORE_NAME = "van_status_cache"
    private const val WIDGET_STORE_NAME = "van_widget"
    private const val MAP_DIR_NAME = "van_widget_map"
}
