package com.jarvis.assistant.agentcore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicLinkLogicTest {

    @Test
    fun tokenIsRandomAndUrlSafe() {
        val a = PublicLinkLogic.newToken()
        val b = PublicLinkLogic.newToken()
        assertNotEquals(a, b)
        assertTrue(a.length >= 20)
        assertTrue(a.all { it.isLetterOrDigit() || it == '-' || it == '_' })
    }

    @Test
    fun tokenValidation() {
        val token = PublicLinkLogic.newToken()
        assertTrue(PublicLinkLogic.tokenMatches(token, token))
        assertFalse(PublicLinkLogic.tokenMatches(token, "galat-token"))
        assertFalse(PublicLinkLogic.tokenMatches(token, null))
        assertFalse(PublicLinkLogic.tokenMatches(token, ""))
        assertFalse(PublicLinkLogic.tokenMatches("", ""))
    }

    @Test
    fun expiryChoicesAndDefault() {
        assertEquals(10, PublicLinkLogic.normalizeExpiryMinutes(null))
        assertEquals(10, PublicLinkLogic.normalizeExpiryMinutes(10))
        assertEquals(30, PublicLinkLogic.normalizeExpiryMinutes(30))
        assertEquals(60, PublicLinkLogic.normalizeExpiryMinutes(60))
        // Anything not offered falls back to the safe default, never longer.
        assertEquals(10, PublicLinkLogic.normalizeExpiryMinutes(45))
        assertEquals(10, PublicLinkLogic.normalizeExpiryMinutes(10_000))
        assertEquals(10, PublicLinkLogic.normalizeExpiryMinutes(-5))
    }

    @Test
    fun expiryCalculation() {
        val now = 1_700_000_000_000L
        assertEquals(now + 10 * 60_000L, PublicLinkLogic.expiresAt(now, 10))
        assertEquals(now + 60 * 60_000L, PublicLinkLogic.expiresAt(now, 60))
        assertEquals(5 * 60_000L, PublicLinkLogic.remainingMs(now + 5 * 60_000L, now))
        assertEquals(0L, PublicLinkLogic.remainingMs(now - 1, now))
    }

    @Test
    fun parsePinggyUrlFromSessionOutput() {
        val output = """
            You are not authenticated. Your tunnel will expire in 60 minutes.
            https://abcd1234.run.pinggy-free.link
            Forwarding HTTP traffic to http://127.0.0.1:8090
        """.trimIndent()
        assertEquals(
            "https://abcd1234.run.pinggy-free.link",
            PublicLinkLogic.parsePinggyUrl(output)
        )
        assertEquals(
            "https://xyz-9.free.pinggy.net",
            PublicLinkLogic.parsePinggyUrl("link: https://xyz-9.free.pinggy.net ready")
        )
    }

    @Test
    fun parsePinggyUrlNeverInvents() {
        assertNull(PublicLinkLogic.parsePinggyUrl(""))
        assertNull(PublicLinkLogic.parsePinggyUrl("Connection closed by remote host"))
        assertNull(PublicLinkLogic.parsePinggyUrl("https://example.com/page"))
    }

    @Test
    fun parsePlainRequests() {
        assertEquals("status", PublicLinkLogic.parseRequest("").action)
        assertEquals("stop", PublicLinkLogic.parseRequest("stop").action)
        assertEquals("status", PublicLinkLogic.parseRequest("status").action)

        val start = PublicLinkLogic.parseRequest("start projects/site 30")
        assertEquals("start", start.action)
        assertEquals("projects/site", start.path)
        assertEquals(30, start.expiryMinutes)

        val defaulted = PublicLinkLogic.parseRequest("start")
        assertEquals("start", defaulted.action)
        assertNull(defaulted.path)
        assertEquals(10, defaulted.expiryMinutes)

        val minutesOnly = PublicLinkLogic.parseRequest("start 60")
        assertNull(minutesOnly.path)
        assertEquals(60, minutesOnly.expiryMinutes)
    }

    @Test
    fun parseJsonRequests() {
        val start = PublicLinkLogic.parseRequest(
            """{"action":"start","path":"projects/site","expiry_minutes":30}"""
        )
        assertEquals("start", start.action)
        assertEquals("projects/site", start.path)
        assertEquals(30, start.expiryMinutes)

        val stop = PublicLinkLogic.parseRequest("""{"action":"stop"}""")
        assertEquals("stop", stop.action)
    }

    @Test
    fun mimeTypes() {
        assertTrue(PublicLinkLogic.mimeType("index.html").startsWith("text/html"))
        assertEquals("video/mp4", PublicLinkLogic.mimeType("clip.MP4"))
        assertEquals(
            "application/vnd.android.package-archive",
            PublicLinkLogic.mimeType("app.apk")
        )
        assertEquals("application/octet-stream", PublicLinkLogic.mimeType("data.bin"))
    }
}
