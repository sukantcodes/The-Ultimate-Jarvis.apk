package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.provider.StepState
import com.jarvis.assistant.provider.TurnActivity
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Where a creation job currently is, worked out from the tools that have actually run. */
object CreationStages {
    val LABELS = listOf("Plan", "Create", "Check", "Deliver")
    private val writing = setOf("write_file", "append_file", "edit_file", "create_document", "create_archive", "project_create")
    private val checking = setOf("project_check", "terminal_run", "read_file", "read_document")
    private val delivering = setOf("preview_start", "port_forward_start")

    /**
     * The active stage index, LABELS.size when finished and delivered, or -1 when this turn is not creating anything.
     * The stage only ever moves forward: once checking or delivering has started it never goes back to creating, and a
     * job that stopped part-way, failed or made no file is never shown as delivered.
     */
    fun of(activity: TurnActivity): Int {
        val first = activity.steps.indexOfFirst { it.toolName in writing }
        if (first < 0) return -1
        val after = activity.steps.drop(first)
        val reached = when {
            after.any { it.toolName in delivering } -> 3
            after.any { it.toolName in checking } -> 2
            else -> 1
        }
        if (activity.running) return reached
        val delivered = !activity.failed && !activity.interrupted && fileCount(activity) > 0 && after.lastOrNull()?.state != StepState.FAILED
        return if (delivered) LABELS.size else reached
    }

    fun fileCount(activity: TurnActivity): Int =
        activity.steps.filter { it.toolName in writing && it.state == StepState.DONE }.map { it.target }.distinct().size
}

/**
 * Gemini 4 Carbon Connected Stage Pipeline:
 * - Four precision circular/star Carbon nodes connected by an energy rail (`Plan` -> `Create` -> `Check` -> `Deliver`).
 * - Traveling luminous packet pulses stream into the active node while an expanding Carbon beacon ring and
 *   morphing 4-point mini Carbon star pulse inside the active stage.
 */
class CreationStageView(context: Context) : View(context) {
    private var stage = 0
    private var failed = false
    private var accent = ChatThemeColors.accent(context)
    private var secondary = ChatThemeColors.secondary(context)
    private var phase = 0f
    private var animator: ValueAnimator? = null
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val packetPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 10.5f * resources.displayMetrics.scaledDensity
        typeface = com.jarvis.assistant.util.JarvisFonts.medium
    }
    private val tick = Path()
    private val starPath = Path()
    private val packetMatrix = Matrix()
    private var packetShader: LinearGradient? = null
    private var packetKey = 0L

    fun show(newStage: Int, isFailed: Boolean, accentColor: Int) {
        stage = newStage
        failed = isFailed
        accent = accentColor
        secondary = ChatThemeColors.secondary(context)
        contentDescription = if (stage >= CreationStages.LABELS.size) {
            "Creation finished"
        } else {
            "Creating: ${CreationStages.LABELS[stage.coerceAtLeast(0)]}"
        }
        refreshAnimation()
        invalidate()
    }

    private fun refreshAnimation() {
        val wanted = !failed && stage < CreationStages.LABELS.size && isAttachedToWindow && isShown && GlassMotion.animationsOn(this)
        if (!wanted) {
            animator?.cancel()
            animator = null
            return
        }
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); refreshAnimation() }
    override fun onDetachedFromWindow() { animator?.cancel(); animator = null; super.onDetachedFromWindow() }
    override fun onVisibilityAggregated(isVisible: Boolean) { super.onVisibilityAggregated(isVisible); refreshAnimation() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (52 * d).toInt())
    }

    private fun buildMiniStar(cx: Float, cy: Float, outerR: Float, innerR: Float, rotDeg: Float) {
        starPath.reset()
        val steps = 24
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
    }

    override fun onDraw(canvas: Canvas) {
        val n = CreationStages.LABELS.size
        val slot = width / n.toFloat()
        val cy = 18f * d
        val r = 8.8f * d
        val muted = ChatThemeColors.textSecondary(context)
        val done = ChatThemeColors.success(context)
        val bad = ChatThemeColors.error(context)

        val shaderKey = (accent.toLong() shl 32) xor (secondary.toLong() and 0xFFFFFFFFL)
        if (packetShader == null || packetKey != shaderKey) {
            packetKey = shaderKey
            packetShader = LinearGradient(
                0f, 0f, 1f, 0f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(accent, 0),
                    secondary,
                    ColorUtils.blendARGB(accent, ChatThemeColors.textPrimary(context), 0.35f),
                    ColorUtils.setAlphaComponent(accent, 0)
                ),
                floatArrayOf(0f, 0.38f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            packetPaint.shader = packetShader
            packetPaint.strokeWidth = 2.6f * d
            packetPaint.style = Paint.Style.STROKE
            packetPaint.strokeCap = Paint.Cap.ROUND
        }

        // Connector tracks with directional Carbon photon stream into active node
        for (i in 0 until n - 1) {
            val x1 = slot * (i + 0.5f) + r + 3.5f * d
            val x2 = slot * (i + 1.5f) - r - 3.5f * d
            if (x2 <= x1) continue
            stroke.strokeWidth = 1.8f * d
            stroke.color = if (i < stage) ColorUtils.setAlphaComponent(done, 210) else ColorUtils.setAlphaComponent(muted, 48)
            canvas.drawLine(x1, cy, x2, cy, stroke)
            if (!failed && i == stage - 1 && stage < n) {
                val len = x2 - x1
                val pulseW = (len * 0.45f).coerceAtLeast(16f * d)
                val headX = x1 + (len + pulseW) * phase
                val tailX = (headX - pulseW).coerceAtLeast(x1)
                val drawEnd = headX.coerceAtMost(x2)
                if (drawEnd > tailX) {
                    packetMatrix.setScale(pulseW, 1f)
                    packetMatrix.postTranslate(headX - pulseW, 0f)
                    packetShader?.setLocalMatrix(packetMatrix)
                    canvas.drawLine(tailX, cy, drawEnd, cy, packetPaint)
                }
            }
        }

        // Carbon Stage Nodes
        for (i in 0 until n) {
            val cx = slot * (i + 0.5f)
            val isDone = i < stage
            val isLive = i == stage
            val color = if (isDone) done else if (isLive) (if (failed) bad else accent) else muted

            if (isLive && !failed) {
                val ripple = phase
                fill.color = ColorUtils.setAlphaComponent(accent, (68 * (1f - ripple)).toInt().coerceIn(0, 255))
                canvas.drawCircle(cx, cy, r + 8.5f * d * ripple, fill)
                stroke.color = ColorUtils.setAlphaComponent(secondary, (90 * (1f - ripple)).toInt().coerceIn(0, 255))
                stroke.strokeWidth = 1.1f * d
                canvas.drawCircle(cx, cy, r + 6.0f * d * ripple, stroke)
            }

            fill.color = ColorUtils.setAlphaComponent(color, if (isDone || isLive) 42 else 14)
            canvas.drawCircle(cx, cy, r, fill)
            stroke.color = ColorUtils.setAlphaComponent(color, if (isDone || isLive) 255 else 82)
            stroke.strokeWidth = if (isLive) 1.8f * d else 1.4f * d
            canvas.drawCircle(cx, cy, r, stroke)

            if (isDone) {
                tick.reset()
                tick.moveTo(cx - 3.8f * d, cy + 0.2f * d)
                tick.lineTo(cx - 1.0f * d, cy + 3.0f * d)
                tick.lineTo(cx + 4.2f * d, cy - 2.8f * d)
                canvas.drawPath(tick, stroke)
            } else if (isLive) {
                fill.color = color
                if (failed) {
                    canvas.drawCircle(cx, cy, 3.4f * d, fill)
                } else {
                    val outer = 4.9f * d * (0.90f + 0.14f * sin(phase * 2f * PI.toFloat()))
                    val inner = outer * CarbonMotionMath.starInnerRatio(phase, 0.26f, 0.42f)
                    buildMiniStar(cx, cy, outer, inner, phase * 90f)
                    canvas.drawPath(starPath, fill)
                }
            }

            label.color = if (isDone || isLive) ChatThemeColors.textPrimary(context) else muted
            label.isFakeBoldText = isLive
            canvas.drawText(CreationStages.LABELS[i], cx, 43.5f * d, label)
        }
    }
}
