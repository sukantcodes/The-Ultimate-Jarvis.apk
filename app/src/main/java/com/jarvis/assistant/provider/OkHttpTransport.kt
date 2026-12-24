package com.jarvis.assistant.provider

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume

/**
 * The only class that touches the network for custom providers. Redirects are never followed (so a credential is
 * never replayed to another host), and exception messages never contain the URL, headers, or body of a request.
 */
class OkHttpTransport(base: OkHttpClient = OkHttpClient()) : HttpTransport {

    private val client: OkHttpClient = base.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()

    private fun build(spec: HttpRequestSpec): Request {
        val builder = try {
            Request.Builder().url(spec.url)
        } catch (e: IllegalArgumentException) {
            throw TransportException(TransportFailure.INVALID_URL, "The address is not a valid URL.")
        }
        spec.headers.forEach { (k, v) ->
            try { builder.header(k, v) } catch (e: IllegalArgumentException) {
                throw TransportException(TransportFailure.INVALID_URL, "A header name or value is not valid.")
            }
        }
        val body: RequestBody? = when (val b = spec.body) {
            null -> if (spec.method.equals("POST", true) || spec.method.equals("PUT", true)) ByteArray(0).toRequestBody(null) else null
            is HttpBody.Text -> b.content.toRequestBody(b.contentType.toMediaTypeOrNull())
            is HttpBody.Multipart -> {
                val mb = MultipartBody.Builder().setType(MultipartBody.FORM)
                for (p in b.parts) {
                    if (p.bytes != null) {
                        mb.addFormDataPart(p.name, p.filename ?: "file", p.bytes.toRequestBody(p.contentType?.toMediaTypeOrNull()))
                    } else {
                        mb.addFormDataPart(p.name, p.value.orEmpty())
                    }
                }
                mb.build()
            }
        }
        return builder.method(spec.method.uppercase(), body).build()
    }

    /**
     * [HttpRequestSpec.timeoutMs] is the caller's real budget and is honoured as written: a caller asking for
     * 20 s (web_fetch, search, Gmail) gets 20 s, never a hidden 180 s floor. For a one-shot [execute] it is the
     * overall call limit. For [streamLines] there is no overall limit (a long streamed answer must not be cut
     * while data is still arriving); there timeoutMs is the silence limit — how long the provider may say
     * nothing before the stream is abandoned. Chat callers pass 180-240 s for that, so streaming is unchanged.
     */
    private fun clientFor(spec: HttpRequestSpec, streaming: Boolean = false): OkHttpClient {
        val budgetMs = spec.timeoutMs.coerceAtLeast(1_000L)
        return client.newBuilder()
            .callTimeout(if (streaming) 0L else budgetMs, TimeUnit.MILLISECONDS)
            .connectTimeout(minOf(30_000L, budgetMs), TimeUnit.MILLISECONDS)
            .readTimeout(budgetMs, TimeUnit.MILLISECONDS)
            .writeTimeout(budgetMs, TimeUnit.MILLISECONDS)
            // OkHttp's own connection-failure retry can also replay a request; only allow it when replay is safe.
            .retryOnConnectionFailure(isSafeToReplay(spec))
            .build()
    }

    /**
     * A request may be sent again automatically only when sending it twice has the same effect as once:
     * safe/idempotent read methods, or any method carrying an explicit Idempotency-Key the server dedupes on.
     * POST/PUT/PATCH/DELETE without such a key are never blindly retried — a timeout can mean the server
     * already acted (email sent, file written, generation billed) and only the answer was lost.
     */
    private fun isSafeToReplay(spec: HttpRequestSpec): Boolean {
        if (spec.method.uppercase() in setOf("GET", "HEAD", "OPTIONS")) return true
        return spec.headers.keys.any { it.equals("Idempotency-Key", ignoreCase = true) }
    }

    private fun map(e: IOException): TransportException = when (e) {
        is TransportException -> e
        is SocketTimeoutException -> TransportException(TransportFailure.TIMEOUT, "The provider did not answer in time.")
        is SSLException -> TransportException(TransportFailure.TLS, "A secure connection could not be made.")
        is UnknownHostException -> TransportException(TransportFailure.UNREACHABLE, "The provider's address could not be found.")
        else -> if (e.message?.contains("timeout", true) == true)
            TransportException(TransportFailure.TIMEOUT, "The provider did not answer in time.")
        else TransportException(TransportFailure.UNREACHABLE, "The provider could not be reached.")
    }

    override suspend fun execute(request: HttpRequestSpec): HttpResponse {
        // Non-idempotent requests get exactly one attempt (see isSafeToReplay): retrying a timed-out POST
        // could send the email / write / order twice. The caller decides whether to try again.
        val maxAttempts = if (isSafeToReplay(request)) 3 else 1
        // timeoutMs bounds the whole execute() call, retries included: each attempt only gets the time left,
        // so 3 attempts can not turn a 20 s budget into 60 s.
        val deadlineMs = System.currentTimeMillis() + request.timeoutMs.coerceAtLeast(1_000L)
        var lastError: Throwable? = null
        for (attempt in 1..maxAttempts) {
            val remainingMs = deadlineMs - System.currentTimeMillis()
            if (remainingMs <= 0L) {
                throw TransportException(TransportFailure.TIMEOUT, "The provider did not answer in time.")
            }
            try {
                return executeOnce(request.copy(timeoutMs = remainingMs))
            } catch (e: TransportException) {
                lastError = e
                if (e.kind in setOf(TransportFailure.TIMEOUT, TransportFailure.UNREACHABLE) && attempt < maxAttempts) {
                    kotlinx.coroutines.delay(1000L * attempt)
                    continue
                }
                throw e
            }
        }
        throw lastError as? TransportException ?: TransportException(TransportFailure.UNREACHABLE, "Connection failed after $maxAttempts attempt(s).")
    }

    private suspend fun executeOnce(request: HttpRequestSpec): HttpResponse {
        val call = clientFor(request).newCall(build(request))
        return suspendCancellableCoroutine { cont: CancellableContinuation<HttpResponse> ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWith(Result.failure(map(e)))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            val ct = it.header("Content-Type").orEmpty().lowercase()
                            val headers = HashMap<String, String>()
                            for (name in it.headers.names()) headers[name.lowercase()] = it.header(name).orEmpty()
                            // Never call body.bytes()/string() here: they allocate the WHOLE body before any cap is applied, so a
                            // huge response (e.g. 175 MB) throws an uncatchable OutOfMemoryError. Read at most MAX_BODY bytes.
                            val capped = readCapped(it.body, MAX_BODY)
                            if (ct.startsWith("image/") || ct.startsWith("application/octet-stream")) {
                                Result.success(
                                    HttpResponse(it.code, "", headers, bodyBytes = if (capped.truncated) null else capped.bytes, truncated = capped.truncated)
                                )
                            } else {
                                Result.success(HttpResponse(it.code, decode(capped.bytes, it.body), headers, truncated = capped.truncated))
                            }
                        }
                    } catch (e: IOException) {
                        Result.failure(map(e))
                    }
                    if (cont.isActive) cont.resumeWith(result)
                }
            })
        }
    }

    override fun streamLines(request: HttpRequestSpec): Flow<String> = flow {
        val call = clientFor(request, streaming = true).newCall(build(request))
        try {
            val response = try { call.execute() } catch (e: IOException) { throw map(e) }
            response.use { r ->
                if (!r.isSuccessful) {
                    val text = try { decode(readCapped(r.body, ERROR_BODY_MAX).bytes, r.body) } catch (_: IOException) { "" }
                    throw HttpStatusException(r.code, text, r.header("Retry-After"))
                }
                val source = r.body?.source() ?: return@use
                // D62: Cap single SSE line size and total stream bytes to protect against runaway provider OOM.
                val maxLineBytes = 512L * 1024L
                val maxTotalBytes = 16L * 1024L * 1024L
                var totalBytes = 0L
                val lineBuf = okio.Buffer()
                try {
                    while (!source.exhausted()) {
                        val nl = source.indexOf('\n'.code.toByte(), 0L, maxLineBytes)
                        val line = if (nl >= 0L) {
                            totalBytes += nl + 1L
                            if (totalBytes > maxTotalBytes) {
                                throw TransportException(TransportFailure.UNREACHABLE, "Streaming response exceeded the 16 MB safety limit.")
                            }
                            lineBuf.clear()
                            source.read(lineBuf, nl)
                            source.skip(1L) // skip '\n'
                            if (lineBuf.size > 0L && lineBuf[lineBuf.size - 1L] == '\r'.code.toByte()) {
                                val raw = lineBuf.readUtf8(lineBuf.size - 1L)
                                lineBuf.clear()
                                raw
                            } else {
                                lineBuf.readUtf8()
                            }
                        } else {
                            // No newline within maxLineBytes: either final line before EOF or oversized line.
                            if (source.request(maxLineBytes + 1L) || source.buffer.size > maxLineBytes) {
                                throw TransportException(TransportFailure.UNREACHABLE, "Streaming response line exceeded the 512 KB safety limit.")
                            }
                            val avail = source.buffer.size
                            totalBytes += avail
                            if (totalBytes > maxTotalBytes) {
                                throw TransportException(TransportFailure.UNREACHABLE, "Streaming response exceeded the 16 MB safety limit.")
                            }
                            source.readUtf8()
                        }
                        emit(line)
                    }
                } catch (e: TransportException) {
                    throw e
                } catch (e: IOException) {
                    throw map(e)
                }
            }
        } finally {
            call.cancel()
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun probeWebSocket(request: HttpRequestSpec, firstMessage: String, timeoutMs: Long): WsProbe {
        val req = build(request.copy(method = "GET", body = null))
        val ws = client.newBuilder().readTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        return suspendCancellableCoroutine { cont ->
            var socket: WebSocket? = null
            val finished = java.util.concurrent.atomic.AtomicBoolean(false)
            fun done(r: WsProbe) {
                if (finished.compareAndSet(false, true)) {
                    try { socket?.close(1000, null) } catch (_: Exception) {}
                    if (cont.isActive) cont.resume(r)
                }
            }
            val timer = java.util.Timer(true)
            timer.schedule(object : java.util.TimerTask() {
                override fun run() { done(WsProbe(false, "No answer from the provider before the timeout.")) }
            }, timeoutMs)
            socket = ws.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(firstMessage) }
                override fun onMessage(webSocket: WebSocket, text: String) { handle(text) }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) { handle(bytes.utf8()) }
                private fun handle(text: String) {
                    if (text.contains("setupComplete") || text.contains("setup_complete")) done(WsProbe(true, "setupComplete"))
                    else done(WsProbe(false, text.take(300)))
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    done(WsProbe(false, "The connection was refused or dropped.", response?.code))
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    done(WsProbe(false, "Closed by the provider (code $code): ${reason.take(200)}"))
                }
            })
            cont.invokeOnCancellation { timer.cancel(); socket?.cancel() }
        }
    }

    private class Capped(val bytes: ByteArray, val truncated: Boolean)

    /**
     * Reads at most [max] bytes of [body] and stops. Memory use is bounded by [max] no matter how large the response
     * is; anything beyond is abandoned (closing the response drops the connection instead of downloading it).
     */
    private fun readCapped(body: ResponseBody?, max: Int): Capped {
        if (body == null) return Capped(ByteArray(0), false)
        val source = body.source()
        source.request(max.toLong() + 1L)                       // buffers at most max + 1 bytes
        val available = source.buffer.size
        val truncated = available > max
        return Capped(source.readByteArray(minOf(available, max.toLong())), truncated)
    }

    private fun decode(bytes: ByteArray, body: ResponseBody?): String {
        val charset = try { body?.contentType()?.charset(Charsets.UTF_8) } catch (_: Exception) { null } ?: Charsets.UTF_8
        return String(bytes, charset)
    }

    companion object {
        private const val MAX_BODY = 8 * 1024 * 1024
        private const val ERROR_BODY_MAX = 256 * 1024          // an error message never needs more than this
    }
}
