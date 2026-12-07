package com.jarvis.assistant.ui.chat

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Gemini 4 Carbon Streaming Output Choreography:
 * - Tracks settled word frontier so inline Markdown closures (**bold**, lists, code extraction)
 *   never misalign or dim settled words.
 * - Newly streamed word clusters materialize swiftly through a luminous theme harmonic into crisp ink.
 * - Features a custom concave 4-point Gemini Carbon Star Caret that breathes and micro-rotates gently at
 *   the tip of live output, dissolving cleanly via [finish].
 */
object StreamFade {

    private const val KEY = 0x4A4C5346 // "JLSF"
    private const val MAX_SPANS = 56
    private const val FADE_MS = 270L
    private const val MAX_CHUNK_WORDS = 160

    private class Range(
        val wordStart: Int,
        val wordEnd: Int,
        var start: Int,
        var end: Int,
        val startAt: Long,
        val dur: Long
    )

    /** A new word cluster blossoms cleanly through a theme harmonic into crisp reading ink. */
    private class FadeSpan(
        val range: Range,
        val accent: Int,
        val secondary: Int
    ) : CharacterStyle(), UpdateAppearance {
        var alpha = 0f
        override fun updateDrawState(tp: TextPaint) {
            if (alpha >= 1f) return
            val harmonic = ColorUtils.blendARGB(secondary, accent, (alpha * 1.35f).coerceIn(0f, 1f))
            val glowWeight = ((1f - alpha) * 0.78f).coerceIn(0f, 1f)
            val ink = ColorUtils.blendARGB(tp.color, harmonic, glowWeight)
            val easedAlpha = (0.18f + 0.82f * alpha).coerceIn(0f, 1f)
            tp.color = ColorUtils.setAlphaComponent(ink, (Color.alpha(tp.color) * easedAlpha).toInt().coerceIn(0, 255))
        }
    }

    /**
     * Gemini 4 Carbon 4-point concave sparkle caret with dual radial aura.
     * Pre-allocates its [Path] so drawing per animation frame creates zero garbage.
     */
    private class CaretSpan(
        private val accent: Int,
        private val secondary: Int,
        private val density: Float,
        private val paint: Paint,
        private val starPath: Path
    ) : ReplacementSpan() {
        var pulse = 1f
        var rotDeg = 0f

        override fun getSize(p: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int =
            (15f * density).toInt()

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
            val cx = x + 7.5f * density
            val outerR = 5.2f * density * (0.86f + 0.18f * pulse)
            val innerR = outerR * 0.30f

            // Outer breathing Carbon harmonic aura
            paint.style = Paint.Style.FILL
            paint.color = ColorUtils.setAlphaComponent(secondary, (46 * pulse).toInt().coerceIn(0, 255))
            canvas.drawCircle(cx, cy, outerR * 1.45f, paint)
            paint.color = ColorUtils.setAlphaComponent(accent, (80 * pulse).toInt().coerceIn(0, 255))
            canvas.drawCircle(cx, cy, outerR * 0.95f, paint)

            // Crisp 4-point concave Carbon star core
            starPath.reset()
            val steps = 20
            val rotRad = Math.toRadians(rotDeg.toDouble()).toFloat()
            for (i in 0 until steps) {
                val a = (i.toFloat() / steps) * (2f * PI.toFloat())
                val r = CarbonMotionMath.starContourRadius(a, outerR, innerR)
                val ra = a + rotRad
                val px = cx + cos(ra) * r
                val py = cy + sin(ra) * r
                if (i == 0) starPath.moveTo(px, py) else starPath.lineTo(px, py)
            }
            starPath.close()

            paint.color = ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(accent, secondary, 0.28f * pulse),
                (215 + 40 * pulse).toInt().coerceIn(0, 255)
            )
            canvas.drawPath(starPath, paint)
        }
    }

    private class State {
        var settledWords = 0
        var interval = 120f
        var lastChunkAt = 0L
        var active = false
        var ranges = ArrayList<Range>()
        val spans = ArrayList<FadeSpan>()
        val caretPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val caretStarPath = Path()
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
            s.alpha = CarbonMotionMath.carbonEaseOut(t)
            if (t < 1f) anyFading = true
        }
        st.caret?.let { c ->
            c.pulse = 0.5f + 0.5f * sin(2.0 * PI * ((now % 1100L) / 1100.0)).toFloat()
            c.rotDeg = ((now % 3600L) / 3600f) * 90f
        }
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
            st.interval = st.interval * 0.6f + (now - st.lastChunkAt).coerceIn(32L, 420L).toFloat() * 0.4f
        }
        st.lastChunkAt = now

        val out = SpannableStringBuilder(rendered)
        st.spans.clear()

        val allTokens = tokenizeWords(rendered)
        val totalWords = allTokens.size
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
            val spread = (st.interval * 0.85f).coerceIn(70f, 300f)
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

        val caret = CaretSpan(accent, secondary, tv.resources.displayMetrics.density, st.caretPaint, st.caretStarPath)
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
