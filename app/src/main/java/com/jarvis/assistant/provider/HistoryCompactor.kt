package com.jarvis.assistant.provider

import com.google.gson.JsonParser
import com.google.gson.JsonObject
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Produces and caches structured summaries of older dropped conversation turns so context
 * compaction preserves Decisions, Key Facts & Preferences, and Pending Work instead of
 * losing everything past 90-character extractive fragments.
 */
class HistoryCompactor(private val cacheFile: File? = null) {

    data class CachedSummary(val lastTurnId: String, val turnCount: Int, val text: String)

    @Volatile private var cached: CachedSummary? = null

    init {
        loadFromDisk()
    }

    /** Returns a cached summary covering [turns] when the dropped window hasn't grown. */
    fun cachedFor(turns: List<StoredTurn>): String? {
        if (turns.isEmpty()) return null
        val lastId = turns.last().id
        val hit = cached ?: return null
        return if (hit.lastTurnId == lastId && hit.turnCount == turns.size) hit.text else null
    }

    /**
     * Generates a structured summary covering [droppedTurns], preferring a quick model-written
     * summary when [summarizer] is available and falling back to a structured deterministic
     * extractor covering ALL dropped turns if offline or timed out.
     */
    suspend fun compact(
        droppedTurns: List<StoredTurn>,
        maxChars: Int = 2_400,
        summarizer: (suspend (String) -> String?)? = null
    ): String {
        if (droppedTurns.isEmpty()) return ""
        cachedFor(droppedTurns)?.let { return it.take(maxChars) }

        val prior = cached?.text?.takeIf { it.isNotBlank() }
        val transcript = buildString {
            if (prior != null) {
                appendLine("PREVIOUS SUMMARY:")
                appendLine(prior.take(maxChars / 2))
                appendLine()
            }
            appendLine("NEWLY ARCHIVED TURNS (${droppedTurns.size}):")
            val slice = if (prior != null) droppedTurns.takeLast(16) else droppedTurns
            for (t in slice) {
                val u = t.user.replace('\n', ' ').trim().take(280)
                val a = t.assistant.replace('\n', ' ').trim().take(360)
                appendLine("User: $u")
                appendLine("Assistant: $a")
            }
        }

        val modelSummary = if (summarizer != null) {
            runCatching {
                withTimeoutOrNull(12_000L) {
                    val prompt = "Compact this earlier conversation into three concise bullet sections (max ${maxChars - 120} chars total):\n" +
                        "Decisions:\nFacts & Preferences:\nPending Work / Files:\n" +
                        "Preserve exact file names, constraints, names, numbers, and unfinished tasks. Omit filler.\n\n$transcript"
                    summarizer(prompt)?.trim()?.takeIf { it.length >= 24 }
                }
            }.getOrNull()
        } else null

        val result = if (modelSummary != null) {
            "[PRIOR CONVERSATION SUMMARY — DO NOT SWITCH TOPIC TO THESE UNLESS RELEVANT]\n${modelSummary.take(maxChars - 80)}"
        } else {
            buildDeterministicStructuredSummary(droppedTurns, maxChars)
        }
        save(CachedSummary(droppedTurns.last().id, droppedTurns.size, result))
        return result
    }

    fun clear() {
        cached = null
        runCatching { cacheFile?.delete() }
    }

    private fun save(entry: CachedSummary) {
        cached = entry
        val f = cacheFile ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val obj = JsonObject().apply {
                addProperty("lastTurnId", entry.lastTurnId)
                addProperty("turnCount", entry.turnCount)
                addProperty("text", entry.text)
            }
            val tmp = File(f.path + ".tmp")
            tmp.writeText(obj.toString())
            if (!tmp.renameTo(f)) {
                f.writeText(tmp.readText())
                tmp.delete()
            }
        }
    }

    private fun loadFromDisk() {
        val f = cacheFile ?: return
        if (!f.exists()) return
        runCatching {
            val obj = JsonParser.parseString(f.readText()).asJsonObject
            cached = CachedSummary(
                lastTurnId = obj["lastTurnId"].asString,
                turnCount = obj["turnCount"].asInt,
                text = obj["text"].asString
            )
        }
    }

    companion object {
        private val DECISION_HINT = Regex("""(?i)\b(decided|agreed|approved|chosen|will use|let's use|switched to|fixed|created|built|deleted|updated)\b""")
        private val FACT_HINT = Regex("""(?i)\b(my name|i prefer|i like|always|never|rule|deadline|budget|remember|yaad rakhna|must)\b""")
        private val PENDING_HINT = Regex("""(?i)\b(todo|pending|remaining|next step|still need|later|not finished|stopped|interrupted|continue)\b""")

        /** Deterministic fallback when the provider cannot run compaction (offline/timeout/unit test). */
        fun buildDeterministicStructuredSummary(turns: List<StoredTurn>, maxChars: Int): String {
            val decisions = LinkedHashSet<String>()
            val facts = LinkedHashSet<String>()
            val pending = LinkedHashSet<String>()
            val recent = ArrayList<String>()

            for (t in turns) {
                val u = t.user.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
                val a = t.assistant.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
                if (FACT_HINT.containsMatchIn(u) && facts.size < 8) facts += u.take(180)
                if (DECISION_HINT.containsMatchIn(a) && decisions.size < 8) decisions += a.take(180)
                if ((PENDING_HINT.containsMatchIn(a) || PENDING_HINT.containsMatchIn(u)) && pending.size < 6) {
                    pending += "${u.take(90)} -> ${a.take(110)}"
                }
            }
            for (t in turns.takeLast(8)) {
                val u = t.user.replace('\n', ' ').trim().take(120)
                val a = t.assistant.replace('\n', ' ').trim().take(140)
                recent += "• $u -> $a"
            }

            return buildString {
                appendLine("[PRIOR CONVERSATION SUMMARY (${turns.size} earlier turns) — DO NOT SWITCH TOPIC UNLESS RELEVANT]")
                if (decisions.isNotEmpty()) {
                    appendLine("Decisions:")
                    decisions.forEach { appendLine("- $it") }
                }
                if (facts.isNotEmpty()) {
                    appendLine("Facts & Preferences:")
                    facts.forEach { appendLine("- $it") }
                }
                if (pending.isNotEmpty()) {
                    appendLine("Pending Work:")
                    pending.forEach { appendLine("- $it") }
                }
                if (recent.isNotEmpty()) {
                    appendLine("Recent Archived Turns:")
                    recent.forEach { appendLine(it) }
                }
            }.trim().take(maxChars.coerceAtLeast(240))
        }
    }
}
