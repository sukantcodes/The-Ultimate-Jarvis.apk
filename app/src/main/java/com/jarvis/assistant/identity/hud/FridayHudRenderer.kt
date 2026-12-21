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
 * FRIDAY HUD: Violet, cyan, and lavender liquid-glass visual system.
 * Overlapping fluid morphing harmonic contours, silky specular glass ribbons, caustic bokeh
 * droplets drifting on real audio amplitude, and optional lightweight AGSL RuntimeShader
 * refraction on Android 13+ (API 33+) HIGH quality mode.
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
    private val panelRect = RectF()
    private val controlX = FloatArray(32)
    private val controlY = FloatArray(32)

    private var auraShader: Shader? = null
    private var glassGradient: Shader? = null
    private var agslShader: Any? = null // Stored as Any? to stay API 26-32 safe
    private var cachedR = -1f
    private var cachedCx = 0f
    private var cachedCy = 0f

    // Pre-allocated bokeh/refraction droplet seeds
    private val maxDrops = 26
    private val dAngle = FloatArray(maxDrops) { (it * 2.39996f) }
    private val dSpeed = FloatArray(maxDrops) { 0.16f + (it % 5) * 0.06f }
    private val dSize = FloatArray(maxDrops) { 2.0f + (it % 4) * 1.4f }

    override fun onSizeChanged(width: Int, height: Int, density: Float) {
        cachedR = -1f
    }

    private fun ensureShaders(cx: Float, cy: Float, r: Float, enableAgsl: Boolean) {
        if (cachedR == r && cachedCx == cx && cachedCy == cy && auraShader != null) {
            if (!enableAgsl || agslShader != null) return
        }
        cachedR = r; cachedCx = cx; cachedCy = cy
        auraShader = RadialGradient(
            cx, cy, r * 1.15f,
            intArrayOf(
                HudMath.withAlpha(palette.primary, 0.34f),
                HudMath.withAlpha(palette.secondary, 0.18f),
                HudMath.withAlpha(palette.accent, 0.08f),
                0
            ),
            floatArrayOf(0f, 0.38f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        glassGradient = LinearGradient(
            cx - r * 0.75f, cy - r * 0.75f, cx + r * 0.75f, cy + r * 0.75f,
            intArrayOf(
                HudMath.withAlpha(palette.accent, 0.54f),
                HudMath.withAlpha(palette.primary, 0.42f),
                HudMath.withAlpha(palette.secondary, 0.48f)
            ),
            floatArrayOf(0f, 0.5f, 1f),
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
                    half4 main(float2 p) {
                        float2 uv = (p - resolution * 0.5) / min(resolution.x, resolution.y);
                        float d = length(uv);
                        float w = 0.5 + 0.5 * sin(atan(uv.y, uv.x) * 3.0 + time * 1.8 - d * (6.0 + amp * 4.0));
                        float alpha = smoothstep(0.46, 0.08, d) * (0.14 + amp * 0.18);
                        return mix(colA, colB, w) * alpha;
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
        if (r <= 4f || state.activation <= 0.01f) return
        val useAgsl = state.quality.enableShaders && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !state.isPreview
        ensureShaders(cx, cy, r, useAgsl)

        val act = state.activation
        val t = state.timeSec
        val amp = state.amplitude
        val motionSpeed = when (state.state) {
            AIIdentityState.THINKING -> 1.85f
            AIIdentityState.SPEAKING -> 1.45f
            AIIdentityState.LISTENING -> 1.1f
            AIIdentityState.ERROR -> 0.55f
            else -> 0.78f
        } * state.intensity

        // Liquid-glass ambient aura
        if (state.quality.enableGlowLayers) {
            lobePaint.shader = auraShader
            lobePaint.alpha = (255 * act * (0.82f + amp * 0.35f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 1.15f, lobePaint)
            lobePaint.shader = null
        }

        // Optional AGSL RuntimeShader caustic refraction aura (API 33+ HIGH quality only, never idle-heavy)
        if (useAgsl && agslShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val rs = agslShader as RuntimeShader
            runCatching {
                rs.setFloatUniform("resolution", width, height)
                rs.setFloatUniform("time", t * motionSpeed)
                rs.setFloatUniform("amp", amp)
                rs.setColorUniform("colA", palette.primary)
                rs.setColorUniform("colB", palette.secondary)
                shaderPaint.shader = rs
                shaderPaint.alpha = (220 * act).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, r * 0.85f, shaderPaint)
                shaderPaint.shader = null
            }
        }

        // Floating liquid-glass curved side panels (full HUD only)
        if (!state.isPreview) {
            drawGlassSideRibbons(canvas, cx, cy, r, density, t * motionSpeed, act, amp)
        }

        // Three overlapping organic morphing liquid contours
        val lobes = 3
        for (layer in 0 until lobes) {
            val baseR = r * act * (0.64f - layer * 0.11f + amp * (0.08f + layer * 0.025f))
            val harmonicFreq = 3 + layer
            val wobble = baseR * (0.075f + (if (state.audioActive) amp * 0.10f else 0.025f))
            val phase = t * motionSpeed * (if (layer % 2 == 0) 1.0f else -1.25f) + layer * 1.9f
            buildOrganicBlob(cx, cy, baseR, wobble, harmonicFreq, phase, 20)

            val tint = when (layer) {
                0 -> palette.secondary
                1 -> palette.primary
                else -> palette.accent
            }
            if (layer == 1) {
                lobePaint.shader = glassGradient
                lobePaint.alpha = (155 * act).toInt().coerceIn(0, 255)
            } else {
                lobePaint.shader = null
                lobePaint.color = HudMath.withAlpha(tint, (if (layer == 0) 0.24f else 0.36f) * act)
            }
            canvas.drawPath(blobPath, lobePaint)
            lobePaint.shader = null

            // Specular liquid edge refraction stroke
            rimPaint.strokeWidth = density * (if (layer == 2) 2.2f else 1.25f)
            rimPaint.color = HudMath.withAlpha(
                if (layer == 0) palette.secondary else if (layer == 2) palette.textPrimary else palette.accent,
                (if (layer == 2) 0.85f else 0.48f) * act
            )
            canvas.drawPath(blobPath, rimPaint)
        }

        // Luminous fluid inner glass highlight crescent
        val coreR = r * act * (0.24f + amp * 0.08f)
        glassPaint.color = HudMath.withAlpha(palette.textPrimary, (0.22f + amp * 0.28f) * act)
        canvas.drawCircle(cx, cy, coreR, glassPaint)
        panelRect.set(cx - coreR * 0.9f, cy - coreR * 0.9f, cx + coreR * 0.9f, cy + coreR * 0.9f)
        rimPaint.strokeWidth = density * 2.0f
        rimPaint.color = HudMath.withAlpha(palette.textPrimary, 0.72f * act)
        canvas.drawArc(panelRect, 200f + sin(t) * 10f, 88f, false, rimPaint)

        // Elegant refraction droplets rising gently around the glass orb
        val dropCount = HudMath.particleBudget(maxDrops, state.quality, state.isPreview)
        for (i in 0 until dropCount) {
            val cycle = ((t * dSpeed[i] + i * 0.13f) % 1f)
            val ang = dAngle[i] + sin(t * 0.9f + i) * 0.22f
            val dist = r * act * (0.38f + cycle * 0.56f + amp * 0.08f)
            val px = cx + cos(ang) * dist
            val py = cy + sin(ang) * dist - cycle * density * 10f
            val alpha = sin(cycle * Math.PI.toFloat()).coerceIn(0f, 1f) * act * (0.40f + if (state.audioActive) amp * 0.45f else 0.1f)
            dropPaint.color = HudMath.withAlpha(
                when (i % 3) { 0 -> palette.secondary; 1 -> palette.accent; else -> palette.textPrimary },
                alpha
            )
            canvas.drawCircle(px, py, density * (dSize[i] * 0.55f + amp * 1.1f), dropPaint)
        }
    }

    private fun drawGlassSideRibbons(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
        t: Float,
        act: Float,
        amp: Float
    ) {
        val drift = sin(t * 0.9f) * density * 6f
        for (side in -1..1 step 2) {
            val baseX = cx + side * r * 0.88f
            val curve = side * density * (18f + amp * 14f)
            ribbonPath.reset()
            ribbonPath.moveTo(baseX, cy - r * 0.46f + drift * side)
            ribbonPath.quadTo(baseX + curve, cy, baseX, cy + r * 0.46f - drift * side)
            rimPaint.strokeWidth = density * 3.0f
            rimPaint.color = HudMath.withAlpha(if (side < 0) palette.secondary else palette.accent, 0.34f * act)
            canvas.drawPath(ribbonPath, rimPaint)
            rimPaint.strokeWidth = density * 1.0f
            rimPaint.color = HudMath.withAlpha(palette.textPrimary, 0.62f * act)
            canvas.drawPath(ribbonPath, rimPaint)
        }
    }

    /** Builds a smooth closed cubic-bezier harmonic contour with zero heap allocations. */
    private fun buildOrganicBlob(
        cx: Float,
        cy: Float,
        baseR: Float,
        wobble: Float,
        freq: Int,
        phase: Float,
        points: Int
    ) {
        val n = points.coerceAtMost(controlX.size)
        for (i in 0 until n) {
            val a = (i.toFloat() / n) * HudMath.TWO_PI
            val mod = sin(a * freq + phase) * 0.65f + cos(a * (freq - 1) - phase * 0.8f) * 0.35f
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
