package com.jarvis.assistant.video.voice

import com.jarvis.assistant.video.components.TimedWord
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** Recognized timed word returned by STT (e.g., Vosk word timestamps). */
data class RecognizedTimedWord(
    val word: String,
    val startMs: Long,
    val endMs: Long
)

/**
 * Pure-JVM forced alignment engine mapping an exact user-written script onto spoken audio.
 *
 * Guarantees:
 * 1. Exact word spelling & order from [script] is NEVER rewritten or altered.
 * 2. When STT word timestamps ([recognizedWords]) are supplied, aligns script tokens monotonically
 *    via dynamic programming and interpolates unmatched words through active speech energy regions.
 * 3. When no STT word timestamps exist (e.g. Hindi/Hinglish offline fallback or Device TTS WAV),
 *    detects real speech-vs-silence regions via RMS energy envelopes and aligns syllables/words
 *    across active speech segments so captions track real speech pauses accurately.
 */
object WordForcedAligner {

    data class SpeechSegment(val startMs: Long, val endMs: Long, val energyWeight: Double)

    private const val FRAME_MS = 20L
    private const val MIN_SILENCE_GAP_MS = 160L
    private const val MIN_WORD_DURATION_MS = 90L

    fun tokenizeExact(script: String): List<String> =
        script.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    /**
     * Aligns [script] words onto [pcm16Mono] (`[0, durationMs]`), optionally guided by
     * [recognizedWords] from Vosk or another timestamped recognizer.
     */
    fun align(
        script: String,
        pcm16Mono: ByteArray,
        sampleRate: Int,
        durationMs: Long,
        recognizedWords: List<RecognizedTimedWord> = emptyList()
    ): List<TimedWord> {
        val tokens = tokenizeExact(script)
        if (tokens.isEmpty() || durationMs <= 0L) return emptyList()

        val energies = computeFrameRms(pcm16Mono, sampleRate, FRAME_MS)
        val segments = detectSpeechSegments(energies, FRAME_MS, durationMs)

        // Attempt DP alignment against recognized STT timestamps if available
        if (recognizedWords.isNotEmpty()) {
            val anchored = alignWithRecognizedAnchors(tokens, recognizedWords, segments, durationMs)
            if (anchored.size == tokens.size) return enforceMonotonicBounds(anchored, durationMs)
        }

        // Pure acoustic + syllable-weight forced alignment across active speech segments
        val acoustic = alignAcrossSpeechSegments(tokens, segments, energies, durationMs)
        return enforceMonotonicBounds(acoustic, durationMs)
    }

    /** Computes normalized `[0.0..1.0]` RMS energy for every [frameMs] window. */
    fun computeFrameRms(pcm16Mono: ByteArray, sampleRate: Int, frameMs: Long = FRAME_MS): DoubleArray {
        val totalSamples = pcm16Mono.size / 2
        if (totalSamples <= 0 || sampleRate <= 0) return DoubleArray(0)
        val samplesPerFrame = ((sampleRate * frameMs) / 1000L).toInt().coerceAtLeast(1)
        val frameCount = ((totalSamples + samplesPerFrame - 1) / samplesPerFrame).coerceAtLeast(1)
        val out = DoubleArray(frameCount)

        for (f in 0 until frameCount) {
            val start = f * samplesPerFrame
            val end = min(totalSamples, start + samplesPerFrame)
            var sumSq = 0.0
            for (i in start until end) {
                val lo = pcm16Mono[i * 2].toInt() and 0xFF
                val hi = pcm16Mono[i * 2 + 1].toInt() shl 8
                val s = (hi or lo).toShort().toDouble() / 32768.0
                sumSq += s * s
            }
            val n = (end - start).coerceAtLeast(1)
            out[f] = sqrt(sumSq / n)
        }
        return out
    }

    /** Detects contiguous active speech regions, ignoring trailing/leading noise and pauses >= 160ms. */
    fun detectSpeechSegments(
        frameRms: DoubleArray,
        frameMs: Long,
        totalDurationMs: Long
    ): List<SpeechSegment> {
        if (frameRms.isEmpty() || totalDurationMs <= 0L) {
            return listOf(SpeechSegment(0L, totalDurationMs.coerceAtLeast(1L), 1.0))
        }
        val sorted = frameRms.sorted()
        val p15 = sorted[(sorted.size * 0.15).toInt().coerceIn(0, sorted.lastIndex)]
        val p85 = sorted[(sorted.size * 0.85).toInt().coerceIn(0, sorted.lastIndex)]
        val maxRms = sorted.last()
        if (maxRms < 0.002) {
            return listOf(SpeechSegment(0L, totalDurationMs, 1.0))
        }
        val threshold = max(p15 * 2.4, p85 * 0.14).coerceIn(0.003, maxRms * 0.45)

        val active = BooleanArray(frameRms.size) { i -> frameRms[i] >= threshold }
        // Bridge short silent dips (< MIN_SILENCE_GAP_MS) inside a spoken phrase
        val maxGapFrames = (MIN_SILENCE_GAP_MS / frameMs).toInt().coerceAtLeast(1)
        var i = 0
        while (i < active.size) {
            if (!active[i]) {
                val gapStart = i
                while (i < active.size && !active[i]) i++
                val gapEnd = i
                if (gapStart > 0 && gapEnd < active.size && (gapEnd - gapStart) <= maxGapFrames) {
                    for (k in gapStart until gapEnd) active[k] = true
                }
            } else {
                i++
            }
        }

        val out = mutableListOf<SpeechSegment>()
        var idx = 0
        while (idx < active.size) {
            if (active[idx]) {
                val startFrame = idx
                var energySum = 0.0
                while (idx < active.size && active[idx]) {
                    energySum += frameRms[idx]
                    idx++
                }
                val startMs = (startFrame * frameMs).coerceIn(0L, totalDurationMs)
                val endMs = min(totalDurationMs, idx * frameMs)
                if (endMs > startMs) {
                    out += SpeechSegment(startMs, endMs, energySum.coerceAtLeast(0.01))
                }
            } else {
                idx++
            }
        }

        return if (out.isEmpty()) listOf(SpeechSegment(0L, totalDurationMs, 1.0)) else out
    }

    private fun alignWithRecognizedAnchors(
        tokens: List<String>,
        recognized: List<RecognizedTimedWord>,
        segments: List<SpeechSegment>,
        durationMs: Long
    ): List<TimedWord> {
        val n = tokens.size
        val m = recognized.size
        val normScript = tokens.map(::normalizeToken)
        val normRec = recognized.map { normalizeToken(it.word) }

        // DP matching score matrix
        val dp = Array(n + 1) { DoubleArray(m + 1) }
        for (i in 1..n) {
            for (j in 1..m) {
                val sim = tokenSimilarity(normScript[i - 1], normRec[j - 1])
                val matchScore = if (sim >= 0.45) dp[i - 1][j - 1] + sim else -1e9
                dp[i][j] = maxOf(matchScore, dp[i - 1][j] - 0.15, dp[i][j - 1] - 0.15)
            }
        }

        // Backtrack matched indices: scriptIndex -> recognizedIndex
        val matchedRecIdx = IntArray(n) { -1 }
        var i = n
        var j = m
        while (i > 0 && j > 0) {
            val sim = tokenSimilarity(normScript[i - 1], normRec[j - 1])
            val cur = dp[i][j]
            if (sim >= 0.45 && abs(cur - (dp[i - 1][j - 1] + sim)) < 1e-6) {
                matchedRecIdx[i - 1] = j - 1
                i--
                j--
            } else if (dp[i - 1][j] >= dp[i][j - 1]) {
                i--
            } else {
                j--
            }
        }

        if (matchedRecIdx.none { it >= 0 }) return emptyList()

        val result = arrayOfNulls<TimedWord>(n)
        for (idx in 0 until n) {
            val recIdx = matchedRecIdx[idx]
            if (recIdx >= 0) {
                val rec = recognized[recIdx]
                val s = rec.startMs.coerceIn(0L, durationMs)
                val e = rec.endMs.coerceIn(s + MIN_WORD_DURATION_MS, durationMs.coerceAtLeast(s + 1L))
                result[idx] = TimedWord(tokens[idx], s, e)
            }
        }

        // Fill unmatched spans proportionally between known anchor boundaries, honoring speech start/end
        val speechStart = segments.first().startMs
        val speechEnd = segments.last().endMs
        var pos = 0
        while (pos < n) {
            if (result[pos] != null) {
                pos++
                continue
            }
            val runStart = pos
            while (pos < n && result[pos] == null) pos++
            val runEnd = pos // exclusive

            val gapStartMs = if (runStart == 0) speechStart else result[runStart - 1]!!.endMs
            val gapEndMs = if (runEnd >= n) speechEnd else result[runEnd]!!.startMs
            val spanMs = (gapEndMs - gapStartMs).coerceAtLeast((runEnd - runStart) * MIN_WORD_DURATION_MS)
            val subTokens = tokens.subList(runStart, runEnd)
            val subSegments = sliceSegments(segments, gapStartMs, gapStartMs + spanMs)
            val alignedSub = alignAcrossSpeechSegments(subTokens, subSegments, DoubleArray(0), gapStartMs + spanMs, gapStartMs)
            for (k in alignedSub.indices) {
                result[runStart + k] = alignedSub[k]
            }
        }

        return result.filterNotNull()
    }

    private fun alignAcrossSpeechSegments(
        tokens: List<String>,
        segments: List<SpeechSegment>,
        frameRms: DoubleArray,
        durationMs: Long,
        baseOffsetMs: Long = 0L
    ): List<TimedWord> {
        if (tokens.isEmpty()) return emptyList()
        val activeSegs = segments.ifEmpty { listOf(SpeechSegment(baseOffsetMs, durationMs, 1.0)) }
        val totalSpeechMs = activeSegs.sumOf { (it.endMs - it.startMs).coerceAtLeast(1L) }.toDouble()
        val weights = tokens.map(::syllableWeight)
        val totalWeight = weights.sum().coerceAtLeast(1.0)

        fun mapSpeechOffsetToRealMs(speechOffsetMs: Double): Long {
            var remaining = speechOffsetMs.coerceIn(0.0, totalSpeechMs)
            for (seg in activeSegs) {
                val segLen = (seg.endMs - seg.startMs).coerceAtLeast(1L).toDouble()
                if (remaining <= segLen) {
                    return (seg.startMs + remaining).roundToLong()
                }
                remaining -= segLen
            }
            return activeSegs.last().endMs
        }

        val out = ArrayList<TimedWord>(tokens.size)
        var weightAcc = 0.0
        for (idx in tokens.indices) {
            val wStartFrac = weightAcc / totalWeight
            weightAcc += weights[idx]
            val wEndFrac = weightAcc / totalWeight

            var startMs = mapSpeechOffsetToRealMs(wStartFrac * totalSpeechMs)
            var endMs = mapSpeechOffsetToRealMs(wEndFrac * totalSpeechMs)

            // Snap non-boundary transitions slightly toward local acoustic energy valleys
            if (idx > 0 && frameRms.isNotEmpty()) {
                startMs = snapToEnergyValley(startMs, frameRms, FRAME_MS, out.last().startMs + 40L, endMs - 40L)
            }
            if (endMs <= startMs) endMs = startMs + MIN_WORD_DURATION_MS
            out += TimedWord(tokens[idx], startMs, endMs)
        }
        return out
    }

    private fun snapToEnergyValley(
        nominalMs: Long,
        frameRms: DoubleArray,
        frameMs: Long,
        minMs: Long,
        maxMs: Long
    ): Long {
        if (maxMs <= minMs || frameRms.isEmpty()) return nominalMs
        val searchRadiusMs = 80L
        val fromMs = max(minMs, nominalMs - searchRadiusMs)
        val toMs = min(maxMs, nominalMs + searchRadiusMs)
        val fromFrame = (fromMs / frameMs).toInt().coerceIn(0, frameRms.lastIndex)
        val toFrame = (toMs / frameMs).toInt().coerceIn(fromFrame, frameRms.lastIndex)
        var bestFrame = ((nominalMs / frameMs).toInt()).coerceIn(fromFrame, toFrame)
        var bestVal = frameRms[bestFrame]
        for (f in fromFrame..toFrame) {
            if (frameRms[f] < bestVal) {
                bestVal = frameRms[f]
                bestFrame = f
            }
        }
        return (bestFrame * frameMs).coerceIn(minMs, maxMs)
    }

    private fun sliceSegments(segments: List<SpeechSegment>, startMs: Long, endMs: Long): List<SpeechSegment> {
        val clipped = segments.mapNotNull { seg ->
            val s = max(seg.startMs, startMs)
            val e = min(seg.endMs, endMs)
            if (e > s) SpeechSegment(s, e, seg.energyWeight) else null
        }
        return if (clipped.isNotEmpty()) clipped else listOf(SpeechSegment(startMs, max(endMs, startMs + 1L), 1.0))
    }

    private fun enforceMonotonicBounds(words: List<TimedWord>, durationMs: Long): List<TimedWord> {
        if (words.isEmpty()) return emptyList()
        val safeDur = durationMs.coerceAtLeast(words.size * 20L)
        val out = ArrayList<TimedWord>(words.size)
        var cursor = 0L
        for (idx in words.indices) {
            val w = words[idx]
            val remainingMin = (words.size - 1 - idx) * 20L
            val s = w.startMs.coerceIn(cursor, (safeDur - remainingMin - 20L).coerceAtLeast(cursor))
            val minEnd = (s + 20L).coerceAtMost(safeDur - remainingMin)
            val e = if (idx == words.lastIndex) maxOf(w.endMs, minEnd).coerceAtMost(safeDur)
            else w.endMs.coerceIn(minEnd, (safeDur - remainingMin).coerceAtLeast(minEnd))
            out += w.copy(startMs = s, endMs = maxOf(e, s + 1L))
            cursor = out.last().endMs
        }
        return out
    }

    internal fun syllableWeight(word: String): Double {
        val clean = word.filter { it.isLetterOrDigit() }
        if (clean.isEmpty()) return 1.0
        var vowels = 0
        var prevVowel = false
        for (ch in clean.lowercase(Locale.ROOT)) {
            val isV = ch in "aeiouy\u0905\u0906\u0907\u0908\u0909\u090A\u090F\u0910\u0913\u0914\u093E\u093F\u0940\u0941\u0942\u0947\u0948\u094B\u094C"
            if (isV && !prevVowel) vowels++
            prevVowel = isV
        }
        return (vowels.coerceAtLeast(1) * 1.4) + (clean.length * 0.35)
    }

    internal fun normalizeToken(token: String): String =
        token.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    internal fun tokenSimilarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val dist = levenshtein(a, b)
        val maxLen = max(a.length, b.length)
        return (1.0 - dist.toDouble() / maxLen.toDouble()).coerceIn(0.0, 1.0)
    }

    private fun levenshtein(a: String, b: String): Int {
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            cur.copyInto(prev)
        }
        return prev[b.length]
    }
}
