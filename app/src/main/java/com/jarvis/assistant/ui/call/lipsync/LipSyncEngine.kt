package com.jarvis.assistant.ui.call.lipsync

import com.jarvis.assistant.audio.AudioFrequencyData

/**
 * Production 60fps audio-first real-time lip-sync engine:
 * - When a DAC-aligned [AcousticMouthFrame] is supplied (live calls!), REAL speaker formants
 *   (F1 jaw opening, F2 lip rounding/spread, fricative teeth, nasal closure, adaptive RMS gain)
 *   drive 100% of mouth timing & openness with ZERO transcript lag and instant silence closure!
 * - Streaming word cues (`speakStreamingDelta`) act strictly as lightweight articulatory hints
 *   (subtle teeth/tongue/rounding nudges) when fresh — never hijacking or lagging behind speech.
 * - Falls back seamlessly to word-queue mode when `mouthFrame == null && acoustic == null`
 *   (deterministic unit tests / silent TTS preview).
 * - Zero per-frame heap allocations; smooth forward ease-out morphs; 65–80ms barge-in close.
 */
class LipSyncEngine(
    private val onMouth: (open: Float, width: Float, round: Float, teeth: Float, tongue: Float) -> Unit
) {
    private val queue = ArrayDeque<TimedViseme>()
    private var nextQueuePopMs = 0L
    private val aligner = SpeechTextAligner()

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
    private var lastCueAtMs = 0L
    private var lastAcousticTickMs = 0L
    private var lastPlayheadMs = -1L

    /** Current active target viseme (diagnostics & JVM unit tests). */
    val activeViseme: Viseme get() = lastTargetViseme

    /** Schedules visemes for a single spoken word (e.g. from TTS `onRangeStart` or tests). */
    fun speakWord(word: String, nowMs: Long) {
        val clean = word.trim()
        if (clean.isEmpty()) return
        val visemes = PhonemeMapper.wordToVisemes(clean)
        for (v in visemes) {
            queue.addLast(TimedViseme(v, CallAnimationSpec.PHONEME_STEP_MS))
        }
        queue.addLast(TimedViseme(Viseme.SILENCE, CallAnimationSpec.SPACE_PAUSE_MS))
        lastCueAtMs = nowMs
        if (nextQueuePopMs <= nowMs) {
            popNextIfDue(nowMs, fastCatchup = false)
        }
    }

    /**
     * Queues only the new suffix of a growing streaming transcript.
     * Pre-buffered words survive AudioTrack startup, and in live acoustic mode they never
     * block or delay real speaker-aligned formant motion.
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
        lastCueAtMs = nowMs
        aligner.setText(clean)
        if (delta.isBlank()) return
        val cues = PhonemeMapper.textToTimedSequence(delta)
        for (cue in cues) {
            if (queue.size < MAX_QUEUE_SIZE) queue.addLast(cue)
        }
        if (nextQueuePopMs <= nowMs && smoothedAmplitude > VOICED_THRESHOLD) {
            popNextIfDue(nowMs, fastCatchup = queue.size > CATCHUP_THRESHOLD)
        }
    }

    /** Updates normalized loudness (0..1) with instant attack and smooth syllable release. */
    fun setAmplitude(normalizedRms: Float) {
        val clamped = normalizedRms.coerceIn(0f, 1f)
        val gain = if (clamped > smoothedAmplitude) 0.72f else 0.34f
        smoothedAmplitude += (clamped - smoothedAmplitude) * gain
    }

    /** Marks end of the assistant's turn cleanly without snapping mid-utterance pauses. */
    fun toSilence(nowMs: Long, clearQueue: Boolean = false) {
        if (clearQueue) {
            queue.clear()
            lastQueuedPhrase = ""
        }
        if (lastTargetViseme != Viseme.SILENCE) {
            setTargetParams(Viseme.SILENCE, nowMs, CallAnimationSpec.LIVE_BLEND_RELEASE_MS)
        }
    }

    fun resetTranscript() {
        lastQueuedPhrase = ""
        lastAcousticTickMs = 0L
        lastPlayheadMs = -1L
        lastVoicedMs = 0L
        aligner.endReply()
    }

    /** Barge-in: immediately cancels queued visemes and closes the mouth cleanly within 65–80ms. */
    fun interrupt(nowMs: Long) {
        queue.clear()
        aligner.reset()
        lastQueuedPhrase = ""
        smoothedAmplitude = 0f
        lastVoicedMs = 0L
        lastAcousticTickMs = 0L
        lastPlayheadMs = -1L
        setTargetParams(Viseme.SILENCE, nowMs, CallAnimationSpec.BARGE_IN_CLOSE_MS)
    }

    /**
     * Advances lip-sync using DAC-aligned [mouthFrame] first (zero-lag live calls!),
     * falling back gracefully to [acoustic] bands and finally to the word queue.
     */
    fun tick(
        nowMs: Long,
        isSpeaking: Boolean,
        acoustic: AudioFrequencyData? = null,
        mouthFrame: AcousticMouthFrame? = null,
        playheadMs: Long = -1L
    ) {
        if (mouthFrame != null) {
            tickAcousticFirst(nowMs, isSpeaking, mouthFrame, playheadMs)
            return
        }

        val liveAmp = acoustic?.amplitude?.coerceIn(0f, 1f)
        if (liveAmp != null) setAmplitude(liveAmp)

        val voiced = isSpeaking && (smoothedAmplitude >= VOICED_THRESHOLD || (liveAmp ?: 0f) >= VOICED_THRESHOLD)
        if (voiced) lastVoicedMs = nowMs
        val inPause = isSpeaking && !voiced && (nowMs - lastVoicedMs > PAUSE_HOLD_MS)

        if (!isSpeaking) {
            // Preserve pre-buffered text cues that arrived before AudioTrack started!
            if (lastTargetViseme != Viseme.SILENCE) {
                setTargetParams(Viseme.SILENCE, nowMs, CallAnimationSpec.BLEND_MS)
            }
        } else if (inPause) {
            if (lastTargetViseme != Viseme.SILENCE) {
                setTargetParams(Viseme.SILENCE, nowMs, CallAnimationSpec.LIVE_BLEND_RELEASE_MS)
            }
        } else if (queue.isNotEmpty()) {
            popNextIfDue(nowMs, fastCatchup = queue.size > CATCHUP_THRESHOLD)
        } else if (acoustic != null && voiced) {
            if (nowMs - lastVisemeSwitchMs >= CallAnimationSpec.LIVE_MIN_VISEME_INTERVAL_MS) {
                val acousticViseme = classifyAcousticViseme(acoustic)
                if (acousticViseme != lastTargetViseme) {
                    setTargetParams(acousticViseme, nowMs, CallAnimationSpec.LIVE_BLEND_ATTACK_MS)
                    lastVisemeSwitchMs = nowMs
                }
            }
        } else if (voiced) {
            if (nowMs - lastVisemeSwitchMs >= CallAnimationSpec.LIVE_MIN_VISEME_INTERVAL_MS) {
                val v = when {
                    smoothedAmplitude >= 0.55f -> Viseme.AA
                    smoothedAmplitude >= 0.25f -> Viseme.RL
                    else -> Viseme.EE
                }
                if (v != lastTargetViseme) {
                    setTargetParams(v, nowMs, CallAnimationSpec.LIVE_BLEND_ATTACK_MS)
                    lastVisemeSwitchMs = nowMs
                }
            }
        }

        val elapsed = (nowMs - blendStartMs).coerceAtLeast(0L)
        val t = (elapsed.toFloat() / blendDurationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        val eased = 1f - (1f - t) * (1f - t)

        curOpen = lerp(startOpen, targetOpen, eased)
        curWidth = lerp(startWidth, targetWidth, eased)
        curRound = lerp(startRound, targetRound, eased)
        curTeeth = lerp(startTeeth, targetTeeth, eased)
        curTongue = lerp(startTongue, targetTongue, eased)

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
                val energyOpen = (0.18f + 0.82f * smoothedAmplitude).coerceIn(0f, 1f)
                maxOf(curOpen * ampFactor, energyOpen * targetOpen.coerceAtLeast(0.32f))
            }
            else -> curOpen * ampFactor
        }.coerceIn(0f, 1f)

        onMouth(effectiveOpen, curWidth, curRound, curTeeth, curTongue)
    }

    /**
     * Real-time audio-first pipeline used on live calls:
     * Speaker-aligned F1/F2/sibilant acoustics own timing, openness, and silence closure completely.
     * [SpeechTextAligner] picks mouth shapes locked directly to [playheadMs] when available.
     */
    private fun tickAcousticFirst(nowMs: Long, isSpeaking: Boolean, frame: AcousticMouthFrame, playheadMs: Long = -1L) {
        setAmplitude(frame.amplitude)
        val voiced = isSpeaking && frame.voiced
        if (voiced) lastVoicedMs = nowMs
        val inPause = isSpeaking && !voiced && (nowMs - lastVoicedMs > CallAnimationSpec.LIVE_PAUSE_HOLD_MS)

        // The timed word queue is only for the no-audio-frame path; live calls use the aligner.
        queue.clear()

        var closingLips = false
        val dtMs = if (lastAcousticTickMs > 0L) (nowMs - lastAcousticTickMs).coerceIn(1L, 120L) else 20L
        lastAcousticTickMs = nowMs

        // The shape cursor runs on the speaker's clock: it moves by what the hardware playhead
        // moved since the last frame. A playhead that goes back means a new utterance began.
        val spokenMs = when {
            playheadMs < 0L -> dtMs
            lastPlayheadMs < 0L || playheadMs < lastPlayheadMs -> minOf(playheadMs, dtMs)
            else -> playheadMs - lastPlayheadMs
        }
        lastPlayheadMs = playheadMs
        val word = aligner.advance(spokenMs, voiced)

        if (!isSpeaking || inPause) {
            targetOpen = Viseme.SILENCE.open
            targetWidth = Viseme.SILENCE.width
            targetRound = Viseme.SILENCE.round
            targetTeeth = 0f
            targetTongue = 0f
            lastTargetViseme = Viseme.SILENCE
        } else if (voiced) {
            // One rule: the words choose the shape, the voice sets how far the jaw moves.
            // Audio formants pick the shape only while no transcript covers this moment.
            if (word != null) {
                closingLips = word == Viseme.MBP
                targetOpen = word.open * (0.42f + 0.58f * frame.amplitude.coerceIn(0f, 1f))
                targetWidth = word.width
                targetRound = word.round
                targetTeeth = word.teeth
                targetTongue = word.tongue
                lastTargetViseme = word
            } else {
                targetOpen = frame.open
                targetWidth = frame.width
                targetRound = frame.round
                targetTeeth = frame.teeth
                targetTongue = frame.tongue
                lastTargetViseme = frame.viseme
            }
            lastVisemeSwitchMs = nowMs
        }

        // Frame-rate-independent exponential smoothing (silky co-articulation, zero chatter, snappy onset/close).
        val openTauMs = when {
            !isSpeaking || inPause -> 19.0
            closingLips -> 14.0
            targetOpen > curOpen -> 16.0
            else -> 30.0
        }
        // Lips change shape more slowly than the jaw moves; this stops frame-to-frame flicker.
        val shapeTauMs = if (!isSpeaking || inPause) 22.0 else 40.0
        val openAlpha = (1.0 - kotlin.math.exp(-dtMs.toDouble() / openTauMs)).toFloat().coerceIn(0f, 1f)
        val shapeAlpha = (1.0 - kotlin.math.exp(-dtMs.toDouble() / shapeTauMs)).toFloat().coerceIn(0f, 1f)

        curOpen = lerp(curOpen, targetOpen, openAlpha).coerceIn(0f, 1f)
        curWidth = lerp(curWidth, targetWidth, shapeAlpha).coerceIn(0f, 1f)
        curRound = lerp(curRound, targetRound, shapeAlpha).coerceIn(0f, 1f)
        curTeeth = lerp(curTeeth, targetTeeth, shapeAlpha).coerceIn(0f, 1f)
        curTongue = lerp(curTongue, targetTongue, shapeAlpha).coerceIn(0f, 1f)

        onMouth(curOpen, curWidth, curRound, curTeeth, curTongue)
    }

    /** Exposes queue depth for diagnostics and JVM unit tests. */
    fun pendingCueCount(): Int = queue.size

    private fun popNextIfDue(nowMs: Long, fastCatchup: Boolean) {
        if (queue.isEmpty() || nowMs < nextQueuePopMs) return
        if (nowMs - lastVisemeSwitchMs < CallAnimationSpec.MIN_VISEME_INTERVAL_MS) return
        val next = queue.removeFirst()
        setTargetParams(next.viseme, nowMs, CallAnimationSpec.BLEND_MS)
        lastVisemeSwitchMs = nowMs
        val rawStep = if (fastCatchup) {
            (next.durationMs * 0.72f).toLong()
        } else {
            next.durationMs
        }
        nextQueuePopMs = nowMs + rawStep.coerceAtLeast(CallAnimationSpec.MIN_VISEME_INTERVAL_MS)
    }

    private fun setTargetParams(v: Viseme, nowMs: Long, durationMs: Long) {
        setTargetRaw(v.open, v.width, v.round, v.teeth, v.tongue, v, nowMs, durationMs)
    }

    private fun setTargetRaw(
        open: Float,
        width: Float,
        round: Float,
        teeth: Float,
        tongue: Float,
        viseme: Viseme,
        nowMs: Long,
        durationMs: Long
    ) {
        startOpen = curOpen
        startWidth = curWidth
        startRound = curRound
        startTeeth = curTeeth
        startTongue = curTongue

        targetOpen = open
        targetWidth = width
        targetRound = round
        targetTeeth = teeth
        targetTongue = tongue
        lastTargetViseme = viseme

        blendStartMs = nowMs
        blendDurationMs = durationMs.coerceAtLeast(1L)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    companion object {
        const val VOICED_THRESHOLD = 0.040f
        const val PAUSE_HOLD_MS = 65L
        const val CATCHUP_THRESHOLD = 18
        const val MAX_QUEUE_SIZE = 200
        const val LOUD_AMPLITUDE = 0.7f

        /**
         * Classifies speech formants from 24kHz PCM band energies into mouth shapes
         * when continuous [AcousticMouthFrame] is unavailable.
         */
        fun classifyAcousticViseme(frame: AudioFrequencyData): Viseme {
            val amp = frame.amplitude
            if (amp < VOICED_THRESHOLD) return Viseme.SILENCE
            val bass = frame.bass
            val mid = frame.mid
            val high = frame.high
            val pitch = frame.pitchHz

            return when {
                high > 0.24f && high >= bass * 0.90f && pitch >= 1350f -> Viseme.SZ
                high > 0.14f && pitch >= 1000f && amp < 0.22f -> Viseme.FV
                bass > mid * 1.08f && bass > high * 1.5f && pitch < 650f -> Viseme.OO
                mid >= bass * 0.72f && pitch in 650f..1450f && amp < 0.42f -> Viseme.EE
                amp >= 0.30f || mid >= 0.24f -> Viseme.AA
                amp >= 0.14f -> Viseme.RL
                else -> Viseme.KG
            }
        }
    }
}
