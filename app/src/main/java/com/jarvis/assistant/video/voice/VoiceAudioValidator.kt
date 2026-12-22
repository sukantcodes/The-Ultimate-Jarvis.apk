package com.jarvis.assistant.video.voice

import com.jarvis.assistant.video.engine.AudioInputSource
import com.jarvis.assistant.video.engine.AudioTrackProcessor
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Validates voice recordings / audio files before rendering so broken, corrupt, empty,
 * or silent recordings fail cleanly with an actionable message instead of creating a broken video.
 */
object VoiceAudioValidator {

    sealed interface ValidationResult {
        data class Valid(
            val pcm44kMono: ByteArray,
            val sampleRate: Int,
            val durationMs: Long,
            val rmsLevel: Double,
            val peakSample: Int
        ) : ValidationResult

        data class Invalid(val userMessage: String) : ValidationResult
    }

    private const val MIN_AUDIO_DURATION_MS = 150L
    private const val MIN_PEAK_SAMPLE = 12 // > -69 dBFS quantization floor

    fun validateAudioFile(filePath: String): ValidationResult {
        val clean = filePath.trim()
        if (clean.isEmpty()) {
            return ValidationResult.Invalid("No voice file path was provided. Please attach a recording and try again.")
        }
        val file = File(clean)
        if (!file.isFile || !file.canRead()) {
            return ValidationResult.Invalid("I couldn't open the voice file (${file.name}). Please attach or record it again.")
        }
        if (file.length() <= 0L) {
            return ValidationResult.Invalid("That voice file (${file.name}) is empty (0 bytes). Please send a new recording.")
        }

        val decoded = try {
            AudioTrackProcessor.prepareMono44k(AudioInputSource.AudioFile(file.absolutePath))
        } catch (t: Throwable) {
            return ValidationResult.Invalid(
                "That voice file appears broken or unsupported (${t.message ?: t.javaClass.simpleName}). Please send a new recording."
            )
        } ?: return ValidationResult.Invalid("Voice audio track was missing.")

        return validateDecodedPcm(decoded.pcm16Mono, decoded.sampleRate, decoded.durationMs, file.name)
    }

    fun validateDecodedPcm(
        pcm16Mono: ByteArray,
        sampleRate: Int,
        durationMs: Long,
        label: String = "audio"
    ): ValidationResult {
        if (pcm16Mono.size < 2 || durationMs < MIN_AUDIO_DURATION_MS) {
            return ValidationResult.Invalid(
                "The voice recording ($label) is too short or empty (${durationMs}ms). Please record a longer clip."
            )
        }
        val stats = measurePcmStats(pcm16Mono)
        if (stats.peakSample < MIN_PEAK_SAMPLE) {
            return ValidationResult.Invalid(
                "The voice recording ($label) is completely silent. Please check your microphone and record again."
            )
        }
        return ValidationResult.Valid(
            pcm44kMono = pcm16Mono,
            sampleRate = sampleRate,
            durationMs = durationMs,
            rmsLevel = stats.rms,
            peakSample = stats.peakSample
        )
    }

    data class PcmStats(val rms: Double, val peakSample: Int)

    fun measurePcmStats(pcm16Mono: ByteArray): PcmStats {
        val samples = pcm16Mono.size / 2
        if (samples <= 0) return PcmStats(0.0, 0)
        var sumSq = 0.0
        var peak = 0
        for (i in 0 until samples) {
            val lo = pcm16Mono[i * 2].toInt() and 0xFF
            val hi = pcm16Mono[i * 2 + 1].toInt() shl 8
            val s = (hi or lo).toShort().toInt()
            val a = abs(s)
            if (a > peak) peak = a
            sumSq += s.toDouble() * s.toDouble()
        }
        val rms = sqrt(sumSq / samples) / 32768.0
        return PcmStats(rms, peak)
    }
}
