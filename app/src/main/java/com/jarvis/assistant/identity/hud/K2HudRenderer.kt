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
 * K2 HUD: Gunmetal, amber, and industrial orange.
 * Mechanical precision unit: interlocking notched/toothed segmented gear rings rotating in crisp
 * detented servo steps, riveted bulkhead corner plates, iris shutter blades, and radial physical
 * VU bar-array gauges driven strictly by real audio bands.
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
    private val arcRect = RectF()
    private var amberCoreShader: Shader? = null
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
            cx, cy, r * 0.42f,
            intArrayOf(
                HudMath.withAlpha(palette.primary, 0.55f),
                HudMath.withAlpha(palette.secondary, 0.22f),
                0
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = min(width, height) * (if (state.isPreview) 0.45f else 0.42f)
        if (r <= 4f || state.activation <= 0.01f) return
        ensureShaders(cx, cy, r)

        val act = state.activation
        val t = state.timeSec
        val amp = state.amplitude
        val servoFreq = when (state.state) {
            AIIdentityState.THINKING -> 0.42f
            AIIdentityState.SPEAKING -> 0.28f
            AIIdentityState.LISTENING -> 0.18f
            else -> 0.10f
        } * state.intensity
        val steppedOuter = HudMath.servoStep((t * servoFreq) % 100f, 12) * 360f
        val steppedInner = -HudMath.servoStep((t * servoFreq * 1.45f + 0.15f) % 100f, 16) * 360f

        // Industrial riveted gunmetal bulkhead corners (full HUD only)
        if (!state.isPreview) {
            drawBulkheadPlates(canvas, cx, cy, r, density, act)
        }

        // Outer toothed mechanical gear ring (stepped servo detents)
        val gearOuterR = r * 0.86f * act
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(steppedOuter)
        drawNotchedRing(canvas, gearOuterR, gearOuterR * 0.90f, 24, density, act, palette.accent, palette.cardBg)
        canvas.restore()

        // Segmented amber/orange industrial arc collar
        val collarR = r * 0.72f * act
        arcRect.set(cx - collarR, cy - collarR, cx + collarR, cy + collarR)
        val segCount = 12
        val gapDeg = 8f
        val spanDeg = (360f / segCount) - gapDeg
        segPaint.strokeWidth = density * (if (state.isPreview) 4.5f else 7.5f)
        for (i in 0 until segCount) {
            val band = when (i % 3) { 0 -> state.bass; 1 -> state.mid; else -> state.high }
            val activeSeg = state.audioActive && band > ((i % 4) * 0.18f)
            val color = when {
                state.state == AIIdentityState.ERROR && i % 2 == 0 -> palette.secondary
                activeSeg -> if (i % 4 == 0) palette.secondary else palette.primary
                else -> palette.surface
            }
            segPaint.color = HudMath.withAlpha(color, (if (activeSeg) 0.94f else 0.72f) * act)
            canvas.drawArc(arcRect, i * (360f / segCount) + steppedInner * 0.25f, spanDeg, false, segPaint)
        }

        // Secondary interlocking inner mechanical ring
        val innerGearR = r * 0.56f * act
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(steppedInner)
        drawNotchedRing(canvas, innerGearR, innerGearR * 0.86f, 16, density, act, palette.primary, palette.surface)
        canvas.restore()

        // Radial mechanical VU bar-array gauges (respond strictly to real audio bands)
        val barCount = if (state.isPreview) 16 else 24
        val barInner = r * 0.35f * act
        val barMaxLen = r * 0.14f * act
        metalStroke.strokeWidth = density * (if (state.isPreview) 2.2f else 3.2f)
        for (i in 0 until barCount) {
            val a = (i.toFloat() / barCount) * HudMath.TWO_PI
            val band = when (i % 3) { 0 -> state.bass; 1 -> state.mid; else -> state.high }
            val len = if (state.audioActive) (barMaxLen * (0.14f + band * 0.86f)) else density * 3f
            val col = if (state.audioActive && band > 0.62f) palette.secondary else palette.primary
            metalStroke.color = HudMath.withAlpha(col, (if (state.audioActive) 0.90f else 0.32f) * act)
            canvas.drawLine(
                cx + cos(a) * barInner,
                cy + sin(a) * barInner,
                cx + cos(a) * (barInner + len),
                cy + sin(a) * (barInner + len),
                metalStroke
            )
        }

        // Mechanical iris aperture shutter core
        val coreR = r * 0.29f * act
        if (state.quality.enableGlowLayers) {
            glowPaint.shader = amberCoreShader
            glowPaint.alpha = (220 * act * (0.7f + amp * 0.4f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 0.42f, glowPaint)
            glowPaint.shader = null
        }

        // Beveled dark gunmetal core housing
        metalFill.color = HudMath.withAlpha(palette.cardBg, 0.96f * act)
        canvas.drawCircle(cx, cy, coreR, metalFill)
        metalStroke.strokeWidth = density * 2.2f
        metalStroke.color = HudMath.withAlpha(palette.accent, 0.85f * act)
        canvas.drawCircle(cx, cy, coreR, metalStroke)

        // Iris slit opening based on activation + real amplitude
        val openFrac = (act * (0.45f + if (state.audioActive) amp * 0.45f else 0.10f)).coerceIn(0.12f, 0.92f)
        val irisR = coreR * openFrac
        metalFill.color = HudMath.withAlpha(if (state.state == AIIdentityState.ERROR) palette.secondary else palette.primary, 0.92f * act)
        // Industrial horizontal visor slot inside round housing (distinct K2 mechanical signature)
        val slotH = (irisR * 0.48f).coerceAtLeast(density * 3f)
        arcRect.set(cx - irisR * 0.88f, cy - slotH, cx + irisR * 0.88f, cy + slotH)
        canvas.drawRoundRect(arcRect, density * 3f, density * 3f, metalFill)

        // Tiny dark divider notch down the optical visor
        metalFill.color = HudMath.withAlpha(palette.background, 0.85f * act)
        canvas.drawRect(cx - density * 1.4f, cy - slotH, cx + density * 1.4f, cy + slotH, metalFill)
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

        metalStroke.strokeWidth = density * 1.4f
        metalStroke.color = HudMath.withAlpha(edgeColor, 0.76f * act)
        canvas.drawPath(gearPath, metalStroke)

        // Inner bevel track
        metalStroke.strokeWidth = density * 1.0f
        metalStroke.color = HudMath.withAlpha(fillColor, 0.90f * act)
        canvas.drawCircle(0f, 0f, innerR * 0.92f, metalStroke)
    }

    private fun drawBulkheadPlates(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
        act: Float
    ) {
        val reach = r * 1.02f
        val arm = r * 0.22f
        val thick = density * 10f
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

                metalFill.color = HudMath.withAlpha(palette.cardBg, 0.85f * act)
                canvas.drawPath(platePath, metalFill)
                metalStroke.strokeWidth = density * 1.2f
                metalStroke.color = HudMath.withAlpha(palette.accent, 0.55f * act)
                canvas.drawPath(platePath, metalStroke)

                // Corner rivet bolt
                boltPaint.color = HudMath.withAlpha(palette.primary, 0.75f * act)
                canvas.drawCircle(px - sx * density * 5f, py - sy * density * 5f, density * 2.1f, boltPaint)
            }
        }
    }
}
