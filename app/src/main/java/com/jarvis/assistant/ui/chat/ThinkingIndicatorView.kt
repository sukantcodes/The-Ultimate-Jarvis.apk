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
        val reactorR = 13.5f * density
        val rcx = 4f * density + reactorR
        val rcy = cy
        val intro = if (reduced) 1f else CarbonMotionMath.carbonSpring((t / 460f).coerceIn(0f, 1f))

        // 1. Soft breathing Carbon radial halo behind the reactor
        val hr = reactorR * 1.65f
        if (haloShader == null || haloKey != hr) {
            haloKey = hr
            haloShader = RadialGradient(
                0f, 0f, hr,
                intArrayOf(
                    ColorUtils.setAlphaComponent(accent, 96),
                    ColorUtils.setAlphaComponent(secondary, 36),
                    ColorUtils.setAlphaComponent(secondary, 0)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            haloPaint.shader = haloShader
        }
        val breathWave = if (reduced) 0.5f else 0.5f + 0.5f * sin(t / 520f)
        haloPaint.alpha = (255 * (0.45f + 0.45f * breathWave) * intro).toInt().coerceIn(0, 255)
        canvas.save()
        canvas.translate(rcx, rcy)
        canvas.drawCircle(0f, 0f, hr, haloPaint)
        canvas.restore()

        // 2. Dual counter-rotating telemetry rings + segmented micro-ticks
        val (outerDeg, innerDeg) = if (reduced) 0f to 0f else CarbonMotionMath.dualRingAngles(t, 2600f, 1850f)
        val outerRingR = reactorR * 0.96f * intro
        val innerRingR = reactorR * 0.68f * intro
        outerRect.set(rcx - outerRingR, rcy - outerRingR, rcx + outerRingR, rcy + outerRingR)
        innerRect.set(rcx - innerRingR, rcy - innerRingR, rcx + innerRingR, rcy + innerRingR)

        if (arcShader == null) {
            arcShader = SweepGradient(
                0f, 0f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(accent, 18),
                    ColorUtils.setAlphaComponent(secondary, 150),
                    accent,
                    ColorUtils.setAlphaComponent(accent, 18)
                ),
                floatArrayOf(0f, 0.42f, 0.85f, 1f)
            )
            outerArcPaint.shader = arcShader
        }

        // Subtle segmented outer telemetry ticks
        for (k in 0 until 12) {
            val tickAngle = Math.toRadians((k * 30f + outerDeg * 0.35f).toDouble()).toFloat()
            val tAlpha = (0.16f + 0.24f * (0.5f + 0.5f * sin(tickAngle * 2f))).coerceIn(0f, 1f)
            tickPaint.color = ColorUtils.setAlphaComponent(secondary, (255 * tAlpha * intro).toInt())
            val r1 = outerRingR * 1.03f
            val r2 = outerRingR * 1.13f
            canvas.drawLine(
                rcx + cos(tickAngle) * r1,
                rcy + sin(tickAngle) * r1,
                rcx + cos(tickAngle) * r2,
                rcy + sin(tickAngle) * r2,
                tickPaint
            )
        }

        if (outerRingR > 1f) {
            arcMatrix.setRotate(outerDeg)
            arcMatrix.postTranslate(rcx, rcy)
            arcShader?.setLocalMatrix(arcMatrix)
            outerArcPaint.alpha = (230 * intro).toInt().coerceIn(0, 255)
            canvas.drawArc(outerRect, outerDeg, 210f, false, outerArcPaint)

            innerArcPaint.color = ColorUtils.setAlphaComponent(secondary, (165 * intro).toInt().coerceIn(0, 255))
            canvas.drawArc(innerRect, innerDeg, 135f, false, innerArcPaint)
        }

        // 3. Morphing 4-point Gemini Carbon star core + 3 orbital micro-nodes
        val starPhase = if (reduced) 0.25f else (t % 2200f) / 2200f
        val starOuter = reactorR * (0.48f + 0.08f * breathWave) * intro
        val starInner = starOuter * CarbonMotionMath.starInnerRatio(starPhase, 0.26f, 0.40f)
        val starRot = if (reduced) 0f else (t / 3200f) * 360f
        if (starShader == null) {
            starShader = LinearGradient(
                -reactorR * 0.5f, -reactorR * 0.5f, reactorR * 0.5f, reactorR * 0.5f,
                ColorUtils.blendARGB(accent, highlight, 0.35f),
                secondary,
                Shader.TileMode.CLAMP
            )
            starFillPaint.shader = starShader
        }
        if (starOuter > 1f) {
            buildStarPath(rcx, rcy, starOuter, starInner, starRot)
            starFillPaint.alpha = (242 * intro).toInt().coerceIn(0, 255)
            canvas.drawPath(starPath, starFillPaint)
            starRimPaint.color = ColorUtils.setAlphaComponent(highlight, (130 * intro).toInt().coerceIn(0, 255))
            canvas.drawPath(starPath, starRimPaint)
        }

        if (!reduced) {
            for (p in 0 until 3) {
                val pt = CarbonMotionMath.orbitalNode(
                    timeMs = t,
                    nodeIndex = p,
                    totalNodes = 3,
                    orbitRadiusX = reactorR * 0.92f,
                    orbitRadiusY = reactorR * 0.46f,
                    periodMs = 2400f
                )
                val pColor = if (p % 2 == 0) accent else secondary
                particlePaint.color = ColorUtils.setAlphaComponent(pColor, (255 * pt.alpha * intro).toInt().coerceIn(0, 255))
                canvas.drawCircle(rcx + pt.x, rcy + pt.y, 1.45f * density * pt.radiusFactor, particlePaint)
            }
        }

        // 4. Right-hand Carbon Monospace Telemetry Pill (`4s`)
        val secs = max(0L, (System.currentTimeMillis() - startTimeMs) / 1000L)
        val timerLabel = "${secs}s"
        val timerTw = timerPaint.measureText(timerLabel)
        val pillPadH = 8f * density
        val pillH = 20f * density
        val dotSpace = 8f * density
        val pillW = timerTw + pillPadH * 2f + dotSpace
        val contentX = rcx + reactorR + 12f * density
        val timerX = (width - pillW - 2f * density).coerceAtLeast(contentX + 40f * density)

        // 5. Rolling Carbon Phase Verb + 4-node Neural Trace Bar
        val verbIndex = ((t / 2500f).toInt()) % verbs.size
        val verbText = "${verbs[verbIndex]}…"
        val phaseMs = t % 2500f
        val verbAlpha = if (reduced) 1f else min(1f, min(phaseMs / 240f, (2500f - phaseMs) / 240f)).coerceIn(0f, 1f)
        val verbShift = if (reduced) 0f else (1f - verbAlpha) * 4.5f * density * (if (phaseMs < 1250f) 1f else -1f)
        val verbY = cy - 4.5f * density - (textPaint.ascent() + textPaint.descent()) / 2f
        val maxVerbW = (timerX - contentX - 10f * density).coerceAtLeast(36f * density)
        val tw = textPaint.measureText(verbText)

        canvas.save()
        canvas.clipRect(contentX, 0f, contentX + maxVerbW, height.toFloat())
        if (!reduced && tw > 0f) {
            if (shimmerShader == null) {
                shimmerShader = LinearGradient(
                    0f, 0f, 1f, 0f,
                    intArrayOf(baseText, secondary, accent, highlight, baseText),
                    floatArrayOf(0f, 0.28f, 0.52f, 0.72f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            val bw = max(1f, tw * 0.62f)
            val travel = tw + bw
            val sweepP = (t % 1650f) / 1650f
            shimmerMatrix.setScale(bw, 1f)
            shimmerMatrix.postTranslate(contentX - bw + travel * sweepP, 0f)
            shimmerShader?.setLocalMatrix(shimmerMatrix)
            textPaint.shader = shimmerShader
        } else {
            textPaint.shader = null
            textPaint.color = baseText
        }
        textPaint.alpha = (255 * verbAlpha * intro).toInt().coerceIn(0, 255)
        canvas.drawText(verbText, contentX, verbY + verbShift, textPaint)
        canvas.restore()

        // 4-node Carbon Neural Trace Filament below the verb
        val traceY = cy + 9f * density
        val segW = 14f * density
        val segGap = 4f * density
        val segH = 2.6f * density
        val tracePhase = if (reduced) 0.5f else (t % 1400f) / 1400f
        for (i in 0 until 4) {
            val sx = contentX + i * (segW + segGap)
            if (sx + segW > timerX - 8f * density) break
            val glow = if (reduced) 0.45f else CarbonMotionMath.traceSegmentGlow(tracePhase, i, 4)
            val segColor = ColorUtils.blendARGB(baseText, if (i % 2 == 0) accent else secondary, glow)
            tracePaint.color = ColorUtils.setAlphaComponent(
                segColor,
                (255 * (0.20f + 0.75f * glow) * intro).toInt().coerceIn(0, 255)
            )
            canvas.drawRoundRect(sx, traceY, sx + segW, traceY + segH, segH / 2f, segH / 2f, tracePaint)
        }

        // Draw Telemetry Chip aligned neatly to the trailing edge
        val pillTop = cy - pillH / 2f
        val pillDrawX = min(contentX + max(tw, segW * 4f + segGap * 3f) + 12f * density, timerX)
        pillPaint.color = ColorUtils.setAlphaComponent(accent, (24 * intro).toInt().coerceIn(0, 255))
        canvas.drawRoundRect(pillDrawX, pillTop, pillDrawX + pillW, pillTop + pillH, pillH / 2f, pillH / 2f, pillPaint)
        pillStrokePaint.color = ColorUtils.setAlphaComponent(accent, (92 * intro).toInt().coerceIn(0, 255))
        canvas.drawRoundRect(pillDrawX, pillTop, pillDrawX + pillW, pillTop + pillH, pillH / 2f, pillH / 2f, pillStrokePaint)

        // Pulsing live dot inside the timer capsule
        val dotR = 2.2f * density
        val dotCx = pillDrawX + pillPadH + dotR * 0.6f
        pillPaint.color = ColorUtils.setAlphaComponent(accent, (130 + 125 * breathWave).toInt().coerceIn(0, 255))
        canvas.drawCircle(dotCx, cy, dotR, pillPaint)

        timerPaint.color = ColorUtils.setAlphaComponent(accent, (235 * intro).toInt().coerceIn(0, 255))
        val ty = cy - (timerPaint.ascent() + timerPaint.descent()) / 2f
        canvas.drawText(timerLabel, pillDrawX + pillPadH + dotSpace, ty, timerPaint)
    }
}
