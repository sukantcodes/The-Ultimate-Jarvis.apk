package com.jarvis.assistant.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLevelMeterTest {

    @Test
    fun speechAboveTheQuietFloorReadsHigh() {
        for (quiet in listOf(-2f, 0f, 30f)) {
            val meter = VoiceLevelMeter()
            meter.level(quiet)
            assertTrue(meter.level(quiet + 9f) > 0.9f)
        }
    }

    @Test
    fun steadyNoiseStaysFlat() {
        val meter = VoiceLevelMeter()
        repeat(50) { assertEquals(0f, meter.level(1.5f), 0.01f) }
    }

    @Test
    fun badValuesAreIgnored() {
        val meter = VoiceLevelMeter()
        assertEquals(0f, meter.level(Float.NaN), 0f)
        assertEquals(0f, meter.level(Float.POSITIVE_INFINITY), 0f)
    }
}
