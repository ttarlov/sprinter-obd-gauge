package com.revel.obdgauge.app.preflight

import com.revel.obdgauge.app.service.EngineOffAction
import com.revel.obdgauge.model.LinkError
import com.revel.obdgauge.model.LinkState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Plain-JVM tests for OBD-91's "should the preflight checklist pop right now" decision — no
 * Android/Flow machinery, same discipline `EngineOffWatchdogTest` uses for its own pure controller.
 * [EngineOffAction.None] is a convenient stand-in wherever a test doesn't care about the
 * engine-off signal specifically.
 */
class PreflightChecklistControllerTest {
    // ---- launch: fires exactly once, first call only ----

    @Test
    fun `the very first evaluate call fires, even with nothing else going on`() {
        val controller = PreflightChecklistController()

        val shown = controller.evaluate(enabled = true, connection = LinkState.Disconnected, engineOffAction = NONE)

        assertTrue(shown)
    }

    @Test
    fun `a second call never re-fires the launch trigger on its own`() {
        val controller = PreflightChecklistController()
        controller.evaluate(enabled = true, connection = LinkState.Disconnected, engineOffAction = NONE)

        val shown = controller.evaluate(enabled = true, connection = LinkState.Disconnected, engineOffAction = NONE)

        assertFalse(shown)
    }

    @Test
    fun `disabled at launch never pops, and does not retroactively pop once enabled later`() {
        val controller = PreflightChecklistController()
        val atLaunch = controller.evaluate(enabled = false, connection = LinkState.Disconnected, engineOffAction = NONE)
        assertFalse(atLaunch)

        val afterEnabling =
            controller.evaluate(enabled = true, connection = LinkState.Disconnected, engineOffAction = NONE)

        assertFalse(afterEnabling)
    }

    // ---- ignition cycle: an EngineOffAction.Stop edge, then a Ready edge ----

    @Test
    fun `a Stop edge alone (still Disconnected) does not pop`() {
        val controller = PreflightChecklistController()
        controller.evaluate(enabled = true, connection = LinkState.Disconnected, engineOffAction = NONE) // launch

        val shown = controller.evaluate(enabled = true, connection = LinkState.Disconnected, engineOffAction = STOP)

        assertFalse(shown)
    }

    @Test
    fun `a Ready edge with no prior Stop (e_g_ the very first connect) does not pop`() {
        val controller = PreflightChecklistController()
        controller.evaluate(enabled = true, connection = LinkState.Disconnected, engineOffAction = NONE) // launch
        controller.evaluate(enabled = true, connection = LinkState.Scanning, engineOffAction = NONE)
        controller.evaluate(enabled = true, connection = LinkState.Connecting, engineOffAction = NONE)

        val shown = controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = NONE)

        assertFalse(shown)
    }

    @Test
    fun `Stop then a later Ready edge pops once`() {
        val controller = PreflightChecklistController()
        // launch, already Ready
        controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = NONE)
        // engine-off tear-down begins
        controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = STOP)
        // torn down
        controller.evaluate(enabled = true, connection = LinkState.Disconnected, engineOffAction = NONE)
        controller.evaluate(enabled = true, connection = LinkState.Scanning, engineOffAction = NONE)
        controller.evaluate(enabled = true, connection = LinkState.Connecting, engineOffAction = NONE)

        val shown = controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = NONE)

        assertTrue(shown)
    }

    @Test
    fun `the ignition-cycle pop is one-shot - a second Ready edge without a fresh Stop does not re-pop`() {
        val controller = PreflightChecklistController()
        controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = NONE) // launch
        controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = STOP)
        controller.evaluate(enabled = true, connection = LinkState.Disconnected, engineOffAction = NONE)
        controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = NONE) // consumes the pop

        // A second, unrelated drop/reconnect with no intervening Stop — e.g. a GATT hiccup.
        controller.evaluate(enabled = true, connection = LinkState.Error(LinkError.Timeout), engineOffAction = NONE)
        val shown = controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = NONE)

        assertFalse(shown)
    }

    @Test
    fun `a reconnect blip (drop and Ready again) with no Stop never pops - the debounce`() {
        val controller = PreflightChecklistController()
        // launch, already Ready
        controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = NONE)

        // Bounces through Error and back to Ready without ever seeing EngineOffAction.Stop.
        controller.evaluate(enabled = true, connection = LinkState.Error(LinkError.Timeout), engineOffAction = NONE)
        val shown = controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = NONE)

        assertFalse(shown)
    }

    @Test
    fun `disabled suppresses the ignition-cycle pop too, and does not resurface it once re-enabled`() {
        val controller = PreflightChecklistController()
        controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = NONE) // launch
        controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = STOP)
        controller.evaluate(enabled = true, connection = LinkState.Disconnected, engineOffAction = NONE)

        val whileDisabled = controller.evaluate(enabled = false, connection = LinkState.Ready, engineOffAction = NONE)
        assertFalse(whileDisabled)

        val afterReenabling =
            controller.evaluate(enabled = true, connection = LinkState.Scanning, engineOffAction = NONE)
        assertFalse(afterReenabling)
    }

    @Test
    fun `ShowPrompt (present-user countdown) is not itself a Stop edge`() {
        val controller = PreflightChecklistController()
        controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = NONE) // launch

        controller.evaluate(
            enabled = true,
            connection = LinkState.Ready,
            engineOffAction = EngineOffAction.ShowPrompt(deadlineMillis = 1_000L),
        )
        controller.evaluate(enabled = true, connection = LinkState.Disconnected, engineOffAction = NONE)
        val shown = controller.evaluate(enabled = true, connection = LinkState.Ready, engineOffAction = NONE)

        assertFalse(shown)
    }

    private companion object {
        val NONE = EngineOffAction.None
        val STOP = EngineOffAction.Stop
    }
}
