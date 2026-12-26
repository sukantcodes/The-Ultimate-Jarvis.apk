package com.jarvis.assistant.audio

import android.content.Context
import android.util.Base64
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.security.AiEngineStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Multilingual speech-to-text for the typing box. Uses whichever of the person's own saved keys can
 * write speech (Gemini first, then Groq Whisper, OpenAI, then any provider with a speech model).
 * The language is never forced: it is written as it was spoken. Each key is sent only to its own host.
 */
object DictationCloud {

    data class Engine(val label: String, val gemini: Boolean, val url: String, val model: String, val key: String)

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).build()
    }

    private const val GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/models/"

    fun engines(context: Context): List<Engine> {
        val gemini = ArrayList<Engine>()
        val groq = ArrayList<Engine>()
        val openAi = ArrayList<Engine>()
        val other = ArrayList<Engine>()
        fun addGemini(key: String) {
            if (key.isNotBlank()) gemini += Engine("Gemini", true, GEMINI_URL, "gemini-2.5-flash", key.trim())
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
                when {
                    base.contains("generativelanguage.googleapis.com") -> addGemini(key)
                    base.startsWith("https://api.groq.com/") -> addGroq(key)
                    base.startsWith("https://api.openai.com/") ->
                        openAi += Engine("OpenAI", false, transcriptionUrl(base), "whisper-1", key.trim())
                    profile.sttModelId.isNotBlank() ->
                        other += Engine(profile.name, false, transcriptionUrl(base), profile.sttModelId, key.trim())
                }
            }
        }
        runCatching { addGemini(JarvisApp.instance.preferences.apiKey) }
        runCatching { addGroq(AiEngineStore(context).groqKey()) }
        return (gemini + groq + openAi + other).distinctBy { it.url + it.key }
    }

    /** The words in [wav] ("" when there is no speech). Throws with a readable reason on failure. */
    fun transcribe(engine: Engine, wav: ByteArray): String = if (engine.gemini) gemini(engine, wav) else whisper(engine, wav)

    /** Appends the transcription path unless the saved provider URL already includes it. */
    private fun transcriptionUrl(base: String): String =
        base.trimEnd('/').let { if (it.endsWith("/audio/transcriptions")) it else "$it/audio/transcriptions" }

    private fun failureDetail(response: Response): String {
        val text = runCatching { response.body?.string() }.getOrNull().orEmpty().trim()
        if (text.isEmpty()) return ""
        return ": " + text.replace(Regex("\\s+"), " ").take(300)
    }

    private fun whisper(engine: Engine, wav: ByteArray): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", engine.model)
            .addFormDataPart("response_format", "json")
            .addFormDataPart("temperature", "0")
            .addFormDataPart("file", "speech.wav", wav.toRequestBody("audio/wav".toMediaType()))
            .build()
        val request = Request.Builder().url(engine.url).header("Authorization", "Bearer ${engine.key}").post(body).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("${engine.label} answered ${response.code}${failureDetail(response)}")
            return JSONObject(response.body?.string().orEmpty()).optString("text").trim()
        }
    }

    private fun gemini(engine: Engine, wav: ByteArray): String {
        val instruction = "Transcribe this recording word for word, in the language or languages actually spoken. " +
            "Do not translate, correct, summarise or answer it. Write each language in its usual script, but when " +
            "Hindi is mixed with English (Hinglish), write it all in Latin letters. Add normal punctuation. " +
            "Return only the transcript, or nothing if there is no speech."
        val parts = JSONArray()
            .put(JSONObject().put("text", instruction))
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "audio/wav").put("data", Base64.encodeToString(wav, Base64.NO_WRAP))))
        val payload = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("temperature", 0.0))
        val request = Request.Builder().url("${engine.url}${engine.model}:generateContent")
            .header("x-goog-api-key", engine.key)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("${engine.label} answered ${response.code}${failureDetail(response)}")
            val out = JSONObject(response.body?.string().orEmpty()).optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
            return (0 until out.length()).joinToString("") { out.optJSONObject(it)?.optString("text").orEmpty() }.trim()
        }
    }
}
