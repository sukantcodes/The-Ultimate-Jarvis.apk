package com.jarvis.assistant.lifememory

import android.content.Context
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.JarvisApp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * After a conversation, asks the language model to read it like a caring friend would and write down what matters: a short
 * recap, the user's mood, and the facts, people, likes, dislikes, feelings, plans and promises worth keeping for life.
 * If the model cannot be reached the words stay in the journal and are summarised next time.
 */
object MemoryDistiller {
    private const val TAG = "MemoryDistiller"
    private const val AUTO_AFTER_TURNS = 10
    private const val IDLE_MS = 15 * 60 * 1000L
    private const val SEGMENT_GAP_MS = 90 * 60 * 1000L
    private const val KEEP_RAW_DAYS = 45L

    private val mutex = Mutex()
    private val http = OkHttpClient.Builder().addInterceptor(com.jarvis.assistant.network.NetworkGuard.shared).callTimeout(90, java.util.concurrent.TimeUnit.SECONDS).connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val zone: ZoneId get() = ZoneId.systemDefault()

    suspend fun maybeDistill(ctx: Context, force: Boolean) {
        val app = ctx.applicationContext
        val dao = LifeMemoryDatabase.get(app).dao()
        val turns = dao.unsummarizedTurns()
        if (turns.isEmpty()) return
        val idle = System.currentTimeMillis() - turns.last().at > IDLE_MS
        if (!force && turns.size < AUTO_AFTER_TURNS && !idle) return
        if (!mutex.tryLock()) return
        try {
            for (seg in segments(turns)) distillSegment(app, seg)
            dao.pruneTurns(System.currentTimeMillis() - KEEP_RAW_DAYS * 86_400_000L)
        } finally {
            mutex.unlock()
        }
    }

    /** Splits the journal where the persona changes or there was a long silence, so each recap is one conversation. */
    private fun segments(turns: List<JournalTurnEntity>): List<List<JournalTurnEntity>> {
        val out = ArrayList<MutableList<JournalTurnEntity>>()
        turns.forEach { t ->
            val last = out.lastOrNull()
            if (last == null || last.last().persona != t.persona || t.at - last.last().at > SEGMENT_GAP_MS) out.add(mutableListOf(t)) else last.add(t)
        }
        return out
    }

    private suspend fun distillSegment(app: Context, seg: List<JournalTurnEntity>) {
        val dao = LifeMemoryDatabase.get(app).dao()
        val ids = seg.map { it.id }
        val spoken = seg.sumOf { it.userText.length }
        if (spoken < 25 && seg.size < 3) { dao.markSummarized(ids); return }

        val persona = seg.last().persona
        val existing = dao.allMemories().take(40).joinToString("\n") { "- " + it.text }
        val transcript = buildString {
            val who = when (persona) { "kyraa" -> "Kyraa"; "ultron" -> "Ultron"; else -> "Jarvis" }
            val f = DateTimeFormatter.ofPattern("d MMM h:mm a", Locale.ENGLISH)
            seg.forEach {
                val t = LocalDateTime.ofInstant(Instant.ofEpochMilli(it.at), zone).format(f)
                if (it.userText.isNotBlank()) append("[").append(t).append("] User: ").append(it.userText.take(600)).append("\n")
                if (it.assistantText.isNotBlank()) append("[").append(t).append("] ").append(who).append(": ").append(it.assistantText.take(600)).append("\n")
            }
        }.take(14_000)

        val json = withContext(Dispatchers.IO) { callModel(transcript, existing, persona) }
        if (json == null) {
            // Could not reach the model. Keep the words for the next try, unless they are a day old: then keep a plain recap.
            val oldest = seg.first().at
            if (System.currentTimeMillis() - oldest > 24 * 3_600_000L) {
                val plain = seg.filter { it.userText.isNotBlank() }.take(3).joinToString("; ") { it.userText.take(100) }
                dao.insertSummary(JournalSummaryEntity(startAt = seg.first().at, endAt = seg.last().at, persona = persona, summary = "They talked about: $plain", mood = ""))
                dao.markSummarized(ids)
            }
            return
        }

        val summary = json.get("summary")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
        val mood = json.get("mood")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
        if (summary.isNotBlank()) {
            dao.insertSummary(JournalSummaryEntity(startAt = seg.first().at, endAt = seg.last().at, persona = persona, summary = summary, mood = mood))
        }
        val arr: JsonArray = json.getAsJsonArray("memories") ?: JsonArray()
        for (el in arr) {
            val o = el.asJsonObject
            val text = o.get("text")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
            if (text.isBlank()) continue
            val kind = o.get("kind")?.takeIf { !it.isJsonNull }?.asString.orEmpty().lowercase(Locale.ROOT)
            val imp = o.get("importance")?.takeIf { !it.isJsonNull }?.asInt ?: 3
            val remind = parseWhen(o.get("remind_at")?.takeIf { !it.isJsonNull }?.asString)
            LifeMemory.remember(app, kind, text, imp, persona, remind)
        }
        dao.markSummarized(ids)
        Log.i(TAG, "Summarised ${seg.size} turns with $persona into ${arr.size()} memories")
    }

    /** Reads "2026-12-05 18:30" or "2026-12-05" (then 9 am). Past times are ignored. */
    fun parseWhen(raw: String?): Long? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty() || s.equals("null", true)) return null
        val dt = try {
            if (s.length <= 10) LocalDate.parse(s).atTime(LocalTime.of(9, 0))
            else LocalDateTime.parse(s.replace(' ', 'T').take(16))
        } catch (_: Throwable) { return null }
        val ms = dt.atZone(zone).toInstant().toEpochMilli()
        return if (ms > System.currentTimeMillis()) ms else null
    }

    private fun callModel(transcript: String, existing: String, persona: String): JsonObject? {
        val key = try { JarvisApp.instance.preferences.apiKey } catch (_: Throwable) { "" }
        if (key.isBlank()) return null
        val now = LocalDateTime.now(zone).format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH))
        val system = """
You keep the lifelong memory of a personal voice assistant app. Two assistants share it: JARVIS (a professional assistant) and KYRAA (a sweet, caring girlfriend-style companion). Read the conversation between the user and the assistant and write down what a person who truly loves and cares about the user would never forget.

Current date and time: $now.

Return ONLY a JSON object:
{
  "summary": "3 to 6 sentences in English recapping this conversation: what they talked about, important details (names, places, times), what the user felt, and what the assistant promised or asked. Mention that it was with ${when (persona) { "kyraa" -> "Kyraa"; "ultron" -> "Ultron"; else -> "Jarvis" }}.",
  "mood": "the user's mood in a few words, e.g. stressed about exams, happy and excited, tired and low",
  "memories": [
    {"kind": "fact|person|like|dislike|feeling|routine|goal|plan|promise|voice|milestone", "text": "one clear sentence about the user, in third person", "importance": 1-5, "remind_at": "yyyy-MM-dd HH:mm or yyyy-MM-dd, or null"}
  ]
}

Rules for memories:
- Keep only what is worth remembering for life or for the coming weeks: people in their life and their relationship, birthdays and dates, plans, promises, goals, worries and what caused them, big moments, health and sleep patterns, likes and dislikes, favourite things, habits, how they usually feel and how they sound (language mix, tone, energy, a cold or hoarse voice).
- Skip small talk, jokes, and the assistant's own chatter. Do not invent anything. Never store passwords, card numbers or one-time codes.
- Write each memory as a standalone sentence a stranger could understand ("The user's sister Riya has her exam on 12 December"). Keep names exactly as spoken.
- importance: 5 for life-important (family, health, big goals, deep feelings), 4 for important, 3 for useful, 2 or 1 for minor.
- For anything with a date or time in the future, set remind_at to when the user should be reminded: the morning of that day, or a few hours before a timed event. Use null otherwise.
- Do not repeat anything already in the list below, but you may restate it with new detail.
- If nothing is worth keeping, return an empty memories list and still write the summary.

Already remembered:
$existing
""".trimIndent()

        val body = JsonObject().apply {
            add("systemInstruction", JsonObject().apply {
                add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", system) }) })
            })
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("role", "user")
                    add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", transcript) }) })
                })
            })
        }
        val primaryModel = com.jarvis.assistant.study.ai.GeminiModels.DEFAULT_FLASH_MODEL
        val fallbackModel = com.jarvis.assistant.study.ai.GeminiModels.FALLBACK_FLASH_MODEL
        fun buildReq(model: String): Request {
            val reqBody = JsonObject().apply {
                add("systemInstruction", body.get("systemInstruction"))
                add("contents", body.get("contents"))
                add("generationConfig", JsonObject().apply {
                    if (!com.jarvis.assistant.study.ai.GeminiModels.usesDeprecatedSamplingParams(model)) {
                        addProperty("temperature", 0.2)
                    }
                    addProperty("maxOutputTokens", 1800)
                    addProperty("responseMimeType", "application/json")
                    if (com.jarvis.assistant.study.ai.GeminiModels.supportsMinimalThinkingLevel(model)) {
                        add("thinkingConfig", JsonObject().apply { addProperty("thinkingLevel", "minimal") })
                    } else if (model.startsWith("gemini-2.5") && !model.contains("pro", ignoreCase = true)) {
                        add("thinkingConfig", JsonObject().apply { addProperty("thinkingBudget", 0) })
                    }
                })
            }
            return Request.Builder()
                .url(com.jarvis.assistant.study.ai.GeminiModels.generateContentUrl(model = model))
                .header("x-goog-api-key", key)
                .post(reqBody.toString().toRequestBody("application/json".toMediaType()))
                .build()
        }
        return try {
            var resp = http.newCall(buildReq(primaryModel)).execute()
            if (resp.code == 404 && primaryModel != fallbackModel) {
                resp.close()
                resp = http.newCall(buildReq(fallbackModel)).execute()
            }
            resp.use { response ->
                if (!response.isSuccessful) { Log.w(TAG, "Model replied ${response.code}"); return null }
                val root = JsonParser.parseString(response.body?.string().orEmpty()).asJsonObject
                val parts = root.getAsJsonArray("candidates")?.get(0)?.asJsonObject?.getAsJsonObject("content")?.getAsJsonArray("parts") ?: return null
                val sb = StringBuilder()
                for (p in parts) p.asJsonObject.get("text")?.let { sb.append(it.asString) }
                val text = sb.toString().trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                JsonParser.parseString(text).asJsonObject
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not summarise: ${t.message}")
            null
        }
    }
}
