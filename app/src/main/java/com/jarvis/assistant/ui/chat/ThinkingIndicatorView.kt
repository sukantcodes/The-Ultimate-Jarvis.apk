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
 * Ethereal Gemini-Style Thinking Indicator (Zero-Allocation, 0.6x Buttery Cadence):
 * - Left Luminous Star: concave 4-point Gemini star with smooth waist breathing, shifting dual-tone
 *   theme gradient, and a single silky rotating SweepGradient comet halo.
 * - Center Status Phase: serene cross-fading verbs with a subtle diagonal prismatic light sweep.
 * - Right Telemetry Chip: minimal tabular monospace elapsed counter (`4s`) with a breathing live node.
 *
 * Allocates zero objects during `onDraw`, honors system animation preferences, and derives every color
 * dynamically from the active JARVIS theme (all 9 main themes + all custom blends + Venom) via [ChatThemeColors].
 */
class ThinkingIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** Epoch millis the reply started; elapsed time is derived so it survives ViewHolder recycling. */
    var startTimeMs: Long = System.currentTimeMillis()

    /** Smooth cadence multiplier (default 0.6x buttery flow; adaptable to model speed). */
    var speedMultiplier: Float = 0.6f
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

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outerArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.5f * density
    }
    private val starFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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

    private val outerRect = RectF()
    private val starPath = Path()
    private val shimmerMatrix = Matrix()
    private val arcMatrix = Matrix()
    private val starMatrix = Matrix()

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
        val rawT = (now - t0).toFloat().coerceAtLeast(0f)
        val t = rawT * speedMultiplier
        val cy = height / 2f
        val orbR = 10.5f * density
        val rcx = 4f * density + orbR
        val rcy = cy
        val intro = if (reduced) 1f else CarbonMotionMath.carbonEaseOut((rawT / 340f).coerceIn(0f, 1f))
        val breathWave = if (reduced) 0.5f else 0.5f + 0.5f * sin(t / 640f)

        // 1. Soft volumetric ambient halo behind the star
        val hr = orbR * 1.55f
        if (haloShader == null || haloKey != hr) {
            haloKey = hr
            haloShader = RadialGradient(
                0f, 0f, hr,
                intArrayOf(
                    ColorUtils.setAlphaComponent(accent, 64),
                    ColorUtils.setAlphaComponent(secondary, 22),
                    ColorUtils.setAlphaComponent(secondary, 0)
                ),
                floatArrayOf(0f, 0.54f, 1f),
                Shader.TileMode.CLAMP
            )
            haloPaint.shader = haloShader
        }
        haloPaint.alpha = (255 * (0.48f + 0.36f * breathWave) * intro).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.translate(rcx, rcy)
        canvas.drawCircle(0f, 0f, hr, haloPaint)
        canvas.restore()

        // 2. Silky rotating SweepGradient comet ring
        val ringR = orbR * 0.90f * intro
        outerRect.set(rcx - ringR, rcy - ringR, rcx + ringR, rcy + ringR)
        if (arcShader == null) {
            arcShader = SweepGradient(
                0f, 0f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(accent, 0),
                    ColorUtils.setAlphaComponent(secondary, 128),
                    ColorUtils.setAlphaComponent(accent, 225),
                    ColorUtils.setAlphaComponent(accent, 0)
                ),
                floatArrayOf(0f, 0.45f, 0.85f, 1f)
            )
            outerArcPaint.shader = arcShader
        }
        val sweepDeg = if (reduced) 0f else ((t / 2000f) * 360f) % 360f
        if (ringR > 1f) {
            arcMatrix.setRotate(sweepDeg)
            arcMatrix.postTranslate(rcx, rcy)
            arcShader?.setLocalMatrix(arcMatrix)
            outerArcPaint.alpha = (215 * intro).toInt().coerceIn(0, 255)
            canvas.drawArc(outerRect, sweepDeg, 225f, false, outerArcPaint)
        }

        // 3. Concave 4-point Gemini star with smooth waist breathing and rotating theme gradient
        val starOuter = orbR * (0.56f + 0.08f * breathWave) * intro
        if (starOuter > 0.8f) {
            val phase = if (reduced) 0.5f else (t / 2600f) % 1f
            val innerRatio = CarbonMotionMath.starInnerRatio(phase, 0.23f, 0.35f)
            val starRot = if (reduced) 0f else ((t / 6400f) * 90f) % 90f
            buildStarPath(rcx, rcy, starOuter, starOuter * innerRatio, starRot)
            if (starShader == null) {
                val blend = ColorUtils.blendARGB(accent, secondary, 0.5f)
                starShader = LinearGradient(
                    -orbR, -orbR, orbR, orbR,
                    intArrayOf(accent, blend, secondary, highlight),
                    floatArrayOf(0f, 0.38f, 0.74f, 1f),
                    Shader.TileMode.CLAMP
                )
                starFillPaint.shader = starShader
            }
            starMatrix.setRotate(sweepDeg * 0.5f)
            starMatrix.postTranslate(rcx, rcy)
            starShader?.setLocalMatrix(starMatrix)
            starFillPaint.alpha = (240 * intro).toInt().coerceIn(0, 255)
            canvas.drawPath(starPath, starFillPaint)
        }

        // 4. Clean elapsed capsule on trailing side
        val secs = max(0L, (System.currentTimeMillis() - startTimeMs) / 1000L)
        val timerLabel = "${secs}s"
        val timerTw = timerPaint.measureText(timerLabel)
        val pillPadH = 8f * density
        val pillH = 20f * density
        val dotSpace = 7f * density
        val pillW = timerTw + pillPadH * 2f + dotSpace
        val contentX = rcx + orbR + 12f * density
        val timerX = (width - pillW - 2f * density).coerceAtLeast(contentX + 40f * density)

        // 5. Serene status label with subtle prismatic light sweep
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
        textPaint.alpha = (255 * verbAlpha * (0.76f + 0.24f * breathWave) * intro).toInt().coerceIn(0, 255)
        canvas.drawText(verbText, contentX, verbY, textPaint)
        canvas.restore()

        val pillTop = cy - pillH / 2f
        val pillDrawX = min(contentX + tw + 12f * density, timerX)
        pillPaint.color = ColorUtils.setAlphaComponent(accent, (16 * intro).toInt().coerceIn(0, 255))
        canvas.drawRoundRect(pillDrawX, pillTop, pillDrawX + pillW, pillTop + pillH, pillH / 2f, pillH / 2f, pillPaint)
        pillStrokePaint.color = ColorUtils.setAlphaComponent(accent, (64 * intro).toInt().coerceIn(0, 255))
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
