package com.jarvis.assistant.comm.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Thread-safe pure-Kotlin state machine and recovery policy for Gemini Live voice sessions.
 * Handles session transitions, interruption tracking, turn detection counters,
 * human takeover handoff, and bounded exponential-backoff reconnect delays.
 */
class GeminiLiveSessionController(
    private val maxReconnectAttempts: Int = 5,
    private val baseBackoffMs: Long = 1_000L,
    private val maxBackoffMs: Long = 30_000L
) {
    sealed class SessionState {
        data object Idle : SessionState()
        data object FetchingToken : SessionState()
        data class Connecting(val attempt: Int, val usingEphemeralToken: Boolean) : SessionState()
        data class Active(val model: String, val turnCount: Int, val userSpeaking: Boolean) : SessionState()
        data class Reconnecting(val attempt: Int, val nextDelayMs: Long, val reason: String) : SessionState()
        data class HumanTakeover(val reason: String) : SessionState()
        data class Ended(val summary: String, val durationSeconds: Int) : SessionState()
        data class Failed(val code: String, val message: String) : SessionState()
    }

    private val lock = Any()
    private val _state = MutableStateFlow<SessionState>(SessionState.Idle)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private var startedAtMs: Long = 0L
    private var reconnectAttempts: Int = 0
    private var turnCount: Int = 0
    private var interruptions: Int = 0
    private var activeModel: String = ""
    private var humanTakeoverActive: Boolean = false
    private val toolCallsExecuted = mutableListOf<String>()

    fun beginTokenFetch() = synchronized(lock) {
        startedAtMs = 0L
        activeModel = ""
        reconnectAttempts = 0
        turnCount = 0
        interruptions = 0
        humanTakeoverActive = false
        toolCallsExecuted.clear()
        _state.value = SessionState.FetchingToken
    }

    fun onConnecting(usingEphemeralToken: Boolean) = synchronized(lock) {
        _state.value = SessionState.Connecting(reconnectAttempts + 1, usingEphemeralToken)
    }

    fun onSessionActive(model: String) = synchronized(lock) {
        if (startedAtMs == 0L) startedAtMs = System.currentTimeMillis()
        activeModel = model
        reconnectAttempts = 0
        humanTakeoverActive = false
        _state.value = SessionState.Active(model = model, turnCount = turnCount, userSpeaking = false)
    }

    fun onUserSpeechDetected(speaking: Boolean) = synchronized(lock) {
        if (humanTakeoverActive) return@synchronized
        if (_state.value is SessionState.Active) {
            _state.value = SessionState.Active(activeModel, turnCount, speaking)
        }
    }

    fun onInterrupted() = synchronized(lock) {
        interruptions++
        if (!humanTakeoverActive && _state.value is SessionState.Active) {
            _state.value = SessionState.Active(activeModel, turnCount, userSpeaking = true)
        }
    }

    fun onTurnCompleted() = synchronized(lock) {
        turnCount++
        if (!humanTakeoverActive && _state.value is SessionState.Active) {
            _state.value = SessionState.Active(activeModel, turnCount, userSpeaking = false)
        }
    }

    fun onToolCall(toolName: String) = synchronized(lock) {
        if (toolCallsExecuted.size < 40) toolCallsExecuted.add(toolName.take(64))
    }

    fun requestHumanTakeover(reason: String = "user_requested") = synchronized(lock) {
        humanTakeoverActive = true
        _state.value = SessionState.HumanTakeover(reason)
    }

    /** Returns delay in ms for the next retry, or null when retry budget is exhausted. */
    fun scheduleReconnectOrFail(reason: String): Long? = synchronized(lock) {
        if (humanTakeoverActive) return@synchronized null
        if (reconnectAttempts >= maxReconnectAttempts) {
            _state.value = SessionState.Failed("reconnect_exhausted", reason)
            return@synchronized null
        }
        val attempt = ++reconnectAttempts
        val delay = computeBackoffMs(attempt, baseBackoffMs, maxBackoffMs)
        _state.value = SessionState.Reconnecting(attempt, delay, reason)
        return@synchronized delay
    }

    fun fail(code: String, message: String) = synchronized(lock) {
        _state.value = SessionState.Failed(code, message)
    }

    fun endSession(summaryOverride: String? = null): SessionState.Ended = synchronized(lock) {
        val elapsedSec = if (startedAtMs > 0L) {
            ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
        } else {
            0
        }
        val summary = summaryOverride?.take(1000) ?: buildString {
            append("Model: ").append(activeModel.ifBlank { "default" })
            append(" · Turns: ").append(turnCount)
            append(" · Interruptions: ").append(interruptions)
            if (toolCallsExecuted.isNotEmpty()) {
                append(" · Tools: ").append(toolCallsExecuted.distinct().joinToString(", "))
            }
            if (humanTakeoverActive) append(" · Human takeover occurred")
        }
        startedAtMs = 0L
        return@synchronized SessionState.Ended(summary, elapsedSec).also { _state.value = it }
    }

    fun isHumanTakeover(): Boolean = synchronized(lock) { humanTakeoverActive }

    companion object {
        fun computeBackoffMs(
            attempt: Int,
            baseMs: Long = 1_000L,
            maxMs: Long = 30_000L,
            jitterMs: Long = Random.nextLong(0L, 450L)
        ): Long {
            val exp = (baseMs * 2.0.pow((attempt - 1).coerceAtLeast(0).toDouble())).toLong()
            return min(maxMs, exp + jitterMs.coerceAtLeast(0L))
        }
    }
}
