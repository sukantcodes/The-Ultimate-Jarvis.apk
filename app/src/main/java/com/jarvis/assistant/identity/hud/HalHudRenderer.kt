package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityProfile
import com.jarvis.assistant.identity.AIIdentityState
import kotlin.math.min
import kotlin.math.sin

/**
 * HAL HUD: Deep black, dark grey, deep restrained red.
 * Iconic minimalist optical lens housing: symmetrical brushed-grey concentric bezel rings,
 * restrained deep-crimson optical iris, tiny inner pinpoint reflection, and quiet symmetrical
 * luminance modulation driven strictly by real audio amplitude. Zero clutter, zero particles.
 */
class HalHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {

    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var lensShader: Shader? = null
    private var housingShader: Shader? = null
    private var cachedR = -1f
    private var cachedCx = 0f
    private var cachedCy = 0f

    override fun onSizeChanged(width: Int, height: Int, density: Float) {
        cachedR = -1f
    }

    private fun ensureShaders(cx: Float, cy: Float, r: Float) {
        if (cachedR == r && cachedCx == cx && cachedCy == cy && lensShader != null) return
        cachedR = r; cachedCx = cx; cachedCy = cy
        housingShader = RadialGradient(
            cx, cy, r * 0.90f,
            intArrayOf(
                HudMath.withAlpha(palette.cardBg, 0.98f),
                HudMath.withAlpha(palette.surface, 0.99f),
                HudMath.withAlpha(palette.background, 1.0f)
            ),
            floatArrayOf(0f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
        lensShader = RadialGradient(
            cx, cy, r * 0.50f,
            intArrayOf(
                HudMath.withAlpha(palette.accent, 0.98f),
                HudMath.withAlpha(palette.primary, 0.88f),
                HudMath.withAlpha(palette.primary, 0.24f),
                0
            ),
            floatArrayOf(0f, 0.28f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = min(width, height) * (if (state.isPreview) 0.44f else 0.40f)
        if (r <= 4f || state.activation <= 0.01f) return
        ensureShaders(cx, cy, r)

        val act = state.activation
        val t = state.timeSec
        val amp = state.amplitude
        val isSpeaking = state.state == AIIdentityState.SPEAKING
        val isThinking = state.state == AIIdentityState.THINKING
        val isError = state.state == AIIdentityState.ERROR

        // Deep matte housing disc
        fillPaint.shader = housingShader
        fillPaint.alpha = (255 * act).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, r * 0.88f, fillPaint)
        fillPaint.shader = null

        // Symmetrical dark-grey precision concentric bezel rings
        val bezelRadii = floatArrayOf(0.88f, 0.78f, 0.68f, 0.58f)
        for (i in bezelRadii.indices) {
            ringPaint.strokeWidth = density * (if (i == 0) 2.8f else if (i == 2) 1.6f else 1.0f)
            ringPaint.color = HudMath.withAlpha(
                if (i == 0) palette.secondary else palette.muted,
                (if (i == 0) 0.82f else 0.44f - i * 0.06f) * act
            )
            canvas.drawCircle(cx, cy, r * bezelRadii[i], ringPaint)
        }

        // Ultra-minimal symmetrical hairline axis ticks (only 4 cardinal markers)
        val innerT = r * 0.72f
        val outerT = r * 0.85f
        tickPaint.strokeWidth = density * 1.1f
        tickPaint.color = HudMath.withAlpha(palette.textSecondary, 0.42f * act)
        canvas.drawLine(cx - outerT, cy, cx - innerT, cy, tickPaint)
        canvas.drawLine(cx + innerT, cy, cx + outerT, cy, tickPaint)
        canvas.drawLine(cx, cy - outerT, cx, cy - innerT, tickPaint)
        canvas.drawLine(cx, cy + innerT, cx, cy + outerT, tickPaint)

        // Restrained crimson optical luminance — strictly quiet unless real audio is active
        val breath = when {
            isError -> 0.55f + 0.45f * sin(t * 2.4f)
            isThinking -> 0.68f + 0.14f * sin(t * 1.7f)
            state.audioActive -> (0.72f + amp * 0.42f).coerceIn(0.65f, 1.0f)
            else -> 0.58f + 0.05f * sin(t * 0.7f)
        }

        // Deep inner optical lens glow
        fillPaint.shader = lensShader
        fillPaint.alpha = (255 * act * breath).toInt().coerceIn(0, 255)
        val lensR = r * (0.48f + (if (state.audioActive && isSpeaking) amp * 0.06f else 0f))
        canvas.drawCircle(cx, cy, lensR, fillPaint)
        fillPaint.shader = null

        // Symmetrical dark optical aperture ring
        ringPaint.strokeWidth = density * 1.5f
        ringPaint.color = HudMath.withAlpha(palette.background, 0.88f * act)
        canvas.drawCircle(cx, cy, r * 0.34f, ringPaint)

        // Quiet center pinpoint filament (amber-white micro core inside deep red lens)
        val pinR = r * (0.065f + (if (state.audioActive) amp * 0.045f else 0f))
        fillPaint.color = HudMath.withAlpha(palette.textPrimary, (0.78f * breath * act).coerceIn(0f, 1f))
        canvas.drawCircle(cx, cy, pinR, fillPaint)

        // Subtle curved glass lens reflection arc at upper-left (static restraint)
        if (state.quality.enableGlowLayers) {
            ringPaint.strokeWidth = density * 1.4f
            ringPaint.color = HudMath.withAlpha(palette.textPrimary, 0.22f * act)
            val rr = r * 0.52f
            canvas.drawArc(cx - rr, cy - rr, cx + rr, cy + rr, 210f, 44f, false, ringPaint)
        }
    }
}
