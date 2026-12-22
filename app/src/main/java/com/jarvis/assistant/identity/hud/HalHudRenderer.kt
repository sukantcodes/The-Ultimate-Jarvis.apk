package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.LinearGradient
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
 * HAL HUD — Minimalist Precision Optical Console (5 coordinated restrained layers).
 *
 * Layer 1: Machined anodized cylindrical lens barrel with directional brushed-titanium gradient.
 * Layer 2: Six symmetrically spaced concentric barrel rings initializing progressively during
 *          activation with ultra-restrained independent breathing + cardinal micrometer ticks.
 * Layer 3: Eight overlapping curved dark camera-aperture iris blades dilating/contracting smoothly
 *          in exact symmetry with LISTENING focus, THINKING adjustment, and DEACTIVATING closure.
 * Layer 4: Convex deep-crimson optical fisheye dome with authentic offset double-glass specular
 *          studio reflections (zero clutter, zero particles).
 * Layer 5: Restrained crimson-amber pinpoint optical filament modulating symmetrically strictly
 *          with real audio amplitude.
 */
class HalHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {

    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bladePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bladeEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private val clipLens = Path()
    private val bladePath = Path()
    private val arcRect = RectF()

    private var lensShader: Shader? = null
    private var barrelShader: Shader? = null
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
        barrelShader = LinearGradient(
            cx - r * 0.9f, cy - r * 0.9f, cx + r * 0.9f, cy + r * 0.9f,
            intArrayOf(
                HudMath.withAlpha(palette.secondary, 0.72f),
                HudMath.withAlpha(palette.surface, 0.96f),
                HudMath.withAlpha(palette.muted, 0.42f),
                HudMath.withAlpha(palette.background, 0.98f)
            ),
            floatArrayOf(0f, 0.34f, 0.70f, 1f),
            Shader.TileMode.CLAMP
        )
        housingShader = RadialGradient(
            cx, cy, r * 0.90f,
            intArrayOf(
                HudMath.withAlpha(palette.cardBg, 0.96f),
                HudMath.withAlpha(palette.surface, 0.99f),
                HudMath.withAlpha(palette.background, 1.0f)
            ),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        lensShader = RadialGradient(
            cx, cy, r * 0.56f,
            intArrayOf(
                HudMath.withAlpha(palette.textPrimary, 0.96f),
                HudMath.withAlpha(palette.accent, 0.96f),
                HudMath.withAlpha(palette.primary, 0.88f),
                HudMath.withAlpha(palette.primary, 0.18f),
                0
            ),
            floatArrayOf(0f, 0.10f, 0.30f, 0.70f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = min(width, height) * (if (state.isPreview) 0.44f else 0.40f)
        if (r <= 4f) return

        val pBarrel = HudMath.stage(state, 0.0f, 0.38f, 0.65f, 1.0f)
        val pRings = HudMath.stage(state, 0.14f, 0.66f, 0.34f, 0.88f)
        val pIris = HudMath.stage(state, 0.24f, 0.82f, 0.16f, 0.72f)
        val pCore = HudMath.stage(state, 0.44f, 0.98f, 0.0f, 0.46f)
        if (pBarrel <= 0.005f && pCore <= 0.005f) return

        ensureShaders(cx, cy, r)
        val t = state.timeSec
        val amp = state.amplitude
        val recoil = state.interrupted
        val isError = state.state == AIIdentityState.ERROR
        val isThinking = state.state == AIIdentityState.THINKING
        val isListening = state.state == AIIdentityState.LISTENING
        val isSpeaking = state.state == AIIdentityState.SPEAKING

        // Layer 1: Machined anodized outer bezel housing
        if (pBarrel > 0.01f) {
            fillPaint.shader = barrelShader
            fillPaint.alpha = (255 * pBarrel).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 0.93f, fillPaint)
            fillPaint.shader = null

            fillPaint.shader = housingShader
            fillPaint.alpha = (255 * pBarrel).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 0.86f, fillPaint)
            fillPaint.shader = null
        }

        // Layer 2: Six concentric precision barrel rings with subtle independent phasing
        if (pRings > 0.01f) {
            val bezelRadii = floatArrayOf(0.89f, 0.81f, 0.73f, 0.65f, 0.56f, 0.47f)
            for (i in bezelRadii.indices) {
                val rp = HudMath.layerPhase(pRings, i * 0.09f, 0.55f + i * 0.09f)
                if (rp <= 0.01f) continue
                val microBreath = if (isThinking) sin(t * 1.4f + i * 0.6f) * 0.006f else 0f
                ringPaint.strokeWidth = density * (if (i == 0) 2.6f else if (i == 2 || i == 4) 1.5f else 0.95f)
                ringPaint.color = HudMath.withAlpha(
                    if (i == 0) palette.secondary else if (i == 4 && isError) palette.accent else palette.muted,
                    (if (i == 0) 0.86f else 0.44f - i * 0.05f) * rp
                )
                canvas.drawCircle(cx, cy, r * (bezelRadii[i] + microBreath), ringPaint)
            }

            // Quiet cardinal hairlines & subtle micrometer edge ticks
            tickPaint.strokeWidth = density * 1.15f
            tickPaint.color = HudMath.withAlpha(palette.textSecondary, 0.46f * pRings)
            val innerT = r * 0.73f
            val outerT = r * 0.86f
            canvas.drawLine(cx - outerT, cy, cx - innerT, cy, tickPaint)
            canvas.drawLine(cx + innerT, cy, cx + outerT, cy, tickPaint)
            canvas.drawLine(cx, cy - outerT, cx, cy - innerT, tickPaint)
            canvas.drawLine(cx, cy + innerT, cx, cy + outerT, tickPaint)

            if (!state.isPreview) {
                tickPaint.strokeWidth = density * 0.75f
                tickPaint.color = HudMath.withAlpha(palette.muted, 0.34f * pRings)
                for (i in 0 until 24) {
                    if (i % 6 == 0) continue
                    val ang = (i / 24f) * HudMath.TWO_PI
                    canvas.drawLine(
                        cx + cos(ang) * r * 0.81f, cy + sin(ang) * r * 0.81f,
                        cx + cos(ang) * r * 0.845f, cy + sin(ang) * r * 0.845f,
                        tickPaint
                    )
                }
            }
        }

        // Restrained crimson luminance (never flashy unless real audio / error)
        val breath = when {
            isError -> 0.50f + 0.48f * sin(t * 2.5f)
            isThinking -> 0.66f + 0.16f * sin(t * 1.8f)
            state.audioActive -> (0.72f + amp * 0.42f).coerceIn(0.65f, 1.0f)
            else -> 0.58f + 0.05f * sin(t * 0.68f)
        }

        // Layer 4: Convex deep-crimson optical fisheye dome clipped cleanly inside the aperture
        val glassR = r * 0.54f
        canvas.save()
        clipLens.reset()
        clipLens.addCircle(cx, cy, glassR, Path.Direction.CW)
        canvas.clipPath(clipLens)

        if (pCore > 0.01f) {
            fillPaint.shader = lensShader
            fillPaint.alpha = (255 * pCore * breath).toInt().coerceIn(0, 255)
            val lensR = r * (0.52f + if (state.audioActive && isSpeaking) amp * 0.08f else 0f)
            canvas.drawCircle(cx, cy, lensR, fillPaint)
            fillPaint.shader = null
        }

        // Layer 3: Eight overlapping curved camera-aperture iris blades (dilate smoothly!)
        val openFrac = (pIris * when {
            isListening -> 0.72f + amp * 0.10f
            isSpeaking -> 0.78f + amp * 0.16f
            isThinking -> 0.62f + 0.06f * sin(t * 1.4f)
            else -> 0.68f
        } - recoil * 0.18f).coerceIn(0.06f, 0.96f)
        drawApertureBlades(canvas, cx, cy, glassR, density, openFrac, pBarrel)

        // Authentic offset double-glass specular studio reflection arcs on curved dome
        if (state.quality.enableGlowLayers && pCore > 0.08f) {
            val reflR = r * 0.46f
            val driftDeg = sin(t * 0.55f) * 3f
            ringPaint.strokeWidth = density * 2.1f
            ringPaint.color = HudMath.withAlpha(palette.textPrimary, 0.24f * pCore)
            arcRect.set(cx - reflR, cy - reflR, cx + reflR, cy + reflR)
            canvas.drawArc(arcRect, 206f + driftDeg, 46f, false, ringPaint)

            val reflR2 = r * 0.36f
            ringPaint.strokeWidth = density * 1.1f
            ringPaint.color = HudMath.withAlpha(palette.textPrimary, 0.15f * pCore)
            arcRect.set(cx - reflR2, cy - reflR2, cx + reflR2, cy + reflR2)
            canvas.drawArc(arcRect, 28f - driftDeg, 32f, false, ringPaint)
        }
        canvas.restore()

        // Layer 5: Minimalist crimson-amber pinpoint filament driven strictly by real audio
        if (pCore > 0.01f) {
            val pinR = r * (0.062f + (if (state.audioActive) amp * 0.052f else 0f)) * pCore
            fillPaint.color = HudMath.withAlpha(palette.textPrimary, (0.84f * breath * pCore).coerceIn(0f, 1f))
            canvas.drawCircle(cx, cy, pinR, fillPaint)
        }
    }

    private fun drawApertureBlades(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        maxR: Float,
        density: Float,
        openFrac: Float,
        alpha: Float
    ) {
        if (alpha <= 0.01f || openFrac > 0.94f) return
        val bladeCount = 8
        val innerR = maxR * (openFrac * 0.85f)
        val step = HudMath.TWO_PI / bladeCount
        val twist = (1f - openFrac) * 0.58f
        bladePaint.color = HudMath.withAlpha(palette.background, 0.94f * alpha)
        bladeEdge.strokeWidth = density * 0.9f
        bladeEdge.color = HudMath.withAlpha(palette.muted, 0.35f * alpha)

        for (i in 0 until bladeCount) {
            val a0 = i * step + twist
            val a1 = a0 + step * 1.25f
            bladePath.reset()
            bladePath.moveTo(cx + cos(a0) * innerR, cy + sin(a0) * innerR)
            bladePath.lineTo(cx + cos(a0 - 0.35f) * maxR * 1.15f, cy + sin(a0 - 0.35f) * maxR * 1.15f)
            bladePath.lineTo(cx + cos(a1) * maxR * 1.15f, cy + sin(a1) * maxR * 1.15f)
            bladePath.lineTo(cx + cos(a1 - 0.35f) * innerR, cy + sin(a1 - 0.35f) * innerR)
            bladePath.close()
            canvas.drawPath(bladePath, bladePaint)
            canvas.drawPath(bladePath, bladeEdge)
        }
    }
}
