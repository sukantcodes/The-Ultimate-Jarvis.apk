package com.jarvis.assistant.comm

import com.jarvis.assistant.data.preferences.AppPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class CommGeminiKeyResolutionTest {

    @Test
    fun dedicatedKeyTakesPrecedenceAndIsTrimmed() {
        val result = AppPreferences.resolveCommGeminiKey("  ded-key-123  ", "  voice-key-456  ")
        assertEquals("ded-key-123", result.first)
        assertEquals("dedicated", result.second)
    }

    @Test
    fun blankOrWhitespaceDedicatedKeyFallsBackToPrimaryVoiceKey() {
        val result = AppPreferences.resolveCommGeminiKey("   ", "  voice-key-456  ")
        assertEquals("voice-key-456", result.first)
        assertEquals("voice_fallback", result.second)

        val nullResult = AppPreferences.resolveCommGeminiKey(null, "voice-key-789")
        assertEquals("voice-key-789", nullResult.first)
        assertEquals("voice_fallback", nullResult.second)
    }

    @Test
    fun bothBlankReturnsEmptyAndNone() {
        assertEquals("" to "none", AppPreferences.resolveCommGeminiKey("", ""))
        assertEquals("" to "none", AppPreferences.resolveCommGeminiKey("  ", "   "))
        assertEquals("" to "none", AppPreferences.resolveCommGeminiKey(null, null))
    }
}
