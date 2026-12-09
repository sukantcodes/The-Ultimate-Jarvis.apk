package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.sin

private val carbonDecel = PathInterpolator(0.16f, 1f, 0.3f, 1f)

/**
 * Gemini 4 Carbon Photon Trace:
 * Sweeps a luminous dual-harmonic photon beam + bright leading spark across the active execution step.
 */
class ScanLineView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var color: Int = ChatThemeColors.accent(context)
        set(value) { field = value; shader = null; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaderMatrix = Matrix()
    private var shader: LinearGradient? = null
    private var shaderWidth = 0f
    private var phase = 0f
    private var animator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isShown) start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) start() else stop()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isShown) start() else stop()
    }

    private fun start() {
        if (animator != null || !isAttachedToWindow || !isShown || !GlassMotion.animationsOn(this)) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1350
            repeatCount = ValueAnimator.INFINITE
            interpolator = carbonDecel
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun stop() {
        animator?.cancel()
        animator = null
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val secondary = ChatThemeColors.secondary(context)
        val highlight = ChatThemeColors.textPrimary(context)
        paint.shader = null
        paint.color = color
        paint.alpha = 26
        canvas.drawRect(0f, 0f, w, h, paint)
        val band = w * 0.42f
        if (shader == null || shaderWidth != band) {
            shader = LinearGradient(
                0f, 0f, band, 0f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(secondary, 0),
                    secondary,
                    color,
                    ColorUtils.blendARGB(color, highlight, 0.55f),
                    ColorUtils.setAlphaComponent(color, 0)
                ),
                floatArrayOf(0f, 0.25f, 0.65f, 0.88f, 1f),
                Shader.TileMode.CLAMP
            )
            shaderWidth = band
        }
        val leadX = phase * (w + band) - band
        shaderMatrix.setTranslate(leadX, 0f)
        shader?.setLocalMatrix(shaderMatrix)
        paint.shader = shader
        paint.alpha = 240
        canvas.drawRect(0f, 0f, w, h, paint)

        // Bright leading photon dot
        val sparkX = leadX + band * 0.85f
        if (sparkX in 0f..w) {
            sparkPaint.color = ColorUtils.blendARGB(color, highlight, 0.65f)
            sparkPaint.alpha = (210 * sin(phase * PI.toFloat()).coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(sparkX, h / 2f, h * 0.85f, sparkPaint)
        }
    }
}
