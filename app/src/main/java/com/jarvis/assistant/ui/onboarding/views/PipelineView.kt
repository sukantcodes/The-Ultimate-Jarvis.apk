package com.jarvis.assistant.ui.onboarding.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.MotionEvent
import com.jarvis.assistant.ui.onboarding.Palette
import com.jarvis.assistant.ui.onboarding.dp
import com.jarvis.assistant.ui.onboarding.withAlpha
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.abs
import kotlin.math.sin

/**
 * Eight-stage neural workflow conduit:
 * glowing data packets travel along the line; tapping any node pins that stage interactively.
 */
class PipelineView(context: Context, private val stageCount: Int) : LoopingView(context, stageCount * STAGE_MS) {

    private var pinned = -1
    private var lastReported = -1
    var onStageChanged: ((Int) -> Unit)? = null

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val nodePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = JarvisFonts.hudBold
    }

    init {
        isClickable = true
    }

    private fun currentStage(): Int = when {
        pinned >= 0 -> pinned
        !isLooping -> 0
        else -> (phase * stageCount).toInt().coerceIn(0, stageCount - 1)
    }

    private fun stageProgress(): Float = if (pinned >= 0 || !isLooping) 0f else (phase * stageCount) % 1f

    override fun onPhase(phase: Float) {
        report(currentStage())
    }

    private fun report(stage: Int) {
        if (stage != lastReported) {
            lastReported = stage
            onStageChanged?.invoke(stage)
        }
    }

    fun pin(stage: Int) {
        pinned = if (stage in 0 until stageCount) stage else -1
        invalidate()
        report(currentStage())
    }

    fun restart() {
        pinned = -1
        invalidate()
        report(currentStage())
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(dp(300), widthMeasureSpec), dp(58))
    }

    private fun nodeX(i: Int): Float {
        val pad = dp(22).toFloat()
        return pad + i * (width - 2f * pad) / (stageCount - 1).coerceAtLeast(1)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            var best = 0
            var bestDistance = Float.MAX_VALUE
            for (i in 0 until stageCount) {
                val d = abs(event.x - nodeX(i))
                if (d < bestDistance) {
                    bestDistance = d
                    best = i
                }
            }
            pin(best)
            performClick()
            return true
        }
        return event.action == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDraw(canvas: Canvas) {
        if (stageCount < 2 || width <= 0) return
        val stage = currentStage()
        val frac = stageProgress()
        val cy = height / 2f
        val radius = minOf(dp(15).toFloat(), (width - dp(44)) / (stageCount - 1) * 0.36f)

        linePaint.strokeWidth = dp(3).toFloat()
        for (i in 0 until stageCount - 1) {
            val x1 = nodeX(i)
            val x2 = nodeX(i + 1)
            val fill = when {
                i < stage -> 1f
                i == stage -> frac
                else -> 0f
            }
            linePaint.shader = null
            linePaint.color = withAlpha(Palette.TEXT, 32)
            canvas.drawLine(x1, cy, x2, cy, linePaint)
            if (fill > 0f) {
                val endX = x1 + (x2 - x1) * fill
                linePaint.shader = LinearGradient(
                    x1, cy, endX, cy,
                    Palette.CYAN, Palette.VIOLET,
                    Shader.TileMode.CLAMP
                )
                canvas.drawLine(x1, cy, endX, cy, linePaint)
                linePaint.shader = null
                if (fill < 1f) {
                    nodePaint.color = withAlpha(Palette.TEXT, 220)
                    canvas.drawCircle(endX, cy, dp(3).toFloat(), nodePaint)
                }
            }
        }

        numberPaint.textSize = radius * 0.92f
        for (i in 0 until stageCount) {
            val x = nodeX(i)
            when {
                i == stage -> {
                    val pulse = 0.5f + 0.5f * sin(phase * TWO_PI * 4f)
                    nodePaint.color = withAlpha(Palette.CYAN, (52 + 78 * pulse).toInt())
                    canvas.drawCircle(x, cy, radius * (1.42f + 0.25f * pulse), nodePaint)
                    nodePaint.color = Palette.CYAN
                    canvas.drawCircle(x, cy, radius, nodePaint)
                    strokePaint.strokeWidth = dp(1).toFloat()
                    strokePaint.color = withAlpha(Palette.TEXT, 190)
                    canvas.drawCircle(x, cy, radius, strokePaint)
                    numberPaint.color = Palette.BG
                }
                i < stage -> {
                    nodePaint.color = Palette.BLUE
                    canvas.drawCircle(x, cy, radius * 0.9f, nodePaint)
                    numberPaint.color = Palette.TEXT
                }
                else -> {
                    nodePaint.color = Palette.BG_SOFT
                    canvas.drawCircle(x, cy, radius * 0.88f, nodePaint)
                    strokePaint.strokeWidth = dp(1).toFloat()
                    strokePaint.color = withAlpha(Palette.TEXT, 48)
                    canvas.drawCircle(x, cy, radius * 0.88f, strokePaint)
                    numberPaint.color = Palette.TEXT_DIM
                }
            }
            val dy = -(numberPaint.descent() + numberPaint.ascent()) / 2f
            canvas.drawText((i + 1).toString(), x, cy + dy, numberPaint)
        }
    }

    private companion object {
        const val STAGE_MS = 1_500L
    }
}
