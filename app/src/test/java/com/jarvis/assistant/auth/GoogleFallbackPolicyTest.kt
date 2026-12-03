package com.jarvis.assistant.auth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleFallbackPolicyTest {
    @Test
    fun `no earlier cancel means the in-app picker is tried`() {
        assertFalse(GoogleFallbackPolicy.useBrowser(0L, 10_000L))
    }

    @Test
    fun `a second tap soon after a cancel uses the browser`() {
        assertTrue(GoogleFallbackPolicy.useBrowser(10_000L, 20_000L))
        assertTrue(GoogleFallbackPolicy.useBrowser(10_000L, 10_000L + GoogleFallbackPolicy.WINDOW_MS))
    }

    @Test
    fun `an old cancel is forgotten`() {
        assertFalse(GoogleFallbackPolicy.useBrowser(10_000L, 10_000L + GoogleFallbackPolicy.WINDOW_MS + 1))
    }
}
