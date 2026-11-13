package org.aegisdroid.app.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnLifecycleTest {

    @Test
    fun `duplicate start requests while starting or running are ignored`() {
        val c = VpnSessionController()
        assertEquals(StartDecision.Proceed, c.decideStart())
        val g1 = c.beginStarting()
        assertEquals(VpnLifecycleState.STARTING, c.state)
        assertEquals(StartDecision.IgnoreAlreadyActive, c.decideStart())
        c.markRunning()
        assertEquals(VpnLifecycleState.RUNNING, c.state)
        assertEquals(StartDecision.IgnoreAlreadyActive, c.decideStart())
        assertEquals(g1, c.currentGeneration())
    }

    @Test
    fun `start during stopping is coalesced as restart`() {
        val c = VpnSessionController()
        c.beginStarting()
        c.markRunning()
        assertTrue(c.beginStopping(clearRestartIntent = false))
        assertEquals(VpnLifecycleState.STOPPING, c.state)
        val d = c.decideStart()
        assertTrue(d is StartDecision.CoalesceRestart)
        val restartWanted = c.markStopped()
        assertEquals(VpnLifecycleState.STOPPED, c.state)
        assertTrue(restartWanted)
    }

    @Test
    fun `explicit stop cancels coalesced restart`() {
        val c = VpnSessionController()
        c.beginStarting(); c.markRunning()
        assertTrue(c.beginStopping(clearRestartIntent = false))
        c.decideStart() // coalesce
        assertTrue(c.isRestartRequested())
        // explicit/terminal stop intent wins
        c.beginStopping(clearRestartIntent = true)
        assertFalse(c.markStopped())
    }

    @Test
    fun `duplicate stop is idempotent`() {
        val c = VpnSessionController()
        c.beginStarting(); c.markRunning()
        assertTrue(c.beginStopping())
        assertFalse(c.beginStopping())
        c.markStopped()
        assertFalse(c.beginStopping())
        assertEquals(VpnLifecycleState.STOPPED, c.state)
    }

    @Test
    fun `forceStopped clears restart intent`() {
        val c = VpnSessionController()
        c.beginStarting(); c.beginStopping(); c.decideStart() // coalesce
        c.forceStopped()
        assertEquals(VpnLifecycleState.STOPPED, c.state)
        assertFalse(c.isRestartRequested())
    }

    @Test
    fun `generation changes on new start session`() {
        val c = VpnSessionController()
        val g1 = c.beginStarting()
        c.beginStopping(); c.markStopped()
        val g2 = c.beginStarting()
        assertTrue(g2 > g1)
        assertTrue(c.isGenerationCurrent(g2))
        assertFalse(c.isGenerationCurrent(g1))
    }

    @Test
    fun `protect failure policy fails closed`() {
        assertTrue(VpnStartupPolicy.shouldAbortOnProtectFailure(false))
        assertFalse(VpnStartupPolicy.shouldAbortOnProtectFailure(true))
    }
}
