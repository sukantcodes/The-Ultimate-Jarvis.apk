package com.jarvis.assistant.ui.call.lipsync

/**
 * Production 60fps lip-sync engine implementing every rule from `animation-spec.json`:
 * - Single active mouth shape morphed continuously (never double-overlaid)
 * - 55ms ease-out blend using continuous float parameters (no coarse enum snapping)
 * - Max 14 visemes/sec rate limit to avoid robotic jitter
 * - Timed viseme queue for TTS/streaming text (`speakWord`, `speakPhrase`)
 * - Seamless amplitude-only fallback when word timing is unavailable (`setAmplitude`)
 * - 80ms barge-in close (`interrupt`)
 * - Zero per-frame heap allocations
 */
class LipSyncEngine(
    private val onMouth: (open: Float, width: Float, round: Float, teeth: Float, tongue: Float) -> Unit
) {
    private val queue = ArrayDeque<TimedViseme>()
    private var nextQueuePopMs = 0L

    // Continuous float interpolation state (prevents snapping / flickering)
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
    private var lastQueuedPhrase = ""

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
            popNextIfDue(nowMs)
        }
    }

    /** Queues only the new suffix of a growing streaming transcript so words stay in sync. */
    fun speakStreamingDelta(fullText: String, nowMs: Long) {
        val clean = fullText.trim()
        if (clean.isEmpty()) {
            lastQueuedPhrase = ""
            return
        }
        val delta = if (clean.startsWith(lastQueuedPhrase) && lastQueuedPhrase.isNotEmpty()) {
            clean.substring(lastQueuedPhrase.length)
        } else {
            queue.clear()
            clean
        }
        lastQueuedPhrase = clean
        if (delta.isBlank()) return
        val cues = PhonemeMapper.textToTimedSequence(delta)
        for (cue in cues) {
            if (queue.size < 160) queue.addLast(cue)
        }
        if (nextQueuePopMs <= nowMs) {
            popNextIfDue(nowMs)
        }
    }

    /** Updates normalized loudness (0..1) with smoothing so mouth breathing stays organic. */
    fun setAmplitude(normalizedRms: Float) {
        val clamped = normalizedRms.coerceIn(0f, 1f)
        smoothedAmplitude += (clamped - smoothedAmplitude) * CallAnimationSpec.AMPLITUDE_SMOOTHING
    }

    fun toSilence(nowMs: Long) {
        queue.clear()
        lastQueuedPhrase = ""
        setTarget(Viseme.SILENCE, nowMs, CallAnimationSpec.BLEND_MS)
    }

    /** Barge-in: immediately cancels queued visemes and closes the mouth within 80ms. */
    fun interrupt(nowMs: Long) {
        queue.clear()
        lastQueuedPhrase = ""
        smoothedAmplitude = 0f
        setTarget(Viseme.SILENCE, nowMs, CallAnimationSpec.BARGE_IN_CLOSE_MS)
    }

    /** Advances the queue and emits morphed mouth parameters for the current frame. */
    fun tick(nowMs: Long, isSpeaking: Boolean) {
        if (isSpeaking) {
            popNextIfDue(nowMs)
        } else if (queue.isNotEmpty()) {
            queue.clear()
            setTarget(Viseme.SILENCE, nowMs, CallAnimationSpec.BLEND_MS)
        }

        val elapsed = (nowMs - blendStartMs).coerceAtLeast(0L)
        val t = (elapsed.toFloat() / blendDurationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
        val eased = 1f - (1f - t) * (1f - t) // ease-out quadratic

        curOpen = lerp(startOpen, targetOpen, eased)
        curWidth = lerp(startWidth, targetWidth, eased)
        curRound = lerp(startRound, targetRound, eased)
        curTeeth = lerp(startTeeth, targetTeeth, eased)
        curTongue = lerp(startTongue, targetTongue, eased)

        // Exact spec scaling: open *= 0.55 + 0.45 * normalizedRms (with amplitude-only fallback when queue empty)
        val ampFactor = CallAnimationSpec.AMPLITUDE_BASE + CallAnimationSpec.AMPLITUDE_GAIN * smoothedAmplitude
        val effectiveOpen = when {
            !isSpeaking -> Viseme.SILENCE.open * (1f - eased) + curOpen * eased
            queue.isEmpty() && smoothedAmplitude > 0.08f -> {
                // Live audio fallback (e.g. Groq/Gemini Live without word-level range callbacks)
                val fallbackOpen = 0.15f + 0.85f * smoothedAmplitude
                maxOf(curOpen * ampFactor, fallbackOpen)
            }
            else -> curOpen * ampFactor
        }.coerceIn(0f, 1f)

        onMouth(effectiveOpen, curWidth, curRound, curTeeth, curTongue)
    }

    /** Exposes queue depth for diagnostics and JVM unit tests. */
    fun pendingCueCount(): Int = queue.size

    private fun popNextIfDue(nowMs: Long) {
        if (queue.isEmpty() || nowMs < nextQueuePopMs) return
        // Enforce 14Hz max viseme transition rate to prevent jitter.
        if (nowMs - lastVisemeSwitchMs < CallAnimationSpec.MIN_VISEME_INTERVAL_MS) return
        val next = queue.removeFirst()
        setTarget(next.viseme, nowMs, CallAnimationSpec.BLEND_MS)
        lastVisemeSwitchMs = nowMs
        nextQueuePopMs = nowMs + next.durationMs.coerceAtLeast(CallAnimationSpec.MIN_VISEME_INTERVAL_MS)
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

        blendStartMs = nowMs
        blendDurationMs = durationMs.coerceAtLeast(1L)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
