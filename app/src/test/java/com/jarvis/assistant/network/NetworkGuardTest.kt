package com.jarvis.assistant.network

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.IOException

class NetworkGuardTest {
    private var now = 0L
    private val guard = NetworkGuard(threshold = 2, openMs = 100, clock = { now })
    private val client = OkHttpClient.Builder().addInterceptor(guard).build()

    private fun call(server: MockWebServer): Int = try {
        client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { it.code }
    } catch (e: IOException) {
        -1
    }

    @Test
    fun opensAfterServerErrorsAndClosesAfterAGoodProbe() {
        MockWebServer().use { server ->
            repeat(2) { server.enqueue(MockResponse().setResponseCode(500)) }
            server.enqueue(MockResponse().setResponseCode(200))
            assertEquals(500, call(server))
            assertEquals(500, call(server))
            assertEquals(-1, call(server))
            assertEquals(2, server.requestCount)
            now += 101
            assertEquals(200, call(server))
            assertNotNull(guard.p95(server.hostName))
        }
    }

    @Test
    fun rateLimitRepliesDoNotOpenIt() {
        MockWebServer().use { server ->
            repeat(3) { server.enqueue(MockResponse().setResponseCode(429)) }
            repeat(3) { assertEquals(429, call(server)) }
        }
    }
}
