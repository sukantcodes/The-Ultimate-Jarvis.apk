package com.jarvis.assistant.video.voice

import android.content.Context
import android.util.Base64
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.audio.VoskModelManager
import com.jarvis.assistant.study.voice.StudyVoiceCodec
import com.jarvis.assistant.video.engine.AudioTrackProcessor
import com.jarvis.assistant.video.engine.VideoSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Recognizer
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * Extracts word-level timestamps from audio (via offline Vosk recognizer when available)
 * and transcribes spoken script when Sukant provides voice without written text.
 */
object SpeechToTextExtractor {

    data class ExtractionResult(
        val transcript: String,
        val timedWords: List<RecognizedTimedWord>,
        val source: String
    )

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Runs offline Vosk word recognition on 44.1kHz mono PCM16 (resampling to 16kHz in memory).
     * Returns empty result cleanly if Vosk speech model is not loaded yet.
     */
    fun extractVoskWordTimings(pcm44kMono: ByteArray): ExtractionResult {
        val model = VoskModelManager.model ?: return ExtractionResult("", emptyList(), "vosk_unavailable")
        if (pcm44kMono.size < 1600) return ExtractionResult("", emptyList(), "audio_too_short")

        val pcm16k = AudioTrackProcessor.resampleAndMixToMono16(
            src = pcm44kMono,
            srcSampleRate = VideoSpec.AUDIO_SAMPLE_RATE,
            srcChannels = 1,
            dstSampleRate = 16_000
        )

        var rec: Recognizer? = null
        return try {
            rec = Recognizer(model, 16_000.0f)
            runCatching { rec.setWords(true) }

            val words = mutableListOf<RecognizedTimedWord>()
            val transcriptParts = mutableListOf<String>()

            var offset = 0
            val chunkSize = 4096
            while (offset < pcm16k.size) {
                val len = minOf(chunkSize, pcm16k.size - offset)
                val chunk = pcm16k.copyOfRange(offset, offset + len)
                if (rec.acceptWaveForm(chunk, len)) {
                    parseVoskResultJson(rec.result, words, transcriptParts)
                }
                offset += len
            }

            // Flush trailing padding so final word timestamps complete cleanly
            val silence = ByteArray(12_800)
            if (rec.acceptWaveForm(silence, silence.size)) {
                parseVoskResultJson(rec.result, words, transcriptParts)
            }
            parseVoskResultJson(rec.finalResult, words, transcriptParts)

            val fullText = transcriptParts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
            ExtractionResult(fullText, words, "vosk")
        } catch (_: Throwable) {
            ExtractionResult("", emptyList(), "vosk_error")
        } finally {
            runCatching { rec?.close() }
        }
    }

    /**
     * Transcribes spoken audio when Sukant supplies his own voice without a written script.
     * Tries offline Vosk first; if Vosk isn't downloaded or produced no words and network + Gemini key exist,
     * asks Gemini for a strict verbatim transcript.
     */
    fun extractScriptFromVoice(
        context: Context,
        pcm44kMono: ByteArray,
        allowNetworkFallback: Boolean = true
    ): Result<ExtractionResult> {
        val vosk = extractVoskWordTimings(pcm44kMono)
        if (vosk.transcript.isNotBlank()) {
            return Result.success(vosk)
        }

        if (!allowNetworkFallback) {
            return Result.failure(
                IllegalStateException(
                    "No script was provided and the offline speech model is unavailable. " +
                        "Please type your script or connect to the internet once to transcribe your voice."
                )
            )
        }

        val apiKey = runCatching {
            (context.applicationContext as? JarvisApp)?.preferences?.apiKey?.trim().orEmpty()
        }.getOrDefault("")
        if (apiKey.isBlank()) {
            return Result.failure(
                IllegalStateException(
                    "No script was provided, offline voice recognition isn't ready yet, and no Gemini API key is saved to transcribe the recording."
                )
            )
        }

        return transcribeViaGemini(apiKey, pcm44kMono)
    }

    /** Pure-JVM parser for Vosk JSON (`{"result":[{"word":..., "start":..., "end":...}], "text":...}`). */
    internal fun parseVoskResultJson(
        jsonStr: String?,
        outWords: MutableList<RecognizedTimedWord>,
        outTexts: MutableList<String>
    ) {
        if (jsonStr.isNullOrBlank()) return
        val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return
        val text = obj.optString("text").trim()
        if (text.isNotEmpty()) outTexts.add(text)
        val arr = obj.optJSONArray("result") ?: return
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val word = item.optString("word").trim()
            if (word.isEmpty()) continue
            val startMs = (item.optDouble("start", 0.0) * 1000.0).roundToLong().coerceAtLeast(0L)
            val endMs = (item.optDouble("end", 0.0) * 1000.0).roundToLong().coerceAtLeast(startMs + 40L)
            outWords.add(RecognizedTimedWord(word, startMs, endMs))
        }
    }

    internal fun transcribeViaGemini(
        apiKey: String,
        pcm44kMono: ByteArray,
        baseUrl: String = "https://generativelanguage.googleapis.com"
    ): Result<ExtractionResult> {
        return runCatching {
            // Downsample to 16kHz WAV to keep payload compact & fast
            val pcm16k = AudioTrackProcessor.resampleAndMixToMono16(
                src = pcm44kMono,
                srcSampleRate = VideoSpec.AUDIO_SAMPLE_RATE,
                srcChannels = 1,
                dstSampleRate = 16_000
            )
            val wavBytes = StudyVoiceCodec.pcm16ToWav(pcm16k, 16_000, 1)
            val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)

            val payload = JSONObject().put(
                "contents",
                JSONArray().put(
                    JSONObject().put("role", "user").put(
                        "parts",
                        JSONArray()
                            .put(
                                JSONObject().put(
                                    "text",
                                    "Transcribe this voice recording verbatim word for word in its original language (English, Hindi, or Hinglish). Return ONLY the spoken words, no quotes or commentary."
                                )
                            )
                            .put(
                                JSONObject().put(
                                    "inline_data",
                                    JSONObject().put("mime_type", "audio/wav").put("data", b64)
                                )
                            )
                    )
                )
            ).put("generationConfig", JSONObject().put("temperature", 0.0))

            val req = Request.Builder()
                .url("$baseUrl/v1beta/models/gemini-2.5-flash:generateContent")
                .header("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            httpClient.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val errMsg = runCatching { JSONObject(raw).optJSONObject("error")?.optString("message") }
                        .getOrNull().orEmpty()
                    error("Gemini transcription failed (HTTP ${res.code})${if (errMsg.isNotBlank()) ": $errMsg" else ""}")
                }
                val root = JSONObject(raw)
                val parts = root.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                val text = buildString {
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            append(parts.optJSONObject(i)?.optString("text").orEmpty())
                        }
                    }
                }.trim()
                check(text.isNotBlank()) { "Speech transcription returned empty text." }
                ExtractionResult(text, emptyList(), "gemini_stt")
            }
        }
    }
}
