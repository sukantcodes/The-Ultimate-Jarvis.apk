package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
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
 * diffuse multicolour clouds, then dissolves back down.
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

    fun refreshColors() {
        val accent = ChatThemeColors.accent(context)
        lightCanvas = ChatThemeColors.isLight(context)
        // Mute every fog colour toward the theme base first: raw theme
        // purple at full strength read as a flat wash over the chat.
        // Blended, it becomes soft premium mist in light and dark.
        val base = ChatThemeColors.opaqueThemeBase(context)
        val mute = if (lightCanvas) 0.45f else 0.42f
        fun soft(color: Int) = richen(
            androidx.core.graphics.ColorUtils.blendARGB(color, base, mute)
        )
        blue = soft(ChatThemeColors.attr(context, R.attr.themeAccent1, accent))
        purple = soft(ChatThemeColors.attr(context, R.attr.themeAccent2, ChatThemeColors.secondary(context)))
        pink = soft(ChatThemeColors.error(context))
        teal = soft(hueRotate(accent, 70f))
        green = soft(ChatThemeColors.success(context))
        amber = soft(ChatThemeColors.warning(context))
        if (presence > 0f) invalidate()
    }

    /**
     * On a white canvas, theme pastels wash out to invisibility. Deepen and
     * saturate fog colours on light themes so the mist reads as rich,
     * premium colour; on dark themes keep the theme colour untouched.
     */
    private fun richen(color: Int): Int {
        if (!lightCanvas) return color
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[1] = (hsv[1] * 1.10f).coerceIn(0.18f, 0.45f)
        hsv[2] = hsv[2].coerceIn(0.78f, 0.97f)
        return Color.HSVToColor(hsv)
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
        if (presence <= 0.001f) return
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val t = fogTime
        val fade = Math.pow(presence.toDouble(), 0.6).toFloat()
        val burn = 0.55f + intensity * 0.45f
        // Diffuse fog only: low alpha, huge soft clouds, no ribbons/rays/bands.
        // This view sits BEHIND all text, so readability is never traded away.
        // Softer than before in both themes — a premium mist behind the
        // content, never a flat purple wash over it.
        val baseAlpha = (if (lightCanvas) 34f else 24f) * fade * burn

        // Barely-there colour pool at the very bottom, gone well before
        // mid-screen — fog rising from the composer and dissolving up.
        // Uneven multi-colour stops keep it from reading as a flat band.
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f, h, 0f, h * 0.52f,
            intArrayOf(
                withAlpha(purple, (baseAlpha * 0.18f).toInt()),
                withAlpha(blue, (baseAlpha * 0.20f).toInt()),
                withAlpha(pink, (baseAlpha * 0.10f).toInt()),
                withAlpha(blue, 0)
            ),
            floatArrayOf(0f, 0.42f, 0.74f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, h * 0.52f, w, h, paint)
        paint.shader = null

        drawCloud(canvas, w, h, t, 0.12f, 13f, 0.00f, 0.95f, blue, baseAlpha * 0.92f)
        drawCloud(canvas, w, h, t, 0.88f, 16f, 0.37f, 0.88f, purple, baseAlpha * 0.80f)
        drawCloud(canvas, w, h, t, 0.50f, 11f, 0.61f, 1.00f, pink, baseAlpha * 0.68f)
        drawCloud(canvas, w, h, t, 0.26f, 18f, 0.18f, 0.82f, teal, baseAlpha * 0.60f)
        drawCloud(canvas, w, h, t, 0.74f, 14f, 0.80f, 0.80f, green, baseAlpha * 0.50f)
        drawCloud(canvas, w, h, t, 0.54f, 20f, 0.47f, 0.74f, amber, baseAlpha * 0.38f)
    }

    /**
     * One huge diffuse cloud: born low over the composer, drifts slowly up
     * the full screen while swelling, alpha follows a sine envelope AND a
     * vertical falloff so fog is strongest at the bottom and blends away
     * toward the top. Radial stops are very soft — no visible edge, ever.
     */
    private fun drawCloud(
        canvas: Canvas, w: Float, h: Float, t: Float,
        xFrac: Float, cycleSec: Float, phase: Float,
        radiusFrac: Float, color: Int, alpha: Float
    ) {
        val cycle = ((t / cycleSec + phase) % 1f + 1f) % 1f
        val envelope = sin(cycle * Math.PI.toFloat()).coerceIn(0f, 1f)
        if (envelope <= 0.01f) return
        val cx = w * xFrac + w * 0.09f * sin(t * 0.13f + phase * 6.283f)
        val cy = h * (1.02f - cycle * 0.47f)
        val vertical = (cy / h).coerceIn(0f, 1f) // 1 at bottom, 0 at top
        val radius = max(w, h) * radiusFrac * 0.70f * (0.92f + 0.42f * cycle)
        // Stronger upward falloff: fog lives low, behind the composer
        // and latest reply, and is only a whisper higher up.
        val a = (alpha * envelope * (0.10f + 0.90f * vertical * vertical))
            .coerceIn(0f, 255f)
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, cy, radius.coerceAtLeast(1f),
            intArrayOf(
                withAlpha(color, a.toInt()),
                withAlpha(color, (a * 0.44f).toInt()),
                withAlpha(color, (a * 0.15f).toInt()),
                withAlpha(color, 0)
            ),
            floatArrayOf(0f, 0.42f, 0.76f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    companion object {
        private const val FRAME_INTERVAL_NANOS = 33_000_000L
    }
}
