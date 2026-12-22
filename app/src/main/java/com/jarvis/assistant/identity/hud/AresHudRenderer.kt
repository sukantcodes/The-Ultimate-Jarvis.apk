package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityProfile
import com.jarvis.assistant.identity.AIIdentityState
import com.jarvis.assistant.identity.HudQuality
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * ARES HUD — Advanced Armored Reactor Core (5 coordinated layers).
 *
 * Layer 1: Chambered octagonal containment frame with corner armor notches & subtle hazard hatch.
 * Layer 2: Eight interlocking beveled armored shutter blades sliding radially outward in staggered
 *          pairs during activation + counter-rotating jagged high-energy stator ring.
 * Layer 3: Six high-voltage angular energy conduits connecting armor frame to reactor core,
 *          carrying traveling plasma sparks powered strictly by real audio/thinking state.
 * Layer 4: Triple-nested split hexagonal/triangular reactor heart with directional red-white plasma
 *          & four hydraulic weapon-lock recoil chevrons.
 * Layer 5: Twin vertical armored spectrum towers (real bass/mid/high) + strictly restrained
 *          <= 3.8 Hz scanline chromatic split on ERROR/INTERRUPTED/loud speaking peaks.
 */
class AresHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {

    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.MITER }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glitchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val segPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }

    private val hexPath = Path()
    private val bladePath = Path()
    private val statorPath = Path()
    private val chevronPath = Path()
    private val arcRect = RectF()

    private var coreGlow: Shader? = null
    private var hotCoreShader: Shader? = null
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
            cx, cy, r * 1.02f,
            intArrayOf(
                HudMath.withAlpha(palette.primary, 0.42f),
                HudMath.withAlpha(palette.accent, 0.16f),
                0
            ),
            floatArrayOf(0f, 0.44f, 1f),
            Shader.TileMode.CLAMP
        )
        hotCoreShader = RadialGradient(
            cx, cy, r * 0.28f,
            intArrayOf(
                HudMath.withAlpha(palette.secondary, 0.96f),
                HudMath.withAlpha(palette.primary, 0.85f),
                HudMath.withAlpha(palette.accent, 0.25f),
                0
            ),
            floatArrayOf(0f, 0.34f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = min(width, height) * (if (state.isPreview) 0.44f else 0.42f)
        if (r <= 4f) return

        val pFrame = HudMath.stage(state, 0.0f, 0.36f, 0.64f, 1.0f)
        val pBlades = HudMath.stage(state, 0.16f, 0.78f, 0.22f, 0.80f)
        val pConduits = HudMath.stage(state, 0.38f, 0.88f, 0.12f, 0.56f)
        val pCore = HudMath.stage(state, 0.22f, 0.92f, 0.08f, 0.48f)
        val pMeters = HudMath.stage(state, 0.52f, 1.0f, 0.0f, 0.38f)
        if (pFrame <= 0.005f && pCore <= 0.005f) return

        ensureShaders(cx, cy, r)
        val t = state.timeSec
        val amp = state.amplitude
        val recoil = state.interrupted
        val isSpeaking = state.state == AIIdentityState.SPEAKING
        val isListening = state.state == AIIdentityState.LISTENING
        val isThinking = state.state == AIIdentityState.THINKING
        val isError = state.state == AIIdentityState.ERROR

        // Restrained tactical glitch pulse (<= 3.8 Hz, NEVER constant flashing)
        val glitch = if (state.quality != HudQuality.PERFORMANCE &&
            (isError || recoil > 0.15f || (isSpeaking && amp > 0.58f))
        ) HudMath.glitchPulse(t * 0.84f, 3.7f) else 0f
        val glitchShift = glitch * density * 6.5f

        if (state.quality.enableGlowLayers && pCore > 0.01f) {
            fillPaint.shader = coreGlow
            fillPaint.alpha = (255 * pCore * (0.76f + amp * 0.42f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 1.02f, fillPaint)
            fillPaint.shader = null
        }

        // Layer 1: Chambered octagonal containment frame + corner notches
        if (pFrame > 0.01f) {
            val frameR = r * 0.91f * (0.76f + 0.24f * HudMath.easeOutBack(pFrame, 0.9f))
            buildPolygon(hexPath, cx, cy, frameR, 8, (PI / 8.0).toFloat())
            strokePaint.strokeWidth = density * 1.8f
            strokePaint.color = HudMath.withAlpha(palette.primary, 0.62f * pFrame)
            canvas.drawPath(hexPath, strokePaint)

            buildPolygon(hexPath, cx, cy, frameR * 0.92f, 8, (PI / 8.0).toFloat())
            strokePaint.strokeWidth = density * 0.9f
            strokePaint.color = HudMath.withAlpha(palette.secondary, 0.28f * pFrame)
            canvas.drawPath(hexPath, strokePaint)

            // Diagonal hazard micro-ticks along top/bottom octant chamfers (full HUD only)
            if (!state.isPreview) {
                strokePaint.strokeWidth = density * 1.4f
                strokePaint.color = HudMath.withAlpha(palette.primary, 0.42f * pFrame)
                for (i in -3..3) {
                    val tx = cx + i * density * 8f
                    canvas.drawLine(tx, cy - frameR * 0.90f, tx + density * 4f, cy - frameR * 0.84f, strokePaint)
                    canvas.drawLine(tx, cy + frameR * 0.90f, tx - density * 4f, cy + frameR * 0.84f, strokePaint)
                }
            }
        }

        val spinSpeed = when (state.state) {
            AIIdentityState.THINKING -> 86f
            AIIdentityState.SPEAKING -> 48f
            AIIdentityState.LISTENING -> 26f
            AIIdentityState.ERROR -> 18f
            else -> 14f
        } * state.intensity

        // Layer 2: Staggered 8 armored turbine shutter blades sliding radially into lock position
        if (pBlades > 0.01f) {
            val slideOut = (1f - HudMath.easeOutBack(pBlades, 1.15f)) * -r * 0.16f + recoil * r * 0.09f
            val innerGap = r * (0.34f + (if (state.audioActive) amp * 0.14f else 0.015f * sin(t * 2.2f))) + slideOut
            val outerTip = r * 0.74f + slideOut * 0.5f

            canvas.save()
            canvas.translate(cx + glitchShift * 0.45f, cy)
            canvas.rotate((t * spinSpeed) % 360f)
            for (i in 0 until 8) {
                val pairP = HudMath.layerPhase(pBlades, (i % 4) * 0.14f, 0.56f + (i % 4) * 0.14f)
                if (pairP <= 0.02f) continue
                canvas.save()
                canvas.rotate(i * 45f)
                bladePath.reset()
                bladePath.moveTo(-r * 0.065f, -innerGap)
                bladePath.lineTo(r * 0.085f, -innerGap * 0.90f)
                bladePath.lineTo(r * 0.19f, -outerTip)
                bladePath.lineTo(-r * 0.03f, -outerTip * 0.93f)
                bladePath.close()

                fillPaint.color = HudMath.withAlpha(if (i % 2 == 0) palette.cardBg else palette.surface, 0.94f * pairP)
                canvas.drawPath(bladePath, fillPaint)
                strokePaint.strokeWidth = density * (if (i % 2 == 0) 1.85f else 1.15f)
                strokePaint.color = HudMath.withAlpha(if (i % 2 == 0) palette.primary else palette.secondary, (if (i % 2 == 0) 0.94f else 0.56f) * pairP)
                canvas.drawPath(bladePath, strokePaint)
                canvas.restore()
            }
            canvas.restore()

            // Counter-rotating jagged high-energy stator ring
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate((-t * spinSpeed * 0.62f) % 360f)
            buildJaggedRing(statorPath, r * 0.56f, r * 0.50f, 18)
            strokePaint.strokeWidth = density * 1.45f
            strokePaint.color = HudMath.withAlpha(palette.primary, 0.72f * pBlades)
            canvas.drawPath(statorPath, strokePaint)
            canvas.restore()

            // Segmented plasma capacitor arcs driven by real audio bands
            val capR = r * 0.79f
            arcRect.set(cx - capR, cy - capR, cx + capR, cy + capR)
            segPaint.strokeWidth = density * 3.5f
            for (i in 0 until 8) {
                val band = when (i % 3) { 0 -> state.bass; 1 -> state.mid; else -> state.high }
                val lit = state.audioActive && band > 0.25f
                segPaint.color = HudMath.withAlpha(
                    if (lit) palette.secondary else palette.primary,
                    (if (lit) 0.92f else 0.26f) * pBlades
                )
                canvas.drawArc(arcRect, i * 45f + 6f, 33f * pBlades, false, segPaint)
            }
        }

        // Layer 3: High-voltage angular energy conduits with traveling sparks
        if (pConduits > 0.01f) {
            strokePaint.strokeWidth = density * 1.4f
            for (i in 0 until 6) {
                val ang = (i * 60f - 30f) * (PI / 180.0).toFloat()
                val r1 = r * 0.26f
                val r2 = r * 0.76f * pConduits
                val x1 = cx + cos(ang) * r1
                val y1 = cy + sin(ang) * r1
                val x2 = cx + cos(ang) * r2
                val y2 = cy + sin(ang) * r2
                strokePaint.color = HudMath.withAlpha(palette.primary, 0.42f * pConduits)
                canvas.drawLine(x1, y1, x2, y2, strokePaint)

                // Traveling spark pulse strictly active when audio/thinking/error
                if (state.audioActive || isThinking || isError) {
                    val ph = ((t * (if (isSpeaking) 2.2f else 1.5f) + i * 0.17f) % 1f)
                    val sx = x1 + (x2 - x1) * ph
                    val sy = y1 + (y2 - y1) * ph
                    fillPaint.color = HudMath.withAlpha(palette.secondary, (1f - ph * 0.35f) * pConduits)
                    canvas.drawCircle(sx, sy, density * (2.2f + amp * 1.8f), fillPaint)
                }
            }
        }

        // Layer 4: Triple-nested split hexagonal/triangular plasma reactor heart + recoil lock chevrons
        if (pCore > 0.01f) {
            val lockDist = r * (if (isListening || isSpeaking) 0.62f - amp * 0.06f else if (isThinking) 0.69f else 0.78f) + recoil * r * 0.11f
            val chSize = r * 0.14f
            strokePaint.strokeWidth = density * 2.5f
            strokePaint.color = HudMath.withAlpha(if (isSpeaking || isError) palette.secondary else palette.primary, pCore)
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

            val coreR = r * (0.22f + (if (state.audioActive) amp * 0.09f else 0.015f * sin(t * 3.1f))) * (0.4f + 0.6f * pCore)
            if (state.quality.enableGlowLayers) {
                fillPaint.shader = hotCoreShader
                fillPaint.alpha = (235 * pCore).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, coreR * 1.48f, fillPaint)
                fillPaint.shader = null
            }

            // Outer split hex clamp
            buildPolygon(hexPath, cx - glitchShift * 0.6f, cy, coreR * 1.22f, 6, (PI / 6.0).toFloat() + t * 0.35f)
            fillPaint.color = HudMath.withAlpha(palette.primary, (0.32f + amp * 0.52f) * pCore)
            canvas.drawPath(hexPath, fillPaint)

            buildPolygon(hexPath, cx, cy, coreR, 6, 0f)
            fillPaint.color = HudMath.withAlpha(palette.cardBg, 0.96f * pCore)
            canvas.drawPath(hexPath, fillPaint)
            strokePaint.strokeWidth = density * 2.2f
            strokePaint.color = HudMath.withAlpha(palette.primary, pCore)
            canvas.drawPath(hexPath, strokePaint)

            // Counter-rotating blazing plasma inner triangle
            buildPolygon(hexPath, cx, cy, coreR * (0.58f + amp * 0.24f), 3, -t * (if (isThinking) 2.8f else 1.2f))
            fillPaint.color = HudMath.withAlpha(palette.secondary, 0.96f * pCore)
            canvas.drawPath(hexPath, fillPaint)
        }

        // Layer 5: Twin vertical armored spectrum towers (full HUD only)
        if (!state.isPreview && pMeters > 0.01f) {
            drawTacticalMeters(canvas, cx, cy, r, density, pMeters, state)
        }

        // Restrained horizontal scanline chromatic split bars (rare impulse only)
        if (glitch > 0.12f) {
            glitchPaint.color = HudMath.withAlpha(palette.secondary, 0.55f * glitch * pCore)
            val y1 = cy - r * 0.28f + glitch * density * 8f
            canvas.drawRect(cx - r * 0.66f + glitchShift, y1, cx + r * 0.66f + glitchShift, y1 + density * 2.6f, glitchPaint)
            glitchPaint.color = HudMath.withAlpha(palette.primary, 0.72f * glitch * pCore)
            val y2 = cy + r * 0.18f
            canvas.drawRect(cx - r * 0.56f - glitchShift, y2, cx + r * 0.56f - glitchShift, y2 + density * 3.0f, glitchPaint)
        }
    }

    private fun drawTacticalMeters(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
        pMeters: Float,
        state: HudRenderState
    ) {
        val segs = 11
        val barW = r * 0.12f
        val segH = density * 4.5f
        val gap = density * 3.2f
        val totalH = segs * (segH + gap)
        val topY = cy - totalH * 0.5f
        val slide = (1f - pMeters) * r * 0.16f

        for (side in -1..1 step 2) {
            val bx = cx + side * (r * 0.98f + slide) - if (side < 0) barW else 0f
            for (i in 0 until segs) {
                val frac = (segs - i).toFloat() / segs.toFloat()
                val energy = when (i % 3) { 0 -> state.bass; 1 -> state.mid; else -> state.high }
                val lit = state.audioActive && energy >= frac * 0.85f
                val y = topY + i * (segH + gap)
                fillPaint.color = HudMath.withAlpha(
                    if (lit) (if (i < 2) palette.secondary else palette.primary) else palette.muted,
                    (if (lit) 0.94f else 0.18f) * pMeters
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

    private fun buildJaggedRing(out: Path, outerR: Float, innerR: Float, teeth: Int) {
        out.reset()
        val step = HudMath.TWO_PI / teeth
        for (i in 0 until teeth) {
            val a0 = i * step
            val a1 = a0 + step * 0.5f
            if (i == 0) out.moveTo(cos(a0) * innerR, sin(a0) * innerR)
            else out.lineTo(cos(a0) * innerR, sin(a0) * innerR)
            out.lineTo(cos(a1) * outerR, sin(a1) * outerR)
        }
        out.close()
    }
}
