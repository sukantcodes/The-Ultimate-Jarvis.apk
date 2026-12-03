package com.jarvis.assistant.dsh

import android.content.Context
import com.google.gson.Gson
import com.jarvis.assistant.provider.AuthMethod
import com.jarvis.assistant.provider.ProviderError
import com.jarvis.assistant.provider.ProviderErrorKind
import com.jarvis.assistant.provider.ProviderException
import com.jarvis.assistant.provider.TokenUsage
import com.jarvis.assistant.tools.terminal.TermuxBackend
import com.jarvis.assistant.tools.terminal.TermuxBridgeSpec
import com.jarvis.assistant.tools.terminal.TermuxProcessControl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Executes tasks via `dsh --profile headless --json` inside Termux using the existing [TermuxBackend] bridge.
 *
 * Uses three ephemeral `127.0.0.1` loopback sockets:
 * 1. Authenticated one-shot JSON config sync & prompt delivery (keeps secrets out of Intent extras and cmdline).
 * 2. Live NDJSON `stdout` streaming into Jarvis ChatBox.
 * 3. Live `stderr` diagnostic & error streaming.
 */
class DshTermuxRunner(
    private val context: Context,
    private val spec: TermuxBridgeSpec = TermuxBridgeSpec()
) : DshRunner {

    private val termuxBackend = TermuxBackend(context, spec)
    private val gson = Gson()
    private val random = SecureRandom()

    override suspend fun run(request: DshExecutionRequest, callbacks: DshStreamCallbacks): DshRunOutcome {
        if (!TermuxBackend.isInstalled(context)) {
            throw ProviderException(
                ProviderError(
                    ProviderErrorKind.INVALID_CONFIG,
                    "DeepSeek Harness requires Termux, which is not installed on this device."
                )
            )
        }

        val syncJsonBytes = buildSyncPayloadJson(request).toByteArray(Charsets.UTF_8)
        val nonce = generateNonce()
        val token = TermuxProcessControl.newToken()

        val syncServer = openLoopbackServer()
        val outServer = openLoopbackServer()
        val errServer = openLoopbackServer()

        val resultDeferred = CompletableDeferred<TermuxResult>()
        val streamsDone = CountDownLatch(2)

        val finalEventRef = AtomicReference<DshEvent.FinalResult?>(null)
        val streamErrorRef = AtomicReference<DshEvent.StreamError?>(null)
        val sessionIdRef = AtomicReference("")
        val totalUsageRef = AtomicReference<TokenUsage?>(null)
        val toolCallCount = java.util.concurrent.atomic.AtomicInteger(0)
        val collectedText = StringBuilder()
        val stderrBuffer = StringBuilder()
        val rawTextLock = Any()

        val syncThread = startSyncServerThread(syncServer, nonce, syncJsonBytes, request.timeoutMs)
        val outThread = startOutputReaderThread(outServer, streamsDone, request.timeoutMs) { line ->
            val ev = DshNdjsonParser.parseLine(line)
            if (ev != null) {
                when (ev) {
                    is DshEvent.SessionStarted -> {
                        sessionIdRef.set(ev.sessionId)
                        callbacks.onSessionStarted(ev.sessionId, ev.cwd)
                    }
                    is DshEvent.StepStatus -> {
                        ev.usage?.let { u ->
                            val prev = totalUsageRef.get()
                            val merged = if (prev == null) u else TokenUsage(
                                prev.input + u.input,
                                prev.output + u.output,
                                prev.total + u.total
                            )
                            totalUsageRef.set(merged)
                            callbacks.onUsage(merged)
                        }
                        if (ev.phase == "turn_start") callbacks.onActivity("DSH started turn ${ev.turn}…")
                        else if (ev.phase == "step_start") callbacks.onActivity("DSH step ${ev.step}…")
                        if (ev.reasonKind == "error" && !ev.reasonErrorMessage.isNullOrBlank()) {
                            streamErrorRef.compareAndSet(
                                null,
                                DshEvent.StreamError(ev.reasonErrorMessage, ev.reasonErrorCode)
                            )
                        }
                    }
                    is DshEvent.ThinkingDelta -> {
                        if (ev.text.isNotEmpty()) callbacks.onThinkingDelta(DshErrorMapper.redact(ev.text, request))
                    }
                    is DshEvent.TextDelta -> {
                        if (ev.text.isNotEmpty()) {
                            val clean = DshErrorMapper.redact(ev.text, request)
                            synchronized(rawTextLock) { collectedText.append(clean) }
                            callbacks.onTextDelta(clean)
                        }
                    }
                    is DshEvent.ToolCallStarted -> {
                        toolCallCount.incrementAndGet()
                        callbacks.onToolCallStarted(ev)
                    }
                    is DshEvent.ToolCallResult -> callbacks.onToolCallResult(ev)
                    is DshEvent.FinalResult -> finalEventRef.set(ev)
                    is DshEvent.StreamError -> {
                        val safeMsg = DshErrorMapper.redact(ev.message, request)
                        streamErrorRef.set(ev.copy(message = safeMsg))
                        callbacks.onStderr("Error: $safeMsg")
                    }
                }
            } else if (line.isNotBlank()) {
                val clean = DshErrorMapper.redact(line, request)
                val delta = synchronized(rawTextLock) {
                    val first = collectedText.isEmpty()
                    if (!first) collectedText.append('\n')
                    collectedText.append(clean)
                    if (first) clean else "\n$clean"
                }
                callbacks.onTextDelta(delta)
            }
        }
        val errThread = startStderrReaderThread(errServer, streamsDone, request.timeoutMs) { line ->
            val safe = DshErrorMapper.redact(line, request)
            if (safe.isNotBlank()) {
                synchronized(rawTextLock) {
                    if (stderrBuffer.length < 32_768) {
                        if (stderrBuffer.isNotEmpty()) stderrBuffer.append('\n')
                        stderrBuffer.append(safe)
                    }
                }
                callbacks.onStderr(safe)
            }
        }

        val trackedScript = DshBridgeScript.buildTermuxLaunchScript(
            token = token,
            syncPort = syncServer.localPort,
            outPort = outServer.localPort,
            errPort = errServer.localPort,
            nonce = nonce
        )

        var handle: TermuxBackend.RawHandle? = null
        try {
            handle = try {
                termuxBackend.launchRaw(
                    trackedScript = trackedScript,
                    killToken = token,
                    listener = object : TermuxBackend.RawResultListener {
                        override fun onResult(exitCode: Int?, err: Int?, errmsg: String?, stdout: String, stderr: String) {
                            resultDeferred.complete(TermuxResult(exitCode, err, errmsg, stdout, stderr))
                        }
                    }
                )
            } catch (e: SecurityException) {
                throw ProviderException(
                    DshErrorMapper.fromFailure("TERMUX_PERMISSION_DENIED", e.message ?: "Termux refused the command.", null, false, request)
                )
            } catch (e: Exception) {
                throw ProviderException(
                    DshErrorMapper.fromFailure("TERMUX_NOT_INSTALLED", e.message ?: "Could not start DSH in Termux.", null, false, request)
                )
            }

            return coroutineScope {
                val activeHandle = handle
                val job = coroutineContext[kotlinx.coroutines.Job]
                val reg = job?.invokeOnCompletion { cause ->
                    if (cause is CancellationException) {
                        activeHandle.kill()
                        closeQuietly(syncServer)
                        closeQuietly(outServer)
                        closeQuietly(errServer)
                    }
                }

                try {
                    val termuxResult = withContext(Dispatchers.IO) {
                        withTimeoutOrNull(request.timeoutMs) {
                            val res = resultDeferred.await()
                            // Allow loopback readers a short window to flush trailing buffered lines before closing
                            streamsDone.await(3_000L, TimeUnit.MILLISECONDS)
                            res
                        }
                    }

                    if (termuxResult == null) {
                        activeHandle.kill()
                        throw ProviderException(
                            DshErrorMapper.fromFailure(
                                "TIMEOUT",
                                "DeepSeek Harness timed out after ${request.timeoutMs / 1000L} seconds.",
                                null,
                                timedOut = true,
                                request = request
                            )
                        )
                    }

                    if (termuxResult.err != null && termuxResult.err != -1 && !termuxResult.errmsg.isNullOrBlank()) {
                        throw ProviderException(
                            DshErrorMapper.fromFailure(
                                "TERMUX_BRIDGE_ERROR",
                                termuxResult.errmsg,
                                termuxResult.exitCode,
                                timedOut = false,
                                request = request
                            )
                        )
                    }

                    // Surface any fallback output printed directly if loopback was rejected late
                    val fallbackErr = DshErrorMapper.redact(termuxResult.stderr, request)
                    val combinedStderr = synchronized(rawTextLock) {
                        if (fallbackErr.isNotBlank() && stderrBuffer.isEmpty()) fallbackErr else stderrBuffer.toString()
                    }
                    val exit = termuxResult.exitCode ?: 0
                    val streamErr = streamErrorRef.get()
                    val finalEv = finalEventRef.get()

                    if (streamErr != null || (finalEv != null && finalEv.reasonKind == "error") || exit != 0) {
                        val errCode = streamErr?.code ?: finalEv?.errorCode
                        val errMsg = streamErr?.message
                            ?.ifBlank { null }
                            ?: finalEv?.errorMessage?.ifBlank { null }
                            ?: combinedStderr.ifBlank { termuxResult.stdout }
                        throw ProviderException(
                            DshErrorMapper.fromFailure(errCode, errMsg, exit, timedOut = false, request = request)
                        )
                    }

                    val finalText = DshErrorMapper.redact(
                        finalEv?.text?.takeIf { it.isNotEmpty() }
                            ?: synchronized(rawTextLock) { collectedText.toString() }.ifBlank { termuxResult.stdout },
                        request
                    )
                    if (finalText.isBlank() && toolCallCount.get() == 0) {
                        throw ProviderException(
                            ProviderError(
                                ProviderErrorKind.INVALID_RESPONSE,
                                combinedStderr.ifBlank { "DeepSeek Harness finished without returning an answer." }
                            )
                        )
                    }

                    DshRunOutcome(
                        finalText = finalText,
                        usage = totalUsageRef.get(),
                        toolCalls = toolCallCount.get(),
                        sessionId = sessionIdRef.get()
                    )
                } finally {
                    reg?.dispose()
                }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                handle?.kill()
                closeQuietly(syncServer)
                closeQuietly(outServer)
                closeQuietly(errServer)
            }
            throw e
        } finally {
            syncJsonBytes.fill(0)
            closeQuietly(syncServer)
            closeQuietly(outServer)
            closeQuietly(errServer)
            syncThread.interrupt()
            outThread.interrupt()
            errThread.interrupt()
        }
    }

    private fun buildSyncPayloadJson(request: DshExecutionRequest): String {
        val secretStr = if (request.provider.authMethod == AuthMethod.NONE) null else request.apiKey?.takeIf { !it.isBlank }?.reveal()
        val root = linkedMapOf<String, Any?>(
            "syncOnly" to false,
            "sync" to linkedMapOf(
                "providerId" to request.provider.providerKey,
                "displayName" to request.provider.displayName,
                "api" to request.provider.piAiApi,
                "baseUrl" to request.provider.baseUrl,
                "apiKeyEnv" to request.provider.apiKeyEnv,
                "authMethod" to request.provider.authMethod.id,
                "authHeaderName" to request.provider.authHeaderName,
                "apiKey" to secretStr,
                "modelId" to request.provider.modelName,
                "supportsImages" to request.provider.supportsImages,
                "supportsDeveloperRole" to request.provider.supportsDeveloperRole,
                "maxTokensField" to request.provider.maxTokensField,
                "extraHeaders" to request.provider.extraHeaders
            ),
            "runtime" to linkedMapOf(
                "permissionMode" to request.policy.permissionMode,
                "approvalPolicy" to request.policy.approvalPolicy,
                "disableTools" to request.policy.disableTools
            ),
            "prompt" to linkedMapOf(
                "systemPrompt" to request.systemPrompt
            ),
            "task" to request.taskPrompt,
            "workdir" to request.workdir
        )
        return gson.toJson(root)
    }

    private fun openLoopbackServer(): ServerSocket =
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))

    private fun generateNonce(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun startSyncServerThread(
        server: ServerSocket,
        expectedNonce: String,
        payloadBytes: ByteArray,
        timeoutMs: Long
    ): Thread = Thread {
        try {
            server.soTimeout = timeoutMs.coerceIn(10_000L, 120_000L).toInt()
            server.accept().use { client ->
                client.soTimeout = 10_000
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                val received = reader.readLine().orEmpty().trim()
                val valid = MessageDigest.isEqual(
                    received.toByteArray(Charsets.UTF_8),
                    expectedNonce.toByteArray(Charsets.UTF_8)
                )
                if (valid) {
                    client.getOutputStream().apply {
                        write(payloadBytes)
                        flush()
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            closeQuietly(server)
        }
    }.apply { isDaemon = true; name = "jarvis-dsh-sync"; start() }

    private fun startOutputReaderThread(
        server: ServerSocket,
        latch: CountDownLatch,
        timeoutMs: Long,
        onLine: (String) -> Unit
    ): Thread = Thread {
        try {
            server.soTimeout = (timeoutMs + 15_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            server.accept().use { client ->
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    onLine(line)
                }
            }
        } catch (_: Exception) {
        } finally {
            latch.countDown()
            closeQuietly(server)
        }
    }.apply { isDaemon = true; name = "jarvis-dsh-stdout"; start() }

    private fun startStderrReaderThread(
        server: ServerSocket,
        latch: CountDownLatch,
        timeoutMs: Long,
        onLine: (String) -> Unit
    ): Thread = Thread {
        try {
            server.soTimeout = (timeoutMs + 15_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            server.accept().use { client ->
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    onLine(line)
                }
            }
        } catch (_: Exception) {
        } finally {
            latch.countDown()
            closeQuietly(server)
        }
    }.apply { isDaemon = true; name = "jarvis-dsh-stderr"; start() }

    private fun closeQuietly(server: ServerSocket) {
        try { server.close() } catch (_: Exception) {}
    }

    private data class TermuxResult(
        val exitCode: Int?,
        val err: Int?,
        val errmsg: String?,
        val stdout: String,
        val stderr: String
    )
}
