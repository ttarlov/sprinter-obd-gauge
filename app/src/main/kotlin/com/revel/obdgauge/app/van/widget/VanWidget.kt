package com.revel.obdgauge.app.van.widget

import android.content.Context
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import com.revel.obdgauge.app.van.VanCacheStore
import com.revel.obdgauge.app.van.VanStatusRepository
import com.revel.obdgauge.app.van.VanTokenStore
import com.revel.obdgauge.app.van.di.VanClock
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock

/** OBD-98: how the worker and widget reach the app's singletons without `hilt-work` / `@AndroidEntryPoint`. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface VanWidgetEntryPoint {
    fun repository(): VanStatusRepository

    fun tokenStore(): VanTokenStore

    fun statusStore(): VanWidgetStatusStore

    fun cacheStore(): VanCacheStore

    /** OBD-101: the worker's fetch-on-move map fetcher. */
    fun mapSnapshotter(): VanMapSnapshotter

    /** OBD-101: the cached circular map the widget draws (read-only at render). */
    fun mapStore(): VanMapStore

    @VanClock
    fun clock(): Clock
}

/** A widget at least this tall AND wide gets the full layout; anything smaller the compact one. */
private val LARGE_MIN_WIDTH = 200.dp
private val LARGE_MIN_HEIGHT = 90.dp

/**
 * OBD-98: the Van home-screen widget. Reads ONLY the OBD-97 DataStore cache (+ token + last-outcome
 * flag) — never the network; fresh data arrives through [VanRefreshWorker], which calls `updateAll`.
 * [provideGlance] is suspend and runs off the main thread; DataStore reads additionally hop to IO.
 */
class VanWidget : GlanceAppWidget() {
    // Exact (not Responsive): the composable sees the widget's REAL size, so the layout threshold and the
    // grid's row budget scale with the actual cell — a taller widget shows more rows instead of a fixed one.
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(
        context: Context,
        id: GlanceId,
    ) {
        val entry = EntryPointAccessors.fromApplication(context.applicationContext, VanWidgetEntryPoint::class.java)
        val state =
            withContext(Dispatchers.IO) {
                vanWidgetState(
                    token = entry.tokenStore().token.first(),
                    cached = entry.cacheStore().cached.first(),
                    refreshFailed = entry.statusStore().lastRefreshFailed.first(),
                    now = entry.clock().instant(),
                )
            }
        val map = withContext(Dispatchers.IO) { entry.mapStore().loadBitmap() }
        val actions = actionsFor(context, state)
        provideContent {
            // OBD-101: per-widget choice, from THIS widget's own Glance state (keyed by its appWidgetId).
            val config = VanWidgetConfig(VanWidgetFieldSelection.read(currentState<Preferences>()))
            val size = LocalSize.current
            val layout =
                if (size.width >= LARGE_MIN_WIDTH && size.height >= LARGE_MIN_HEIGHT) {
                    VanWidgetLayout.LARGE
                } else {
                    VanWidgetLayout.COMPACT
                }
            VanWidgetContent(state, layout, actions, config, map)
        }
    }

    private fun actionsFor(
        context: Context,
        state: VanWidgetState,
    ): VanWidgetActions {
        val open: Action = actionStartActivity(VanDeepLink.openVan(context))
        val location = (state as? VanWidgetState.Data)?.cached?.status?.location
        val lat = location?.lat
        val lon = location?.lon
        val maps =
            if (lat != null &&
                lon != null
            ) {
                actionStartActivity(VanDeepLink.openMaps(context, lat, lon))
            } else {
                null
            }
        return VanWidgetActions(openVan = open, openMaps = maps)
    }
}

/** Manifest entry point for the provider (`res/xml/van_widget_info.xml`). Schedule follows widget lifetime. */
class VanWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = VanWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        VanRefreshScheduler.ensurePeriodic(context)
        VanRefreshScheduler.refreshNow(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        VanRefreshScheduler.cancelAll(context)
        // The cached map is the van's location: don't keep it once no widget shows it. File IO, so off the
        // main thread (goAsync keeps the receiver alive until it finishes); the work cancel above stays sync.
        val pending = goAsync()
        val store =
            EntryPointAccessors
                .fromApplication(
                    context.applicationContext,
                    VanWidgetEntryPoint::class.java,
                ).mapStore()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                store.clear()
            } finally {
                pending.finish()
            }
        }
    }
}
