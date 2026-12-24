package com.jarvis.assistant.video.voice

import android.content.Context
import com.jarvis.assistant.video.components.TimedWord
import com.jarvis.assistant.video.engine.AudioInputSource
import com.jarvis.assistant.video.engine.VideoSpec

/**
 * Enforces the immutable VOICE RULE for typography videos:
 *
 * 1. User supplies own voice file/recording -> ALWAYS uses Sukant's voice.
 *    - If device TTS was also requested -> Sukant's voice wins, chat notice: `"Using your voice."`
 *    - If voice file is broken/empty/silent -> NEVER create video; explain and ask for a new recording.
 *    - If voice given with no script -> extract script via STT and preserve it verbatim for captions.
 * 2. No voice given + explicit "device TTS" requested -> uses Android `TextToSpeech.synthesizeToFile`.
 * 3. No voice given (default) -> uses Gemini TTS via encrypted key.
 *    - If Gemini key missing, offline, or Gemini fails -> falls back honestly to Device TTS with explicit notice.
 */
class VideoVoiceRouter(
    private val context: Context,
    private val geminiTts: GeminiVideoTtsClient = GeminiVideoTtsClient(context),
    private val deviceTts: DeviceTtsSynthesizer = DeviceTtsSynthesizer(context),
    private val keyProvider: () -> String = { GeminiVideoTtsClient.readEncryptedGeminiKey(context) },
    private val networkAvailable: () -> Boolean = { true },
    private val sttExtractor: (ByteArray, Boolean) -> Result<SpeechToTextExtractor.ExtractionResult> = { pcm, allowNet ->
        SpeechToTextExtractor.extractScriptFromVoice(context, pcm, allowNet)
    },
    private val voskAlignerHelper: (ByteArray) -> SpeechToTextExtractor.ExtractionResult = { pcm ->
        SpeechToTextExtractor.extractAlignmentTimestamps(context, pcm, exactScript = "", allowNetwork = networkAvailable())
    },
    private val scriptAlignerHelper: ((ByteArray, String) -> SpeechToTextExtractor.ExtractionResult)? = null
) {
    enum class VoiceSource {
        USER_VOICE,
        GEMINI_TTS,
        DEVICE_TTS
    }

    data class VoiceRequest(
        val script: String?,
        val userVoicePath: String? = null,
        val explicitDeviceTts: Boolean = false,
        val languageHint: String = "auto"
    )

    sealed interface Resolution {
        data class Ready(
            val exactScript: String,
            val timedWords: List<TimedWord>,
            val audioSource: AudioInputSource.Pcm16,
            val durationMs: Long,
            val voiceSource: VoiceSource,
            val noticeInChat: String? = null
        ) : Resolution

        data class Error(val userMessage: String) : Resolution
    }

    fun resolve(request: VoiceRequest): Resolution {
        val hasUserVoice = !request.userVoicePath.isNullOrBlank()

        if (hasUserVoice) {
            return resolveUserVoice(
                voicePath = request.userVoicePath!!.trim(),
                rawScript = request.script,
                explicitDeviceTts = request.explicitDeviceTts
            )
        }

        val cleanScript = request.script?.trim().orEmpty()
        if (cleanScript.isEmpty()) {
            return Resolution.Error("Please provide a script or attach a voice recording to create the video.")
        }
        if (cleanScript.length > HinglishScriptHelper.MAX_SCRIPT_CHARS) {
            return Resolution.Error(
                "Script is ${cleanScript.length} characters (max ${HinglishScriptHelper.MAX_SCRIPT_CHARS}). Split it into shorter parts and send again."
            )
        }

        if (request.explicitDeviceTts) {
            return synthesizeWithDeviceTts(cleanScript, request.languageHint, fallbackNotice = null)
        }

        // Default route: Gemini TTS using encrypted key
        val apiKey = keyProvider().trim()
        if (apiKey.isEmpty()) {
            return synthesizeWithDeviceTts(
                script = cleanScript,
                languageHint = request.languageHint,
                fallbackNotice = "Gemini API key is not configured in encrypted settings; using device TTS instead."
            )
        }

        if (!networkAvailable()) {
            return synthesizeWithDeviceTts(
                script = cleanScript,
                languageHint = request.languageHint,
                fallbackNotice = "Device is offline so Gemini voice cannot be reached; using device TTS instead."
            )
        }

        return when (val geminiRes = geminiTts.synthesize(cleanScript, apiKey)) {
            is GeminiVideoTtsClient.Result.Success -> {
                val out = geminiRes.output
                // Gemini TTS is clean synthesized speech — align exact script directly with acoustic energy valleys
                // (never let English Vosk corrupt Hindi/Hinglish word anchors).
                val anchorWords = if (HinglishScriptHelper.looksLikeHindiOrHinglish(cleanScript)) {
                    emptyList()
                } else {
                    runCatching { voskAlignerHelper(out.pcm44kMono).timedWords }.getOrDefault(emptyList())
                }
                val aligned = WordForcedAligner.align(
                    script = cleanScript,
                    pcm16Mono = out.pcm44kMono,
                    sampleRate = VideoSpec.AUDIO_SAMPLE_RATE,
                    durationMs = out.durationMs,
                    recognizedWords = anchorWords
                )
                Resolution.Ready(
                    exactScript = cleanScript,
                    timedWords = aligned,
                    audioSource = AudioInputSource.Pcm16(out.pcm44kMono, VideoSpec.AUDIO_SAMPLE_RATE, 1),
                    durationMs = out.durationMs,
                    voiceSource = VoiceSource.GEMINI_TTS,
                    noticeInChat = null
                )
            }
            is GeminiVideoTtsClient.Result.Failure -> {
                synthesizeWithDeviceTts(
                    script = cleanScript,
                    languageHint = request.languageHint,
                    fallbackNotice = "Gemini TTS failed (${geminiRes.reason}); falling back to device TTS."
                )
            }
        }
    }

    private fun resolveUserVoice(
        voicePath: String,
        rawScript: String?,
        explicitDeviceTts: Boolean
    ): Resolution {
        val valid = when (val v = VoiceAudioValidator.validateAudioFile(voicePath)) {
            is VoiceAudioValidator.ValidationResult.Valid -> v
            is VoiceAudioValidator.ValidationResult.Invalid -> {
                // Broken/empty voice file: never fall back or create broken video.
                return Resolution.Error(v.userMessage)
            }
        }

        val notice = if (explicitDeviceTts) "Using your voice." else null
        val suppliedScript = rawScript?.trim().orEmpty()

        if (suppliedScript.length > HinglishScriptHelper.MAX_SCRIPT_CHARS) {
            return Resolution.Error(
                "Script is ${suppliedScript.length} characters (max ${HinglishScriptHelper.MAX_SCRIPT_CHARS}). Split it into shorter parts and send again."
            )
        }
        val exactScript: String
        val recognizedWords: List<RecognizedTimedWord>
        if (suppliedScript.isEmpty()) {
            val stt = sttExtractor(valid.pcm44kMono, networkAvailable())
            val extracted = stt.getOrElse { err ->
                return Resolution.Error(
                    err.message ?: "Voice recording has no accompanying script and could not be transcribed."
                )
            }
            exactScript = extracted.transcript.trim()
            if (exactScript.isEmpty()) {
                return Resolution.Error("Speech-to-text returned empty captions from your voice recording. Please add a written script.")
            }
            recognizedWords = extracted.timedWords
        } else {
            exactScript = suppliedScript
            recognizedWords = runCatching {
                val helper = scriptAlignerHelper
                if (helper != null) helper(valid.pcm44kMono, exactScript).timedWords
                else SpeechToTextExtractor.extractAlignmentTimestamps(
                    context = context,
                    pcm44kMono = valid.pcm44kMono,
                    exactScript = exactScript,
                    allowNetwork = networkAvailable()
                ).timedWords
            }.getOrDefault(emptyList())
        }

        val aligned = WordForcedAligner.align(
            script = exactScript,
            pcm16Mono = valid.pcm44kMono,
            sampleRate = VideoSpec.AUDIO_SAMPLE_RATE,
            durationMs = valid.durationMs,
            recognizedWords = recognizedWords
        )
        if (aligned.isEmpty()) {
            return Resolution.Error("Could not align captions with the voice recording.")
        }

        return Resolution.Ready(
            exactScript = exactScript,
            timedWords = aligned,
            audioSource = AudioInputSource.Pcm16(valid.pcm44kMono, VideoSpec.AUDIO_SAMPLE_RATE, 1),
            durationMs = valid.durationMs,
            voiceSource = VoiceSource.USER_VOICE,
            noticeInChat = notice
        )
    }

    private fun synthesizeWithDeviceTts(
        script: String,
        languageHint: String,
        fallbackNotice: String?
    ): Resolution {
        return when (val devRes = deviceTts.synthesize(script, languageHint)) {
            is DeviceTtsSynthesizer.Result.Success -> {
                val out = devRes
                val anchorWords = if (HinglishScriptHelper.looksLikeHindiOrHinglish(script)) {
                    emptyList()
                } else {
                    runCatching { voskAlignerHelper(out.pcm44kMono).timedWords }.getOrDefault(emptyList())
                }
                val aligned = WordForcedAligner.align(
                    script = script,
                    pcm16Mono = out.pcm44kMono,
                    sampleRate = VideoSpec.AUDIO_SAMPLE_RATE,
                    durationMs = out.durationMs,
                    recognizedWords = anchorWords
                )
                Resolution.Ready(
                    exactScript = script,
                    timedWords = aligned,
                    audioSource = AudioInputSource.Pcm16(out.pcm44kMono, VideoSpec.AUDIO_SAMPLE_RATE, 1),
                    durationMs = out.durationMs,
                    voiceSource = VoiceSource.DEVICE_TTS,
                    noticeInChat = fallbackNotice
                )
            }
            is DeviceTtsSynthesizer.Result.Failure -> {
                val prefix = if (!fallbackNotice.isNullOrBlank()) "$fallbackNotice " else ""
                Resolution.Error("${prefix}Device TTS failed (${devRes.reason}).")
            }
        }
    }

    companion object {
        private val DEVICE_TTS_TRIGGER = Regex(
            "(?i)\\b(make\\s+it\\s+with\\s+device\\s+tts|use\\s+device\\s+tts|device\\s+tts|system\\s+tts|phone\\s+tts|offline\\s+tts|android\\s+tts)\\b"
        )

        fun wantsDeviceTts(text: String): Boolean = DEVICE_TTS_TRIGGER.containsMatchIn(text)
    }
}
