package com.jarvis.assistant.provider

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Regression test for `OutOfMemoryError: Failed to allocate a 183863152 byte allocation` on the OkHttp Dispatcher thread:
 * the transport used to call body.bytes()/string() (whole body in memory) before applying its 8 MB cap.
 */
class OkHttpTransportBoundedBodyTest {
    private lateinit var server: MockWebServer
    private val transport = OkHttpTransport()
    private val cap = 8 * 1024 * 1024

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun get(path: String): HttpResponse =
        runBlocking { transport.execute(HttpRequestSpec("GET", server.url(path).toString(), emptyMap(), null, 30_000L)) }

    /** A body of [size] bytes produced on the fly, so the test itself never holds it in memory. */
    private fun hugeBody(size: Long, byte: Byte): Buffer {
        val b = Buffer()
        val chunk = ByteArray(8192) { byte }
        var left = size
        while (left > 0) { val n = minOf(left, chunk.size.toLong()).toInt(); b.write(chunk, 0, n); left -= n }
        return b
    }

    @Test fun smallBinaryBodyIsReturnedWhole() {
        server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(ByteArray(1000) { 7 })))
        val r = get("/ok")
        assertFalse(r.truncated)
        assertEquals(1000, r.bodyBytes?.size)
    }

    @Test fun oversizedBinaryBodyIsDroppedNotLoaded() {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/octet-stream").setBody(hugeBody(cap + 5_000_000L, 1)))
        val r = get("/big-bin")
        assertTrue(r.truncated)
        assertNull("a cut-off binary must not be handed out as if complete", r.bodyBytes)
    }

    @Test fun oversizedTextBodyIsCappedToPrefix() {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(hugeBody(cap + 5_000_000L, 'a'.code.toByte())))
        val r = get("/big-text")
        assertTrue(r.truncated)
        assertNotNull(r.body)
        assertEquals(cap, r.body.length)
    }

    @Test fun normalJsonStillWorks() {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json; charset=utf-8").setBody("""{"ok":true,"emoji":"✓"}"""))
        val r = get("/json")
        assertFalse(r.truncated)
        assertEquals("""{"ok":true,"emoji":"✓"}""", r.body)
    }
}
