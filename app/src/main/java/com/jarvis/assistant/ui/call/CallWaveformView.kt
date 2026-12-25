package com.jarvis.assistant.ui.call

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.ui.call.lipsync.CallState
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.GlassMotion
import kotlin.math.sin

/**
 * Lightweight 60fps Muse-style waveform bars for the Live Call screen.
 * Spec (`00-START-HERE-GUIDE.md` §2): 44dp height, 4dp wide bars, 4dp gap, rounded ends.
 * Automatically pauses when detached, hidden, or animations are disabled. Zero per-frame allocations.
 */
class CallWaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val barWidthPx = 4f * density
    private val barGapPx = 4f * density
    private val barRadiusPx = 2f * density
    private val barRect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private var accentColor = ChatThemeColors.accent(context)
    private var mutedColor = ChatThemeColors.textMuted(context)
    private var errorColor = ChatThemeColors.error(context)

    private var mode = CallState.WaveformMode.PULSE
    private var targetLevel = 0f
    private var smoothLevel = 0f
    private var phase = 0f
    private var running = false

    private val ticker = object : Runnable {
        override fun run() {
            if (!running || !isAttachedToWindow || !isShown) {
                running = false
                return
            }
            val gain = if (targetLevel > smoothLevel) 0.45f else 0.18f
            smoothLevel += (targetLevel - smoothLevel) * gain
            phase += when (mode) {
                CallState.WaveformMode.TTS_AUDIO -> 0.18f
                CallState.WaveformMode.USER_AUDIO -> 0.14f
                CallState.WaveformMode.THINKING_DOTS -> 0.10f
                CallState.WaveformMode.PULSE -> 0.08f
                else -> 0.04f
            }
            invalidate()
            postOnAnimation(this)
        }
    }

    fun refreshTheme() {
        accentColor = ChatThemeColors.accent(context)
        mutedColor = ChatThemeColors.textMuted(context)
        errorColor = ChatThemeColors.error(context)
        invalidate()
    }

    fun setState(waveformMode: CallState.WaveformMode, rawLevel: Float) {
        mode = waveformMode
        targetLevel = LiveCallController.ringAmplitude(rawLevel)
        if (!GlassMotion.animationsOn(this)) {
            smoothLevel = targetLevel * 0.5f
            invalidate()
            return
        }
        if (waveformMode == CallState.WaveformMode.NONE || waveformMode == CallState.WaveformMode.FLAT) {
            running = false
            removeCallbacks(ticker)
            smoothLevel = 0f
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
        if (GlassMotion.animationsOn(this) && mode != CallState.WaveformMode.NONE) ensureRunning()
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && GlassMotion.animationsOn(this) && mode != CallState.WaveformMode.NONE) {
            ensureRunning()
        } else {
            running = false
            removeCallbacks(ticker)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (mode == CallState.WaveformMode.NONE || width <= 0 || height <= 0) return

        val cy = height / 2f
        val maxHalfH = (height * 0.42f).coerceAtLeast(barWidthPx)

        // Thinking mode: exact 3 pulsing dots matching animation-spec.json
        if (mode == CallState.WaveformMode.THINKING_DOTS) {
            val dotR = 4.5f * density
            val spacing = 16f * density
            val cx = width / 2f
            for (i in -1..1) {
                val pulse = 0.5f + 0.5f * sin((phase + i * 1.1f).toDouble()).toFloat()
                paint.color = ColorUtils.setAlphaComponent(accentColor, (100 + pulse * 155).toInt().coerceIn(0, 255))
                canvas.drawCircle(cx + i * spacing, cy - pulse * 4f * density, dotR * (0.8f + pulse * 0.35f), paint)
            }
            return
        }

        val step = barWidthPx + barGapPx
        val count = ((width / step).toInt()).coerceIn(5, 19)
        val totalW = count * barWidthPx + (count - 1) * barGapPx
        var x = (width - totalW) / 2f
        val mid = (count - 1) / 2f

        paint.color = when (mode) {
            CallState.WaveformMode.TTS_AUDIO -> accentColor
            CallState.WaveformMode.USER_AUDIO -> ColorUtils.setAlphaComponent(accentColor, 220)
            CallState.WaveformMode.PULSE -> ColorUtils.setAlphaComponent(accentColor, 170)
            else -> ColorUtils.setAlphaComponent(mutedColor, 120)
        }

        for (i in 0 until count) {
            val dist = kotlin.math.abs(i - mid) / maxOf(1f, mid)
            val envelope = (1f - dist * 0.65f).coerceAtLeast(0.25f)
            val wave = 0.5f + 0.5f * sin((phase + i * 0.68f).toDouble()).toFloat()
            val halfH = when (mode) {
                CallState.WaveformMode.TTS_AUDIO, CallState.WaveformMode.USER_AUDIO ->
                    (3f * density + (0.18f + smoothLevel * 0.82f) * maxHalfH * envelope * (0.45f + wave * 0.55f))
                CallState.WaveformMode.PULSE ->
                    (3f * density + maxHalfH * 0.42f * envelope * (0.35f + wave * 0.65f))
                CallState.WaveformMode.FLAT -> 2.2f * density
                else -> 2.2f * density
            }.coerceIn(2f * density, maxHalfH)

            barRect.set(x, cy - halfH, x + barWidthPx, cy + halfH)
            canvas.drawRoundRect(barRect, barRadiusPx, barRadiusPx, paint)
            x += step
        }
    }
}
