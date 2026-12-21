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
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * VISION HUD: Pearl white, silver, and subtle crimson.
 * Features a faceted diamond prism core, three counter-rotating precision tilted orbital rings
 * with node markers, fine drifting crystalline particles, and floating analytical telemetry panels.
 */
class VisionHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {

    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val panelStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val facetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val prismOuter = Path()
    private val prismInner = Path()
    private val panelPath = Path()
    private val ovalRect = RectF()
    private var auraShader: Shader? = null
    private var coreShader: Shader? = null
    private var cachedR = -1f
    private var cachedCx = 0f
    private var cachedCy = 0f

    // Pre-allocated orbital particle seeds
    private val maxParticles = 34
    private val pOrbit = FloatArray(maxParticles) { 0.42f + (it % 5) * 0.11f }
    private val pSpeed = FloatArray(maxParticles) { 0.18f + (it % 7) * 0.055f }
    private val pPhase = FloatArray(maxParticles) { (it * 2.39996f) }
    private val pTilt = FloatArray(maxParticles) { (it % 3 - 1) * 0.52f }

    override fun onSizeChanged(width: Int, height: Int, density: Float) {
        cachedR = -1f
    }

    private fun ensureShaders(cx: Float, cy: Float, r: Float) {
        if (cachedR == r && cachedCx == cx && cachedCy == cy && auraShader != null) return
        cachedR = r; cachedCx = cx; cachedCy = cy
        auraShader = RadialGradient(
            cx, cy, r * 1.15f,
            intArrayOf(
                HudMath.withAlpha(palette.primary, 0.24f),
                HudMath.withAlpha(palette.secondary, 0.10f),
                HudMath.withAlpha(palette.accent, 0.04f),
                0
            ),
            floatArrayOf(0f, 0.36f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        coreShader = RadialGradient(
            cx, cy, r * 0.28f,
            intArrayOf(
                HudMath.withAlpha(palette.textPrimary, 0.96f),
                HudMath.withAlpha(palette.primary, 0.65f),
                HudMath.withAlpha(palette.accent, 0.28f),
                0
            ),
            floatArrayOf(0f, 0.35f, 0.78f, 1f),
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
        val isError = state.state == AIIdentityState.ERROR
        val isThinking = state.state == AIIdentityState.THINKING
        val isListening = state.state == AIIdentityState.LISTENING
        val isSpeaking = state.state == AIIdentityState.SPEAKING
        val stateSpeed = when (state.state) {
            AIIdentityState.THINKING -> 2.1f
            AIIdentityState.SPEAKING -> 1.45f
            AIIdentityState.LISTENING -> 1.2f
            AIIdentityState.INTERRUPTED -> 0.5f
            else -> 0.75f
        } * state.intensity
        val accentColor = if (isError) palette.accent else HudMath.blend(palette.primary, palette.accent, if (isSpeaking) amp * 0.65f else if (isThinking) 0.35f else 0.18f)

        // Luminous pearl aura
        if (state.quality.enableGlowLayers) {
            bgPaint.shader = auraShader
            bgPaint.alpha = (255 * act * (0.78f + amp * 0.35f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 1.15f, bgPaint)
            bgPaint.shader = null
        }

        // Floating angled analytical telemetry panels (hidden in tight previews)
        if (!state.isPreview) {
            drawTelemetryPanels(canvas, cx, cy, r, density, t, act, state, accentColor)
        }

        // Three precision counter-rotating tilted orbital rings
        val ringScales = 3
        for (i in 0 until ringScales) {
            val spread = act * (0.52f + i * 0.16f + amp * (0.04f + i * 0.015f))
            val rx = r * spread
            val ry = rx * (0.34f + i * 0.11f + if (isThinking) 0.06f * sin(t * 2.5f + i) else 0f)
            val tiltDeg = (-28f + i * 44f) + t * stateSpeed * (if (i % 2 == 0) 9f else -12f)

            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(tiltDeg)
            ovalRect.set(-rx, -ry, rx, ry)
            ringPaint.strokeWidth = density * (if (i == 1) 1.6f else 1.15f)
            ringPaint.color = HudMath.withAlpha(if (i == 2) accentColor else palette.secondary, (0.38f + i * 0.16f) * act)
            canvas.drawOval(ovalRect, ringPaint)

            // Segmented precision latitude arc overlay
            val arcStart = (t * stateSpeed * (if (i % 2 == 0) 48f else -62f) + i * 110f) % 360f
            ringPaint.strokeWidth = density * 2.4f
            ringPaint.color = HudMath.withAlpha(if (i == 1) accentColor else palette.primary, (0.85f) * act)
            canvas.drawArc(ovalRect, arcStart, if (isSpeaking) 68f + amp * 55f else 54f, false, ringPaint)

            // Precision node marker traveling along the orbit
            val nodeAng = Math.toRadians((arcStart + 27f).toDouble())
            val nx = (cos(nodeAng) * rx).toFloat()
            val ny = (sin(nodeAng) * ry).toFloat()
            fillPaint.color = HudMath.withAlpha(if (i == 2) palette.accent else palette.textPrimary, act)
            canvas.drawCircle(nx, ny, density * (2.6f + amp * 1.4f), fillPaint)
            canvas.restore()
        }

        // Fine crystalline micro-particles drifting on orbital paths
        val pCount = HudMath.particleBudget(maxParticles, state.quality, state.isPreview)
        for (i in 0 until pCount) {
            val ang = pPhase[i] + t * pSpeed[i] * stateSpeed
            val orbitR = r * act * (pOrbit[i] + amp * 0.08f)
            val px = cx + cos(ang) * orbitR
            val py = cy + sin(ang) * orbitR * (0.48f + 0.25f * sin(pTilt[i] + i))
            val shimmer = 0.35f + 0.65f * ((sin(t * 2.2f + i * 1.7f) + 1f) * 0.5f)
            particlePaint.color = HudMath.withAlpha(
                if (i % 5 == 0) palette.accent else palette.textPrimary,
                shimmer * act * 0.72f
            )
            canvas.drawCircle(px, py, density * (1.0f + (i % 3) * 0.45f), particlePaint)
        }

        // Subtle outer calibration hairline ring with crisp ticks
        val calR = r * 0.88f * act
        linePaint.strokeWidth = density * 0.8f
        linePaint.color = HudMath.withAlpha(palette.secondary, 0.28f * act)
        canvas.drawCircle(cx, cy, calR, linePaint)
        val tickCount = if (state.isPreview) 16 else 36
        for (i in 0 until tickCount) {
            val a = (i.toFloat() / tickCount) * HudMath.TWO_PI + t * 0.04f
            val major = i % 3 == 0
            val len = density * (if (major) 7f else 3f) + (if (major && state.audioActive) amp * density * 5f else 0f)
            val x1 = cx + cos(a) * (calR - len * 0.4f)
            val y1 = cy + sin(a) * (calR - len * 0.4f)
            val x2 = cx + cos(a) * (calR + len * 0.6f)
            val y2 = cy + sin(a) * (calR + len * 0.6f)
            linePaint.color = HudMath.withAlpha(if (major && isListening) palette.accent else palette.primary, (if (major) 0.58f else 0.24f) * act)
            canvas.drawLine(x1, y1, x2, y2, linePaint)
        }

        // Faceted geometric diamond central core (Mind-prism silhouette, pearl & subtle crimson)
        val coreScale = act * (0.28f + (if (isSpeaking || isListening) amp * 0.065f else 0.015f * sin(t * 2.1f)))
        val hw = r * coreScale * 0.74f
        val hh = r * coreScale * 1.18f

        if (state.quality.enableGlowLayers) {
            fillPaint.shader = coreShader
            fillPaint.alpha = (220 * act).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * coreScale * 1.45f, fillPaint)
            fillPaint.shader = null
        }

        canvas.save()
        canvas.translate(cx, cy)
        val breatheY = if (state.state == AIIdentityState.IDLE) sin(t * 1.6f) * density * 3f else 0f
        canvas.translate(0f, breatheY)

        // Outer diamond prism facets
        prismOuter.reset()
        prismOuter.moveTo(0f, -hh)
        prismOuter.lineTo(hw, 0f)
        prismOuter.lineTo(0f, hh)
        prismOuter.lineTo(-hw, 0f)
        prismOuter.close()

        facetPaint.color = HudMath.withAlpha(palette.cardBg, 0.92f * act)
        canvas.drawPath(prismOuter, facetPaint)

        // Upper-left bright pearl facet
        prismInner.reset()
        prismInner.moveTo(0f, -hh)
        prismInner.lineTo(-hw, 0f)
        prismInner.lineTo(0f, -hh * 0.08f)
        prismInner.close()
        facetPaint.color = HudMath.withAlpha(palette.textPrimary, 0.72f * act)
        canvas.drawPath(prismInner, facetPaint)

        // Upper-right silver facet
        prismInner.reset()
        prismInner.moveTo(0f, -hh)
        prismInner.lineTo(hw, 0f)
        prismInner.lineTo(0f, -hh * 0.08f)
        prismInner.close()
        facetPaint.color = HudMath.withAlpha(palette.secondary, 0.56f * act)
        canvas.drawPath(prismInner, facetPaint)

        // Lower-right subtle crimson harmonic facet
        prismInner.reset()
        prismInner.moveTo(hw, 0f)
        prismInner.lineTo(0f, hh)
        prismInner.lineTo(0f, -hh * 0.08f)
        prismInner.close()
        facetPaint.color = HudMath.withAlpha(palette.accent, (0.28f + amp * 0.45f) * act)
        canvas.drawPath(prismInner, facetPaint)

        // Inner luminous core diamond
        val ih = hh * (0.34f + amp * 0.16f)
        val iw = hw * (0.32f + amp * 0.14f)
        prismInner.reset()
        prismInner.moveTo(0f, -ih)
        prismInner.lineTo(iw, 0f)
        prismInner.lineTo(0f, ih)
        prismInner.lineTo(-iw, 0f)
        prismInner.close()
        facetPaint.color = HudMath.withAlpha(if (isError) palette.accent else palette.textPrimary, 0.95f * act)
        canvas.drawPath(prismInner, facetPaint)

        // Crisp bevel border
        ringPaint.strokeWidth = density * 1.4f
        ringPaint.color = HudMath.withAlpha(palette.primary, 0.9f * act)
        canvas.drawPath(prismOuter, ringPaint)

        canvas.restore()
    }

    private fun drawTelemetryPanels(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
        t: Float,
        act: Float,
        state: HudRenderState,
        accentColor: Int
    ) {
        val drift = sin(t * 1.25f) * density * 4f
        // Left floating analytical panel
        val lx = cx - r * 1.06f
        val ly = cy - r * 0.22f + drift
        val pw = r * 0.30f
        val ph = r * 0.42f
        panelPath.reset()
        panelPath.moveTo(lx, ly + density * 8f)
        panelPath.lineTo(lx + density * 8f, ly)
        panelPath.lineTo(lx + pw, ly)
        panelPath.lineTo(lx + pw, ly + ph - density * 8f)
        panelPath.lineTo(lx + pw - density * 8f, ly + ph)
        panelPath.lineTo(lx, ly + ph)
        panelPath.close()

        panelPaint.color = HudMath.withAlpha(palette.surface, 0.54f * act)
        panelStroke.strokeWidth = density * 1.0f
        panelStroke.color = HudMath.withAlpha(palette.secondary, 0.48f * act)
        canvas.drawPath(panelPath, panelPaint)
        canvas.drawPath(panelPath, panelStroke)

        // Real harmonic band bars inside panel (exact zero baseline when audio silent)
        val barBaseY = ly + ph - density * 10f
        val maxBarH = ph - density * 22f
        for (b in 0 until 4) {
            val energy = when (b) {
                0 -> state.bass
                1 -> state.mid
                2 -> state.high
                else -> state.amplitude
            }
            val bx = lx + density * 7f + b * ((pw - density * 14f) / 4f)
            val bh = maxBarH * (if (state.audioActive) energy else 0.04f)
            fillPaint.color = HudMath.withAlpha(if (b == 3) accentColor else palette.primary, (if (state.audioActive) 0.86f else 0.22f) * act)
            canvas.drawRect(bx, barBaseY - bh, bx + density * 4f, barBaseY, fillPaint)
        }

        // Right floating mirrored analytical bracket panel
        val rx = cx + r * 0.76f
        val ry = cy - r * 0.18f - drift
        panelPath.reset()
        panelPath.moveTo(rx, ry)
        panelPath.lineTo(rx + pw - density * 8f, ry)
        panelPath.lineTo(rx + pw, ry + density * 8f)
        panelPath.lineTo(rx + pw, ry + ph)
        panelPath.lineTo(rx + density * 8f, ry + ph)
        panelPath.lineTo(rx, ry + ph - density * 8f)
        panelPath.close()
        canvas.drawPath(panelPath, panelPaint)
        canvas.drawPath(panelPath, panelStroke)

        // Live horizontal analytical readout lines
        for (row in 0 until 5) {
            val ryLine = ry + density * 12f + row * (ph - density * 24f) / 4f
            val fillFrac = if (state.audioActive) (0.2f + ((state.amplitude + row * 0.11f) % 0.75f)) else 0.18f + (row % 2) * 0.12f
            linePaint.strokeWidth = density * 1.6f
            linePaint.color = HudMath.withAlpha(if (row == 2) accentColor else palette.secondary, 0.75f * act)
            canvas.drawLine(rx + density * 8f, ryLine, rx + density * 8f + (pw - density * 16f) * fillFrac, ryLine, linePaint)
        }
    }
}
