package com.revel.obdgauge.app.preflight

import com.revel.obdgauge.app.service.EngineOffAction
import com.revel.obdgauge.model.LinkState

/**
 * OBD-91: the preflight checklist's pure "should it pop right now" decision — Android-free, fed a
 * plain sequence of `(enabled, connection, engineOffAction)` observations exactly the way
 * [com.revel.obdgauge.app.service.EngineOffPromptController] is fed plain `(now, rpm, userPresent,
 * recording)` observations, so it's unit-testable with hand-built [LinkState]/[EngineOffAction]
 * values and no Android/Robolectric/Flow machinery (`PreflightChecklistControllerTest`).
 *
 * ### The two triggers
 * 1. **App launch.** [evaluate]'s very first call always fires — mirrors `DashboardViewModel`'s
 *    own "eager-seed once in init{}" pattern elsewhere in that class. One-shot: consumed on that
 *    first call regardless of [enabled], so toggling the feature on later in the same process
 *    never retroactively pops a launch check that already passed.
 * 2. **Ignition cycle: a genuine engine-off, then a fresh [LinkState.Ready].** Reuses the existing
 *    OBD-71 engine-off machinery ([EngineOffBridge]'s [EngineOffAction] — already collected by
 *    `DashboardViewModel` for the "Engine off — keep monitoring?" dialog) rather than inventing a
 *    new RPM-based detector: an [EngineOffAction.Stop] EDGE (the service's own deliberate,
 *    debounced "the engine is confirmed off, tear the link down" decision — see that class's
 *    KDoc) arms [pendingIgnitionCycle]; the next [LinkState.Ready] EDGE after that (the dongle
 *    reconnecting once the ignition is truly back on) consumes it and fires. Both are edges
 *    (this-vs-previous-observation), not levels, so this is idempotent to being re-evaluated on
 *    every unrelated settings/readings change [DashboardViewModel]'s `combine()` produces.
 *
 * ### Why this, not a raw RPM watch
 * [EngineOffAction.Stop] is already the DEBOUNCED, confirmed "engine off" signal (45 s of
 * continuous RPM==0 — see `EngineOffPromptController`'s KDoc) — a momentary BLE hiccup or GATT
 * reconnect mid-drive never reaches it, so a "brief reconnect blip" (spec's own words) that
 * bounces the link through Connecting/Error and back to Ready WITHOUT an intervening
 * [EngineOffAction.Stop] leaves [pendingIgnitionCycle] `false` and is correctly ignored — the
 * debounce this issue asks for falls out of reusing OBD-71's own debounce rather than needing a
 * second one here.
 *
 * ### A known gap (flagged for review/hardware-verify)
 * "Keep monitoring" (OBD-71) can leave the BLE link connected THROUGH an actual key-off/key-on —
 * that design lets the user watch oil/coolant with the engine off, and if the ignition comes
 * back on before they go absent, [EngineOffAction.Stop] never fires and the link never drops. That
 * is a genuine ignition cycle this controller will NOT re-pop for, since it has no independent
 * "ignition" signal — only the tear-down/reconnect one. Accepted trade-off for this issue (the
 * spec explicitly offers "a Ready-edge after a real link drop" as one of three valid detectors).
 *
 * Dismissal ("X" or all-items-checked) needs no method here at all: it is pure UI state
 * ([PreflightChecklistOverlay]'s caller just stops rendering it) — nothing re-arms
 * [pendingIgnitionCycle] except a fresh [EngineOffAction.Stop] edge, so a dismissed overlay simply
 * doesn't come back until the next genuine cycle, for free.
 */
internal class PreflightChecklistController {
    private var launchPending = true
    private var pendingIgnitionCycle = false
    private var previousConnection: LinkState? = null
    private var previousEngineOffStop = false

    /**
     * One step of the state machine — call on every `(connection, engineOffAction)` observation
     * (production: `DashboardViewModel`'s `combine()` of `dataSource.connection` and
     * `EngineOffBridge.state`, alongside the feature's Settings toggle). Returns whether the
     * checklist should pop THIS call — a one-shot pulse, never re-emitted for the same edge.
     */
    fun evaluate(
        enabled: Boolean,
        connection: LinkState,
        engineOffAction: EngineOffAction,
    ): Boolean {
        val engineOffStop = engineOffAction is EngineOffAction.Stop
        val stopEdge = engineOffStop && !previousEngineOffStop
        val readyEdge = connection == LinkState.Ready && previousConnection != LinkState.Ready
        previousEngineOffStop = engineOffStop
        previousConnection = connection

        if (stopEdge) pendingIgnitionCycle = true

        val launchTrigger = launchPending
        launchPending = false

        val ignitionTrigger = readyEdge && pendingIgnitionCycle
        if (ignitionTrigger) pendingIgnitionCycle = false

        return enabled && (launchTrigger || ignitionTrigger)
    }
}
