package com.jarvis.assistant.audio.wake

import com.jarvis.assistant.audio.VoiceIntentGate
import java.util.Locale

/**
 * Configuration shared by any swappable [KeywordSpotter] backend
 * (sherpa-onnx KWS Zipformer primary, self-trained Apache-2.0 openWakeWord future fallback).
 */
data class KwsConfig(
    val scoreThreshold: Float = WakeSettings.DEFAULT_KWS_THRESHOLD,
    val patienceFrames: Int = WakeSettings.DEFAULT_PATIENCE_FRAMES,
    val allowBareJarvis: Boolean = true,
    /** Additional confidence bar added whenever other apps are playing media/video. */
    val mediaStrictnessBoost: Float = 0.14f,
    /** Minimum bare-"Jarvis" score required even when nothing is playing. */
    val bareJarvisMinScore: Float = 0.62f
)

/** A confirmed keyword trigger emitted by a [KeywordSpotter]. */
data class KwsHit(
    val keyword: String,
    val target: VoiceIntentGate.WakeTarget,
    val score: Float,
    val isBareName: Boolean,
    val engineName: String,
    val isPartial: Boolean = false,
    val speakerVector: FloatArray? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Swappable wake-word engine interface.
 * Implementations receive 16 kHz mono 16-bit PCM chunks (normally 20 ms = 640 bytes)
 * from the single [WakeAudioPipeline] owner of the microphone.
 */
interface KeywordSpotter : AutoCloseable {
    val engineName: String
    val isReady: Boolean
    val statusReason: String

    fun updateConfig(config: KwsConfig)

    /** Processes one 16 kHz PCM16 frame and returns a [KwsHit] when patience + thresholds pass. */
    fun feedChunk(pcm16Mono: ByteArray, length: Int, mediaPlaying: Boolean): KwsHit?

    /** Clears decoder state and patience counters (e.g. after wake or when entering SPEAKING). */
    fun reset()
}

/**
 * Central keyword catalog covering all 10 AI identities plus Hinglish/accent variants.
 * Used to generate sherpa-onnx `keywords.txt` and classify detected phrases consistently.
 */
object KwsKeywordCatalog {

    data class Entry(
        val phrase: String,
        val target: VoiceIntentGate.WakeTarget,
        val isBareName: Boolean
    )

    private val greetings = listOf("hey", "hello", "suno")

    val allEntries: List<Entry> = buildList {
        // Primary Jarvis phrases + Hinglish accent spellings
        val jarvisVariants = listOf("jarvis", "jervis", "jarvish", "jarwis")
        for (v in jarvisVariants) {
            add(Entry(v, VoiceIntentGate.WakeTarget.JARVIS, isBareName = true))
            for (g in greetings) {
                add(Entry("$g $v", VoiceIntentGate.WakeTarget.JARVIS, isBareName = false))
            }
        }
        // Remaining 9 identities require greeting prefix so everyday names never false-wake
        val prefixedIdentities = listOf(
            VoiceIntentGate.WakeTarget.KYRAA to listOf("kyraa", "kyra", "kira", "kiara", "kaira", "kai ra", "kay ra"),
            VoiceIntentGate.WakeTarget.ULTRON to listOf("ultron", "altron", "ultran"),
            VoiceIntentGate.WakeTarget.VISION to listOf("vision"),
            VoiceIntentGate.WakeTarget.EDITH to listOf("edith"),
            VoiceIntentGate.WakeTarget.ARES to listOf("ares", "aries"),
            VoiceIntentGate.WakeTarget.FRIDAY to listOf("friday"),
            VoiceIntentGate.WakeTarget.K2 to listOf("k2", "k two", "kay two"),
            VoiceIntentGate.WakeTarget.HAL to listOf("hal"),
            VoiceIntentGate.WakeTarget.VENOM to listOf("venom")
        )
        for ((target, names) in prefixedIdentities) {
            for (n in names) {
                for (g in greetings) {
                    add(Entry("$g $n", target, isBareName = false))
                }
            }
        }
    }

    /** Formats entries for sherpa-onnx keyword spotter `keywords.txt` (`phrase @label`). */
    fun toSherpaKeywordsText(): String = allEntries.joinToString("\n") { entry ->
        "${entry.phrase.uppercase(Locale.ROOT)} @${entry.target.name}_${if (entry.isBareName) "BARE" else "PREFIX"}"
    }

    fun matchPhrase(rawKeyword: String): Entry? {
        val clean = rawKeyword
            .substringBefore("@")
            .trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return null
        return allEntries.firstOrNull { it.phrase == clean }
    }

    /**
     * Pure-JVM threshold gate shared across KWS backends so bare "Jarvis",
     * media strictness, and Kyraa/Ultron stricter margins behave identically everywhere.
     */
    fun requiredScore(entry: Entry, config: KwsConfig, mediaPlaying: Boolean): Float? {
        if (entry.isBareName) {
            if (!config.allowBareJarvis || entry.target != VoiceIntentGate.WakeTarget.JARVIS) return null
        }
        var bar = config.scoreThreshold
        if (entry.isBareName) {
            bar = maxOf(bar, config.bareJarvisMinScore)
        }
        if (entry.target == VoiceIntentGate.WakeTarget.KYRAA || entry.target == VoiceIntentGate.WakeTarget.ULTRON) {
            bar += 0.08f
        }
        if (mediaPlaying) {
            bar += config.mediaStrictnessBoost
        }
        return bar.coerceAtMost(0.97f)
    }
}

/**
 * Consecutive-frame patience gate: requires [patienceFrames] positive matches within
 * a short window before emitting a wake hit, preventing transient click/pop false wakes.
 */
class PatienceGate(private var patienceFrames: Int = WakeSettings.DEFAULT_PATIENCE_FRAMES) {
    private var lastKey: String? = null
    private var hits = 0
    private var lastHitAtMs = 0L

    fun updatePatience(frames: Int) {
        patienceFrames = frames.coerceIn(1, 5)
    }

    fun offer(key: String, nowMs: Long = System.currentTimeMillis(), maxGapMs: Long = 350L): Boolean {
        if (key != lastKey || nowMs - lastHitAtMs > maxGapMs) {
            lastKey = key
            hits = 1
        } else {
            hits++
        }
        lastHitAtMs = nowMs
        if (hits >= patienceFrames) {
            reset()
            return true
        }
        return false
    }

    fun reset() {
        lastKey = null
        hits = 0
        lastHitAtMs = 0L
    }
}
