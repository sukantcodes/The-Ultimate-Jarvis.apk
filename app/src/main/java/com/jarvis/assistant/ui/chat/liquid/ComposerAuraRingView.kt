package com.jarvis.assistant.ui.chat.liquid

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.ui.chat.GlassMotion
import com.jarvis.assistant.util.VenomMode
import kotlin.math.abs

/**
 * Answering-Only Volumetric Halo & Rotating Theme Rim for the ChatBox Composer:
 * - When idle: draws NOTHING (0% GPU) so the real AGSL Snell's-law chromatic refraction glass
 *   (`GlassOptics`) on `cardInputContainer` shines cleanly with zero fake borders.
 * - While JARVIS is answering ([setAnswering]): smoothly ignites a layered outer theme bloom
 *   and rotating 4-stop SweepGradient rim (`Matrix.setRotate()`, zero allocations in `onDraw`).
 */
class ComposerAuraRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var speedMultiplier: Float = 1.1f
        set(value) {
            field = value.coerceIn(0.25f, 2.5f)
        }

    private val density = resources.displayMetrics.density
    private val cornerRadiusPx = 28f * density
    private val rimInsetPx = 1.2f * density

    private var tones = LiquidPalette.resolve(context)
    private var venomActive = try { VenomMode.active() } catch (_: Throwable) { false }

    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
    }
    private val outerHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 8.0f * density
    }
    private val wideHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 15.0f * density
    }

    private val rect = RectF()
    private val sweepMatrix = Matrix()
    private var rimShader: SweepGradient? = null
    private var haloShader: SweepGradient? = null

    private var answering = false
    private var mix = 0f
    private var angleDeg = 0f
    private var lastMs = 0L
    private var running = false

    private val frame = object : Runnable {
        override fun run() {
            if (!running) return
            if (!isAttachedToWindow || !isShown) {
                stop()
                return
            }
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastMs) / 1000f).coerceIn(0f, 0.08f)
            lastMs = now

            val target = if (answering) 1f else 0f
            val rate = if (answering) 4.2f else 2.8f
            mix += (target - mix) * (dt * rate).coerceIn(0f, 1f)
            if (abs(target - mix) < 0.004f) mix = target

            if (mix > 0.004f) {
                angleDeg = (angleDeg + dt * 115f * speedMultiplier) % 360f
                invalidate()
                postOnAnimation(this)
            } else {
                stop()
                invalidate()
            }
        }
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setAnswering(active: Boolean) {
        if (answering == active) return
        answering = active
        if (!GlassMotion.animationsOn(this)) {
            mix = if (active) 1f else 0f
            invalidate()
            return
        }
        if (active || mix > 0.004f) start()
    }

    fun refreshTheme() {
        val next = LiquidPalette.resolve(context)
        val nextVenom = try { VenomMode.active() } catch (_: Throwable) { false }
        if (next != tones || nextVenom != venomActive || rimShader == null) {
            tones = next
            venomActive = nextVenom
            rebuildShaders()
            invalidate()
        }
    }

    private fun start() {
        if (running || !isAttachedToWindow || !isShown) return
        running = true
        lastMs = SystemClock.uptimeMillis()
        postOnAnimation(frame)
    }

    private fun stop() {
        running = false
        removeCallbacks(frame)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshTheme()
        if (answering || mix > 0.004f) start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && (answering || mix > 0.004f)) start() else stop()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        rect.set(rimInsetPx, rimInsetPx, w - rimInsetPx, h - rimInsetPx)
        rebuildShaders()
    }

    private fun rebuildShaders() {
        if (width <= 0 || height <= 0) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        val c1 = if (venomActive) Color.WHITE else tones.accent
        val c2 = if (venomActive) 0xFFBDBDBD.toInt() else tones.secondary
        val cMid = ColorUtils.blendARGB(c1, c2, 0.5f)
        val cSpec = ColorUtils.blendARGB(c1, Color.WHITE, 0.45f)

        rimShader = SweepGradient(
            cx, cy,
            intArrayOf(
                ColorUtils.setAlphaComponent(c1, 240),
                ColorUtils.setAlphaComponent(cSpec, 255),
                ColorUtils.setAlphaComponent(c2, 235),
                ColorUtils.setAlphaComponent(cMid, 180),
                ColorUtils.setAlphaComponent(c1, 240)
            ),
            floatArrayOf(0f, 0.22f, 0.52f, 0.78f, 1f)
        )
        rimPaint.shader = rimShader

        haloShader = SweepGradient(
            cx, cy,
            intArrayOf(
                ColorUtils.setAlphaComponent(c1, 150),
                ColorUtils.setAlphaComponent(c2, 140),
                ColorUtils.setAlphaComponent(cMid, 115),
                ColorUtils.setAlphaComponent(c1, 150)
            ),
            floatArrayOf(0f, 0.36f, 0.70f, 1f)
        )
        outerHaloPaint.shader = haloShader
        wideHaloPaint.shader = haloShader
    }

    override fun onDraw(canvas: Canvas) {
        if (mix <= 0.004f || width <= 0 || height <= 0) return
        val cx = width * 0.5f
        val cy = height * 0.5f
        sweepMatrix.setRotate(angleDeg, cx, cy)
        rimShader?.setLocalMatrix(sweepMatrix)
        haloShader?.setLocalMatrix(sweepMatrix)

        val lightFactor = if (tones.light) 0.76f else 1.0f
        wideHaloPaint.alpha = (78f * mix * lightFactor).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, wideHaloPaint)

        outerHaloPaint.alpha = (148f * mix * lightFactor).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, outerHaloPaint)

        rimPaint.alpha = (255f * mix).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, rimPaint)
    }
}
