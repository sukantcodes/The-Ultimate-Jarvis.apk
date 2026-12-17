package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.provider.StepState
import com.jarvis.assistant.provider.TurnActivity
import com.jarvis.assistant.provider.filesTouched
import com.jarvis.assistant.util.JarvisFonts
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
 * Creation progress as one quiet line: four small marks on a hairline with small-caps labels
 * beneath. Completed stretch is a thin success line, the live mark breathes faintly, queued
 * marks wait as hollow dots. 46dp tall, full chat width, no blocks or arcs.
 */
class CreationStageView(context: Context) : View(context) {
    private var stage = 0
    private var failed = false
    private var kind = ModeMotionKind.DEVELOP
    private var accent = ChatThemeColors.accent(context)
    private var partner = kind.partner(context)
    private var phase = 0f
    private var animator: ValueAnimator? = null
    private val d = resources.displayMetrics.density
    private val painter = ModeGlyphPainter(d)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 9.5f * resources.displayMetrics.scaledDensity
        typeface = JarvisFonts.semibold
        letterSpacing = 0.12f
    }

    /** Parent wiring (optional): tint the line with a mode's accent. Defaults to Develop. */
    fun setMode(newKind: ModeMotionKind) {
        kind = newKind
        partner = kind.partner(context)
        invalidate()
    }

    fun setMode(mode: ChatWorkMode) = setMode(ModeMotionKind.of(mode))
    fun setModeKey(key: String?) = setMode(ModeMotionKind.of(key))

    fun show(newStage: Int, isFailed: Boolean, accentColor: Int) {
        stage = newStage
        failed = isFailed
        accent = accentColor
        partner = kind.partner(context)
        contentDescription = if (stage >= CreationStages.LABELS.size) {
            "Creation finished"
        } else {
            "Creating: ${CreationStages.LABELS[stage.coerceAtLeast(0)]}"
        }
        refreshAnimation()
        invalidate()
    }

    /** Convenience binding straight from a turn snapshot; hides itself when not creating. */
    fun bind(activity: TurnActivity, accentColor: Int) {
        val of = CreationStages.of(activity)
        visibility = if (of < 0) GONE else VISIBLE
        if (of < 0) return
        kind = ModeMotionKind.of(activity.mode)
        val files = activity.filesTouched().size
        show(of, activity.failed, accentColor)
        if (files > 0) {
            contentDescription = "$contentDescription, $files ${if (files == 1) "file" else "files"}"
        }
    }

    private fun refreshAnimation() {
        val wanted = !failed && stage < CreationStages.LABELS.size &&
            isAttachedToWindow && isShown && GlassMotion.animationsOn(this)
        if (!wanted) {
            animator?.cancel()
            animator = null
            return
        }
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2_400L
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
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (46 * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val n = CreationStages.LABELS.size
        if (width == 0) return
        val slot = width / n.toFloat()
        val muted = ChatThemeColors.textMuted(context)
        val doneColor = ChatThemeColors.success(context)
        val t = System.currentTimeMillis()
        val lineY = 15f * d
        fun cx(i: Int): Float = slot * (i + 0.5f)

        // Hairline through every mark; completed stretch in success.
        line.strokeWidth = 1.2f * d
        line.color = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 180)
        canvas.drawLine(cx(0), lineY, cx(n - 1), lineY, line)
        val doneUpto = minOf(stage, n - 1)
        if (stage > 0) {
            line.color = ColorUtils.setAlphaComponent(
                if (failed) ChatThemeColors.error(context) else doneColor, 210
            )
            canvas.drawLine(cx(0), lineY, cx(doneUpto), lineY, line)
        }

        for (i in 0 until n) {
            val isDone = i < stage
            val isLive = i == stage && stage < n
            val status = when {
                isDone -> StepSubStatus.DONE
                isLive && failed -> StepSubStatus.FAILED
                isLive && i == 2 -> StepSubStatus.VERIFYING
                isLive -> StepSubStatus.RUNNING
                else -> StepSubStatus.PENDING
            }
            val color = ModeMotion.statusColor(context, status, accent)
            val r = (if (isLive) 9.5f else 8f) * d
            if (isLive && !failed) {
                val pulse = 0.5f + 0.5f * sin(phase * 2f * Math.PI.toFloat())
                painter.fill.color = color
                painter.fill.alpha = (18 + 24 * pulse).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx(i), lineY, r + (3f + 2f * pulse) * d, painter.fill)
                painter.fill.alpha = 255
            }
            painter.fill.color = ChatThemeColors.sheetSurfaceColor(context)
            painter.fill.alpha = 235
            canvas.drawCircle(cx(i), lineY, r * 0.86f, painter.fill)
            painter.fill.alpha = 255
            painter.drawStatusNode(canvas, status, cx(i), lineY, r, t, color, partner)

            label.color = when {
                isLive && failed -> ChatThemeColors.error(context)
                isDone || isLive -> ChatThemeColors.textPrimary(context)
                else -> muted
            }
            label.alpha = if (isDone) 170 else 255
            canvas.drawText(CreationStages.LABELS[i].uppercase(), cx(i), 40f * d, label)
            label.alpha = 255
        }
    }
}
