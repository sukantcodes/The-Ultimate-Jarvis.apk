package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.provider.StepState
import com.jarvis.assistant.provider.TurnActivity
import kotlin.math.PI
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

/** An animated four-stage track: finished stages are ticked, the live one pulses and light flows towards it. */
class CreationStageView(context: Context) : View(context) {
    private var stage = 0
    private var failed = false
    private var accent = ChatThemeColors.accent(context)
    private var phase = 0f
    private var animator: ValueAnimator? = null
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 11f * resources.displayMetrics.scaledDensity }
    private val tick = Path()

    fun show(newStage: Int, isFailed: Boolean, accentColor: Int) {
        stage = newStage
        failed = isFailed
        accent = accentColor
        contentDescription = if (stage >= CreationStages.LABELS.size) "Creation finished" else "Creating: ${CreationStages.LABELS[stage.coerceAtLeast(0)]}"
        refreshAnimation()
        invalidate()
    }

    private fun refreshAnimation() {
        val wanted = !failed && stage < CreationStages.LABELS.size && isAttachedToWindow && isShown && GlassMotion.animationsOn(this)
        if (!wanted) { animator?.cancel(); animator = null; return }
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500L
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
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (58 * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val n = CreationStages.LABELS.size
        val slot = width / n.toFloat()
        val cy = 20f * d
        val r = 9f * d
        val muted = ChatThemeColors.textSecondary(context)
        val done = ChatThemeColors.success(context)
        val bad = ChatThemeColors.error(context)
        for (i in 0 until n - 1) {
            val x1 = slot * (i + 0.5f) + r + 4 * d
            val x2 = slot * (i + 1.5f) - r - 4 * d
            stroke.strokeWidth = 2f * d
            stroke.color = if (i < stage) done else ColorUtils.setAlphaComponent(muted, 55)
            canvas.drawLine(x1, cy, x2, cy, stroke)
            if (!failed && i == stage - 1 && stage < n) {
                val head = x1 + (x2 - x1) * phase
                stroke.color = accent
                stroke.strokeWidth = 3f * d
                canvas.drawLine((head - 14 * d).coerceAtLeast(x1), cy, head, cy, stroke)
            }
        }
        for (i in 0 until n) {
            val cx = slot * (i + 0.5f)
            val isDone = i < stage
            val isLive = i == stage
            val color = if (isDone) done else if (isLive) (if (failed) bad else accent) else muted
            if (isLive && !failed) {
                fill.color = ColorUtils.setAlphaComponent(accent, (70 * (1f - phase)).toInt())
                canvas.drawCircle(cx, cy, r + 9f * d * phase, fill)
            }
            fill.color = ColorUtils.setAlphaComponent(color, if (isDone || isLive) 45 else 18)
            canvas.drawCircle(cx, cy, r, fill)
            stroke.color = ColorUtils.setAlphaComponent(color, if (isDone || isLive) 255 else 90)
            stroke.strokeWidth = 1.6f * d
            canvas.drawCircle(cx, cy, r, stroke)
            if (isDone) {
                tick.reset()
                tick.moveTo(cx - 4 * d, cy)
                tick.lineTo(cx - 1 * d, cy + 3 * d)
                tick.lineTo(cx + 4.5f * d, cy - 3 * d)
                canvas.drawPath(tick, stroke)
            } else if (isLive) {
                fill.color = color
                val breathe = if (failed) 1f else 0.8f + 0.2f * sin(phase * 2 * PI).toFloat()
                canvas.drawCircle(cx, cy, 3.6f * d * breathe, fill)
            }
            label.color = if (isDone || isLive) ChatThemeColors.textPrimary(context) else muted
            label.isFakeBoldText = isLive
            canvas.drawText(CreationStages.LABELS[i], cx, 48f * d, label)
        }
    }
}
