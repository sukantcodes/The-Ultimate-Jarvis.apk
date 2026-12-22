package com.jarvis.assistant.video.voice

import android.content.Context
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIVoiceManager
import com.jarvis.assistant.study.voice.StudyVoiceCodec
import com.jarvis.assistant.video.engine.AudioTrackProcessor
import com.jarvis.assistant.video.engine.VideoSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Generates video voice narration via Gemini Cloud TTS using the user's encrypted Gemini key
 * ([AppPreferences.apiKey]). Supports sentence-chunked synthesis for 1min+ scripts while never
 * rewriting the caption script and never exposing API keys in logs or chat output.
 */
class GeminiVideoTtsClient(
    private val context: Context? = null,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val httpClient: OkHttpClient = defaultHttpClient()
) {
    data class SynthesisOutput(
        val pcm44kMono: ByteArray,
        val sampleRate: Int,
        val durationMs: Long,
        val modelUsed: String,
        val voiceUsed: String
    )

    sealed interface Result {
        data class Success(val output: SynthesisOutput) : Result
        data class Failure(val reason: String) : Result
    }

    private val gson = Gson()

    fun synthesize(
        script: String,
        apiKey: String,
        voiceName: String = resolveDefaultVoiceName()
    ): Result {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return Result.Failure("Gemini API key is missing in encrypted storage (Settings > API Key & Model).")
        }
        val cleanScript = script.trim()
        if (cleanScript.isEmpty()) {
            return Result.Failure("Script is empty.")
        }

        val candidates = discoverModelCandidates(cleanKey)
        val chunks = splitIntoSpeechChunks(cleanScript, MAX_CHARS_PER_CHUNK)
        var lastError = "Gemini TTS returned no audio."

        for (modelId in candidates) {
            val combinedPcm44k = ByteArrayOutputStream()
            var chunkFailed = false
            for ((idx, chunk) in chunks.withIndex()) {
                val res = requestChunkPcm(cleanKey, modelId, voiceName, chunk)
                if (res == null) {
                    lastError = lastRequestError ?: "Gemini TTS failed on model $modelId."
                    chunkFailed = true
                    break
                }
                val mono44k = AudioTrackProcessor.resampleAndMixToMono16(
                    src = res.first,
                    srcSampleRate = res.second,
                    srcChannels = 1,
                    dstSampleRate = VideoSpec.AUDIO_SAMPLE_RATE
                )
                if (mono44k.isEmpty()) {
                    lastError = "Gemini TTS returned empty audio samples."
                    chunkFailed = true
                    break
                }
                combinedPcm44k.write(mono44k)
                // Add crisp 160ms natural pause between synthesized sentence chunks
                if (idx < chunks.lastIndex) {
                    val pauseBytes = ((VideoSpec.AUDIO_SAMPLE_RATE * 160L) / 1000L).toInt() * 2
                    combinedPcm44k.write(ByteArray(pauseBytes))
                }
            }

            if (!chunkFailed && combinedPcm44k.size() >= 2) {
                val finalPcm = combinedPcm44k.toByteArray()
                val durMs = AudioTrackProcessor.pcmDurationMs(finalPcm.size, VideoSpec.AUDIO_SAMPLE_RATE)
                if (durMs > 0L) {
                    return Result.Success(
                        SynthesisOutput(
                            pcm44kMono = finalPcm,
                            sampleRate = VideoSpec.AUDIO_SAMPLE_RATE,
                            durationMs = durMs,
                            modelUsed = modelId,
                            voiceUsed = voiceName
                        )
                    )
                }
            }
        }

        return Result.Failure(lastError)
    }

    @Volatile
    private var lastRequestError: String? = null

    private fun resolveDefaultVoiceName(): String {
        val ctx = context ?: return DEFAULT_VOICE_NAME
        return runCatching {
            val activeId = AIIdentityManager.currentId(ctx)
            val profile = AIVoiceManager.resolveSpeakerProfile(ctx, activeId)
            profile.cloudVoiceIdentifier.trim().ifBlank { DEFAULT_VOICE_NAME }
        }.getOrDefault(DEFAULT_VOICE_NAME)
    }

    private fun discoverModelCandidates(apiKey: String): List<String> {
        val out = LinkedHashSet<String>()
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1beta/models?pageSize=200")
                .header("x-goog-api-key", apiKey)
                .build()
            httpClient.newCall(req).execute().use { res ->
                if (res.isSuccessful) {
                    val arr = gson.fromJson(res.body?.string().orEmpty(), JsonObject::class.java)
                        ?.getAsJsonArray("models")
                    val entries = arr?.mapNotNull { el ->
                        val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                        StudyVoiceCodec.ModelEntry(
                            o.get("name")?.asString.orEmpty(),
                            o.getAsJsonArray("supportedGenerationMethods")?.map { it.asString }.orEmpty()
                        )
                    }.orEmpty()
                    StudyVoiceCodec.pickTtsModel(entries)?.let { out.add(it) }
                }
            }
        }
        out.add("gemini-3.8-flash-tts")
        out.add("gemini-2.5-flash-preview-tts")
        out.add("gemini-3.8-flash-lite-tts")
        return out.toList()
    }

    private fun requestChunkPcm(
        apiKey: String,
        modelId: String,
        voiceName: String,
        text: String
    ): Pair<ByteArray, Int>? {
        val payload = JsonObject().apply {
            add("contents", JsonArray().apply {
                add(JsonObject().apply {
                    add("parts", JsonArray().apply {
                        add(JsonObject().apply { addProperty("text", text) })
                    })
                })
            })
            add("generationConfig", JsonObject().apply {
                add("responseModalities", JsonArray().apply { add("AUDIO") })
                add("speechConfig", JsonObject().apply {
                    add("voiceConfig", JsonObject().apply {
                        add("prebuiltVoiceConfig", JsonObject().apply {
                            addProperty("voiceName", voiceName)
                        })
                    })
                })
            })
        }

        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/v1beta/models/$modelId:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return try {
            httpClient.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val errMsg = runCatching {
                        gson.fromJson(body, JsonObject::class.java)
                            ?.getAsJsonObject("error")?.get("message")?.asString
                    }.getOrNull()
                    lastRequestError = "Gemini TTS ($modelId) HTTP ${res.code}" +
                        if (!errMsg.isNullOrBlank()) ": ${errMsg.take(100)}" else ""
                    return null
                }
                val root = gson.fromJson(body, JsonObject::class.java)
                val parts = root?.getAsJsonArray("candidates")?.firstOrNull()?.asJsonObject
                    ?.getAsJsonObject("content")?.getAsJsonArray("parts")
                if (parts != null) {
                    for (p in parts) {
                        val inline = p.asJsonObject.getAsJsonObject("inlineData") ?: continue
                        val b64 = inline.get("data")?.asString ?: continue
                        if (b64.isBlank()) continue
                        val mime = inline.get("mimeType")?.asString.orEmpty()
                        val raw = Base64.decode(b64, Base64.DEFAULT)
                        return unwrapWavOrPcm(raw, mime)
                    }
                }
                lastRequestError = "Gemini TTS ($modelId) returned no audio payload."
                null
            }
        } catch (t: Throwable) {
            lastRequestError = "Gemini TTS network error: ${t.javaClass.simpleName}"
            null
        }
    }

    private fun unwrapWavOrPcm(raw: ByteArray, mimeType: String): Pair<ByteArray, Int>? {
        if (raw.size < 4) return null
        val isRiff = raw.size > 44 &&
            raw[0] == 'R'.code.toByte() && raw[1] == 'I'.code.toByte() &&
            raw[2] == 'F'.code.toByte() && raw[3] == 'F'.code.toByte()
        if (isRiff) {
            val parsed = runCatching { AudioTrackProcessor.parseWavBytes(raw) }.getOrNull()
            if (parsed != null) return parsed.pcm16Mono to parsed.sampleRate
        }
        val sr = StudyVoiceCodec.sampleRate(mimeType)
        val evenLen = raw.size and 1.inv()
        if (evenLen < 2) return null
        return (if (evenLen == raw.size) raw else raw.copyOf(evenLen)) to sr
    }

    companion object {
        private const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"
        private const val DEFAULT_VOICE_NAME = "Charon"
        private const val MAX_CHARS_PER_CHUNK = 480
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun readEncryptedGeminiKey(context: Context): String =
            runCatching {
                (context.applicationContext as? JarvisApp)?.preferences?.apiKey?.trim().orEmpty()
            }.getOrDefault("")

        internal fun splitIntoSpeechChunks(text: String, maxChars: Int = MAX_CHARS_PER_CHUNK): List<String> {
            val clean = text.trim().replace(Regex("\\s+"), " ")
            if (clean.length <= maxChars) return listOf(clean)

            val sentences = clean.split(Regex("(?<=[.!?।۔。])\\s+"))
            val out = mutableListOf<String>()
            val cur = StringBuilder()

            for (sentence in sentences) {
                if (sentence.length > maxChars) {
                    if (cur.isNotEmpty()) {
                        out.add(cur.toString().trim())
                        cur.setLength(0)
                    }
                    // Split overly long unpunctuated segment on word boundaries
                    val words = sentence.split(' ')
                    val wordBuf = StringBuilder()
                    for (w in words) {
                        if (wordBuf.isNotEmpty() && wordBuf.length + 1 + w.length > maxChars) {
                            out.add(wordBuf.toString().trim())
                            wordBuf.setLength(0)
                        }
                        if (wordBuf.isNotEmpty()) wordBuf.append(' ')
                        wordBuf.append(w)
                    }
                    if (wordBuf.isNotEmpty()) out.add(wordBuf.toString().trim())
                    continue
                }
                if (cur.isNotEmpty() && cur.length + 1 + sentence.length > maxChars) {
                    out.add(cur.toString().trim())
                    cur.setLength(0)
                }
                if (cur.isNotEmpty()) cur.append(' ')
                cur.append(sentence)
            }
            if (cur.isNotEmpty()) out.add(cur.toString().trim())
            return out.filter { it.isNotBlank() }
        }

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }
}
