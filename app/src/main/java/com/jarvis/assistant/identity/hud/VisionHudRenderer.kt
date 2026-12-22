package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.AIIdentityProfile
import com.jarvis.assistant.identity.AIIdentityState
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * VISION HUD — Advanced Spatial Intelligence Architecture (5 coordinated layers).
 *
 * Layer 1: Luminous pearlescent spatial depth sphere with subtle latitude/longitude meridians.
 * Layer 2: Four independently precessing 3D-inclined orbital gyroscopes traced progressively
 *          via PathMeasure during activation, with luminous twin nodes & velocity trail arcs.
 * Layer 3: Three parallax-floating chamfered analytical planes (4-band harmonic spectrum,
 *          Lissajous phase trace, and neural triad graph) reacting strictly to real audio.
 * Layer 4: Real 3D-projected rotating faceted Mind-Prism octahedron with back-to-front depth
 *          sorting, directional pearl/silver/crimson shading, and inner refracted mind diamond.
 * Layer 5: 48 depth-scaled crystalline orbital motes + staggered reverse-sequence dissolution.
 */
class VisionHudRenderer(profile: AIIdentityProfile) : AIHUDRenderer {

    override val identityId: AIIdentityId = profile.id
    override val palette: AIIdentityPalette = profile.palette

    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val facetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; strokeJoin = Paint.Join.ROUND }
    private val panelFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val panelStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val motePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val orbitPath = Path()
    private val partialPath = Path()
    private val pathMeasure = PathMeasure()
    private val prismPath = Path()
    private val panelPath = Path()
    private val wavePath = Path()
    private val ovalRect = RectF()

    private var auraShader: Shader? = null
    private var coreShader: Shader? = null
    private var panelShader: Shader? = null
    private var cachedR = -1f
    private var cachedCx = 0f
    private var cachedCy = 0f

    // Pre-allocated 3D octahedron vertices (x, y, z) — 6 base vertices for Mind-Prism crystal
    private val baseVx = floatArrayOf(0f, 0f, 0.72f, 0f, -0.72f, 0f)
    private val baseVy = floatArrayOf(-1.18f, 1.18f, 0f, 0f, 0f, 0f)
    private val baseVz = floatArrayOf(0f, 0f, 0f, 0.72f, 0f, -0.72f)
    private val projX = FloatArray(6)
    private val projY = FloatArray(6)
    private val projZ = FloatArray(6)

    // 8 triangular faces of the octahedron (indices into vertices)
    private val fA = intArrayOf(0, 0, 0, 0, 1, 1, 1, 1)
    private val fB = intArrayOf(2, 3, 4, 5, 3, 4, 5, 2)
    private val fC = intArrayOf(3, 4, 5, 2, 2, 3, 4, 5)
    private val faceDepth = FloatArray(8)
    private val faceOrder = IntArray(8) { it }

    // Pre-allocated crystalline dust motes with 3D spherical seeds
    private val maxMotes = 48
    private val mOrbit = FloatArray(maxMotes) { 0.36f + (it % 7) * 0.095f }
    private val mSpeed = FloatArray(maxMotes) { 0.14f + (it % 9) * 0.042f }
    private val mPhase = FloatArray(maxMotes) { it * 2.39996f }
    private val mTilt = FloatArray(maxMotes) { -0.85f + ((it * 19) % 17) / 10f }

    // Pre-allocated analytical neural constellation coordinates
    private val nodeX = floatArrayOf(-0.18f, -0.05f, 0.09f, 0.21f, -0.10f, 0.06f)
    private val nodeY = floatArrayOf(-0.84f, -0.92f, -0.86f, -0.93f, -0.76f, -0.78f)

    override fun onSizeChanged(width: Int, height: Int, density: Float) {
        cachedR = -1f
    }

    private fun ensureShaders(cx: Float, cy: Float, r: Float) {
        if (cachedR == r && cachedCx == cx && cachedCy == cy && auraShader != null) return
        cachedR = r; cachedCx = cx; cachedCy = cy
        auraShader = RadialGradient(
            cx, cy, r * 1.24f,
            intArrayOf(
                HudMath.withAlpha(palette.textPrimary, 0.22f),
                HudMath.withAlpha(palette.primary, 0.14f),
                HudMath.withAlpha(palette.accent, 0.05f),
                0
            ),
            floatArrayOf(0f, 0.30f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
        coreShader = RadialGradient(
            cx, cy, r * 0.38f,
            intArrayOf(
                HudMath.withAlpha(palette.textPrimary, 0.96f),
                HudMath.withAlpha(palette.primary, 0.56f),
                HudMath.withAlpha(palette.accent, 0.32f),
                0
            ),
            floatArrayOf(0f, 0.32f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        panelShader = LinearGradient(
            cx - r, cy - r * 0.4f, cx + r, cy + r * 0.4f,
            intArrayOf(
                HudMath.withAlpha(palette.primary, 0.18f),
                HudMath.withAlpha(palette.surface, 0.58f),
                HudMath.withAlpha(palette.secondary, 0.16f)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas, width: Float, height: Float, density: Float, state: HudRenderState) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val r = min(width, height) * (if (state.isPreview) 0.44f else 0.42f)
        if (r <= 4f) return

        val pSphere = HudMath.stage(state, 0.0f, 0.38f, 0.62f, 1.0f)
        val pOrbits = HudMath.stage(state, 0.14f, 0.66f, 0.30f, 0.85f)
        val pPrism = HudMath.stage(state, 0.24f, 0.82f, 0.18f, 0.72f)
        val pPanels = HudMath.stage(state, 0.48f, 0.96f, 0.0f, 0.42f)
        val pMotes = HudMath.stage(state, 0.36f, 1.0f, 0.08f, 0.58f)
        if (pSphere <= 0.005f && pPrism <= 0.005f && pOrbits <= 0.005f) return

        ensureShaders(cx, cy, r)
        val t = state.timeSec
        val amp = state.amplitude
        val recoil = state.interrupted
        val isError = state.state == AIIdentityState.ERROR
        val isThinking = state.state == AIIdentityState.THINKING
        val isListening = state.state == AIIdentityState.LISTENING
        val isSpeaking = state.state == AIIdentityState.SPEAKING
        val speed = when (state.state) {
            AIIdentityState.THINKING -> 2.05f
            AIIdentityState.SPEAKING -> 1.50f
            AIIdentityState.LISTENING -> 1.18f
            AIIdentityState.ERROR -> 0.55f
            else -> 0.76f
        } * state.intensity

        val mindAccent = if (isError) palette.accent else HudMath.blend(
            palette.primary,
            palette.accent,
            if (isSpeaking) 0.22f + amp * 0.62f else if (isThinking) 0.42f else 0.18f
        )

        // Layer 1: Spatial depth aura + latitude/longitude coordinate sphere
        if (state.quality.enableGlowLayers && pSphere > 0.01f) {
            auraPaint.shader = auraShader
            auraPaint.alpha = (255 * pSphere * (0.78f + amp * 0.32f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * 1.22f, auraPaint)
            auraPaint.shader = null
        }

        if (pSphere > 0.01f) {
            val calR = r * (0.86f + recoil * 0.06f) * (0.78f + 0.22f * pSphere)
            linePaint.strokeWidth = density * 0.75f
            linePaint.color = HudMath.withAlpha(palette.secondary, 0.24f * pSphere)
            canvas.drawCircle(cx, cy, calR, linePaint)

            // Subtle 3D perspective meridian rings inside the coordinate sphere
            if (!state.isPreview) {
                for (m in 0 until 3) {
                    val mAng = t * speed * 0.18f + m * 1.047f
                    val rx = abs(cos(mAng)) * calR
                    linePaint.color = HudMath.withAlpha(palette.secondary, 0.12f * pSphere)
                    ovalRect.set(cx - rx, cy - calR, cx + rx, cy + calR)
                    canvas.drawOval(ovalRect, linePaint)
                }
            }

            // Graduated outer azimuth ticks reacting to real audio
            val tickCount = if (state.isPreview) 18 else 48
            for (i in 0 until tickCount) {
                val a = (i.toFloat() / tickCount) * HudMath.TWO_PI + t * 0.045f * speed
                val major = i % 4 == 0
                val audioKick = if (state.audioActive && major) amp * density * 7f else 0f
                val len = density * (if (major) 8f else 3f) + audioKick
                val rIn = calR - len * 0.35f
                val rOut = calR + len * 0.65f
                linePaint.strokeWidth = density * (if (major) 1.3f else 0.7f)
                linePaint.color = HudMath.withAlpha(
                    if (major && (isListening || isError)) palette.accent else palette.primary,
                    (if (major) 0.62f else 0.24f) * pSphere
                )
                canvas.drawLine(cx + cos(a) * rIn, cy + sin(a) * rIn, cx + cos(a) * rOut, cy + sin(a) * rOut, linePaint)
            }
        }

        // Layer 2: Four precessing 3D-inclined orbital gyroscopes (progressive PathMeasure draw)
        if (pOrbits > 0.01f) {
            for (i in 0 until 4) {
                val localP = HudMath.layerPhase(pOrbits, i * 0.12f, 0.62f + i * 0.12f)
                if (localP <= 0.01f) continue
                val spread = (0.48f + i * 0.125f + recoil * 0.09f + if (isSpeaking) amp * (0.04f + i * 0.012f) else 0f)
                val rx = r * spread
                val ry = rx * (0.28f + i * 0.11f + if (isThinking) 0.07f * sin(t * 2.2f + i) else 0f)
                val tiltDeg = (-36f + i * 38f) + t * speed * (if (i % 2 == 0) 9.5f else -13f)

                canvas.save()
                canvas.translate(cx, cy)
                canvas.rotate(tiltDeg)
                ovalRect.set(-rx, -ry, rx, ry)
                orbitPath.reset()
                orbitPath.addOval(ovalRect, Path.Direction.CW)

                linePaint.strokeWidth = density * (if (i == 1 || i == 2) 1.45f else 0.95f)
                linePaint.color = HudMath.withAlpha(if (i == 3) mindAccent else palette.secondary, (0.30f + i * 0.10f) * localP)
                if (localP < 0.99f) {
                    pathMeasure.setPath(orbitPath, false)
                    partialPath.reset()
                    pathMeasure.getSegment(0f, pathMeasure.length * localP, partialPath, true)
                    canvas.drawPath(partialPath, linePaint)
                } else {
                    canvas.drawPath(orbitPath, linePaint)
                }

                // Velocity-trailed luminous sweep arc
                val arcStart = (t * speed * (if (i % 2 == 0) 56f else -68f) + i * 87f) % 360f
                val arcSpan = if (isSpeaking) 54f + amp * 64f else if (isThinking) 76f else 44f
                linePaint.strokeWidth = density * 2.5f
                linePaint.color = HudMath.withAlpha(if (i == 2) palette.accent else palette.primary, 0.88f * localP)
                canvas.drawArc(ovalRect, arcStart, arcSpan * localP, false, linePaint)

                // Twin phase nodes traveling along each gyroscope
                val headRad = Math.toRadians((arcStart + arcSpan).toDouble())
                val hx = (cos(headRad) * rx).toFloat()
                val hy = (sin(headRad) * ry).toFloat()
                fillPaint.color = HudMath.withAlpha(if (i == 2 || isError) palette.accent else palette.textPrimary, localP)
                canvas.drawCircle(hx, hy, density * (2.6f + amp * 1.8f), fillPaint)
                if (!state.isPreview) {
                    canvas.drawCircle(-hx, -hy, density * 1.6f, fillPaint)
                }
                canvas.restore()
            }
        }

        // Layer 5 (back/front blended): Depth-scaled crystalline motes
        if (pMotes > 0.01f) {
            val count = HudMath.particleBudget(maxMotes, state.quality, state.isPreview)
            for (i in 0 until count) {
                val ang = mPhase[i] + t * mSpeed[i] * speed
                val orbitR = r * (mOrbit[i] + (1f - pMotes) * 0.24f + if (state.audioActive) amp * 0.09f else 0f)
                val px = cx + cos(ang) * orbitR
                val depth = sin(ang + mTilt[i])
                val py = cy + sin(ang) * orbitR * (0.42f + 0.30f * cos(mTilt[i]))
                val scale = 0.55f + 0.45f * (depth * 0.5f + 0.5f)
                val shimmer = 0.32f + 0.68f * ((sin(t * 2.6f + i * 1.9f) + 1f) * 0.5f)
                motePaint.color = HudMath.withAlpha(
                    if (i % 6 == 0) palette.accent else if (i % 2 == 0) palette.textPrimary else palette.secondary,
                    shimmer * scale * pMotes * 0.78f
                )
                val mSize = density * (0.9f + (i % 3) * 0.55f) * scale
                canvas.drawCircle(px, py, mSize, motePaint)
            }
        }

        // Layer 4: Real 3D-projected rotating Mind-Prism octahedron with depth-sorted faces
        if (pPrism > 0.01f) {
            draw3DMindPrism(canvas, cx, cy, r, density, t, speed, pPrism, amp, recoil, isError, state)
        }

        // Layer 3: Floating spatial analytical panels (full HUD only)
        if (!state.isPreview && pPanels > 0.01f) {
            drawAnalyticalPanels(canvas, cx, cy, r, density, t, pPanels, state, mindAccent)
        }

        // Diagnostic hairline cross-lock strictly during ERROR state
        if (isError && pPrism > 0.1f) {
            linePaint.strokeWidth = density * 1.4f
            linePaint.color = HudMath.withAlpha(palette.accent, (0.45f + 0.4f * sin(t * 5f)) * pPrism)
            val er = r * 0.58f
            canvas.drawLine(cx - er, cy - er, cx - er * 0.72f, cy - er * 0.72f, linePaint)
            canvas.drawLine(cx + er, cy - er, cx + er * 0.72f, cy - er * 0.72f, linePaint)
            canvas.drawLine(cx - er, cy + er, cx - er * 0.72f, cy + er * 0.72f, linePaint)
            canvas.drawLine(cx + er, cy + er, cx + er * 0.72f, cy + er * 0.72f, linePaint)
        }
    }

    private fun draw3DMindPrism(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
        t: Float,
        speed: Float,
        pPrism: Float,
        amp: Float,
        recoil: Float,
        isError: Boolean,
        state: HudRenderState
    ) {
        val coreScale = (0.28f + (if (state.audioActive) amp * 0.075f else 0.014f * sin(t * 2.0f))) *
            (0.35f + 0.65f * HudMath.easeOutBack(pPrism, 1.0f)) * (1f - recoil * 0.12f)
        val unit = r * coreScale
        val floatY = if (state.state == AIIdentityState.IDLE) sin(t * 1.55f) * density * 4f else 0f

        if (state.quality.enableGlowLayers) {
            auraPaint.shader = coreShader
            auraPaint.alpha = (230 * pPrism * (0.75f + amp * 0.4f)).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy + floatY, unit * 1.58f, auraPaint)
            auraPaint.shader = null
        }

        val yaw = t * speed * 0.85f
        val pitch = 0.34f + sin(t * speed * 0.48f) * 0.22f
        val cosY = cos(yaw); val sinY = sin(yaw)
        val cosP = cos(pitch); val sinP = sin(pitch)

        for (i in 0 until 6) {
            val x0 = baseVx[i]; val y0 = baseVy[i]; val z0 = baseVz[i]
            val x1 = x0 * cosY + z0 * sinY
            val z1 = -x0 * sinY + z0 * cosY
            val y2 = y0 * cosP - z1 * sinP
            val z2 = y0 * sinP + z1 * cosP
            val persp = 3.2f / (3.2f - z2)
            projX[i] = cx + x1 * unit * persp
            projY[i] = cy + floatY + y2 * unit * persp
            projZ[i] = z2
        }

        // Compute average depth per face and insertion-sort 8 faces back-to-front (zero allocations)
        for (f in 0 until 8) {
            faceDepth[f] = (projZ[fA[f]] + projZ[fB[f]] + projZ[fC[f]]) / 3f
            faceOrder[f] = f
        }
        for (i in 1 until 8) {
            val key = faceOrder[i]
            val keyD = faceDepth[key]
            var j = i - 1
            while (j >= 0 && faceDepth[faceOrder[j]] > keyD) {
                faceOrder[j + 1] = faceOrder[j]
                j--
            }
            faceOrder[j + 1] = key
        }

        for (k in 0 until 8) {
            val f = faceOrder[k]
            val a = fA[f]; val b = fB[f]; val c = fC[f]
            prismPath.reset()
            prismPath.moveTo(projX[a], projY[a])
            prismPath.lineTo(projX[b], projY[b])
            prismPath.lineTo(projX[c], projY[c])
            prismPath.close()

            val depthNorm = ((faceDepth[f] + 1.0f) * 0.5f).coerceIn(0f, 1f)
            val faceColor = when {
                isError && f % 2 == 0 -> HudMath.blend(palette.cardBg, palette.accent, 0.55f + depthNorm * 0.35f)
                f == 1 || f == 6 -> HudMath.blend(palette.secondary, palette.accent, 0.25f + amp * 0.55f)
                f < 4 -> HudMath.blend(palette.secondary, palette.textPrimary, 0.42f + depthNorm * 0.52f)
                else -> HudMath.blend(palette.surface, palette.secondary, 0.35f + depthNorm * 0.45f)
            }
            facetPaint.color = HudMath.withAlpha(faceColor, (0.48f + depthNorm * 0.44f) * pPrism)
            canvas.drawPath(prismPath, facetPaint)

            linePaint.strokeWidth = density * (if (depthNorm > 0.52f) 1.35f else 0.75f)
            linePaint.color = HudMath.withAlpha(palette.primary, (0.38f + depthNorm * 0.58f) * pPrism)
            canvas.drawPath(prismPath, linePaint)
        }

        // Inner refracted mind diamond core
        val ih = unit * (0.42f + amp * 0.20f)
        val iw = unit * (0.28f + amp * 0.14f)
        prismPath.reset()
        prismPath.moveTo(cx, cy + floatY - ih)
        prismPath.lineTo(cx + iw, cy + floatY)
        prismPath.lineTo(cx, cy + floatY + ih)
        prismPath.lineTo(cx - iw, cy + floatY)
        prismPath.close()
        fillPaint.color = HudMath.withAlpha(
            HudMath.blend(palette.textPrimary, palette.accent, if (isError) 0.7f else amp * 0.45f),
            0.94f * pPrism
        )
        canvas.drawPath(prismPath, fillPaint)
    }

    private fun drawAnalyticalPanels(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        density: Float,
        t: Float,
        pPanels: Float,
        state: HudRenderState,
        accentColor: Int
    ) {
        val slide = (1f - pPanels) * r * 0.22f
        val drift = sin(t * 1.15f) * density * 4.5f
        val pw = r * 0.29f
        val ph = r * 0.44f

        // Left floating harmonic spectrum plane
        val lx = cx - r * 1.08f - slide
        val ly = cy - ph * 0.5f + drift
        buildChamferPanel(lx, ly, pw, ph, density * 8f)
        panelFill.shader = panelShader
        panelFill.alpha = (220 * pPanels).toInt().coerceIn(0, 255)
        canvas.drawPath(panelPath, panelFill)
        panelFill.shader = null
        panelStroke.strokeWidth = density * 1.0f
        panelStroke.color = HudMath.withAlpha(palette.secondary, 0.52f * pPanels)
        canvas.drawPath(panelPath, panelStroke)

        val baseLine = ly + ph - density * 10f
        val maxH = ph - density * 24f
        val bw = (pw - density * 18f) / 4f
        for (b in 0 until 4) {
            val e = when (b) { 0 -> state.bass; 1 -> state.mid; 2 -> state.high; else -> state.amplitude }
            val h = if (state.audioActive) (maxH * e).coerceAtLeast(density * 2f) else density * 2f
            val bx = lx + density * 6f + b * (bw + density * 2f)
            fillPaint.color = HudMath.withAlpha(if (b == 2) accentColor else palette.primary, (if (state.audioActive) 0.92f else 0.28f) * pPanels)
            canvas.drawRect(bx, baseLine - h, bx + bw, baseLine, fillPaint)
        }

        // Right floating Lissajous harmonic phase trace
        val rx = cx + r * 0.79f + slide
        val ry = cy - ph * 0.5f - drift
        buildChamferPanel(rx, ry, pw, ph, density * 8f)
        panelFill.shader = panelShader
        panelFill.alpha = (220 * pPanels).toInt().coerceIn(0, 255)
        canvas.drawPath(panelPath, panelFill)
        panelFill.shader = null
        canvas.drawPath(panelPath, panelStroke)

        val lcx = rx + pw * 0.5f
        val lcy = ry + ph * 0.5f
        val lxAmp = pw * 0.34f
        val lyAmp = ph * 0.30f * (0.28f + if (state.audioActive) state.amplitude * 0.72f else 0.12f)
        wavePath.reset()
        for (s in 0..24) {
            val u = (s / 24f) * HudMath.TWO_PI
            val px = lcx + sin(u * 2f + t * 1.4f) * lxAmp
            val py = lcy + sin(u * 3f - t * 1.9f) * lyAmp
            if (s == 0) wavePath.moveTo(px, py) else wavePath.lineTo(px, py)
        }
        linePaint.strokeWidth = density * 1.25f
        linePaint.color = HudMath.withAlpha(if (state.audioActive) accentColor else palette.primary, 0.85f * pPanels)
        canvas.drawPath(wavePath, linePaint)

        // Upper floating neural constellation triad
        for (i in nodeX.indices) {
            val x1 = cx + nodeX[i] * r
            val y1 = cy + nodeY[i] * r - slide * 0.5f
            if (i + 1 < nodeX.size) {
                val x2 = cx + nodeX[i + 1] * r
                val y2 = cy + nodeY[i + 1] * r - slide * 0.5f
                linePaint.strokeWidth = density * 0.85f
                linePaint.color = HudMath.withAlpha(palette.secondary, 0.42f * pPanels)
                canvas.drawLine(x1, y1, x2, y2, linePaint)
            }
            fillPaint.color = HudMath.withAlpha(if (i % 3 == 0) accentColor else palette.textPrimary, (0.65f + 0.35f * sin(t * 2.5f + i)) * pPanels)
            canvas.drawCircle(x1, y1, density * 2.1f, fillPaint)
        }
    }

    private fun buildChamferPanel(x: Float, y: Float, w: Float, h: Float, ch: Float) {
        panelPath.reset()
        panelPath.moveTo(x + ch, y)
        panelPath.lineTo(x + w, y)
        panelPath.lineTo(x + w, y + h - ch)
        panelPath.lineTo(x + w - ch, y + h)
        panelPath.lineTo(x, y + h)
        panelPath.lineTo(x, y + ch)
        panelPath.close()
    }
}
