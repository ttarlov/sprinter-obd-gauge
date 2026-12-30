package com.revel.obdgauge.app.van.widget

import android.annotation.SuppressLint
import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@SuppressLint("RestrictedApi") // WorkSpec is the only place a built request exposes its config.
class VanRefreshSchedulerTest {
    @Test
    fun `periodic request is 15 min, network-constrained, exponential backoff`() {
        val spec = VanRefreshScheduler.periodicRequest().workSpec
        assertEquals(VanRefreshScheduler.PERIOD.toMillis(), spec.intervalDuration)
        assertEquals(15 * 60_000L, spec.intervalDuration)
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(VanRefreshScheduler.BACKOFF_DELAY.toMillis(), spec.backoffDelayDuration)
        assertEquals(VanRefreshWorker::class.java.name, spec.workerClassName)
    }

    @Test
    fun `one-shot request carries the same constraint and backoff`() {
        val spec = VanRefreshScheduler.oneShotRequest().workSpec
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertTrue(!spec.isPeriodic)
    }

    @Test
    fun `periodic and one-shot use distinct unique names`() {
        assertTrue(VanRefreshScheduler.PERIODIC_WORK_NAME != VanRefreshScheduler.ONE_SHOT_WORK_NAME)
    }
}
