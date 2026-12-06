package com.jarvis.assistant.ui.onboarding.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import com.jarvis.assistant.onboarding.StepState
import com.jarvis.assistant.ui.onboarding.Palette
import com.jarvis.assistant.ui.onboarding.dp
import com.jarvis.assistant.ui.onboarding.withAlpha
import kotlin.math.sin

/**
 * Holographic telemetry rail across onboarding stages:
 * completed emerald nodes, skipped amber nodes, and an active glowing scanner segment.
 */
class StepRailView(context: Context) : LoopingView(context, 2_200L) {

    private var states: List<StepState> = emptyList()
    private var current = 0

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val beaconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    fun update(newStates: List<StepState>, newCurrent: Int) {
        states = newStates
        current = newCurrent
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(dp(260), widthMeasureSpec), dp(14))
    }

    override fun onDraw(canvas: Canvas) {
        val n = states.size
        if (n == 0) return
        val gap = dp(5).toFloat()
        val segment = (width - gap * (n - 1)) / n
        val barHeight = dp(5).toFloat()
        val cy = height / 2f
        val top = cy - barHeight / 2f
        val pulse = 0.68f + 0.32f * sin(phase * TWO_PI)

        for (i in 0 until n) {
            val left = i * (segment + gap)
            rect.set(left, top, left + segment, top + barHeight)
            val corner = barHeight / 2f

            when {
                i == current -> {
                    paint.shader = LinearGradient(
                        left, 0f, left + segment, 0f,
                        intArrayOf(Palette.CYAN, Palette.BLUE, Palette.VIOLET),
                        null,
                        Shader.TileMode.CLAMP
                    )
                    paint.alpha = (185 + 70 * pulse).toInt().coerceIn(0, 255)
                    canvas.drawRoundRect(rect, corner, corner, paint)
                    paint.shader = null

                    // Animated energy scanner tip inside current segment
                    val scanX = left + corner + (segment - barHeight) * phase
                    beaconPaint.color = withAlpha(Palette.CYAN, 95)
                    canvas.drawCircle(scanX, cy, dp(6).toFloat(), beaconPaint)
                    beaconPaint.color = Palette.TEXT
                    canvas.drawCircle(scanX, cy, dp(2).toFloat(), beaconPaint)
                }
                states[i] == StepState.COMPLETED -> {
                    paint.color = withAlpha(Palette.MINT, 225)
                    canvas.drawRoundRect(rect, corner, corner, paint)
                }
                states[i] == StepState.SKIPPED -> {
                    paint.color = withAlpha(Palette.AMBER, 165)
                    canvas.drawRoundRect(rect, corner, corner, paint)
                }
                else -> {
                    paint.color = withAlpha(Palette.TEXT, 30)
                    canvas.drawRoundRect(rect, corner, corner, paint)
                }
            }
        }
    }
}
