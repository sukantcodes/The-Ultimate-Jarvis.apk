package com.jarvis.assistant.tools.mcp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Small observable bridge so the ChatBox shows MCP connection state the moment a server answers (or fails). */
object McpState {
    private val _flow = MutableStateFlow(McpRuntime.Snapshot(emptyList(), 0, loading = true))
    val flow: StateFlow<McpRuntime.Snapshot> = _flow

    fun current(): McpRuntime.Snapshot = _flow.value

    fun publish(snapshot: McpRuntime.Snapshot) { _flow.value = snapshot }
}
