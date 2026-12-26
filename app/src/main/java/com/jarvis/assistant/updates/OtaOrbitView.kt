package com.jarvis.assistant.updates

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Serene, theme-reactive progress orb for Software Updates.
 * Supports calm idle/up-to-date breathing, pulsing available halo, sweeping work arc,
 * smooth 0–100% progress with a radial glow tip, spring-popped check completion, and error states.
 * Performs zero allocations in [onDraw] and respects system animation preferences and visibility.
 */
class OtaOrbitView @JvmOverloads constructor(
    context: Context,
    private var accent: Int,
    private var second: Int,
    private var ink: Int,
    private var muted: Int,
    private var success: Int = accent,
    private var warning: Int = accent,
    private var error: Int = second
) : View(context) {

    enum class Mode { IDLE, UP_TO_DATE, AVAILABLE, WORKING, PROGRESS, DONE, ERROR }

    private var mode = Mode.IDLE
    private var target = 0f
    private var shown = 0f
    private var step = 0
    private var showSteps = false
    private var label = ""
    private var lastFrame = 0L

    // Spring-pop state used when entering Mode.DONE (or gentle emblem settle on mode switches).
    private var emblemScale = 1f
    private var emblemVel = 0f
    private var ringFill = 1f
    private var pulsePhase = 0f

    private val d = resources.displayMetrics.density
    private val track = stroke(8.5f)
    private val halo = stroke(20f)
    private val glow = stroke(13f)
    private val arc = stroke(8.5f)
    private val tick = stroke(1.4f)
    private val link = stroke(2f)
    private val glyphStroke = stroke(3.8f)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val big = textPaint(34f, ink, JarvisFonts.semibold)
    private val small = textPaint(10.5f, muted, JarvisFonts.semibold).apply { letterSpacing = 0.16f }
    private val stepText = textPaint(11f, muted, JarvisFonts.medium)

    private val ring = RectF()
    private val turn = Matrix()
    private val tipMatrix = Matrix()
    private val checkPath = Path()
    private val arrowPath = Path()
    private val trayPath = Path()

    private var activeSweep: SweepGradient? = null
    private var successSweep: SweepGradient? = null
    private var errorSweep: SweepGradient? = null
    private var tipGlow: RadialGradient? = null
    private var tipGlowRadius = 18f * d

    private val percentStrings = Array(101) { "$it%" }
    private val steps = listOf(R.string.ota_step_download, R.string.ota_step_verify, R.string.ota_step_install)
        .map { context.getString(it) }

    init {
        applyPaletteToPaints()
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    private fun stroke(widthDp: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = widthDp * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun spToPx(sp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

    private fun textPaint(sp: Float, tint: Int, face: android.graphics.Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = spToPx(sp)
        color = tint
        textAlign = Paint.Align.CENTER
        typeface = face
    }

    /** Updates all colors dynamically when the active JARVIS theme changes without recreating the view. */
    fun updateColors(
        accent: Int,
        secondary: Int,
        success: Int,
        warning: Int,
        error: Int,
        ink: Int,
        muted: Int
    ) {
        if (this.accent == accent &&
            this.second == secondary &&
            this.success == success &&
            this.warning == warning &&
            this.error == error &&
            this.ink == ink &&
            this.muted == muted
        ) {
            return
        }
        this.accent = accent
        this.second = secondary
        this.success = success
        this.warning = warning
        this.error = error
        this.ink = ink
        this.muted = muted
        applyPaletteToPaints()
        rebuildShaders()
        invalidate()
    }

    private fun applyPaletteToPaints() {
        track.color = ColorUtils.setAlphaComponent(muted, 42)
        big.color = ink
        big.typeface = JarvisFonts.semibold
        small.color = muted
        small.typeface = JarvisFonts.semibold
        stepText.typeface = JarvisFonts.medium
    }

    /**
     * Updates the displayed orb mode.
     * [fraction] is used in [Mode.PROGRESS] (0f..1f, rendered up to 100% with no artificial cap).
     * [activeStep]: 0 download, 1 verify, 2 install (only drawn when [showSteps] is true).
     */
    @JvmOverloads
    fun show(
        mode: Mode,
        activeStep: Int,
        label: String,
        fraction: Float = 0f,
        showSteps: Boolean = false
    ) {
        val modeChanged = this.mode != mode
        val stepsChanged = this.showSteps != showSteps
        if (visibility != VISIBLE) {
            lastFrame = 0L
        }
        this.mode = mode
        this.step = activeStep
        this.showSteps = showSteps
        this.label = label.uppercase()
        target = when (mode) {
            Mode.PROGRESS -> fraction.coerceIn(0f, 1f)
            Mode.DONE, Mode.UP_TO_DATE, Mode.ERROR -> 1f
            Mode.IDLE -> 0.25f
            Mode.AVAILABLE -> 0.68f
            Mode.WORKING -> fraction.coerceIn(0f, 1f)
        }
        if (modeChanged) {
            lastFrame = 0L
            when (mode) {
                Mode.DONE -> {
                    emblemScale = 0.42f
                    emblemVel = 0f
                    ringFill = shown.coerceIn(0.65f, 1f)
                    if (!ValueAnimator.areAnimatorsEnabled()) {
                        emblemScale = 1f
                        ringFill = 1f
                        shown = 1f
                    }
                }
                Mode.UP_TO_DATE -> {
                    emblemScale = 0.84f
                    emblemVel = 0f
                    shown = if (ValueAnimator.areAnimatorsEnabled()) 0.72f else 1f
                }
                Mode.PROGRESS -> {
                    shown = if (ValueAnimator.areAnimatorsEnabled()) 0f else target
                    emblemScale = 1f
                    emblemVel = 0f
                }
                Mode.ERROR -> {
                    emblemScale = 0.82f
                    emblemVel = 0f
                    shown = if (ValueAnimator.areAnimatorsEnabled()) 0.3f else 1f
                }
                Mode.AVAILABLE -> {
                    emblemScale = 0.86f
                    emblemVel = 0f
                    shown = if (ValueAnimator.areAnimatorsEnabled()) 0.2f else target
                }
                Mode.IDLE -> {
                    emblemScale = 0.94f
                    emblemVel = 0f
                    shown = target
                }
                Mode.WORKING -> {
                    emblemScale = 1f
                    emblemVel = 0f
                }
            }
        }
        val pct = (target * 100f).roundToInt().coerceIn(0, 100)
        contentDescription = if (mode == Mode.PROGRESS) "$label $pct%" else label
        visibility = VISIBLE
        if (stepsChanged) requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val screenHeightDp = resources.configuration.screenHeightDp
        val desiredDp = UpdatesLayoutRules.orbitHeightDp(screenHeightDp, showSteps).toFloat()
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            resolveSize((desiredDp * d).toInt(), heightMeasureSpec)
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w <= 0 || h <= 0) return
        val maxR = min(w / 2f - 28f * d, if (showSteps) 74f * d else (h / 2f - 22f * d))
        val r = maxR.coerceAtLeast(42f * d)
        val cx = w / 2f
        val cy = if (showSteps) (h - 56f * d) / 2f else h / 2f
        ring.set(cx - r, cy - r, cx + r, cy + r)
        tipGlowRadius = (16f * d).coerceAtLeast(8f)
        rebuildPaths(cx, cy, r)
        rebuildShaders()
    }

    private fun rebuildPaths(cx: Float, cy: Float, r: Float) {
        val s = (r * 0.34f).coerceIn(14f * d, 24f * d)
        val iconCy = cy - 9f * d

        // Crisp checkmark path centered slightly above the label.
        checkPath.reset()
        checkPath.moveTo(cx - s * 0.62f, iconCy + s * 0.04f)
        checkPath.lineTo(cx - s * 0.14f, iconCy + s * 0.50f)
        checkPath.lineTo(cx + s * 0.66f, iconCy - s * 0.42f)

        // Download-ready arrow + tray.
        arrowPath.reset()
        arrowPath.moveTo(cx, iconCy - s * 0.58f)
        arrowPath.lineTo(cx, iconCy + s * 0.24f)
        arrowPath.moveTo(cx - s * 0.42f, iconCy - s * 0.14f)
        arrowPath.lineTo(cx, iconCy + s * 0.28f)
        arrowPath.lineTo(cx + s * 0.42f, iconCy - s * 0.14f)

        trayPath.reset()
        trayPath.moveTo(cx - s * 0.62f, iconCy + s * 0.30f)
        trayPath.lineTo(cx - s * 0.62f, iconCy + s * 0.54f)
        trayPath.lineTo(cx + s * 0.62f, iconCy + s * 0.54f)
        trayPath.lineTo(cx + s * 0.62f, iconCy + s * 0.30f)
    }

    private fun rebuildShaders() {
        if (ring.isEmpty) return
        val cx = ring.centerX()
        val cy = ring.centerY()
        activeSweep = SweepGradient(
            cx, cy,
            intArrayOf(second, accent, second),
            floatArrayOf(0f, 0.5f, 1f)
        )
        successSweep = SweepGradient(
            cx, cy,
            intArrayOf(ColorUtils.blendARGB(success, accent, 0.25f), success, ColorUtils.blendARGB(success, accent, 0.25f)),
            floatArrayOf(0f, 0.5f, 1f)
        )
        errorSweep = SweepGradient(
            cx, cy,
            intArrayOf(warning, error, warning),
            floatArrayOf(0f, 0.5f, 1f)
        )
        tipGlow = RadialGradient(
            0f, 0f, tipGlowRadius,
            intArrayOf(
                ColorUtils.setAlphaComponent(accent, 170),
                ColorUtils.setAlphaComponent(accent, 60),
                ColorUtils.setAlphaComponent(accent, 0)
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        tipPaint.shader = tipGlow
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            lastFrame = 0L
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrame = 0L
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (ring.isEmpty) return
        val now = SystemClock.uptimeMillis()
        val dtMs = if (lastFrame == 0L) 16L else (now - lastFrame).coerceIn(1L, 64L)
        val dtSec = dtMs / 1000f
        lastFrame = now
        val animate = ValueAnimator.areAnimatorsEnabled()

        val easeTau = when (mode) {
            Mode.PROGRESS -> 190f
            Mode.DONE, Mode.ERROR -> 160f
            else -> 280f
        }
        if (animate) {
            shown += (target - shown) * (1f - exp(-dtMs / easeTau))
            if (abs(target - shown) < 0.001f) shown = target
            if (mode == Mode.DONE) {
                ringFill += (1f - ringFill) * (1f - exp(-dtMs / 160f))
                if (abs(1f - ringFill) < 0.002f) ringFill = 1f
            }
            // Damped spring pop for emblem (crisp overshoot on DONE, soft settle on others).
            val stiffness = if (mode == Mode.DONE) 340f else 220f
            val damping = if (mode == Mode.DONE) 16f else 20f
            val acc = stiffness * (1f - emblemScale) - damping * emblemVel
            emblemVel += acc * dtSec
            emblemScale += emblemVel * dtSec
            if (abs(1f - emblemScale) < 0.002f && abs(emblemVel) < 0.004f) {
                emblemScale = 1f
                emblemVel = 0f
            }
        } else {
            shown = target
            ringFill = 1f
            emblemScale = 1f
            emblemVel = 0f
        }

        val time = if (animate) now % 3_600_000L else 0L
        val cx = ring.centerX()
        val cy = ring.centerY()
        val r = ring.width() / 2f

        val tickSpeedOuter = when (mode) {
            Mode.WORKING, Mode.PROGRESS -> 0.016f
            Mode.AVAILABLE -> 0.006f
            Mode.IDLE, Mode.UP_TO_DATE -> 0.0025f
            else -> 0f
        }
        val tickSpeedInner = -tickSpeedOuter * 1.4f
        val majorTone = when (mode) {
            Mode.UP_TO_DATE, Mode.DONE -> success
            Mode.ERROR -> warning
            else -> accent
        }
        val breathSpeed = when (mode) {
            Mode.AVAILABLE -> 460f
            Mode.WORKING, Mode.PROGRESS -> 520f
            Mode.IDLE, Mode.UP_TO_DATE -> 1050f
            else -> 900f
        }
        val breath = 0.5f + 0.5f * sin(time / breathSpeed)
        pulsePhase = if (animate) (time % 1800L) / 1800f else 0f

        drawTicks(canvas, cx, cy, r + 14f * d, 48, time * tickSpeedOuter, 3.5f * d, 44, majorTone)
        drawTicks(canvas, cx, cy, r - 14f * d, 24, time * tickSpeedInner, 2.5f * d, 28, majorTone)
        canvas.drawCircle(cx, cy, r, track)

        // Pulsing halo ring for AVAILABLE mode to draw the eye gently.
        if (mode == Mode.AVAILABLE && animate) {
            val expand = r + (2f + 12f * pulsePhase) * d
            val alpha = ((1f - pulsePhase) * 78f).toInt().coerceIn(0, 255)
            link.color = ColorUtils.setAlphaComponent(accent, alpha)
            canvas.drawCircle(cx, cy, expand, link)
        }

        val activeShader = when (mode) {
            Mode.UP_TO_DATE, Mode.DONE -> successSweep
            Mode.ERROR -> errorSweep
            else -> activeSweep
        }
        arc.shader = activeShader
        glow.shader = activeShader
        halo.shader = activeShader

        val start: Float
        val length: Float
        when (mode) {
            Mode.WORKING -> {
                start = -90f + time * 0.21f
                length = 76f + 46f * sin(time / 440f)
            }
            Mode.IDLE -> {
                start = -90f + time * 0.03f
                length = 360f
            }
            Mode.UP_TO_DATE -> {
                start = -90f
                length = 360f * shown
            }
            Mode.DONE -> {
                start = -90f
                length = 360f * ringFill
            }
            Mode.AVAILABLE -> {
                start = -90f + time * 0.05f
                length = 360f * shown
            }
            Mode.PROGRESS -> {
                start = -90f
                length = 360f * shown
            }
            Mode.ERROR -> {
                start = -90f
                length = 360f * shown
            }
        }

        turn.setRotate(start - 18f + time * 0.035f, cx, cy)
        activeShader?.setLocalMatrix(turn)

        val haloAlpha = when (mode) {
            Mode.IDLE -> (12 + 12 * breath).toInt()
            Mode.UP_TO_DATE -> (18 + 18 * breath).toInt()
            Mode.AVAILABLE -> (22 + 24 * breath).toInt()
            Mode.ERROR -> 24
            else -> (20 + 16 * breath).toInt()
        }
        val glowAlpha = when (mode) {
            Mode.IDLE -> (24 + 18 * breath).toInt()
            Mode.UP_TO_DATE -> (36 + 24 * breath).toInt()
            Mode.AVAILABLE -> (42 + 30 * breath).toInt()
            Mode.ERROR -> 44
            else -> (46 + 26 * breath).toInt()
        }
        val arcAlpha = when (mode) {
            Mode.IDLE -> (120 + 55 * breath).toInt()
            Mode.UP_TO_DATE -> (210 + 40 * breath).toInt()
            else -> 255
        }
        halo.alpha = haloAlpha
        glow.alpha = glowAlpha
        arc.alpha = arcAlpha

        if (length > 0.5f) {
            canvas.drawArc(ring, start, length, false, halo)
            canvas.drawArc(ring, start, length, false, glow)
            canvas.drawArc(ring, start, length, false, arc)
        }

        // Radial glow comet tip on active arcs.
        if (mode == Mode.WORKING || (mode == Mode.PROGRESS && length > 1f && shown < 0.999f)) {
            val head = Math.toRadians((start + length).toDouble())
            val hx = cx + r * cos(head).toFloat()
            val hy = cy + r * sin(head).toFloat()
            tipMatrix.setTranslate(hx, hy)
            tipGlow?.setLocalMatrix(tipMatrix)
            tipPaint.alpha = (180 + 70 * breath).toInt().coerceIn(0, 255)
            canvas.drawCircle(hx, hy, tipGlowRadius, tipPaint)
            dot.color = ink
            canvas.drawCircle(hx, hy, 3.6f * d, dot)
        }

        // Center emblem / readout.
        val labelY = cy + 28f * d
        when (mode) {
            Mode.PROGRESS -> {
                val pct = (shown * 100f).roundToInt().coerceIn(0, 100)
                big.color = ink
                canvas.drawText(percentStrings[pct], cx, cy + 6f * d, big)
            }
            Mode.WORKING -> {
                val dotY = cy - 4f * d
                for (i in 0..2) {
                    val phase = (time / 240f) - i * 0.7f
                    val lift = 0.5f + 0.5f * sin(phase)
                    dot.color = ColorUtils.setAlphaComponent(accent, (85 + 165 * lift).toInt())
                    canvas.drawCircle(cx + (i - 1) * 14f * d, dotY - lift * 3.5f * d, (3.2f + 1.3f * lift) * d, dot)
                }
            }
            Mode.DONE, Mode.UP_TO_DATE -> {
                val save = canvas.save()
                val iconCy = cy - 9f * d
                canvas.scale(emblemScale, emblemScale, cx, iconCy)
                glyphStroke.color = success
                canvas.drawPath(checkPath, glyphStroke)
                canvas.restoreToCount(save)
            }
            Mode.AVAILABLE -> {
                val save = canvas.save()
                val iconCy = cy - 9f * d
                val bob = if (animate) sin(time / 520f) * 2.5f * d else 0f
                canvas.scale(emblemScale, emblemScale, cx, iconCy)
                glyphStroke.color = accent
                canvas.drawPath(trayPath, glyphStroke)
                canvas.translate(0f, bob)
                canvas.drawPath(arrowPath, glyphStroke)
                canvas.restoreToCount(save)
            }
            Mode.ERROR -> {
                val save = canvas.save()
                val iconCy = cy - 9f * d
                canvas.scale(emblemScale, emblemScale, cx, iconCy)
                glyphStroke.color = error
                canvas.drawLine(cx, iconCy - 14f * d, cx, iconCy + 2f * d, glyphStroke)
                dot.color = error
                canvas.drawCircle(cx, iconCy + 11f * d, 2.8f * d, dot)
                canvas.restoreToCount(save)
            }
            Mode.IDLE -> {
                val save = canvas.save()
                val iconCy = cy - 9f * d
                val idleScale = emblemScale * (0.94f + 0.06f * breath)
                canvas.scale(idleScale, idleScale, cx, iconCy)
                dot.color = ColorUtils.setAlphaComponent(accent, (50 + 35 * breath).toInt())
                canvas.drawCircle(cx, iconCy, 14f * d, dot)
                dot.color = ColorUtils.setAlphaComponent(accent, 210)
                canvas.drawCircle(cx, iconCy, 5.5f * d, dot)
                canvas.restoreToCount(save)
            }
        }

        small.color = when (mode) {
            Mode.UP_TO_DATE, Mode.DONE -> success
            Mode.ERROR -> warning
            Mode.AVAILABLE, Mode.PROGRESS, Mode.WORKING -> muted
            Mode.IDLE -> muted
        }
        canvas.drawText(label, cx, labelY, small)

        if (showSteps) drawSteps(canvas, breath)

        val settling = abs(target - shown) > 0.001f ||
            (mode == Mode.DONE && abs(1f - ringFill) > 0.002f) ||
            abs(1f - emblemScale) > 0.002f ||
            abs(emblemVel) > 0.004f

        if (animate && isShown && isAttachedToWindow) {
            when {
                mode == Mode.WORKING || mode == Mode.PROGRESS || settling -> postInvalidateOnAnimation()
                mode == Mode.IDLE || mode == Mode.UP_TO_DATE || mode == Mode.AVAILABLE -> postInvalidateDelayed(32L)
            }
        }
    }

    private fun drawTicks(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        count: Int,
        offset: Float,
        length: Float,
        alpha: Int,
        majorColor: Int
    ) {
        for (i in 0 until count) {
            val major = i % 6 == 0
            tick.color = ColorUtils.setAlphaComponent(
                if (major) majorColor else muted,
                (if (major) alpha + 75 else alpha).coerceIn(0, 255)
            )
            val a = Math.toRadians((offset + i * 360f / count).toDouble())
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            canvas.drawLine(
                cx + c * radius, cy + s * radius,
                cx + c * (radius + length), cy + s * (radius + length),
                tick
            )
        }
    }

    private fun drawSteps(canvas: Canvas, breath: Float) {
        val y = height - 38f * d
        val gap = min(width / 3f, 108f * d)
        val first = width / 2f - gap
        for (i in steps.indices) {
            val x = first + i * gap
            val done = i < step || (mode == Mode.DONE && i <= step)
            val active = i == step && !done
            if (i < steps.lastIndex) {
                link.color = if (i < step) success else ColorUtils.setAlphaComponent(muted, 56)
                canvas.drawLine(x + 12f * d, y, x + gap - 12f * d, y, link)
            }
            if (active) {
                dot.color = ColorUtils.setAlphaComponent(accent, (42 + 48 * breath).toInt())
                canvas.drawCircle(x, y, 9.5f * d, dot)
            }
            dot.color = when {
                done -> success
                active -> accent
                else -> ColorUtils.setAlphaComponent(muted, 84)
            }
            canvas.drawCircle(x, y, 4.5f * d, dot)
            stepText.color = if (done || active) ink else muted
            canvas.drawText(steps[i], x, y + 22f * d, stepText)
        }
    }
}
