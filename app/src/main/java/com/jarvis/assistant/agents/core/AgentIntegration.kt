package com.jarvis.assistant.agents.core

import com.jarvis.assistant.agents.model.AgentCliJobSnapshot
import com.jarvis.assistant.agents.model.AgentConnectionState
import com.jarvis.assistant.agents.model.AgentConversation
import com.jarvis.assistant.agents.model.AgentCustomModel
import com.jarvis.assistant.agents.model.AgentCustomProvider
import com.jarvis.assistant.agents.model.AgentDiagnostics
import com.jarvis.assistant.agents.model.AgentKind
import com.jarvis.assistant.agents.model.AgentMcpServer
import com.jarvis.assistant.agents.model.AgentMessage
import com.jarvis.assistant.agents.model.AgentModelInfo
import com.jarvis.assistant.agents.model.AgentPermissionRequest
import com.jarvis.assistant.agents.model.AgentProviderInfo
import com.jarvis.assistant.agents.model.AgentRoleInfo
import com.jarvis.assistant.agents.model.AgentRuntimeStatus
import com.jarvis.assistant.agents.model.AgentUninstallInfo
import com.jarvis.assistant.agents.model.OpenCodeReleaseInfo
import kotlinx.coroutines.flow.StateFlow

/**
 * Reusable contract for integrating any external coding agent runtime into JARVIS Agents Mode.
 *
 * Covers the full lifecycle required by the architecture:
 * install detection, install/update/uninstall, configuration/auth, server start/stop,
 * live chat & streaming, stop generation, session management, dynamic model/provider/capability
 * discovery, MCP controls, and non-sensitive diagnostics.
 */
interface AgentIntegration {
    val kind: AgentKind
    val connectionState: StateFlow<AgentConnectionState>
    val runtimeStatus: StateFlow<AgentRuntimeStatus>
    val conversations: StateFlow<List<AgentConversation>>
    val currentConversation: StateFlow<AgentConversation?>
    val messages: StateFlow<List<AgentMessage>>
    val isStreaming: StateFlow<Boolean>
    val isLoading: StateFlow<Boolean>
    val error: StateFlow<String?>
    val notice: StateFlow<String?>
    val providers: StateFlow<List<AgentProviderInfo>>
    val models: StateFlow<List<AgentModelInfo>>
    val isRefreshingModels: StateFlow<Boolean>
    val selectedModelId: StateFlow<String>
    val selectedVariant: StateFlow<String?>
    val agentRoles: StateFlow<List<AgentRoleInfo>>
    val activeRole: StateFlow<String>
    val pendingPermissions: StateFlow<List<AgentPermissionRequest>>
    val customProviders: StateFlow<List<AgentCustomProvider>>
    val mcpServers: StateFlow<List<AgentMcpServer>>
    val cliJob: StateFlow<AgentCliJobSnapshot?>
    val diagnostics: StateFlow<AgentDiagnostics>

    fun connect()
    fun disconnect()
    fun refreshAll()
    fun refreshModels()
    fun refreshSessions()

    fun startNewChat()
    fun selectConversation(id: String)
    fun renameConversation(id: String, title: String)
    fun deleteConversation(id: String)
    fun forkConversation(id: String)

    fun sendMessage(text: String)
    fun stopStreaming()
    fun replyPermission(requestId: String, reply: String)

    fun selectModel(modelId: String)
    fun selectVariant(variant: String?)
    fun selectRole(roleId: String)

    suspend fun checkForUpdates(): Result<OpenCodeReleaseInfo>
    suspend fun inspectUninstall(): Result<AgentUninstallInfo>
    fun installOrUpdateConfirmed(release: OpenCodeReleaseInfo, isUpdate: Boolean)
    fun uninstallConfirmed(deleteData: Boolean)
    fun startRuntime()
    fun restartRuntime()
    fun stopRuntime()

    suspend fun saveCustomProvider(provider: AgentCustomProvider): Result<AgentCustomProvider>
    suspend fun deleteCustomProvider(id: String): Result<Unit>
    suspend fun fetchCustomProviderModels(kind: String, baseUrl: String, apiKey: String, savedId: String): Result<List<AgentCustomModel>>

    fun refreshMcp()
    suspend fun setMcpEnabled(name: String, enabled: Boolean): Result<Unit>
    suspend fun addRemoteMcp(name: String, url: String, headers: Map<String, String>): Result<Unit>
    suspend fun removeMcp(name: String): Result<Unit>

    fun onAppForegrounded()
    fun release()
}

/** Honest metadata descriptor for agents present in [AgentKind] that are not yet integrated. */
data class AgentAvailabilityEntry(
    val kind: AgentKind,
    val operational: Boolean,
    val statusText: String
)

object AgentRegistry {
    fun listAll(): List<AgentAvailabilityEntry> = AgentKind.entries.map { kind ->
        AgentAvailabilityEntry(
            kind = kind,
            operational = kind.operational,
            statusText = if (kind.operational) "Available" else "Not yet integrated"
        )
    }

    fun isOperational(kind: AgentKind): Boolean = kind.operational
}
