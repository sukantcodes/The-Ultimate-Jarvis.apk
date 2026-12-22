package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityProfile
import com.jarvis.assistant.identity.AIIdentityState
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * EDITH HUD — Advanced Surveillance & Tactical Radar Suite (5 coordinated layers).
 *
 * Layer 1: Curved spherical latitude/longitude perspective radar dome (not a flat checkerboard).
 * Layer 2: Dual counter-rotating phosphor sweep beams + graduated vernier azimuth compass ring.
 * Layer 3: Four dynamic emerging peripheral intelligence windows (oscilloscope, triangulation bars,
 *          signal matrix, elevation track) that slide radially during activation/deactivation.
 * Layer 4: 14 persistent contact blips linked by live triangulation vectors when swept +
 *          expanding sonar echo rings triggered strictly by real audio transients.
 * Layer 5: Rotating dual-stage target-lock aperture & four snapping corner lock brackets.
 */
class EdithHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {

    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val blipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

    private val clipPath = Path()
    private val tempPath = Path()
    private val partialPath = Path()
    private val pathMeasure = PathMeasure()
    private val rect = RectF()

    private var primarySweep: Shader? = null
    private var secondarySweep: Shader? = null
    private var domeGlow: Shader? = null
    private var cachedR = -1f
    private var cachedCx = 0f
    private var cachedCy = 0f

    private val blipCount = 14
    private val blipR = FloatArray(blipCount) { 0.22f + ((it * 31) % 62) / 100f }
    private val blipAngle = FloatArray(blipCount) { (it * 0.452f + 0.17f) % HudMath.TWO_PI }
    private val blipEnergy = FloatArray(blipCount) { 0f }

    override fun onSizeChanged(width: Int, height: Int, density: Float) {
        cachedR = -1f
    }

    private fun ensureShaders(cx: Float, cy: Float, r: Float) {
        if (cachedR == r && cachedCx == cx && cachedCy == cy && primarySweep != null) return
        cachedR = r; cachedCx = cx; cachedCy = cy
        primarySweep = SweepGradient(
            cx, cy,
            intArrayOf(
                0,
                0,
                HudMath.withAlpha(palette.primary, 0.08f),
                HudMath.withAlpha(palette.primary, 0.36f),
                HudMath.withAlpha(palette.secondary, 0.62f)
            ),
            floatArrayOf(0f, 0.68f, 0.84f, 0.96f, 1f)
        )
        secondarySweep = SweepGradient(
            cx, cy,
            intArrayOf(
                0,
                0,
                HudMath.withAlpha(palette.accent, 0.18f),
                0
            ),
            floatArrayOf(0f, 0.80f, 0.96f, 1f)
        )
        domeGlow = RadialGradient(
            cx, cy, r * 1.12f,
            intArrayOf(
                HudMath.withAlpha(palette.accent, 0.24f),
                HudMath.withAlpha(palette.surface, 0.70f),
                HudMath.withAlpha(palette.background, 0.10f),
                0
            ),
            floatArrayOf(0f, 0.56f, 0.86f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = min(width, height) * (if (state.isPreview) 0.45f else 0.42f)
        if (r <= 4f) return

        val pDome = HudMath.stage(state, 0.0f, 0.42f, 0.58f, 1.0f)
        val pSweep = HudMath.stage(state, 0.20f, 0.68f, 0.32f, 0.82f)
        val pCompass = HudMath.stage(state, 0.30f, 0.82f, 0.18f, 0.68f)
        val pPanels = HudMath.stage(state, 0.48f, 0.96f, 0.0f, 0.40f)
        val pLock = HudMath.stage(state, 0.12f, 0.76f, 0.10f, 0.56f)
        if (pDome <= 0.005f && pLock <= 0.005f) return

        ensureShaders(cx, cy, r)
        val t = state.timeSec
        val amp = state.amplitude
        val recoil = state.interrupted
        val isSpeaking = state.state == AIIdentityState.SPEAKING
        val isListening = state.state == AIIdentityState.LISTENING
        val isThinking = state.state == AIIdentityState.THINKING
        val isError = state.state == AIIdentityState.ERROR
        val beamSpeed = when (state.state) {
            AIIdentityState.THINKING -> 175f
            AIIdentityState.SPEAKING -> 118f
            AIIdentityState.LISTENING -> 84f
            AIIdentityState.ERROR -> 32f
            else -> 58f
        } * state.intensity
        val primaryColor = if (isError) palette.secondary else palette.primary

        if (state.quality.enableGlowLayers && pDome > 0.01f) {
            sweepPaint.shader = domeGlow
            sweepPaint.alpha = (255 * pDome).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 1.12f, sweepPaint)
            sweepPaint.shader = null
        }

        val gridR = r * 0.86f * (0.65f + 0.35f * pDome) * (1f + recoil * 0.04f)

        // Layer 1: Curved spherical perspective dome grid + Layer 2: dual phosphor sweeps
        canvas.save()
        clipPath.reset()
        clipPath.addCircle(cx, cy, gridR, Path.Direction.CW)
        canvas.clipPath(clipPath)

        // Curved latitude ellipses
        gridPaint.strokeWidth = density * 0.72f
        gridPaint.color = HudMath.withAlpha(primaryColor, 0.17f * pDome)
        for (lat in -2..2) {
            val ry = gridR * (0.28f + lat * 0.05f)
            val offY = lat * gridR * 0.24f
            rect.set(cx - gridR * 1.08f, cy + offY - ry, cx + gridR * 1.08f, cy + offY + ry)
            canvas.drawOval(rect, gridPaint)
        }
        // Converging perspective longitude meridians
        for (lon in 0 until 6) {
            val frac = (lon / 5f) * 2f - 1f
            val rx = (gridR * frac).coerceAtLeast(density * 2f)
            rect.set(cx - kotlin.math.abs(rx), cy - gridR, cx + kotlin.math.abs(rx), cy + gridR)
            canvas.drawOval(rect, gridPaint)
        }

        // Primary 360-degree phosphor sweep
        val sweepDeg = (t * beamSpeed) % 360f
        if (pSweep > 0.01f) {
            canvas.save()
            canvas.rotate(sweepDeg, cx, cy)
            sweepPaint.shader = primarySweep
            sweepPaint.alpha = (255 * pSweep * (if (isListening || isSpeaking) 1.0f else 0.78f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, gridR, sweepPaint)
            sweepPaint.shader = null
            beamPaint.strokeWidth = density * 2.2f
            beamPaint.color = HudMath.withAlpha(palette.secondary, 0.94f * pSweep)
            canvas.drawLine(cx, cy, cx + gridR, cy, beamPaint)
            canvas.restore()

            // Secondary slower counter-rotating sector tracker
            val secDeg = (-t * beamSpeed * 0.42f) % 360f
            canvas.save()
            canvas.rotate(secDeg, cx, cy)
            sweepPaint.shader = secondarySweep
            sweepPaint.alpha = (210 * pSweep).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, gridR * 0.78f, sweepPaint)
            sweepPaint.shader = null
            canvas.restore()
        }

        // Real audio-driven expanding concentric sonar waves on SPEAKING / LISTENING
        if (state.audioActive && pSweep > 0.2f) {
            val pulseCount = 2
            for (w in 0 until pulseCount) {
                val ph = ((t * (if (isSpeaking) 1.6f else 1.1f) + w * 0.5f) % 1f)
                val pr = if (isListening) gridR * (1f - ph) else gridR * ph
                ringPaint.strokeWidth = density * (1.2f + amp * 1.4f)
                ringPaint.color = HudMath.withAlpha(palette.secondary, (1f - ph) * amp * 0.55f * pSweep)
                canvas.drawCircle(cx, cy, pr, ringPaint)
            }
        }
        canvas.restore()

        // Crosshair axes
        gridPaint.strokeWidth = density * 0.85f
        gridPaint.color = HudMath.withAlpha(palette.secondary, 0.30f * pDome)
        canvas.drawLine(cx - r * 0.95f * pDome, cy, cx + r * 0.95f * pDome, cy, gridPaint)
        canvas.drawLine(cx, cy - r * 0.95f * pDome, cx, cy + r * 0.95f * pDome, gridPaint)

        // Concentric detection range rings traced progressively during activation
        for (i in 1..4) {
            val rr = gridR * (i / 4f)
            val ringP = HudMath.layerPhase(pDome, (i - 1) * 0.14f, 0.55f + (i - 1) * 0.14f)
            if (ringP <= 0.01f) continue
            ringPaint.strokeWidth = density * (if (i == 4) 1.85f else 0.95f)
            ringPaint.color = HudMath.withAlpha(primaryColor, (if (i == 4) 0.82f else 0.36f) * ringP)
            tempPath.reset()
            tempPath.addCircle(cx, cy, rr, Path.Direction.CW)
            if (ringP < 0.99f) {
                pathMeasure.setPath(tempPath, false)
                partialPath.reset()
                pathMeasure.getSegment(0f, pathMeasure.length * ringP, partialPath, true)
                canvas.drawPath(partialPath, ringPaint)
            } else {
                canvas.drawPath(tempPath, ringPaint)
            }
        }

        // Vernier azimuth compass ticks + cardinal degree brackets
        if (pCompass > 0.01f) {
            val ticks = if (state.isPreview) 24 else 72
            for (i in 0 until ticks) {
                val ang = (i.toFloat() / ticks) * HudMath.TWO_PI
                val cardinal = i % (ticks / 4) == 0
                val major = i % 6 == 0
                val len = density * when { cardinal -> 10f; major -> 6.5f; else -> 2.8f }
                val baseR = gridR + density * 2.5f
                gridPaint.strokeWidth = density * (if (cardinal) 1.9f else if (major) 1.2f else 0.7f)
                gridPaint.color = HudMath.withAlpha(
                    if (cardinal || major) palette.secondary else primaryColor,
                    (if (cardinal) 0.95f else if (major) 0.68f else 0.32f) * pCompass
                )
                canvas.drawLine(
                    cx + cos(ang) * baseR, cy + sin(ang) * baseR,
                    cx + cos(ang) * (baseR + len), cy + sin(ang) * (baseR + len),
                    gridPaint
                )
            }

            // Counter-rotating outer tactical telemetry arcs
            for (i in 0 until 2) {
                val ar = r * (0.95f + i * 0.08f)
                rect.set(cx - ar, cy - ar, cx + ar, cy + ar)
                arcPaint.strokeWidth = density * (if (i == 0) 2.2f else 1.25f)
                arcPaint.color = HudMath.withAlpha(if (i == 0) primaryColor else palette.secondary, (if (isSpeaking) 0.92f else 0.58f) * pCompass)
                val baseStart = (t * (if (i == 0) -28f else 21f) * state.intensity) % 360f
                val span = (if (state.audioActive) 48f + amp * 46f else 44f) * pCompass
                canvas.drawArc(rect, baseStart, span, false, arcPaint)
                canvas.drawArc(rect, baseStart + 180f, span * 0.8f, false, arcPaint)
            }
        }

        // Layer 4: Persistent contact blips + live triangulation vector links
        val activeBlips = HudMath.particleBudget(blipCount, state.quality, state.isPreview)
        var lastLitX = -1f
        var lastLitY = -1f
        for (i in 0 until activeBlips) {
            val ang = blipAngle[i]
            val deg = ((Math.toDegrees(ang.toDouble()).toFloat() % 360f) + 360f) % 360f
            val diff = ((sweepDeg - deg) + 360f) % 360f
            if (diff < 20f) {
                blipEnergy[i] = if (state.audioActive) (0.58f + state.high * 0.42f).coerceAtMost(1f) else 0.28f
            } else {
                blipEnergy[i] = (blipEnergy[i] * 0.965f).coerceAtLeast(0f)
            }
            val e = blipEnergy[i] * pSweep
            if (e > 0.04f) {
                val bx = cx + cos(ang) * gridR * blipR[i]
                val by = cy + sin(ang) * gridR * blipR[i]
                if (lastLitX >= 0f && !state.isPreview && e > 0.18f) {
                    gridPaint.strokeWidth = density * 0.85f
                    gridPaint.color = HudMath.withAlpha(primaryColor, e * 0.36f)
                    canvas.drawLine(lastLitX, lastLitY, bx, by, gridPaint)
                }
                lastLitX = bx; lastLitY = by
                blipPaint.color = HudMath.withAlpha(palette.secondary, e)
                canvas.drawCircle(bx, by, density * (2.0f + e * 2.5f), blipPaint)
                if (state.audioActive && e > 0.42f) {
                    ringPaint.strokeWidth = density * 1.15f
                    ringPaint.color = HudMath.withAlpha(primaryColor, e * 0.72f)
                    canvas.drawCircle(bx, by, density * (5f + (1f - e) * 16f), ringPaint)
                }
            }
        }

        // Layer 3: Dynamic emerging peripheral intelligence panels (full HUD only)
        if (!state.isPreview && pPanels > 0.01f) {
            drawSurveillancePanels(canvas, cx, cy, r, density, t, pPanels, state, primaryColor)
        }

        // Layer 5: Rotating dual-stage target-lock aperture & corner brackets
        if (pLock > 0.01f) {
            val lockR = r * (0.15f + (if (state.audioActive) amp * 0.09f else if (isThinking) 0.024f * sin(t * 4.5f) else 0f) + recoil * 0.08f) *
                (0.55f + 0.45f * pLock)
            val brk = lockR * 0.56f
            ringPaint.strokeWidth = density * 2.2f
            ringPaint.color = HudMath.withAlpha(if (isError) palette.secondary else palette.textPrimary, 0.94f * pLock)
            canvas.save()
            canvas.translate(cx, cy)
            if (isThinking) canvas.rotate(t * 32f)
            drawCorner(canvas, -lockR, -lockR, brk, brk, ringPaint)
            drawCorner(canvas, lockR, -lockR, -brk, brk, ringPaint)
            drawCorner(canvas, -lockR, lockR, brk, -brk, ringPaint)
            drawCorner(canvas, lockR, lockR, -brk, -brk, ringPaint)
            canvas.restore()

            blipPaint.color = HudMath.withAlpha(palette.textPrimary, pLock)
            canvas.drawCircle(cx, cy, density * (3.0f + if (state.audioActive) amp * 5.0f else 0f), blipPaint)
        }
    }

    private fun drawSurveillancePanels(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
        t: Float,
        pPanels: Float,
        state: HudRenderState,
        primaryColor: Int
    ) {
        val slide = (1f - pPanels) * r * 0.20f
        val pw = r * 0.28f
        val ph = r * 0.36f

        // Left oscilloscope panel
        val lx = cx - r * 1.12f - slide
        val ly = cy - ph * 0.5f
        panelPaint.color = HudMath.withAlpha(palette.surface, 0.62f * pPanels)
        gridPaint.strokeWidth = density * 1.0f
        gridPaint.color = HudMath.withAlpha(primaryColor, 0.58f * pPanels)
        canvas.drawRect(lx, ly, lx + pw, ly + ph, panelPaint)
        canvas.drawRect(lx, ly, lx + pw, ly + ph, gridPaint)

        tempPath.reset()
        val wMid = ly + ph * 0.5f
        val wAmp = ph * 0.32f * (if (state.audioActive) state.amplitude else 0.03f)
        for (i in 0..18) {
            val u = i / 18f
            val px = lx + density * 4f + u * (pw - density * 8f)
            val py = wMid + sin(u * 12f + t * 6.5f) * wAmp * sin(u * Math.PI.toFloat())
            if (i == 0) tempPath.moveTo(px, py) else tempPath.lineTo(px, py)
        }
        beamPaint.strokeWidth = density * 1.3f
        beamPaint.color = HudMath.withAlpha(palette.secondary, 0.90f * pPanels)
        canvas.drawPath(tempPath, beamPaint)

        // Right azimuth triangulation bar panel
        val rx = cx + r * 0.84f + slide
        val ry = cy - ph * 0.5f
        canvas.drawRect(rx, ry, rx + pw, ry + ph, panelPaint)
        canvas.drawRect(rx, ry, rx + pw, ry + ph, gridPaint)
        for (row in 0 until 5) {
            val frac = when (row % 3) { 0 -> state.bass; 1 -> state.mid; else -> state.high }
            val barW = (pw - density * 12f) * (if (state.audioActive) frac else 0.08f)
            val by = ry + density * 10f + row * ((ph - density * 20f) / 5f)
            blipPaint.color = HudMath.withAlpha(if (row == 0) palette.secondary else primaryColor, (if (state.audioActive) 0.90f else 0.32f) * pPanels)
            canvas.drawRect(rx + density * 6f, by, rx + density * 6f + barW, by + density * 4.5f, blipPaint)
        }
    }

    private fun drawCorner(canvas: Canvas, x: Float, y: Float, dx: Float, dy: Float, paint: Paint) {
        canvas.drawLine(x, y, x + dx, y, paint)
        canvas.drawLine(x, y, x, y + dy, paint)
    }
}
