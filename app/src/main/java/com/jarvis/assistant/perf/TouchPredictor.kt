package com.jarvis.assistant.perf

import android.content.Context
import android.os.Build
import android.view.MotionEvent
import androidx.annotation.RequiresApi

/**
 * Where the finger is about to be, a few milliseconds ahead of the last real touch sample.
 *
 * Uses Android 14's system [android.view.MotionPredictor]. On older phones, or when the system gives no prediction,
 * [predict] returns false and callers keep using the real position, so nothing ever jumps or breaks.
 */
class TouchPredictor(context: Context) {
    private val impl: Api34Predictor? =
        if (Build.VERSION.SDK_INT >= 34) runCatching { Api34Predictor(context.applicationContext) }.getOrNull() else null

    /** Predicted raw screen position, filled by [predict]. */
    var x = 0f
        private set
    var y = 0f
        private set

    fun record(event: MotionEvent) {
        try { impl?.record(event) } catch (_: Throwable) { }
    }

    /** True when [x] and [y] hold a prediction for roughly one frame ahead. */
    fun predict(aheadMs: Long = 8L): Boolean {
        val api = impl ?: return false
        return try {
            api.predict(System.nanoTime() + aheadMs * 1_000_000L, this)
        } catch (_: Throwable) { false }
    }

    internal fun set(px: Float, py: Float) { x = px; y = py }

    @RequiresApi(34)
    private class Api34Predictor(context: Context) {
        private val predictor = android.view.MotionPredictor(context)

        fun record(event: MotionEvent) = predictor.record(event)

        fun predict(timeNanos: Long, out: TouchPredictor): Boolean {
            val predicted = predictor.predict(timeNanos) ?: return false
            return try {
                out.set(predicted.rawX, predicted.rawY)
                true
            } finally {
                predicted.recycle()
            }
        }
    }
}
