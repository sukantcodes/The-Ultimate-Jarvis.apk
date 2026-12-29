package com.jarvis.assistant.comm.whatsapp

/**
 * Exact lifecycle states for the local Termux-backed `edouard-claude/whatsapp-mcp` runtime.
 * Every state maps to real runtime checks, pairing events, or MCP `session_status` verification —
 * never inferred from a local "connected" flag alone.
 */
enum class WhatsAppRuntimeState(val label: String, val isBusy: Boolean = false) {
    NOT_INSTALLED("Not Installed"),
    CHECKING_RUNTIME("Checking Runtime", isBusy = true),
    INSTALLING_DEPENDENCIES("Installing Dependencies", isBusy = true),
    STARTING_BRIDGE("Starting Bridge", isBusy = true),
    STARTING_MCP_SERVER("Starting MCP Server", isBusy = true),
    AWAITING_PAIRING("Awaiting Pairing"),
    PAIRING("Pairing", isBusy = true),
    CONNECTED("Connected"),
    RECONNECTING("Reconnecting", isBusy = true),
    SESSION_EXPIRED("Session Expired"),
    RUNTIME_ERROR("Runtime Error"),
    DISCONNECTED("Disconnected");

    fun toBackendStatus(): String = when (this) {
        NOT_INSTALLED, DISCONNECTED -> "disconnected"
        CHECKING_RUNTIME, STARTING_BRIDGE, STARTING_MCP_SERVER, INSTALLING_DEPENDENCIES -> "connecting"
        AWAITING_PAIRING, PAIRING -> "pairing"
        CONNECTED -> "connected"
        RECONNECTING -> "reconnecting"
        SESSION_EXPIRED -> "session_expired"
        RUNTIME_ERROR -> "error"
    }

    fun toBackendHealth(): String = when (this) {
        CONNECTED -> "healthy"
        RECONNECTING, AWAITING_PAIRING, PAIRING, STARTING_BRIDGE, STARTING_MCP_SERVER -> "degraded"
        SESSION_EXPIRED, RUNTIME_ERROR -> "unhealthy"
        NOT_INSTALLED, CHECKING_RUNTIME, INSTALLING_DEPENDENCIES, DISCONNECTED -> "unknown"
    }
}

/**
 * Immutable snapshot of the real local `edouard-claude/whatsapp-mcp` runtime inside JARVIS's
 * active terminal environment. `qrPayload` lives strictly in memory and is never persisted or logged.
 */
data class WhatsAppRuntimeSnapshot(
    val state: WhatsAppRuntimeState = WhatsAppRuntimeState.DISCONNECTED,
    val terminalBackendName: String = "Checking…",
    val termuxInstalled: Boolean = false,
    val runCommandGranted: Boolean = false,
    val termuxBootInstalled: Boolean = false,
    val binariesInstalled: Boolean = false,
    val sessionDbExists: Boolean = false,
    val upstreamVersion: String = UPSTREAM_VERSION,
    val architecture: String = "unknown",
    val servicePort: Int = DEFAULT_PORT,
    val supervisorRunning: Boolean = false,
    val bridgeAlive: Boolean = false,
    val mcpHealthy: Boolean = false,
    val accountAlias: String = DEFAULT_ALIAS,
    val accountJid: String? = null,
    val discoveredToolCount: Int = 0,
    val lastConnectedAtMs: Long? = null,
    val qrPayload: String? = null,
    val pairCode: String? = null,
    val statusDetail: String = "Tap Connect to verify your terminal environment and start WhatsApp MCP.",
    val lastError: String? = null,
    val diagnosticsLog: String = "",
    val installStage: String = "",
    val bridgeCacheStatus: String = "unknown",
    val mcpCacheStatus: String = "unknown",
    val lastBridgeBuildMs: Long = 0L,
    val lastMcpBuildMs: Long = 0L,
    val doctorVerified: Boolean = false,
    val installActive: Boolean = false,
    val batteryOptimized: Boolean = false,
    val enabledByUser: Boolean = false,
    val messagingSupported: Boolean = true,
    val whatsappCallsSupported: Boolean = false
) {
    companion object {
        const val DEFAULT_PORT = 47311
        const val DEFAULT_ALIAS = "jarvis"
        const val UPSTREAM_VERSION = "0.2.0"
        const val UPSTREAM_REPO = "https://github.com/edouard-claude/whatsapp-mcp"
        const val MCP_SERVER_KEY = "whatsapp_mcp"
    }
}

/** Pure parsing and redaction helpers shared by runtime manager and unit tests. */
object WhatsAppRuntimeParser {
    private val TOKEN_BLOCK_RE = Regex("JARVIS_TOKEN_BEGIN\\s*([A-Fa-f0-9]{32,128})\\s*JARVIS_TOKEN_END")
    private val PAIR_CODE_RE = Regex("code d'appairage\\s*:\\s*([A-Za-z0-9-]{6,12})", RegexOption.IGNORE_CASE)
    private val JID_RE = Regex("([0-9]{5,20}(?::[0-9]+)?@[a-z.]+)")
    private val LONG_HEX_RE = Regex("\\b[A-Fa-f0-9]{32,128}\\b")
    private val BEARER_RE = Regex("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]{16,}")
    private val QR_LINE_RE = Regex("JARVIS_QR_DATA:[^:]+:(.+)")

    data class ProbeResult(
        val waMcpExists: Boolean,
        val waBridgeExists: Boolean,
        val supervisorAlive: Boolean,
        val sessionDbExists: Boolean,
        val port: Int,
        val arch: String
    )

    data class PairEvent(
        val state: String,
        val detail: String
    )

    data class InstallMeta(
        val bridgeCache: String,
        val mcpCache: String,
        val bridgeMs: Long,
        val mcpMs: Long,
        val doctorOk: Boolean,
        val arch: String
    )

    fun extractToken(output: String): String? =
        TOKEN_BLOCK_RE.find(output)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.length >= 32 }

    fun stripTokenBlock(output: String): String =
        output.replace(TOKEN_BLOCK_RE, "JARVIS_TOKEN:[redacted]")

    fun scrubSensitive(text: String): String =
        stripTokenBlock(text)
            .replace(QR_LINE_RE, "JARVIS_QR_DATA:[redacted]")
            .replace(BEARER_RE, "Bearer [redacted]")
            .replace(LONG_HEX_RE, "[hex-redacted]")

    fun parseProbe(output: String, fallbackPort: Int = WhatsAppRuntimeSnapshot.DEFAULT_PORT): ProbeResult? {
        val line = output.lineSequence().firstOrNull { it.startsWith("JARVIS_PROBE:") } ?: return null
        val kv = parseKv(line.removePrefix("JARVIS_PROBE:"))
        return ProbeResult(
            waMcpExists = kv["wa_mcp"] == "1",
            waBridgeExists = kv["wa_bridge"] == "1",
            supervisorAlive = kv["sup"] == "1",
            sessionDbExists = kv["session"] == "1",
            port = kv["port"]?.toIntOrNull()?.takeIf { it in 1024..65535 } ?: fallbackPort,
            arch = kv["arch"]?.takeIf { it.isNotBlank() } ?: "unknown"
        )
    }

    private val VALID_CACHE_VALUES = setOf("hit", "miss", "prebuilt", "prebuilt_hit")

    fun parseInstallMeta(output: String): InstallMeta? {
        val line = output.lineSequence().lastOrNull { it.startsWith("JARVIS_META:") } ?: return null
        val kv = parseKv(line.removePrefix("JARVIS_META:"))
        return InstallMeta(
            bridgeCache = kv["bridge_cache"]?.takeIf { it in VALID_CACHE_VALUES } ?: "unknown",
            mcpCache = kv["mcp_cache"]?.takeIf { it in VALID_CACHE_VALUES } ?: "unknown",
            bridgeMs = kv["bridge_ms"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            mcpMs = kv["mcp_ms"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
            doctorOk = kv["doctor"] == "ok",
            arch = kv["arch"]?.takeIf { it.isNotBlank() } ?: "unknown"
        )
    }

    private fun parseKv(raw: String): Map<String, String> =
        raw.split(" ").mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) null else part.substring(0, idx) to part.substring(idx + 1).trim()
        }.toMap()

    fun parseQrPayload(line: String): String? {
        val trimmed = line.trim()
        val match = QR_LINE_RE.find(trimmed) ?: return null
        return match.groupValues.getOrNull(1)?.trim()?.takeIf { it.length >= 20 }
    }

    fun parsePairStateEvent(line: String): PairEvent? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("JARVIS_PAIR_STATE:")) return null
        val parts = trimmed.removePrefix("JARVIS_PAIR_STATE:").split(":", limit = 3)
        if (parts.size < 2) return null
        return PairEvent(
            state = parts[1].trim().lowercase(),
            detail = parts.getOrNull(2)?.trim().orEmpty()
        )
    }

    fun parsePairCode(line: String): String? =
        PAIR_CODE_RE.find(line)?.groupValues?.getOrNull(1)?.trim()

    fun maskJid(jid: String?): String? {
        if (jid.isNullOrBlank()) return null
        val clean = JID_RE.find(jid)?.groupValues?.getOrNull(1) ?: jid.trim()
        val at = clean.indexOf('@')
        val user = if (at > 0) clean.substring(0, at) else clean
        val digits = user.substringBefore(':')
        return if (digits.length > 4) "••••${digits.takeLast(4)}" else "••••"
    }

    fun sanitizePhoneDigits(raw: String): String? {
        val digits = raw.filter { it in '0'..'9' }
        if (digits.length !in 7..15 || digits.startsWith("0")) return null
        return digits
    }

    fun parseSessionConnected(toolOutput: String, alias: String): Pair<Boolean, String?> {
        val lower = toolOutput.lowercase()
        val expired = lower.contains("logged_out") || lower.contains("loggedout") ||
            lower.contains("stream_replaced") || lower.contains("client_outdated")
        if (expired) return false to null
        val connected = lower.contains("\"connected\"") || lower.contains("state: connected") ||
            lower.contains("connecté")
        val jid = JID_RE.find(toolOutput)?.groupValues?.getOrNull(1)
        return connected to jid
    }
}
