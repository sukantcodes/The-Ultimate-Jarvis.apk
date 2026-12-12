package com.jarvis.assistant.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class TouchGainTest {
    private val dead = 9f // 3dp at density 3

    @Test fun gainIsExactlyPlusOneHundredPercent() {
        assertEquals(2.0f, TouchGain.GAIN, 0f)
    }

    @Test fun tapsInsideTheDeadZoneAreUntouched() {
        val (x, y) = TouchGain.remap(4f, -5f, dead)
        assertEquals(4f, x, 1e-5f); assertEquals(-5f, y, 1e-5f)
        assertEquals(0f to 0f, TouchGain.remap(0f, 0f, dead))
    }

    @Test fun dragBeyondTheDeadZoneCountsDouble() {
        // 109 px of finger travel = 9 px dead zone + 100 px that count twice
        val (x, y) = TouchGain.remap(109f, 0f, dead)
        assertEquals(9f + 200f, x, 1e-3f)
        assertEquals(0f, y, 1e-3f)
    }

    @Test fun continuousAtTheEdgeOfTheDeadZone() {
        val inside = TouchGain.remap(dead - 0.001f, 0f, dead).first
        val outside = TouchGain.remap(dead + 0.001f, 0f, dead).first
        assertTrue(Math.abs(outside - inside) < 0.01f)
    }

    @Test fun directionIsPreservedForDiagonalDrags() {
        val (x, y) = TouchGain.remap(60f, 80f, dead) // 100 px at a 3-4-5 angle
        assertEquals(3f / 5f, x / hypot(x, y), 1e-4f)
        assertEquals(4f / 5f, y / hypot(x, y), 1e-4f)
        assertEquals(9f + 2f * (100f - 9f), hypot(x, y), 1e-2f)
    }

    @Test fun neverMovesBackwardsAsTheFingerMovesOut() {
        var last = 0f
        var d = 0f
        while (d < 300f) {
            val m = TouchGain.remap(d, 0f, dead).first
            assertTrue(m >= last); last = m; d += 1f
        }
    }
}
