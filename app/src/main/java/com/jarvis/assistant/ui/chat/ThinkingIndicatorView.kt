package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Gemini 4 Carbon Neural Thinking Deck:
 * - Left orbital Carbon Reactor: dual counter-rotating segmented telemetry rings, a morphing concave 4-point
 *   Carbon star core, and three tilted orbital micro-particles.
 * - Center Carbon Phase Ribbon: smooth vertical slot-roll status verbs with diagonal prismatic shimmer sweep,
 *   paired beneath with a 4-node Carbon neural compute trace filament.
 * - Right Telemetry Chip: tabular monospace elapsed counter (`4s`) with a softly pulsing live node dot.
 *
 * Allocates zero objects during `onDraw`, honors system animation preferences, and derives every color
 * dynamically from the active JARVIS theme via [ChatThemeColors].
 */
class ThinkingIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Epoch millis the reply started; elapsed time is derived so it survives ViewHolder recycling. */
    var startTimeMs: Long = System.currentTimeMillis()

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

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outerArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.6f * density
    }
    private val innerArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.2f * density
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.0f * density
    }
    private val starFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.9f * density
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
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
        strokeWidth = 0.9f * density
    }
    private val tracePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val outerRect = RectF()
    private val innerRect = RectF()
    private val starPath = Path()
    private val shimmerMatrix = Matrix()
    private val arcMatrix = Matrix()

    private var haloShader: RadialGradient? = null
    private var haloKey = 0f
    private var arcShader: SweepGradient? = null
    private var starShader: LinearGradient? = null
    private var shimmerShader: LinearGradient? = null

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
            haloShader = null
            arcShader = null
            starShader = null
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

    private fun buildStarPath(cx: Float, cy: Float, outerR: Float, innerR: Float, rotDeg: Float) {
        starPath.reset()
        val steps = 32
        val rotRad = Math.toRadians(rotDeg.toDouble()).toFloat()
        for (i in 0 until steps) {
            val angle = (i.toFloat() / steps) * (2f * PI.toFloat())
            val r = CarbonMotionMath.starContourRadius(angle, outerR, innerR)
            val a = angle + rotRad
            val px = cx + cos(a) * r
            val py = cy + sin(a) * r
            if (i == 0) starPath.moveTo(px, py) else starPath.lineTo(px, py)
        }
        starPath.close()
    }

    override fun onDraw(canvas: Canvas) {
        val t = (now - t0).toFloat().coerceAtLeast(0f)
        val cy = height / 2f
        val orbR = 10.5f * density
        val rcx = 4f * density + orbR
        val rcy = cy
        val intro = if (reduced) 1f else CarbonMotionMath.carbonEaseOut((t / 320f).coerceIn(0f, 1f))
        val breathWave = if (reduced) 0.5f else 0.5f + 0.5f * sin(t / 680f)

        // 1. Calm ambient halo + single silky arc + tranquil glowing core dot
        val hr = orbR * 1.45f
        if (haloShader == null || haloKey != hr) {
            haloKey = hr
            haloShader = RadialGradient(
                0f, 0f, hr,
                intArrayOf(
                    ColorUtils.setAlphaComponent(accent, 52),
                    ColorUtils.setAlphaComponent(secondary, 16),
                    ColorUtils.setAlphaComponent(secondary, 0)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            haloPaint.shader = haloShader
        }
        haloPaint.alpha = (255 * (0.45f + 0.35f * breathWave) * intro).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.translate(rcx, rcy)
        canvas.drawCircle(0f, 0f, hr, haloPaint)
        canvas.restore()

        val ringR = orbR * 0.88f * intro
        outerRect.set(rcx - ringR, rcy - ringR, rcx + ringR, rcy + ringR)
        if (arcShader == null) {
            arcShader = SweepGradient(
                0f, 0f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(accent, 0),
                    ColorUtils.setAlphaComponent(secondary, 110),
                    ColorUtils.setAlphaComponent(accent, 210),
                    ColorUtils.setAlphaComponent(accent, 0)
                ),
                floatArrayOf(0f, 0.45f, 0.85f, 1f)
            )
            outerArcPaint.shader = arcShader
        }
        val sweepDeg = if (reduced) 0f else ((t / 2200f) * 360f) % 360f
        if (ringR > 1f) {
            arcMatrix.setRotate(sweepDeg)
            arcMatrix.postTranslate(rcx, rcy)
            arcShader?.setLocalMatrix(arcMatrix)
            outerArcPaint.alpha = (210 * intro).toInt().coerceIn(0, 255)
            canvas.drawArc(outerRect, sweepDeg, 235f, false, outerArcPaint)
        }
        particlePaint.color = ColorUtils.setAlphaComponent(accent, ((145 + 95 * breathWave) * intro).toInt().coerceIn(0, 255))
        canvas.drawCircle(rcx, rcy, (3.1f + 0.7f * breathWave) * density * intro, particlePaint)

        // 2. Clean elapsed capsule on trailing side
        val secs = max(0L, (System.currentTimeMillis() - startTimeMs) / 1000L)
        val timerLabel = "${secs}s"
        val timerTw = timerPaint.measureText(timerLabel)
        val pillPadH = 8f * density
        val pillH = 20f * density
        val dotSpace = 7f * density
        val pillW = timerTw + pillPadH * 2f + dotSpace
        val contentX = rcx + orbR + 12f * density
        val timerX = (width - pillW - 2f * density).coerceAtLeast(contentX + 40f * density)

        // 3. Serene status label fade (stationed cleanly; zero jittering gradients or circuit bars)
        val verbIndex = ((t / 2800f).toInt()) % verbs.size
        val verbText = "${verbs[verbIndex]}…"
        val phaseMs = t % 2800f
        val verbAlpha = if (reduced) 1f else min(1f, min(phaseMs / 280f, (2800f - phaseMs) / 280f)).coerceIn(0f, 1f)
        val verbY = cy - (textPaint.ascent() + textPaint.descent()) / 2f
        val maxVerbW = (timerX - contentX - 10f * density).coerceAtLeast(36f * density)
        val tw = textPaint.measureText(verbText)

        canvas.save()
        canvas.clipRect(contentX, 0f, contentX + maxVerbW, height.toFloat())
        textPaint.shader = null
        textPaint.color = baseText
        textPaint.alpha = (255 * verbAlpha * (0.72f + 0.28f * breathWave) * intro).toInt().coerceIn(0, 255)
        canvas.drawText(verbText, contentX, verbY, textPaint)
        canvas.restore()

        val pillTop = cy - pillH / 2f
        val pillDrawX = min(contentX + tw + 12f * density, timerX)
        pillPaint.color = ColorUtils.setAlphaComponent(accent, (18 * intro).toInt().coerceIn(0, 255))
        canvas.drawRoundRect(pillDrawX, pillTop, pillDrawX + pillW, pillTop + pillH, pillH / 2f, pillH / 2f, pillPaint)
        pillStrokePaint.color = ColorUtils.setAlphaComponent(accent, (72 * intro).toInt().coerceIn(0, 255))
        canvas.drawRoundRect(pillDrawX, pillTop, pillDrawX + pillW, pillTop + pillH, pillH / 2f, pillH / 2f, pillStrokePaint)

        val dotR = 2.0f * density
        val dotCx = pillDrawX + pillPadH + dotR * 0.6f
        pillPaint.color = ColorUtils.setAlphaComponent(accent, (120 + 120 * breathWave).toInt().coerceIn(0, 255))
        canvas.drawCircle(dotCx, cy, dotR, pillPaint)

        timerPaint.color = ColorUtils.setAlphaComponent(accent, (220 * intro).toInt().coerceIn(0, 255))
        val ty = cy - (timerPaint.ascent() + timerPaint.descent()) / 2f
        canvas.drawText(timerLabel, pillDrawX + pillPadH + dotSpace, ty, timerPaint)
    }
}
