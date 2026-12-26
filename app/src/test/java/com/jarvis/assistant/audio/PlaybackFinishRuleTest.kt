package com.jarvis.assistant.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackFinishRuleTest {
    @Test
    fun `reply is not over while buffered speech is still playing`() {
        // Everything has arrived and been written, but 1.7 seconds have not been heard yet.
        assertFalse(PlaybackFinishRule.shouldFinish(true, 32, 40_800L, 0L))
        assertFalse(PlaybackFinishRule.shouldFinish(false, 100, 40_800L, 10L))
    }

    @Test
    fun `reply is over once the speaker has drained`() {
        assertTrue(PlaybackFinishRule.shouldFinish(true, 6, 0L, 60L))
        assertFalse(PlaybackFinishRule.shouldFinish(false, 6, 0L, 60L))
        assertTrue(PlaybackFinishRule.shouldFinish(false, 48, 0L, 500L))
    }

    @Test
    fun `a stuck playhead cannot keep the call speaking forever`() {
        assertTrue(PlaybackFinishRule.shouldFinish(true, 160, 40_800L, 1_600L))
    }
}
