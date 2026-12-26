package com.jarvis.assistant.tools.mcp

import android.content.Context
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Connects to every enabled MCP server once, discovers its tools and registers them in the shared [ToolRuntime]
 * registry, so they execute through the same permission, redaction and audit path as native tools.
 *
 * Only servers that really answer are shown as connected: a server that fails to initialize contributes nothing.
 * Disabled tools are discovered for inspection in Connectors but excluded from [ToolRuntime].
 */
object McpRuntime {

    data class DiscoveredToolInfo(
        val name: String,
        val toolName: String,
        val description: String,
        val enabled: Boolean
    )

    data class ServerStatus(
        val key: String,
        val label: String,
        val url: String,
        val connected: Boolean,
        val toolCount: Int,
        val error: String? = null,
        val enabled: Boolean = true,
        val disabledToolCount: Int = 0,
        val latencyMs: Long? = null
    )

    data class Snapshot(
        val servers: List<ServerStatus>,
        val toolCount: Int,
        val loading: Boolean = false,
        val toolsByServer: Map<String, List<DiscoveredToolInfo>> = emptyMap()
    )

    private data class ServerSession(
        val status: ServerStatus,
        val client: McpHttpClient?,
        val remoteTools: List<McpHttpClient.RemoteTool>,
        val activeTools: List<Tool>,
        val discovered: List<DiscoveredToolInfo>
    )

    @Volatile private var snapshot: Snapshot = Snapshot(emptyList(), 0, loading = true)
    val state: Snapshot get() = snapshot

    @Volatile private var started = false
    @Volatile private var running = false
    @Volatile private var again = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateMutex = Mutex()
    private val sessions = LinkedHashMap<String, ServerSession>()

    fun start(context: Context) {
        if (started) return
        started = true
        refresh(context)
    }

    fun refresh(context: Context) {
        // A connector added while a refresh is in flight is picked up by one more pass.
        if (running) { again = true; return }
        running = true
        again = false
        val app = context.applicationContext
        scope.launch {
            try {
                stateMutex.withLock {
                    snapshot = snapshot.copy(loading = true)
                    McpState.publish(snapshot)
                }
                val configs = McpConfigStore.get(app).all()
                val nextSessions = LinkedHashMap<String, ServerSession>()
                for (cfg in configs) {
                    if (!cfg.enabled) {
                        nextSessions[cfg.key] = ServerSession(
                            status = ServerStatus(cfg.key, cfg.label, cfg.url, connected = false, toolCount = 0, error = "Paused", enabled = false),
                            client = null,
                            remoteTools = emptyList(),
                            activeTools = emptyList(),
                            discovered = emptyList()
                        )
                        continue
                    }
                    nextSessions[cfg.key] = connectOne(app, cfg)
                }
                stateMutex.withLock {
                    sessions.clear()
                    sessions.putAll(nextSessions)
                    publishLocked(app, loading = false)
                }
            } finally {
                running = false
                if (again) refresh(app)
            }
        }
    }

    /** Refreshes a single configured server without reconnecting or clearing unrelated servers. */
    suspend fun refreshServer(context: Context, key: String): ServerStatus {
        val app = context.applicationContext
        val cfg = McpConfigStore.get(app).find(key)
        if (cfg == null) {
            stateMutex.withLock {
                sessions.remove(key)
                publishLocked(app, loading = false)
            }
            return ServerStatus(key, key, "", connected = false, toolCount = 0, error = "Removed", enabled = false)
        }
        if (!cfg.enabled) {
            val paused = ServerSession(
                status = ServerStatus(cfg.key, cfg.label, cfg.url, connected = false, toolCount = 0, error = "Paused", enabled = false),
                client = null,
                remoteTools = emptyList(),
                activeTools = emptyList(),
                discovered = emptyList()
            )
            stateMutex.withLock {
                sessions[cfg.key] = paused
                publishLocked(app, loading = false)
            }
            return paused.status
        }
        val session = connectOne(app, cfg)
        stateMutex.withLock {
            sessions[cfg.key] = session
            publishLocked(app, loading = false)
        }
        return session.status
    }

    /** Re-applies `disabledTools` from [McpConfigStore] locally so tool switches take effect immediately without network I/O. */
    suspend fun applyLocalToolFilter(context: Context, key: String) {
        val app = context.applicationContext
        val cfg = McpConfigStore.get(app).find(key) ?: return
        stateMutex.withLock {
            val existing = sessions[key] ?: return@withLock
            val client = existing.client ?: return@withLock
            val discovered = buildDiscovered(cfg, existing.remoteTools)
            val activeTools = buildActiveTools(cfg, client, existing.remoteTools)
            val updatedStatus = existing.status.copy(
                label = cfg.label,
                toolCount = activeTools.size,
                disabledToolCount = discovered.count { !it.enabled }
            )
            sessions[key] = existing.copy(status = updatedStatus, activeTools = activeTools, discovered = discovered)
            publishLocked(app, loading = false)
        }
    }

    /** Probes one server live, returning round-trip latency and tool count on success. */
    suspend fun pingServer(context: Context, key: String): Result<String> {
        val app = context.applicationContext
        val cfg = McpConfigStore.get(app).find(key)
            ?: return Result.failure(IllegalStateException("Connector not found"))
        return try {
            val oauth = McpSignIn.oauth(app)
            val transport = ProviderRuntime.transport()
            val client = McpHttpClient(transport, cfg.url, cfg.headers, timeoutMs = PING_TIMEOUT_MS, bearer = { oauth.bearer(cfg.key, cfg.url) })
            val startNs = System.nanoTime()
            val remoteTools = client.initialize()
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val discovered = buildDiscovered(cfg, remoteTools)
            val activeCount = discovered.count { it.enabled }
            stateMutex.withLock {
                val existing = sessions[cfg.key]
                if (cfg.enabled) {
                    val activeTools = buildActiveTools(cfg, client, remoteTools)
                    val status = ServerStatus(
                        key = cfg.key,
                        label = cfg.label,
                        url = cfg.url,
                        connected = true,
                        toolCount = activeTools.size,
                        error = null,
                        enabled = true,
                        disabledToolCount = discovered.count { !it.enabled },
                        latencyMs = latencyMs
                    )
                    sessions[cfg.key] = ServerSession(status, client, remoteTools, activeTools, discovered)
                } else if (existing != null) {
                    sessions[cfg.key] = existing.copy(
                        status = existing.status.copy(latencyMs = latencyMs),
                        discovered = discovered
                    )
                }
                publishLocked(app, loading = false)
            }
            Result.success("Live · ${latencyMs} ms · $activeCount/${remoteTools.size} tools active")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun connectOne(app: Context, cfg: McpServerConfig): ServerSession {
        return try {
            val oauth = McpSignIn.oauth(app)
            val transport = ProviderRuntime.transport()
            val client = McpHttpClient(transport, cfg.url, cfg.headers, bearer = { oauth.bearer(cfg.key, cfg.url) })
            val startNs = System.nanoTime()
            val remoteTools = client.initialize()
            val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val discovered = buildDiscovered(cfg, remoteTools)
            val activeTools = buildActiveTools(cfg, client, remoteTools)
            val status = ServerStatus(
                key = cfg.key,
                label = cfg.label,
                url = cfg.url,
                connected = true,
                toolCount = activeTools.size,
                error = null,
                enabled = true,
                disabledToolCount = discovered.count { !it.enabled },
                latencyMs = latencyMs
            )
            ServerSession(status, client, remoteTools, activeTools, discovered)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ServerSession(
                status = ServerStatus(
                    key = cfg.key,
                    label = cfg.label,
                    url = cfg.url,
                    connected = false,
                    toolCount = 0,
                    error = e.message?.take(140) ?: "Connection failed",
                    enabled = true,
                    disabledToolCount = cfg.disabledTools.size
                ),
                client = null,
                remoteTools = emptyList(),
                activeTools = emptyList(),
                discovered = emptyList()
            )
        }
    }

    private fun buildDiscovered(cfg: McpServerConfig, remoteTools: List<McpHttpClient.RemoteTool>): List<DiscoveredToolInfo> =
        remoteTools.map { remote ->
            DiscoveredToolInfo(
                name = remote.name,
                toolName = McpHttpClient.toolName(cfg.key, remote.name),
                description = remote.description,
                enabled = remote.name !in cfg.disabledTools
            )
        }

    private fun buildActiveTools(cfg: McpServerConfig, client: McpHttpClient, remoteTools: List<McpHttpClient.RemoteTool>): List<Tool> {
        val core = remoteTools
            .filterNot { it.name in cfg.disabledTools }
            .map { remote -> McpHttpClient.asTool(cfg.key, cfg.label, client, remote) }
        val extras = runCatching { client.extraTools(cfg.key, cfg.label) }.getOrDefault(emptyList())
        return core + extras
    }

    private fun publishLocked(app: Context, loading: Boolean) {
        val registry = ToolRuntime.get(app).registry
        registry.removeGroup("mcp")
        var total = 0
        val statuses = ArrayList<ServerStatus>(sessions.size)
        val discoveredMap = LinkedHashMap<String, List<DiscoveredToolInfo>>(sessions.size)
        sessions.values.forEach { session ->
            session.activeTools.forEach { registry.register(it) }
            total += session.activeTools.size
            statuses.add(session.status)
            if (session.discovered.isNotEmpty()) {
                discoveredMap[session.status.key] = session.discovered
            }
        }
        snapshot = Snapshot(statuses, total, loading = loading, toolsByServer = discoveredMap)
        McpState.publish(snapshot)
    }

    private const val PING_TIMEOUT_MS = 15_000L
}
