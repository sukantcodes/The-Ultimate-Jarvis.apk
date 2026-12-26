package com.jarvis.assistant.call.incoming

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Visible local log of every Jarvis-initiated incoming call and deduplication of eventIds (Section J). */
class CallHistoryStore(context: Context) {

    enum class Outcome { ANSWERED, DECLINED, MISSED, QUICK_REPLIED }

    data class Entry(
        val eventId: String,
        val timestampMs: Long,
        val summary: String,
        val outcome: Outcome,
        val userReply: String? = null
    )

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun hasRangFor(eventId: String): Boolean =
        eventId.isNotBlank() && readAll().any { it.eventId == eventId }

    @Synchronized
    fun markRang(eventId: String, summary: String, timestampMs: Long = System.currentTimeMillis()) {
        if (eventId.isBlank() || hasRangFor(eventId)) return
        val list = readAll().toMutableList()
        list.add(0, Entry(eventId, timestampMs, summary, Outcome.MISSED))
        save(list.take(MAX_ENTRIES))
    }

    @Synchronized
    fun updateOutcome(eventId: String, outcome: Outcome, userReply: String? = null) {
        val list = readAll().toMutableList()
        val idx = list.indexOfFirst { it.eventId == eventId }
        if (idx >= 0) {
            val prev = list[idx]
            list[idx] = prev.copy(outcome = outcome, userReply = userReply)
        } else if (eventId.isNotBlank()) {
            list.add(0, Entry(eventId, System.currentTimeMillis(), "Jarvis call", outcome, userReply))
        }
        save(list.take(MAX_ENTRIES))
    }

    @Synchronized
    fun readAll(): List<Entry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val outcome = runCatching { Outcome.valueOf(o.optString("outcome")) }
                        .getOrDefault(Outcome.MISSED)
                    add(
                        Entry(
                            eventId = o.optString("eventId"),
                            timestampMs = o.optLong("timestampMs"),
                            summary = o.optString("summary"),
                            outcome = outcome,
                            userReply = o.optString("userReply").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    private fun save(entries: List<Entry>) {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject()
                    .put("eventId", e.eventId)
                    .put("timestampMs", e.timestampMs)
                    .put("summary", e.summary)
                    .put("outcome", e.outcome.name)
                    .put("userReply", e.userReply.orEmpty())
            )
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "jarvis_incoming_call_history"
        private const val KEY_HISTORY = "entries_json"
        private const val MAX_ENTRIES = 50
    }
}
