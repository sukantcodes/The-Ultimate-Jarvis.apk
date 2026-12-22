package com.jarvis.assistant.agents.model

/**
 * Coding agents supported by the JARVIS Agents Mode architecture, aligned with Workspace's AgentKind.
 *
 * Only [OPENCODE] is marked [operational] = true in this implementation; the remaining five are
 * honestly surfaced as not yet integrated rather than backed by fake stubs.
 */
enum class AgentKind(
    val key: String,
    val displayName: String,
    val tagline: String,
    val operational: Boolean
) {
    AGY("agy", "Antigravity", "Google Antigravity agent runtime (not yet integrated in JARVIS)", false),
    CLAUDE("claude", "Claude Code", "Anthropic Claude Code CLI runtime (not yet integrated in JARVIS)", false),
    OPENCODE("opencode", "OpenCode", "Full OpenCode v2 HTTP/SSE coding agent with dynamic providers", true),
    CODEX("codex", "Codex", "OpenAI Codex CLI agent runtime (not yet integrated in JARVIS)", false),
    DSH("dsh", "DeepSeek Harness", "DeepSeek Harness (@deepseek-ai/dsh) runtime (not yet integrated)", false),
    LOCAL("local", "Local Agent", "On-device LiteRT-LM plain chat runtime (not yet integrated)", false);

    companion object {
        fun fromKey(key: String?): AgentKind =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: OPENCODE
    }
}

/** How JARVIS reaches an operational OpenCode v2 server without faking desktop execution. */
enum class AgentRuntimeMode(val id: String, val label: String, val description: String) {
    BRIDGE_HTTP(
        "bridge_http",
        "Workspace Bridge",
        "Connect to a running AntiGem / agy_ide_bridge server (/api/opencode/*)."
    ),
    DIRECT_OPENCODE(
        "direct_opencode",
        "Direct Server",
        "Connect directly to an `opencode serve` HTTP/SSE endpoint (/api/*) with Basic Auth."
    ),
    TERMUX_LOCAL(
        "termux_local",
        "Termux Local",
        "Install, launch, monitor, and stop an owned OpenCode server inside Termux."
    );

    companion object {
        fun fromId(id: String?): AgentRuntimeMode =
            entries.firstOrNull { it.id == id } ?: TERMUX_LOCAL
    }
}

enum class AgentConnectionState(val label: String) {
    DISCONNECTED("Disconnected"),
    CHECKING("Checking runtime"),
    INSTALLING("Installing"),
    STARTING("Starting server"),
    CONNECTED("Connected"),
    OFFLINE("Offline"),
    UNSUPPORTED("Unsupported"),
    ERROR("Error");

    val isBlocking: Boolean
        get() = this == DISCONNECTED || this == OFFLINE || this == UNSUPPORTED || this == ERROR
}

data class AgentRuntimeStatus(
    val installed: Boolean = false,
    val running: Boolean = false,
    val starting: Boolean = false,
    val binaryPath: String? = null,
    val version: String? = null,
    val archTarget: String? = null,
    val glibcAvailable: Boolean? = null,
    val termuxInstalled: Boolean? = null,
    val termuxPermissionGranted: Boolean? = null,
    val serverUrl: String? = null,
    val uptimeSeconds: Long? = null,
    val error: String? = null,
    val logs: List<String> = emptyList()
)

data class OpenCodeReleaseInfo(
    val version: String,
    val packageName: String,
    val targetPlatform: String,
    val tarballUrl: String,
    val integritySha512: String?,
    val contentLengthBytes: Long
) {
    val sizeMbLabel: String
        get() = if (contentLengthBytes > 0L) {
            String.format("%.1f MB", contentLengthBytes / (1024.0 * 1024.0))
        } else {
            "Unknown (~250 MB unpacked)"
        }
}

data class AgentCliJobSnapshot(
    val kind: String = "",
    val running: Boolean = false,
    val exitCode: Int? = null,
    val log: String = ""
)

data class AgentUninstallInfo(
    val success: Boolean = false,
    val installed: Boolean = false,
    val canUninstall: Boolean = false,
    val method: String = "",
    val binaryBytes: Long = 0L,
    val dataBytes: Long = 0L,
    val binaryPaths: List<String> = emptyList(),
    val dataPaths: List<String> = emptyList(),
    val reason: String = ""
)

data class AgentProviderInfo(
    val id: String,
    val name: String,
    val connected: Boolean = false,
    val isCustom: Boolean = false
)

data class AgentModelInfo(
    val id: String,
    val providerId: String,
    val providerName: String,
    val rawModelId: String,
    val displayName: String,
    val contextWindow: Long = 0L,
    val maxOutputTokens: Long = 0L,
    val supportsTools: Boolean = true,
    val supportsImages: Boolean = false,
    val supportsReasoning: Boolean = false,
    val variants: List<String> = emptyList(),
    val isDefault: Boolean = false,
    val isFree: Boolean = false,
    val detectedFrom: String? = null,
    val manual: Boolean = false
)

data class AgentCustomModel(
    val id: String,
    val name: String? = null,
    val contextLength: Long = 0L,
    val maxOutputTokens: Long = 0L,
    val reasoning: Boolean = false,
    val efforts: List<String> = emptyList(),
    val noTools: Boolean = false,
    val images: Boolean = false,
    val detected: String? = null
)

data class AgentCustomProvider(
    val id: String = "",
    val name: String = "",
    /** "openai", "openai-responses", or "anthropic" */
    val kind: String = "openai",
    val baseUrl: String = "",
    val apiKey: String? = null,
    val hasApiKey: Boolean = false,
    val apiKeyHint: String? = null,
    val timeoutSec: Int = 0,
    val models: List<AgentCustomModel> = emptyList()
)

data class AgentRoleInfo(
    val id: String,
    val name: String,
    val description: String = ""
)

data class AgentMcpServer(
    val name: String,
    val saved: Boolean,
    val type: String,
    val status: String?,
    val error: String?,
    val urlOrCommand: String?
)

data class AgentConversation(
    val id: String,
    val agent: AgentKind = AgentKind.OPENCODE,
    val title: String = "New session",
    val workingDirectory: String = "",
    val modelId: String = "",
    val providerId: String = "",
    val variant: String? = null,
    val agentRole: String = "build",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val isActiveOnServer: Boolean = false,
    val existsOnServer: Boolean = false
)

data class AgentToolEvent(
    val key: String,
    val name: String,
    val status: String,
    val inputSummary: String = "",
    val output: String = "",
    val error: String? = null,
    val exitCode: Int? = null,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val awaitingPermission: Boolean = false
)

data class AgentPermissionRequest(
    val id: String,
    val sessionId: String,
    val action: String,
    val resources: List<String> = emptyList(),
    val toolCallId: String? = null,
    val messageId: String? = null
)

data class AgentTokenTotals(
    val input: Long = 0L,
    val output: Long = 0L,
    val reasoning: Long = 0L,
    val cacheRead: Long = 0L,
    val cacheWrite: Long = 0L,
    val costUsd: Double = 0.0
)

data class AgentMessage(
    val id: String,
    val role: Role,
    val text: String,
    val reasoning: String = "",
    val tools: List<AgentToolEvent> = emptyList(),
    val model: String? = null,
    val agentRole: String? = null,
    val tokens: AgentTokenTotals = AgentTokenTotals(),
    val errorTitle: String? = null,
    val errorMessage: String? = null,
    val isStreaming: Boolean = false,
    val isPendingLocal: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
) {
    enum class Role { USER, ASSISTANT, ERROR }
}

data class AgentDiagnostics(
    val agent: AgentKind,
    val mode: AgentRuntimeMode,
    val connectionState: AgentConnectionState,
    val status: AgentRuntimeStatus,
    val endpointLabel: String,
    val modelCount: Int,
    val providerCount: Int,
    val sessionCount: Int,
    val lastError: String? = null,
    val eventStreamConnected: Boolean = false,
    val recentLogs: List<String> = emptyList()
)
