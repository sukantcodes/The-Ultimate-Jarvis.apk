package com.jarvis.assistant.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayheadTrackerTest {
    private val rate = 24_000
    private fun ms(value: Long) = value * 1_000_000L

    @Test
    fun `second reply starts at its own first sample, not at the end of its buffer`() {
        val tracker = PlayheadTracker(rate)
        tracker.onUtteranceStart(0L, ms(1000))
        assertEquals(48_000L, tracker.resolve(ms(3000), 48_000L, -1L, 0L, 48_000L))

        // Same track, second reply: two seconds are buffered but nothing new has been heard.
        tracker.onUtteranceStart(48_000L, ms(9000))
        assertEquals(48_000L, tracker.resolve(ms(9010), 48_000L, -1L, 0L, 96_000L))
        assertEquals(48_000L, tracker.resolve(ms(9020), 48_000L, 48_000L, ms(9015), 96_000L))
        assertEquals(52_800L, tracker.resolve(ms(9200), 52_800L, -1L, 0L, 96_000L))
    }

    @Test
    fun `timestamp is extrapolated to now while audio is moving`() {
        val tracker = PlayheadTracker(rate)
        tracker.onUtteranceStart(0L, ms(1000))
        assertEquals(12_240L, tracker.resolve(ms(1510), 12_000L, 12_000L, ms(1500), 48_000L))
    }

    @Test
    fun `position never runs past what was written and reset returns to zero`() {
        val tracker = PlayheadTracker(rate)
        tracker.onUtteranceStart(0L, ms(1000))
        assertEquals(2_400L, tracker.resolve(ms(1100), 2_400L, -1L, 0L, 2_400L))
        tracker.reset()
        tracker.onUtteranceStart(0L, ms(2000))
        assertEquals(0L, tracker.resolve(ms(2010), 0L, -1L, 0L, 4_800L))
    }
}
