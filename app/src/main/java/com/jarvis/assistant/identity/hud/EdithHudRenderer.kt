package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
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
 * EDITH HUD: Midnight navy, cyan, and ice blue.
 * Radar-inspired intelligence monitoring suite: spatial coordinate grid, concentric range rings,
 * 360-degree phosphor scanning sweep beam, layered telemetry detection arcs, and target lock blips
 * triggered strictly by real audio transients.
 */
class EdithHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {

    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val blipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()
    private val lockPath = Path()

    private var sweepShader: Shader? = null
    private var bgGlowShader: Shader? = null
    private var cachedR = -1f
    private var cachedCx = 0f
    private var cachedCy = 0f

    // Pre-allocated detection blip coordinates (normalized radius, angle rad, last pulse time)
    private val blipCount = 10
    private val blipR = FloatArray(blipCount) { 0.24f + ((it * 37) % 58) / 100f }
    private val blipAngle = FloatArray(blipCount) { (it * 0.69f) % HudMath.TWO_PI }
    private val blipEnergy = FloatArray(blipCount) { 0f }

    override fun onSizeChanged(width: Int, height: Int, density: Float) {
        cachedR = -1f
    }

    private fun ensureShaders(cx: Float, cy: Float, r: Float) {
        if (cachedR == r && cachedCx == cx && cachedCy == cy && sweepShader != null) return
        cachedR = r; cachedCx = cx; cachedCy = cy
        sweepShader = SweepGradient(
            cx, cy,
            intArrayOf(
                0,
                0,
                HudMath.withAlpha(palette.primary, 0.06f),
                HudMath.withAlpha(palette.primary, 0.34f),
                HudMath.withAlpha(palette.secondary, 0.56f)
            ),
            floatArrayOf(0f, 0.72f, 0.85f, 0.97f, 1f)
        )
        bgGlowShader = RadialGradient(
            cx, cy, r * 1.05f,
            intArrayOf(
                HudMath.withAlpha(palette.accent, 0.22f),
                HudMath.withAlpha(palette.surface, 0.55f),
                0
            ),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = min(width, height) * (if (state.isPreview) 0.45f else 0.43f)
        if (r <= 4f || state.activation <= 0.01f) return
        ensureShaders(cx, cy, r)

        val act = state.activation
        val t = state.timeSec
        val amp = state.amplitude
        val isSpeaking = state.state == AIIdentityState.SPEAKING
        val isListening = state.state == AIIdentityState.LISTENING
        val isThinking = state.state == AIIdentityState.THINKING
        val isError = state.state == AIIdentityState.ERROR
        val beamSpeedDeg = when (state.state) {
            AIIdentityState.THINKING -> 165f
            AIIdentityState.SPEAKING -> 115f
            AIIdentityState.LISTENING -> 85f
            AIIdentityState.ERROR -> 30f
            else -> 58f
        } * state.intensity
        val primaryColor = if (isError) palette.secondary else palette.primary

        // Deep midnight radar disc wash
        if (state.quality.enableGlowLayers) {
            sweepPaint.shader = bgGlowShader
            sweepPaint.alpha = (255 * act).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 1.05f, sweepPaint)
            sweepPaint.shader = null
        }

        // Grid-based spatial lattice clipped cleanly to outer radar ring
        val gridR = r * 0.88f * act
        canvas.save()
        lockPath.reset()
        lockPath.addCircle(cx, cy, gridR, Path.Direction.CW)
        canvas.clipPath(lockPath)

        val step = (gridR / (if (state.isPreview) 3.5f else 5f)).coerceAtLeast(density * 14f)
        gridPaint.strokeWidth = density * 0.7f
        gridPaint.color = HudMath.withAlpha(primaryColor, 0.16f * act)
        var gx = cx - gridR
        while (gx <= cx + gridR) {
            canvas.drawLine(gx, cy - gridR, gx, cy + gridR, gridPaint)
            gx += step
        }
        var gy = cy - gridR
        while (gy <= cy + gridR) {
            canvas.drawLine(cx - gridR, gy, cx + gridR, gy, gridPaint)
            gy += step
        }

        // Rotating radar sweep phosphor sector
        val sweepDeg = (t * beamSpeedDeg) % 360f
        canvas.save()
        canvas.rotate(sweepDeg, cx, cy)
        sweepPaint.shader = sweepShader
        sweepPaint.alpha = (255 * act * (if (isListening || isSpeaking) 1.0f else 0.72f)).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, gridR, sweepPaint)
        sweepPaint.shader = null
        // Crisp leading beam ray
        beamPaint.strokeWidth = density * 2.0f
        beamPaint.color = HudMath.withAlpha(palette.secondary, 0.92f * act)
        canvas.drawLine(cx, cy, cx + gridR, cy, beamPaint)
        canvas.restore()
        canvas.restore()

        // Crosshair axes
        gridPaint.strokeWidth = density * 0.85f
        gridPaint.color = HudMath.withAlpha(palette.secondary, 0.30f * act)
        canvas.drawLine(cx - r * 0.96f * act, cy, cx + r * 0.96f * act, cy, gridPaint)
        canvas.drawLine(cx, cy - r * 0.96f * act, cx, cy + r * 0.96f * act, gridPaint)

        // Concentric detection range rings
        for (i in 1..4) {
            val rr = gridR * (i / 4f)
            ringPaint.strokeWidth = density * (if (i == 4) 1.8f else 0.95f)
            ringPaint.color = HudMath.withAlpha(primaryColor, (if (i == 4) 0.78f else 0.34f) * act)
            canvas.drawCircle(cx, cy, rr, ringPaint)
        }

        // Compass azimuth degree ticks around the perimeter
        val ticks = if (state.isPreview) 24 else 60
        for (i in 0 until ticks) {
            val ang = (i.toFloat() / ticks) * HudMath.TWO_PI
            val major = i % 5 == 0
            val len = density * (if (major) 7.5f else 3f)
            val baseR = gridR + density * 2f
            gridPaint.strokeWidth = density * (if (major) 1.3f else 0.75f)
            gridPaint.color = HudMath.withAlpha(if (major) palette.secondary else primaryColor, (if (major) 0.75f else 0.35f) * act)
            canvas.drawLine(
                cx + cos(ang) * baseR,
                cy + sin(ang) * baseR,
                cx + cos(ang) * (baseR + len),
                cy + sin(ang) * (baseR + len),
                gridPaint
            )
        }

        // Layered counter-rotating intelligence telemetry arcs outside the range grid
        val arcRadii = floatArrayOf(0.95f, 1.03f)
        for (i in arcRadii.indices) {
            val ar = r * arcRadii[i] * act
            rect.set(cx - ar, cy - ar, cx + ar, cy + ar)
            arcPaint.strokeWidth = density * (if (i == 0) 2.2f else 1.3f)
            arcPaint.color = HudMath.withAlpha(if (i == 0) primaryColor else palette.secondary, (if (isSpeaking) 0.9f else 0.56f) * act)
            val baseStart = (t * (if (i == 0) -26f else 19f) * state.intensity) % 360f
            val span = if (state.audioActive) 52f + amp * 42f else 46f
            canvas.drawArc(rect, baseStart, span, false, arcPaint)
            canvas.drawArc(rect, baseStart + 180f, span * 0.85f, false, arcPaint)
        }

        // Real audio-driven target ping blips inside radar
        val activeBlips = HudMath.particleBudget(blipCount, state.quality, state.isPreview)
        for (i in 0 until activeBlips) {
            val ang = blipAngle[i]
            val deg = ((Math.toDegrees(ang.toDouble()).toFloat() % 360f) + 360f) % 360f
            val diff = ((sweepDeg - deg) + 360f) % 360f
            if (diff < 18f) {
                // Only light up strongly on real audio energy; quiet subtle scan dot otherwise
                blipEnergy[i] = if (state.audioActive) (0.55f + state.high * 0.45f).coerceAtMost(1f) else 0.24f
            } else {
                blipEnergy[i] = (blipEnergy[i] * 0.96f).coerceAtLeast(0f)
            }
            val e = blipEnergy[i]
            if (e > 0.04f) {
                val bx = cx + cos(ang) * gridR * blipR[i]
                val by = cy + sin(ang) * gridR * blipR[i]
                blipPaint.color = HudMath.withAlpha(palette.secondary, e * act)
                canvas.drawCircle(bx, by, density * (2.0f + e * 2.4f), blipPaint)
                if (state.audioActive && e > 0.45f) {
                    ringPaint.strokeWidth = density * 1.1f
                    ringPaint.color = HudMath.withAlpha(primaryColor, e * 0.7f * act)
                    canvas.drawCircle(bx, by, density * (5f + (1f - e) * 14f), ringPaint)
                }
            }
        }

        // Center target-lock reticle responding directly to real audio RMS
        val lockR = r * act * (0.14f + (if (state.audioActive) amp * 0.09f else if (isThinking) 0.025f * sin(t * 4f) else 0f))
        ringPaint.strokeWidth = density * 2.1f
        ringPaint.color = HudMath.withAlpha(palette.secondary, 0.94f * act)
        val brk = lockR * 0.55f
        // Four crisp corner lock brackets
        drawCorner(canvas, cx - lockR, cy - lockR, brk, brk, ringPaint)
        drawCorner(canvas, cx + lockR, cy - lockR, -brk, brk, ringPaint)
        drawCorner(canvas, cx - lockR, cy + lockR, brk, -brk, ringPaint)
        drawCorner(canvas, cx + lockR, cy + lockR, -brk, -brk, ringPaint)

        // Center ice-blue pinpoint core
        blipPaint.color = HudMath.withAlpha(palette.textPrimary, act)
        canvas.drawCircle(cx, cy, density * (3.2f + (if (state.audioActive) amp * 5.2f else 0f)), blipPaint)
    }

    private fun drawCorner(canvas: Canvas, x: Float, y: Float, dx: Float, dy: Float, paint: Paint) {
        canvas.drawLine(x, y, x + dx, y, paint)
        canvas.drawLine(x, y, x, y + dy, paint)
    }
}
