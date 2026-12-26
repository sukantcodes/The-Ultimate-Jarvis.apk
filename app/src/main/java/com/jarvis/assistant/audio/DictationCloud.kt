package com.jarvis.assistant.audio

import android.content.Context
import android.util.Base64
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.provider.ProviderUrl
import com.jarvis.assistant.provider.Support
import com.jarvis.assistant.security.AiEngineStore
import com.jarvis.assistant.study.ai.GeminiModels
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Multilingual speech-to-text for the typing box. Uses whichever of the person's own saved keys can
 * write speech (Gemini first, then Groq Whisper, OpenAI, then any verified/supported STT provider).
 * The language is never forced: it is written as it was spoken. Each key is sent only to its own host.
 */
object DictationCloud {

    data class Engine(val label: String, val gemini: Boolean, val url: String, val model: String, val key: String)

    private class HttpStatusException(val code: Int, message: String) : IOException(message)

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build()
    }

    private const val GEMINI_URL = GeminiModels.MODELS_BASE

    private val KNOWN_STT_HOSTS = setOf(
        "api.openai.com",
        "api.groq.com",
        "api.siliconflow.com",
        "api.lemonfox.ai",
        "api.fireworks.ai",
        "api.deepinfra.com",
        "api.together.xyz"
    )

    internal fun isSttEligible(baseUrl: String, sttModelId: String, sttSupport: Support): Boolean {
        if (sttModelId.isBlank()) return false
        if (sttSupport == Support.NO) return false
        if (sttSupport == Support.YES) return true
        val host = ProviderUrl.hostOf(baseUrl)?.lowercase(Locale.ROOT) ?: return false
        return host in KNOWN_STT_HOSTS
    }

    internal fun resolveTranscriptionUrl(base: String): String {
        val normalized = (ProviderUrl.validateBase(base) as? ProviderUrl.Check.Ok)?.url
            ?: base.trim().trimEnd('/')
        return ProviderUrl.join(normalized, "audio/transcriptions")
    }

    fun engines(context: Context): List<Engine> {
        val gemini = ArrayList<Engine>()
        val groq = ArrayList<Engine>()
        val openAi = ArrayList<Engine>()
        val other = ArrayList<Engine>()
        fun addGemini(key: String) {
            if (key.isNotBlank()) gemini += Engine("Gemini", true, GEMINI_URL, GeminiModels.DEFAULT_FLASH_MODEL, key.trim())
        }
        fun addGroq(key: String) {
            if (key.isNotBlank()) groq += Engine(
                "Groq", false, "https://api.groq.com/openai/v1/audio/transcriptions", "whisper-large-v3", key.trim()
            )
        }
        runCatching {
            val manager = ProviderRuntime.manager(context)
            for (profile in manager.profiles()) {
                val key = manager.savedKey(profile.id) ?: continue
                val base = profile.baseUrl.trim().trimEnd('/')
                if (!base.startsWith("https://")) continue
                val host = ProviderUrl.hostOf(base)
                when {
                    host == "generativelanguage.googleapis.com" -> addGemini(key)
                    host == "api.groq.com" -> addGroq(key)
                    host == "api.openai.com" ->
                        openAi += Engine("OpenAI", false, resolveTranscriptionUrl(base), "whisper-1", key.trim())
                    isSttEligible(base, profile.sttModelId, profile.sttSupport) ->
                        other += Engine(profile.name, false, resolveTranscriptionUrl(base), profile.sttModelId, key.trim())
                }
            }
        }
        // Only trust the unlabeled legacy slot when it matches Gemini's API key format.
        runCatching {
            val legacyKey = JarvisApp.instance.preferences.apiKey
            if (GeminiModels.isLikelyGeminiKey(legacyKey)) addGemini(legacyKey)
        }
        runCatching { addGroq(AiEngineStore(context).groqKey()) }
        return (gemini + groq + openAi + other).distinctBy { it.url + it.key }
    }

    /** The words in [wav] ("" when there is no speech). Throws with a readable reason on failure. */
    fun transcribe(engine: Engine, wav: ByteArray): String = transcribe(engine, wav, http)

    internal fun transcribe(engine: Engine, wav: ByteArray, client: OkHttpClient): String =
        if (engine.gemini) gemini(engine, wav, client) else whisper(engine, wav, client)

    private fun failureDetail(response: Response, secret: String): String {
        val text = runCatching { response.body?.string() }.getOrNull().orEmpty().trim()
        if (text.isEmpty()) return ""
        val sanitized = if (secret.isNotBlank()) text.replace(secret, "***") else text
        return ": " + sanitized.replace(Regex("\\s+"), " ").take(300)
    }

    private fun whisper(engine: Engine, wav: ByteArray, client: OkHttpClient): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", engine.model)
            .addFormDataPart("response_format", "json")
            .addFormDataPart("temperature", "0")
            .addFormDataPart("file", "speech.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .build()
        val request = Request.Builder().url(engine.url).header("Authorization", "Bearer ${engine.key}").post(body).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, "${engine.label} answered ${response.code}${failureDetail(response, engine.key)}")
            }
            return JSONObject(response.body?.string().orEmpty()).optString("text").trim()
        }
    }

    private fun gemini(engine: Engine, wav: ByteArray, client: OkHttpClient): String {
        return try {
            callGemini(engine.label, engine.url, engine.model, engine.key, wav, client)
        } catch (first: HttpStatusException) {
            val fallback = GeminiModels.FALLBACK_FLASH_MODEL
            if (first.code != 404 || engine.model == fallback) throw first
            try {
                callGemini(engine.label, engine.url, fallback, engine.key, wav, client)
            } catch (second: Exception) {
                throw IOException("${first.message}; fallback $fallback failed: ${second.message}", second)
            }
        }
    }

    private fun callGemini(label: String, baseUrl: String, model: String, key: String, wav: ByteArray, client: OkHttpClient): String {
        val instruction = "Transcribe this recording word for word, in the language or languages actually spoken. " +
            "Do not translate, correct, summarise or answer it. Write each language in its usual script, but when " +
            "Hindi is mixed with English (Hinglish), write it all in Latin letters. Add normal punctuation. " +
            "Return only the transcript, or nothing if there is no speech."
        val parts = JSONArray()
            .put(JSONObject().put("text", instruction))
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "audio/wav").put("data", Base64.encodeToString(wav, Base64.NO_WRAP))))
        val generationConfig = JSONObject()
        if (!GeminiModels.usesDeprecatedSamplingParams(model)) {
            generationConfig.put("temperature", 0.0)
        }
        if (GeminiModels.supportsMinimalThinkingLevel(model)) {
            generationConfig.put("thinkingConfig", JSONObject().put("thinkingLevel", "minimal"))
        } else if (model.startsWith("gemini-2.5") && !model.contains("pro", ignoreCase = true)) {
            generationConfig.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
        }
        val payload = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
        if (generationConfig.length() > 0) payload.put("generationConfig", generationConfig)
        val request = Request.Builder().url(GeminiModels.generateContentUrl(baseUrl, model))
            .header("x-goog-api-key", key)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, "$label ($model) answered ${response.code}${failureDetail(response, key)}")
            }
            val out = JSONObject(response.body?.string().orEmpty()).optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
            return (0 until out.length()).joinToString("") { out.optJSONObject(it)?.optString("text").orEmpty() }.trim()
        }
    }
}
