package com.jarvis.assistant.identity

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Enforces strict audio-session isolation across all nine AI identities.
 *
 * Every speech synthesis request, live voice WebSocket session, and audio playback stream
 * acquires an immutable [AudioSessionToken] carrying a unique monotonically increasing [generation].
 *
 * Guarantees:
 * - Switching identities atomically invalidates every previous generation.
 * - Any late audio chunk, network response, or completion callback with a stale generation is rejected.
 * - At most one identity may own playback at any moment (mutual exclusion).
 * - Delegation sessions carry [returnToIdentity] so the prior identity can be cleanly restored.
 */
class AIAudioSessionManager {

    data class AudioSessionToken(
        val sessionId: String,
        val generation: Long,
        val identityId: AIIdentityId,
        val voiceName: String,
        val engineId: String,
        val isPreview: Boolean = false,
        val isDelegated: Boolean = false,
        val returnToIdentity: AIIdentityId? = null,
        val createdAtMs: Long = System.currentTimeMillis()
    )

    private val lock = Any()
    private val generationCounter = AtomicLong(0L)
    private val _activeSession = MutableStateFlow<AudioSessionToken?>(null)
    val activeSession: StateFlow<AudioSessionToken?> = _activeSession.asStateFlow()

    /** Optional hook invoked synchronously before a new session replaces an older active one. */
    @Volatile var onSessionRevoked: ((AudioSessionToken) -> Unit)? = null

    /**
     * Atomically cancels any prior session and opens a fresh isolated session for [identityId].
     */
    fun beginSession(
        identityId: AIIdentityId,
        voiceName: String,
        engineId: String,
        isPreview: Boolean = false,
        isDelegated: Boolean = false,
        returnToIdentity: AIIdentityId? = null,
        nowMs: Long = System.currentTimeMillis()
    ): AudioSessionToken {
        val revoked: AudioSessionToken?
        val created: AudioSessionToken
        synchronized(lock) {
            revoked = _activeSession.value
            val gen = generationCounter.incrementAndGet()
            created = AudioSessionToken(
                sessionId = "ais_${identityId.key}_$gen",
                generation = gen,
                identityId = identityId,
                voiceName = voiceName,
                engineId = engineId,
                isPreview = isPreview,
                isDelegated = isDelegated,
                returnToIdentity = returnToIdentity,
                createdAtMs = nowMs
            )
            _activeSession.value = created
        }
        if (revoked != null) {
            runCatching { onSessionRevoked?.invoke(revoked) }
        }
        return created
    }

    /** Checks whether [token] is still the live authoritative session for audio playback / state updates. */
    fun isCurrent(token: AudioSessionToken?): Boolean {
        if (token == null) return false
        val live = _activeSession.value ?: return false
        return live.generation == token.generation &&
            live.sessionId == token.sessionId &&
            live.identityId == token.identityId
    }

    /** Checks whether a raw generation + identity pair is still current. */
    fun isCurrent(generation: Long, identityId: AIIdentityId): Boolean {
        val live = _activeSession.value ?: return false
        return live.generation == generation && live.identityId == identityId
    }

    /** Invalidates the active session ONLY if [token] matches it (prevents stale completions from clearing a newer session). */
    fun endSession(token: AudioSessionToken?): Boolean {
        if (token == null) return false
        synchronized(lock) {
            val live = _activeSession.value ?: return false
            if (live.generation != token.generation || live.sessionId != token.sessionId) return false
            _activeSession.value = null
            return true
        }
    }

    /** Unconditionally revokes the active session (e.g., on identity switch, barge-in, or service stop). */
    fun revokeActive(reason: String = "cancelled"): AudioSessionToken? {
        val revoked: AudioSessionToken?
        synchronized(lock) {
            revoked = _activeSession.value
            generationCounter.incrementAndGet() // ensure even delayed callers can't collide
            _activeSession.value = null
        }
        if (revoked != null) {
            runCatching { onSessionRevoked?.invoke(revoked) }
        }
        return revoked
    }

    fun currentGeneration(): Long = generationCounter.get()
    fun currentIdentity(): AIIdentityId? = _activeSession.value?.identityId
    fun currentSessionId(): String? = _activeSession.value?.sessionId
}
