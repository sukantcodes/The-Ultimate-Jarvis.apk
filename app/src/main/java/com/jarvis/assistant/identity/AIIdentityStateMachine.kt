package com.jarvis.assistant.identity

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure, thread-safe state machine enforcing legal identity & lifecycle transitions.
 *
 * Guarantees:
 * - Exactly one identity is active at any moment.
 * - LISTENING and SPEAKING can never be active simultaneously.
 * - Switching bumps the monotonic [Snapshot.switchGeneration] so stale async work is rejected.
 * - A deactivated identity cannot mutate the new active identity's state.
 */
class AIIdentityStateMachine(initialIdentity: AIIdentityId = AIIdentityId.JARVIS) {

    data class Snapshot(
        val activeIdentity: AIIdentityId,
        val previousIdentity: AIIdentityId? = null,
        val state: AIIdentityState = AIIdentityState.IDLE,
        val switchGeneration: Long = 1L,
        val stateGeneration: Long = 1L,
        val errorMessage: String? = null,
        val isDelegatedTurn: Boolean = false,
        val returnIdentityAfterDelegation: AIIdentityId? = null,
        val updatedAtMs: Long = System.currentTimeMillis()
    )

    private val lock = Any()
    private val switchGen = AtomicLong(1L)
    private val stateGen = AtomicLong(1L)

    private val _snapshot = MutableStateFlow(Snapshot(activeIdentity = initialIdentity))
    val snapshot: StateFlow<Snapshot> = _snapshot.asStateFlow()

    val current: Snapshot get() = _snapshot.value

    /**
     * Begins an identity switch. Returns the new [Snapshot] containing the fresh [switchGeneration].
     * Always moves through [AIIdentityState.ACTIVATING] unless activation effects are disabled by caller.
     */
    fun switchTo(
        target: AIIdentityId,
        playActivation: Boolean = true,
        delegatedFrom: AIIdentityId? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Snapshot = synchronized(lock) {
        val prev = _snapshot.value
        if (prev.activeIdentity == target && delegatedFrom == null && prev.state != AIIdentityState.DORMANT) {
            return prev
        }
        val next = Snapshot(
            activeIdentity = target,
            previousIdentity = prev.activeIdentity,
            state = if (playActivation) AIIdentityState.ACTIVATING else AIIdentityState.IDLE,
            switchGeneration = switchGen.incrementAndGet(),
            stateGeneration = stateGen.incrementAndGet(),
            errorMessage = null,
            isDelegatedTurn = delegatedFrom != null,
            returnIdentityAfterDelegation = delegatedFrom,
            updatedAtMs = nowMs
        )
        _snapshot.value = next
        next
    }

    /**
     * Transitions the current identity's state ONLY if [expectedSwitchGen] matches the live generation
     * (when provided). Returns true if the transition was applied, false if rejected as stale or illegal.
     */
    fun transitionTo(
        nextState: AIIdentityState,
        expectedIdentity: AIIdentityId? = null,
        expectedSwitchGen: Long? = null,
        errorMessage: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = synchronized(lock) {
        val prev = _snapshot.value
        if (expectedIdentity != null && prev.activeIdentity != expectedIdentity) return false
        if (expectedSwitchGen != null && prev.switchGeneration != expectedSwitchGen) return false
        if (prev.state == nextState && errorMessage == prev.errorMessage) return true
        if (!isTransitionAllowed(prev.state, nextState)) return false

        _snapshot.value = prev.copy(
            state = nextState,
            stateGeneration = stateGen.incrementAndGet(),
            errorMessage = if (nextState == AIIdentityState.ERROR) errorMessage else null,
            updatedAtMs = nowMs
        )
        true
    }

    /**
     * Marks a single-turn delegation complete and returns control to the saved caller identity.
     * Returns null when no delegation is active.
     */
    fun completeDelegation(
        playActivation: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Snapshot? = synchronized(lock) {
        val prev = _snapshot.value
        val returnTo = prev.returnIdentityAfterDelegation ?: return null
        val next = Snapshot(
            activeIdentity = returnTo,
            previousIdentity = prev.activeIdentity,
            state = if (playActivation) AIIdentityState.ACTIVATING else AIIdentityState.IDLE,
            switchGeneration = switchGen.incrementAndGet(),
            stateGeneration = stateGen.incrementAndGet(),
            errorMessage = null,
            isDelegatedTurn = false,
            returnIdentityAfterDelegation = null,
            updatedAtMs = nowMs
        )
        _snapshot.value = next
        next
    }

    /** Resets cleanly to DORMANT on teardown/backgrounding, keeping the chosen identity. */
    fun markDormant(nowMs: Long = System.currentTimeMillis()): Snapshot = synchronized(lock) {
        val prev = _snapshot.value
        val next = prev.copy(
            state = AIIdentityState.DORMANT,
            stateGeneration = stateGen.incrementAndGet(),
            errorMessage = null,
            updatedAtMs = nowMs
        )
        _snapshot.value = next
        next
    }

    companion object {
        /**
         * Legal state transition matrix. Prevents impossible jumps such as DORMANT -> SPEAKING
         * without passing through ACTIVATING or IDLE.
         */
        fun isTransitionAllowed(from: AIIdentityState, to: AIIdentityState): Boolean {
            if (from == to) return true
            return when (from) {
                AIIdentityState.DORMANT ->
                    to == AIIdentityState.ACTIVATING || to == AIIdentityState.IDLE || to == AIIdentityState.ERROR
                AIIdentityState.ACTIVATING ->
                    to == AIIdentityState.IDLE || to == AIIdentityState.LISTENING ||
                        to == AIIdentityState.THINKING || to == AIIdentityState.SPEAKING ||
                        to == AIIdentityState.INTERRUPTED || to == AIIdentityState.DEACTIVATING ||
                        to == AIIdentityState.ERROR || to == AIIdentityState.DORMANT
                AIIdentityState.IDLE ->
                    to == AIIdentityState.LISTENING || to == AIIdentityState.THINKING ||
                        to == AIIdentityState.SPEAKING || to == AIIdentityState.DEACTIVATING ||
                        to == AIIdentityState.INTERRUPTED || to == AIIdentityState.ERROR ||
                        to == AIIdentityState.DORMANT || to == AIIdentityState.ACTIVATING
                AIIdentityState.LISTENING ->
                    to == AIIdentityState.THINKING || to == AIIdentityState.IDLE ||
                        to == AIIdentityState.INTERRUPTED || to == AIIdentityState.DEACTIVATING ||
                        to == AIIdentityState.ERROR || to == AIIdentityState.DORMANT ||
                        to == AIIdentityState.SPEAKING // barge-in complete transition closes mic before speaking
                AIIdentityState.THINKING ->
                    to == AIIdentityState.SPEAKING || to == AIIdentityState.LISTENING ||
                        to == AIIdentityState.IDLE || to == AIIdentityState.INTERRUPTED ||
                        to == AIIdentityState.DEACTIVATING || to == AIIdentityState.ERROR ||
                        to == AIIdentityState.DORMANT
                AIIdentityState.SPEAKING ->
                    to == AIIdentityState.IDLE || to == AIIdentityState.LISTENING ||
                        to == AIIdentityState.INTERRUPTED || to == AIIdentityState.DEACTIVATING ||
                        to == AIIdentityState.ERROR || to == AIIdentityState.DORMANT
                AIIdentityState.INTERRUPTED ->
                    to == AIIdentityState.IDLE || to == AIIdentityState.LISTENING ||
                        to == AIIdentityState.THINKING || to == AIIdentityState.DEACTIVATING ||
                        to == AIIdentityState.ERROR || to == AIIdentityState.DORMANT ||
                        to == AIIdentityState.ACTIVATING
                AIIdentityState.DEACTIVATING ->
                    to == AIIdentityState.DORMANT || to == AIIdentityState.ACTIVATING ||
                        to == AIIdentityState.IDLE || to == AIIdentityState.ERROR
                AIIdentityState.ERROR ->
                    to == AIIdentityState.IDLE || to == AIIdentityState.ACTIVATING ||
                        to == AIIdentityState.DORMANT || to == AIIdentityState.LISTENING ||
                        to == AIIdentityState.DEACTIVATING
            }
        }
    }
}
