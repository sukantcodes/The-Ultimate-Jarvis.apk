package com.jarvis.assistant.ui.call

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraSceneDetectorTest {

    @Test
    fun detectsRealSceneChangeAndRespectsCooldown() {
        val detector = CameraSceneDetector(changeThreshold = 0.14f, cooldownMs = 12_000L)
        val darkScene = IntArray(64) { 20 }
        val slightlyNoisyDark = IntArray(64) { 26 }
        val brightNewObject = IntArray(64) { 180 }
        val anotherScene = IntArray(64) { 40 }

        // First frame establishes baseline only (never spams on initial open).
        assertFalse(detector.evaluateSignature(darkScene, nowMs = 1_000L))
        // Minor exposure drift stays ignored.
        assertFalse(detector.evaluateSignature(slightlyNoisyDark, nowMs = 5_000L))
        // Meaningful change fires once.
        assertTrue(detector.evaluateSignature(brightNewObject, nowMs = 15_000L))
        // Another big change during cooldown is suppressed.
        assertFalse(detector.evaluateSignature(anotherScene, nowMs = 20_000L))
        // After cooldown elapses, a new scene change fires again.
        assertTrue(detector.evaluateSignature(brightNewObject, nowMs = 30_000L))
    }
}
