package com.jarvis.assistant.ui.call

import java.util.Locale

/**
 * Deterministic local intent parser for the separate chatbox call system (Section I).
 *
 * Strictly distinguishes explicit call commands ("call karo", "video call karo", "start a call",
 * "call band karo") from ordinary mentions or reminders ("kal call karna hai", "rahul ko call karo").
 * Never opens a call heuristically and never routes a Jarvis chatbox call command to the phone dialer.
 */
object ChatCallIntent {

    enum class Action {
        NONE,
        START_AUDIO_CALL,
        START_VIDEO_CALL,
        END_CALL
    }

    private val NEGATION_OR_FUTURE_HINTS = listOf(
        "kal ", "parso ", "baad me", "baad mein", "subah ", "shaam ", "raat ",
        "yaad dila", "remind", "schedule", "alarm", "mat ", "nahi ", "nahin ", "don't", "dont",
        "karna hai", "karna tha", "kiya tha", "karke ", "pucha", "bola tha", "baje "
    )

    private val THIRD_PARTY_HINTS = Regex(
        "\\b(?:ko|se|to)\\s+(?:call|phone|ring)\\b|\\bcall\\s+(?:mom|dad|mummy|papa|bhai|dost|sir|ma'am|friend|him|her|them|on\\s+phone)\\b"
    )

    private val END_CALL_EXACT = setOf(
        "call band karo", "call band kar do", "call kaat do", "call kaato", "call cut karo",
        "call khatam karo", "end call", "end the call", "hang up", "disconnect call",
        "call disconnect karo", "call rakh do", "bye call band karo", "ok call band karo",
        "haan call kaat do", "ha call kaat do", "han kaat do", "kaat do", "call off karo"
    )

    private val VIDEO_CALL_EXACT = setOf(
        "video call karo", "video call lagao", "video call start karo", "video call chalu karo",
        "video call shuru karo", "start video call", "start a video call", "make a video call",
        "video call par baat karo", "jarvis video call karo", "hey jarvis video call karo"
    )

    private val AUDIO_CALL_EXACT = setOf(
        "call karo", "call lagao", "call start karo", "call chalu karo", "call shuru karo",
        "call par baat karo", "call pe baat karo", "call pe aao", "call par aao",
        "mujhe call karo", "aao call pe", "start call", "start a call", "voice call karo",
        "voice call lagao", "start voice call", "start a voice call", "live call karo",
        "jarvis call karo", "hey jarvis call karo", "jarvis call lagao", "call connect karo",
        "कॉल करो", "कॉल लगाओ", "कॉल पर बात करो", "कॉल चालू करो", "वीडियो कॉल करो"
    )

    fun parse(rawText: String, isCallCurrentlyActive: Boolean = false): Action {
        val text = normalize(rawText)
        if (text.isEmpty() || text.length > 64) return Action.NONE

        // Never trigger on reminders, negations, future tenses, or third-party phone calls.
        if (NEGATION_OR_FUTURE_HINTS.any { text.contains(it) }) return Action.NONE
        if (THIRD_PARTY_HINTS.containsMatchIn(text)) return Action.NONE

        val stripped = text
            .removePrefix("hey jarvis ")
            .removePrefix("hello jarvis ")
            .removePrefix("suno jarvis ")
            .removePrefix("jarvis ")
            .removePrefix("please ")
            .removePrefix("yaar ")
            .removePrefix("bhai ")
            .removeSuffix(" please")
            .removeSuffix(" yaar")
            .removeSuffix(" abhi")
            .removeSuffix(" zara")
            .trim()

        if (isCallCurrentlyActive) {
            if (stripped in END_CALL_EXACT || text in END_CALL_EXACT) return Action.END_CALL
            if (Regex("^(?:call|video call)\\s+(?:band|cut|end|disconnect|kaat|khatam)(?:\\s+(?:karo|kar do|do))?$").matches(stripped)) {
                return Action.END_CALL
            }
            return Action.NONE
        }

        if (stripped in VIDEO_CALL_EXACT || text in VIDEO_CALL_EXACT) return Action.START_VIDEO_CALL
        if (stripped in AUDIO_CALL_EXACT || text in AUDIO_CALL_EXACT) return Action.START_AUDIO_CALL

        // Tight regex only for short standalone call intents (max ~4 words)
        if (Regex("^(?:ek\\s+)?video\\s+call\\s+(?:karo|lagao|start karo|chalu karo|shuru karo|pe aao|par aao)$").matches(stripped)) {
            return Action.START_VIDEO_CALL
        }
        if (Regex("^(?:ek\\s+)?(?:voice\\s+|live\\s+)?call\\s+(?:karo|lagao|start karo|chalu karo|shuru karo|connect karo|pe baat karo|par baat karo|pe aao|par aao)$").matches(stripped)) {
            return Action.START_AUDIO_CALL
        }
        return Action.NONE
    }

    private fun normalize(raw: String): String =
        raw.lowercase(Locale.ROOT)
            .replace(Regex("[,.!?;:'\"।]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
