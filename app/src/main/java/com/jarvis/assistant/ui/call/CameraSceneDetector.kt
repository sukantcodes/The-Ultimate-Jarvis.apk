package com.jarvis.assistant.ui.call

import android.graphics.BitmapFactory
import kotlin.math.abs

/**
 * Lightweight camera scene-change detector (Section I).
 *
 * Replaces blind time-based camera pestering with an actual downsampled 8x8 luminance delta
 * check so Jarvis reacts only when the user actually shows a new object, person, or view.
 * Cooldown prevents spamming reactions during handheld motion.
 */
class CameraSceneDetector(
    private val changeThreshold: Float = DEFAULT_CHANGE_THRESHOLD,
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS
) {
    private var previousSignature: IntArray? = null
    private var lastReactionAtMs: Long = 0L

    /** Evaluates raw JPEG bytes and returns true only on a meaningful scene change past cooldown. */
    fun hasMeaningfulChange(jpegBytes: ByteArray, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (jpegBytes.isEmpty()) return false
        val sig = computeLuminanceGrid(jpegBytes) ?: return false
        return evaluateSignature(sig, nowMs)
    }

    /** Pure-JVM signature evaluation so tests can verify scene delta & cooldown deterministically. */
    internal fun evaluateSignature(signature: IntArray, nowMs: Long): Boolean {
        val prev = previousSignature
        previousSignature = signature
        if (prev == null || prev.size != signature.size) {
            // Baseline first frame without reacting immediately to initial dark/blurry exposure.
            return false
        }
        var sumAbsDiff = 0L
        for (i in signature.indices) {
            sumAbsDiff += abs(signature[i] - prev[i])
        }
        val meanDiffNorm = (sumAbsDiff.toFloat() / signature.size.toFloat()) / 255f
        if (meanDiffNorm < changeThreshold) return false
        if (nowMs - lastReactionAtMs < cooldownMs) return false
        lastReactionAtMs = nowMs
        return true
    }

    fun reset() {
        previousSignature = null
        lastReactionAtMs = 0L
    }

    private fun computeLuminanceGrid(jpegBytes: ByteArray): IntArray? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 64 || bounds.outHeight / sample > 64) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts) ?: return null
        val grid = IntArray(64)
        val w = bmp.width.coerceAtLeast(1)
        val h = bmp.height.coerceAtLeast(1)
        for (gy in 0 until 8) {
            val py = ((gy + 0.5f) * h / 8f).toInt().coerceIn(0, h - 1)
            for (gx in 0 until 8) {
                val px = ((gx + 0.5f) * w / 8f).toInt().coerceIn(0, w - 1)
                val c = bmp.getPixel(px, py)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                grid[gy * 8 + gx] = (r * 3 + g * 6 + b) / 10
            }
        }
        bmp.recycle()
        grid
    }.getOrNull()

    companion object {
        const val DEFAULT_CHANGE_THRESHOLD = 0.14f
        const val DEFAULT_COOLDOWN_MS = 12_000L
    }
}
