package com.jarvis.assistant.audio.wake

import java.util.ArrayDeque
import java.util.Locale

/**
 * Pure-JVM transcript-similarity guard preventing Jarvis from interrupting itself
 * during SPEAKING (barge-in self-echo suppression, Section E Phase 3 & Section I).
 *
 * Keeps a rolling window of the most recent assistant utterances spoken over TTS/audio.
 * When live ASR hears text while SPEAKING (or within the tail echo window), this checks
 * token Jaccard + substring overlap against recent spoken text.
 */
class SelfEchoGuard(
    private val maxHistoryItems: Int = 6,
    private val echoWindowMs: Long = 3_500L
) {
    private data class SpokenEntry(val normalizedTokens: Set<String>, val normalizedText: String, val timestampMs: Long)

    private val recent = ArrayDeque<SpokenEntry>()

    @Synchronized
    fun recordAssistantSpeech(text: String, nowMs: Long = System.currentTimeMillis()) {
        val normalized = normalize(text)
        if (normalized.isEmpty()) return
        val tokens = tokenize(normalized)
        if (tokens.isEmpty()) return
        recent.addLast(SpokenEntry(tokens, normalized, nowMs))
        while (recent.size > maxHistoryItems) {
            recent.removeFirst()
        }
    }

    /**
     * Returns true if [heardTranscript] closely resembles something Jarvis just spoke
     * (either exact/partial substring match or token overlap >= [overlapThreshold]).
     */
    @Synchronized
    fun isLikelySelfEcho(
        heardTranscript: String,
        nowMs: Long = System.currentTimeMillis(),
        overlapThreshold: Float = 0.62f
    ): Boolean {
        val heardNorm = normalize(heardTranscript)
        if (heardNorm.length < 3) return false
        val heardTokens = tokenize(heardNorm)
        if (heardTokens.isEmpty()) return false

        pruneOld(nowMs)
        for (entry in recent) {
            if (entry.normalizedText.contains(heardNorm) && heardTokens.size >= 2) {
                return true
            }
            val matches = heardTokens.count { it in entry.normalizedTokens }
            val recall = matches.toFloat() / heardTokens.size.toFloat()
            if (recall >= overlapThreshold && matches >= minOf(2, heardTokens.size)) {
                return true
            }
            // Check single-word echo only if it literally says "jarvis" or "kyraa" while speaking it
            if (heardTokens.size == 1 && matches == 1 && (heardNorm == "jarvis" || heardNorm == "kyraa")) {
                return true
            }
        }
        return false
    }

    @Synchronized
    fun clear() {
        recent.clear()
    }

    private fun pruneOld(nowMs: Long) {
        while (recent.isNotEmpty() && nowMs - recent.first().timestampMs > echoWindowMs * 4) {
            recent.removeFirst()
        }
    }

    private fun normalize(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun tokenize(normalized: String): Set<String> =
        normalized.split(" ").filter { it.length >= 2 }.toSet()
}
