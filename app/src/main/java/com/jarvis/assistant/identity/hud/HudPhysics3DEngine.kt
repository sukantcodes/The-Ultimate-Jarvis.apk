package com.jarvis.assistant.identity.hud

import com.jarvis.assistant.identity.AIIdentityId
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin rigid-body rotational & spring-damper 3D physics engine powering interactive HUDs.
 *
 * Key engineering invariants:
 * - Zero Android framework imports -> 100% deterministically testable on plain JVM.
 * - Zero allocations inside [step] and [project] -> safe for 60 FPS on mid-range hardware.
 * - Sub-stepped semi-implicit Euler integration -> unconditionally stable even on 80ms frame drops.
 * - Real 3-axis Euler rotation + perspective focal projection with depth scale output.
 */
data class Physics3DProfile(
    val springStiffness: Float,
    val angularDamping: Float,
    val maxTiltRad: Float,
    val dragSensitivity: Float,
    val flingGain: Float,
    val gravityGain: Float,
    val scaleSpringK: Float,
    val scaleDamping: Float,
    val waveSpeed: Float,
    val waveDecaySec: Float,
    val autoDriftAmp: Float,
    val autoDriftFreq: Float,
    val hasMagneticSwarm: Boolean = false
) {
    companion object {
        fun forIdentity(id: AIIdentityId): Physics3DProfile = when (id) {
            AIIdentityId.JARVIS -> Physics3DProfile(
                springStiffness = 28f, angularDamping = 6.2f, maxTiltRad = 0.72f,
                dragSensitivity = 2.5f, flingGain = 0.42f, gravityGain = 0.46f,
                scaleSpringK = 190f, scaleDamping = 14f, waveSpeed = 1.9f, waveDecaySec = 0.95f,
                autoDriftAmp = 0.055f, autoDriftFreq = 0.55f
            )
            AIIdentityId.VISION -> Physics3DProfile(
                springStiffness = 24f, angularDamping = 5.4f, maxTiltRad = 0.78f,
                dragSensitivity = 2.7f, flingGain = 0.48f, gravityGain = 0.50f,
                scaleSpringK = 165f, scaleDamping = 13f, waveSpeed = 1.75f, waveDecaySec = 1.15f,
                autoDriftAmp = 0.075f, autoDriftFreq = 0.48f
            )
            AIIdentityId.EDITH -> Physics3DProfile(
                springStiffness = 38f, angularDamping = 8.2f, maxTiltRad = 0.66f,
                dragSensitivity = 2.3f, flingGain = 0.36f, gravityGain = 0.42f,
                scaleSpringK = 240f, scaleDamping = 17f, waveSpeed = 2.3f, waveDecaySec = 0.85f,
                autoDriftAmp = 0.045f, autoDriftFreq = 0.72f
            )
            AIIdentityId.ARES -> Physics3DProfile(
                springStiffness = 46f, angularDamping = 7.4f, maxTiltRad = 0.70f,
                dragSensitivity = 2.6f, flingGain = 0.46f, gravityGain = 0.44f,
                scaleSpringK = 290f, scaleDamping = 15f, waveSpeed = 2.7f, waveDecaySec = 0.78f,
                autoDriftAmp = 0.038f, autoDriftFreq = 0.90f
            )
            AIIdentityId.FRIDAY -> Physics3DProfile(
                springStiffness = 19f, angularDamping = 4.2f, maxTiltRad = 0.82f,
                dragSensitivity = 2.9f, flingGain = 0.52f, gravityGain = 0.54f,
                scaleSpringK = 150f, scaleDamping = 10.5f, waveSpeed = 1.6f, waveDecaySec = 1.25f,
                autoDriftAmp = 0.085f, autoDriftFreq = 0.42f
            )
            AIIdentityId.K2 -> Physics3DProfile(
                springStiffness = 52f, angularDamping = 10.8f, maxTiltRad = 0.58f,
                dragSensitivity = 1.9f, flingGain = 0.28f, gravityGain = 0.36f,
                scaleSpringK = 310f, scaleDamping = 21f, waveSpeed = 2.0f, waveDecaySec = 0.72f,
                autoDriftAmp = 0.025f, autoDriftFreq = 0.65f
            )
            AIIdentityId.HAL -> Physics3DProfile(
                springStiffness = 17f, angularDamping = 6.9f, maxTiltRad = 0.52f,
                dragSensitivity = 1.7f, flingGain = 0.24f, gravityGain = 0.38f,
                scaleSpringK = 140f, scaleDamping = 16f, waveSpeed = 1.35f, waveDecaySec = 1.30f,
                autoDriftAmp = 0.030f, autoDriftFreq = 0.30f
            )
            AIIdentityId.VENOM -> Physics3DProfile(
                springStiffness = 22f, angularDamping = 4.7f, maxTiltRad = 0.86f,
                dragSensitivity = 3.0f, flingGain = 0.55f, gravityGain = 0.52f,
                scaleSpringK = 185f, scaleDamping = 11.2f, waveSpeed = 2.4f, waveDecaySec = 1.05f,
                autoDriftAmp = 0.072f, autoDriftFreq = 0.62f, hasMagneticSwarm = true
            )
            AIIdentityId.ULTRON -> Physics3DProfile(
                springStiffness = 40f, angularDamping = 6.8f, maxTiltRad = 0.72f,
                dragSensitivity = 2.5f, flingGain = 0.44f, gravityGain = 0.45f,
                scaleSpringK = 260f, scaleDamping = 15.5f, waveSpeed = 2.5f, waveDecaySec = 0.88f,
                autoDriftAmp = 0.048f, autoDriftFreq = 0.78f
            )
            AIIdentityId.KYRAA -> Physics3DProfile(
                springStiffness = 21f, angularDamping = 4.6f, maxTiltRad = 0.80f,
                dragSensitivity = 2.8f, flingGain = 0.50f, gravityGain = 0.52f,
                scaleSpringK = 170f, scaleDamping = 11.8f, waveSpeed = 1.85f, waveDecaySec = 1.15f,
                autoDriftAmp = 0.080f, autoDriftFreq = 0.50f
            )
        }
    }
}

class HudPhysics3DEngine(
    val focalDistance: Float = 3.4f
) {
    /** Fixed zero-allocation pool of expanding 3D impulse shockwaves. */
    class ImpulseWave {
        var originX: Float = 0f
        var originY: Float = 0f
        var ageSec: Float = 0f
        var strength: Float = 0f
        var active: Boolean = false
    }

    var pitchRad: Float = 0f
        private set
    var yawRad: Float = 0f
        private set
    var rollRad: Float = 0f
        private set

    var velPitch: Float = 0f
        private set
    var velYaw: Float = 0f
        private set
    var velRoll: Float = 0f
        private set

    var scale: Float = 1f
        private set
    var scaleVel: Float = 0f
        private set

    var touchX: Float = 0f
        private set
    var touchY: Float = 0f
    var touchStrength: Float = 0f
        private set
    var isDragging: Boolean = false
        private set

    var lightX: Float = -0.35f
        private set
    var lightY: Float = -0.55f
        private set
    var lightZ: Float = 0.85f
        private set

    private var gravityPitchTarget: Float = 0f
    private var gravityYawTarget: Float = 0f
    private var rawGravityX: Float = 0f
    private var rawGravityY: Float = 0f
    private var simTimeSec: Float = 0f
    private var waveCursor: Int = 0

    // Cached trig terms for current frame rotation matrix (Rx * Ry * Rz)
    private var cp = 1f; private var sp = 0f
    private var cy = 1f; private var sy = 0f
    private var cr = 1f; private var sr = 0f

    val waves: Array<ImpulseWave> = Array(MAX_WAVES) { ImpulseWave() }

    /** Updates normalized gravity tilt target from accelerometer/gravity sensor (-1..1). */
    fun setGravityTilt(gx: Float, gy: Float) {
        rawGravityX = gx.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
        rawGravityY = gy.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
    }

    fun beginTouch(normX: Float, normY: Float) {
        touchX = normX.coerceIn(-1.2f, 1.2f)
        touchY = normY.coerceIn(-1.2f, 1.2f)
        isDragging = true
        scaleVel -= 1.35f
    }

    fun dragBy(dxNorm: Float, dyNorm: Float, normX: Float, normY: Float, profile: Physics3DProfile) {
        touchX = normX.coerceIn(-1.2f, 1.2f)
        touchY = normY.coerceIn(-1.2f, 1.2f)
        isDragging = true
        val sens = profile.dragSensitivity
        // Allow slightly wider free orbit during active drag than spring rest cap
        val orbitCap = (profile.maxTiltRad * 1.45f).coerceAtMost(1.22f)
        yawRad = (yawRad + dxNorm * sens).coerceIn(-orbitCap, orbitCap)
        pitchRad = (pitchRad - dyNorm * sens).coerceIn(-orbitCap, orbitCap)
        velYaw = (dxNorm * sens * 22f).coerceIn(-9f, 9f)
        velPitch = (-dyNorm * sens * 22f).coerceIn(-9f, 9f)
        velRoll = (dxNorm * dyNorm * 6f).coerceIn(-3f, 3f)
    }

    fun endTouch(flingVxNormPerSec: Float, flingVyNormPerSec: Float, profile: Physics3DProfile) {
        isDragging = false
        velYaw += (flingVxNormPerSec * profile.flingGain).coerceIn(-10f, 10f)
        velPitch += (-flingVyNormPerSec * profile.flingGain).coerceIn(-10f, 10f)
        scaleVel += 0.9f
    }

    /** Injects a kinetic jolt + expanding 3D shockwave (e.g., on tap, trait swap, or activation). */
    fun applyImpulse(
        velPitchImpulse: Float,
        velYawImpulse: Float,
        waveOriginX: Float = 0f,
        waveOriginY: Float = 0f,
        strength: Float = 1f,
        scaleKick: Float = -0.55f
    ) {
        velPitch = (velPitch + velPitchImpulse).coerceIn(-11f, 11f)
        velYaw = (velYaw + velYawImpulse).coerceIn(-11f, 11f)
        velRoll = (velRoll + velYawImpulse * 0.16f).coerceIn(-4f, 4f)
        scaleVel = (scaleVel + scaleKick * strength).coerceIn(-4.5f, 4.5f)
        spawnWave(waveOriginX, waveOriginY, strength)
    }

    fun spawnWave(originX: Float, originY: Float, strength: Float = 1f) {
        val w = waves[waveCursor]
        waveCursor = (waveCursor + 1) % MAX_WAVES
        w.originX = originX.coerceIn(-1f, 1f)
        w.originY = originY.coerceIn(-1f, 1f)
        w.ageSec = 0f
        w.strength = strength.coerceIn(0.2f, 1.8f)
        w.active = true
    }

    fun reset() {
        pitchRad = 0f; yawRad = 0f; rollRad = 0f
        velPitch = 0f; velYaw = 0f; velRoll = 0f
        scale = 1f; scaleVel = 0f
        touchStrength = 0f; isDragging = false
        gravityPitchTarget = 0f; gravityYawTarget = 0f
        for (w in waves) w.active = false
        updateTrig()
    }

    fun step(dtSec: Float, profile: Physics3DProfile) {
        val clampedDt = dtSec.takeIf { it.isFinite() }?.coerceIn(0.001f, 0.055f) ?: 0.016f
        simTimeSec += clampedDt

        // Smooth gravity target (low-pass)
        val gAlpha = (clampedDt * 5.2f).coerceIn(0f, 1f)
        val gYaw = rawGravityX * profile.gravityGain * profile.maxTiltRad
        val gPitch = -rawGravityY * profile.gravityGain * profile.maxTiltRad
        gravityYawTarget += (gYaw - gravityYawTarget) * gAlpha
        gravityPitchTarget += (gPitch - gravityPitchTarget) * gAlpha

        // Gentle zero-allocation harmonic drift when untouched so 3D depth always feels alive
        val driftYaw = sin(simTimeSec * profile.autoDriftFreq) * profile.autoDriftAmp
        val driftPitch = cos(simTimeSec * profile.autoDriftFreq * 0.77f) * profile.autoDriftAmp * 0.65f
        val driftRoll = sin(simTimeSec * profile.autoDriftFreq * 0.43f) * profile.autoDriftAmp * 0.35f

        val targetPitch = (gravityPitchTarget + driftPitch).coerceIn(-profile.maxTiltRad, profile.maxTiltRad)
        val targetYaw = (gravityYawTarget + driftYaw).coerceIn(-profile.maxTiltRad, profile.maxTiltRad)
        val targetRoll = driftRoll

        // Sub-stepped semi-implicit Euler for stiff spring stability
        val steps = if (clampedDt > 0.024f) 3 else 2
        val h = clampedDt / steps.toFloat()
        val k = profile.springStiffness
        val c = profile.angularDamping
        val sk = profile.scaleSpringK
        val sc = profile.scaleDamping

        for (i in 0 until steps) {
            if (!isDragging) {
                val accP = -k * (pitchRad - targetPitch) - c * velPitch
                val accY = -k * (yawRad - targetYaw) - c * velYaw
                val accR = -(k * 0.65f) * (rollRad - targetRoll) - (c * 1.15f) * velRoll
                velPitch += accP * h
                velYaw += accY * h
                velRoll += accR * h
                pitchRad += velPitch * h
                yawRad += velYaw * h
                rollRad += velRoll * h
                // Soft elastic envelope limiter so violent flings never flip inside-out
                val hardMax = (profile.maxTiltRad * 1.5f).coerceAtMost(1.28f)
                if (pitchRad > hardMax) { pitchRad = hardMax; velPitch = -abs(velPitch) * 0.35f }
                if (pitchRad < -hardMax) { pitchRad = -hardMax; velPitch = abs(velPitch) * 0.35f }
                if (yawRad > hardMax) { yawRad = hardMax; velYaw = -abs(velYaw) * 0.35f }
                if (yawRad < -hardMax) { yawRad = -hardMax; velYaw = abs(velYaw) * 0.35f }
            }
            val sTarget = if (isDragging) 0.968f else 1f
            val accS = -sk * (scale - sTarget) - sc * scaleVel
            scaleVel += accS * h
            scale = (scale + scaleVel * h).coerceIn(0.84f, 1.16f)
        }

        // Touch magnetic attractor decay
        val touchTarget = if (isDragging) 1f else 0f
        touchStrength += (touchTarget - touchStrength) * (clampedDt * (if (isDragging) 14f else 6.5f)).coerceIn(0f, 1f)

        // Update virtual specular light vector tracking tilt & finger position
        val lx = if (touchStrength > 0.05f) {
            touchX * 0.85f * touchStrength + (-0.35f + yawRad * 0.55f) * (1f - touchStrength)
        } else {
            -0.35f + yawRad * 0.65f
        }
        val ly = if (touchStrength > 0.05f) {
            touchY * 0.85f * touchStrength + (-0.55f - pitchRad * 0.55f) * (1f - touchStrength)
        } else {
            -0.55f - pitchRad * 0.65f
        }
        val invLen = 1f / sqrt(lx * lx + ly * ly + 0.85f * 0.85f).coerceAtLeast(0.001f)
        lightX = lx * invLen
        lightY = ly * invLen
        lightZ = 0.85f * invLen

        // Advance active shockwave rings
        for (w in waves) {
            if (!w.active) continue
            w.ageSec += clampedDt
            if (w.ageSec >= profile.waveDecaySec) {
                w.active = false
            }
        }

        updateTrig()
    }

    private fun updateTrig() {
        cp = cos(pitchRad); sp = sin(pitchRad)
        cy = cos(yawRad); sy = sin(yawRad)
        cr = cos(rollRad); sr = sin(rollRad)
    }

    /**
     * Projects local 3D point `(x, y, z)` (in unit radius space, roughly `-1..1`) into screen coordinates
     * centered at `(cx, cy)` scaled by `radiusPx`.
     * Writes `[screenX, screenY, perspectiveScale, rotatedZ]` into [out] (must have length >= 4).
     */
    fun project(
        x: Float,
        y: Float,
        z: Float,
        cx: Float,
        cy: Float,
        radiusPx: Float,
        out: FloatArray
    ) {
        // Apply Rz(roll)
        val x1 = x * cr - y * sr
        val y1 = x * sr + y * cr
        val z1 = z
        // Apply Ry(yaw)
        val x2 = x1 * this.cy + z1 * sy
        val y2 = y1
        val z2 = -x1 * sy + z1 * this.cy
        // Apply Rx(pitch)
        val xr = x2
        val yr = y2 * cp - z2 * sp
        val zr = y2 * sp + z2 * cp

        val denom = (focalDistance - zr).coerceAtLeast(0.55f)
        val pScale = focalDistance / denom
        val effRadius = radiusPx * scale * pScale
        out[0] = cx + xr * effRadius
        out[1] = cy + yr * effRadius
        out[2] = pScale
        out[3] = zr
    }

    /** Normalized specular dot product between a rotated surface normal and current virtual light. */
    fun specularIntensity(nx: Float, ny: Float, nz: Float): Float {
        val x1 = nx * cr - ny * sr
        val y1 = nx * sr + ny * cr
        val x2 = x1 * cy + nz * sy
        val z2 = -x1 * sy + nz * cy
        val xr = x2
        val yr = y1 * cp - z2 * sp
        val zr = y1 * sp + z2 * cp
        val dot = (xr * lightX + yr * lightY + zr * lightZ).coerceIn(0f, 1f)
        return dot * dot * dot
    }

    companion object {
        const val MAX_WAVES = 4
    }
}
