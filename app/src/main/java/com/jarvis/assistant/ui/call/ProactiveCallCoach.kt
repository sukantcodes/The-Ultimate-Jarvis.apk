package com.jarvis.assistant.ui.call

/**
 * Pure-JVM controller for two-way proactive call behavior (Section I & Section J).
 *
 * Drives:
 * - Natural silence nudges (~8 seconds quiet -> gentle prompt, max 2 prompts, then sleeps calmly).
 * - Camera change throttling (reacts to meaningful scene changes without narrating every frame).
 * - Natural Hinglish/English call system instruction & incoming-call permission-to-disconnect ending.
 */
class ProactiveCallCoach(
    private val silenceThresholdMs: Long = DEFAULT_SILENCE_MS,
    private val maxSilencePrompts: Int = 2,
    private val cameraCooldownMs: Long = 10_000L
) {
    private var lastActivityMs = -1L // -1 = no call yet; 0 is a valid time
    private var silencePromptsSent = 0
    private var lastCameraPromptMs = 0L
    private var lastPromptIndex = -1
    private var sleeping = false

    fun onCallConnected(nowMs: Long) {
        lastActivityMs = nowMs
        silencePromptsSent = 0
        sleeping = false
        lastCameraPromptMs = 0L
    }

    fun onUserSpoke(nowMs: Long) {
        lastActivityMs = nowMs
        silencePromptsSent = 0
        sleeping = false
    }

    fun onAssistantSpoke(nowMs: Long) {
        lastActivityMs = nowMs
    }

    fun isSleepingQuietly(): Boolean = sleeping

    /** Returns a distinct proactive cue when the user has been quiet past [silenceThresholdMs], else null. */
    fun checkSilenceNudge(
        nowMs: Long,
        proactiveEnabled: Boolean,
        isSpeakingOrBusy: Boolean
    ): String? {
        if (!proactiveEnabled || isSpeakingOrBusy || sleeping || lastActivityMs < 0L) return null
        if (silencePromptsSent >= maxSilencePrompts) {
            sleeping = true
            return null
        }
        val quietFor = nowMs - lastActivityMs
        if (quietFor < silenceThresholdMs) return null

        silencePromptsSent++
        lastActivityMs = nowMs
        if (silencePromptsSent >= maxSilencePrompts) {
            sleeping = true
        }
        lastPromptIndex = (lastPromptIndex + 1) % SILENCE_PROMPTS.size
        return SILENCE_PROMPTS[lastPromptIndex]
    }

    /** Throttles camera reaction prompts so Jarvis reacts naturally to real visual changes only. */
    fun allowCameraReaction(
        nowMs: Long,
        proactiveEnabled: Boolean,
        userSpeaking: Boolean
    ): Boolean {
        if (!proactiveEnabled || userSpeaking) return false
        if (nowMs - lastCameraPromptMs < cameraCooldownMs) return false
        lastCameraPromptMs = nowMs
        lastActivityMs = nowMs
        return true
    }

    companion object {
        const val DEFAULT_SILENCE_MS = 8_000L

        private val SILENCE_PROMPTS = listOf(
            "User went quiet for a few seconds. Gently continue the conversation in one short natural sentence in their language (Hinglish/English) — pick up the last topic or ask a friendly question. Do not repeat yourself.",
            "User is still quiet. Check in warmly in one short line ('Sun rahe ho? Koi aur cheez dekhni hai kya?'), and let them know you will wait quietly if they are busy."
        )

        /** Extra call-only persona rules layered onto the live call system instruction. */
        fun callBehaviorInstruction(isIncomingJarvisCall: Boolean, incomingReasonSummary: String? = null): String = buildString {
            appendLine("[CHATBOX CALL MODE — TWO-WAY CONVERSATION]")
            appendLine("- Speak naturally like a close friend on a real voice call (short, warm, Hinglish when the user speaks Hinglish, English when English).")
            appendLine("- Do NOT just answer questions: ask brief, genuine follow-up questions and keep the conversation alive naturally.")
            appendLine("- When camera frames show something interesting or newly held up (an object, person, screen, place), comment naturally on what you see and ask a question about it.")
            appendLine("- Never read long lists or reports aloud; summarize in 1–2 spoken sentences and put details in chat.")
            if (isIncomingJarvisCall && !incomingReasonSummary.isNullOrBlank()) {
                appendLine("- YOU initiated this incoming call because: \"$incomingReasonSummary\". Open right away with a natural 1–2 sentence update explaining this reason.")
                appendLine("- When the matter is finished, ALWAYS ask permission naturally before ending the call (for example: \"Thik hai, main call kaat dun?\"). Only hang up after the user confirms or says goodbye; if they say wait/ruko, stay on the call.")
            }
        }
    }
}
