package com.jarvis.assistant.agentcore

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.connection.channel.direct.PTYMode
import net.schmizz.sshj.connection.channel.direct.Session
import net.schmizz.sshj.connection.channel.forwarded.RemotePortForwarder
import net.schmizz.sshj.connection.channel.forwarded.SocketForwardingConnectListener
import net.schmizz.sshj.transport.verification.PromiscuousVerifier
import net.schmizz.sshj.userauth.method.AuthNone
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Security
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Instant Temporary Public Link (guide: Jarvis-Public-Link-Guide.txt).
 *
 * Three parts, deliberately separate so one can recover without the others:
 *  1. [ShareServer] — NanoHTTPD on 127.0.0.1:8090 serving exactly one chosen
 *     file/folder, token-checked, canonical-path safe.
 *  2. [PinggyTunnel] — sshj SSH connection to a.pinggy.io:443 with remote
 *     port forwarding; the public https URL is parsed from the session output.
 *  3. [PublicLinkService] — foreground service + notification with a
 *     "Band karo" action, so Android does not kill the link in background.
 *
 * [PublicLinkManager] ties them together: one link at a time, expiry chosen
 * by the user (10/30/60 min, default 10), a 20-second watchdog that rebuilds
 * a dropped tunnel (new URL, user notified) and stops everything at expiry.
 * Model/provider independent: this is an app-level Agent Core tool.
 */

/** Pure logic, unit-tested without Android. */
object PublicLinkLogic {
    const val LOCAL_PORT = 8090
    val EXPIRY_CHOICES = listOf(10, 30, 60)
    const val DEFAULT_EXPIRY_MINUTES = 10

    private val secureRandom = SecureRandom()

    /** 128-bit random token, URL-safe. Never derived from time or device data. */
    fun newToken(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** Constant-time token check; null/blank never passes. */
    fun tokenMatches(expected: String, provided: String?): Boolean {
        if (expected.isEmpty() || provided.isNullOrEmpty()) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8)
        )
    }

    /** Only 10/30/60 are offered; anything else falls back to the default 10. */
    fun normalizeExpiryMinutes(requested: Int?): Int =
        if (requested in EXPIRY_CHOICES) requested!! else DEFAULT_EXPIRY_MINUTES

    fun expiresAt(nowMs: Long, expiryMinutes: Int): Long =
        nowMs + normalizeExpiryMinutes(expiryMinutes) * 60_000L

    fun remainingMs(expiresAtMs: Long, nowMs: Long): Long =
        (expiresAtMs - nowMs).coerceAtLeast(0)

    private val pinggyUrlRegex = Regex(
        """https://[A-Za-z0-9][A-Za-z0-9-]*\.(?:run\.pinggy-free\.link|free\.pinggy\.net)"""
    )

    /** First Pinggy public URL in SSH session output, or null. Never invents one. */
    fun parsePinggyUrl(output: String): String? =
        pinggyUrlRegex.find(output)?.value?.lowercase()

    data class Request(val action: String, val path: String?, val expiryMinutes: Int)

    /**
     * Tool input, two accepted shapes:
     *  - JSON: {"action":"start","path":"projects/site","expiry_minutes":30}
     *  - plain: "start projects/site 30" / "stop" / "status" / "" (= status)
     */
    fun parseRequest(input: String): Request {
        val trimmed = input.trim()
        if (trimmed.startsWith("{")) {
            val json = runCatching { JSONObject(trimmed) }.getOrNull()
            if (json != null) {
                val action = json.optString("action", "status").lowercase()
                val path = json.optString("path").takeIf { it.isNotBlank() }
                val minutes = if (json.has("expiry_minutes")) json.optInt("expiry_minutes") else null
                return Request(normalizeAction(action), path, normalizeExpiryMinutes(minutes))
            }
        }
        val parts = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return Request("status", null, DEFAULT_EXPIRY_MINUTES)
        val action = normalizeAction(parts[0].lowercase())
        if (action != "start") return Request(action, null, DEFAULT_EXPIRY_MINUTES)
        val rest = parts.drop(1)
        val minutes = rest.lastOrNull()?.toIntOrNull()
        val pathParts = if (minutes != null) rest.dropLast(1) else rest
        return Request(
            "start",
            pathParts.joinToString(" ").takeIf { it.isNotBlank() },
            normalizeExpiryMinutes(minutes)
        )
    }

    private fun normalizeAction(raw: String): String = when (raw) {
        "start", "banao", "create", "open" -> "start"
        "stop", "band", "close", "end" -> "stop"
        else -> "status"
    }

    fun mimeType(fileName: String): String =
        when (fileName.substringAfterLast('.', "").lowercase()) {
            "html", "htm" -> "text/html; charset=utf-8"
            "css" -> "text/css; charset=utf-8"
            "js", "mjs" -> "application/javascript; charset=utf-8"
            "json" -> "application/json; charset=utf-8"
            "txt", "md" -> "text/plain; charset=utf-8"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "svg" -> "image/svg+xml"
            "ico" -> "image/x-icon"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "pdf" -> "application/pdf"
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "woff2" -> "font/woff2"
            "woff" -> "font/woff"
            "ttf" -> "font/ttf"
            else -> "application/octet-stream"
        }
}

/**
 * Serves exactly [root] (one file, or one folder) on loopback only.
 * Every request needs the token: ?t=..., x-share-token header, or the cookie
 * set after the first valid ?t= visit (so a website's css/js/images load).
 */
class ShareServer(
    private val root: File,
    private val accessToken: String,
    port: Int = PublicLinkLogic.LOCAL_PORT
) : NanoHTTPD("127.0.0.1", port) {

    override fun serve(session: IHTTPSession): Response {
        val provided = session.parameters["t"]?.firstOrNull()
            ?: session.headers["x-share-token"]
            ?: cookieToken(session.headers["cookie"])
        if (!PublicLinkLogic.tokenMatches(accessToken, provided)) {
            return text(Response.Status.FORBIDDEN, "Ye link band ho chuka hai ya galat hai.")
        }

        val file = resolve(session.uri) ?: return text(Response.Status.NOT_FOUND, "Nahi mila.")
        val mime = PublicLinkLogic.mimeType(file.name)
        val length = file.length()

        // Range support so video/audio can seek and large files resume.
        val range = session.headers["range"]
        val response: Response
        if (range != null && range.startsWith("bytes=") && length > 0) {
            val spec = range.removePrefix("bytes=").substringBefore(',').trim()
            val start = spec.substringBefore('-').toLongOrNull()
            val end = spec.substringAfter('-', "").toLongOrNull()
            val from = when {
                start != null -> start
                end != null -> (length - end).coerceAtLeast(0)
                else -> 0L
            }
            val to = if (start != null && end != null) end else length - 1
            if (from > to || from >= length) {
                return text(Response.Status.RANGE_NOT_SATISFIABLE, "Range sahi nahi hai.")
                    .apply { addHeader("Content-Range", "bytes */$length") }
            }
            val stream = FileInputStream(file)
            stream.skip(from)
            response = newFixedLengthResponse(
                Response.Status.PARTIAL_CONTENT, mime, stream, to - from + 1
            ).apply {
                addHeader("Content-Range", "bytes $from-$to/$length")
                addHeader("Accept-Ranges", "bytes")
            }
        } else {
            response = newFixedLengthResponse(
                Response.Status.OK, mime, FileInputStream(file), length
            ).apply { addHeader("Accept-Ranges", "bytes") }
        }

        // First valid ?t= visit plants the cookie for the page's own assets.
        if (session.parameters["t"]?.firstOrNull() != null) {
            response.addHeader(
                "Set-Cookie",
                "jarvis_share=$accessToken; Path=/; HttpOnly; SameSite=Lax"
            )
        }
        response.addHeader("Cache-Control", "no-store")
        return response
    }

    private fun cookieToken(cookieHeader: String?): String? =
        cookieHeader?.split(';')
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("jarvis_share=") }
            ?.removePrefix("jarvis_share=")

    /** Canonical-path safety: nothing outside [root] is ever served. */
    private fun resolve(uri: String): File? {
        val cleanRoot = root.canonicalFile
        if (cleanRoot.isFile) {
            // Single-file share: "/" and "/<name>" both serve that one file.
            val path = uri.removePrefix("/")
            return if (path.isEmpty() || path == cleanRoot.name) cleanRoot else null
        }
        var path = uri.removePrefix("/")
        if (path.isEmpty()) path = "index.html"
        val candidate = File(cleanRoot, path).canonicalFile
        val inside = candidate.path == cleanRoot.path ||
            candidate.path.startsWith(cleanRoot.path + File.separator)
        if (!inside) return null
        if (candidate.isDirectory) {
            val index = File(candidate, "index.html").canonicalFile
            return if (index.isFile && index.path.startsWith(cleanRoot.path + File.separator)) index else null
        }
        return if (candidate.isFile) candidate else null
    }

    private fun text(status: Response.Status, body: String): Response =
        newFixedLengthResponse(status, "text/plain; charset=utf-8", body)
            .apply { addHeader("Cache-Control", "no-store") }
}

/**
 * Pinggy free SSH tunnel. No account, no key: connect to a.pinggy.io:443,
 * ask for remote forwarding of the local port, read the public URL from the
 * session output. The output format can change on Pinggy's side; when no URL
 * is found the caller reports failure honestly instead of inventing a link.
 */
class PinggyTunnel {
    @Volatile private var ssh: SSHClient? = null
    @Volatile private var session: Session? = null
    @Volatile var publicUrl: String? = null
        private set

    /** Blocking; call from a background thread. Returns the URL or throws. */
    fun start(localPort: Int = PublicLinkLogic.LOCAL_PORT): String {
        ensureBouncyCastle()
        val client = SSHClient()
        client.addHostKeyVerifier(PromiscuousVerifier())
        client.connectTimeout = 20_000
        client.connect(HOST, PORT)
        authenticate(client)
        runCatching { client.connection.keepAlive.keepAliveInterval = 15 }
        ssh = client

        // Remote forwarding: port 0 = "jo port tum do wahi chalega".
        client.remotePortForwarder.bind(
            RemotePortForwarder.Forward(0),
            SocketForwardingConnectListener(InetSocketAddress("127.0.0.1", localPort))
        )

        val output = StringBuilder()
        val found = CountDownLatch(1)
        val shellSession = client.startSession()
        session = shellSession
        val stream = try {
            shellSession.allocatePTY("vt100", 120, 40, 0, 0, emptyMap<PTYMode, Int>())
            shellSession.startShell().inputStream
        } catch (e: Exception) {
            // Some server setups refuse a shell; an exec channel still
            // receives the banner/URL text on Pinggy-style services.
            shellSession.exec("true").inputStream
        }
        Thread {
            try {
                val buffer = ByteArray(4096)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    synchronized(output) {
                        output.append(String(buffer, 0, read, Charsets.UTF_8))
                        if (output.length > 16_384) output.delete(0, output.length - 16_384)
                    }
                    if (PublicLinkLogic.parsePinggyUrl(output.toString()) != null) {
                        found.countDown()
                    }
                }
            } catch (_: Exception) {
                // Stream closed (tunnel stopped or dropped); watchdog handles it.
            } finally {
                found.countDown()
            }
        }.apply { isDaemon = true; name = "pinggy-output" }.start()

        found.await(URL_WAIT_MS, TimeUnit.MILLISECONDS)
        val url = PublicLinkLogic.parsePinggyUrl(output.toString())
            ?: throw IllegalStateException(
                "Tunnel se link nahi mila. Pinggy ka jawab: " +
                    output.toString().replace(Regex("\\s+"), " ").trim().take(300)
                        .ifBlank { "(khaali jawab)" }
            )
        publicUrl = url
        return url
    }

    private fun authenticate(client: SSHClient) {
        // Free tier: no account. Try "none" auth first, then empty password.
        try {
            client.auth(USER, AuthNone())
            return
        } catch (_: Exception) {
            // fall through to password attempt
        }
        client.authPassword(USER, "")
    }

    fun isAlive(): Boolean =
        ssh?.isConnected == true && ssh?.isAuthenticated == true &&
            (session?.isOpen ?: true)

    fun stop() {
        runCatching { session?.close() }
        runCatching { ssh?.disconnect() }
        session = null
        ssh = null
        publicUrl = null
    }

    companion object {
        private const val HOST = "a.pinggy.io"
        private const val PORT = 443
        private const val USER = "pinggy"
        private const val URL_WAIT_MS = 45_000L

        @Volatile private var bcRegistered = false

        /** Android ships a stripped BouncyCastle; sshj needs the full provider. */
        fun ensureBouncyCastle() {
            if (bcRegistered) return
            synchronized(this) {
                if (bcRegistered) return
                runCatching {
                    Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
                    Security.addProvider(BouncyCastleProvider())
                }
                bcRegistered = true
            }
        }
    }
}

/** Foreground service: notification shows the live link + "Band karo". */
class PublicLinkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            PublicLinkManager.stop(this)
            stopSelf()
            return START_NOT_STICKY
        }
        val link = intent?.getStringExtra(EXTRA_LINK).orEmpty()
        val expiresAt = intent?.getLongExtra(EXTRA_EXPIRES_AT, 0L) ?: 0L
        val expiryText = if (expiresAt > 0) {
            " · " + SimpleDateFormat("h:mm a", Locale.US).format(Date(expiresAt)) + " tak"
        } else ""

        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Jarvis public link", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, PublicLinkService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Jarvis link chal raha hai$expiryText")
            .setContentText(link)
            .setStyle(NotificationCompat.BigTextStyle().bigText(link))
            .addAction(0, "Band karo", stopIntent)
            .setOngoing(true)
            .build()
        val inForeground = com.jarvis.assistant.background.ForegroundStartGuard.promote(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (com.jarvis.assistant.background.ForegroundStartGuard.promoted(this) || !inForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "jarvis_public_link"
        private const val NOTIFICATION_ID = 8091
        private const val ACTION_STOP = "com.jarvis.assistant.PUBLIC_LINK_STOP"
        private const val EXTRA_LINK = "link"
        private const val EXTRA_EXPIRES_AT = "expiresAt"

        fun start(context: Context, link: String, expiresAt: Long) {
            runCatching {
                com.jarvis.assistant.background.ForegroundStartGuard.start(
                    context,
                    Intent(context, PublicLinkService::class.java)
                        .putExtra(EXTRA_LINK, link)
                        .putExtra(EXTRA_EXPIRES_AT, expiresAt)
                )
            }
        }

        fun stop(context: Context) {
            runCatching { com.jarvis.assistant.background.ForegroundStartGuard.stop(context, Intent(context, PublicLinkService::class.java)) }
        }
    }
}

object PublicLinkManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: ShareServer? = null
    private var tunnel: PinggyTunnel? = null
    private var watchdog: Job? = null

    @Volatile var currentLink: String? = null
        private set
    @Volatile var expiresAtMs: Long = 0
        private set
    @Volatile var sharedDescription: String? = null
        private set

    /**
     * Resolve what would be shared, without starting anything. Used for the
     * approval summary so the user sees exactly what goes public.
     * Relative paths resolve inside filesDir/workspace; no path = workspace
     * root, which must contain index.html (never share the whole phone).
     */
    fun resolveTarget(context: Context, path: String?): File {
        val workspace = File(context.filesDir, "workspace").canonicalFile
        val target = when {
            path.isNullOrBlank() -> workspace
            path.startsWith("/") -> File(path).canonicalFile
            else -> File(workspace, path).canonicalFile
        }
        require(target.exists()) {
            "Share karne ke liye ye nahi mila: ${path ?: "workspace"}. Sahi file/folder ka path do."
        }
        if (target.isDirectory && !File(target, "index.html").isFile) {
            throw IllegalArgumentException(
                "Is folder me index.html nahi hai: ${target.name}. Website wala folder do, ya ek file ka path do."
            )
        }
        return target
    }

    fun describeTarget(context: Context, path: String?): String {
        val target = resolveTarget(context, path)
        return describe(target)
    }

    private fun describe(target: File): String =
        if (target.isFile) {
            "File: ${target.name} (${formatSize(target.length())})"
        } else {
            val files = target.walkTopDown().count { it.isFile }
            "Folder: ${target.name} ($files files)"
        }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
        bytes >= 1_000 -> String.format(Locale.US, "%.1f KB", bytes / 1_000.0)
        else -> "$bytes B"
    }

    /**
     * Start (blocking until the tunnel answers or fails; call off main thread).
     * One link at a time: any previous link is stopped first.
     */
    @Synchronized
    fun start(context: Context, path: String?, expiryMinutes: Int): String {
        val appContext = context.applicationContext
        val target = resolveTarget(appContext, path)
        stopInternal(appContext)

        val minutes = PublicLinkLogic.normalizeExpiryMinutes(expiryMinutes)
        val token = PublicLinkLogic.newToken()
        expiresAtMs = PublicLinkLogic.expiresAt(System.currentTimeMillis(), minutes)
        sharedDescription = describe(target)

        val shareServer = ShareServer(target, token)
        try {
            shareServer.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
            server = shareServer
            val pinggy = PinggyTunnel()
            tunnel = pinggy
            val url = pinggy.start()
            val link = "$url/?t=$token"
            currentLink = link
            PublicLinkService.start(appContext, link, expiresAtMs)
            startWatchdog(appContext, token)
            return linkMessage(link, minutes)
        } catch (e: Exception) {
            stopInternal(appContext)
            throw IllegalStateException("Link nahi bana: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun status(): String {
        val link = currentLink
        val remaining = PublicLinkLogic.remainingMs(expiresAtMs, System.currentTimeMillis())
        if (link == null || remaining <= 0) return "Abhi koi public link nahi chal raha."
        val until = SimpleDateFormat("h:mm a", Locale.US).format(Date(expiresAtMs))
        return "Link chal raha hai: $link\n" +
            "Share ho raha hai: ${sharedDescription ?: "-"}\n" +
            "$until tak chalega (lagbhag ${remaining / 60_000} minute bache). " +
            "Band karne ke liye bolo: link band kar do."
    }

    @Synchronized
    fun stop(context: Context): String {
        val wasRunning = currentLink != null
        stopInternal(context.applicationContext)
        return if (wasRunning) "Public link band kar diya. Ab wo link kuch nahi dega."
        else "Koi public link chal hi nahi raha tha."
    }

    private fun stopInternal(context: Context) {
        watchdog?.cancel()
        watchdog = null
        runCatching { tunnel?.stop() }
        runCatching { server?.stop() }
        tunnel = null
        server = null
        currentLink = null
        expiresAtMs = 0
        sharedDescription = null
        PublicLinkService.stop(context)
    }

    /**
     * Every 20s: expiry reached -> stop everything. Tunnel dropped (network
     * change, Pinggy free session end) -> rebuild once per check and notify
     * with the NEW link; the old URL is dead and is never re-reported.
     */
    private fun startWatchdog(context: Context, token: String) {
        watchdog?.cancel()
        watchdog = scope.launch {
            while (isActive) {
                delay(20_000)
                if (System.currentTimeMillis() >= expiresAtMs) {
                    synchronized(this@PublicLinkManager) { stopInternal(context) }
                    break
                }
                if (tunnel?.isAlive() != true && server != null) {
                    val rebuilt = runCatching {
                        val pinggy = PinggyTunnel()
                        val url = pinggy.start()
                        tunnel = pinggy
                        "$url/?t=$token"
                    }.getOrNull()
                    if (rebuilt != null) {
                        currentLink = rebuilt
                        PublicLinkService.start(context, rebuilt, expiresAtMs)
                        notifyNewLink(context, rebuilt)
                    }
                    // If rebuild failed, next 20s check tries again until expiry.
                }
            }
        }
    }

    private fun notifyNewLink(context: Context, link: String) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(
                    NotificationChannel("jarvis_public_link", "Jarvis public link", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val notification = NotificationCompat.Builder(context, "jarvis_public_link")
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle("Naya public link ban gaya")
                .setContentText(link)
                .setStyle(NotificationCompat.BigTextStyle().bigText(
                    "Purana link band ho gaya tha, ye naya hai:\n$link\n" +
                        "Kholne par pehle 'Enter site' dabana padega."
                ))
                .setAutoCancel(true)
                .build()
            manager.notify(8092, notification)
        }
    }

    private fun linkMessage(link: String, minutes: Int): String {
        val until = SimpleDateFormat("h:mm a", Locale.US).format(Date(expiresAtMs))
        return "Public link ready hai:\n$link\n" +
            "Share ho raha hai: ${sharedDescription ?: "-"}\n" +
            "$minutes minute chalega ($until tak), phir khud band ho jayega. " +
            "Jiske paas link hoga wahi khol payega.\n" +
            "Note: link kholne par pehle 'Enter site' wala button dabana padega, phir page khulega."
    }
}
