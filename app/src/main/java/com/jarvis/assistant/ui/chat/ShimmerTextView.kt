package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import android.util.AttributeSet
import android.view.animation.LinearInterpolator
import android.widget.TextView
import kotlin.math.max

class ShimmerTextView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : TextView(context, attrs) {
    var shimmering: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) start() else stop()
            invalidate()
        }
    var shimmerColor: Int = ChatThemeColors.accent(context)

    private val shaderMatrix = Matrix()
    private var shader: LinearGradient? = null
    private var shaderBase = 0
    private var shaderBand = 0f
    private var shaderHighlight = 0
    private var phase = 0f
    private var animator: ValueAnimator? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (shimmering && isShown) start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && shimmering) start() else stop()
    }

    private fun start() {
        if (animator != null || !isAttachedToWindow || !isShown || !GlassMotion.animationsOn(this)) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1550
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun stop() {
        animator?.cancel()
        animator = null
        paint.shader = null
    }

    override fun onDraw(canvas: Canvas) {
        if (shimmering && width > 0) {
            val base = currentTextColor
            val secondary = ChatThemeColors.secondary(context)
            val band = max(width * 0.58f, 52f)
            if (shader == null || shaderBase != base || shaderBand != band || shaderHighlight != shimmerColor) {
                shader = LinearGradient(
                    0f, 0f, band, 0f,
                    intArrayOf(base, secondary, shimmerColor, base),
                    floatArrayOf(0f, 0.35f, 0.65f, 1f),
                    Shader.TileMode.CLAMP
                )
                shaderBase = base
                shaderBand = band
                shaderHighlight = shimmerColor
            }
            shaderMatrix.setTranslate(phase * (width + band) - band, 0f)
            shader?.setLocalMatrix(shaderMatrix)
            paint.shader = shader
        } else {
            paint.shader = null
        }
        super.onDraw(canvas)
    }
}
