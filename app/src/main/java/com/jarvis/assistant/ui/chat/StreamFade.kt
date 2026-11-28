package com.jarvis.assistant.ui.chat

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.ReplacementSpan
import android.text.style.UpdateAppearance
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Ultra-fluid streaming output choreography:
 * - Tracks settled word frontier rather than brittle raw character indices, so inline Markdown closures
 *   (**bold**, lists, code extraction) never misalign or dim previously settled text.
 * - New word clusters bloom softly from the active secondary/accent harmonic into crisp ink.
 * - A shared, allocation-free orbital halo caret pulses organically at the tip of live output and
 *   cleanly dissolves via [finish] (canceling both animation loop and settle timeout).
 */
object StreamFade {

    private const val KEY = 0x4A4C5346 // "JLSF"
    private const val MAX_SPANS = 56
    private const val FADE_MS = 380L
    private const val MAX_CHUNK_WORDS = 160

    private class Range(
        val wordStart: Int,
        val wordEnd: Int,
        var start: Int,
        var end: Int,
        val startAt: Long,
        val dur: Long
    )

    /** A new word cluster blossoms through a brief theme harmonic into crisp reading ink. */
    private class FadeSpan(
        val range: Range,
        val accent: Int,
        val secondary: Int
    ) : CharacterStyle(), UpdateAppearance {
        var alpha = 0f
        override fun updateDrawState(tp: TextPaint) {
            if (alpha >= 1f) return
            val harmonic = ColorUtils.blendARGB(secondary, accent, (alpha * 1.4f).coerceIn(0f, 1f))
            val glowWeight = ((1f - alpha) * 0.85f).coerceIn(0f, 1f)
            val ink = ColorUtils.blendARGB(tp.color, harmonic, glowWeight)
            val easedAlpha = (0.12f + 0.88f * alpha).coerceIn(0f, 1f)
            tp.color = ColorUtils.setAlphaComponent(ink, (Color.alpha(tp.color) * easedAlpha).toInt().coerceIn(0, 255))
        }
    }

    private class CaretSpan(
        private val accent: Int,
        private val secondary: Int,
        private val density: Float,
        private val paint: Paint
    ) : ReplacementSpan() {
        var pulse = 1f
        override fun getSize(p: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int =
            (13f * density).toInt()

        override fun draw(
            canvas: Canvas,
            text: CharSequence?,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            p: Paint
        ) {
            val cy = y + p.fontMetrics.ascent * 0.36f
            val r = 3.5f * density * (0.84f + 0.16f * pulse)
            val cx = x + 6.5f * density
            // Outer breathing harmonic aura
            paint.style = Paint.Style.FILL
            paint.color = ColorUtils.setAlphaComponent(secondary, (52 * pulse).toInt().coerceIn(0, 255))
            canvas.drawCircle(cx, cy, r * 2.15f, paint)
            // Soft mid glow
            paint.color = ColorUtils.setAlphaComponent(accent, (88 * pulse).toInt().coerceIn(0, 255))
            canvas.drawCircle(cx, cy, r * 1.45f, paint)
            // Bright liquid core
            paint.color = ColorUtils.setAlphaComponent(accent, (185 + 70 * pulse).toInt().coerceIn(0, 255))
            canvas.drawCircle(cx, cy, r, paint)
        }
    }

    private class State {
        var settledWords = 0
        var interval = 135f
        var lastChunkAt = 0L
        var active = false
        var ranges = ArrayList<Range>()
        val spans = ArrayList<FadeSpan>()
        val caretPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        var caret: CaretSpan? = null
        var settleTask: Runnable? = null
        var tv: TextView? = null
        val tick = object : Runnable {
            override fun run() {
                val view = tv ?: return
                if (!active) return
                if (!view.isAttachedToWindow || !view.isShown) {
                    settle(this@State)
                    return
                }
                val stillAnimating = update(this@State, SystemClock.uptimeMillis())
                view.invalidate()
                if (stillAnimating || stCaretVisible(this@State)) {
                    view.postOnAnimation(this)
                } else {
                    active = false
                }
            }
        }
    }

    private fun stCaretVisible(st: State): Boolean = st.caret != null

    private fun state(tv: TextView): State {
        val existing = tv.getTag(KEY) as? State
        if (existing != null) return existing
        return State().also { st ->
            st.tv = tv
            tv.setTag(KEY, st)
            tv.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: android.view.View) {}
                override fun onViewDetachedFromWindow(v: android.view.View) { settle(st) }
            })
        }
    }

    private fun settle(st: State) {
        for (s in st.spans) s.alpha = 1f
        st.active = false
        st.tv?.let { view ->
            view.removeCallbacks(st.tick)
            st.settleTask?.let { view.removeCallbacks(it) }
            view.invalidate()
        }
    }

    private fun update(st: State, now: Long): Boolean {
        var anyFading = false
        for (s in st.spans) {
            val t = ((now - s.range.startAt).toFloat() / s.range.dur).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t) * (1f - t)
            s.alpha = eased
            if (t < 1f) anyFading = true
        }
        st.caret?.pulse = 0.5f + 0.5f * sin(2.0 * PI * ((now % 1180L) / 1180.0)).toFloat()
        return anyFading
    }

    private fun tokenizeWords(seq: CharSequence): ArrayList<IntArray> {
        val tokens = ArrayList<IntArray>()
        var i = 0
        val n = seq.length
        while (i < n) {
            while (i < n && seq[i].isWhitespace()) i++
            if (i >= n) break
            val start = i
            while (i < n && !seq[i].isWhitespace()) i++
            var end = i
            while (end < n && seq[end].isWhitespace()) end++
            tokens.add(intArrayOf(start, end))
        }
        return tokens
    }

    fun apply(tv: TextView, rendered: CharSequence, streaming: Boolean): CharSequence {
        if (!streaming || !GlassMotion.animationsOn(tv)) {
            finish(tv)
            return rendered
        }
        val st = state(tv)
        val now = SystemClock.uptimeMillis()
        val len = rendered.length
        if (st.lastChunkAt != 0L) {
            st.interval = st.interval * 0.6f + (now - st.lastChunkAt).coerceIn(38L, 520L).toFloat() * 0.4f
        }
        st.lastChunkAt = now

        val out = SpannableStringBuilder(rendered)
        st.spans.clear()

        val allTokens = tokenizeWords(rendered)
        val totalWords = allTokens.size
        // Remap surviving in-flight word ranges cleanly onto current word boundaries
        val remapped = ArrayList<Range>()
        for (r in st.ranges) {
            if (now < r.startAt + r.dur && r.wordStart < totalWords) {
                val safeWordEnd = r.wordEnd.coerceIn(r.wordStart, totalWords - 1)
                val safeStart = allTokens[r.wordStart][0].coerceAtMost(len)
                val safeEnd = allTokens[safeWordEnd][1].coerceIn(safeStart, len)
                if (safeEnd > safeStart) {
                    remapped.add(Range(r.wordStart, safeWordEnd, safeStart, safeEnd, r.startAt, r.dur))
                }
            }
        }
        val prevWords = st.settledWords.coerceAtMost(totalWords)
        val newWordCount = totalWords - prevWords
        if (prevWords > 0 && newWordCount in 1..MAX_CHUNK_WORDS) {
            val group = max(1, ceil(newWordCount / MAX_SPANS.toDouble()).toInt())
            val groups = ceil(newWordCount / group.toDouble()).toInt()
            val spread = (st.interval * 0.92f).coerceIn(85f, 380f)
            val per = spread / groups
            for (g in 0 until groups) {
                val wStart = prevWords + g * group
                val wEnd = min(totalWords - 1, prevWords + g * group + group - 1)
                val startChar = allTokens[wStart][0]
                val endChar = allTokens[wEnd][1]
                if (endChar > startChar) {
                    remapped.add(Range(wStart, wEnd, startChar, endChar, now + (g * per).toLong(), FADE_MS))
                }
            }
        }
        st.ranges = remapped

        val accent = ChatThemeColors.accent(tv.context)
        val secondary = ChatThemeColors.secondary(tv.context)
        for (r in remapped) {
            if (r.end <= r.start || r.end > out.length) continue
            val span = FadeSpan(r, accent, secondary)
            out.setSpan(span, r.start, r.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            st.spans.add(span)
        }

        val caret = CaretSpan(accent, secondary, tv.resources.displayMetrics.density, st.caretPaint)
        out.append('\u200B')
        out.setSpan(caret, len, len + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        st.caret = caret
        st.settledWords = totalWords

        update(st, now)
        st.settleTask?.let { tv.removeCallbacks(it) }
        tv.postDelayed(settleRunnable(st), 1500L)
        if (!st.active) {
            st.active = true
            tv.postOnAnimation(st.tick)
        }
        return out
    }

    private fun settleRunnable(st: State): Runnable = st.settleTask ?: Runnable {
        for (s in st.spans) s.alpha = 1f
        st.active = false
        st.tv?.let { view ->
            view.removeCallbacks(st.tick)
            view.invalidate()
        }
    }.also { st.settleTask = it }

    /** Stops the effect on [tv] cleanly (removes both loop callback and settle timeout). */
    fun finish(tv: TextView) {
        val st = tv.getTag(KEY) as? State ?: return
        for (s in st.spans) s.alpha = 1f
        st.active = false
        tv.removeCallbacks(st.tick)
        st.settleTask?.let { tv.removeCallbacks(it) }
        st.ranges = ArrayList()
        st.spans.clear()
        st.caret = null
        st.settledWords = 0
        st.lastChunkAt = 0L
    }
}
