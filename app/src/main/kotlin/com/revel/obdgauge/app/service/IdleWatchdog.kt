package com.revel.obdgauge.app.service

import com.revel.obdgauge.model.Reading

/**
 * OBD-69: apply one [VehicleDataSource.readings] emission to the idle signal. A non-empty map is a
 * *candidate* for data — stamp [tracker] at [nowMillis] and [refreshWakeLock] (re-hold the wake
 * lock, so a live screen-off session stays awake) only if [IdleActivityTracker.recordIfChanged]
 * says its CONTENT is actually new (OBD-92 below). An empty map (session start/clear, or a
 * never-connected forced-stale publish) is NOT data: return without touching either, so the stamp
 * keeps ageing and the watchdog can still fire on a session that never connects.
 *
 * This is the load-bearing non-empty guard, pulled out of the collector so both halves are
 * unit-testable directly (`IdleWatchdogTest`) rather than only incidentally through the demo fake.
 *
 * ### OBD-92: hardened against [Reading.timestamp] churn
 * [VehicleDataSource] republishes the whole map every poll cycle with a fresh [Reading.timestamp]
 * on every entry, whether or not any decoded value actually changed — and `timestamp` is part of
 * [Reading]'s `equals`. Stamping on "the map compared unequal to last time" (this function's
 * original OBD-69 shape) therefore never stops resetting the clock as long as ANY one PID keeps
 * answering, even a parked engine's coolant trickling the same decoded reading cycle after cycle —
 * exactly the admitted gap in [checkWedgeAndMaybeReconnect]'s own KDoc. [contentSnapshot] strips
 * the timestamp before comparing, so this backstop only counts a cycle as activity when the
 * DECODED content genuinely moved — the 20-minute timeout (and the 25-minute wake-lock backstop
 * riding on the same stamp) are now a real last-resort stop even when one PID never stops
 * answering, without weakening the existing "link fully dark → stop" behavior above at all.
 */
internal fun applyReadingsToIdleSignal(
    readings: Map<String, Reading>,
    nowMillis: Long,
    tracker: IdleActivityTracker,
    refreshWakeLock: () -> Unit,
) {
    if (readings.isEmpty()) return
    if (tracker.recordIfChanged(contentSnapshot(readings), nowMillis)) refreshWakeLock()
}

/**
 * OBD-92: one [Reading], minus [Reading.timestamp] — see [applyReadingsToIdleSignal]'s KDoc for
 * why the timestamp has to be excluded from the equality this backstop keys on. `internal`, not
 * `private`: it appears in [IdleActivityTracker.recordIfChanged]'s own signature.
 */
internal data class ReadingContent(
    val value: Double,
    val stale: Boolean,
)

private fun contentSnapshot(readings: Map<String, Reading>): Map<String, ReadingContent> =
    readings.mapValues { (_, reading) -> ReadingContent(reading.value, reading.stale) }

/**
 * OBD-69 idle battery-saver — the timing decision behind [ObdConnectionService]'s idle watchdog.
 *
 * Kept a pure top-level function (fed `now` rather than reading a clock itself) so every case is
 * unit-tested with plain values and no Robolectric — the same "test the seam directly" split as
 * [startForegroundDegrading] and [shouldPostNotification] in `ObdConnectionService.kt`. The
 * watchdog coroutine that drives it lives in the service and does nothing but call this on a
 * coarse interval; all the timing lives here.
 *
 * @param lastDataAtMillis when the dongle last produced a data sample (see [IdleActivityTracker]),
 *   in the same monotonic domain as [nowMillis] (`SystemClock.elapsedRealtime`).
 * @param nowMillis the current instant, same domain.
 * @param idleTimeoutMillis how long with no data before the service should stop.
 * @return `true` once the gap has reached [idleTimeoutMillis], so the service can stop, release its
 *   wake lock, and let the device Doze. The boundary is inclusive (`>=`): at exactly the timeout it
 *   stops — one fewer coarse tick spent holding the CPU awake for nothing.
 */
internal fun shouldStopForIdle(
    lastDataAtMillis: Long,
    nowMillis: Long,
    idleTimeoutMillis: Long,
): Boolean = nowMillis - lastDataAtMillis >= idleTimeoutMillis

/**
 * The single mutable timestamp the idle watchdog reads: when the dongle last produced a data
 * sample. Held here rather than as a field on the Android [ObdConnectionService] so the
 * reset-on-data behaviour is unit-testable without Robolectric.
 *
 * The service writes it from its readings collector on every non-empty emission, and initialises
 * it to service-start time — so a session that never connects still counts from start toward the
 * timeout (the "app left open, vehicle off, dongle never answers" case). Written from a coroutine
 * and read from another, so the field is `@Volatile`.
 */
internal class IdleActivityTracker {
    @Volatile
    var lastDataAtMillis: Long = 0L
        private set

    // OBD-92: the last readings CONTENT this tracker stamped on (timestamp excluded — see
    // applyReadingsToIdleSignal's KDoc). Not @Volatile: unlike lastDataAtMillis (read by the
    // watchdog coroutine too), this is only ever touched from the single readings-collector
    // coroutine that calls recordIfChanged, one emission at a time.
    private var lastContent: Map<String, ReadingContent> = emptyMap()

    /** Record that data (or the service's own start) happened at [nowMillis]. */
    fun record(nowMillis: Long) {
        lastDataAtMillis = nowMillis
    }

    /**
     * OBD-92: like [record], but only if [content] actually differs from the content last
     * recorded — see [applyReadingsToIdleSignal]'s KDoc for why. Returns whether it did, so the
     * caller knows whether this cycle counts as activity worth also refreshing the wake lock for.
     */
    fun recordIfChanged(
        content: Map<String, ReadingContent>,
        nowMillis: Long,
    ): Boolean {
        if (content == lastContent) return false
        lastContent = content
        lastDataAtMillis = nowMillis
        return true
    }
}
