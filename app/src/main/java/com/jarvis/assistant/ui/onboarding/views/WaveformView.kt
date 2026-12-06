package com.jarvis.assistant.ui.onboarding.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import com.jarvis.assistant.ui.onboarding.Palette
import com.jarvis.assistant.ui.onboarding.dp
import com.jarvis.assistant.ui.onboarding.withAlpha
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Interactive dual-spectrum voice visualizer:
 * mirrored crystal bars with horizontal gradient shader, harmonic sine ribbon,
 * and touch/drag acoustic surge.
 */
class WaveformView(context: Context) : LoopingView(context, 1_400L) {

    var style: Int = 0
        set(value) {
            field = value
            invalidate()
        }

    var active: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bar = RectF()
    private val ribbon = Path()
    private val bars = 32
    private var touchNormX = -1f

    init {
        isClickable = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0) return
        val shader = LinearGradient(
            0f, 0f, w.toFloat(), 0f,
            intArrayOf(Palette.CYAN, Palette.BLUE, Palette.VIOLET, Palette.MINT),
            null,
            Shader.TileMode.CLAMP
        )
        barPaint.shader = shader
        ribbonPaint.shader = shader
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                touchNormX = (event.x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                touchNormX = -1f
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = resolveSize(dp(70), heightMeasureSpec)
        setMeasuredDimension(resolveSize(dp(260), widthMeasureSpec), h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val t = phase * TWO_PI
        val slot = w / bars
        val barWidth = slot * 0.48f

        ribbon.reset()
        for (i in 0 until bars) {
            val normX = (i + 0.5f) / bars
            val envelope = sin(PI.toFloat() * normX)
            var level = if (!active) 0.08f else when (style) {
                1 -> 0.16f + 0.84f * abs(sin(t * 5f + i * 0.88f)) * max(0f, cos(t * 2f + i * 0.22f))
                else -> 0.20f + 0.62f * abs(sin(t * 3f + i * 0.52f)) + 0.22f * abs(cos(t * 2f - i * 0.3f))
            }
            if (touchNormX >= 0f) {
                val dist = normX - touchNormX
                val boost = exp(-(dist * dist) / 0.018f) * 0.65f
                level = (level + boost).coerceAtMost(1.1f)
            }
            val barHeight = max(dp(3).toFloat(), level * envelope * h * 0.86f)
            val cx = slot * (i + 0.5f)
            bar.set(cx - barWidth / 2f, (h - barHeight) / 2f, cx + barWidth / 2f, (h + barHeight) / 2f)
            barPaint.alpha = (if (active) 225 else 110)
            canvas.drawRoundRect(bar, barWidth / 2f, barWidth / 2f, barPaint)

            val waveY = h / 2f + sin(normX * PI.toFloat() * 4f + t * 2f) * (barHeight * 0.34f)
            if (i == 0) ribbon.moveTo(cx, waveY) else ribbon.lineTo(cx, waveY)
        }

        ribbonPaint.strokeWidth = dp(2).toFloat()
        ribbonPaint.alpha = if (active) 170 else 60
        canvas.drawPath(ribbon, ribbonPaint)
    }
}
