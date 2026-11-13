package org.aegisdroid.app.adblock

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** VPN pipeline lifecycle state (serialized on service handler where possible). */
enum class VpnLifecycleState {
    STOPPED,
    STARTING,
    RUNNING,
    STOPPING
}

sealed interface StartDecision {
    data object Proceed : StartDecision
    data object IgnoreAlreadyActive : StartDecision
    data class CoalesceRestart(val targetGeneration: Long) : StartDecision
}

/**
 * Pure lifecycle/session policy helpers for [AegisDroidVpnService].
 * Thread-safety for shared state is provided by atomics/explicit synchronization in caller.
 */
class VpnSessionController {
    @Volatile
    var state: VpnLifecycleState = VpnLifecycleState.STOPPED

    private val generation = AtomicLong(0)
    private val restartRequested = AtomicBoolean(false)

    fun currentGeneration(): Long = generation.get()

    /** Decision for a start request given current serialized state. */
    fun decideStart(): StartDecision {
        return when (state) {
            VpnLifecycleState.RUNNING, VpnLifecycleState.STARTING -> StartDecision.IgnoreAlreadyActive
            VpnLifecycleState.STOPPING -> {
                restartRequested.set(true)
                StartDecision.CoalesceRestart(generation.get())
            }
            VpnLifecycleState.STOPPED -> StartDecision.Proceed
        }
    }

    /** Mark transition to STARTING for a new session; returns new generation token. */
    fun beginStarting(): Long {
        state = VpnLifecycleState.STARTING
        restartRequested.set(false)
        return generation.incrementAndGet()
    }

    fun markRunning() {
        if (state == VpnLifecycleState.STARTING) state = VpnLifecycleState.RUNNING
    }

    /**
     * Transition to STOPPING. If [clearRestartIntent] is true (explicit user/terminal stop),
     * any coalesced restart request is cancelled.
     * Returns true if a stop transition was initiated/should proceed.
     */
    fun beginStopping(clearRestartIntent: Boolean = true): Boolean {
        if (clearRestartIntent) restartRequested.set(false)
        if (state == VpnLifecycleState.STOPPED || state == VpnLifecycleState.STOPPING) {
            return false
        }
        state = VpnLifecycleState.STOPPING
        return true
    }

    /** Mark stopped and return whether a coalesced restart should run. */
    fun markStopped(): Boolean {
        val wantedRestart = restartRequested.getAndSet(false)
        state = VpnLifecycleState.STOPPED
        return wantedRestart
    }

    /** Force terminal stopped state (destroy/revoke/fallback). */
    fun forceStopped() {
        restartRequested.set(false)
        state = VpnLifecycleState.STOPPED
    }

    fun isRestartRequested(): Boolean = restartRequested.get()

    fun isGenerationCurrent(gen: Long): Boolean = gen == generation.get() && state != VpnLifecycleState.STOPPED
}

object VpnStartupPolicy {
    /** Fail closed if upstream socket protection cannot be guaranteed. */
    fun shouldAbortOnProtectFailure(protectedOk: Boolean): Boolean = !protectedOk
}
