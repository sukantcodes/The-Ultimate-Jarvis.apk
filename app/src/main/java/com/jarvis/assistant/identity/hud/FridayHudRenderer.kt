package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityProfile
import com.jarvis.assistant.identity.AIIdentityState
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * FRIDAY HUD — Premium Fluid Liquid-Glass Architecture (5 coordinated layers).
 *
 * Layer 1: Multi-stop drifting caustic silk aura + upgraded API 33+ AGSL dual-harmonic
 *          refraction & chromatic-dispersion RuntimeShader (rich Canvas fallback below API 33).
 * Layer 2: Four overlapping multi-harmonic morphing liquid-glass shells with opposing cyan,
 *          violet, and lavender specular rim refractions.
 * Layer 3: Asymmetric floating curved liquid-glass panes carrying real-audio wave filaments.
 * Layer 4: Refractive meniscus droplet core with inverted glass specular arc and two orbiting
 *          pearl caustic satellites stretching into glowing trails during SPEAKING.
 * Layer 5: 36 depth-layered soft luminous bokeh droplets with viscous surface-tension dissolve.
 */
class FridayHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {

    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette

    private val lobePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val blobPath = Path()
    private val ribbonPath = Path()
    private val wavePath = Path()
    private val panelRect = RectF()
    private val controlX = FloatArray(32)
    private val controlY = FloatArray(32)

    private var auraShader: Shader? = null
    private var glassGradA: Shader? = null
    private var glassGradB: Shader? = null
    private var agslShader: Any? = null // API 26-32 safe
    private var cachedR = -1f
    private var cachedCx = 0f
    private var cachedCy = 0f

    private val maxDrops = 36
    private val dAngle = FloatArray(maxDrops) { it * 2.39996f }
    private val dSpeed = FloatArray(maxDrops) { 0.14f + (it % 7) * 0.045f }
    private val dSize = FloatArray(maxDrops) { 1.6f + (it % 5) * 1.15f }

    override fun onSizeChanged(width: Int, height: Int, density: Float) {
        cachedR = -1f
    }

    private fun ensureShaders(cx: Float, cy: Float, r: Float, enableAgsl: Boolean) {
        if (cachedR == r && cachedCx == cx && cachedCy == cy && auraShader != null) {
            if (!enableAgsl || agslShader != null) return
        }
        cachedR = r; cachedCx = cx; cachedCy = cy
        auraShader = RadialGradient(
            cx, cy, r * 1.24f,
            intArrayOf(
                HudMath.withAlpha(palette.primary, 0.36f),
                HudMath.withAlpha(palette.secondary, 0.22f),
                HudMath.withAlpha(palette.accent, 0.10f),
                0
            ),
            floatArrayOf(0f, 0.36f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        glassGradA = LinearGradient(
            cx - r * 0.75f, cy - r * 0.75f, cx + r * 0.75f, cy + r * 0.75f,
            intArrayOf(
                HudMath.withAlpha(palette.accent, 0.56f),
                HudMath.withAlpha(palette.primary, 0.38f),
                HudMath.withAlpha(palette.secondary, 0.52f)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        glassGradB = LinearGradient(
            cx + r * 0.6f, cy - r * 0.6f, cx - r * 0.6f, cy + r * 0.6f,
            intArrayOf(
                HudMath.withAlpha(palette.secondary, 0.44f),
                HudMath.withAlpha(palette.primary, 0.26f),
                HudMath.withAlpha(palette.textPrimary, 0.36f)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        if (enableAgsl && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslShader == null) {
            agslShader = runCatching {
                RuntimeShader(
                    """
                    uniform float2 resolution;
                    uniform float time;
                    uniform float amp;
                    uniform half4 colA;
                    uniform half4 colB;
                    uniform half4 colC;
                    half4 main(float2 p) {
                        float2 uv = (p - resolution * 0.5) / min(resolution.x, resolution.y);
                        float d = length(uv);
                        float ang = atan(uv.y, uv.x);
                        float w1 = 0.5 + 0.5 * sin(ang * 3.0 + time * 1.6 - d * (7.0 + amp * 4.5));
                        float w2 = 0.5 + 0.5 * cos(ang * 5.0 - time * 1.2 + d * 9.0);
                        float rim = smoothstep(0.42, 0.33, d) * smoothstep(0.22, 0.33, d);
                        float body = smoothstep(0.46, 0.06, d) * (0.14 + amp * 0.22);
                        half4 c = mix(colA, colB, w1);
                        c = mix(c, colC, w2 * rim * 0.9);
                        return c * (body + rim * (0.18 + amp * 0.24));
                    }
                    """.trimIndent()
                )
            }.getOrNull()
        }
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = min(width, height) * (if (state.isPreview) 0.44f else 0.42f)
        if (r <= 4f) return

        val pAura = HudMath.stage(state, 0.0f, 0.45f, 0.55f, 1.0f)
        val pShells = HudMath.stage(state, 0.10f, 0.78f, 0.20f, 0.85f)
        val pRibbons = HudMath.stage(state, 0.42f, 0.94f, 0.0f, 0.44f)
        val pCore = HudMath.stage(state, 0.22f, 0.88f, 0.14f, 0.62f)
        val pDrops = HudMath.stage(state, 0.35f, 1.0f, 0.05f, 0.55f)
        if (pAura <= 0.005f && pShells <= 0.005f) return

        val useAgsl = state.quality.enableShaders && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !state.isPreview
        ensureShaders(cx, cy, r, useAgsl)

        val t = state.timeSec
        val amp = state.amplitude
        val recoil = state.interrupted
        val isSpeaking = state.state == AIIdentityState.SPEAKING
        val isListening = state.state == AIIdentityState.LISTENING
        val motionSpeed = when (state.state) {
            AIIdentityState.THINKING -> 1.92f
            AIIdentityState.SPEAKING -> 1.48f
            AIIdentityState.LISTENING -> 1.15f
            AIIdentityState.ERROR -> 0.52f
            else -> 0.80f
        } * state.intensity

        // Layer 1: Silk ambient aura + optional AGSL refraction caustic field
        if (state.quality.enableGlowLayers && pAura > 0.01f) {
            lobePaint.shader = auraShader
            lobePaint.alpha = (255 * pAura * (0.82f + amp * 0.36f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 1.24f, lobePaint)
            lobePaint.shader = null
        }

        if (useAgsl && agslShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && pAura > 0.05f) {
            val rs = agslShader as RuntimeShader
            runCatching {
                rs.setFloatUniform("resolution", width, height)
                rs.setFloatUniform("time", t * motionSpeed)
                rs.setFloatUniform("amp", amp)
                rs.setColorUniform("colA", palette.primary)
                rs.setColorUniform("colB", palette.secondary)
                rs.setColorUniform("colC", palette.accent)
                shaderPaint.shader = rs
                shaderPaint.alpha = (235 * pAura).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, r * 0.88f, shaderPaint)
                shaderPaint.shader = null
            }
        }

        // Layer 3: Asymmetric curved floating liquid-glass panes (full HUD only)
        if (!state.isPreview && pRibbons > 0.01f) {
            drawGlassSidePanes(canvas, cx, cy, r, density, t * motionSpeed, pRibbons, state)
        }

        // Layer 2: Four overlapping multi-harmonic fluid glass shells with opposing rim refraction
        if (pShells > 0.01f) {
            for (layer in 0 until 4) {
                val localP = HudMath.layerPhase(pShells, layer * 0.11f, 0.56f + layer * 0.11f)
                if (localP <= 0.01f) continue
                val baseR = r * (0.72f - layer * 0.10f + (if (isSpeaking) amp * (0.08f + layer * 0.02f) else 0f) +
                    (if (isListening) -amp * 0.045f else 0f) + recoil * 0.06f) * (0.45f + 0.55f * HudMath.easeOutBack(localP, 0.8f))
                val freq = 3 + layer
                val wobble = baseR * (0.068f + (if (state.audioActive) amp * 0.11f else 0.024f))
                val phase = t * motionSpeed * (if (layer % 2 == 0) 1.0f else -1.32f) + layer * 1.75f
                buildOrganicBlob(cx, cy, baseR, wobble, freq, phase, 24)

                when (layer) {
                    1 -> { lobePaint.shader = glassGradA; lobePaint.alpha = (165 * localP).toInt().coerceIn(0, 255) }
                    2 -> { lobePaint.shader = glassGradB; lobePaint.alpha = (145 * localP).toInt().coerceIn(0, 255) }
                    else -> {
                        lobePaint.shader = null
                        val tint = if (layer == 0) palette.secondary else palette.accent
                        lobePaint.color = HudMath.withAlpha(tint, (if (layer == 0) 0.20f else 0.34f) * localP)
                    }
                }
                canvas.drawPath(blobPath, lobePaint)
                lobePaint.shader = null

                rimPaint.strokeWidth = density * (if (layer == 3) 2.2f else 1.25f)
                rimPaint.color = HudMath.withAlpha(
                    when (layer) { 0 -> palette.secondary; 1 -> palette.accent; 2 -> palette.primary; else -> palette.textPrimary },
                    (if (layer == 3) 0.88f else 0.52f) * localP
                )
                canvas.drawPath(blobPath, rimPaint)
            }
        }

        // Layer 4: Refractive meniscus droplet core + two orbiting caustic satellites
        if (pCore > 0.01f) {
            val coreR = r * (0.24f + if (state.audioActive) amp * 0.08f else 0.012f * sin(t * 2f)) * (0.5f + 0.5f * pCore)
            glassPaint.color = HudMath.withAlpha(palette.textPrimary, (0.24f + amp * 0.30f) * pCore)
            canvas.drawCircle(cx, cy, coreR, glassPaint)

            // Double opposing specular crescent arcs (curved glass meniscus illusion)
            panelRect.set(cx - coreR * 0.88f, cy - coreR * 0.88f, cx + coreR * 0.88f, cy + coreR * 0.88f)
            rimPaint.strokeWidth = density * 2.1f
            rimPaint.color = HudMath.withAlpha(palette.textPrimary, 0.80f * pCore)
            canvas.drawArc(panelRect, 200f + sin(t * motionSpeed) * 12f, 84f, false, rimPaint)
            rimPaint.strokeWidth = density * 1.15f
            rimPaint.color = HudMath.withAlpha(palette.secondary, 0.65f * pCore)
            canvas.drawArc(panelRect, 28f + cos(t * motionSpeed) * 10f, 52f, false, rimPaint)

            // Two orbiting pearl caustic satellites with stretched speaking trails
            for (s in 0 until 2) {
                val orbR = r * (0.46f + s * 0.14f)
                val baseAng = t * motionSpeed * (if (s == 0) 1.35f else -0.95f) + s * 3.14f
                val trailSteps = if (isSpeaking && state.quality.enableGlowLayers) 5 else 2
                for (tr in trailSteps downTo 0) {
                    val ang = baseAng - tr * 0.14f * (if (s == 0) 1f else -1f)
                    val sx = cx + cos(ang) * orbR
                    val sy = cy + sin(ang) * orbR * 0.72f
                    val fade = (1f - tr.toFloat() / (trailSteps + 1f)) * pCore
                    dropPaint.color = HudMath.withAlpha(if (s == 0) palette.secondary else palette.accent, fade * 0.85f)
                    canvas.drawCircle(sx, sy, density * (3.6f - tr * 0.45f + amp * 1.5f), dropPaint)
                }
            }
        }

        // Layer 5: 36 suspended bokeh refraction droplets
        if (pDrops > 0.01f) {
            val dropCount = HudMath.particleBudget(maxDrops, state.quality, state.isPreview)
            for (i in 0 until dropCount) {
                val cycle = (t * dSpeed[i] + i * 0.11f) % 1f
                val ang = dAngle[i] + sin(t * 0.9f + i) * 0.24f
                val dist = r * (0.36f + cycle * 0.62f + if (state.audioActive) amp * 0.09f else 0f)
                val px = cx + cos(ang) * dist
                val py = cy + sin(ang) * dist - cycle * density * 12f
                val alpha = sin(cycle * Math.PI.toFloat()).coerceIn(0f, 1f) * pDrops *
                    (0.38f + if (state.audioActive) amp * 0.46f else 0.12f)
                dropPaint.color = HudMath.withAlpha(
                    when (i % 3) { 0 -> palette.secondary; 1 -> palette.accent; else -> palette.textPrimary },
                    alpha
                )
                canvas.drawCircle(px, py, density * (dSize[i] * 0.56f + amp * 1.2f), dropPaint)
            }
        }
    }

    private fun drawGlassSidePanes(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
        t: Float,
        pRibbons: Float,
        state: HudRenderState
    ) {
        val slide = (1f - pRibbons) * r * 0.20f
        val drift = sin(t * 0.85f) * density * 6f
        for (side in -1..1 step 2) {
            val baseX = cx + side * (r * 0.88f + slide)
            val curve = side * density * (22f + state.amplitude * 16f)
            ribbonPath.reset()
            ribbonPath.moveTo(baseX, cy - r * 0.50f + drift * side)
            ribbonPath.quadTo(baseX + curve, cy, baseX, cy + r * 0.50f - drift * side)
            rimPaint.strokeWidth = density * 5.0f
            rimPaint.color = HudMath.withAlpha(if (side < 0) palette.secondary else palette.accent, 0.24f * pRibbons)
            canvas.drawPath(ribbonPath, rimPaint)
            rimPaint.strokeWidth = density * 1.4f
            rimPaint.color = HudMath.withAlpha(palette.textPrimary, 0.72f * pRibbons)
            canvas.drawPath(ribbonPath, rimPaint)

            if (state.audioActive) {
                wavePath.reset()
                for (k in 0..12) {
                    val u = k / 12f
                    val wy = (cy - r * 0.34f) + u * (r * 0.68f)
                    val wx = baseX + side * density * 10f + sin(u * 10f + t * 5.2f) * state.mid * density * 10f * side
                    if (k == 0) wavePath.moveTo(wx, wy) else wavePath.lineTo(wx, wy)
                }
                rimPaint.strokeWidth = density * 1.25f
                rimPaint.color = HudMath.withAlpha(palette.secondary, 0.82f * pRibbons)
                canvas.drawPath(wavePath, rimPaint)
            }
        }
    }

    private fun buildOrganicBlob(cx: Float, cy: Float, baseR: Float, wobble: Float, freq: Int, phase: Float, points: Int) {
        val n = points.coerceAtMost(controlX.size)
        for (i in 0 until n) {
            val a = (i.toFloat() / n) * HudMath.TWO_PI
            val mod = sin(a * freq + phase) * 0.62f + cos(a * (freq - 1) - phase * 0.82f) * 0.38f
            val rad = baseR + wobble * mod
            controlX[i] = cx + cos(a) * rad
            controlY[i] = cy + sin(a) * rad
        }
        blobPath.reset()
        val firstMx = (controlX[n - 1] + controlX[0]) * 0.5f
        val firstMy = (controlY[n - 1] + controlY[0]) * 0.5f
        blobPath.moveTo(firstMx, firstMy)
        for (i in 0 until n) {
            val next = (i + 1) % n
            val mx = (controlX[i] + controlX[next]) * 0.5f
            val my = (controlY[i] + controlY[next]) * 0.5f
            blobPath.quadTo(controlX[i], controlY[i], mx, my)
        }
        blobPath.close()
    }
}
