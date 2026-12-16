package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The "working" indicator: a flowing scan-line glyph, a serene status verb and a tabular elapsed counter.
 *
 * - Left glyph: a stack of short horizontal scan bars whose lengths ripple outward from the centre like a
 *   sonar ping, tinted with a theme gradient that slides left to right.
 * - Centre: cross-fading verbs with a soft light sweep across the text.
 * - Right: a breathing live node inside a quiet capsule with the elapsed seconds.
 *
 * Zero allocations in `onDraw`, honours the system animation preference via [GlassMotion], and reads every
 * colour from the active theme through [ChatThemeColors].
 */
class ThinkingIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Epoch millis the reply started; elapsed time is derived so it survives ViewHolder recycling. */
    var startTimeMs: Long = System.currentTimeMillis()

    /** Smooth cadence multiplier (default 1.0x; adaptable to model speed). */
    var speedMultiplier: Float = 1.0f
        set(value) {
            field = value.coerceIn(0.25f, 2.5f)
        }

    private val density = resources.displayMetrics.density
    private var accent = ChatThemeColors.accent(context)
    private var secondary = ChatThemeColors.secondary(context)
    private var highlight = ChatThemeColors.textPrimary(context)
    private var baseText = ChatThemeColors.textSecondary(context)
    private val verbs = arrayOf(
        "Thinking",
        "Mapping context",
        "Reasoning",
        "Synthesizing",
        "Drafting reply"
    )

    private val barCount = 5

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, resources.displayMetrics)
        typeface = com.jarvis.assistant.util.JarvisFonts.medium
        color = baseText
    }
    private val timerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11.5f, resources.displayMetrics)
        typeface = com.jarvis.assistant.util.JarvisFonts.mono
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.85f * density
    }

    private var barShader: LinearGradient? = null
    private var shimmerShader: LinearGradient? = null
    private val shimmerMatrix = android.graphics.Matrix()

    private var running = false
    private var reduced = false
    private var t0 = 0L
    private var now = 0L

    init {
        contentDescription = "JARVIS is thinking"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun refreshColors() {
        val nextAccent = ChatThemeColors.accent(context)
        val nextSecondary = ChatThemeColors.secondary(context)
        val nextHighlight = ChatThemeColors.textPrimary(context)
        val nextBase = ChatThemeColors.textSecondary(context)
        if (nextAccent != accent || nextSecondary != secondary || nextHighlight != highlight || nextBase != baseText) {
            accent = nextAccent
            secondary = nextSecondary
            highlight = nextHighlight
            baseText = nextBase
            barShader = null
            shimmerShader = null
            textPaint.color = baseText
            invalidate()
        }
    }

    private val frame = object : Runnable {
        override fun run() {
            if (!running || !isAttachedToWindow || !isShown) {
                running = false
                return
            }
            now = System.currentTimeMillis()
            invalidate()
            postOnAnimation(this)
        }
    }

    private fun syncRunning() {
        if (!isAttachedToWindow || !isShown) {
            stop()
            return
        }
        refreshColors()
        reduced = !GlassMotion.animationsOn(this)
        if (t0 <= 0L) t0 = startTimeMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        now = System.currentTimeMillis()
        if (reduced) {
            stop()
            invalidate()
            return
        }
        if (!running) {
            running = true
            postOnAnimation(frame)
        }
    }

    private fun stop() {
        running = false
        removeCallbacks(frame)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (t0 <= 0L) t0 = startTimeMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        syncRunning()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) syncRunning() else stop()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isShown) syncRunning() else stop()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (38f * density).toInt()
        val w = (280f * density).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val rawT = (now - t0).toFloat().coerceAtLeast(0f)
        val t = rawT * speedMultiplier
        val cy = height / 2f
        val glyphH = 20f * density
        val glyphW = 22f * density
        val gcx = 4f * density + glyphW / 2f
        val intro = if (reduced) 1f else CarbonMotionMath.carbonEaseOut((rawT / 340f).coerceIn(0f, 1f))
        val breath = if (reduced) 0.5f else 0.5f + 0.5f * sin(t / 620f)

        // 1. Scan-bar glyph: bars ripple outward from the centre like a sonar ping.
        if (barShader == null) {
            barShader = LinearGradient(
                gcx - glyphW / 2f, 0f, gcx + glyphW / 2f, 0f,
                intArrayOf(accent, ColorUtils.blendARGB(accent, secondary, 0.55f), secondary),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        barPaint.shader = barShader
        barPaint.style = Paint.Style.FILL
        val barGap = glyphH / barCount
        val barThick = max(1.6f * density, barGap * 0.34f)
        for (i in 0 until barCount) {
            val center = (barCount - 1) / 2f
            val dist = kotlin.math.abs(i - center)
            val phase = ((t / 900f) - dist * 0.22f)
            val wave = if (reduced) 0.5f else 0.5f + 0.5f * sin(phase * 2f * PI.toFloat())
            val len = glyphW * (0.32f + 0.68f * wave) * intro
            val y = cy - glyphH / 2f + barGap * i + barGap / 2f
            barPaint.alpha = ((0.35f + 0.65f * wave) * intro * 255f).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(gcx - len / 2f, y - barThick / 2f, gcx + len / 2f, y + barThick / 2f, barThick / 2f, barThick / 2f, barPaint)
        }
        barPaint.shader = null

        // 2. Elapsed capsule on the trailing side.
        val secs = max(0L, (System.currentTimeMillis() - startTimeMs) / 1000L)
        val timerLabel = "${secs}s"
        val timerTw = timerPaint.measureText(timerLabel)
        val pillPadH = 8f * density
        val pillH = 20f * density
        val dotSpace = 7f * density
        val pillW = timerTw + pillPadH * 2f + dotSpace
        val contentX = gcx + glyphW / 2f + 12f * density
        val timerX = (width - pillW - 2f * density).coerceAtLeast(contentX + 40f * density)

        // 3. Status verb with a light sweep.
        val verbPeriod = 2800f
        val verbIndex = ((t / verbPeriod).toInt()) % verbs.size
        val verbText = "${verbs[verbIndex]}…"
        val phaseMs = t % verbPeriod
        val verbAlpha = if (reduced) 1f else min(1f, min(phaseMs / 320f, (verbPeriod - phaseMs) / 320f)).coerceIn(0f, 1f)
        val verbY = cy - (textPaint.ascent() + textPaint.descent()) / 2f
        val maxVerbW = (timerX - contentX - 10f * density).coerceAtLeast(36f * density)
        val tw = textPaint.measureText(verbText)

        if (shimmerShader == null) {
            val shimmerPeak = ColorUtils.blendARGB(highlight, accent, 0.35f)
            shimmerShader = LinearGradient(
                0f, 0f, 96f * density, 0f,
                intArrayOf(baseText, shimmerPeak, baseText),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.save()
        canvas.clipRect(contentX, 0f, contentX + maxVerbW, height.toFloat())
        if (!reduced && shimmerShader != null) {
            val sweepPos = contentX - 96f * density + ((t % 1900f) / 1900f) * (maxVerbW + 192f * density)
            shimmerMatrix.setTranslate(sweepPos, 0f)
            shimmerShader?.setLocalMatrix(shimmerMatrix)
            textPaint.shader = shimmerShader
        } else {
            textPaint.shader = null
            textPaint.color = baseText
        }
        textPaint.alpha = (255 * verbAlpha * (0.76f + 0.24f * breath) * intro).toInt().coerceIn(0, 255)
        canvas.drawText(verbText, contentX, verbY, textPaint)
        canvas.restore()

        // 4. Capsule around the live node + timer.
        val pillTop = cy - pillH / 2f
        val pillDrawX = min(contentX + tw + 12f * density, timerX)
        pillPaint.color = ColorUtils.setAlphaComponent(accent, (16 * intro).toInt().coerceIn(0, 255))
        canvas.drawRoundRect(pillDrawX, pillTop, pillDrawX + pillW, pillTop + pillH, pillH / 2f, pillH / 2f, pillPaint)
        pillStrokePaint.color = ColorUtils.setAlphaComponent(accent, (64 * intro).toInt().coerceIn(0, 255))
        canvas.drawRoundRect(pillDrawX, pillTop, pillDrawX + pillW, pillTop + pillH, pillH / 2f, pillH / 2f, pillStrokePaint)

        val dotR = 2.0f * density
        val dotCx = pillDrawX + pillPadH + dotR * 0.6f
        pillPaint.color = ColorUtils.setAlphaComponent(accent, (120 + 120 * breath).toInt().coerceIn(0, 255))
        canvas.drawCircle(dotCx, cy, dotR, pillPaint)

        timerPaint.color = ColorUtils.setAlphaComponent(accent, (220 * intro).toInt().coerceIn(0, 255))
        val ty = cy - (timerPaint.ascent() + timerPaint.descent()) / 2f
        canvas.drawText(timerLabel, pillDrawX + pillPadH + dotSpace, ty, timerPaint)
    }
}
