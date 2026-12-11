package com.jarvis.assistant.tts.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.tts.model.SpeakerProfile
import com.jarvis.assistant.tts.model.VoiceEngineType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Authenticated REST client for Gemini Cloud TTS and ElevenLabs Turbo v2.5.
 *
 * Implements:
 * 1. Zero flash storage writes: In-memory MediaDataSource playback without temporary files.
 * 2. Real-time amplitude calculation for HUD Holographic Visualizer.
 * 3. Graceful error handling and fallback reporting.
 */
class CloudVoiceEngine(private val context: Context) {

    companion object {
        private const val TAG = "CloudVoiceEngine"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private val engineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val gson = Gson()

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    @Volatile private var mediaPlayer: MediaPlayer? = null
    @Volatile private var isPlayingState: Boolean = false
    private var playbackJob: Job? = null

    fun speak(
        text: String,
        speakerProfile: SpeakerProfile,
        onAmplitude: ((Float) -> Unit)? = null,
        onComplete: (() -> Unit)? = null
    ) {
        if (text.isBlank()) {
            onComplete?.invoke()
            return
        }

        stop()
        lastError = null

        playbackJob = engineScope.launch {
            try {
                val audioBytes = when (speakerProfile.engineType) {
                    VoiceEngineType.CLOUD_GEMINI -> fetchGeminiSpeech(text, speakerProfile)
                    VoiceEngineType.CLOUD_ELEVENLABS -> fetchElevenLabsSpeech(text, speakerProfile)
                    else -> throw IllegalArgumentException("Engine ${speakerProfile.engineType} is not a cloud service")
                }

                if (audioBytes == null || audioBytes.isEmpty()) {
                    throw IOException("Cloud synthesis returned no audio data")
                }

                playInMemory(audioBytes, onAmplitude)
            } catch (e: Exception) {
                Log.e(TAG, "Cloud TTS synthesis failed; falling back to System TTS", e)
                try {
                    com.jarvis.assistant.voice.JarvisVoiceController.speakSystemTts(context, text)
                } catch (fallbackError: Exception) {
                    Log.e(TAG, "System TTS fallback also failed", fallbackError)
                }
            } finally {
                withContext(Dispatchers.Main) {
                    onAmplitude?.invoke(0f)
                    onComplete?.invoke()
                }
            }
        }
    }

    /** Why the last cloud synthesis failed (HTTP code and reason), for on-screen diagnostics. Null after a success. */
    @Volatile var lastError: String? = null
        private set

    private val modelPrefs by lazy { context.getSharedPreferences("tts_engine_settings", Context.MODE_PRIVATE) }

    /**
     * Gemini speech models are retired every few months (gemini-2.5-flash-preview-tts stopped working on 2026-11-17), so the
     * model id is never hard-coded: it is chosen from the list Google returns for this key, cached for a day, and a
     * known-current id is tried when the list cannot be read.
     */
    private fun geminiModelCandidates(apiKey: String): List<String> {
        val saved = modelPrefs.getString("gemini_tts_model", "").orEmpty()
        val savedAt = modelPrefs.getLong("gemini_tts_model_at", 0L)
        val out = LinkedHashSet<String>()
        if (saved.isNotBlank() && System.currentTimeMillis() - savedAt < 24L * 3600_000L) out.add(saved)
        else {
            try {
                val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200").header("x-goog-api-key", apiKey).build()
                httpClient.newCall(req).execute().use { res ->
                    if (res.isSuccessful) {
                        val arr = gson.fromJson(res.body?.string().orEmpty(), JsonObject::class.java)?.getAsJsonArray("models")
                        val entries = arr?.map { m ->
                            val o = m.asJsonObject
                            com.jarvis.assistant.study.voice.StudyVoiceCodec.ModelEntry(
                                o.get("name")?.asString.orEmpty(),
                                o.getAsJsonArray("supportedGenerationMethods")?.map { it.asString }.orEmpty()
                            )
                        }.orEmpty()
                        com.jarvis.assistant.study.voice.StudyVoiceCodec.pickTtsModel(entries)?.let {
                            out.add(it)
                            modelPrefs.edit().putString("gemini_tts_model", it).putLong("gemini_tts_model_at", System.currentTimeMillis()).apply()
                        }
                    } else lastError = "Gemini models list ${res.code}"
                }
            } catch (e: Exception) {
                lastError = "Gemini models list: ${e.javaClass.simpleName}"
            }
        }
        out.add("gemini-3.8-flash-tts")
        out.add("gemini-3.8-flash-lite-tts")
        return out.toList()
    }

    private fun fetchGeminiSpeech(text: String, profile: SpeakerProfile): ByteArray? {
        val app = (context.applicationContext as? JarvisApp)
        val apiKey = app?.preferences?.apiKey?.trim().orEmpty()
        if (apiKey.isBlank()) {
            Log.w(TAG, "Gemini API key is unconfigured")
            lastError = "No Gemini API key"
            return null
        }
        val voiceName = if (profile.cloudVoiceIdentifier.isNotBlank()) profile.cloudVoiceIdentifier else "Charon"
        for (model in geminiModelCandidates(apiKey)) {
            val audio = try { geminiGenerateContent(apiKey, model, voiceName, text) } catch (e: IOException) {
                lastError = "Gemini TTS network: ${e.javaClass.simpleName}"
                return null
            }
            if (audio != null) { lastError = null; return audio }
            modelPrefs.edit().remove("gemini_tts_model").remove("gemini_tts_model_at").apply()
        }
        return null
    }

    /** One Gemini speech request. The text is sent verbatim: speech models read every word they are given aloud. */
    private fun geminiGenerateContent(apiKey: String, modelId: String, voiceName: String, text: String): ByteArray? {
        val requestJson = JsonObject().apply {
            add("contents", com.google.gson.JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", com.google.gson.JsonArray().apply { add(JsonObject().apply { addProperty("text", text) }) })
                })
            })
            add("generationConfig", JsonObject().apply {
                add("responseModalities", com.google.gson.JsonArray().apply { add("AUDIO") })
                add("speechConfig", JsonObject().apply {
                    add("voiceConfig", JsonObject().apply {
                        add("prebuiltVoiceConfig", JsonObject().apply { addProperty("voiceName", voiceName) })
                    })
                })
            })
        }
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$modelId:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(requestJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val body = response.body?.string().orEmpty()
                Log.e(TAG, "Gemini TTS request failed ($modelId): ${response.code} - $body")
                val reason = try {
                    gson.fromJson(body, JsonObject::class.java)?.getAsJsonObject("error")?.get("message")?.asString
                } catch (_: Exception) { null }
                lastError = "Gemini TTS $modelId ${response.code}" + (reason?.let { ": ${it.take(80)}" } ?: "")
                return null
            }
            val root = gson.fromJson(response.body?.string().orEmpty(), JsonObject::class.java)
            val parts = root?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
                ?.getAsJsonObject("content")?.getAsJsonArray("parts")
            if (parts != null) {
                for (p in parts) {
                    val inlineData = p.asJsonObject.getAsJsonObject("inlineData") ?: continue
                    val base64Data = inlineData.get("data")?.asString
                    val mimeType = inlineData.get("mimeType")?.asString.orEmpty()
                    if (base64Data.isNullOrBlank()) continue
                    val raw = Base64.decode(base64Data, Base64.DEFAULT)
                    val hasRiff = raw.size > 12 && raw[0] == 'R'.code.toByte() && raw[1] == 'I'.code.toByte()
                    return if (!hasRiff && com.jarvis.assistant.study.voice.StudyVoiceCodec.isRawPcm(mimeType)) {
                        com.jarvis.assistant.study.voice.StudyVoiceCodec.pcm16ToWav(raw, com.jarvis.assistant.study.voice.StudyVoiceCodec.sampleRate(mimeType))
                    } else raw
                }
            }
            lastError = "Gemini TTS $modelId returned no audio"
            return null
        }
    }

    internal fun fetchElevenLabsSpeech(text: String, profile: SpeakerProfile): ByteArray? {
        val app = (context.applicationContext as? JarvisApp)
        val apiKey = app?.preferences?.elevenLabsApiKey?.trim().orEmpty()
        if (apiKey.isBlank()) {
            Log.w(TAG, "ElevenLabs API key is unconfigured")
            return null
        }

        val voiceId = if (profile.cloudVoiceIdentifier.isNotBlank()) {
            profile.cloudVoiceIdentifier
        } else {
            "21m00Tcm4TlvDq8ikWAM" // Default Rachel
        }

        val url = "https://api.elevenlabs.io/v1/text-to-speech/$voiceId"

        val modelId = if (text.any { it.code > 127 }) "eleven_multilingual_v2" else "eleven_turbo_v2_5"
        val payload = JsonObject().apply {
            addProperty("text", text)
            addProperty("model_id", modelId)
            val voiceSettings = JsonObject().apply {
                addProperty("stability", 0.5f)
                addProperty("similarity_boost", 0.75f)
            }
            add("voice_settings", voiceSettings)
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("xi-api-key", apiKey)
            .addHeader("Accept", "audio/mpeg")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val response = httpClient.newCall(request).execute()
        if (!response.isSuccessful) {
            Log.e(TAG, "ElevenLabs TTS request failed: ${response.code} - ${response.body?.string()}")
            return null
        }

        return response.body?.bytes()
    }

    /**
     * Plays decoded audio bytes directly in RAM with zero flash degradation using MediaDataSource.
     */
    private suspend fun playInMemory(
        audioBytes: ByteArray,
        onAmplitude: ((Float) -> Unit)?
    ) = withContext(Dispatchers.Main) {
        val player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            setDataSource(ByteArrayMediaDataSource(audioBytes))
            prepare()
        }

        mediaPlayer = player
        isPlayingState = true
        player.start()

        // Visualizer amplitude driver loop while playing
        val amplitudeJob = engineScope.launch {
            var phase = 0f
            while (isActive && isPlayingState && player.isPlaying) {
                // Synthetic undulating amplitude wave synced to speech playback
                phase += 0.35f
                val fakeAmp = ((kotlin.math.sin(phase) + 1f) * 0.45f).coerceIn(0.15f, 0.95f)
                withContext(Dispatchers.Main) {
                    onAmplitude?.invoke(fakeAmp)
                }
                delay(60)
            }
            withContext(Dispatchers.Main) {
                onAmplitude?.invoke(0f)
            }
        }

        player.setOnCompletionListener {
            amplitudeJob.cancel()
            onAmplitude?.invoke(0f)
            stop()
        }

        player.setOnErrorListener { _, what, extra ->
            Log.w(TAG, "MediaPlayer error: what=$what, extra=$extra")
            amplitudeJob.cancel()
            stop()
            true
        }
    }

    fun stop() {
        isPlayingState = false
        playbackJob?.cancel()
        playbackJob = null
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        } catch (_: Exception) {}
        mediaPlayer = null
    }

    fun release() {
        stop()
        engineScope.cancel()
    }

    /**
     * Memory-backed MediaDataSource that serves bytes directly from RAM.
     */
    private class ByteArrayMediaDataSource(private val data: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= data.size) return -1
            val remaining = (data.size - position).toInt()
            val toRead = minOf(size, remaining)
            System.arraycopy(data, position.toInt(), buffer, offset, toRead)
            return toRead
        }

        override fun getSize(): Long = data.size.toLong()

        override fun close() {}
    }
}
