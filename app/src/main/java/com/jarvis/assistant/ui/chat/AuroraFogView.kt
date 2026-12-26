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

    private val cloudMatrix = android.graphics.Matrix()
    private var poolShader: LinearGradient? = null
    private val cloudShaders = arrayOfNulls<RadialGradient>(6)
    private val cloudColors = IntArray(6)
    private val cloudFracs = floatArrayOf(0.12f, 0.88f, 0.50f, 0.26f, 0.74f, 0.54f)
    private val cloudCycles = floatArrayOf(13f, 16f, 11f, 18f, 14f, 20f)
    private val cloudPhases = floatArrayOf(0.00f, 0.37f, 0.61f, 0.18f, 0.80f, 0.47f)
    private val cloudRadii = floatArrayOf(0.95f, 0.88f, 1.00f, 0.82f, 0.80f, 0.74f)
    private val cloudWeights = floatArrayOf(0.92f, 0.80f, 0.68f, 0.60f, 0.50f, 0.38f)
    private val poolStops = floatArrayOf(0f, 0.42f, 0.74f, 1f)
    private val cloudStops = floatArrayOf(0f, 0.42f, 0.76f, 1f)
    private var cachedW = 0f
    private var cachedH = 0f
    private var cachedColorKey = 0

    private fun rebuildShadersIfNeeded(w: Float, h: Float) {
        val key = blue xor (purple shl 5) xor (pink shl 10) xor (if (lightCanvas) 1 else 0)
        if (w == cachedW && h == cachedH && key == cachedColorKey && poolShader != null) return
        cachedW = w; cachedH = h; cachedColorKey = key
        val peak = if (lightCanvas) 34 else 24
        poolShader = LinearGradient(
            0f, h, 0f, h * 0.52f,
            intArrayOf(
                withAlpha(purple, (peak * 0.18f).toInt()),
                withAlpha(blue, (peak * 0.20f).toInt()),
                withAlpha(pink, (peak * 0.10f).toInt()),
                withAlpha(blue, 0)
            ),
            poolStops,
            Shader.TileMode.CLAMP
        )
        cloudColors[0] = blue; cloudColors[1] = purple; cloudColors[2] = pink
        cloudColors[3] = teal; cloudColors[4] = green; cloudColors[5] = amber
        for (i in 0 until 6) {
            val c = cloudColors[i]
            cloudShaders[i] = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    withAlpha(c, peak),
                    withAlpha(c, (peak * 0.44f).toInt()),
                    withAlpha(c, (peak * 0.15f).toInt()),
                    withAlpha(c, 0)
                ),
                cloudStops,
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (presence <= 0.001f) return
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        rebuildShadersIfNeeded(w, h)
        val t = fogTime
        val fade = Math.pow(presence.toDouble(), 0.6).toFloat()
        val burn = 0.55f + intensity * 0.45f
        val gain = (fade * burn).coerceIn(0f, 1f)

        paint.style = Paint.Style.FILL
        paint.alpha = (gain * 255f).toInt()
        paint.shader = poolShader
        canvas.drawRect(0f, h * 0.52f, w, h, paint)

        val baseDim = max(w, h) * 0.70f
        for (i in 0 until 6) {
            val shader = cloudShaders[i] ?: continue
            val cycle = ((t / cloudCycles[i] + cloudPhases[i]) % 1f + 1f) % 1f
            val envelope = sin(cycle * Math.PI.toFloat()).coerceIn(0f, 1f)
            if (envelope <= 0.01f) continue
            val cx = w * cloudFracs[i] + w * 0.09f * sin(t * 0.13f + cloudPhases[i] * 6.283f)
            val cy = h * (1.02f - cycle * 0.47f)
            val vertical = (cy / h).coerceIn(0f, 1f)
            val radius = (baseDim * cloudRadii[i] * (0.92f + 0.42f * cycle)).coerceAtLeast(1f)
            val alphaFrac = (gain * cloudWeights[i] * envelope * (0.10f + 0.90f * vertical * vertical)).coerceIn(0f, 1f)
            if (alphaFrac <= 0.01f) continue
            cloudMatrix.reset()
            cloudMatrix.postScale(radius, radius)
            cloudMatrix.postTranslate(cx, cy)
            shader.setLocalMatrix(cloudMatrix)
            paint.shader = shader
            paint.alpha = (alphaFrac * 255f).toInt()
            canvas.drawCircle(cx, cy, radius, paint)
        }
        paint.shader = null
        paint.alpha = 255
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    companion object {
        private const val FRAME_INTERVAL_NANOS = 33_000_000L
    }
}
