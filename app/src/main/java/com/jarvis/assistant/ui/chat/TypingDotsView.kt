package com.jarvis.assistant.ui.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/**
 * Muse-style "Jarvis is typing": three soft dots in a small bubble, rising and fading in a wave.
 * The bubble uses the same tint as a reply bubble, so it turns into the answer without a colour jump.
 * It only animates while it is on screen (and system animations are on).
 */
class TypingDotsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val d = resources.displayMetrics.density
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private var animator: ValueAnimator? = null

    init {
        refreshColors()
    }

    fun refreshColors() {
        bubblePaint.color = ColorUtils.blendARGB(
            ChatThemeColors.textPrimary(context),
            ChatThemeColors.opaqueThemeBase(context),
            if (ChatThemeColors.isLight(context)) 0.935f else 0.90f
        )
        dotPaint.color = ChatThemeColors.textMuted(context)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((58f * d).toInt(), (36f * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRoundRect(0f, 0f, w, h, h / 2f, h / 2f, bubblePaint)
        val r = 3.6f * d
        val gap = 11f * d
        val cx = w / 2f
        val cy = h / 2f
        for (i in 0..2) {
            val wave = sin((phase - i * 0.18f) * 2f * PI).toFloat()
            val lift = max(0f, wave)
            dotPaint.alpha = (110 + 145 * lift).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx + (i - 1) * gap, cy - lift * 3.2f * d, r * (1f + 0.12f * lift), dotPaint)
        }
    }

    private fun sync() {
        val shouldRun = isAttachedToWindow && isShown && GlassMotion.animationsOn(this)
        if (shouldRun) {
            if (animator?.isRunning == true) return
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1100L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            animator?.cancel()
            animator = null
            phase = 0.25f
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshColors()
        sync()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        sync()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        sync()
    }
}
