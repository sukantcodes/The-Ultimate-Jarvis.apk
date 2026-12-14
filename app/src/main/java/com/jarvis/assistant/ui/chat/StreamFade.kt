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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Buttery Liquid-Ink Streaming Choreography (0.6x Default Cadence, Zero Layout Reflow):
 * - Tracks settled word frontier so inline Markdown closures (**bold**, lists, code extraction)
 *   never misalign or dim settled words.
 * - Newly streamed word slices melt smoothly from soft luminance through a subtle dual-tone theme
 *   harmonic into crisp reading ink using quintic Carbon deceleration.
 * - Features a luminous breathing editorial pill caret with a soft theme halo at the tip of live output,
 *   dissolving cleanly via [finish].
 */
object StreamFade {

    private const val KEY = 0x4A4C5346 // "JLSF"
    private const val MAX_SPANS = 64
    private const val BASE_FADE_MS = 340L
    private const val MAX_CHUNK_WORDS = 180

    /**
     * Smooth reveal cadence multiplier (default 0.6x buttery flow).
     * Can be adjusted dynamically inside the app to match model token speed.
     */
    @Volatile
    var speedMultiplier: Float = 0.85f

    private fun effectiveFadeMs(): Long {
        val scale = speedMultiplier.coerceIn(0.35f, 2.2f)
        // Lower speedMultiplier -> gentler, slightly longer liquid-ink bloom
        return (BASE_FADE_MS / scale).toLong().coerceIn(180L, 560L)
    }

    private class Range(
        val wordStart: Int,
        val wordEnd: Int,
        var start: Int,
        var end: Int,
        val startAt: Long,
        val dur: Long
    )

    /** A new word cluster melts smoothly through a dual-tone theme harmonic into crisp reading ink. */
    private class FadeSpan(
        val range: Range,
        val accent: Int,
        val secondary: Int
    ) : CharacterStyle(), UpdateAppearance {
        var alpha = 0f
        override fun updateDrawState(tp: TextPaint) {
            if (alpha >= 1f) return
            val inv = 1f - alpha
            val harmonic = ColorUtils.blendARGB(accent, secondary, (alpha * 0.65f).coerceIn(0f, 1f))
            val glowWeight = (inv * 0.28f).coerceIn(0f, 1f)
            val ink = ColorUtils.blendARGB(tp.color, harmonic, glowWeight)
            // Floor at 0.32: freshly streamed words are dimmed, never ghosted away. At the old
            // 0.08 floor a stalled tick left whole paragraphs effectively invisible ("heading only").
            val easedAlpha = (0.32f + 0.68f * alpha).coerceIn(0f, 1f)
            tp.color = ColorUtils.setAlphaComponent(ink, (Color.alpha(tp.color) * easedAlpha).toInt().coerceIn(0, 255))
        }
    }

    /**
     * Luminous editorial pill caret with a soft ambient glow halo that breathes gently at the tip of live output.
     */
    private class CaretSpan(
        private val accent: Int,
        private val secondary: Int,
        private val density: Float,
        private val paint: Paint,
        @Suppress("unused") private val starPath: Path
    ) : ReplacementSpan() {
        var pulse = 1f

        override fun getSize(p: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int =
            (10f * density).toInt()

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
            val fm = p.fontMetrics
            val barTop = y + fm.ascent * 0.78f
            val barBottom = (y + fm.descent * 0.35f).coerceAtLeast(barTop + 10.5f * density)
            val barW = 2.5f * density
            val cx = x + 4.8f * density
            val liveColor = ColorUtils.blendARGB(accent, secondary, 0.35f * pulse)
            val a = (0.40f + 0.58f * pulse).coerceIn(0f, 1f)

            paint.style = Paint.Style.FILL
            // Soft outer halo (zero blur cost)
            val haloPad = 2.2f * density
            paint.color = ColorUtils.setAlphaComponent(liveColor, (52 * a).toInt().coerceIn(0, 255))
            canvas.drawRoundRect(
                cx - barW / 2f - haloPad,
                barTop - haloPad * 0.6f,
                cx + barW / 2f + haloPad,
                barBottom + haloPad * 0.6f,
                (barW + haloPad * 2f) / 2f,
                (barW + haloPad * 2f) / 2f,
                paint
            )
            // Crisp liquid-ink pill core
            paint.color = ColorUtils.setAlphaComponent(liveColor, (255 * a).toInt().coerceIn(0, 255))
            canvas.drawRoundRect(
                cx - barW / 2f,
                barTop,
                cx + barW / 2f,
                barBottom,
                barW / 2f,
                barW / 2f,
                paint
            )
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
            val period = (1250L / speedMultiplier.coerceIn(0.4f, 2.0f)).toLong().coerceIn(700L, 2200L)
            c.pulse = 0.5f + 0.5f * sin(2.0 * PI * ((now % period) / period.toDouble())).toFloat()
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
            st.interval = st.interval * 0.65f + (now - st.lastChunkAt).coerceIn(28L, 420L).toFloat() * 0.35f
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
        val fadeMs = effectiveFadeMs()
        if (prevWords > 0 && newWordCount in 1..MAX_CHUNK_WORDS) {
            val group = max(1, ceil(newWordCount / MAX_SPANS.toDouble()).toInt())
            val groups = ceil(newWordCount / group.toDouble()).toInt()
            val spread = (st.interval * 0.90f).coerceIn(65f, 340f)
            val per = spread / groups
            for (g in 0 until groups) {
                val wStart = prevWords + g * group
                val wEnd = min(totalWords - 1, prevWords + g * group + group - 1)
                val startChar = allTokens[wStart][0]
                val endChar = allTokens[wEnd][1]
                if (endChar > startChar) {
                    remapped.add(Range(wStart, wEnd, startChar, endChar, now + (g * per).toLong(), fadeMs))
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
        out.append('​')
        out.setSpan(caret, len, len + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        st.caret = caret
        st.settledWords = totalWords

        update(st, now)
        st.settleTask?.let { tv.removeCallbacks(it) }
        // Hard guarantee: every span is fully settled at most 1.2s after the last chunk,
        // even if the animation tick loop stalls (detach, quiet, recycle races).
        tv.postDelayed(settleRunnable(st), 1200L)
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
