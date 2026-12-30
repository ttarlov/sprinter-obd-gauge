package com.revel.obdgauge.app.van.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration

/**
 * OBD-98: the widget's refresh worker. A [CoroutineWorker] runs `doWork` off the main thread; the fetch
 * additionally hops to `Dispatchers.IO`. Entirely separate from `ObdConnectionService` — no foreground
 * service, no wakelock. Dependencies come through a Hilt entry point ([VanWidgetEntryPoint]) rather than
 * `hilt-work`, so no extra processor or WorkerFactory.
 */
class VanRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val entry = EntryPointAccessors.fromApplication(applicationContext, VanWidgetEntryPoint::class.java)
            val job =
                VanRefreshJob(
                    repository = entry.repository(),
                    tokenStore = entry.tokenStore(),
                    statusStore = entry.statusStore(),
                    updateWidgets = { VanWidget().updateAll(applicationContext) },
                    hasWidgets = { VanRefreshScheduler.hasWidgets(applicationContext) },
                    onNoWidgets = { VanRefreshScheduler.cancelAll(applicationContext) },
                    refreshMap = { lat, lon -> entry.mapSnapshotter().refreshIfMoved(lat, lon) },
                )
            when (job.run()) {
                VanRefreshOutcome.DONE -> Result.success()
                VanRefreshOutcome.RETRY -> Result.retry()
            }
        }
}

/**
 * OBD-98: schedules [VanRefreshWorker]. Both entry points no-op unless a Van widget is actually on a
 * home screen, so an app with no widget never touches WorkManager at all (and `onDisabled` cancels it).
 */
object VanRefreshScheduler {
    const val PERIODIC_WORK_NAME = "van_widget_refresh"
    const val ONE_SHOT_WORK_NAME = "van_widget_refresh_now"

    /** Android's PeriodicWorkRequest floor; the tracker reports every 5 min (WiFi) / 60 min (LTE). */
    private const val PERIOD_MINUTES = 15L
    private const val BACKOFF_MINUTES = 1L
    val PERIOD: Duration = Duration.ofMinutes(PERIOD_MINUTES)
    val BACKOFF_DELAY: Duration = Duration.ofMinutes(BACKOFF_MINUTES)

    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun periodicRequest(): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<VanRefreshWorker>(PERIOD)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY)
            .build()

    fun oneShotRequest(): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<VanRefreshWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY)
            .build()

    /** Keeps the existing schedule if there is one (UNIQUE + KEEP), so re-calling it never resets the clock. */
    fun ensurePeriodic(context: Context) {
        WorkManager
            .getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, periodicRequest())
    }

    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
        WorkManager.getInstance(context).cancelUniqueWork(ONE_SHOT_WORK_NAME)
    }

    /** App open: make sure the periodic work exists and fetch now. */
    fun onAppOpen(context: Context) {
        if (!hasWidgets(context)) return
        ensurePeriodic(context)
        refreshNow(context)
    }

    /** Van-screen pull-to-refresh: one immediate fetch (KEEP — a run already queued/running is enough). */
    fun refreshNow(context: Context) {
        if (!hasWidgets(context)) return
        WorkManager
            .getInstance(context)
            .enqueueUniqueWork(ONE_SHOT_WORK_NAME, ExistingWorkPolicy.KEEP, oneShotRequest())
    }

    internal fun hasWidgets(context: Context): Boolean =
        AppWidgetManager
            .getInstance(context)
            .getAppWidgetIds(ComponentName(context, VanWidgetReceiver::class.java))
            .isNotEmpty()
}
