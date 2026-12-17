package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Ultra-premium listening waveform: a row of rounded bars, each driven by
 * its own spring, breathing with your voice in the active theme's gradient.
 *
 * The bar count adapts to the laid-out width (a compact cluster inside the
 * 44dp composer slot, a full ribbon in the wide enrollment slot), the centre
 * bars carry the voice while the edges taper away, and a soft halo plus an
 * optional pulsing glow ring (square slots only) sit behind the bars.
 * Silence still breathes gently so the view never looks dead; speech makes
 * the springs overshoot and settle like liquid.
 *
 * Existing callers keep working unchanged: [start], [stop], [updateRms],
 * [refreshColors]. New surface: [setAmplitude] (0..1, for non-dB sources),
 * [setGlowRingEnabled], [showAnimated] / [hideAnimated] for enter/exit
 * choreography, and [isListening]. Colours come only from [ChatThemeColors]
 * (AGENTS.md rule 1: zero static colours); nothing allocates per frame and
 * the loop stops completely once the exit settles.
 */
class VoiceWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private var accent = ChatThemeColors.accent(context)
    private var secondary = ChatThemeColors.secondary(context)
    private var highlight = accent
    private var light = ChatThemeColors.isLight(context)

    private var barShader: LinearGradient? = null
    private var haloShader: RadialGradient? = null

    // Per-bar spring state, preallocated for the widest layout.
    private val barValue = FloatArray(MAX_BARS)
    private val barVelocity = FloatArray(MAX_BARS)
    private var barCount = 9

    /** Smoothed voice level 0..1 and its decaying target. */
    private var level = 0f
    private var targetLevel = 0f
    private var phase = 0f

    /** Enter/exit presence 0..1; bars grow out of / collapse into the centre line. */
    private var presence = 0f
    private var presenceVelocity = 0f
    private var presenceTarget = 0f
    private var onHidden: (() -> Unit)? = null

    /** True between [start] and [stop]; the loop may outlive it briefly while exiting. */
    var isListening: Boolean = false
        private set

    private var glowRingEnabled = true
    private var animating = false
    private var lastNs = 0L

    // Expanding ripple rings behind the bars (square slots).
    private val ripples = FloatArray(3) { -1f }
    private var sinceRipple = 0f

    private val frame = object : Runnable {
        override fun run() {
            if (!animating || !isAttachedToWindow || !isShown) {
                animating = false
                return
            }
            val now = System.nanoTime()
            val dt = if (lastNs == 0L) 0.016f else ((now - lastNs) / 1e9f).coerceIn(0.001f, 0.05f)
            lastNs = now
            step(dt)
            invalidate()
            if (isSettledIdle()) {
                animating = false
                val cb = onHidden
                onHidden = null
                cb?.invoke()
                return
            }
            postOnAnimation(this)
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        refreshColors()
    }

    // ---- public API ---------------------------------------------------------

    /** Begin listening: bars spring in and start breathing with the voice. */
    fun start() {
        refreshColors()
        isListening = true
        presenceTarget = 1f
        onHidden = null
        if (!GlassMotion.animationsOn(this)) {
            presence = 1f
            presenceVelocity = 0f
            invalidate()
            return
        }
        ensureLoop()
    }

    /**
     * Stop listening: bars collapse smoothly into the centre line and the
     * loop halts. Visibility is left to the caller (existing behaviour), so
     * hiding the parent immediately is still safe.
     */
    fun stop() {
        isListening = false
        targetLevel = 0f
        presenceTarget = 0f
        if (!GlassMotion.animationsOn(this) || !isShown) {
            presence = 0f
            presenceVelocity = 0f
            level = 0f
            ripples.fill(-1f)
            animating = false
            removeCallbacks(frame)
            invalidate()
            val cb = onHidden
            onHidden = null
            cb?.invoke()
            return
        }
        ensureLoop()
    }

    /** Speech-recognizer RMS in dB, as before: roughly -2 (silence) .. 10 (loud). */
    fun updateRms(rmsdB: Float) {
        val n = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        if (n > targetLevel) targetLevel = n
        if (!animating && isListening) { level = targetLevel; invalidate() }
    }

    /** Direct amplitude 0..1 for sources that are not dB-based. */
    fun setAmplitude(amplitude: Float) {
        val n = amplitude.coerceIn(0f, 1f)
        if (n > targetLevel) targetLevel = n
        if (!animating && isListening) { level = targetLevel; invalidate() }
    }

    /** Pulsing glow ring behind the bars; auto-suppressed in wide slots. */
    fun setGlowRingEnabled(enabled: Boolean) {
        glowRingEnabled = enabled
        invalidate()
    }

    /** Make visible and spring the bars in (enter choreography). */
    fun showAnimated() {
        visibility = VISIBLE
        start()
    }

    /** Spring the bars out, then set GONE and invoke [onHidden]. */
    fun hideAnimated(onHidden: (() -> Unit)? = null) {
        this.onHidden = onHidden
        if (visibility != VISIBLE) {
            this.onHidden = null
            visibility = GONE
            onHidden?.invoke()
            return
        }
        stop()
        // stop() may have completed synchronously (reduced motion / hidden);
        // in that case it already fired the callback and we only hide.
        if (!animating) {
            visibility = GONE
            val cb = this.onHidden
            this.onHidden = null
            cb?.invoke()
            return
        }
        val userCallback = this.onHidden
        this.onHidden = {
            visibility = GONE
            userCallback?.invoke()
        }
    }

    /** Re-reads the app colours (call when the theme may have changed). */
    fun refreshColors() {
        accent = ChatThemeColors.accent(context)
        secondary = ChatThemeColors.secondary(context)
        light = ChatThemeColors.isLight(context)
        // Specular highlight derived from theme ink, never a static white.
        highlight = ColorUtils.blendARGB(accent, ChatThemeColors.textPrimary(context), 0.55f)
        buildShaders()
        invalidate()
    }

    // ---- simulation -----------------------------------------------------------

    private fun ensureLoop() {
        if (animating || !isAttachedToWindow || !isShown) return
        if (!GlassMotion.animationsOn(this)) return
        animating = true
        lastNs = 0L
        postOnAnimation(frame)
    }

    private fun isSettledIdle(): Boolean =
        !isListening && presenceTarget == 0f && presence < 0.004f && abs(presenceVelocity) < 0.01f

    private fun step(dt: Float) {
        // Voice level: fast attack, graceful decay.
        targetLevel *= exp(-2.4f * dt)
        val attack = if (targetLevel > level) 18f else 7f
        level += (targetLevel - level) * (1f - exp(-attack * dt))
        phase += dt * (2.1f + 4.6f * level)

        // Presence spring (slight overshoot on the way in, none on the way out).
        val stiffness = 150f
        val damping = if (presenceTarget > presence) 15f else 20f
        presenceVelocity += ((presenceTarget - presence) * stiffness - presenceVelocity * damping) * dt
        presence += presenceVelocity * dt
        if (presenceTarget == 0f && presence < 0.004f && abs(presenceVelocity) < 0.01f) {
            presence = 0f
            presenceVelocity = 0f
            level = 0f
            ripples.fill(-1f)
        }
        presence = presence.coerceIn(0f, 1.12f)

        // Per-bar springs chasing a centre-weighted, travelling-wave target.
        val centre = (barCount - 1) / 2f
        for (i in 0 until barCount) {
            val dist = if (centre <= 0f) 0f else abs(i - centre) / centre // 0 centre .. 1 edge
            val envelope = exp(-2.1f * dist * dist)
            val wave = 0.58f + 0.42f * sin(phase * 2.6f - dist * 3.4f + i * 0.35f)
            val idle = 0.10f + 0.045f * sin(phase * 1.7f + i * 0.8f)
            val target = max(idle * envelope, level * envelope * wave) * presence.coerceAtMost(1f)
            // Under-damped spring: bars overshoot and settle like liquid.
            val k = 260f
            val c = 15f
            barVelocity[i] += ((target - barValue[i]) * k - barVelocity[i] * c) * dt
            barValue[i] = (barValue[i] + barVelocity[i] * dt).coerceIn(0f, 1.15f)
        }

        // Ripple rings spawn faster while the voice is loud.
        sinceRipple += dt
        if (isListening && sinceRipple > if (level > 0.35f) 0.5f else 1.15f) {
            val slot = ripples.indexOfFirst { it < 0f }
            if (slot >= 0) {
                ripples[slot] = 0f
                sinceRipple = 0f
            }
        }
        for (i in ripples.indices) {
            if (ripples[i] >= 0f) {
                ripples[i] += dt * 0.8f
                if (ripples[i] > 1f) ripples[i] = -1f
            }
        }
    }

    // ---- layout / shaders -----------------------------------------------------

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // ~5.4dp pitch per bar, odd count so one bar sits dead centre.
        var count = (w / (5.4f * density)).toInt().coerceIn(7, MAX_BARS)
        if (count % 2 == 0) count = (count - 1).coerceAtLeast(7)
        barCount = count
        buildShaders()
    }

    private fun buildShaders() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        barShader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(highlight, accent, secondary),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        val haloRadius = max(w, h) * 0.62f
        haloShader = RadialGradient(
            w / 2f, h / 2f, haloRadius,
            intArrayOf(
                ColorUtils.setAlphaComponent(accent, if (light) 64 else 92),
                ColorUtils.setAlphaComponent(secondary, if (light) 26 else 40),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    // ---- drawing ----------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || presence <= 0.003f) return
        val cx = w / 2f
        val cy = h / 2f
        val p = presence.coerceAtMost(1f)

        // Soft halo that swells with the voice.
        glowPaint.shader = haloShader
        glowPaint.alpha = ((0.45f + 0.55f * level) * p * 255f).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, max(w, h) * 0.62f, glowPaint)
        glowPaint.shader = null
        glowPaint.alpha = 255

        // Pulsing glow ring + ripples, only where the slot is near-square.
        if (glowRingEnabled && w < h * 1.6f) {
            val ringR = min(w, h) / 2f * (0.86f + 0.05f * sin(phase * 1.4f) + 0.07f * level) * p
            ringPaint.strokeWidth = 1.4f * density
            ringPaint.color = ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(accent, secondary, 0.5f),
                ((70f + 120f * level) * p).toInt().coerceIn(0, 255)
            )
            canvas.drawCircle(cx, cy, ringR, ringPaint)
            ringPaint.strokeWidth = 1.1f * density
            for (ripple in ripples) {
                if (ripple < 0f) continue
                val eased = 1f - (1f - ripple) * (1f - ripple)
                ringPaint.color = ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(accent, secondary, ripple),
                    ((1f - ripple) * 110f * p).toInt().coerceIn(0, 255)
                )
                canvas.drawCircle(cx, cy, ringR * (1f + 0.22f * eased), ringPaint)
            }
        }

        // Bars: a wide faint glow pass under a bright gradient core pass.
        val pitch = w / barCount
        val barWidth = min(3.4f * density, pitch * 0.58f).coerceAtLeast(1.6f * density)
        val maxHalf = h / 2f * 0.86f
        val minHalf = barWidth / 2f
        val centre = (barCount - 1) / 2f

        barPaint.shader = barShader
        for (pass in 0..1) {
            barPaint.strokeWidth = if (pass == 0) barWidth * 2.5f else barWidth
            for (i in 0 until barCount) {
                // Staggered enter: centre bars lead, edges follow.
                val dist = if (centre <= 0f) 0f else abs(i - centre) / centre
                val stagger = ((p - dist * 0.22f) / 0.78f).coerceIn(0f, 1f)
                if (stagger <= 0f) continue
                val value = if (animating) barValue[i] else idleValue(i)
                val half = max(minHalf, value * maxHalf) * stagger
                val x = pitch * (i + 0.5f)
                val centreGlow = 1f - dist * 0.35f
                barPaint.alpha = if (pass == 0) {
                    (46f * centreGlow * stagger).toInt().coerceIn(0, 255)
                } else {
                    ((205f + 50f * level) * centreGlow * stagger).toInt().coerceIn(0, 255)
                }
                canvas.drawLine(x, cy - half, x, cy + half, barPaint)
            }
        }
        barPaint.shader = null
        barPaint.alpha = 255
    }

    /** Static bar height for reduced-motion / not-yet-animating frames. */
    private fun idleValue(i: Int): Float {
        val centre = (barCount - 1) / 2f
        val dist = if (centre <= 0f) 0f else abs(i - centre) / centre
        val envelope = exp(-2.1f * dist * dist)
        return max(0.12f * envelope, level * envelope)
    }

    // ---- lifecycle ----------------------------------------------------------------

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isListening && isShown) ensureLoop()
    }

    override fun onDetachedFromWindow() {
        animating = false
        removeCallbacks(frame)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) {
            if (isListening) ensureLoop()
        } else if (animating) {
            animating = false
            removeCallbacks(frame)
        }
    }
    // Note: deliberately no onVisibilityChanged auto-start/stop — visibility is
    // the caller's choreography (showAnimated/hideAnimated/start/stop), and
    // auto-stopping on GONE would kill the exit spring hideAnimated relies on.

    private companion object {
        const val MAX_BARS = 27
    }
}
