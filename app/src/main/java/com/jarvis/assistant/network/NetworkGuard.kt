package com.jarvis.assistant.network

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.util.logging.Logger

/**
 * Circuit breaker and latency log for short REST calls, keyed by host.
 * Only network failures and 5xx replies count: 4xx and 429 are left to callers and key rotation.
 * Log lines carry the host, status and time only, never a path, query or header.
 */
class NetworkGuard(
    private val threshold: Int = 5,
    private val openMs: Long = 20_000L,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }
) : Interceptor {
    private class Host {
        var failures = 0
        var openUntil = 0L
        var probing = false
        val times = ArrayDeque<Long>()
    }

    private val hosts = HashMap<String, Host>()
    private val log = Logger.getLogger("NetworkGuard")

    override fun intercept(chain: Interceptor.Chain): Response {
        val name = chain.request().url.host
        val host = synchronized(hosts) { hosts.getOrPut(name) { Host() } }
        val start = clock()
        val probe = synchronized(host) {
            if (host.failures < threshold) false
            else if (start < host.openUntil || host.probing) throw IOException("Service $name is failing; retrying shortly")
            else { host.probing = true; true }
        }
        var failed: Boolean? = null
        var status = "error"
        try {
            val response = chain.proceed(chain.request())
            failed = response.code >= 500
            status = response.code.toString()
            return response
        } catch (e: IOException) {
            // A cancel by the user is not the server's fault; a call that ran out of time is.
            val limit = chain.call().timeout().timeoutNanos() / 1_000_000
            val timedOut = limit > 0 && clock() - start >= limit
            failed = if (chain.call().isCanceled() && !timedOut) null else true
            throw e
        } finally {
            val took = clock() - start
            synchronized(host) {
                if (probe) host.probing = false
                if (failed == true) {
                    host.failures++
                    if (host.failures >= threshold) host.openUntil = clock() + openMs
                } else if (failed == false) host.failures = 0
                host.times.addLast(took)
                if (host.times.size > SAMPLES) host.times.removeFirst()
            }
            if (failed == true || took >= SLOW_MS) {
                log.warning("net host=$name status=$status ms=$took p95=${p95(name)}")
            }
        }
    }

    /** 95th percentile of the last calls to this host, or null when there are none. */
    fun p95(name: String): Long? {
        val host = synchronized(hosts) { hosts[name] } ?: return null
        val sorted = synchronized(host) { host.times.sorted() }
        return if (sorted.isEmpty()) null else sorted[(sorted.size * 95 + 99) / 100 - 1]
    }

    companion object {
        private const val SAMPLES = 100
        private const val SLOW_MS = 4_000L
        val shared = NetworkGuard()
    }
}
