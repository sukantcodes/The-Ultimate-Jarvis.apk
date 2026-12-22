package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityProfile
import com.jarvis.assistant.identity.AIIdentityState
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * VENOM HUD — Biomechanical Organic Symbiote Architecture (5 independent coordinated layers).
 *
 * Completely distinct from FRIDAY (zero pastel blobs or glass orbs) and ARES (zero octagon armor):
 * Layer 1: High-contrast wet-obsidian abyssal shell with dark-crimson subsurface scatter &
 *          drifting glossy specular ridges.
 * Layer 2: Ten independently articulated sinuous whip-tendrils (multi-segment quadratic curves
 *          with traveling organic waves, bifurcating micro-filaments, dark glossy bodies, razor
 *          silver specular edges, and arterial crimson root bleed). Progressively unfurl during
 *          ACTIVATING, perk alertly in LISTENING, lash with real audio bands in SPEAKING, and
 *          coil/dissolve into obsidian on DEACTIVATING.
 * Layer 3: Six asymmetric flexing biomechanical carapace rib-plates with silver edge glints.
 * Layer 4: Original paired sweeping angular organic crescent-eye apertures framing a pulsing
 *          dark-crimson fissure heart with radiating silver capillary veins.
 * Layer 5: 24 elongated organic ink/crimson droplets reacting strictly to real audio transients.
 */
class VenomHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {

    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette

    private val abyssPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tendrilBody = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tendrilSpec = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val ribFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ribEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val veinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dropPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val tendrilPath = Path()
    private val branchPath = Path()
    private val ribPath = Path()
    private val eyePath = Path()
    private val veinPath = Path()

    private var abyssShader: Shader? = null
    private var rimGlowShader: Shader? = null
    private var glossyEyeShader: Shader? = null
    private var cachedR = -1f
    private var cachedCx = 0f
    private var cachedCy = 0f

    // Pre-allocated organic tendril seeds (asymmetric angles, lengths, curl directions)
    private val tendrilCount = 10
    private val tBaseAngle = floatArrayOf(0.18f, 0.78f, 1.42f, 2.04f, 2.66f, 3.28f, 3.92f, 4.54f, 5.18f, 5.76f)
    private val tLengthMul = floatArrayOf(0.92f, 0.78f, 0.96f, 0.84f, 0.90f, 0.98f, 0.82f, 0.94f, 0.80f, 0.88f)
    private val tCurlSign = floatArrayOf(1f, -1f, 1f, -1f, 1f, -1f, 1f, -1f, 1f, -1f)
    private val tPhaseOff = FloatArray(tendrilCount) { it * 1.17f }

    // Pre-allocated organic ink/crimson droplet seeds
    private val maxDrops = 24
    private val dAng = FloatArray(maxDrops) { it * 2.39996f + 0.3f }
    private val dSpeed = FloatArray(maxDrops) { 0.22f + (it % 5) * 0.08f }
    private val dBase = FloatArray(maxDrops) { 0.42f + (it % 4) * 0.14f }

    override fun onSizeChanged(width: Int, height: Int, density: Float) {
        cachedR = -1f
    }

    private fun ensureShaders(cx: Float, cy: Float, r: Float) {
        if (cachedR == r && cachedCx == cx && cachedCy == cy && abyssShader != null) return
        cachedR = r; cachedCx = cx; cachedCy = cy
        abyssShader = RadialGradient(
            cx, cy, r * 0.92f,
            intArrayOf(
                HudMath.withAlpha(palette.accent, 0.48f),
                HudMath.withAlpha(palette.cardBg, 0.96f),
                HudMath.withAlpha(palette.background, 0.98f),
                0
            ),
            floatArrayOf(0f, 0.42f, 0.84f, 1f),
            Shader.TileMode.CLAMP
        )
        rimGlowShader = RadialGradient(
            cx, cy, r * 1.16f,
            intArrayOf(
                HudMath.withAlpha(palette.primary, 0.30f),
                HudMath.withAlpha(palette.accent, 0.14f),
                0
            ),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP
        )
        glossyEyeShader = LinearGradient(
            cx - r * 0.45f, cy - r * 0.35f, cx + r * 0.45f, cy + r * 0.35f,
            intArrayOf(
                HudMath.withAlpha(palette.textPrimary, 0.98f),
                HudMath.withAlpha(palette.secondary, 0.92f),
                HudMath.withAlpha(palette.primary, 0.40f)
            ),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = min(width, height) * (if (state.isPreview) 0.45f else 0.42f)
        if (r <= 4f) return

        val pAbyss = HudMath.stage(state, 0.0f, 0.36f, 0.64f, 1.0f)
        val pTendrils = HudMath.stage(state, 0.08f, 0.84f, 0.14f, 0.86f)
        val pRibs = HudMath.stage(state, 0.24f, 0.88f, 0.18f, 0.72f)
        val pEyes = HudMath.stage(state, 0.40f, 0.96f, 0.0f, 0.44f)
        val pDrops = HudMath.stage(state, 0.48f, 1.0f, 0.02f, 0.50f)
        if (pAbyss <= 0.005f && pTendrils <= 0.005f) return

        ensureShaders(cx, cy, r)
        val t = state.timeSec
        val amp = state.amplitude
        val recoil = state.interrupted
        val isSpeaking = state.state == AIIdentityState.SPEAKING
        val isListening = state.state == AIIdentityState.LISTENING
        val isThinking = state.state == AIIdentityState.THINKING
        val isError = state.state == AIIdentityState.ERROR

        val motionSpeed = when (state.state) {
            AIIdentityState.THINKING -> 2.15f
            AIIdentityState.SPEAKING -> 1.70f
            AIIdentityState.LISTENING -> 1.32f
            AIIdentityState.ERROR -> 2.40f
            else -> 0.88f
        } * state.intensity

        // Layer 1: Dark crimson subsurface scatter + glossy obsidian dome
        if (state.quality.enableGlowLayers && pAbyss > 0.01f) {
            abyssPaint.shader = rimGlowShader
            abyssPaint.alpha = (255 * pAbyss * (0.76f + amp * 0.42f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 1.16f, abyssPaint)
            abyssPaint.shader = null
        }

        if (pAbyss > 0.01f) {
            abyssPaint.shader = abyssShader
            abyssPaint.alpha = (255 * pAbyss).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 0.72f * (0.65f + 0.35f * pAbyss), abyssPaint)
            abyssPaint.shader = null
        }

        // Layer 2: Ten asymmetric sinuous biomechanical tendrils (unfurl -> coil -> lash -> retract)
        if (pTendrils > 0.01f) {
            val activeTendrils = if (state.isPreview) 6 else tendrilCount
            for (i in 0 until activeTendrils) {
                val staggerStart = (i % 5) * 0.09f
                val tP = HudMath.layerPhase(pTendrils, staggerStart, 0.64f + staggerStart)
                if (tP <= 0.02f) continue

                val band = when (i % 3) { 0 -> state.bass; 1 -> state.mid; else -> state.high }
                val baseAng = tBaseAngle[i] + sin(t * motionSpeed * 0.55f + tPhaseOff[i]) * (if (isThinking) 0.24f else 0.12f)
                val curl = tCurlSign[i] * (if (isListening) 0.42f else if (isSpeaking) 0.34f + band * 0.30f else 0.26f)
                val reach = r * tLengthMul[i] * tP * (0.90f + if (state.audioActive) band * 0.18f else 0.04f * sin(t + i)) + recoil * r * 0.08f
                val rootR = r * 0.18f

                val x0 = cx + cos(baseAng) * rootR
                val y0 = cy + sin(baseAng) * rootR
                val w1 = sin(t * motionSpeed * 2.1f + tPhaseOff[i]) * r * (0.14f + if (state.audioActive) amp * 0.12f else 0.02f)
                val x1 = cx + cos(baseAng + curl * 0.35f) * (reach * 0.42f) - sin(baseAng) * w1
                val y1 = cy + sin(baseAng + curl * 0.35f) * (reach * 0.42f) + cos(baseAng) * w1
                val w2 = cos(t * motionSpeed * 2.6f - tPhaseOff[i]) * r * (0.16f + if (state.audioActive) band * 0.14f else 0.03f)
                val x2 = cx + cos(baseAng - curl * 0.45f) * (reach * 0.74f) - sin(baseAng) * w2
                val y2 = cy + sin(baseAng - curl * 0.45f) * (reach * 0.74f) + cos(baseAng) * w2
                val x3 = cx + cos(baseAng + curl * 0.22f) * reach
                val y3 = cy + sin(baseAng + curl * 0.22f) * reach

                tendrilPath.reset()
                tendrilPath.moveTo(x0, y0)
                tendrilPath.quadTo(x1, y1, (x1 + x2) * 0.5f, (y1 + y2) * 0.5f)
                tendrilPath.quadTo(x2, y2, x3, y3)

                // Dark crimson arterial root glow bleed
                tendrilBody.strokeWidth = density * (if (state.isPreview) 6.5f else 10.5f) * tP
                tendrilBody.color = HudMath.withAlpha(if (isError) palette.primary else palette.accent, (0.34f + band * 0.40f) * tP)
                canvas.drawPath(tendrilPath, tendrilBody)

                // Glossy pitch-black symbiote body
                tendrilBody.strokeWidth = density * (if (state.isPreview) 4.0f else 6.8f) * tP
                tendrilBody.color = HudMath.withAlpha(palette.cardBg, 0.96f * tP)
                canvas.drawPath(tendrilPath, tendrilBody)

                // Razor-thin wet silver specular ridge highlight along edge
                tendrilSpec.strokeWidth = density * (if (isSpeaking) 1.55f + amp * 0.9f else 1.15f)
                tendrilSpec.color = HudMath.withAlpha(
                    if (i % 3 == 0 && state.audioActive) palette.primary else palette.secondary,
                    (0.58f + band * 0.38f) * tP
                )
                canvas.drawPath(tendrilPath, tendrilSpec)

                // Secondary bifurcating micro-filament sprouting mid-tendril (full HUD only)
                if (!state.isPreview && i % 2 == 0) {
                    val mx = (x1 + x2) * 0.5f
                    val my = (y1 + y2) * 0.5f
                    val bAng = baseAng + curl * 1.15f
                    val bLen = r * 0.24f * tP
                    branchPath.reset()
                    branchPath.moveTo(mx, my)
                    branchPath.quadTo(
                        mx + cos(bAng) * bLen * 0.55f,
                        my + sin(bAng) * bLen * 0.55f,
                        mx + cos(bAng + 0.32f * tCurlSign[i]) * bLen,
                        my + sin(bAng + 0.32f * tCurlSign[i]) * bLen
                    )
                    tendrilSpec.strokeWidth = density * 1.0f
                    tendrilSpec.color = HudMath.withAlpha(palette.primary, 0.65f * tP)
                    canvas.drawPath(branchPath, tendrilSpec)
                }
            }
        }

        // Layer 3: Six flexing asymmetric biomechanical carapace rib-plates
        if (pRibs > 0.01f) {
            val ribCount = 6
            val ribBase = r * (0.44f + (if (isSpeaking) amp * 0.06f else if (isListening) -0.025f else 0f) + recoil * 0.06f)
            val rotOffset = t * motionSpeed * (if (isThinking) 0.42f else 0.14f)
            for (i in 0 until ribCount) {
                val rp = HudMath.layerPhase(pRibs, (i % 3) * 0.12f, 0.62f + (i % 3) * 0.12f)
                if (rp <= 0.02f) continue
                val a0 = i * (HudMath.TWO_PI / ribCount) + rotOffset
                val aMid = a0 + 0.46f
                val a1 = a0 + 0.86f
                val outerR = ribBase * (1.28f + 0.06f * sin(t * 2.2f + i))
                val innerR = ribBase * 0.86f

                ribPath.reset()
                ribPath.moveTo(cx + cos(a0) * innerR, cy + sin(a0) * innerR)
                ribPath.quadTo(cx + cos(aMid) * outerR * 1.08f, cy + sin(aMid) * outerR * 1.08f, cx + cos(a1) * innerR, cy + sin(a1) * innerR)
                ribPath.quadTo(cx + cos(aMid) * innerR * 1.12f, cy + sin(aMid) * innerR * 1.12f, cx + cos(a0) * innerR, cy + sin(a0) * innerR)
                ribPath.close()

                ribFill.color = HudMath.withAlpha(palette.surface, 0.92f * rp)
                canvas.drawPath(ribPath, ribFill)
                ribEdge.strokeWidth = density * 1.4f
                ribEdge.color = HudMath.withAlpha(if (i % 2 == 0) palette.secondary else palette.primary, (0.68f + amp * 0.25f) * rp)
                canvas.drawPath(ribPath, ribEdge)
            }
        }

        // Layer 4: Original fierce paired angular organic crescent-eye apertures + crimson fissure core
        if (pEyes > 0.01f) {
            val coreScale = (0.82f + 0.18f * HudMath.easeOutBack(pEyes, 1.0f)) * (1f - recoil * 0.10f)
            val coreR = r * 0.34f * coreScale

            // Dark glossy head shield backing
            abyssPaint.color = HudMath.withAlpha(palette.background, 0.96f * pEyes)
            canvas.drawCircle(cx, cy, coreR, abyssPaint)

            // Radiating silver/crimson capillary veins inside the core shield
            veinPaint.strokeWidth = density * 1.0f
            for (v in 0 until 6) {
                val va = v * (HudMath.TWO_PI / 6f) + sin(t * 0.9f + v) * 0.18f
                veinPath.reset()
                veinPath.moveTo(cx, cy)
                veinPath.quadTo(
                    cx + cos(va + 0.25f) * coreR * 0.5f,
                    cy + sin(va + 0.25f) * coreR * 0.5f,
                    cx + cos(va) * coreR * 0.96f,
                    cy + sin(va) * coreR * 0.96f
                )
                veinPaint.color = HudMath.withAlpha(
                    if (v % 2 == 0) palette.primary else palette.secondary,
                    (0.32f + if (state.audioActive) amp * 0.52f else 0f) * pEyes
                )
                canvas.drawPath(veinPath, veinPaint)
            }

            // Paired sweeping angular organic crescent-eye arcs (fierce original silhouette)
            val squint = if (isListening) 0.72f else if (isSpeaking) 0.85f + amp * 0.22f else 0.90f
            for (side in -1..1 step 2) {
                val s = side.toFloat()
                eyePath.reset()
                eyePath.moveTo(cx + s * coreR * 0.16f, cy + coreR * 0.22f)
                eyePath.quadTo(
                    cx + s * coreR * 0.86f, cy + coreR * 0.08f,
                    cx + s * coreR * 0.72f, cy - coreR * 0.42f * squint
                )
                eyePath.quadTo(
                    cx + s * coreR * 0.42f, cy - coreR * 0.04f,
                    cx + s * coreR * 0.16f, cy + coreR * 0.22f
                )
                eyePath.close()

                eyePaint.shader = if (isError) null else glossyEyeShader
                if (isError) eyePaint.color = HudMath.withAlpha(palette.primary, 0.95f * pEyes)
                else eyePaint.alpha = (255 * pEyes).toInt().coerceIn(0, 255)
                canvas.drawPath(eyePath, eyePaint)
                eyePaint.shader = null

                ribEdge.strokeWidth = density * 1.1f
                ribEdge.color = HudMath.withAlpha(palette.primary, (0.55f + amp * 0.4f) * pEyes)
                canvas.drawPath(eyePath, ribEdge)
            }

            // Deep dark-crimson central fissure heart modulating strictly on real audio
            val fissureH = coreR * (0.28f + if (state.audioActive) amp * 0.24f else 0f)
            val fissureW = density * (2.6f + if (state.audioActive) amp * 3.8f else 0f)
            eyePath.reset()
            eyePath.moveTo(cx, cy - fissureH)
            eyePath.lineTo(cx + fissureW, cy + coreR * 0.18f)
            eyePath.lineTo(cx, cy + fissureH * 1.1f)
            eyePath.lineTo(cx - fissureW, cy + coreR * 0.18f)
            eyePath.close()
            eyePaint.color = HudMath.withAlpha(palette.primary, (0.78f + amp * 0.22f) * pEyes)
            canvas.drawPath(eyePath, eyePaint)
        }

        // Layer 5: Elongated dark-crimson & silver organic droplets
        if (pDrops > 0.01f) {
            val count = HudMath.particleBudget(maxDrops, state.quality, state.isPreview)
            for (i in 0 until count) {
                val cycle = (t * dSpeed[i] + i * 0.19f) % 1f
                val ang = dAng[i] + sin(t * 1.2f + i) * 0.28f
                val dist = r * (dBase[i] + cycle * 0.48f + if (state.audioActive) amp * 0.12f else 0f)
                val px = cx + cos(ang) * dist
                val py = cy + sin(ang) * dist
                val len = density * (4.0f + if (state.audioActive) amp * 6.5f else 1.5f)
                val alpha = sin(cycle * Math.PI.toFloat()).coerceIn(0f, 1f) * pDrops *
                    (0.38f + if (state.audioActive) amp * 0.48f else 0.14f)
                tendrilSpec.strokeWidth = density * (1.5f + (i % 2) * 0.9f)
                tendrilSpec.color = HudMath.withAlpha(if (i % 3 == 0) palette.secondary else palette.primary, alpha)
                canvas.drawLine(px, py, px + cos(ang) * len, py + sin(ang) * len, tendrilSpec)
            }
        }
    }
}
