package com.jarvis.assistant.study.ai

import com.google.gson.JsonParser
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.HttpTransport

/**
 * Which Gemini models the Study Board may use with the person's own key.
 *
 * Google retires and renames models, closes old ones to new users and overloads the newest at busy hours, so a fixed
 * model id is what made the board fail. Instead the board asks Google which models this key can really use (cached for
 * six hours), orders them newest stable Flash first, remembers the one that last worked and skips ones that answered
 * "not found". If the list cannot be fetched a short built-in list is used.
 */
internal object GeminiModels {
    const val BASE = "https://generativelanguage.googleapis.com/v1beta"
    const val MODELS_BASE = "$BASE/models/"
    /** Current default stable multimodal Flash model (replaces retired gemini-2.5-flash as of Dec 1, 2026). */
    const val DEFAULT_FLASH_MODEL = "gemini-3.5-flash-lite"
    /** Secondary Flash model used when [DEFAULT_FLASH_MODEL] returns HTTP 404 for a key or project. */
    const val FALLBACK_FLASH_MODEL = "gemini-3.8-flash"
    val FALLBACK = listOf(
        DEFAULT_FLASH_MODEL,
        "gemini-3.6-flash",
        "gemini-3.1-flash-lite",
        FALLBACK_FLASH_MODEL,
        "gemini-2.5-flash-lite"
    )

    /** Models that cannot write a text answer (voice, speech, image, video, agents, embeddings). */
    private val NON_TEXT = listOf("live", "audio", "agent", "tts", "image", "imagen", "veo", "omni", "transcribe", "embedding", "robotics", "translate", "banana", "lyria", "deep-research", "learnlm", "aqa")

    private const val TTL_MS = 6 * 60 * 60 * 1000L
    @Volatile private var cached: List<String>? = null
    @Volatile private var cachedAt = 0L
    @Volatile private var cachedFor = 0
    private val dead = HashSet<String>()
    @Volatile private var lastGood: String? = null

    fun isTextModel(id: String): Boolean = id.isNotBlank() && NON_TEXT.none { id.contains(it, ignoreCase = true) }

    /**
     * Best-effort guard for the unlabeled legacy `preferences.apiKey` slot so keys belonging to other
     * providers (for example `gsk_`, `sk-`, `nvapi-`, `thk_live_`) are never sent to Google's host.
     */
    fun isLikelyGeminiKey(raw: String): Boolean {
        val k = raw.trim()
        return k.length >= 20 && k.startsWith("AIza") && k.none { it.isWhitespace() }
    }

    /** True for Gemini 3.5+ / 4+ / Helium models where `temperature`, `top_p`, and `top_k` are deprecated. */
    fun usesDeprecatedSamplingParams(modelId: String): Boolean {
        val id = modelId.removePrefix("models/").lowercase(java.util.Locale.ROOT)
        return id.startsWith("gemini-3.5") ||
            id.startsWith("gemini-3.6") ||
            id.startsWith("gemini-3.7") ||
            id.startsWith("gemini-3.8") ||
            id.startsWith("gemini-4") ||
            id.startsWith("gemini-helium")
    }

    /** True for models documented to accept `thinkingLevel: "minimal"`. */
    fun supportsMinimalThinkingLevel(modelId: String): Boolean {
        val id = modelId.removePrefix("models/").lowercase(java.util.Locale.ROOT)
        return id.contains("3.5-flash-lite") ||
            id.contains("3.1-flash-lite") ||
            id.startsWith("gemini-helium")
    }

    /** Builds a clean `:generateContent` URL whether [base] ends in `/v1beta` or `/v1beta/models/`. */
    fun generateContentUrl(base: String = BASE, model: String = DEFAULT_FLASH_MODEL): String {
        val cleanBase = base.trim().trimEnd('/')
        val cleanModel = model.trim().removePrefix("models/")
        val modelsPrefix = if (cleanBase.endsWith("/models")) cleanBase else "$cleanBase/models"
        val versioned = if (modelsPrefix.contains("/v1")) modelsPrefix else "$cleanBase/v1beta/models"
        return "$versioned/$cleanModel:generateContent"
    }

    fun markGood(id: String) { lastGood = id }
    fun markDead(id: String) { synchronized(dead) { dead.add(id) } }

    /** Pre-fetches available Flash models off the critical path so the first question streams with zero discovery lag. */
    suspend fun warmUp(transport: HttpTransport, key: String) {
        if (key.isBlank()) return
        val now = System.currentTimeMillis()
        val keyId = key.hashCode()
        if (cached?.takeIf { cachedFor == keyId && now - cachedAt < TTL_MS } != null) return
        discover(transport, key)?.takeIf { it.isNotEmpty() }?.let {
            cached = it; cachedAt = System.currentTimeMillis(); cachedFor = keyId
        }
    }

    /** Models to try, best first. Never empty, and never blocks the first token on cold start. */
    suspend fun candidates(transport: HttpTransport, key: String): List<String> {
        val now = System.currentTimeMillis()
        val keyId = key.hashCode()
        val found = cached?.takeIf { cachedFor == keyId && now - cachedAt < TTL_MS }
        val base = if (!found.isNullOrEmpty()) {
            found
        } else {
            // Avoid an extra synchronous 1-8s GET /models round-trip before the first answer; fall back only if all fail.
            FALLBACK
        }
        val ordered = (listOfNotNull(lastGood) + base).distinct().filter { synchronized(dead) { it !in dead } }
        if (ordered.isNotEmpty()) return ordered
        // Every cached/fallback model was rejected as not found: try live discovery once before resetting.
        val refreshed = discover(transport, key)
        if (!refreshed.isNullOrEmpty()) {
            cached = refreshed; cachedAt = System.currentTimeMillis(); cachedFor = keyId
            val freshOrdered = refreshed.filter { synchronized(dead) { it !in dead } }
            if (freshOrdered.isNotEmpty()) return freshOrdered
        }
        synchronized(dead) { dead.clear() }
        return base
    }

    private suspend fun discover(transport: HttpTransport, key: String): List<String>? = try {
        val response = transport.execute(
            HttpRequestSpec("GET", "$BASE/models?pageSize=200", mapOf("Accept" to "application/json", "x-goog-api-key" to key), timeoutMs = 8_000L)
        )
        if (!response.isSuccessful) null else {
            val models = JsonParser.parseString(response.body).asJsonObject.getAsJsonArray("models")
            models.mapNotNull { el ->
                val o = el.asJsonObject
                val id = o.get("name")?.asString?.removePrefix("models/") ?: return@mapNotNull null
                val methods = o.getAsJsonArray("supportedGenerationMethods")?.map { it.asString }.orEmpty()
                id.takeIf { it.startsWith("gemini-") && "flash" in it && "generateContent" in methods && isTextModel(it) }
            }.distinct().sortedByDescending { rank(it) }
        }
    } catch (_: Throwable) { null }

    /** Newer is better; Lite and preview/experimental models come after full stable ones. */
    private fun rank(id: String): Double {
        val ver = Regex("gemini-(\\d+(?:\\.\\d+)?)").find(id)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val lite = if ("lite" in id) 12 else 0
        val unstable = if (listOf("preview", "exp", "latest", "thinking").any { it in id }) 6 else 0
        return ver * 10 - lite - unstable
    }
}
