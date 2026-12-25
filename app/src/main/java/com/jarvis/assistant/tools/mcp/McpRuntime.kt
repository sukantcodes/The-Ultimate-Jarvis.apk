package com.jarvis.assistant.tools.mcp

import android.content.Context
import com.jarvis.assistant.provider.ProviderRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Connects to every enabled MCP server once, discovers its tools and registers them in the shared [ToolRuntime]
 * registry, so they execute through the same permission, redaction and audit path as native tools.
 *
 * Only servers that really answer are shown as connected: a server that fails to initialize contributes nothing.
 */
object McpRuntime {

    data class ServerStatus(val key: String, val label: String, val url: String, val connected: Boolean, val toolCount: Int, val error: String? = null)

    data class Snapshot(val servers: List<ServerStatus>, val toolCount: Int, val loading: Boolean = false)

    @Volatile private var snapshot: Snapshot = Snapshot(emptyList(), 0, loading = true)
    val state: Snapshot get() = snapshot

    @Volatile private var started = false
    @Volatile private var running = false
    @Volatile private var again = false
    private val scope = kotlinx.coroutines.CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
                snapshot = Snapshot(snapshot.servers, snapshot.toolCount, loading = true)
                McpState.publish(snapshot)
                val configs = McpConfigStore.get(app).all().filter { it.enabled }
                val statuses = ArrayList<ServerStatus>()
                val transport = ProviderRuntime.transport()
                var registered = 0
                // A server that was just disconnected must not leave its tools behind.
                com.jarvis.assistant.tools.ToolRuntime.get(app).registry.removeGroup("mcp")
                for (cfg in configs) {
                    try {
                        val oauth = McpSignIn.oauth(app)
                        val client = McpHttpClient(transport, cfg.url, cfg.headers, bearer = { oauth.bearer(cfg.key, cfg.url) })
                        val tools = client.initialize()
                        val runtime = com.jarvis.assistant.tools.ToolRuntime.get(app)
                        tools.forEach { remote ->
                            runtime.registry.register(McpHttpClient.asTool(cfg.key, cfg.label, client, remote))
                        }
                        val extras = client.extraTools(cfg.key, cfg.label)
                        extras.forEach { runtime.registry.register(it) }
                        registered += tools.size + extras.size
                        statuses.add(ServerStatus(cfg.key, cfg.label, cfg.url, true, tools.size))
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        statuses.add(ServerStatus(cfg.key, cfg.label, cfg.url, false, 0, e.message?.take(140)))
                    }
                }
                snapshot = Snapshot(statuses, registered)
                McpState.publish(snapshot)
            } finally {
                running = false
                if (again) refresh(app)
            }
        }
    }
}
