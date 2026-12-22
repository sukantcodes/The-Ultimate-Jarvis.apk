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
 * K2 HUD — Advanced Industrial Mechanical Servo Unit (5 coordinated layers).
 *
 * Layer 1: Chamfered gunmetal bulkhead chassis with 4 sliding corner armor clamps,
 *          8 recessed machined hex bolts, and brushed metallic gradient sheen.
 * Layer 2: Real meshing spur-gear train — outer 28-tooth ring gear + 2 offset planetary
 *          10-tooth pinions counter-rotating at exact tooth-ratio detented servo steps.
 * Layer 3: 12 thick beveled pneumatic collar segments + 4 articulated hydraulic caliper arms
 *          locking along milled tracks during LISTENING and opening during SPEAKING.
 * Layer 4: 32 radial milled VU bar-array gauges responding strictly to real bass/mid/high bands.
 * Layer 5: Recessed dual-chamber furnace-amber horizontal visor with vertical divider strut,
 *          sweeping thermal scan bar during THINKING, and closing armored shutters on DEACTIVATING.
 */
class K2HudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {

    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette

    private val metalFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val metalStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.SQUARE }
    private val segPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val gearPath = Path()
    private val platePath = Path()
    private val caliperPath = Path()
    private val arcRect = RectF()
    private val clipVisor = Path()

    private var amberCoreShader: Shader? = null
    private var steelSheenShader: Shader? = null
    private var cachedR = -1f
    private var cachedCx = 0f
    private var cachedCy = 0f

    override fun onSizeChanged(width: Int, height: Int, density: Float) {
        cachedR = -1f
    }

    private fun ensureShaders(cx: Float, cy: Float, r: Float) {
        if (cachedR == r && cachedCx == cx && cachedCy == cy && amberCoreShader != null) return
        cachedR = r; cachedCx = cx; cachedCy = cy
        amberCoreShader = RadialGradient(
            cx, cy, r * 0.44f,
            intArrayOf(
                HudMath.withAlpha(palette.primary, 0.56f),
                HudMath.withAlpha(palette.secondary, 0.24f),
                0
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        steelSheenShader = LinearGradient(
            cx - r * 0.9f, cy - r * 0.9f, cx + r * 0.9f, cy + r * 0.9f,
            intArrayOf(
                HudMath.withAlpha(palette.muted, 0.28f),
                HudMath.withAlpha(palette.cardBg, 0.94f),
                HudMath.withAlpha(palette.surface, 0.96f),
                HudMath.withAlpha(palette.muted, 0.22f)
            ),
            floatArrayOf(0f, 0.35f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = min(width, height) * (if (state.isPreview) 0.45f else 0.42f)
        if (r <= 4f) return

        val pChassis = HudMath.stage(state, 0.0f, 0.38f, 0.62f, 1.0f)
        val pGears = HudMath.stage(state, 0.14f, 0.72f, 0.28f, 0.84f)
        val pCollar = HudMath.stage(state, 0.28f, 0.84f, 0.16f, 0.68f)
        val pCalipers = HudMath.stage(state, 0.40f, 0.94f, 0.04f, 0.48f)
        val pVisor = HudMath.stage(state, 0.30f, 0.90f, 0.0f, 0.42f)
        if (pChassis <= 0.005f && pGears <= 0.005f) return

        ensureShaders(cx, cy, r)
        val t = state.timeSec
        val amp = state.amplitude
        val recoil = state.interrupted
        val isThinking = state.state == AIIdentityState.THINKING
        val isSpeaking = state.state == AIIdentityState.SPEAKING
        val isListening = state.state == AIIdentityState.LISTENING
        val isError = state.state == AIIdentityState.ERROR

        val servoFreq = when (state.state) {
            AIIdentityState.THINKING -> 0.46f
            AIIdentityState.SPEAKING -> 0.30f
            AIIdentityState.LISTENING -> 0.18f
            AIIdentityState.ERROR -> 0.08f
            else -> 0.11f
        } * state.intensity
        val outerAngle = HudMath.servoStep((t * servoFreq) % 100f, 14) * 360f
        val innerAngle = -HudMath.servoStep((t * servoFreq * 1.4f + 0.12f) % 100f, 16) * 360f
        // Planetary pinion exact ratio (-28 / 10 = -2.8x)
        val pinionAngle = -outerAngle * 2.8f

        // Layer 1: Gunmetal bulkhead plates & machined corner clamps
        if (!state.isPreview && pChassis > 0.01f) {
            drawBulkheadPlates(canvas, cx, cy, r, density, pChassis, recoil)
        }

        // Layer 2: Meshing toothed spur-gear train (outer ring + 2 planetary pinions + inner gear)
        if (pGears > 0.01f) {
            val gearOuterR = r * 0.86f * (0.72f + 0.28f * HudMath.easeOutBack(pGears, 0.9f))
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(outerAngle)
            drawNotchedRing(canvas, gearOuterR, gearOuterR * 0.89f, 28, density, pGears, palette.accent, palette.cardBg)
            canvas.restore()

            // Two offset meshing planetary pinions (full HUD only)
            if (!state.isPreview) {
                val pinR = r * 0.17f
                val pinDist = gearOuterR * 0.72f
                for (side in -1..1 step 2) {
                    val px = cx + side * pinDist
                    val py = cy + side * r * 0.18f
                    canvas.save()
                    canvas.translate(px, py)
                    canvas.rotate(pinionAngle + if (side > 0) 18f else 0f)
                    drawNotchedRing(canvas, pinR, pinR * 0.74f, 10, density, pGears * 0.9f, palette.primary, palette.surface)
                    boltPaint.color = HudMath.withAlpha(palette.accent, pGears)
                    canvas.drawCircle(0f, 0f, density * 3.0f, boltPaint)
                    canvas.restore()
                }
            }

            // Secondary interlocking inner gear ring
            val innerGearR = r * 0.56f * (0.68f + 0.32f * pGears)
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(innerAngle)
            drawNotchedRing(canvas, innerGearR, innerGearR * 0.85f, 16, density, pGears, palette.primary, palette.surface)
            canvas.restore()
        }

        // Layer 3: 12 beveled pneumatic collar segments + 4 sliding hydraulic caliper arms
        if (pCollar > 0.01f) {
            val collarR = r * 0.72f
            arcRect.set(cx - collarR, cy - collarR, cx + collarR, cy + collarR)
            val segCount = 12
            val gapDeg = 7f
            val spanDeg = (360f / segCount) - gapDeg
            segPaint.strokeWidth = density * (if (state.isPreview) 4.5f else 8.0f)
            for (i in 0 until segCount) {
                val segP = HudMath.layerPhase(pCollar, (i % 6) * 0.08f, 0.55f + (i % 6) * 0.08f)
                if (segP <= 0.02f) continue
                val band = when (i % 3) { 0 -> state.bass; 1 -> state.mid; else -> state.high }
                val activeSeg = state.audioActive && band > ((i % 4) * 0.18f)
                val color = when {
                    isError && i % 2 == 0 -> palette.secondary
                    activeSeg -> if (i % 4 == 0) palette.secondary else palette.primary
                    else -> palette.surface
                }
                segPaint.color = HudMath.withAlpha(color, (if (activeSeg) 0.96f else 0.76f) * segP)
                canvas.drawArc(arcRect, i * (360f / segCount) + innerAngle * 0.25f, spanDeg * segP, false, segPaint)
            }
        }

        if (pCalipers > 0.01f) {
            val caliperOffset = r * (0.40f + (if (isSpeaking) amp * 0.09f else if (isListening) -0.04f else 0.02f) + recoil * 0.08f) +
                (1f - HudMath.easeOutBack(pCalipers, 1.0f)) * r * 0.22f
            for (d in 0 until 4) {
                canvas.save()
                canvas.translate(cx, cy)
                canvas.rotate(d * 90f + 45f)
                caliperPath.reset()
                caliperPath.moveTo(-density * 6f, -caliperOffset - r * 0.18f)
                caliperPath.lineTo(density * 6f, -caliperOffset - r * 0.18f)
                caliperPath.lineTo(density * 9f, -caliperOffset)
                caliperPath.lineTo(-density * 9f, -caliperOffset)
                caliperPath.close()
                metalFill.color = HudMath.withAlpha(palette.cardBg, 0.94f * pCalipers)
                canvas.drawPath(caliperPath, metalFill)
                metalStroke.strokeWidth = density * 1.25f
                metalStroke.color = HudMath.withAlpha(if (isListening) palette.primary else palette.accent, 0.88f * pCalipers)
                canvas.drawPath(caliperPath, metalStroke)
                boltPaint.color = HudMath.withAlpha(palette.secondary, 0.85f * pCalipers)
                canvas.drawCircle(0f, -caliperOffset - density * 6f, density * 1.7f, boltPaint)
                canvas.restore()
            }
        }

        // Layer 4: 32 radial milled VU bar-array gauges (strictly real audio bands)
        if (pCollar > 0.05f) {
            val barCount = if (state.isPreview) 16 else 32
            val barInner = r * 0.34f
            val barMaxLen = r * 0.14f
            metalStroke.strokeWidth = density * (if (state.isPreview) 2.0f else 2.8f)
            for (i in 0 until barCount) {
                val a = (i.toFloat() / barCount) * HudMath.TWO_PI
                val band = when (i % 3) { 0 -> state.bass; 1 -> state.mid; else -> state.high }
                val len = if (state.audioActive) (barMaxLen * (0.14f + band * 0.86f)) else density * 3f
                val col = if (state.audioActive && band > 0.60f) palette.secondary else palette.primary
                metalStroke.color = HudMath.withAlpha(col, (if (state.audioActive) 0.94f else 0.30f) * pCollar)
                canvas.drawLine(
                    cx + cos(a) * barInner, cy + sin(a) * barInner,
                    cx + cos(a) * (barInner + len), cy + sin(a) * (barInner + len),
                    metalStroke
                )
            }
        }

        // Layer 5: Recessed brushed gunmetal core housing + dual-chamber amber visor with mechanical shutters
        if (pVisor > 0.01f) {
            val coreR = r * 0.29f
            if (state.quality.enableGlowLayers) {
                glowPaint.shader = amberCoreShader
                glowPaint.alpha = (230 * pVisor * (0.70f + amp * 0.42f)).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, r * 0.44f, glowPaint)
                glowPaint.shader = null
            }

            metalFill.shader = steelSheenShader
            metalFill.alpha = (250 * pVisor).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, coreR, metalFill)
            metalFill.shader = null

            metalStroke.strokeWidth = density * 2.3f
            metalStroke.color = HudMath.withAlpha(palette.accent, 0.90f * pVisor)
            canvas.drawCircle(cx, cy, coreR, metalStroke)

            val slotW = coreR * 0.82f
            val slotH = (coreR * 0.34f * pVisor * (0.58f + if (state.audioActive) amp * 0.42f else 0.14f)).coerceAtLeast(density * 2.2f)
            arcRect.set(cx - slotW, cy - slotH, cx + slotW, cy + slotH)
            clipVisor.reset()
            clipVisor.addRoundRect(arcRect, density * 3f, density * 3f, Path.Direction.CW)

            canvas.save()
            canvas.clipPath(clipVisor)
            metalFill.color = HudMath.withAlpha(if (isError) palette.secondary else palette.primary, 0.94f * pVisor)
            canvas.drawRect(arcRect, metalFill)

            // Sweeping furnace thermal scan bar during THINKING
            if (isThinking) {
                val scanX = cx - slotW + ((t * 1.4f % 1f) * slotW * 2f)
                metalFill.color = HudMath.withAlpha(palette.textPrimary, 0.85f * pVisor)
                canvas.drawRect(scanX - density * 4f, cy - slotH, scanX + density * 4f, cy + slotH, metalFill)
            }

            // Central dark machined divider strut separating the dual visor chambers
            metalFill.color = HudMath.withAlpha(palette.background, 0.92f * pVisor)
            canvas.drawRect(cx - density * 1.6f, cy - slotH, cx + density * 1.6f, cy + slotH, metalFill)
            canvas.restore()

            // Crisp chamfer outline on the recessed visor slot
            metalStroke.strokeWidth = density * 1.1f
            metalStroke.color = HudMath.withAlpha(palette.textPrimary, 0.45f * pVisor)
            canvas.drawRoundRect(arcRect, density * 3f, density * 3f, metalStroke)
        }
    }

    private fun drawNotchedRing(
        canvas: Canvas,
        outerR: Float,
        innerR: Float,
        teeth: Int,
        density: Float,
        act: Float,
        edgeColor: Int,
        fillColor: Int
    ) {
        gearPath.reset()
        val step = HudMath.TWO_PI / teeth
        for (i in 0 until teeth) {
            val a0 = i * step
            val a1 = a0 + step * 0.22f
            val a2 = a0 + step * 0.50f
            val a3 = a0 + step * 0.72f
            if (i == 0) gearPath.moveTo(cos(a0) * innerR, sin(a0) * innerR)
            else gearPath.lineTo(cos(a0) * innerR, sin(a0) * innerR)
            gearPath.lineTo(cos(a1) * outerR, sin(a1) * outerR)
            gearPath.lineTo(cos(a2) * outerR, sin(a2) * outerR)
            gearPath.lineTo(cos(a3) * innerR, sin(a3) * innerR)
        }
        gearPath.close()

        metalStroke.strokeWidth = density * 1.45f
        metalStroke.color = HudMath.withAlpha(edgeColor, 0.80f * act)
        canvas.drawPath(gearPath, metalStroke)

        metalStroke.strokeWidth = density * 1.0f
        metalStroke.color = HudMath.withAlpha(fillColor, 0.92f * act)
        canvas.drawCircle(0f, 0f, innerR * 0.91f, metalStroke)
    }

    private fun drawBulkheadPlates(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
        pChassis: Float,
        recoil: Float
    ) {
        val reach = r * 1.02f + (1f - HudMath.easeOutBack(pChassis, 0.7f)) * r * 0.20f + recoil * r * 0.06f
        val arm = r * 0.24f
        val thick = density * 11f
        for (sx in -1..1 step 2) {
            for (sy in -1..1 step 2) {
                val px = cx + sx * reach
                val py = cy + sy * reach
                platePath.reset()
                platePath.moveTo(px, py)
                platePath.lineTo(px - sx * arm, py)
                platePath.lineTo(px - sx * (arm - thick), py - sy * thick)
                platePath.lineTo(px - sx * thick, py - sy * thick)
                platePath.lineTo(px - sx * thick, py - sy * (arm - thick))
                platePath.lineTo(px, py - sy * arm)
                platePath.close()

                metalFill.color = HudMath.withAlpha(palette.cardBg, 0.90f * pChassis)
                canvas.drawPath(platePath, metalFill)
                metalStroke.strokeWidth = density * 1.25f
                metalStroke.color = HudMath.withAlpha(palette.accent, 0.60f * pChassis)
                canvas.drawPath(platePath, metalStroke)

                // Twin machined hex rivet bolts
                boltPaint.color = HudMath.withAlpha(palette.primary, 0.85f * pChassis)
                canvas.drawCircle(px - sx * density * 5.5f, py - sy * density * 5.5f, density * 2.2f, boltPaint)
                boltPaint.color = HudMath.withAlpha(palette.secondary, 0.65f * pChassis)
                canvas.drawCircle(px - sx * arm * 0.68f, py - sy * density * 5.5f, density * 1.5f, boltPaint)
            }
        }
    }
}
