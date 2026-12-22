package com.jarvis.assistant.identity.hud

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityPalette
import com.jarvis.assistant.identity.HudQuality
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-3D depth-sorted foreground & background volumetric wrapper drawn around every identity HUD.
 *
 * Architecture:
 * - [drawBackLayer] renders depth < 0 geometry behind the core Camera-tilted [AIHUDRenderer].
 * - [drawFrontLayer] renders depth >= 0 geometry, specular lens reflections, magnetic symbiote
 *   filaments, and expanding 3D shockwave rings in front of the core HUD — producing true occlusion!
 * - Zero allocations in draw paths; every buffer, Paint, Path, and vertex table is pre-allocated.
 * - 100% theme-synchronized via [AIIdentityPalette]; zero static hex color codes.
 */
class HudDepthOverlay3D(
    private var identityId: AIIdentityId,
    private var palette: AIIdentityPalette
) {
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()
    private val pA = FloatArray(4)
    private val pB = FloatArray(4)
    private val pC = FloatArray(4)
    private val pD = FloatArray(4)

    // Pre-allocated octahedron vertices/edges (VISION)
    private val octVerts = floatArrayOf(
        0f, -1.08f, 0f,
        0f, 1.08f, 0f,
        1.02f, 0f, 0f,
        -1.02f, 0f, 0f,
        0f, 0f, 1.02f,
        0f, 0f, -1.02f
    )
    private val octEdges = intArrayOf(
        0, 2, 0, 3, 0, 4, 0, 5,
        1, 2, 1, 3, 1, 4, 1, 5,
        2, 4, 4, 3, 3, 5, 5, 2
    )

    // Pre-allocated beveled containment cube vertices/edges (ARES / K2)
    private val cubeVerts = FloatArray(8 * 3)
    private val cubeEdges = intArrayOf(
        0, 1, 1, 2, 2, 3, 3, 0,
        4, 5, 5, 6, 6, 7, 7, 4,
        0, 4, 1, 5, 2, 6, 3, 7
    )

    // Pre-allocated 3D magnetic particle swarm (VENOM & orbital sparks)
    private val swarmCount = 26
    private val swarmPos = FloatArray(swarmCount * 3)
    private val swarmVel = FloatArray(swarmCount * 3)
    private val swarmProj = FloatArray(swarmCount * 4)
    private var swarmInitialized = false

    // Reusable specular radial shader cache
    private var cachedSpecRadius = -1f
    private var cachedSpecColor = 0
    private var specShader: RadialGradient? = null

    init {
        val s = 0.72f
        val coords = floatArrayOf(
            -s, -s, -s,  s, -s, -s,  s, s, -s, -s, s, -s,
            -s, -s,  s,  s, -s,  s,  s, s,  s, -s, s,  s
        )
        coords.copyInto(cubeVerts)
        seedSwarm()
    }

    fun setIdentity(id: AIIdentityId, pal: AIIdentityPalette) {
        identityId = id
        palette = pal
        cachedSpecColor = 0
        seedSwarm()
    }

    private fun seedSwarm() {
        val golden = 2.3999632f
        for (i in 0 until swarmCount) {
            val t = (i + 0.5f) / swarmCount.toFloat()
            val y = 1f - 2f * t
            val rLat = sqrt((1f - y * y).coerceAtLeast(0f))
            val phi = golden * i
            val shell = 0.78f + (i % 4) * 0.10f
            swarmPos[i * 3] = cos(phi) * rLat * shell
            swarmPos[i * 3 + 1] = y * shell
            swarmPos[i * 3 + 2] = sin(phi) * rLat * shell
            swarmVel[i * 3] = 0f
            swarmVel[i * 3 + 1] = 0f
            swarmVel[i * 3 + 2] = 0f
        }
        swarmInitialized = true
    }

    /** Steps real 3D magnetic particle physics for interactive swarms. */
    fun stepParticles(dtSec: Float, engine: HudPhysics3DEngine, timeSec: Float) {
        if (!swarmInitialized || identityId != AIIdentityId.VENOM) return
        val dt = dtSec.coerceIn(0.002f, 0.04f)
        val golden = 2.3999632f
        val tx = engine.touchX * 1.15f
        val ty = engine.touchY * 1.15f
        val attract = engine.touchStrength

        for (i in 0 until swarmCount) {
            val idx = i * 3
            val t = (i + 0.5f) / swarmCount.toFloat()
            val baseY = 1f - 2f * t
            val rLat = sqrt((1f - baseY * baseY).coerceAtLeast(0f))
            val phi = golden * i + timeSec * (0.45f + (i % 3) * 0.18f)
            val shell = 0.80f + 0.14f * sin(timeSec * 1.3f + i)

            val restX = cos(phi) * rLat * shell
            val restY = baseY * shell
            val restZ = sin(phi) * rLat * shell

            var px = swarmPos[idx]
            var py = swarmPos[idx + 1]
            var pz = swarmPos[idx + 2]
            var vx = swarmVel[idx]
            var vy = swarmVel[idx + 1]
            var vz = swarmVel[idx + 2]

            // Spring back to rotating orbital shell
            vx += (restX - px) * 14f * dt
            vy += (restY - py) * 14f * dt
            vz += (restZ - pz) * 14f * dt

            // Magnetic finger attraction force (inverse-square clamped)
            if (attract > 0.02f) {
                val dx = tx - px
                val dy = ty - py
                val dz = 0.45f - pz
                val d2 = (dx * dx + dy * dy + dz * dz).coerceAtLeast(0.08f)
                val f = (attract * 5.8f / d2).coerceAtMost(24f)
                vx += dx * f * dt
                vy += dy * f * dt
                vz += dz * f * dt
            }

            // Viscous damping
            val damp = (1f - 4.8f * dt).coerceIn(0.65f, 0.99f)
            vx *= damp; vy *= damp; vz *= damp
            px += vx * dt; py += vy * dt; pz += vz * dt

            swarmPos[idx] = px; swarmPos[idx + 1] = py; swarmPos[idx + 2] = pz
            swarmVel[idx] = vx; swarmVel[idx + 1] = vy; swarmVel[idx + 2] = vz
        }
    }

    fun drawBackLayer(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        density: Float,
        engine: HudPhysics3DEngine,
        state: HudRenderState
    ) {
        drawDepthPass(canvas, cx, cy, radius, density, engine, state, frontPass = false)
    }

    fun drawFrontLayer(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        density: Float,
        engine: HudPhysics3DEngine,
        state: HudRenderState
    ) {
        drawDepthPass(canvas, cx, cy, radius, density, engine, state, frontPass = true)
        drawShockwaves(canvas, cx, cy, radius, density, engine, state)
        drawSpecularGloss(canvas, cx, cy, radius, engine, state)
    }

    private fun drawDepthPass(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        density: Float,
        engine: HudPhysics3DEngine,
        state: HudRenderState,
        frontPass: Boolean
    ) {
        val env = state.activation * (1f - state.deactivation)
        if (env <= 0.02f) return
        val audioBoost = if (state.audioActive) 1f + state.bass * 0.14f else 1f
        val r = radius * 0.86f * audioBoost
        val t = state.timeSec
        val highRes = state.quality != HudQuality.PERFORMANCE && !state.isPreview

        when (identityId) {
            AIIdentityId.VISION -> drawOctahedralCage(canvas, cx, cy, r, density, engine, t, env, frontPass, highRes)
            AIIdentityId.EDITH -> drawGeodesicGlobe(canvas, cx, cy, r, density, engine, t, env, frontPass, highRes)
            AIIdentityId.ARES -> drawArmoredReactorCage(canvas, cx, cy, r, density, engine, t, env, frontPass, highRes)
            AIIdentityId.FRIDAY -> drawLiquidHelix(canvas, cx, cy, r, density, engine, t, env, frontPass, highRes)
            AIIdentityId.K2 -> drawMachinedGyroCage(canvas, cx, cy, r, density, engine, t, env, frontPass, highRes)
            AIIdentityId.HAL -> drawOpticalLensRim(canvas, cx, cy, r, density, engine, t, env, frontPass)
            AIIdentityId.VENOM -> drawMagneticSwarm(canvas, cx, cy, r, density, engine, env, frontPass, highRes)
            else -> drawArcGimbalTorus(canvas, cx, cy, r, density, engine, t, env, frontPass, highRes)
        }
    }

    /** JARVIS / ULTRON / KYRAA: dual 3D orthogonal meridian gimbal rings + orbiting depth-sorted nodes. */
    private fun drawArcGimbalTorus(
        canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float,
        engine: HudPhysics3DEngine, t: Float, env: Float, frontPass: Boolean, highRes: Boolean
    ) {
        val segs = if (highRes) 28 else 16
        val a1 = t * (if (identityId == AIIdentityId.ULTRON) 0.85f else 0.52f)
        draw3DRingPass(canvas, cx, cy, r * 1.02f, d, engine, tiltX = 1.05f, spinY = a1, segs = segs, palette.primary, env * 0.52f, frontPass)
        draw3DRingPass(canvas, cx, cy, r * 0.88f, d, engine, tiltX = -0.78f, spinY = -a1 * 1.35f, segs = segs, palette.secondary, env * 0.42f, frontPass)

        val nodes = if (highRes) 10 else 6
        for (i in 0 until nodes) {
            val phi = HudMath.TWO_PI * i / nodes + a1 * 0.7f
            val x = cos(phi) * 1.02f
            val z = sin(phi) * 1.02f
            val y = sin(phi * 2f + t) * 0.34f
            engine.project(x, y, z, cx, cy, r, pA)
            if ((pA[3] >= 0f) != frontPass) continue
            val depthA = if (frontPass) 0.82f else 0.28f
            fillPaint.color = HudMath.withAlpha(if (i % 2 == 0) palette.secondary else palette.primary, env * depthA)
            canvas.drawCircle(pA[0], pA[1], (2.2f + pA[2] * 1.6f) * d, fillPaint)
        }
    }

    /** VISION: 3D faceted crystalline octahedron shell with normal-dot-light shading + golden orbit. */
    private fun drawOctahedralCage(
        canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float,
        engine: HudPhysics3DEngine, t: Float, env: Float, frontPass: Boolean, highRes: Boolean
    ) {
        val spin = t * 0.42f
        val cs = cos(spin); val ss = sin(spin)
        val cTilt = cos(0.32f); val sTilt = sin(0.32f)

        linePaint.strokeWidth = 1.35f * d
        var e = 0
        while (e < octEdges.size) {
            val iA = octEdges[e] * 3
            val iB = octEdges[e + 1] * 3
            projectSpin(octVerts[iA], octVerts[iA + 1], octVerts[iA + 2], cs, ss, cTilt, sTilt, cx, cy, r, engine, pA)
            projectSpin(octVerts[iB], octVerts[iB + 1], octVerts[iB + 2], cs, ss, cTilt, sTilt, cx, cy, r, engine, pB)
            val midZ = (pA[3] + pB[3]) * 0.5f
            if ((midZ >= 0f) == frontPass) {
                val spec = engine.specularIntensity((octVerts[iA] + octVerts[iB]) * 0.5f, (octVerts[iA + 1] + octVerts[iB + 1]) * 0.5f, (octVerts[iA + 2] + octVerts[iB + 2]) * 0.5f)
                val alpha = env * (if (frontPass) 0.42f + spec * 0.48f else 0.16f)
                linePaint.color = HudMath.withAlpha(HudMath.blend(palette.secondary, palette.textPrimary, spec), alpha)
                canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
            }
            e += 2
        }
        if (frontPass) {
            // Luminous vertex gems on the front crystal vertices
            for (v in 0 until 6) {
                val iv = v * 3
                projectSpin(octVerts[iv], octVerts[iv + 1], octVerts[iv + 2], cs, ss, cTilt, sTilt, cx, cy, r, engine, pA)
                if (pA[3] < 0f) continue
                fillPaint.color = HudMath.withAlpha(if (v < 2) palette.accent else palette.textPrimary, env * 0.88f)
                canvas.drawCircle(pA[0], pA[1], (2.6f * pA[2]) * d, fillPaint)
            }
        }
        if (highRes) {
            draw3DRingPass(canvas, cx, cy, r * 1.12f, d, engine, tiltX = 1.24f, spinY = -spin * 1.4f, segs = 24, palette.accent, env * 0.28f, frontPass)
        }
    }

    /** EDITH: 3D satellite globe wireframe with tilted scanning meridian & orbital lock beacons. */
    private fun drawGeodesicGlobe(
        canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float,
        engine: HudPhysics3DEngine, t: Float, env: Float, frontPass: Boolean, highRes: Boolean
    ) {
        val segs = if (highRes) 26 else 16
        val scanSpin = t * 0.65f
        // Equatorial + polar tactical latitude rings
        draw3DRingPass(canvas, cx, cy, r * 0.98f, d, engine, tiltX = 0.0f, spinY = scanSpin, segs = segs, palette.primary, env * 0.45f, frontPass)
        draw3DRingPass(canvas, cx, cy, r * 0.98f, d, engine, tiltX = 1.57f, spinY = scanSpin * 0.8f, segs = segs, palette.secondary, env * 0.34f, frontPass)
        draw3DRingPass(canvas, cx, cy, r * 0.98f, d, engine, tiltX = 1.57f, spinY = scanSpin * 0.8f + 1.047f, segs = segs, palette.primary, env * 0.28f, frontPass)

        // 5 tracking lock beacons on spherical shell
        val count = if (highRes) 5 else 3
        for (i in 0 until count) {
            val lon = scanSpin * 1.1f + i * (HudMath.TWO_PI / count)
            val lat = -0.55f + (i % 3) * 0.55f
            val x = cos(lat) * cos(lon) * 0.98f
            val y = sin(lat) * 0.98f
            val z = cos(lat) * sin(lon) * 0.98f
            engine.project(x, y, z, cx, cy, r, pA)
            if ((pA[3] >= 0f) != frontPass) continue
            val rad = (2.8f + (if (frontPass) 1.4f else 0f)) * d
            fillPaint.color = HudMath.withAlpha(palette.primary, env * (if (frontPass) 0.92f else 0.24f))
            canvas.drawCircle(pA[0], pA[1], rad * 0.55f, fillPaint)
            linePaint.strokeWidth = 1.1f * d
            linePaint.color = HudMath.withAlpha(palette.secondary, env * (if (frontPass) 0.65f else 0.16f))
            canvas.drawCircle(pA[0], pA[1], rad * 1.5f, linePaint)
        }
    }

    /** ARES: counter-rotating beveled armored cube cage with glowing pylon corners. */
    private fun drawArmoredReactorCage(
        canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float,
        engine: HudPhysics3DEngine, t: Float, env: Float, frontPass: Boolean, highRes: Boolean
    ) {
        val spin = t * 0.58f
        val cs = cos(spin); val ss = sin(spin)
        val cT = cos(0.45f); val sT = sin(0.45f)
        linePaint.strokeWidth = (if (frontPass) 2.1f else 1.2f) * d

        var e = 0
        while (e < cubeEdges.size) {
            val iA = cubeEdges[e] * 3
            val iB = cubeEdges[e + 1] * 3
            projectSpin(cubeVerts[iA], cubeVerts[iA + 1], cubeVerts[iA + 2], cs, ss, cT, sT, cx, cy, r, engine, pA)
            projectSpin(cubeVerts[iB], cubeVerts[iB + 1], cubeVerts[iB + 2], cs, ss, cT, sT, cx, cy, r, engine, pB)
            val midZ = (pA[3] + pB[3]) * 0.5f
            if ((midZ >= 0f) == frontPass) {
                linePaint.color = HudMath.withAlpha(if (frontPass) palette.primary else palette.accent, env * (if (frontPass) 0.62f else 0.22f))
                canvas.drawLine(pA[0], pA[1], pB[0], pB[1], linePaint)
            }
            e += 2
        }
        if (frontPass && highRes) {
            for (v in 0 until 8) {
                val iv = v * 3
                projectSpin(cubeVerts[iv], cubeVerts[iv + 1], cubeVerts[iv + 2], cs, ss, cT, sT, cx, cy, r, engine, pA)
                if (pA[3] < 0f) continue
                fillPaint.color = HudMath.withAlpha(palette.secondary, env * 0.9f)
                canvas.drawRect(pA[0] - 2.6f * d, pA[1] - 2.6f * d, pA[0] + 2.6f * d, pA[1] + 2.6f * d, fillPaint)
            }
        }
    }

    /** FRIDAY: twin 3D Lissajous liquid-glass caustic ribbons + gliding pearl beads. */
    private fun drawLiquidHelix(
        canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float,
        engine: HudPhysics3DEngine, t: Float, env: Float, frontPass: Boolean, highRes: Boolean
    ) {
        val segs = if (highRes) 34 else 20
        val colA = palette.primary
        val colB = palette.secondary
        linePaint.strokeWidth = (if (frontPass) 2.4f else 1.4f) * d
        for (strand in 0..1) {
            val phaseOffset = if (strand == 0) 0f else PI.toFloat()
            val col = if (strand == 0) colA else colB
            var hasPrev = false
            var px = 0f; var py = 0f
            for (i in 0..segs) {
                val u = i.toFloat() / segs.toFloat()
                val a = u * HudMath.TWO_PI + t * 0.7f
                val x = cos(a + phaseOffset) * 0.96f
                val y = sin(a * 2f + phaseOffset) * 0.52f
                val z = sin(a + phaseOffset) * 0.96f
                engine.project(x, y, z, cx, cy, r, pA)
                val inPass = (pA[3] >= 0f) == frontPass
                if (hasPrev && inPass) {
                    val alpha = env * (if (frontPass) 0.52f else 0.16f)
                    linePaint.color = HudMath.withAlpha(col, alpha)
                    canvas.drawLine(px, py, pA[0], pA[1], linePaint)
                }
                px = pA[0]; py = pA[1]; hasPrev = true

                if (frontPass && i % 7 == 0 && pA[3] >= 0f) {
                    fillPaint.color = HudMath.withAlpha(palette.accent, env * 0.85f)
                    canvas.drawCircle(pA[0], pA[1], (2.8f * pA[2]) * d, fillPaint)
                }
            }
        }
    }

    /** K2: stepped mechanical twin-axis servo gyro frame with bolted axles. */
    private fun drawMachinedGyroCage(
        canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float,
        engine: HudPhysics3DEngine, t: Float, env: Float, frontPass: Boolean, highRes: Boolean
    ) {
        val stepped = HudMath.servoStep((t * 0.11f) % 1f, 12) * HudMath.TWO_PI
        val segs = if (highRes) 24 else 12
        draw3DRingPass(canvas, cx, cy, r * 1.00f, d, engine, tiltX = 0.62f, spinY = stepped, segs = segs, palette.primary, env * 0.56f, frontPass)
        draw3DRingPass(canvas, cx, cy, r * 0.78f, d, engine, tiltX = -0.95f, spinY = -stepped, segs = segs, palette.secondary, env * 0.42f, frontPass)

        // Four rigid axle bolts on the outer stepped ring
        for (k in 0 until 4) {
            val phi = stepped + k * (PI.toFloat() * 0.5f)
            engine.project(cos(phi) * 1.00f, sin(phi) * 0.42f, sin(phi) * 0.90f, cx, cy, r, pA)
            if ((pA[3] >= 0f) != frontPass) continue
            fillPaint.color = HudMath.withAlpha(palette.primary, env * (if (frontPass) 0.9f else 0.25f))
            canvas.drawCircle(pA[0], pA[1], 3.0f * d * pA[2], fillPaint)
        }
    }

    /** HAL: restrained spherical glass optical dome rim + subtle depth rings. */
    private fun drawOpticalLensRim(
        canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float,
        engine: HudPhysics3DEngine, t: Float, env: Float, frontPass: Boolean
    ) {
        draw3DRingPass(canvas, cx, cy, r * 0.96f, d, engine, tiltX = 0.08f, spinY = t * 0.12f, segs = 28, palette.secondary, env * (if (frontPass) 0.36f else 0.14f), frontPass)
        if (frontPass) {
            // Subtle curved optical lens meniscus arc tracking virtual light angle
            val sweepStart = Math.toDegrees(kotlin.math.atan2(engine.lightY.toDouble(), engine.lightX.toDouble())).toFloat() - 36f
            linePaint.strokeWidth = 2.6f * d
            linePaint.color = HudMath.withAlpha(palette.textPrimary, env * 0.34f)
            val lr = r * 0.76f
            canvas.drawArc(cx - lr, cy - lr, cx + lr, cy + lr, sweepStart, 72f, false, linePaint)
        }
    }

    /** VENOM: real 3D magnetic particle swarm with dynamic arterial connective filaments. */
    private fun drawMagneticSwarm(
        canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float,
        engine: HudPhysics3DEngine, env: Float, frontPass: Boolean, highRes: Boolean
    ) {
        val count = if (highRes) swarmCount else 14
        for (i in 0 until count) {
            val idx = i * 3
            engine.project(swarmPos[idx], swarmPos[idx + 1], swarmPos[idx + 2], cx, cy, r, pA)
            val base = i * 4
            swarmProj[base] = pA[0]; swarmProj[base + 1] = pA[1]; swarmProj[base + 2] = pA[2]; swarmProj[base + 3] = pA[3]
        }

        val maxLinkDistSq = (r * 0.56f) * (r * 0.56f)
        linePaint.strokeWidth = (if (frontPass) 1.55f else 0.95f) * d
        for (i in 0 until count) {
            val bi = i * 4
            if ((swarmProj[bi + 3] >= 0f) != frontPass) continue
            val ix = swarmProj[bi]; val iy = swarmProj[bi + 1]
            // Link neighboring nodes within threshold
            for (j in i + 1 until count) {
                val bj = j * 4
                val dx = swarmProj[bj] - ix; val dy = swarmProj[bj + 1] - iy
                val d2 = dx * dx + dy * dy
                if (d2 < maxLinkDistSq) {
                    val closeness = 1f - d2 / maxLinkDistSq
                    val col = if (closeness > 0.55f) palette.secondary else palette.primary
                    linePaint.color = HudMath.withAlpha(col, env * closeness * (if (frontPass) 0.58f else 0.22f))
                    canvas.drawLine(ix, iy, swarmProj[bj], swarmProj[bj + 1], linePaint)
                }
            }
            // Pull live tendril filament toward user's active fingertip
            if (frontPass && engine.touchStrength > 0.08f && i % 2 == 0) {
                val fx = cx + engine.touchX * r
                val fy = cy + engine.touchY * r
                linePaint.color = HudMath.withAlpha(palette.accent, env * engine.touchStrength * 0.44f)
                canvas.drawLine(ix, iy, fx, fy, linePaint)
            }
            fillPaint.color = HudMath.withAlpha(if (i % 3 == 0) palette.secondary else palette.primary, env * (if (frontPass) 0.92f else 0.28f))
            canvas.drawCircle(ix, iy, (2.2f * swarmProj[bi + 2]) * d, fillPaint)
        }
    }

    private fun draw3DRingPass(
        canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float,
        engine: HudPhysics3DEngine, tiltX: Float, spinY: Float, segs: Int,
        color: Int, alpha: Float, frontPass: Boolean
    ) {
        val cT = cos(tiltX); val sT = sin(tiltX)
        val cY = cos(spinY); val sY = sin(spinY)
        linePaint.strokeWidth = (if (frontPass) 1.5f else 0.9f) * d
        var prevX = 0f; var prevY = 0f; var prevZ = 0f; var hasPrev = false
        for (i in 0..segs) {
            val phi = HudMath.TWO_PI * i / segs
            val lx = cos(phi); val lz = sin(phi)
            // tilt X
            val ty = -lz * sT
            val tz = lz * cT
            // spin Y
            val wx = lx * cY + tz * sY
            val wz = -lx * sY + tz * cY
            engine.project(wx, ty, wz, cx, cy, r, pA)
            if (hasPrev && ((pA[3] + prevZ) * 0.5f >= 0f) == frontPass) {
                linePaint.color = HudMath.withAlpha(color, alpha * (if (frontPass) 1f else 0.45f))
                canvas.drawLine(prevX, prevY, pA[0], pA[1], linePaint)
            }
            prevX = pA[0]; prevY = pA[1]; prevZ = pA[3]; hasPrev = true
        }
    }

    private fun projectSpin(
        x: Float, y: Float, z: Float,
        cs: Float, ss: Float, cT: Float, sT: Float,
        cx: Float, cy: Float, r: Float,
        engine: HudPhysics3DEngine, out: FloatArray
    ) {
        val rx = x * cs + z * ss
        val rz = -x * ss + z * cs
        val ry = y * cT - rz * sT
        val wz = y * sT + rz * cT
        engine.project(rx, ry, wz, cx, cy, r, out)
    }

    private fun drawShockwaves(
        canvas: Canvas, cx: Float, cy: Float, radius: Float, d: Float,
        engine: HudPhysics3DEngine, state: HudRenderState
    ) {
        val profile = Physics3DProfile.forIdentity(identityId)
        for (w in engine.waves) {
            if (!w.active) continue
            val norm = (w.ageSec / profile.waveDecaySec).coerceIn(0f, 1f)
            val eased = HudMath.easeOutCubic(norm)
            val alpha = (1f - eased) * w.strength * 0.65f * state.activation
            if (alpha <= 0.01f) continue
            val wx = cx + w.originX * radius * 0.45f
            val wy = cy + w.originY * radius * 0.45f
            val wr = (0.14f + eased * 1.15f) * radius
            linePaint.strokeWidth = (3.6f * (1f - eased * 0.72f)) * d
            linePaint.color = HudMath.withAlpha(palette.primary, alpha)
            canvas.drawCircle(wx, wy, wr, linePaint)
            if (eased < 0.7f) {
                linePaint.strokeWidth = 1.1f * d
                linePaint.color = HudMath.withAlpha(palette.textPrimary, alpha * 0.55f)
                canvas.drawCircle(wx, wy, wr * 0.86f, linePaint)
            }
        }
    }

    private fun drawSpecularGloss(
        canvas: Canvas, cx: Float, cy: Float, radius: Float,
        engine: HudPhysics3DEngine, state: HudRenderState
    ) {
        val env = state.activation * (1f - state.deactivation)
        if (env <= 0.05f || state.isPreview) return
        val gx = cx + engine.lightX * radius * 0.36f
        val gy = cy + engine.lightY * radius * 0.36f
        val gr = radius * 0.48f
        val specColor = palette.textPrimary
        if (specShader == null || kotlin.math.abs(gr - cachedSpecRadius) > 1f || specColor != cachedSpecColor) {
            cachedSpecRadius = gr
            cachedSpecColor = specColor
            specShader = RadialGradient(
                0f, 0f, gr.coerceAtLeast(1f),
                intArrayOf(HudMath.withAlpha(specColor, 0.22f), 0),
                null, Shader.TileMode.CLAMP
            )
        }
        val audioBoost = if (state.audioActive) 0.14f + state.high * 0.28f else 0.14f
        val alphaBoost = (audioBoost + engine.touchStrength * 0.20f) * env
        canvas.save()
        canvas.translate(gx, gy)
        fillPaint.shader = specShader
        fillPaint.alpha = (alphaBoost.coerceIn(0f, 0.55f) * 255f).toInt()
        canvas.drawCircle(0f, 0f, gr, fillPaint)
        fillPaint.shader = null
        fillPaint.alpha = 255
        canvas.restore()
    }
}
