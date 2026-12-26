package com.jarvis.assistant.video.voice

import android.content.Context
import android.util.Base64
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.audio.VoskModelManager
import com.jarvis.assistant.security.AiEngineStore
import com.jarvis.assistant.study.voice.StudyVoiceCodec
import com.jarvis.assistant.video.engine.AudioTrackProcessor
import com.jarvis.assistant.video.engine.VideoSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Recognizer
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * Hindi / Hinglish-first speech transcription & word-timestamp extractor.
 *
 * BUG 1 FIX:
 * - Never lets the offline English-only Vosk model corrupt Hindi/Hinglish voice into garbage English.
 * - Voice-only priority when online:
 *   1. Sarvam AI codemix (`mode=codemix`, `language_code=hi-IN`) if an encrypted Sarvam key is configured.
 *   2. Groq Whisper (`whisper-large-v3-turbo`, `language=hi`, `verbose_json` word timestamps) via existing [AiEngineStore.groqKey].
 *   3. Gemini (`GeminiModels.DEFAULT_FLASH_MODEL`) with strict verbatim **Roman Hinglish** transcription prompt.
 * - Offline fallback: uses Vosk ONLY when explicitly allowed offline and no cloud STT key succeeds;
 *   tags source cleanly as `vosk_en_offline` so callers disclose honestly if Hindi voice is likely.
 * - Script + voice mode: uses ONLY word timestamps (from Groq Whisper `language=hi` when online,
 *   or acoustic energy-valley forced alignment via [WordForcedAligner]). Never feeds English Vosk
 *   bogus anchors into Hindi/Hinglish scripts.
 */
object SpeechToTextExtractor {

    data class ExtractionResult(
        val transcript: String,
        val timedWords: List<RecognizedTimedWord>,
        val source: String
    )

    private const val SARVAM_PREFS = "jarvis_video_stt_secure"
    private const val SARVAM_KEY_FIELD = "sarvam_api_key"
    private const val GROQ_TRANSCRIBE_URL = "https://api.groq.com/openai/v1/audio/transcriptions"
    private const val SARVAM_TRANSCRIBE_URL = "https://api.sarvam.ai/speech-to-text"

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /** Optional key reader for Sarvam AI codemix (no keys are ever hardcoded in repo or logs). */
    fun readSarvamKey(context: Context): String = runCatching {
        context.applicationContext
            .getSharedPreferences(SARVAM_PREFS, Context.MODE_PRIVATE)
            .getString(SARVAM_KEY_FIELD, "")
            ?.trim()
            .orEmpty()
    }.getOrDefault("")

    fun readGroqKey(context: Context): String = runCatching {
        AiEngineStore(context.applicationContext).groqKey().trim()
    }.getOrDefault("")

    fun readGeminiKey(context: Context): String = runCatching {
        (context.applicationContext as? JarvisApp)?.preferences?.apiKey?.trim().orEmpty()
    }.getOrDefault("")

    /**
     * Extracts ONLY word timestamps for forced alignment against an already-written [exactScript].
     * Uses Groq Whisper (`language=hi`, word timestamps) when online & configured.
     * Refuses to pollute Hindi/Hinglish scripts with English-only Vosk anchors.
     */
    fun extractAlignmentTimestamps(
        context: Context,
        pcm44kMono: ByteArray,
        exactScript: String,
        allowNetwork: Boolean = true,
        languageHint: String = "auto"
    ): ExtractionResult {
        val prefersHindi = HinglishScriptHelper.prefersHindiStt(languageHint, exactScript)
        if (allowNetwork) {
            val groqKey = readGroqKey(context)
            if (groqKey.isNotBlank()) {
                val lang = if (prefersHindi) "hi" else "en"
                val groqRes = transcribeViaGroqWhisper(groqKey, pcm44kMono, language = lang, requireRomanHinglish = false)
                    .getOrNull()
                if (groqRes != null && groqRes.timedWords.isNotEmpty()) {
                    return groqRes
                }
            }
        }
        // Only consult offline English Vosk when the script is clearly pure English (never Hindi/Hinglish).
        if (!prefersHindi && !HinglishScriptHelper.looksLikeHindiOrHinglish(exactScript)) {
            return extractVoskWordTimings(pcm44kMono)
        }
        return ExtractionResult("", emptyList(), "acoustic_alignment_only")
    }

    /**
     * Runs offline Vosk word recognition on 44.1kHz mono PCM16 (resampling to 16kHz in memory).
     * Note: the bundled Vosk model is English-only, so this must NOT be treated as Hindi/Hinglish STT.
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

            val silence = ByteArray(12_800)
            if (rec.acceptWaveForm(silence, silence.size)) {
                parseVoskResultJson(rec.result, words, transcriptParts)
            }
            parseVoskResultJson(rec.finalResult, words, transcriptParts)

            val fullText = transcriptParts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
            ExtractionResult(fullText, words, "vosk_en_offline")
        } catch (_: Throwable) {
            ExtractionResult("", emptyList(), "vosk_error")
        } finally {
            runCatching { rec?.close() }
        }
    }

    /**
     * Transcribes spoken audio when Sukant supplies voice WITHOUT a written script.
     * Always prefers Hindi/Hinglish cloud STT (Sarvam codemix -> Groq Whisper `language=hi` -> Gemini Roman Hinglish)
     * so Hindi speech NEVER turns into garbage English captions.
     */
    fun extractScriptFromVoice(
        context: Context,
        pcm44kMono: ByteArray,
        allowNetworkFallback: Boolean = true,
        languageHint: String = "auto"
    ): Result<ExtractionResult> {
        val prefersHindi = HinglishScriptHelper.prefersHindiStt(languageHint, null)
        val errors = mutableListOf<String>()

        if (allowNetworkFallback) {
            val sarvamKey = readSarvamKey(context)
            if (sarvamKey.isNotBlank()) {
                val sarvamRes = transcribeViaSarvamCodemix(sarvamKey, pcm44kMono)
                if (sarvamRes.isSuccess) {
                    val out = sarvamRes.getOrThrow()
                    if (out.transcript.isNotBlank()) return Result.success(out)
                } else {
                    errors += sarvamRes.exceptionOrNull()?.message ?: "Sarvam STT failed"
                }
            }

            val groqKey = readGroqKey(context)
            val geminiKey = readGeminiKey(context)
            var groqTimestamps: List<RecognizedTimedWord> = emptyList()

            if (groqKey.isNotBlank()) {
                val groqRes = transcribeViaGroqWhisper(
                    apiKey = groqKey,
                    pcm44kMono = pcm44kMono,
                    language = if (prefersHindi) "hi" else "en",
                    requireRomanHinglish = prefersHindi
                )
                if (groqRes.isSuccess) {
                    val out = groqRes.getOrThrow()
                    groqTimestamps = out.timedWords
                    // If Hindi/Hinglish came back cleanly in Roman script, return directly with Groq word timestamps.
                    if (out.transcript.isNotBlank() && (!prefersHindi || !HinglishScriptHelper.containsDevanagari(out.transcript))) {
                        return Result.success(out)
                    }
                    // If Groq returned Devanagari, ask Gemini to romanize strictly verbatim (keeping Groq timestamps!).
                    if (out.transcript.isNotBlank() && geminiKey.isNotBlank()) {
                        val roman = romanizeVerbatimViaGemini(geminiKey, out.transcript).getOrNull()
                        if (!roman.isNullOrBlank()) {
                            return Result.success(
                                ExtractionResult(roman, groqTimestamps, "groq_hi_gemini_roman")
                            )
                        }
                    }
                    // Clean pure-JVM Devanagari -> Roman Hinglish fallback (still preserving Groq timestamps!)
                    if (out.transcript.isNotBlank()) {
                        return Result.success(
                            ExtractionResult(
                                HinglishScriptHelper.toRomanHinglishIfDevanagari(out.transcript),
                                groqTimestamps,
                                "groq_hi_romanized"
                            )
                        )
                    }
                } else {
                    errors += groqRes.exceptionOrNull()?.message ?: "Groq Whisper failed"
                }
            }

            if (geminiKey.isNotBlank()) {
                val gemRes = transcribeViaGemini(geminiKey, pcm44kMono, forceRomanHinglish = prefersHindi)
                if (gemRes.isSuccess) {
                    val out = gemRes.getOrThrow()
                    val text = if (prefersHindi) HinglishScriptHelper.toRomanHinglishIfDevanagari(out.transcript) else out.transcript
                    return Result.success(out.copy(transcript = text, timedWords = groqTimestamps))
                } else {
                    errors += gemRes.exceptionOrNull()?.message ?: "Gemini STT failed"
                }
            }
        }

        // Offline last-resort: Vosk is English-only, so only allow it when offline or strictly English.
        if (!allowNetworkFallback && !prefersHindi) {
            val vosk = extractVoskWordTimings(pcm44kMono)
            if (vosk.transcript.isNotBlank()) return Result.success(vosk)
        }

        if (!allowNetworkFallback) {
            return Result.failure(
                IllegalStateException(
                    "No script was provided and you are offline. Offline Vosk is English-only and cannot " +
                        "transcribe Hindi/Hinglish accurately — please paste your exact script or connect once."
                )
            )
        }

        val detail = if (errors.isNotEmpty()) " (${errors.joinToString("; ").take(180)})" else ""
        return Result.failure(
            IllegalStateException(
                "Could not transcribe Hindi/Hinglish voice automatically — configure a Groq Whisper or Gemini API key " +
                    "in Settings (or paste your exact script alongside the voice)$detail."
            )
        )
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

    /** Pure-JVM parser for Groq Whisper `verbose_json` responses with word-level timestamps. */
    internal fun parseGroqVerboseJson(jsonStr: String?): ExtractionResult? {
        if (jsonStr.isNullOrBlank()) return null
        val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return null
        val rawText = obj.optString("text").trim()
        val words = mutableListOf<RecognizedTimedWord>()
        val arr = obj.optJSONArray("words")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val w = item.optString("word").trim()
                if (w.isEmpty()) continue
                val startMs = (item.optDouble("start", 0.0) * 1000.0).roundToLong().coerceAtLeast(0L)
                val endMs = (item.optDouble("end", 0.0) * 1000.0).roundToLong().coerceAtLeast(startMs + 40L)
                words += RecognizedTimedWord(w, startMs, endMs)
            }
        }
        val text = rawText.ifBlank { words.joinToString(" ") { it.word } }.trim()
        if (text.isBlank()) return null
        return ExtractionResult(text, words, "groq_whisper_hi")
    }

    internal fun transcribeViaGroqWhisper(
        apiKey: String,
        pcm44kMono: ByteArray,
        language: String = "hi",
        requireRomanHinglish: Boolean = true,
        url: String = GROQ_TRANSCRIBE_URL
    ): Result<ExtractionResult> {
        return runCatching {
            val wavBytes = encodeCompactWav16k(pcm44kMono)
            val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", "whisper-large-v3-turbo")
                .addFormDataPart("language", language)
                .addFormDataPart("response_format", "verbose_json")
                .addFormDataPart("timestamp_granularities[]", "word")
                .addFormDataPart("temperature", "0")
                .addFormDataPart("file", "voice.wav", wavBytes.toRequestBody("audio/wav".toMediaType()))
            if (requireRomanHinglish && language == "hi") {
                builder.addFormDataPart(
                    "prompt",
                    "Hinglish Roman script mein likho, English words English mein rakho: Aaj hum baat karenge focus aur consistency ki."
                )
            }
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $apiKey")
                .post(builder.build())
                .build()

            httpClient.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    error("Groq Whisper HTTP ${res.code}")
                }
                parseGroqVerboseJson(raw) ?: error("Groq Whisper returned empty transcript.")
            }
        }
    }

    internal fun transcribeViaSarvamCodemix(
        apiKey: String,
        pcm44kMono: ByteArray,
        url: String = SARVAM_TRANSCRIBE_URL
    ): Result<ExtractionResult> {
        return runCatching {
            val wavBytes = encodeCompactWav16k(pcm44kMono)
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", "saaras:v3")
                .addFormDataPart("mode", "codemix")
                .addFormDataPart("language_code", "hi-IN")
                .addFormDataPart("file", "voice.wav", wavBytes.toRequestBody("audio/wav".toMediaType()))
                .build()
            val req = Request.Builder()
                .url(url)
                .header("api-subscription-key", apiKey)
                .post(body)
                .build()

            httpClient.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    error("Sarvam STT HTTP ${res.code}")
                }
                val transcript = runCatching { JSONObject(raw).optString("transcript").trim() }.getOrDefault("")
                check(transcript.isNotBlank()) { "Sarvam STT returned empty transcript." }
                ExtractionResult(
                    transcript = HinglishScriptHelper.toRomanHinglishIfDevanagari(transcript),
                    timedWords = emptyList(),
                    source = "sarvam_codemix"
                )
            }
        }
    }

    internal fun transcribeViaGemini(
        apiKey: String,
        pcm44kMono: ByteArray,
        forceRomanHinglish: Boolean = true,
        baseUrl: String = "https://generativelanguage.googleapis.com"
    ): Result<ExtractionResult> {
        return runCatching {
            val wavBytes = encodeCompactWav16k(pcm44kMono)
            val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
            val instruction = if (forceRomanHinglish) {
                "Listen carefully to this Hindi/Hinglish/English recording. Transcribe EVERY spoken word verbatim " +
                    "in clean Roman Hinglish (Latin letters only — e.g. 'Agar aaj tum haar rahe ho toh rukna mat'). " +
                    "Keep English words in normal English spelling. NEVER translate Hindi to English and NEVER output Devanagari. " +
                    "Return ONLY the spoken words, no quotes or commentary."
            } else {
                "Transcribe this voice recording verbatim word for word. Return ONLY the spoken words, no quotes or commentary."
            }

            val primaryModel = com.jarvis.assistant.study.ai.GeminiModels.DEFAULT_FLASH_MODEL
            val fallbackModel = com.jarvis.assistant.study.ai.GeminiModels.FALLBACK_FLASH_MODEL
            fun buildReq(model: String): Request {
                val cfg = JSONObject()
                if (!com.jarvis.assistant.study.ai.GeminiModels.usesDeprecatedSamplingParams(model)) {
                    cfg.put("temperature", 0.0)
                }
                val payload = JSONObject().put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put("role", "user").put(
                            "parts",
                            JSONArray()
                                .put(JSONObject().put("text", instruction))
                                .put(
                                    JSONObject().put(
                                        "inline_data",
                                        JSONObject().put("mime_type", "audio/wav").put("data", b64)
                                    )
                                )
                        )
                    )
                )
                if (cfg.length() > 0) payload.put("generationConfig", cfg)
                return Request.Builder()
                    .url(com.jarvis.assistant.study.ai.GeminiModels.generateContentUrl(baseUrl, model))
                    .header("x-goog-api-key", apiKey)
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }

            var res = httpClient.newCall(buildReq(primaryModel)).execute()
            if (res.code == 404 && primaryModel != fallbackModel) {
                res.close()
                res = httpClient.newCall(buildReq(fallbackModel)).execute()
            }
            res.use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errMsg = runCatching { JSONObject(raw).optJSONObject("error")?.optString("message") }
                        .getOrNull().orEmpty()
                    error("Gemini transcription failed (HTTP ${response.code})${if (errMsg.isNotBlank()) ": $errMsg" else ""}")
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
                ExtractionResult(text, emptyList(), "gemini_stt_hinglish")
            }
        }
    }

    private fun romanizeVerbatimViaGemini(
        apiKey: String,
        devanagariText: String,
        baseUrl: String = "https://generativelanguage.googleapis.com"
    ): Result<String> = runCatching {
        val primaryModel = com.jarvis.assistant.study.ai.GeminiModels.DEFAULT_FLASH_MODEL
        val fallbackModel = com.jarvis.assistant.study.ai.GeminiModels.FALLBACK_FLASH_MODEL
        fun buildReq(model: String): Request {
            val cfg = JSONObject()
            if (!com.jarvis.assistant.study.ai.GeminiModels.usesDeprecatedSamplingParams(model)) {
                cfg.put("temperature", 0.0)
            }
            val payload = JSONObject().put(
                "contents",
                JSONArray().put(
                    JSONObject().put("role", "user").put(
                        "parts",
                        JSONArray().put(
                            JSONObject().put(
                                "text",
                                "Transliterate the exact words below from Devanagari into natural Roman Hinglish (same word count and order, NO translation, NO commentary, NO quotes):\n$devanagariText"
                            )
                        )
                    )
                )
            )
            if (cfg.length() > 0) payload.put("generationConfig", cfg)
            return Request.Builder()
                .url(com.jarvis.assistant.study.ai.GeminiModels.generateContentUrl(baseUrl, model))
                .header("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
        }

        var res = httpClient.newCall(buildReq(primaryModel)).execute()
        if (res.code == 404 && primaryModel != fallbackModel) {
            res.close()
            res = httpClient.newCall(buildReq(fallbackModel)).execute()
        }
        res.use { response ->
            if (!response.isSuccessful) error("Romanize HTTP ${response.code}")
            val root = JSONObject(response.body?.string().orEmpty())
            val parts = root.optJSONArray("candidates")?.optJSONObject(0)
                ?.optJSONObject("content")?.optJSONArray("parts")
            val text = buildString {
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        append(parts.optJSONObject(i)?.optString("text").orEmpty())
                    }
                }
            }.trim()
            check(text.isNotBlank()) { "Empty romanization." }
            text
        }
    }

    private fun encodeCompactWav16k(pcm44kMono: ByteArray): ByteArray {
        val pcm16k = AudioTrackProcessor.resampleAndMixToMono16(
            src = pcm44kMono,
            srcSampleRate = VideoSpec.AUDIO_SAMPLE_RATE,
            srcChannels = 1,
            dstSampleRate = 16_000
        )
        return StudyVoiceCodec.pcm16ToWav(pcm16k, 16_000, 1)
    }
}
