package com.jarvis.assistant.audio.wake

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single process-wide owner of the microphone (Rule 22).
 *
 * Shared across Section E (wake pipeline / home conversation), Section I (separate chatbox call),
 * Section J (incoming Telecom call over lock screen), chat dictation, Study Board, and voice enrollment.
 * When any higher-priority owner acquires the mic, [WakeAudioPipeline] suspends capture completely —
 * no wake triggering, no mic fighting, no half-awake overlap.
 */
enum class MicOwner(val priority: Int) {
    NONE(0),
    WAKE_PIPELINE(1),
    HOME_CONVERSATION(2),
    STUDY_BOARD(3),
    CHAT_DICTATION(4),
    VOICE_ENROLLMENT(4),
    CHATBOX_CALL(5),
    SYSTEM_PHONE_CALL(6)
}

object MicOwnershipCoordinator {
    private val _owner = MutableStateFlow(MicOwner.NONE)
    val owner: StateFlow<MicOwner> = _owner.asStateFlow()

    private val activeClaims = LinkedHashSet<MicOwner>()
    private val listeners = LinkedHashSet<(MicOwner) -> Unit>()

    @Synchronized
    fun acquire(requester: MicOwner): Boolean {
        if (requester == MicOwner.NONE) return false
        activeClaims.add(requester)
        return updateWinner()
    }

    @Synchronized
    fun release(requester: MicOwner) {
        activeClaims.remove(requester)
        updateWinner()
    }

    @Synchronized
    fun currentOwner(): MicOwner = _owner.value

    /** True when the chatbox call owns the mic (hard boundary for Section I). */
    fun isChatboxCallActive(): Boolean = _owner.value == MicOwner.CHATBOX_CALL

    /** True when something other than standby wake / home conversation holds the mic. */
    fun isMicTakenOutsideWake(): Boolean {
        val current = _owner.value
        return current.priority > MicOwner.HOME_CONVERSATION.priority
    }

    @Synchronized
    fun addListener(listener: (MicOwner) -> Unit) {
        listeners.add(listener)
    }

    @Synchronized
    fun removeListener(listener: (MicOwner) -> Unit) {
        listeners.remove(listener)
    }

    private fun updateWinner(): Boolean {
        val winner = activeClaims.maxByOrNull { it.priority } ?: MicOwner.NONE
        val prev = _owner.value
        if (winner != prev) {
            _owner.value = winner
            val snapshot = listeners.toList()
            for (cb in snapshot) {
                cb(winner)
            }
        }
        return true
    }

    /** Test/reset helper. */
    @Synchronized
    fun resetForTest() {
        activeClaims.clear()
        _owner.value = MicOwner.NONE
    }
}
