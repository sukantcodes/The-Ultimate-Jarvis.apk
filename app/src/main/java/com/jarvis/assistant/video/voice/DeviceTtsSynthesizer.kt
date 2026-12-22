package com.jarvis.assistant.video.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.jarvis.assistant.study.voice.StudyVoiceCodec
import com.jarvis.assistant.video.engine.AudioTrackProcessor
import com.jarvis.assistant.video.engine.VideoSpec
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * On-device Android [TextToSpeech.synthesizeToFile] generator strictly for typography video narration
 * (used ONLY when Sukant explicitly requests device TTS or as a disclosed Gemini-failure fallback).
 *
 * Never alters conversational Jarvis voice settings ([JarvisVoiceController]).
 */
open class DeviceTtsSynthesizer(
    private val context: Context
) {
    sealed interface Result {
        data class Success(
            val pcm44kMono: ByteArray,
            val sampleRate: Int,
            val durationMs: Long,
            val languageTag: String
        ) : Result

        data class Failure(val reason: String) : Result
    }

    open fun synthesize(
        script: String,
        languageHint: String = "auto",
        timeoutSec: Long = 35L
    ): Result {
        val cleanScript = script.trim()
        if (cleanScript.isEmpty()) return Result.Failure("Script is empty.")

        val langTag = StudyVoiceCodec.languageTag(languageHint, cleanScript)
        val locale = Locale.forLanguageTag(langTag)
        val chunks = GeminiVideoTtsClient.splitIntoSpeechChunks(cleanScript, maxChars = 600)

        val initLatch = CountDownLatch(1)
        val initStatus = AtomicReference(-999)
        var tts: TextToSpeech? = null
        val tempFiles = mutableListOf<File>()

        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                initStatus.set(status)
                initLatch.countDown()
            }

            if (!initLatch.await(10L, TimeUnit.SECONDS) || initStatus.get() != TextToSpeech.SUCCESS) {
                return Result.Failure("Device TextToSpeech engine could not be initialized on this phone.")
            }

            val langSupport = tts.setLanguage(locale)
            if (langSupport == TextToSpeech.LANG_MISSING_DATA || langSupport == TextToSpeech.LANG_NOT_SUPPORTED) {
                // Fall back gently to default English locale if Hindi voice data isn't installed locally
                val enSupport = tts.setLanguage(Locale.forLanguageTag("en-IN"))
                if (enSupport == TextToSpeech.LANG_MISSING_DATA || enSupport == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setLanguage(Locale.US)
                }
            }

            val stagingDir = File(context.cacheDir, "video_tts_staging").apply { mkdirs() }
            val combinedPcm44k = ByteArrayOutputStream()

            for ((idx, chunk) in chunks.withIndex()) {
                val outWav = File(stagingDir, "tts_${UUID.randomUUID()}.wav")
                tempFiles.add(outWav)

                val doneLatch = CountDownLatch(1)
                val synthError = AtomicReference<String?>(null)
                val uttId = "jarvis_vid_tts_${idx}_${System.nanoTime()}"

                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == uttId) doneLatch.countDown()
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId == uttId) {
                            synthError.set("Device TTS failed while synthesizing audio.")
                            doneLatch.countDown()
                        }
                    }
                    override fun onError(utteranceId: String?, errorCode: Int) {
                        if (utteranceId == uttId) {
                            synthError.set("Device TTS error code $errorCode.")
                            doneLatch.countDown()
                        }
                    }
                })

                val params = Bundle()
                val queueStatus = tts.synthesizeToFile(chunk, params, outWav, uttId)
                if (queueStatus != TextToSpeech.SUCCESS) {
                    return Result.Failure("Device TTS refused synthesizeToFile (code=$queueStatus).")
                }

                if (!doneLatch.await(timeoutSec, TimeUnit.SECONDS)) {
                    return Result.Failure("Device TTS timed out after ${timeoutSec}s.")
                }
                synthError.get()?.let { err -> return Result.Failure(err) }

                val decoded = runCatching {
                    AudioTrackProcessor.parseWavBytes(outWav.readBytes())
                }.getOrElse {
                    return Result.Failure("Device TTS produced an unreadable WAV file (${it.message}).")
                }

                val mono44k = AudioTrackProcessor.resampleAndMixToMono16(
                    src = decoded.pcm16Mono,
                    srcSampleRate = decoded.sampleRate,
                    srcChannels = 1,
                    dstSampleRate = VideoSpec.AUDIO_SAMPLE_RATE
                )
                combinedPcm44k.write(mono44k)

                if (idx < chunks.lastIndex) {
                    val pauseBytes = ((VideoSpec.AUDIO_SAMPLE_RATE * 160L) / 1000L).toInt() * 2
                    combinedPcm44k.write(ByteArray(pauseBytes))
                }
            }

            val finalBytes = combinedPcm44k.toByteArray()
            val durMs = AudioTrackProcessor.pcmDurationMs(finalBytes.size, VideoSpec.AUDIO_SAMPLE_RATE)
            if (finalBytes.size < 2 || durMs <= 0L) {
                return Result.Failure("Device TTS generated empty audio.")
            }

            return Result.Success(
                pcm44kMono = finalBytes,
                sampleRate = VideoSpec.AUDIO_SAMPLE_RATE,
                durationMs = durMs,
                languageTag = langTag
            )
        } catch (t: Throwable) {
            return Result.Failure("Device TTS failed: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            runCatching { tts?.stop() }
            runCatching { tts?.shutdown() }
            tempFiles.forEach { runCatching { it.delete() } }
        }
    }
}
