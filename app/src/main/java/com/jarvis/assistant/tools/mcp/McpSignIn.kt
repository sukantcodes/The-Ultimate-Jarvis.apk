package com.jarvis.assistant.tools.mcp

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.jarvis.assistant.provider.AndroidKeyVault
import com.jarvis.assistant.provider.ProviderRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException

/**
 * Runs the browser half of a sign-in. It lives outside any screen, because Jarvis is in the background while the
 * person is on the app's login page. The answer comes back to a one-off listener on this phone only (127.0.0.1).
 */
object McpSignIn {
    const val RETURN_LINK = "com.jarvis.assistant://connected"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running: Job? = null
    @Volatile private var listener: ServerSocket? = null

    fun oauth(context: Context): McpOAuth {
        val vault = AndroidKeyVault(context.applicationContext)
        return McpOAuth(ProviderRuntime.transport(), object : OAuthTokenVault {
            override fun read(id: String): String? = vault.load(id)?.reveal()
            override fun write(id: String, value: String): Boolean = vault.store(id, value)
            override fun erase(id: String) = vault.delete(id)
        })
    }

    /** Opens the login page; [onResult] receives null on success, otherwise what went wrong. Runs on the main thread. */
    @Synchronized
    fun start(context: Context, config: McpServerConfig, server: McpOAuth.Server, onResult: (String?) -> Unit) {
        val app = context.applicationContext
        running?.cancel()
        runCatching { listener?.close() }
        running = scope.launch {
            val problem = try {
                signIn(app, config, server)
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                e.message ?: "Login nahi ho paaya"
            }
            withContext(Dispatchers.Main) { onResult(problem) }
        }
    }

    private suspend fun signIn(app: Context, config: McpServerConfig, server: McpOAuth.Server) {
        val oauth = oauth(app)
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { socket ->
            listener = socket
            val redirect = "http://127.0.0.1:${socket.localPort}/callback"
            val client = oauth.register(server, redirect)
            val state = McpOAuth.random(16)
            val pkce = McpOAuth.pkce()
            val page = oauth.authorizationUrl(server, client, redirect, state, pkce)
            app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val answer = awaitCallback(socket, state)
            answer.getQueryParameter("iss")?.let { if (server.issuer != null && it != server.issuer) error("Login kisi aur server se aaya") }
            val code = answer.getQueryParameter("code")
                ?: error(answer.getQueryParameter("error_description") ?: "Login cancel ho gaya")
            oauth.finish(config.key, config.url, server, client, redirect, code, pkce)
        }
        McpConfigStore.get(app).save(config)
        McpRuntime.refresh(app)
    }

    private fun awaitCallback(socket: ServerSocket, state: String): Uri {
        val deadline = System.currentTimeMillis() + 5 * 60_000L
        while (System.currentTimeMillis() < deadline) {
            socket.soTimeout = (deadline - System.currentTimeMillis()).coerceAtLeast(1L).toInt()
            val peer = try { socket.accept() } catch (e: SocketTimeoutException) { break }
            peer.use {
                it.soTimeout = 5_000
                val line = runCatching { it.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty()
                val target = line.split(' ').getOrNull(1).orEmpty()
                val uri = Uri.parse("http://127.0.0.1$target")
                // Anything without the right state (favicon, another app poking the port) is ignored.
                if (uri.path == "/callback" && uri.getQueryParameter("state") == state) {
                    val body = "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>" +
                        "<body style='font-family:sans-serif;text-align:center;padding:48px'><h2>Jarvis</h2>" +
                        "<p><a href='$RETURN_LINK' style='font-size:20px'>Jarvis par wapas jao</a></p>" +
                        "<script>location.href='$RETURN_LINK'</script></body></html>"
                    val bytes = body.toByteArray()
                    it.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes)
                        flush()
                    }
                    return uri
                }
                runCatching { it.getOutputStream().write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()) }
            }
        }
        error("Login ka time khatam ho gaya, dobara Connect dabao")
    }
}
