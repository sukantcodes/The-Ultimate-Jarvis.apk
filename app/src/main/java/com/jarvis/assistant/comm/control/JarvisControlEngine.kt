package com.jarvis.assistant.comm.control

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.google.gson.JsonObject
import com.jarvis.assistant.auth.SupabaseConfig
import com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService
import com.jarvis.assistant.comm.compat.DeviceCompatibilityProfile
import com.jarvis.assistant.comm.compat.SimCallCapabilityAudit
import com.jarvis.assistant.comm.push.PushTokenRegistrar
import com.jarvis.assistant.comm.whatsapp.TermuxWhatsAppRuntimeManager
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolRuntime
import com.jarvis.assistant.tools.mcp.McpRuntime
import com.jarvis.assistant.tools.terminal.SwitchingBackend
import com.jarvis.assistant.tools.terminal.TermuxBackend
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Single unified execution facade over JARVIS's existing [ToolRuntime] registry, permission policy,
 * secret redactor, and audit log.
 *
 * Every interface (Chatbox, Voice, Agents, Browser, Automation, MCP, Owner Dashboard) flows through
 * the same [ToolExecutor] and publishes canonical lifecycle events (`STARTED`, `RUNNING`,
 * `COMPLETED`, `FAILED`, `CANCELLED`) here — zero parallel action pipelines or duplicated checks.
 */
object JarvisControlEngine {
    const val MAX_HISTORY = 50
    private const val MAX_PREVIEW_CHARS = 240

    enum class ActionStatus(val wireValue: String) {
        STARTED("started"),
        RUNNING("running"),
        COMPLETED("completed"),
        FAILED("failed"),
        CANCELLED("cancelled")
    }

    data class ExecutionRecord(
        val actionId: String,
        val toolName: String,
        val source: String,
        val status: ActionStatus,
        val summary: String,
        val resultPreview: String = "",
        val error: String? = null,
        val startedAtMs: Long,
        val durationMs: Long = 0L
    )

    data class UnifiedCapabilitySnapshot(
        val manufacturer: String,
        val model: String,
        val androidRelease: String,
        val apiLevel: Int,
        val activeTerminalBackend: String,
        val termuxInstalled: Boolean,
        val runCommandGranted: Boolean,
        val accessibilityActive: Boolean,
        val notificationListenerActive: Boolean,
        val mcpConnectedServers: Int,
        val mcpLiveTools: Int,
        val whatsappState: String,
        val supabaseConfigured: Boolean,
        val fcmConfigured: Boolean,
        val voipReady: Boolean,
        val simCanDetectState: Boolean,
        val simDualAudioSupported: Boolean,
        val unavailableReasons: Map<String, String>,
        val geminiKeyMode: String = "none"
    )

    private val lock = Any()
    private val ring = ArrayDeque<ExecutionRecord>()
    private val _history = MutableStateFlow<List<ExecutionRecord>>(emptyList())
    val history: StateFlow<List<ExecutionRecord>> = _history.asStateFlow()

    private val _events = MutableSharedFlow<ExecutionRecord>(extraBufferCapacity = 32)
    val events: SharedFlow<ExecutionRecord> = _events.asSharedFlow()

    /** Records an action entering [ActionStatus.STARTED] / [ActionStatus.RUNNING]. */
    fun onActionStart(
        actionId: String,
        toolName: String,
        source: String,
        summary: String,
        status: ActionStatus = ActionStatus.RUNNING,
        startedAtMs: Long = System.currentTimeMillis()
    ) {
        val rec = ExecutionRecord(
            actionId = actionId.ifBlank { UUID.randomUUID().toString() },
            toolName = toolName.take(80),
            source = source.take(40),
            status = status,
            summary = summary.take(MAX_PREVIEW_CHARS),
            startedAtMs = startedAtMs
        )
        recordInternal(rec)
    }

    /** Updates an action with its real terminal outcome (`COMPLETED`, `FAILED`, or `CANCELLED`). */
    fun onActionFinish(
        actionId: String,
        toolName: String,
        source: String,
        summary: String,
        result: ToolResult,
        startedAtMs: Long,
        finishedAtMs: Long = System.currentTimeMillis()
    ) {
        val isCancelled = result is ToolResult.Denied && result.reason.contains("Stopped", ignoreCase = true)
        val status = when {
            isCancelled -> ActionStatus.CANCELLED
            result is ToolResult.Ok -> ActionStatus.COMPLETED
            else -> ActionStatus.FAILED
        }
        val preview = when (result) {
            is ToolResult.Ok -> result.output.take(MAX_PREVIEW_CHARS)
            is ToolResult.Error -> ""
            is ToolResult.Denied -> ""
        }
        val err = when (result) {
            is ToolResult.Ok -> null
            is ToolResult.Error -> result.message.take(MAX_PREVIEW_CHARS)
            is ToolResult.Denied -> result.reason.take(MAX_PREVIEW_CHARS)
        }
        recordInternal(
            ExecutionRecord(
                actionId = actionId.ifBlank { UUID.randomUUID().toString() },
                toolName = toolName.take(80),
                source = source.take(40),
                status = status,
                summary = summary.take(MAX_PREVIEW_CHARS),
                resultPreview = preview,
                error = err,
                startedAtMs = startedAtMs,
                durationMs = (finishedAtMs - startedAtMs).coerceAtLeast(0L)
            )
        )
    }

    /** Dispatches any registered native/browser/terminal/MCP tool through [ToolRuntime]'s executor. */
    suspend fun execute(
        context: Context,
        toolName: String,
        args: JsonObject = JsonObject(),
        source: String = "control_engine",
        callId: String = "ctrl_${UUID.randomUUID().toString().take(8)}"
    ): ExecutionRecord {
        val startedAt = System.currentTimeMillis()
        onActionStart(callId, toolName, source, "Dispatching $toolName", ActionStatus.STARTED, startedAt)
        val result = try {
            ToolRuntime.get(context.applicationContext).executor.execute(
                ToolCall(id = callId, name = toolName, args = args, source = source)
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            onActionFinish(callId, toolName, source, toolName, ToolResult.Denied("Stopped before completion."), startedAt)
            throw e
        } catch (e: Exception) {
            ToolResult.Error(e.message ?: e.javaClass.simpleName)
        }
        onActionFinish(callId, toolName, source, toolName, result, startedAt)
        return latestFor(callId) ?: ExecutionRecord(
            actionId = callId,
            toolName = toolName,
            source = source,
            status = if (result is ToolResult.Ok) ActionStatus.COMPLETED else ActionStatus.FAILED,
            summary = toolName,
            resultPreview = if (result is ToolResult.Ok) result.output.take(MAX_PREVIEW_CHARS) else "",
            error = if (result is ToolResult.Ok) null else result.text.take(MAX_PREVIEW_CHARS),
            startedAtMs = startedAt,
            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
        )
    }

    fun cancelActive(context: Context) {
        runCatching { ToolRuntime.get(context.applicationContext).executor.requestCancel() }
    }

    fun latestFor(actionId: String): ExecutionRecord? = synchronized(lock) {
        ring.lastOrNull { it.actionId == actionId }
    }

    /** Produces a live, honest capability snapshot across Android permissions, terminal, MCP, and backend. */
    fun inspectCapabilities(context: Context): UnifiedCapabilitySnapshot {
        val app = context.applicationContext
        val device = DeviceCompatibilityProfile.inspect(app)
        val sim = SimCallCapabilityAudit.inspect(app)
        val termuxInstalled = TermuxBackend.isInstalled(app)
        val runCmdGranted = TermuxBackend.hasRunCommandPermission(app)
        val activeBackend = when {
            !SwitchingBackend.wantsTermux(app) -> "App shell"
            termuxInstalled -> "Termux"
            else -> "App shell (Termux missing)"
        }
        val a11yActive = runCatching { JarvisAccessibilityService.instance != null }.getOrDefault(false)
        val notifListenerActive = runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(app).contains(app.packageName)
        }.getOrDefault(false)
        val mcp = McpRuntime.state
        val wa = TermuxWhatsAppRuntimeManager.state.value
        val reasons = LinkedHashMap<String, String>(device.unavailableReasons)
        if (!a11yActive) reasons["accessibility"] = "Enable JARVIS Accessibility Service for screen reading and UI actions."
        if (!notifListenerActive) reasons["notification_listener"] = "Enable Notification Access for reading/triaging notifications."
        if (!termuxInstalled) reasons["termux"] = "Install Termux to run local WhatsApp MCP and developer toolchains."
        if (termuxInstalled && !runCmdGranted) reasons["termux_run_command"] = "Grant RUN_COMMAND permission and set allow-external-apps=true."
        if (!PushTokenRegistrar.isPushConfigured()) reasons["fcm"] = "google-services.json and Firebase Messaging plugin not configured."
        val voipReady = runCatching {
            com.jarvis.assistant.comm.voip.WebRtcVoipTransport.isConfigured(app)
        }.getOrDefault(false)
        val hasCustomTurn = runCatching {
            com.jarvis.assistant.JarvisApp.instance.preferences.voipTurnUrl.isNotBlank()
        }.getOrDefault(false)
        if (!voipReady) {
            reasons["voip_webrtc"] = "Configure Supabase or a custom wss:// signaling URL for WebRTC VoIP."
        } else if (!hasCustomTurn) {
            reasons["voip_turn"] = "Public STUN + Realtime signaling active. Optional TURN relay improves strict symmetric-NAT calls."
        }

        val commKeyMode = runCatching {
            com.jarvis.assistant.JarvisApp.instance.preferences.voipGeminiKeySource()
        }.getOrDefault("none")
        return UnifiedCapabilitySnapshot(
            manufacturer = device.manufacturer,
            model = device.model,
            androidRelease = device.androidRelease,
            apiLevel = device.apiLevel,
            activeTerminalBackend = activeBackend,
            termuxInstalled = termuxInstalled,
            runCommandGranted = runCmdGranted,
            accessibilityActive = a11yActive,
            notificationListenerActive = notifListenerActive,
            mcpConnectedServers = mcp.servers.count { it.connected },
            mcpLiveTools = mcp.toolCount,
            whatsappState = wa.state.label,
            supabaseConfigured = SupabaseConfig.isConfigured,
            fcmConfigured = PushTokenRegistrar.isPushConfigured(),
            voipReady = voipReady,
            simCanDetectState = sim.canDetectCallState,
            simDualAudioSupported = false,
            unavailableReasons = reasons,
            geminiKeyMode = commKeyMode
        )
    }

    internal fun clearForTests() {
        synchronized(lock) {
            ring.clear()
            _history.value = emptyList()
        }
    }

    private fun recordInternal(record: ExecutionRecord) {
        synchronized(lock) {
            val idx = ring.indexOfLast { it.actionId == record.actionId }
            if (idx >= 0) {
                ring.removeAt(idx)
            }
            ring.addLast(record)
            while (ring.size > MAX_HISTORY) ring.removeFirst()
            _history.value = ring.toList()
        }
        _events.tryEmit(record)
    }
}
