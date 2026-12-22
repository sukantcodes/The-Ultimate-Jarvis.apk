package com.jarvis.assistant.identity.hud

import com.jarvis.assistant.identity.AIIdentityId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HudPhysics3DTest {

    @Test
    fun everyIdentityHasValidStablePhysicsProfile() {
        for (id in AIIdentityId.ALL) {
            val p = Physics3DProfile.forIdentity(id)
            assertTrue("${id.displayName} stiffness must be positive", p.springStiffness > 0f)
            assertTrue("${id.displayName} damping must be positive", p.angularDamping > 0f)
            assertTrue("${id.displayName} maxTiltRad bounded", p.maxTiltRad in 0.2f..1.2f)
            assertTrue("${id.displayName} waveDecaySec positive", p.waveDecaySec > 0.2f)

            // Even under worst-case 80ms frame drops after huge fling impulse, engine stays finite & bounded
            val engine = HudPhysics3DEngine()
            engine.applyImpulse(10f, -10f, 0.5f, -0.5f, 1.5f, scaleKick = -3.0f)
            repeat(120) {
                engine.step(0.080f, p)
                assertTrue(engine.pitchRad.isFinite())
                assertTrue(engine.yawRad.isFinite())
                assertTrue(engine.scale.isFinite())
                assertTrue(engine.scale in 0.80f..1.20f)
            }
        }
        assertTrue(Physics3DProfile.forIdentity(AIIdentityId.VENOM).hasMagneticSwarm)
    }

    @Test
    fun springDamperSettlesAfterDragAndFlingMomentum() {
        val engine = HudPhysics3DEngine()
        val profile = Physics3DProfile.forIdentity(AIIdentityId.ARES)

        engine.beginTouch(0.3f, -0.2f)
        engine.dragBy(0.25f, -0.15f, 0.55f, -0.35f, profile)
        assertTrue("Drag must rotate yaw positively", engine.yawRad > 0.2f)
        assertTrue("Drag must rotate pitch positively", engine.pitchRad > 0.1f)

        val draggedYaw = engine.yawRad
        engine.endTouch(4.5f, 0f, profile)
        // Fling should initially carry momentum further before spring returns it toward rest
        engine.step(0.016f, profile)
        assertTrue("Fling momentum should continue past drag angle", engine.yawRad > draggedYaw * 0.95f)

        repeat(240) { engine.step(0.016f, profile) }
        assertTrue("Spring must settle back near equilibrium, yaw=${engine.yawRad}", abs(engine.yawRad) < 0.12f)
        assertTrue("Scale spring must settle back near 1f, scale=${engine.scale}", abs(engine.scale - 1f) < 0.02f)
    }

    @Test
    fun impulseWavesPoolWithoutAllocationAndExpireCleanly() {
        val engine = HudPhysics3DEngine()
        val profile = Physics3DProfile.forIdentity(AIIdentityId.VISION)
        engine.spawnWave(0.2f, -0.4f, 1.0f)
        assertTrue(engine.waves.any { it.active })
        assertEquals(4, engine.waves.size)

        // Advance past waveDecaySec -> all waves expire cleanly
        repeat(100) { engine.step(0.020f, profile) }
        assertFalse("Waves must deactivate after decay", engine.waves.any { it.active })
    }

    @Test
    fun perspectiveProjectionProducesRealDepthScalingAndNaNSafety() {
        val engine = HudPhysics3DEngine()
        val front = FloatArray(4)
        val back = FloatArray(4)
        engine.project(0.5f, 0f, 0.8f, 100f, 100f, 80f, front)
        engine.project(0.5f, 0f, -0.8f, 100f, 100f, 80f, back)
        assertTrue("Closer Z point must have larger perspective scale", front[2] > back[2])
        assertTrue("Closer Z point projects further from center", front[0] > back[0])

        // NaN/Infinite sensor inputs must never corrupt engine state
        engine.setGravityTilt(Float.NaN, Float.POSITIVE_INFINITY)
        engine.step(Float.NaN, Physics3DProfile.forIdentity(AIIdentityId.HAL))
        assertTrue(engine.pitchRad.isFinite())
        assertTrue(engine.yawRad.isFinite())
    }
}
