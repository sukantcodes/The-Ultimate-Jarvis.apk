package com.jarvis.assistant.ui.call

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.GlassMotion
import kotlin.math.min
import kotlin.math.sin

/**
 * Lightweight 60fps voice-reactive halo ring around the Live Call pet circle.
 * Uses pure Canvas strokes with dynamic theme colors (zero static hex, zero blur).
 * Automatically pauses when detached, hidden, or animations are turned off.
 */
class CallVoiceRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /**
     * When true, draws concentric rounded-rectangle rings hugging the portrait pet card
     * instead of circular rings (matching the 448x768 CALL_IDLE card seamlessly).
     */
    var useRoundedRectMode: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private var cardWidthPx = 0f
    private var cardHeightPx = 0f
    private var cardCornerRadiusPx = 0f
    private val ringRect = RectF()

    private val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val density = resources.displayMetrics.density

    private var targetLevel = 0f
    private var smoothLevel = 0f
    private var activeSpeaking = false
    private var muted = false
    private var running = false
    private var phase = 0f

    private var accentColor = ChatThemeColors.accent(context)
    private var errorColor = ChatThemeColors.error(context)

    private val ticker = object : Runnable {
        override fun run() {
            if (!running || !isAttachedToWindow || !isShown) {
                running = false
                return
            }
            val gain = if (targetLevel > smoothLevel) 0.42f else 0.16f
            smoothLevel += (targetLevel - smoothLevel) * gain
            phase += if (activeSpeaking) 0.11f else 0.045f
            invalidate()
            postOnAnimation(this)
        }
    }

    fun refreshTheme() {
        accentColor = ChatThemeColors.accent(context)
        errorColor = ChatThemeColors.error(context)
        invalidate()
    }

    /** Synchronizes the rounded-rect halo tightly around the portrait pet card dimensions. */
    fun setCardGeometry(widthPx: Int, heightPx: Int, cornerRadiusPx: Float) {
        val nw = widthPx.toFloat().coerceAtLeast(0f)
        val nh = heightPx.toFloat().coerceAtLeast(0f)
        val nr = cornerRadiusPx.coerceAtLeast(0f)
        if (nw == cardWidthPx && nh == cardHeightPx && nr == cardCornerRadiusPx) return
        cardWidthPx = nw
        cardHeightPx = nh
        cardCornerRadiusPx = nr
        invalidate()
    }

    fun setVoiceState(level: Float, speaking: Boolean, isMuted: Boolean) {
        targetLevel = if (isMuted) 0f else LiveCallController.ringAmplitude(level)
        activeSpeaking = speaking
        muted = isMuted
        if (!GlassMotion.animationsOn(this)) {
            smoothLevel = if (isMuted) 0f else targetLevel * 0.5f
            invalidate()
            return
        }
        ensureRunning()
    }

    private fun ensureRunning() {
        if (running || !isAttachedToWindow || !isShown) return
        running = true
        postOnAnimation(ticker)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshTheme()
        if (GlassMotion.animationsOn(this)) ensureRunning()
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && GlassMotion.animationsOn(this)) ensureRunning()
        else {
            running = false
            removeCallbacks(ticker)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val baseColor = if (muted) errorColor else accentColor
        val wave = (0.5f + 0.5f * sin(phase.toDouble()).toFloat())
        val amp = if (muted) 0f else smoothLevel
        val t = SystemClock.uptimeMillis()
        val gentleBreath = if (GlassMotion.animationsOn(this) && !muted) {
            (0.5f + 0.5f * sin((t / 1400.0))).toFloat()
        } else 0f

        innerPaint.strokeWidth = (2.2f + amp * 1.8f) * density
        innerPaint.color = ColorUtils.setAlphaComponent(baseColor, (if (muted) 95 else (110 + amp * 115).toInt()).coerceIn(0, 255))

        midPaint.strokeWidth = 1.6f * density
        midPaint.color = ColorUtils.setAlphaComponent(baseColor, (if (muted) 40 else (55 + amp * 85).toInt()).coerceIn(0, 255))

        if (useRoundedRectMode && cardWidthPx > 0f && cardHeightPx > 0f) {
            val baseLeft = (width - cardWidthPx) / 2f
            val baseTop = (height - cardHeightPx) / 2f
            val baseRight = baseLeft + cardWidthPx
            val baseBottom = baseTop + cardHeightPx
            val maxExpand = min(baseLeft, baseTop) - 2f * density
            if (maxExpand <= 0f) return

            val innerE = (3f * density + amp * 5.5f * density + gentleBreath * 1.8f * density).coerceAtMost(maxExpand)
            val midE = (8.5f * density + amp * 10.5f * density + wave * 2.5f * density).coerceAtMost(maxExpand)
            val outerE = (14f * density + amp * 15f * density + wave * 3.5f * density).coerceAtMost(maxExpand)

            drawExpandedRoundRect(canvas, baseLeft, baseTop, baseRight, baseBottom, innerE, innerPaint)
            drawExpandedRoundRect(canvas, baseLeft, baseTop, baseRight, baseBottom, midE, midPaint)
            if (!muted) {
                outerPaint.strokeWidth = 1.1f * density
                outerPaint.color = ColorUtils.setAlphaComponent(baseColor, (22 + amp * 60 + wave * 18).toInt().coerceIn(0, 255))
                drawExpandedRoundRect(canvas, baseLeft, baseTop, baseRight, baseBottom, outerE, outerPaint)
            }
            return
        }

        val cx = width / 2f
        val cy = height / 2f
        val maxR = min(width, height) / 2f - 4f * density
        if (maxR <= 0f) return

        val baseRadius = maxR * 0.78f
        val innerR = baseRadius + amp * 10f * density + gentleBreath * 3f * density
        val midR = (baseRadius + 12f * density + amp * 18f * density + wave * 4f * density).coerceAtMost(maxR)
        val outerR = (baseRadius + 22f * density + amp * 26f * density + wave * 6f * density).coerceAtMost(maxR)

        canvas.drawCircle(cx, cy, innerR.coerceAtMost(maxR), innerPaint)
        canvas.drawCircle(cx, cy, midR, midPaint)

        if (!muted) {
            outerPaint.strokeWidth = 1.1f * density
            outerPaint.color = ColorUtils.setAlphaComponent(baseColor, (22 + amp * 60 + wave * 18).toInt().coerceIn(0, 255))
            canvas.drawCircle(cx, cy, outerR, outerPaint)
        }
    }

    private fun drawExpandedRoundRect(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        expand: Float,
        paint: Paint
    ) {
        ringRect.set(left - expand, top - expand, right + expand, bottom + expand)
        val radius = cardCornerRadiusPx + expand
        canvas.drawRoundRect(ringRect, radius, radius, paint)
    }
}
