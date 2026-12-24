package com.jarvis.assistant.ui.call

import com.jarvis.assistant.tools.SecretRedactor
import com.jarvis.assistant.ui.chat.MessageReactions

/**
 * In-memory live call transcript accumulator (bounded, deduplicated, secret-redacted).
 * Used for live captions, full-transcript view, and one-tap "Save to ChatBox".
 */
class CallTranscriptStore(
    private val maxEntries: Int = 200,
    private val redactor: SecretRedactor = SecretRedactor()
) {
    enum class Speaker { USER, ASSISTANT }

    data class Entry(
        val speaker: Speaker,
        val text: String,
        val timestampMs: Long
    )

    private val entries = ArrayList<Entry>()
    @Volatile private var griefDetected = false

    @Synchronized
    fun record(speaker: Speaker, rawText: String, timestampMs: Long = System.currentTimeMillis()) {
        val clean = redactor.redact(rawText.trim())
        if (clean.isEmpty()) return
        if (speaker == Speaker.USER && MessageReactions.isGriefOrLoss(clean)) {
            griefDetected = true
        }
        val last = entries.lastOrNull()
        if (last != null && last.speaker == speaker) {
            // Update streaming/growing utterance in place instead of spamming duplicate lines.
            if (last.text == clean) return
            if (clean.startsWith(last.text) || last.text.startsWith(clean)) {
                entries[entries.lastIndex] = last.copy(text = clean, timestampMs = timestampMs)
                return
            }
        }
        entries.add(Entry(speaker, clean, timestampMs))
        while (entries.size > maxEntries) entries.removeAt(0)
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.toList()

    @Synchronized
    fun isEmpty(): Boolean = entries.isEmpty()

    @Synchronized
    fun hasGriefContent(): Boolean = griefDetected

    @Synchronized
    fun clear() {
        entries.clear()
        griefDetected = false
    }

    /** Formats a clean plain transcript suitable for copy or saving as a ChatBox turn. */
    @Synchronized
    fun formatPlain(durationText: String, companionName: String): String {
        if (entries.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("Live Call with ").append(companionName).append(" · ").append(durationText).append("\n\n")
        for (e in entries) {
            val who = if (e.speaker == Speaker.USER) "You" else companionName
            sb.append(who).append(": ").append(e.text).append('\n')
        }
        return sb.toString().trim()
    }
}
