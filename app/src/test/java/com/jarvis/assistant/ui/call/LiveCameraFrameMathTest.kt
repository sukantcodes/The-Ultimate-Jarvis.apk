package com.jarvis.assistant.ui.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCameraFrameMathTest {

    @Test
    fun `computeScaledDimensions caps longest edge to 768 with even dimensions`() {
        val landscape4k = LiveCameraFrameMath.computeScaledDimensions(3840, 2160)
        assertEquals(768, landscape4k.width)
        assertEquals(432, landscape4k.height)
        assertEquals(0, landscape4k.width % 2)
        assertEquals(0, landscape4k.height % 2)

        val portrait = LiveCameraFrameMath.computeScaledDimensions(1080, 1920)
        assertEquals(432, portrait.width)
        assertEquals(768, portrait.height)

        val smallOdd = LiveCameraFrameMath.computeScaledDimensions(641, 479)
        assertEquals(640, smallOdd.width)
        assertEquals(478, smallOdd.height)

        val invalid = LiveCameraFrameMath.computeScaledDimensions(0, -10)
        assertEquals(0, invalid.width)
        assertEquals(0, invalid.height)
    }

    @Test
    fun `shouldSendFrame enforces 1 FPS budget and permits immediate first or flip frame`() {
        assertTrue(LiveCameraFrameMath.shouldSendFrame(nowMs = 500L, lastSentMs = 0L))
        assertFalse(LiveCameraFrameMath.shouldSendFrame(nowMs = 1_400L, lastSentMs = 1_000L))
        assertTrue(LiveCameraFrameMath.shouldSendFrame(nowMs = 2_000L, lastSentMs = 1_000L))
        assertTrue(LiveCameraFrameMath.shouldSendFrame(nowMs = 1_050L, lastSentMs = 1_000L, forceImmediate = true))
    }

    @Test
    fun `normalizeRotationDegrees maps arbitrary angles into 0 to 359`() {
        assertEquals(0, LiveCameraFrameMath.normalizeRotationDegrees(0))
        assertEquals(270, LiveCameraFrameMath.normalizeRotationDegrees(-90))
        assertEquals(90, LiveCameraFrameMath.normalizeRotationDegrees(450))
        assertEquals(0, LiveCameraFrameMath.normalizeRotationDegrees(360))
    }
}
