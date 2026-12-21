package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityProfile
import com.jarvis.assistant.identity.AIIdentityState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * ARES HUD: Deep black, electric red, crisp white accents.
 * Angular tactical geometry, hexagonal armored digital reactor core, weapon-lock chevron brackets,
 * flanking band energy meters, and strictly restrained scanline glitch impulse (<= 5 Hz).
 */
class AresHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {

    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.MITER }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glitchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hexPath = Path()
    private val bladePath = Path()
    private val chevronPath = Path()

    private var coreGlow: Shader? = null
    private var cachedR = -1f
    private var cachedCx = 0f
    private var cachedCy = 0f

    override fun onSizeChanged(width: Int, height: Int, density: Float) {
        cachedR = -1f
    }

    private fun ensureShaders(cx: Float, cy: Float, r: Float) {
        if (cachedR == r && cachedCx == cx && cachedCy == cy && coreGlow != null) return
        cachedR = r; cachedCx = cx; cachedCy = cy
        coreGlow = RadialGradient(
            cx, cy, r * 0.92f,
            intArrayOf(
                HudMath.withAlpha(palette.primary, 0.36f),
                HudMath.withAlpha(palette.accent, 0.14f),
                0
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = min(width, height) * (if (state.isPreview) 0.44f else 0.42f)
        if (r <= 4f || state.activation <= 0.01f) return
        ensureShaders(cx, cy, r)

        val act = state.activation
        val t = state.timeSec
        val amp = state.amplitude
        val isSpeaking = state.state == AIIdentityState.SPEAKING
        val isListening = state.state == AIIdentityState.LISTENING
        val isThinking = state.state == AIIdentityState.THINKING
        val isError = state.state == AIIdentityState.ERROR

        // Controlled restrained glitch offset — NEVER constant rapid flashing
        val glitch = if (state.quality != com.jarvis.assistant.identity.HudQuality.PERFORMANCE &&
            (isError || state.state == AIIdentityState.INTERRUPTED || (isSpeaking && amp > 0.55f))
        ) HudMath.glitchPulse(t, 3.7f) else 0f
        val glitchShift = glitch * density * 6f

        if (state.quality.enableGlowLayers) {
            fillPaint.shader = coreGlow
            fillPaint.alpha = (255 * act * (0.72f + amp * 0.4f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 0.92f, fillPaint)
            fillPaint.shader = null
        }

        // Outer angular octagonal tactical frame
        val frameR = r * 0.90f * act
        buildPolygon(hexPath, cx, cy, frameR, 8, (PI / 8.0).toFloat())
        strokePaint.strokeWidth = density * 1.4f
        strokePaint.color = HudMath.withAlpha(palette.primary, 0.55f * act)
        canvas.drawPath(hexPath, strokePaint)

        // Flanking tactical angular energy meters (real bass / mid / high)
        if (!state.isPreview) {
            drawTacticalMeters(canvas, cx, cy, r, density, act, state)
        }

        // Rotating armored reactor shutter blades (6 angular blades)
        val spinSpeed = when (state.state) {
            AIIdentityState.THINKING -> 82f
            AIIdentityState.SPEAKING -> 46f
            AIIdentityState.LISTENING -> 28f
            else -> 14f
        } * state.intensity
        val innerGap = r * act * (0.34f + (if (state.audioActive) amp * 0.14f else 0.02f * sin(t * 2.2f)))
        val outerTip = r * act * 0.72f
        canvas.save()
        canvas.translate(cx + glitchShift * 0.5f, cy)
        canvas.rotate((t * spinSpeed) % 360f)
        for (i in 0 until 6) {
            canvas.save()
            canvas.rotate(i * 60f)
            bladePath.reset()
            bladePath.moveTo(-r * 0.08f * act, -innerGap)
            bladePath.lineTo(r * 0.09f * act, -innerGap * 0.88f)
            bladePath.lineTo(r * 0.24f * act, -outerTip)
            bladePath.lineTo(-r * 0.04f * act, -outerTip * 0.94f)
            bladePath.close()

            fillPaint.color = HudMath.withAlpha(if (i % 2 == 0) palette.cardBg else palette.surface, 0.92f * act)
            canvas.drawPath(bladePath, fillPaint)
            strokePaint.strokeWidth = density * (if (i % 2 == 0) 1.8f else 1.2f)
            strokePaint.color = HudMath.withAlpha(if (i % 2 == 0) palette.primary else palette.secondary, (if (i % 2 == 0) 0.92f else 0.55f) * act)
            canvas.drawPath(bladePath, strokePaint)
            canvas.restore()
        }
        canvas.restore()

        // Counter-rotating sharp hexagonal containment ring
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate((-t * spinSpeed * 0.65f) % 360f)
        buildPolygon(hexPath, 0f, 0f, r * 0.54f * act, 6, 0f)
        strokePaint.strokeWidth = density * 2.0f
        strokePaint.color = HudMath.withAlpha(palette.secondary, 0.85f * act)
        canvas.drawPath(hexPath, strokePaint)
        canvas.restore()

        // Tightening weapon-lock chevron brackets (snap inward when LISTENING or SPEAKING)
        val lockDist = r * act * (if (isListening || isSpeaking) 0.62f - amp * 0.06f else if (isThinking) 0.70f else 0.80f)
        val chSize = r * 0.14f * act
        strokePaint.strokeWidth = density * 2.4f
        strokePaint.color = HudMath.withAlpha(if (isSpeaking || isError) palette.secondary else palette.primary, act)
        for (dir in 0 until 4) {
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(dir * 90f + 45f)
            chevronPath.reset()
            chevronPath.moveTo(-chSize, -lockDist)
            chevronPath.lineTo(0f, -lockDist + chSize * 0.65f)
            chevronPath.lineTo(chSize, -lockDist)
            canvas.drawPath(chevronPath, strokePaint)
            canvas.restore()
        }

        // Digital reactor central hexagon core
        val coreR = r * act * (0.20f + (if (state.audioActive) amp * 0.09f else 0.015f * sin(t * 3.1f)))
        buildPolygon(hexPath, cx - glitchShift, cy, coreR * 1.18f, 6, (PI / 6.0).toFloat())
        fillPaint.color = HudMath.withAlpha(palette.primary, (0.35f + amp * 0.5f) * act)
        canvas.drawPath(hexPath, fillPaint)

        buildPolygon(hexPath, cx, cy, coreR, 6, 0f)
        fillPaint.color = HudMath.withAlpha(palette.cardBg, 0.96f * act)
        canvas.drawPath(hexPath, fillPaint)
        strokePaint.strokeWidth = density * 2.2f
        strokePaint.color = HudMath.withAlpha(palette.primary, act)
        canvas.drawPath(hexPath, strokePaint)

        // Bright white inner reactor triangle/hex pulse
        buildPolygon(hexPath, cx, cy, coreR * (0.44f + amp * 0.25f), 6, (t * 0.9f))
        fillPaint.color = HudMath.withAlpha(palette.secondary, 0.95f * act)
        canvas.drawPath(hexPath, fillPaint)

        // Controlled horizontal scanline glitch bars (at most 2 thin slices when triggered)
        if (glitch > 0.1f) {
            glitchPaint.color = HudMath.withAlpha(palette.secondary, 0.55f * glitch * act)
            val y1 = cy - r * 0.28f + glitch * density * 8f
            canvas.drawRect(cx - r * 0.65f + glitchShift, y1, cx + r * 0.65f + glitchShift, y1 + density * 2.5f, glitchPaint)
            glitchPaint.color = HudMath.withAlpha(palette.primary, 0.72f * glitch * act)
            val y2 = cy + r * 0.18f
            canvas.drawRect(cx - r * 0.55f - glitchShift, y2, cx + r * 0.55f - glitchShift, y2 + density * 3f, glitchPaint)
        }
    }

    private fun drawTacticalMeters(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
        act: Float,
        state: HudRenderState
    ) {
        val segs = 9
        val barW = r * 0.12f
        val segH = density * 5f
        val gap = density * 3.5f
        val totalH = segs * (segH + gap)
        val topY = cy - totalH * 0.5f

        for (side in -1..1 step 2) {
            val bx = cx + side * r * 0.96f - if (side < 0) barW else 0f
            for (i in 0 until segs) {
                val frac = (segs - i).toFloat() / segs.toFloat()
                val energy = when (i % 3) {
                    0 -> state.bass
                    1 -> state.mid
                    else -> state.high
                }
                val lit = state.audioActive && energy >= frac * 0.85f
                val y = topY + i * (segH + gap)
                fillPaint.color = HudMath.withAlpha(
                    if (lit) (if (i < 2) palette.secondary else palette.primary) else palette.muted,
                    (if (lit) 0.92f else 0.18f) * act
                )
                canvas.drawRect(bx, y, bx + barW, y + segH, fillPaint)
            }
        }
    }

    private fun buildPolygon(out: Path, cx: Float, cy: Float, radius: Float, sides: Int, rotRad: Float) {
        out.reset()
        for (i in 0 until sides) {
            val a = rotRad + (i.toFloat() / sides) * HudMath.TWO_PI
            val x = cx + cos(a) * radius
            val y = cy + sin(a) * radius
            if (i == 0) out.moveTo(x, y) else out.lineTo(x, y)
        }
        out.close()
    }
}
