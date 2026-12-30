package com.revel.obdgauge.app.service

import com.revel.obdgauge.model.PidIds
import com.revel.obdgauge.model.Reading

/**
 * OBD-71: what one [com.revel.obdgauge.model.VehicleDataSource.readings] emission says about the
 * engine, read off [PidIds.RPM] — the input [EngineOffPromptController.evaluate] debounces into
 * "engine off."
 *
 * - [RUNNING]: RPM present, fresh (`!stale`), and `> 0`.
 * - [OFF]: RPM present, fresh, and `== 0` — the engine just stopped, or has been stopped a while.
 * - [AMBIGUOUS]: RPM absent from this emission, or present but stale — the signature of a BLE
 *   dropout losing specifically the FAST-priority RPM poll for a cycle or two, not a parked
 *   vehicle. On its own this neither confirms nor denies engine-off. OBD-92: fed alongside
 *   `linkReady`, [EngineOffPromptController.evaluate] additionally arms on a *sustained* run of
 *   this signal while the link is otherwise `Ready` — this function stays a pure read of the
 *   readings map either way; see that method's KDoc for the arming rule.
 */
internal enum class RpmSignal { RUNNING, OFF, AMBIGUOUS }

internal fun rpmSignal(readings: Map<String, Reading>): RpmSignal {
    val rpm = readings[PidIds.RPM]
    return when {
        rpm == null || rpm.stale -> RpmSignal.AMBIGUOUS
        rpm.value > 0 -> RpmSignal.RUNNING
        else -> RpmSignal.OFF
    }
}

/**
 * OBD-71: what [ObdConnectionService] should do right now about the engine-off signal, as decided
 * by [EngineOffPromptController.evaluate] on each tick. Idempotent to re-read every tick (mirrors
 * `shouldPostNotification`'s dedupe-by-diffing shape, `ObdConnectionService.kt`) — the UI layer
 * reacts to CHANGES in this value published through [EngineOffBridge]; nothing calls into this
 * class directly except [ObdConnectionService]. Public (not `internal` like [RpmSignal]/
 * [EngineOffPromptController]): it appears in `DashboardViewModel.engineOffAction`'s and
 * `EngineOffPromptHost`'s own public signatures, and Kotlin doesn't allow a public member to
 * expose an `internal` type — same reason `RecordingState` (its OBD-70 analogue) is public too.
 */
sealed interface EngineOffAction {
    /** Engine running, engine-off not yet debounced-confirmed, or a recording is in progress. */
    data object None : EngineOffAction

    /** User present: show/keep showing the "Engine off — keep monitoring?" dialog. */
    data class ShowPrompt(
        val deadlineMillis: Long,
    ) : EngineOffAction

    /** Tear the connection down via the existing OBD-69 stop path. */
    data object Stop : EngineOffAction
}

/**
 * OBD-71: the engine-off + user-presence decision — "keep alive if (engine running) OR (user
 * actively watching); only stop when the engine's off AND the user has walked away".
 * Pure/stateful-but-Android-free, mirroring [IdleActivityTracker] +
 * `shouldStopForIdle`'s split: the state lives here, [evaluate] is fed a monotonic `now`
 * (production: `SystemClock.elapsedRealtime`) rather than reading a clock itself, so every branch
 * is unit-testable with plain `Long`s (`EngineOffWatchdogTest`) and no Robolectric.
 *
 * ### Why this is a second, independent watchdog rather than a replacement for OBD-69's
 * OBD-69's original "any non-empty readings emission is activity" idle backstop stays exactly as
 * it was (`IdleWatchdog.kt`) — it remains the generic no-data/link-down safety net for a session
 * that goes fully dark for any reason. This class is a second, faster-acting, MORE SPECIFIC
 * trigger: it can positively identify "the engine is off" from RPM, which the generic backstop
 * cannot (a live dongle keeps answering non-RPM PIDs as a parked engine cools — see
 * `ObdConnectionService`'s class KDoc / OBD-71 for the full trace of why "any data"
 * alone was defeated, and why an earlier, since-reverted version of this fix made RPM==0 stop
 * unconditionally — the user may want to keep watching oil/coolant during a deliberate key-on/engine-off
 * session, so a pure engine-state trigger was too blunt). Either watchdog reaching its own stop
 * condition tears the same connection down the same way.
 *
 * ### OBD-92: sustained AMBIGUOUS, not just a fresh OFF, now arms the debounce
 * The original trigger above ([RpmSignal.OFF] only) missed this van's actual key-off signature:
 * the ECU stops answering the RPM PID entirely rather than reporting a clean `0`, which reads as
 * [RpmSignal.AMBIGUOUS] forever, not [RpmSignal.OFF] — so [rpmZeroSinceMillis] never started and
 * the whole machine below never ran. [evaluate]'s `linkReady` parameter is the fix: AMBIGUOUS that
 * persists continuously for longer than [ambiguousArmingMillis] *while the link is otherwise
 * `Ready`* — the signature of a parked engine gone quiet, not a BLE dropout or a fully-down link —
 * is folded into the SAME [rpmZeroSinceMillis] clock [RpmSignal.OFF] already drives, so every
 * phase below (debounce, prompt, keep-monitoring, silent stop) runs identically either way. A
 * *transient* AMBIGUOUS (below the tolerance) still touches nothing, exactly as before — the
 * ride-through-a-hiccup behavior is unchanged, just given a ceiling. AMBIGUOUS while the link is
 * NOT `Ready` also still touches nothing: a fully-down link is OBD-69's idle backstop and
 * `:core:ble`'s reconnect budget to bound, not this trigger's (see OBD-92's Gate
 * consideration) — this class stays exactly as ignorant of *why* the link isn't Ready as it always
 * was of BLE, `linkReady` being the one Boolean [ObdConnectionService] derives for it.
 *
 * ### The phases [evaluate] walks through
 * 1. **Debounce.** [RpmSignal.OFF] starts a clock ([rpmZeroSinceMillis]); it must read OFF (or
 *    sustained-AMBIGUOUS-while-`Ready`, OBD-92 above) continuously for [engineOffDebounceMillis]
 *    before "engine off" is CONFIRMED — a brief 0 during a stall/restart must not trigger
 *    anything. [RpmSignal.RUNNING] clears the clock (and every other piece of state below,
 *    including the OBD-92 arming clock) outright. A [RpmSignal.AMBIGUOUS] run below
 *    [ambiguousArmingMillis], or one arriving while the link is not `Ready`, touches nothing: it
 *    neither confirms nor denies, so an in-progress debounce (or an already-confirmed off) rides
 *    through a momentary BLE hiccup unaffected.
 * 2. **Once confirmed off, branch on [userPresent].** Present: a 20-second countdown
 *    ([EngineOffAction.ShowPrompt]) the user can cancel with [keepMonitoringTapped] — this is the
 *    whole reason presence matters: a user may be watching oil/coolant temps with the engine off
 *    (heat-soak / key-on-engine-off diagnostics), not have the connection yanked out from under
 *    them. Absent: no prompt (nobody to see it) — a shorter silent grace, then
 *    [EngineOffAction.Stop]. This is the actual overnight-drain fix; a prompt can't help while
 *    nobody's watching.
 * 3. **After Keep-monitoring, don't nag.** [keepMonitoringTapped] suppresses the prompt/stop
 *    entirely while the user stays present. The moment [userPresent] later reads `false` (screen
 *    off/backgrounded) with the engine still off, the silent-grace clock starts fresh from THAT
 *    moment and the session falls through to the same silent stop — "keep monitoring" is not a
 *    permanent override, only a "not right now."
 *
 * [recording] inhibits every phase outright (OBD-70 seam, mirrors
 * `ObdConnectionService.checkIdleAndMaybeStop`'s own recording check) — an active recording is
 * benefit-in-progress even with the engine off.
 */
internal class EngineOffPromptController(
    private val engineOffDebounceMillis: Long = ENGINE_OFF_DEBOUNCE_MILLIS,
    private val promptTimeoutMillis: Long = ENGINE_OFF_PROMPT_TIMEOUT_MILLIS,
    private val silentGraceMillis: Long = ENGINE_OFF_SILENT_GRACE_MILLIS,
    private val ambiguousArmingMillis: Long = ENGINE_OFF_AMBIGUOUS_ARMING_MILLIS,
) {
    private var rpmZeroSinceMillis: Long? = null
    private var keepMonitoring = false
    private var absentSinceMillis: Long? = null

    /**
     * OBD-92: when a continuous run of [RpmSignal.AMBIGUOUS]-while-`Ready` started, or `null`
     * while there isn't one in progress. Cleared by [reset] (a [RpmSignal.RUNNING] reading) and by
     * [RpmSignal.OFF] taking over the direct clock; otherwise carried forward run-to-run so a
     * dropout that outlasts [ambiguousArmingMillis] is caught even though this method is called
     * once per tick, not once per dropout.
     */
    private var ambiguousSinceMillis: Long? = null

    /** The dialog's "Keep monitoring" tap — see class KDoc phase 3. */
    fun keepMonitoringTapped() {
        keepMonitoring = true
        absentSinceMillis = null
    }

    /**
     * @param linkReady OBD-92: whether the link is currently `Ready` — i.e. the dongle is
     *   connected and answering, it is specifically the RPM poll that has gone quiet, as opposed
     *   to the whole link being down. Only [rpm] `== `[RpmSignal.AMBIGUOUS] ever consults this; see
     *   the class KDoc's OBD-92 section for why a fully-down link must NOT arm this trigger.
     *   Defaults to `true` so every pre-OBD-92 caller (and test) that never mentions link state
     *   keeps behaving exactly as before.
     */
    fun evaluate(
        nowMillis: Long,
        rpm: RpmSignal,
        linkReady: Boolean = true,
        userPresent: Boolean,
        recording: Boolean,
    ): EngineOffAction {
        when (rpm) {
            RpmSignal.RUNNING -> reset()
            RpmSignal.OFF -> {
                ambiguousSinceMillis = null
                if (rpmZeroSinceMillis == null) rpmZeroSinceMillis = nowMillis
            }
            RpmSignal.AMBIGUOUS -> armOnSustainedAmbiguous(nowMillis, linkReady)
        }

        // Single expression body (ReturnCount) — offSinceMillis == null means RPM has never
        // read OFF (or was just cleared by RUNNING above); folded into the "not yet confirmed"
        // branch below rather than an early return.
        val confirmedAtMillis = rpmZeroSinceMillis?.plus(engineOffDebounceMillis)
        return when {
            confirmedAtMillis == null || nowMillis < confirmedAtMillis || recording -> EngineOffAction.None
            userPresent -> {
                absentSinceMillis = null
                evaluatePresent(confirmedAtMillis, nowMillis)
            }
            else -> evaluateAbsent(nowMillis)
        }
    }

    /**
     * OBD-92: the sustained-AMBIGUOUS arming rule (class KDoc). A link that is not `Ready` is a
     * different failure domain entirely (OBD-69's idle backstop / the reconnect budget) — this
     * leaves [ambiguousSinceMillis] untouched rather than either starting or clearing it, so a
     * flap in and out of `Ready` cannot shave time off the tolerance by accident. Once
     * [rpmZeroSinceMillis] is already set — by an earlier OFF, or by this same method on a
     * previous tick — arming again is a no-op: the debounce is already running.
     */
    private fun armOnSustainedAmbiguous(
        nowMillis: Long,
        linkReady: Boolean,
    ) {
        if (!linkReady) return
        val sinceMillis = ambiguousSinceMillis ?: nowMillis.also { ambiguousSinceMillis = it }
        if (rpmZeroSinceMillis == null && nowMillis - sinceMillis >= ambiguousArmingMillis) {
            rpmZeroSinceMillis = sinceMillis
        }
    }

    private fun evaluatePresent(
        confirmedAtMillis: Long,
        nowMillis: Long,
    ): EngineOffAction {
        if (keepMonitoring) return EngineOffAction.None
        val deadlineMillis = confirmedAtMillis + promptTimeoutMillis
        return if (nowMillis >= deadlineMillis) EngineOffAction.Stop else EngineOffAction.ShowPrompt(deadlineMillis)
    }

    private fun evaluateAbsent(nowMillis: Long): EngineOffAction {
        val sinceMillis = absentSinceMillis ?: nowMillis.also { absentSinceMillis = it }
        return if (nowMillis - sinceMillis >= silentGraceMillis) EngineOffAction.Stop else EngineOffAction.None
    }

    private fun reset() {
        rpmZeroSinceMillis = null
        keepMonitoring = false
        absentSinceMillis = null
        ambiguousSinceMillis = null
    }
}

// OBD-71: how long RPM must read a fresh, continuous 0 before "engine off" is confirmed — long
// enough that a stall-then-immediate-restart (or a momentary decode blip) never trips the prompt/
// silent-stop machinery, short enough that the fix still acts promptly once the engine is truly
// off. 45 s sits inside the spec's 30-60 s band.
private const val ENGINE_OFF_DEBOUNCE_MILLIS = 45 * 1000L

// OBD-71: the "Engine off — keep monitoring?" dialog's fixed countdown (spec).
private const val ENGINE_OFF_PROMPT_TIMEOUT_MILLIS = 20 * 1000L

// OBD-71: the silent (no-dialog) grace once the user is confirmed absent with the engine off —
// short by design (this is the actual overnight-drain fix), but a little more forgiving than the
// prompt's 20 s since there's no user reaction to wait on — only room for a momentary screen-off/
// on flap (e.g. a dash mount's proximity sensor) not to trip a silent stop prematurely.
private const val ENGINE_OFF_SILENT_GRACE_MILLIS = 30 * 1000L

// OBD-92: how long RpmSignal.AMBIGUOUS may run continuously, with the link otherwise Ready, before
// it is treated the same as a confirmed OFF for the purpose of arming the debounce clock above.
// Sits inside the spec's 10-15 s band: long enough that a one-off missed FAST-priority RPM poll
// (this van's real BLE-hiccup signature — a cycle or two dropped, not a sustained silence) never
// falsely arms engine-off, short enough that an ECU that has genuinely gone quiet at key-off is
// caught well within one of OBD-71's own 45 s debounce windows.
private const val ENGINE_OFF_AMBIGUOUS_ARMING_MILLIS = 12 * 1000L
