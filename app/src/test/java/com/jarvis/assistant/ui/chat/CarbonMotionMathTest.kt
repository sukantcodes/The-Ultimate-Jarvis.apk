package com.jarvis.assistant.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class CarbonMotionMathTest {

    @Test
    fun carbonSpring_startsAtZero_settlesAtOne_withMinimalControlledOvershoot() {
        assertEquals(0f, CarbonMotionMath.carbonSpring(0f), 0.0001f)
        assertEquals(1f, CarbonMotionMath.carbonSpring(1f), 0f)
        assertEquals(1f, CarbonMotionMath.carbonSpring(2.5f), 0f)
        var peak = 0f
        var t = 0f
        while (t <= 1f) {
            val v = CarbonMotionMath.carbonSpring(t)
            if (v > peak) peak = v
            assertTrue("carbonSpring($t) = $v out of bounds", v in -0.05f..1.15f)
            t += 0.01f
        }
        assertTrue("Carbon spring should have subtle overshoot", peak >= 1.0f && peak <= 1.12f)
    }

    @Test
    fun carbonEaseOut_isMonotonicAndBounded() {
        var prev = -1f
        for (i in 0..25) {
            val v = CarbonMotionMath.carbonEaseOut(i / 25f)
            assertTrue(v >= prev)
            assertTrue(v in 0f..1f)
            prev = v
        }
        assertEquals(0f, CarbonMotionMath.carbonEaseOut(-0.5f), 0.0001f)
        assertEquals(1f, CarbonMotionMath.carbonEaseOut(1.5f), 0.0001f)
    }

    @Test
    fun starContourRadius_peaksAtCardinalAnglesAndPullsInAtDiagonals() {
        val outer = 10f
        val inner = 3f
        val cardinal0 = CarbonMotionMath.starContourRadius(0f, outer, inner)
        val cardinal90 = CarbonMotionMath.starContourRadius((PI / 2).toFloat(), outer, inner)
        val diag45 = CarbonMotionMath.starContourRadius((PI / 4).toFloat(), outer, inner)
        assertEquals(outer, cardinal0, 0.001f)
        assertEquals(outer, cardinal90, 0.001f)
        assertEquals(inner, diag45, 0.001f)
    }

    @Test
    fun orbitalNode_distributesParticlesAroundOriginWithinBounds() {
        val p0 = CarbonMotionMath.orbitalNode(650f, 0, 3, 12f, 6f)
        val p1 = CarbonMotionMath.orbitalNode(650f, 1, 3, 12f, 6f)
        val p2 = CarbonMotionMath.orbitalNode(650f, 2, 3, 12f, 6f)
        assertTrue(p0.x != p1.x || p0.y != p1.y)
        assertTrue(p1.x != p2.x || p1.y != p2.y)
        for (p in listOf(p0, p1, p2)) {
            assertTrue(p.alpha in 0f..1f)
            assertTrue(p.radiusFactor > 0f)
        }
    }

    @Test
    fun traceSegmentGlow_staysNormalizedAcrossWave() {
        for (step in 0..20) {
            val phase = step / 20f
            for (seg in 0..3) {
                val g = CarbonMotionMath.traceSegmentGlow(phase, seg, 4)
                assertTrue("segment glow $g out of 0..1", g in 0f..1f)
            }
        }
    }

    @Test
    fun dualRingAngles_counterRotateCleanlyWithin360() {
        val (outer, inner) = CarbonMotionMath.dualRingAngles(700f)
        assertTrue(outer in 0f..360f)
        assertTrue(inner in 0f..360f)
    }

    @Test
    fun stepEntranceDelay_capsForLongExecutionChains() {
        assertEquals(0L, CarbonMotionMath.stepEntranceDelayMs(0))
        assertEquals(44L, CarbonMotionMath.stepEntranceDelayMs(1))
        assertEquals(220L, CarbonMotionMath.stepEntranceDelayMs(50))
    }
}
