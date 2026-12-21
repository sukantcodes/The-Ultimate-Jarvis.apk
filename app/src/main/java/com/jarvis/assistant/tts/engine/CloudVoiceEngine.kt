package com.jarvis.assistant.tts.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Build
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.audio.AudioFrequencyData
import com.jarvis.assistant.audio.AudioUtils
import com.jarvis.assistant.identity.AIAudioSessionManager
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIVoiceError
import com.jarvis.assistant.study.voice.StudyVoiceCodec
import com.jarvis.assistant.tts.model.SpeakerProfile
import com.jarvis.assistant.tts.model.VoiceEngineType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Authenticated cloud REST voice synthesis engine (Gemini Cloud TTS & ElevenLabs Turbo/Multilingual)
 * with strict session-token isolation and real PCM audio-reactive playback.
 *
 * Guarantees:
 * 1. Zero flash storage writes (100% in-memory PCM streaming into AudioTrack).
 * 2. Zero Android device TextToSpeech fallback.
 * 3. True real-time RMS & bass/mid/high frequency analysis directly from the PCM chunks being played.
 * 4. Hardware speaking-speed & volume scaling per identity.
 * 5. Monotonic generation token checking on fetch, pre-play, and every PCM chunk so stale audio
 *    never bleeds across identity switches.
 * 6. Accurate completion callback fired strictly after the final sample finishes draining.
 */
class CloudVoiceEngine(private val context: Context) {

    companion object {
        private const val TAG = "CloudVoiceEngine"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val DEFAULT_SAMPLE_RATE = 24_000
        private const val CHUNK_BYTES = 1_920 // 40ms of 24kHz 16-bit mono PCM -> smooth 25Hz real FFT/RMS updates
    }

    data class PcmAudio(
        val pcm16Mono: ByteArray,
        val sampleRate: Int
    )

    private val engineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val gson = Gson()
    private val localGeneration = AtomicLong(0L)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    private val trackLock = Any()
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var isPlayingState: Boolean = false
    @Volatile private var playbackJob: Job? = null

    /** Why the last cloud synthesis failed (HTTP code and reason), for diagnostics. Null after success. */
    @Volatile var lastError: String? = null
        private set

    private val modelPrefs by lazy { context.getSharedPreferences("tts_engine_settings", Context.MODE_PRIVATE) }

    /** Backwards-compatible entrypoint that still benefits from real AudioTrack PCM & real amplitude. */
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
        val identity = AIIdentityId.entries.getOrNull(speakerProfile.speakerId) ?: AIIdentityId.JARVIS
        val tempManager = AIAudioSessionManager()
        val token = tempManager.beginSession(
            identityId = identity,
            voiceName = speakerProfile.cloudVoiceIdentifier,
            engineId = speakerProfile.engineType.id
        )
        speakIsolated(
            text = text,
            speakerProfile = speakerProfile,
            sessionToken = token,
            sessionManager = tempManager,
            speed = 1.0f,
            volume = 1.0f,
            onFrequency = if (onAmplitude != null) { freq -> onAmplitude(freq.amplitude) } else null,
            onError = null,
            onComplete = onComplete
        )
    }

    /**
     * Synthesizes and plays speech strictly bound to [sessionToken] in [sessionManager].
     * Any revocation or identity switch immediately stops HTTP/playback and suppresses callbacks.
     */
    fun speakIsolated(
        text: String,
        speakerProfile: SpeakerProfile,
        sessionToken: AIAudioSessionManager.AudioSessionToken,
        sessionManager: AIAudioSessionManager,
        speed: Float = 1.0f,
        volume: Float = 1.0f,
        onFrequency: ((AudioFrequencyData) -> Unit)? = null,
        onError: ((AIVoiceError) -> Unit)? = null,
        onComplete: (() -> Unit)? = null
    ) {
        if (text.isBlank()) {
            onComplete?.invoke()
            return
        }
        stopActivePlaybackOnly()
        val myLocalGen = localGeneration.incrementAndGet()
        lastError = null

        playbackJob = engineScope.launch {
            var deliveredError = false
            try {
                if (!isStillValid(myLocalGen, sessionToken, sessionManager)) return@launch

                val audio = fetchPcmAudio(text, speakerProfile)
                if (!isStillValid(myLocalGen, sessionToken, sessionManager)) return@launch

                if (audio == null || audio.pcm16Mono.isEmpty()) {
                    val reason = lastError ?: "Cloud synthesis returned no audio data"
                    val err = AIVoiceError(
                        identityId = sessionToken.identityId,
                        code = "CLOUD_TTS_FAILED",
                        message = "${sessionToken.identityId.displayName} voice unavailable",
                        actionableHint = reason,
                        isConfigurationError = reason.contains("key", ignoreCase = true) || reason.contains("voice id", ignoreCase = true)
                    )
                    deliveredError = true
                    withContext(Dispatchers.Main) {
                        if (isStillValid(myLocalGen, sessionToken, sessionManager)) {
                            onError?.invoke(err)
                        }
                    }
                    return@launch
                }

                playPcmIsolated(
                    pcm = audio.pcm16Mono,
                    sampleRate = audio.sampleRate,
                    speed = speed.takeIf { it.isFinite() }?.coerceIn(0.65f, 1.5f) ?: 1.0f,
                    volume = volume.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1.0f,
                    myLocalGen = myLocalGen,
                    sessionToken = sessionToken,
                    sessionManager = sessionManager,
                    onFrequency = onFrequency
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No fallback to Android device TTS ever.
                Log.e(TAG, "Cloud TTS failed for ${sessionToken.identityId.displayName}", e)
                val err = AIVoiceError(
                    identityId = sessionToken.identityId,
                    code = "CLOUD_TTS_EXCEPTION",
                    message = "${sessionToken.identityId.displayName} voice synthesis error",
                    actionableHint = e.message?.take(120) ?: e.javaClass.simpleName,
                    isConfigurationError = false
                )
                lastError = err.actionableHint
                if (!deliveredError) {
                    withContext(Dispatchers.Main) {
                        if (isStillValid(myLocalGen, sessionToken, sessionManager)) {
                            onError?.invoke(err)
                        }
                    }
                }
            } finally {
                if (localGeneration.get() == myLocalGen) {
                    isPlayingState = false
                    withContext(Dispatchers.Main) {
                        onFrequency?.invoke(AudioFrequencyData())
                        if (sessionManager.isCurrent(sessionToken)) {
                            onComplete?.invoke()
                        }
                    }
                }
            }
        }
    }

    /**
     * Fetches raw 24kHz 16-bit mono PCM bytes synchronously (must be called off the main thread).
     * Used by [com.jarvis.assistant.network.GroqLiveSession] to eliminate Android device TTS completely.
     */
    fun fetchSpeechPcm24k(text: String, speakerProfile: SpeakerProfile): ByteArray? {
        if (text.isBlank()) return null
        val audio = fetchPcmAudio(text, speakerProfile) ?: return null
        return if (audio.sampleRate == DEFAULT_SAMPLE_RATE) audio.pcm16Mono
        else resamplePcm16Mono(audio.pcm16Mono, audio.sampleRate, DEFAULT_SAMPLE_RATE)
    }

    private fun isStillValid(
        myLocalGen: Long,
        token: AIAudioSessionManager.AudioSessionToken,
        manager: AIAudioSessionManager
    ): Boolean = localGeneration.get() == myLocalGen && manager.isCurrent(token)

    private fun fetchPcmAudio(text: String, profile: SpeakerProfile): PcmAudio? = when (profile.engineType) {
        VoiceEngineType.CLOUD_GEMINI -> fetchGeminiSpeech(text, profile)
        VoiceEngineType.CLOUD_ELEVENLABS -> fetchElevenLabsSpeech(text, profile)
        VoiceEngineType.NONE -> {
            lastError = "No cloud voice engine is selected"
            null
        }
    }

    /**
     * Gemini speech models rotate periodically, so the model id is chosen dynamically from the
     * account's available models and cached for a day.
     */
    private fun geminiModelCandidates(apiKey: String): List<String> {
        val saved = modelPrefs.getString("gemini_tts_model", "").orEmpty()
        val savedAt = modelPrefs.getLong("gemini_tts_model_at", 0L)
        val out = LinkedHashSet<String>()
        if (saved.isNotBlank() && System.currentTimeMillis() - savedAt < 24L * 3600_000L) {
            out.add(saved)
        } else {
            try {
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200")
                    .header("x-goog-api-key", apiKey)
                    .build()
                httpClient.newCall(req).execute().use { res ->
                    if (res.isSuccessful) {
                        val arr = gson.fromJson(res.body?.string().orEmpty(), JsonObject::class.java)?.getAsJsonArray("models")
                        val entries = arr?.map { m ->
                            val o = m.asJsonObject
                            StudyVoiceCodec.ModelEntry(
                                o.get("name")?.asString.orEmpty(),
                                o.getAsJsonArray("supportedGenerationMethods")?.map { it.asString }.orEmpty()
                            )
                        }.orEmpty()
                        StudyVoiceCodec.pickTtsModel(entries)?.let {
                            out.add(it)
                            modelPrefs.edit()
                                .putString("gemini_tts_model", it)
                                .putLong("gemini_tts_model_at", System.currentTimeMillis())
                                .apply()
                        }
                    } else {
                        lastError = "Gemini models list HTTP ${res.code}"
                    }
                }
            } catch (e: Exception) {
                lastError = "Gemini models list: ${e.javaClass.simpleName}"
            }
        }
        out.add("gemini-3.8-flash-tts")
        out.add("gemini-3.8-flash-lite-tts")
        return out.toList()
    }

    private fun fetchGeminiSpeech(text: String, profile: SpeakerProfile): PcmAudio? {
        val app = (context.applicationContext as? JarvisApp)
        val apiKey = app?.preferences?.apiKey?.trim().orEmpty()
        if (apiKey.isBlank()) {
            Log.w(TAG, "Gemini API key is unconfigured")
            lastError = "No Gemini API key configured. Add it in Settings > API Key & Model."
            return null
        }
        val voiceName = profile.cloudVoiceIdentifier.trim()
        if (voiceName.isBlank()) {
            lastError = "No Gemini voice identifier configured for ${profile.displayName}."
            return null
        }
        for (model in geminiModelCandidates(apiKey)) {
            val audio = try {
                geminiGenerateContent(apiKey, model, voiceName, text)
            } catch (e: IOException) {
                lastError = "Gemini TTS network error: ${e.javaClass.simpleName}"
                return null
            }
            if (audio != null) {
                lastError = null
                return audio
            }
            modelPrefs.edit().remove("gemini_tts_model").remove("gemini_tts_model_at").apply()
        }
        return null
    }

    /** One Gemini speech request. Text is sent verbatim because TTS models read every word aloud. */
    private fun geminiGenerateContent(apiKey: String, modelId: String, voiceName: String, text: String): PcmAudio? {
        val requestJson = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", JsonArray().apply { add(JsonObject().apply { addProperty("text", text) }) })
                })
            })
            add("generationConfig", JsonObject().apply {
                add("responseModalities", JsonArray().apply { add("AUDIO") })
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
                Log.e(TAG, "Gemini TTS failed ($modelId, voice=$voiceName): ${response.code} - $body")
                val reason = try {
                    gson.fromJson(body, JsonObject::class.java)?.getAsJsonObject("error")?.get("message")?.asString
                } catch (_: Exception) { null }
                lastError = "Gemini TTS $modelId HTTP ${response.code}" + (reason?.let { ": ${it.take(90)}" } ?: "")
                return null
            }
            val root = gson.fromJson(response.body?.string().orEmpty(), JsonObject::class.java)
            val parts = root?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
                ?.getAsJsonObject("content")?.getAsJsonArray("parts")
            if (parts != null) {
                for (p in parts) {
                    val inlineData = p.asJsonObject.getAsJsonObject("inlineData") ?: continue
                    val base64Data = inlineData.get("data")?.asString ?: continue
                    if (base64Data.isBlank()) continue
                    val mimeType = inlineData.get("mimeType")?.asString.orEmpty()
                    val raw = Base64.decode(base64Data, Base64.DEFAULT)
                    return parseWavOrPcm(raw, mimeType)
                }
            }
            lastError = "Gemini TTS $modelId returned no audio payload"
            return null
        }
    }

    /**
     * Fetches raw 24kHz 16-bit mono PCM directly from ElevenLabs so playback uses real PCM analysis
     * via AudioTrack without temp files or fake waveforms.
     */
    internal fun fetchElevenLabsSpeech(text: String, profile: SpeakerProfile): PcmAudio? {
        val app = (context.applicationContext as? JarvisApp)
        val apiKey = app?.preferences?.elevenLabsApiKey?.trim().orEmpty()
        if (apiKey.isBlank()) {
            lastError = "ElevenLabs API key is missing. Add it in API & Email Skill Hub or switch to Gemini Cloud Voice."
            return null
        }
        val voiceId = profile.cloudVoiceIdentifier.trim()
        if (voiceId.isBlank()) {
            lastError = "No unique ElevenLabs voice ID assigned for ${profile.displayName}. Assign one in AI Identities settings."
            return null
        }

        val url = "https://api.elevenlabs.io/v1/text-to-speech/$voiceId?output_format=pcm_24000"
        val modelId = if (text.any { it.code > 127 }) "eleven_multilingual_v2" else "eleven_turbo_v2_5"
        val payload = JsonObject().apply {
            addProperty("text", text)
            addProperty("model_id", modelId)
            add("voice_settings", JsonObject().apply {
                addProperty("stability", 0.5f)
                addProperty("similarity_boost", 0.75f)
            })
        }
        val request = Request.Builder()
            .url(url)
            .addHeader("xi-api-key", apiKey)
            .addHeader("Accept", "application/octet-stream")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val body = response.body?.string().orEmpty()
                Log.e(TAG, "ElevenLabs TTS failed (voice=$voiceId): ${response.code} - $body")
                lastError = "ElevenLabs HTTP ${response.code}: ${body.take(90)}"
                return null
            }
            val bytes = response.body?.bytes() ?: return null
            if (bytes.isEmpty()) {
                lastError = "ElevenLabs returned empty PCM stream"
                return null
            }
            val evenLen = bytes.size and 1.inv()
            lastError = null
            return PcmAudio(if (evenLen == bytes.size) bytes else bytes.copyOf(evenLen), DEFAULT_SAMPLE_RATE)
        }
    }

    /** Strips RIFF/WAV header if present to yield raw PCM16 mono for AudioTrack streaming. */
    internal fun parseWavOrPcm(raw: ByteArray, mimeType: String): PcmAudio {
        val hasRiff = raw.size > 44 &&
            raw[0] == 'R'.code.toByte() && raw[1] == 'I'.code.toByte() &&
            raw[2] == 'F'.code.toByte() && raw[3] == 'F'.code.toByte()
        if (hasRiff) {
            val sr = readInt32Le(raw, 24).takeIf { it in 8_000..96_000 } ?: DEFAULT_SAMPLE_RATE
            val dataOffset = findWavDataChunkOffset(raw)
            val dataLen = (raw.size - dataOffset).coerceAtLeast(0) and 1.inv()
            return PcmAudio(raw.copyOfRange(dataOffset, dataOffset + dataLen), sr)
        }
        val sr = StudyVoiceCodec.sampleRate(mimeType)
        val evenLen = raw.size and 1.inv()
        return PcmAudio(if (evenLen == raw.size) raw else raw.copyOf(evenLen), sr)
    }

    private fun findWavDataChunkOffset(wav: ByteArray): Int {
        var pos = 12
        while (pos + 8 <= wav.size) {
            val id0 = wav[pos].toInt().toChar()
            val id1 = wav[pos + 1].toInt().toChar()
            val id2 = wav[pos + 2].toInt().toChar()
            val id3 = wav[pos + 3].toInt().toChar()
            val chunkSize = readInt32Le(wav, pos + 4)
            if (id0 == 'd' && id1 == 'a' && id2 == 't' && id3 == 'a') {
                return (pos + 8).coerceAtMost(wav.size)
            }
            if (chunkSize < 0) break
            pos += 8 + chunkSize
        }
        return 44.coerceAtMost(wav.size)
    }

    private fun readInt32Le(buf: ByteArray, offset: Int): Int {
        if (offset + 3 >= buf.size) return 0
        return (buf[offset].toInt() and 0xFF) or
            ((buf[offset + 1].toInt() and 0xFF) shl 8) or
            ((buf[offset + 2].toInt() and 0xFF) shl 16) or
            ((buf[offset + 3].toInt() and 0xFF) shl 24)
    }

    private fun resamplePcm16Mono(src: ByteArray, fromRate: Int, toRate: Int): ByteArray {
        val srcSamples = src.size / 2
        if (srcSamples <= 0 || fromRate <= 0 || toRate <= 0 || fromRate == toRate) return src
        val dstSamples = (srcSamples.toLong() * toRate / fromRate).toInt().coerceAtLeast(1)
        val out = ByteArray(dstSamples * 2)
        val ratio = fromRate.toDouble() / toRate.toDouble()
        for (i in 0 until dstSamples) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, srcSamples - 1)
            val idx1 = (idx0 + 1).coerceIn(0, srcSamples - 1)
            val frac = srcPos - idx0
            val s0 = ((src[idx0 * 2 + 1].toInt() shl 8) or (src[idx0 * 2].toInt() and 0xFF)).toShort().toInt()
            val s1 = ((src[idx1 * 2 + 1].toInt() shl 8) or (src[idx1 * 2].toInt() and 0xFF)).toShort().toInt()
            val v = (s0 + (s1 - s0) * frac).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    /**
     * Streams raw PCM16 mono into AudioTrack in RAM while emitting REAL RMS and bass/mid/high
     * frequency measurements from every chunk actually pushed to hardware.
     */
    private suspend fun playPcmIsolated(
        pcm: ByteArray,
        sampleRate: Int,
        speed: Float,
        volume: Float,
        myLocalGen: Long,
        sessionToken: AIAudioSessionManager.AudioSessionToken,
        sessionManager: AIAudioSessionManager,
        onFrequency: ((AudioFrequencyData) -> Unit)?
    ) {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(sampleRate * 2 / 4)
        val bufBytes = maxOf(minBuf * 2, CHUNK_BYTES * 8)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(bufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        synchronized(trackLock) {
            if (!isStillValid(myLocalGen, sessionToken, sessionManager)) {
                runCatching { track.release() }
                return
            }
            activeTrack = track
            isPlayingState = true
        }

        try {
            runCatching { track.setVolume(volume) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && kotlin.math.abs(speed - 1.0f) > 0.02f) {
                runCatching {
                    track.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1.0f)
                }
            }
            track.play()

            var offset = 0
            while (offset < pcm.size && coroutineContextIsActive() && isStillValid(myLocalGen, sessionToken, sessionManager)) {
                val len = minOf(CHUNK_BYTES, pcm.size - offset) and 1.inv()
                if (len <= 0) break
                val chunk = pcm.copyOfRange(offset, offset + len)
                if (onFrequency != null) {
                    val freq = AudioUtils.analyzeFrequency(chunk, chunk.size, sampleRate)
                    withContext(Dispatchers.Main) {
                        if (isStillValid(myLocalGen, sessionToken, sessionManager)) {
                            onFrequency(freq)
                        }
                    }
                }
                val written = track.write(chunk, 0, chunk.size)
                if (written < 0) {
                    Log.w(TAG, "AudioTrack write error=$written")
                    break
                }
                offset += len
            }

            // Wait accurately for the remaining hardware buffer to drain before completing
            if (isStillValid(myLocalGen, sessionToken, sessionManager)) {
                val totalFrames = (pcm.size / 2).toLong()
                val estRemainingMs = (((totalFrames - track.playbackHeadPosition.toLong()).coerceAtLeast(0L)) * 1000L /
                    (sampleRate * speed).coerceAtLeast(1f)).toLong().coerceAtMost(4_000L)
                if (estRemainingMs > 0L) {
                    kotlinx.coroutines.delay(estRemainingMs + 60L)
                }
            }
        } finally {
            synchronized(trackLock) {
                if (activeTrack === track) {
                    activeTrack = null
                    isPlayingState = false
                }
            }
            runCatching {
                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    track.pause()
                    track.flush()
                    track.stop()
                }
            }
            runCatching { track.release() }
        }
    }

    private suspend fun coroutineContextIsActive(): Boolean = kotlinx.coroutines.currentCoroutineContext().isActive

    fun isPlaying(): Boolean = isPlayingState

    private fun stopActivePlaybackOnly() {
        localGeneration.incrementAndGet()
        playbackJob?.cancel()
        playbackJob = null
        synchronized(trackLock) {
            isPlayingState = false
            activeTrack?.let { t ->
                runCatching {
                    if (t.state == AudioTrack.STATE_INITIALIZED) {
                        t.pause()
                        t.flush()
                        t.stop()
                    }
                }
                runCatching { t.release() }
            }
            activeTrack = null
        }
    }

    fun stop() {
        stopActivePlaybackOnly()
    }

    fun release() {
        stop()
        engineScope.cancel()
    }
}
