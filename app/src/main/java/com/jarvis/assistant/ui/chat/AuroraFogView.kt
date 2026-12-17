package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Gemini-style ambient "fog of light" behind the chat.
 *
 * Soft radial-gradient colour clouds in a multicolour palette
 * (blue, purple, pink, teal, green, amber) pooled around the typing box,
 * with flowing RGB wave ribbons of light pouring out of it and fading
 * upward. The fog deliberately does not cover the whole screen. While
 * Jarvis thinks ([setIntensity]) it rises higher and glows stronger.
 * Alpha adapts to light/dark themes so it stays a soft wash of colour.
 *
 * Rendering is five feathered gradients per frame at ~30 fps, and the
 * animation only runs while the view is attached and visible.
 */
class AuroraFogView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }

    // Multicolour fog derived from the active theme (AGENTS.md: zero static
    // colours). Accent/secondary/success/warning/error give the spread, and
    // hue-rotated variants fill the gaps so every theme still gets a rainbow.
    private var blue = 0
    private var purple = 0
    private var pink = 0
    private var teal = 0
    private var green = 0
    private var amber = 0
    private var lightCanvas = true

    fun refreshColors() {
        val accent = ChatThemeColors.accent(context)
        val secondary = ChatThemeColors.secondary(context)
        blue = accent
        purple = secondary
        pink = ChatThemeColors.error(context)
        teal = hueRotate(accent, 70f)
        green = ChatThemeColors.success(context)
        amber = ChatThemeColors.warning(context)
        lightCanvas = ChatThemeColors.isLight(context)
        invalidate()
    }

    private fun hueRotate(color: Int, degrees: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + degrees) % 360f
        hsv[1] = hsv[1].coerceIn(0.35f, 0.85f)
        hsv[2] = hsv[2].coerceIn(0.55f, 1f)
        return Color.HSVToColor(hsv)
    }

    /** 0 = calm idle fog, 1 = Jarvis is thinking and the fog glows brighter. */
    private var intensity = 0f
    private var targetIntensity = 0f

    private var startTimeNanos = 0L
    private var lastFrameNanos = 0L
    private var running = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            // ~30 fps is plenty for drifting fog and keeps battery use negligible.
            if (frameTimeNanos - lastFrameNanos >= FRAME_INTERVAL_NANOS) {
                lastFrameNanos = frameTimeNanos
                if (startTimeNanos == 0L) startTimeNanos = frameTimeNanos
                // Ease the glow toward its target so thinking fades in/out smoothly.
                intensity += (targetIntensity - intensity) * 0.045f
                invalidate()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        // Purely decorative: never intercept touches meant for the chat.
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        refreshColors()
    }

    /** Brighten the fog while Jarvis works; call with 0f when he is done. */
    fun setIntensity(value: Float) {
        targetIntensity = value.coerceIn(0f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isAttachedToWindow) start() else stop()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && isAttachedToWindow) start() else stop()
    }

    private fun start() {
        if (running) return
        if (!GlassMotion.animationsOn(this)) { invalidate(); return }
        running = true
        startTimeNanos = 0L
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val t = if (startTimeNanos == 0L) 0f
        else (System.nanoTime() - startTimeNanos) / 1_000_000_000f
        val big = max(w, h)
        val boost = 1f + intensity * 0.8f
        // Softer than before: a wash of colour, not a glow you can point at.
        val baseAlpha = if (lightCanvas) 42f else 62f

        // Multicolour clouds pooled around the typing box at the bottom,
        // fading out as they rise — the fog comes FROM the composer,
        // it does not cover the screen. While Jarvis thinks, the fog
        // rises higher and glows a little stronger.
        val rise = intensity * h * 0.16f
        drawCloud(canvas, w * 0.16f, waveY(h, 0.86f, t, 0.10f, 0f) - rise,
            big * 0.62f, blue, baseAlpha * 1.05f * boost)
        drawCloud(canvas, w * 0.84f, waveY(h, 0.88f, t, 0.09f, 1.8f) - rise,
            big * 0.60f, purple, baseAlpha * 1.05f * boost)
        drawCloud(canvas, w * 0.50f, waveY(h, 0.96f, t, 0.07f, 3.4f) - rise * 0.6f,
            big * 0.66f, pink, baseAlpha * 0.85f * boost)
        drawCloud(canvas, w * 0.30f, waveY(h, 0.68f, t, 0.08f, 5.1f) - rise,
            big * 0.52f, teal, baseAlpha * 0.45f * boost)
        drawCloud(canvas, w * 0.72f, waveY(h, 0.64f, t, 0.11f, 2.6f) - rise,
            big * 0.50f, green, baseAlpha * 0.38f * boost)
        drawCloud(canvas, w * 0.52f, waveY(h, 0.50f, t, 0.06f, 4.2f) - rise,
            big * 0.46f, amber, baseAlpha * 0.22f * boost)

        // Flowing RGB wave ribbons of light pouring out of the typing box.
        drawWaveRibbon(canvas, w, h, t, baseY = 0.60f - intensity * 0.10f, amplitude = 0.030f,
            speed = 0.55f, phase = 0f, alpha = baseAlpha * (0.40f + intensity * 0.45f))
        drawWaveRibbon(canvas, w, h, t, baseY = 0.78f - intensity * 0.07f, amplitude = 0.038f,
            speed = 0.42f, phase = 2.1f, alpha = baseAlpha * (0.65f + intensity * 0.55f))
        drawWaveRibbon(canvas, w, h, t, baseY = 0.96f, amplitude = 0.046f,
            speed = 0.66f, phase = 4.3f, alpha = baseAlpha * (0.95f + intensity * 0.65f))
    }

    /** Height of a point riding a slow sine wave, as a fraction of screen height. */
    private fun waveY(h: Float, base: Float, t: Float, speed: Float, phase: Float): Float =
        h * (base + 0.045f * sin(t * speed * 6.283f + phase))

    /**
     * One soft ribbon of RGB light flowing in a sine wave. Drawn as three
     * stacked strokes (wide/faint to narrow/brighter) for a feathered,
     * foggy edge without expensive blur filters. The rainbow gradient
     * itself flows sideways, so colours travel along the wave.
     */
    private fun drawWaveRibbon(
        canvas: Canvas,
        w: Float,
        h: Float,
        t: Float,
        baseY: Float,
        amplitude: Float,
        speed: Float,
        phase: Float,
        alpha: Float
    ) {
        val path = android.graphics.Path()
        val step = 14f
        var x = -step
        while (x <= w + step) {
            val y = h * baseY +
                h * amplitude * sin((x / w) * 6.283f * 1.15f - t * speed * 6.283f + phase) +
                h * amplitude * 0.45f * sin((x / w) * 6.283f * 2.3f - t * speed * 9.4f + phase * 1.7f)
            if (x <= 0f) path.moveTo(x, y) else path.lineTo(x, y)
            x += step
        }

        val gradient = android.graphics.LinearGradient(
            0f, 0f, w, 0f,
            intArrayOf(blue, purple, pink, amber, green, teal, blue),
            null,
            Shader.TileMode.MIRROR
        )
        val matrix = android.graphics.Matrix()
        matrix.setTranslate((t * w * 0.045f) % (w * 2f), 0f)
        gradient.setLocalMatrix(matrix)

        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.shader = gradient
        val layers = arrayOf(
            floatArrayOf(h * 0.13f, 0.16f),
            floatArrayOf(h * 0.085f, 0.28f),
            floatArrayOf(h * 0.045f, 0.48f)
        )
        for ((strokeWidth, alphaScale) in layers) {
            paint.strokeWidth = strokeWidth
            paint.alpha = (alpha * alphaScale).toInt().coerceIn(0, 255)
            canvas.drawPath(path, paint)
        }
        paint.shader = null
        paint.alpha = 255
        paint.style = Paint.Style.FILL
    }

    private fun drawCloud(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        color: Int,
        alpha: Float
    ) {
        val a = alpha.coerceIn(0f, 255f)
        paint.shader = RadialGradient(
            cx, cy, radius.coerceAtLeast(1f),
            intArrayOf(
                withAlpha(color, a.toInt()),
                withAlpha(color, (a * 0.45f).toInt()),
                withAlpha(color, (a * 0.12f).toInt()),
                withAlpha(color, 0)
            ),
            floatArrayOf(0f, 0.38f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    companion object {
        private const val FRAME_INTERVAL_NANOS = 33_000_000L
    }
}
