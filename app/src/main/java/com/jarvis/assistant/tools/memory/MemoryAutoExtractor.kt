package com.jarvis.assistant.tools.memory

import java.util.Locale

/**
 * Lightweight, deterministic post-turn extractor that identifies durable facts, preferences,
 * explicit "remember this" requests, and standing rules in English, Hinglish, and Devanagari.
 *
 * Every candidate passes through [SecretGuard.looksSecret] inside [MemoryStore.save] so keys,
 * tokens, and passwords are never persisted. Zero network calls, zero latency on the reply path.
 */
object MemoryAutoExtractor {

    data class Candidate(val text: String, val category: String, val pin: Boolean = false)

    private val EXPLICIT_REMEMBER = Regex(
        """(?i)(?:^|[.!?\n]\s*)(?:hey\s+jarvis,?\s*|jarvis,?\s*|please\s+)?(?:remember\s+(?:that|this)?|yaad\s+rakhna(?:\s+ki)?|note\s+that|save\s+to\s+memory|याद\s+रखना(?:\s+कि)?)\s+(.{6,240})"""
    )

    private val IDENTITY_FACT = Regex(
        """(?i)(?:^|[.!?\n]\s*)(my\s+name\s+is|call\s+me|i\s+live\s+in|i\s+am\s+from|my\s+birthday\s+is|mera\s+naam|mujhe\s+.*?\s+bulao|mera\s+birthday|मेरा\s+नाम)\s+(.{2,120})"""
    )

    private val PREFERENCE = Regex(
        """(?i)(?:^|[.!?\n]\s*)(i\s+(?:always\s+)?prefer|i\s+really\s+like|i\s+hate|i\s+don'?t\s+like|my\s+favou?rite\s+\w+\s+is|mujhe\s+pasand\s+hai|mujhe\s+.*\s+pasand\s+nahi)\s+(.{3,160})"""
    )

    private val STANDING_RULE = Regex(
        """(?i)(?:^|[.!?\n]\s*)(always\s+(?:reply|respond|answer|write|use|keep)|never\s+(?:use|do|mention|touch|reply|write)|strict\s+rule\s*:|hamesha\s+.*\s+(?:rakho|karo|likho|batao))\s*(.{4,180})"""
    )

    /** Extracts at most [maxItems] durable notes from the user's message. */
    fun extract(userText: String, maxItems: Int = 3): List<Candidate> {
        val text = userText.trim()
        if (text.length < 8 || text.length > 12_000) return emptyList()
        val out = LinkedHashMap<String, Candidate>()

        fun add(raw: String, category: String, pin: Boolean = false) {
            if (out.size >= maxItems) return
            val cleaned = raw
                .lineSequence().firstOrNull().orEmpty()
                .replace(Regex("""\s+"""), " ")
                .trim(' ', '.', ',', ';', '-', '—', ':', '"', '\'')
            if (cleaned.length < 6 || cleaned.length > 260) return
            if (SecretGuard.looksSecret(cleaned)) return
            // Skip fleeting questions or commands about "this file/page".
            if (cleaned.endsWith("?")) return
            val key = cleaned.lowercase(Locale.ROOT)
            if (key !in out) out[key] = Candidate(cleaned, category, pin)
        }

        EXPLICIT_REMEMBER.findAll(text).forEach { m ->
            val fact = m.groupValues[1].trim()
            add(fact, classify(fact), pin = fact.length <= 160 && STANDING_RULE.containsMatchIn(fact))
        }
        STANDING_RULE.findAll(text).forEach { m ->
            val rule = (m.groupValues[1] + " " + m.groupValues[2]).trim()
            if (rule.length in 10..180 && !looksTransientTaskRule(rule)) {
                add(rule, "rule", pin = true)
            }
        }
        IDENTITY_FACT.findAll(text).forEach { m ->
            val fact = (m.groupValues[1] + " " + m.groupValues[2]).trim()
            add(fact, "profile", pin = fact.contains("name", true) || fact.contains("call me", true) || fact.contains("naam", true) || fact.contains("नाम"))
        }
        PREFERENCE.findAll(text).forEach { m ->
            val pref = (m.groupValues[1] + " " + m.groupValues[2]).trim()
            if (!looksTransientTaskRule(pref)) {
                add(pref, "preference", pin = false)
            }
        }

        return out.values.toList()
    }

    /** Saves extracted durable facts into [store], returning newly saved entries. */
    fun extractAndSave(userText: String, store: MemoryStore): List<MemoryEntry> {
        if (!store.enabled) return emptyList()
        val existingLower = store.list().mapTo(HashSet()) { it.text.lowercase(Locale.ROOT) }
        val saved = mutableListOf<MemoryEntry>()
        for (c in extract(userText)) {
            if (c.text.lowercase(Locale.ROOT) in existingLower) continue
            val result = store.save(c.text, c.category)
            if (result is MemoryStore.SaveResult.Saved) {
                if (c.pin && !result.entry.pinned) {
                    store.pin(result.entry.id, true)
                }
                existingLower += c.text.lowercase(Locale.ROOT)
                saved += result.entry.copy(pinned = result.entry.pinned || c.pin)
            }
        }
        return saved
    }

    private fun classify(text: String): String {
        val lower = text.lowercase(Locale.ROOT)
        return when {
            lower.contains("always ") || lower.contains("never ") || lower.contains("rule") || lower.contains("hamesha") -> "rule"
            lower.contains("prefer") || lower.contains("like") || lower.contains("favorite") || lower.contains("favourite") || lower.contains("pasand") -> "preference"
            lower.contains("name") || lower.contains("birthday") || lower.contains("live in") || lower.contains("naam") -> "profile"
            else -> "note"
        }
    }

    private fun looksTransientTaskRule(s: String): Boolean {
        val l = s.lowercase(Locale.ROOT)
        return l.contains("this file") || l.contains("this page") || l.contains("this prompt") ||
            l.contains("in this website") || l.contains("for this task") || l.contains("this slide")
    }
}
