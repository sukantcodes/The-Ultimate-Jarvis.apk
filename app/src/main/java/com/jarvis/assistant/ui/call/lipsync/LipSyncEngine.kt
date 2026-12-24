package com.jarvis.assistant.ui.call.lipsync

import com.jarvis.assistant.audio.AudioFrequencyData

/**
 * Production 60fps hybrid word + acoustic lip-sync engine implementing `animation-spec.json`:
 * - Single active mouth shape morphed continuously (55ms ease-out blend, max 14 visemes/sec)
 * - Word-level Hindi/Hinglish/English viseme queue (`speakStreamingDelta`, `speakWord`) that is
 *   NEVER discarded while waiting for AudioTrack's 250ms jitter buffer to start speaking
 * - Real 24kHz PCM formant classifier (`classifyAcousticViseme`) when transcript text is delayed
 *   or absent (common with Gemini Live native-audio models)
 * - Real acoustic syllable gating: mouth closes during actual spoken pauses inside a turn
 * - 80ms barge-in close (`interrupt`), zero per-frame heap allocations
 */
class LipSyncEngine(
    private val onMouth: (open: Float, width: Float, round: Float, teeth: Float, tongue: Float) -> Unit
) {
    private val queue = ArrayDeque<TimedViseme>()
    private var nextQueuePopMs = 0L

    private var startOpen = Viseme.SILENCE.open
    private var startWidth = Viseme.SILENCE.width
    private var startRound = Viseme.SILENCE.round
    private var startTeeth = Viseme.SILENCE.teeth
    private var startTongue = Viseme.SILENCE.tongue

    private var curOpen = Viseme.SILENCE.open
    private var curWidth = Viseme.SILENCE.width
    private var curRound = Viseme.SILENCE.round
    private var curTeeth = Viseme.SILENCE.teeth
    private var curTongue = Viseme.SILENCE.tongue

    private var targetOpen = Viseme.SILENCE.open
    private var targetWidth = Viseme.SILENCE.width
    private var targetRound = Viseme.SILENCE.round
    private var targetTeeth = Viseme.SILENCE.teeth
    private var targetTongue = Viseme.SILENCE.tongue

    private var blendStartMs = 0L
    private var blendDurationMs = CallAnimationSpec.BLEND_MS
    private var lastVisemeSwitchMs = 0L
    private var smoothedAmplitude = 0f
    private var lastVoicedMs = 0L
    private var lastQueuedPhrase = ""
    private var lastTargetViseme: Viseme = Viseme.SILENCE

    /** Current active target viseme (useful for diagnostics and unit tests). */
    val activeViseme: Viseme get() = lastTargetViseme

    /** Schedules visemes for a single spoken word (e.g. from TTS `onRangeStart`). */
    fun speakWord(word: String, nowMs: Long) {
        val clean = word.trim()
        if (clean.isEmpty()) return
        val visemes = PhonemeMapper.wordToVisemes(clean)
        for (v in visemes) {
            queue.addLast(TimedViseme(v, CallAnimationSpec.PHONEME_STEP_MS))
        }
        queue.addLast(TimedViseme(Viseme.SILENCE, CallAnimationSpec.SPACE_PAUSE_MS))
        if (nextQueuePopMs <= nowMs) {
            popNextIfDue(nowMs, fastCatchup = false)
        }
    }

    /**
     * Queues only the new suffix of a growing streaming transcript so words stay in sync.
     * Pre-buffered words are preserved cleanly even if they arrive before AudioTrack begins playing.
     */
    fun speakStreamingDelta(fullText: String, nowMs: Long) {
        val clean = fullText.trim()
        if (clean.isEmpty()) {
            resetTranscript()
            return
        }
        val delta = when {
            lastQueuedPhrase.isNotEmpty() && clean == lastQueuedPhrase -> return
            lastQueuedPhrase.isNotEmpty() && clean.startsWith(lastQueuedPhrase) -> clean.substring(lastQueuedPhrase.length)
            else -> {
                queue.clear()
                clean
            }
        }
        lastQueuedPhrase = clean
        if (delta.isBlank()) return
        val cues = PhonemeMapper.textToTimedSequence(delta)
        for (cue in cues) {
            if (queue.size < MAX_QUEUE_SIZE) queue.addLast(cue)
        }
        if (nextQueuePopMs <= nowMs && smoothedAmplitude > VOICED_THRESHOLD) {
            popNextIfDue(nowMs, fastCatchup = queue.size > CATCHUP_THRESHOLD)
        }
    }

    /** Updates normalized loudness (0..1) with organic smoothing. */
    fun setAmplitude(normalizedRms: Float) {
        val clamped = normalizedRms.coerceIn(0f, 1f)
        val gain = if (clamped > smoothedAmplitude) 0.50f else CallAnimationSpec.AMPLITUDE_SMOOTHING
        smoothedAmplitude += (clamped - smoothedAmplitude) * gain
    }

    /** Marks end of the assistant's turn cleanly without snapping mid-utterance pauses. */
    fun toSilence(nowMs: Long, clearQueue: Boolean = false) {
        if (clearQueue) {
            queue.clear()
            lastQueuedPhrase = ""
        }
        if (lastTargetViseme != Viseme.SILENCE) {
            setTarget(Viseme.SILENCE, nowMs, CallAnimationSpec.BLEND_MS)
        }
    }

    fun resetTranscript() {
        lastQueuedPhrase = ""
    }

    /** Barge-in: immediately cancels queued visemes and closes the mouth within 80ms. */
    fun interrupt(nowMs: Long) {
        queue.clear()
        lastQueuedPhrase = ""
        smoothedAmplitude = 0f
        lastVoicedMs = 0L
        setTarget(Viseme.SILENCE, nowMs, CallAnimationSpec.BARGE_IN_CLOSE_MS)
    }

    /**
     * Advances lip-sync for the current animation frame using both queued word visemes
     * AND the real-time speaker-aligned 24kHz PCM acoustic frame.
     */
    fun tick(nowMs: Long, isSpeaking: Boolean, acoustic: AudioFrequencyData? = null) {
        val liveAmp = acoustic?.amplitude?.coerceIn(0f, 1f)
        if (liveAmp != null) {
            setAmplitude(liveAmp)
        }
        val voiced = isSpeaking && (smoothedAmplitude >= VOICED_THRESHOLD || (liveAmp ?: 0f) >= VOICED_THRESHOLD)
        if (voiced) {
            lastVoicedMs = nowMs
        }
        val inPause = isSpeaking && !voiced && (nowMs - lastVoicedMs > PAUSE_HOLD_MS)

        if (!isSpeaking) {
            // Smooth forward close to SILENCE — DO NOT wipe pre-buffered text cues that arrived before AudioTrack start!
            if (lastTargetViseme != Viseme.SILENCE) {
                setTarget(Viseme.SILENCE, nowMs, CallAnimationSpec.BLEND_MS)
            }
        } else if (inPause) {
            // Close the mouth naturally during actual silences inside a sentence.
            if (lastTargetViseme != Viseme.SILENCE) {
                setTarget(Viseme.SILENCE, nowMs, CallAnimationSpec.BLEND_MS)
            }
        } else if (queue.isNotEmpty()) {
            // Word-level Hindi/Hinglish/English viseme mode, paced by real audio loudness.
            popNextIfDue(nowMs, fastCatchup = queue.size > CATCHUP_THRESHOLD)
        } else if (acoustic != null && voiced) {
            // Native-audio fallback: classify real vowels/consonants directly from 24kHz PCM formants!
            if (nowMs - lastVisemeSwitchMs >= CallAnimationSpec.MIN_VISEME_INTERVAL_MS) {
                val acousticViseme = classifyAcousticViseme(acoustic)
                if (acousticViseme != lastTargetViseme) {
                    setTarget(acousticViseme, nowMs, CallAnimationSpec.BLEND_MS)
                    lastVisemeSwitchMs = nowMs
                }
            }
        } else if (voiced) {
            // Scalar RMS fallback when no transcript and no spectral frame exist yet.
            if (nowMs - lastVisemeSwitchMs >= CallAnimationSpec.MIN_VISEME_INTERVAL_MS) {
                val v = when {
                    smoothedAmplitude >= 0.55f -> Viseme.AA
                    smoothedAmplitude >= 0.25f -> Viseme.RL
                    else -> Viseme.EE
                }
                if (v != lastTargetViseme) {
                    setTarget(v, nowMs, CallAnimationSpec.BLEND_MS)
                    lastVisemeSwitchMs = nowMs
                }
            }
        }

        // Standard forward ease-out interpolation (fixes the backwards !isSpeaking lerp snap bug).
        val elapsed = (nowMs - blendStartMs).coerceAtLeast(0L)
        val t = (elapsed.toFloat() / blendDurationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        val eased = 1f - (1f - t) * (1f - t)

        curOpen = lerp(startOpen, targetOpen, eased)
        curWidth = lerp(startWidth, targetWidth, eased)
        curRound = lerp(startRound, targetRound, eased)
        curTeeth = lerp(startTeeth, targetTeeth, eased)
        curTongue = lerp(startTongue, targetTongue, eased)

        // Exact spec scaling gated smoothly by live loudness so silent pauses truly shut the mouth.
        val ampFactor = if (isSpeaking && !inPause) {
            (CallAnimationSpec.AMPLITUDE_BASE + CallAnimationSpec.AMPLITUDE_GAIN * smoothedAmplitude) *
                (smoothedAmplitude / VOICED_THRESHOLD).coerceIn(0f, 1f)
        } else {
            1f
        }
        val effectiveOpen = when {
            !isSpeaking -> curOpen
            inPause -> minOf(curOpen, Viseme.SILENCE.open)
            queue.isEmpty() && smoothedAmplitude > VOICED_THRESHOLD -> {
                val energyOpen = (0.14f + 0.86f * smoothedAmplitude).coerceIn(0f, 1f)
                // Respect closed/narrow formant shapes (MBP/SZ/FV) while amplifying open vowels (AA/OO/EE).
                val shaped = curOpen * ampFactor
                maxOf(shaped, energyOpen * targetOpen.coerceAtLeast(0.28f))
            }
            else -> curOpen * ampFactor
        }.coerceIn(0f, 1f)

        onMouth(effectiveOpen, curWidth, curRound, curTeeth, curTongue)
    }

    /** Exposes queue depth for diagnostics and JVM unit tests. */
    fun pendingCueCount(): Int = queue.size

    private fun popNextIfDue(nowMs: Long, fastCatchup: Boolean) {
        if (queue.isEmpty() || nowMs < nextQueuePopMs) return
        if (nowMs - lastVisemeSwitchMs < CallAnimationSpec.MIN_VISEME_INTERVAL_MS) return
        val next = queue.removeFirst()
        setTarget(next.viseme, nowMs, CallAnimationSpec.BLEND_MS)
        lastVisemeSwitchMs = nowMs
        val rawStep = if (fastCatchup) {
            (next.durationMs * 0.72f).toLong()
        } else {
            next.durationMs
        }
        nextQueuePopMs = nowMs + rawStep.coerceAtLeast(CallAnimationSpec.MIN_VISEME_INTERVAL_MS)
    }

    private fun setTarget(v: Viseme, nowMs: Long, durationMs: Long) {
        startOpen = curOpen
        startWidth = curWidth
        startRound = curRound
        startTeeth = curTeeth
        startTongue = curTongue

        targetOpen = v.open
        targetWidth = v.width
        targetRound = v.round
        targetTeeth = v.teeth
        targetTongue = v.tongue
        lastTargetViseme = v

        blendStartMs = nowMs
        blendDurationMs = durationMs.coerceAtLeast(1L)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    companion object {
        const val VOICED_THRESHOLD = 0.045f
        const val PAUSE_HOLD_MS = 95L
        const val CATCHUP_THRESHOLD = 18
        const val MAX_QUEUE_SIZE = 200

        /**
         * Classifies real speech formants from 24kHz PCM band energies into natural mouth shapes
         * even when streaming word transcripts are absent or delayed.
         */
        fun classifyAcousticViseme(frame: AudioFrequencyData): Viseme {
            val amp = frame.amplitude
            if (amp < VOICED_THRESHOLD) return Viseme.SILENCE
            val bass = frame.bass
            val mid = frame.mid
            val high = frame.high
            val pitch = frame.pitchHz

            return when {
                // Strong high-frequency sibilant/fricative: s, sh, ch, z
                high > 0.24f && high >= bass * 0.90f && pitch >= 1350f -> Viseme.SZ
                // Soft teeth/lip fricative: f, v
                high > 0.14f && pitch >= 1000f && amp < 0.22f -> Viseme.FV
                // Rounded back vowel: o, oo, u
                bass > mid * 1.08f && bass > high * 1.5f && pitch < 650f -> Viseme.OO
                // Bright front vowel: e, ee, i
                mid >= bass * 0.72f && pitch in 650f..1450f && amp < 0.42f -> Viseme.EE
                // Loud open vowel: a, aa, ah
                amp >= 0.30f || mid >= 0.24f -> Viseme.AA
                // Gentle consonant transition
                amp >= 0.14f -> Viseme.RL
                else -> Viseme.KG
            }
        }
    }
}
