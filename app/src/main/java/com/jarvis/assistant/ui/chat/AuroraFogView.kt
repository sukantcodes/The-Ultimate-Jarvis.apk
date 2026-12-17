package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import com.jarvis.assistant.R
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * Gemini-style "fog of light" that exists ONLY while Jarvis is working.
 *
 * Idle contract (the whole point of this view): when not working the fog
 * eases completely out — [View.getAlpha] reaches 0, [onDraw] draws nothing,
 * and the Choreographer loop is removed, so an idle chat pays zero battery
 * and zero overdraw for this view. Call [setWorking] with `true` while a
 * reply is pending / streaming / a task is running, and `false` the moment
 * it finishes; the fog rises out of the composer, drifts upward in soft
 * multicolour clouds and flowing wave ribbons, then dissolves back down.
 *
 * [setIntensity] is kept for existing callers and now maps onto the same
 * contract: any value above ~0 means "working" (and scales how high /
 * bright the fog burns), 0 means fully idle and invisible.
 *
 * Colours come only from the active theme via [ChatThemeColors] / theme
 * attributes (AGENTS.md rule 1: zero static colours). The view owns its own
 * alpha — parents must not animate [View.setAlpha] on it.
 */
class AuroraFogView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isDither = true }
    private val ribbonPath = Path()
    private val gradientMatrix = Matrix()

    // Multicolour fog derived from the active theme: the theme's own accent
    // trio gives the spread, success / warning / error fill the rainbow, and
    // a hue-rotated accent bridges the gap so every theme still glows.
    private var blue = 0
    private var purple = 0
    private var pink = 0
    private var teal = 0
    private var green = 0
    private var amber = 0
    private var lightCanvas = true
    private var ribbonGradient: LinearGradient? = null
    private var ribbonGradientWidth = 0f

    fun refreshColors() {
        val accent = ChatThemeColors.accent(context)
        blue = ChatThemeColors.attr(context, R.attr.themeAccent1, accent)
        purple = ChatThemeColors.attr(context, R.attr.themeAccent2, ChatThemeColors.secondary(context))
        pink = ChatThemeColors.error(context)
        teal = hueRotate(accent, 70f)
        green = ChatThemeColors.success(context)
        amber = ChatThemeColors.warning(context)
        lightCanvas = ChatThemeColors.isLight(context)
        ribbonGradient = null
        if (presence > 0f) invalidate()
    }

    private fun hueRotate(color: Int, degrees: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + degrees) % 360f
        hsv[1] = hsv[1].coerceIn(0.35f, 0.85f)
        hsv[2] = hsv[2].coerceIn(0.55f, 1f)
        return Color.HSVToColor(hsv)
    }

    // ---- working state ----------------------------------------------------

    /** True while Jarvis is pending / streaming / running a task. */
    var isWorking: Boolean = false
        private set

    /** 0 = fully dissolved (invisible, loop stopped), 1 = fog fully risen. */
    private var presence = 0f

    /** How hard the fog burns while working, 0..1, eased toward its target. */
    private var intensity = 0f
    private var targetIntensity = 0f

    /** Seconds of fog time; only advances while the loop runs, so waves never jump. */
    private var fogTime = 0f
    private var lastFrameNanos = 0L
    private var running = false

    /**
     * The one call the parent wires to reply state: `true` while pending /
     * streaming / task-running, `false` when done. Fades are smooth both
     * ways; reaching idle stops all drawing and the frame loop entirely.
     */
    fun setWorking(working: Boolean) {
        if (isWorking == working && (working || presence == 0f)) {
            if (working) ensureLoop()
            return
        }
        isWorking = working
        if (working && targetIntensity <= 0f) targetIntensity = 1f
        if (!GlassMotion.animationsOn(this)) {
            // Reduced motion: no loop, just the settled end state.
            presence = if (working) 1f else 0f
            intensity = if (working) targetIntensity else 0f
            alpha = presence
            stopLoop()
            invalidate()
            return
        }
        ensureLoop()
    }

    /**
     * Compatibility for existing callers: `setIntensity(1f)` while thinking,
     * `setIntensity(0f)` when done. Values in between scale the burn.
     */
    fun setIntensity(value: Float) {
        val v = value.coerceIn(0f, 1f)
        if (v <= 0.01f) {
            targetIntensity = 0f
            setWorking(false)
        } else {
            targetIntensity = v
            setWorking(true)
        }
    }

    // ---- frame loop ---------------------------------------------------------

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            // ~30 fps is plenty for drifting fog and keeps battery use negligible.
            if (frameTimeNanos - lastFrameNanos >= FRAME_INTERVAL_NANOS) {
                val dt = if (lastFrameNanos == 0L) FRAME_INTERVAL_NANOS / 1e9f
                else ((frameTimeNanos - lastFrameNanos) / 1e9f).coerceIn(0.001f, 0.1f)
                lastFrameNanos = frameTimeNanos
                fogTime += dt

                // Ease presence in a touch faster than it dissolves out.
                val target = if (isWorking) 1f else 0f
                val rate = if (isWorking) 3.4f else 2.4f
                presence += (target - presence) * (1f - exp(-rate * dt))
                if (kotlin.math.abs(target - presence) < 0.004f) presence = target
                intensity += (targetIntensity - intensity) * (1f - exp(-2.8f * dt))
                if (kotlin.math.abs(targetIntensity - intensity) < 0.004f) intensity = targetIntensity
                alpha = presence

                if (!isWorking && presence <= 0f) {
                    // Fully idle: alpha 0, nothing drawn, loop removed.
                    presence = 0f
                    alpha = 0f
                    stopLoop()
                    invalidate()
                    return
                }
                invalidate()
            }
            if (running) Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun ensureLoop() {
        if (running || !isAttachedToWindow || !isShown) return
        if (!isWorking && presence <= 0f) return
        if (!GlassMotion.animationsOn(this)) return
        running = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopLoop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    init {
        // Purely decorative: never intercept touches meant for the chat.
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        // Born idle: invisible until the first setWorking(true).
        alpha = 0f
        refreshColors()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isWorking || presence > 0f) ensureLoop()
    }

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && (isWorking || presence > 0f)) ensureLoop() else stopLoop()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && (isWorking || presence > 0f)) ensureLoop() else stopLoop()
    }

    // ---- drawing --------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (presence <= 0.001f) return // idle: draw absolutely nothing
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val t = fogTime
        val big = max(w, h)
        // Internal alpha uses a softened presence (view alpha carries the rest),
        // so the fade starts gently instead of squaring itself away.
        val fade = Math.pow(presence.toDouble(), 0.6).toFloat()
        val burn = 0.72f + intensity * 0.62f
        val baseAlpha = (if (lightCanvas) 96f else 124f) * fade * burn

        // Clouds are born at the composer (bottom), rise, and dissolve —
        // each on its own slow cycle so the fog visibly pours upward while
        // Jarvis works instead of sitting as a static wash.
        drawRisingCloud(canvas, w, h, big, t, xFrac = 0.16f, cycleSec = 6.4f, phase = 0.00f, radiusFrac = 0.70f, color = blue, alpha = baseAlpha * 1.15f)
        drawRisingCloud(canvas, w, h, big, t, xFrac = 0.84f, cycleSec = 7.1f, phase = 0.37f, radiusFrac = 0.68f, color = purple, alpha = baseAlpha * 1.15f)
        drawRisingCloud(canvas, w, h, big, t, xFrac = 0.50f, cycleSec = 5.6f, phase = 0.61f, radiusFrac = 0.74f, color = pink, alpha = baseAlpha * 1.00f)
        drawRisingCloud(canvas, w, h, big, t, xFrac = 0.30f, cycleSec = 7.8f, phase = 0.18f, radiusFrac = 0.60f, color = teal, alpha = baseAlpha * 0.72f)
        drawRisingCloud(canvas, w, h, big, t, xFrac = 0.72f, cycleSec = 6.9f, phase = 0.80f, radiusFrac = 0.58f, color = green, alpha = baseAlpha * 0.62f)
        drawRisingCloud(canvas, w, h, big, t, xFrac = 0.52f, cycleSec = 8.6f, phase = 0.47f, radiusFrac = 0.54f, color = amber, alpha = baseAlpha * 0.45f)

        // Wave ribbons of light travelling upward out of the typing box:
        // each ribbon climbs from the composer toward the top of the fog
        // band while its rainbow gradient streams sideways along the wave.
        drawRisingRibbon(canvas, w, h, t, cycleSec = 4.6f, phase = 0.00f, amplitude = 0.042f, speed = 0.62f, alpha = baseAlpha * 1.25f)
        drawRisingRibbon(canvas, w, h, t, cycleSec = 5.8f, phase = 0.34f, amplitude = 0.052f, speed = 0.48f, alpha = baseAlpha * 1.00f)
        drawRisingRibbon(canvas, w, h, t, cycleSec = 7.2f, phase = 0.68f, amplitude = 0.036f, speed = 0.38f, alpha = baseAlpha * 0.78f)
    }

    /**
     * One soft colour cloud on a rising cycle: spawns low over the composer,
     * climbs roughly half the fog band while swelling slightly, and fades
     * out at the top (sine envelope), then respawns. The sideways sway keeps
     * the column of fog organic rather than mechanical.
     */
    private fun drawRisingCloud(
        canvas: Canvas,
        w: Float,
        h: Float,
        big: Float,
        t: Float,
        xFrac: Float,
        cycleSec: Float,
        phase: Float,
        radiusFrac: Float,
        color: Int,
        alpha: Float
    ) {
        val cycle = ((t / cycleSec + phase) % 1f + 1f) % 1f
        val envelope = sin(cycle * Math.PI.toFloat()).coerceIn(0f, 1f)
        if (envelope <= 0.01f) return
        val rise = (0.38f + intensity * 0.26f) * cycle
        val cx = w * xFrac + w * 0.035f * sin(t * 0.35f + phase * 6.283f)
        val cy = h * (1.02f - rise)
        val radius = big * radiusFrac * (0.88f + 0.28f * cycle)
        val a = (alpha * envelope).coerceIn(0f, 255f)
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, cy, radius.coerceAtLeast(1f),
            intArrayOf(
                withAlpha(color, a.toInt()),
                withAlpha(color, (a * 0.62f).toInt()),
                withAlpha(color, (a * 0.26f).toInt()),
                withAlpha(color, 0)
            ),
            floatArrayOf(0f, 0.38f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
    }

    /**
     * One ribbon of RGB light climbing out of the composer. Drawn as three
     * stacked strokes (wide/faint to narrow/brighter) for a feathered,
     * foggy edge without blur filters; alpha follows the same rise envelope
     * as the clouds so ribbons are born bright at the box and dissolve up top.
     */
    private fun drawRisingRibbon(
        canvas: Canvas,
        w: Float,
        h: Float,
        t: Float,
        cycleSec: Float,
        phase: Float,
        amplitude: Float,
        speed: Float,
        alpha: Float
    ) {
        val cycle = ((t / cycleSec + phase) % 1f + 1f) % 1f
        val envelope = sin(cycle * Math.PI.toFloat()).coerceIn(0f, 1f)
        if (envelope <= 0.01f) return
        val baseY = 1.04f - cycle * (0.62f + intensity * 0.20f)
        val amp = amplitude * (0.75f + intensity * 0.55f)

        ribbonPath.rewind()
        val step = 14f
        var x = -step
        while (x <= w + step) {
            val y = h * baseY +
                h * amp * sin((x / w) * 6.283f * 1.15f - t * speed * 6.283f + phase * 6.283f) +
                h * amp * 0.45f * sin((x / w) * 6.283f * 2.3f - t * speed * 9.4f + phase * 10.7f)
            if (x <= 0f) ribbonPath.moveTo(x, y) else ribbonPath.lineTo(x, y)
            x += step
        }

        if (ribbonGradient == null || ribbonGradientWidth != w) {
            ribbonGradientWidth = w
            ribbonGradient = LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(blue, purple, pink, amber, green, teal, blue),
                null,
                Shader.TileMode.MIRROR
            )
        }
        gradientMatrix.setTranslate((t * w * 0.06f) % (w * 2f), 0f)
        ribbonGradient?.setLocalMatrix(gradientMatrix)

        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.shader = ribbonGradient
        val a = alpha * envelope
        // Wide halo, mid glow, bright core.
        paint.strokeWidth = h * 0.18f
        paint.alpha = (a * 0.48f).toInt().coerceIn(0, 255)
        canvas.drawPath(ribbonPath, paint)
        paint.strokeWidth = h * 0.115f
        paint.alpha = (a * 0.48f).toInt().coerceIn(0, 255)
        canvas.drawPath(ribbonPath, paint)
        paint.strokeWidth = h * 0.062f
        paint.alpha = (a * 0.78f).toInt().coerceIn(0, 255)
        canvas.drawPath(ribbonPath, paint)
        paint.shader = null
        paint.alpha = 255
        paint.style = Paint.Style.FILL
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    companion object {
        private const val FRAME_INTERVAL_NANOS = 33_000_000L
    }
}
