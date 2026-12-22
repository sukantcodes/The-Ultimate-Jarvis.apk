package com.jarvis.assistant.agents.opencode

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.agents.model.AgentMessage
import com.jarvis.assistant.agents.model.AgentPermissionRequest
import com.jarvis.assistant.agents.model.AgentTokenTotals
import com.jarvis.assistant.agents.model.AgentToolEvent

/**
 * Pure-Kotlin OpenCode v2 message & SSE event folder adapted directly from Workspace's
 * `OpenCodeTranscript.kt`. Handles both stored history (`GET /session/{id}/message`) and
 * live Server-Sent Events (`/event`) with zero Android imports (100% JVM testable).
 *
 * Call strictly from a single worker thread / confined coroutine dispatcher.
 */
class OpenCodeTranscriptFold(var sessionId: String = "") {

    private class PartState(val key: String, val kind: Kind) {
        enum class Kind { TEXT, REASONING, TOOL }
        val text = StringBuilder()
        var streaming = false
        var toolName = ""
        var toolStatus = "RUNNING"
        var toolInput = ""
        var toolOutput = ""
        var toolError: String? = null
        var startedAt: Long? = null
        var endedAt: Long? = null
        var exitCode: Int? = null
        var awaitingPermission = false
    }

    private class MsgState(val id: String, val role: String, var createdAt: Long) {
        var text = ""
        val parts = ArrayList<PartState>()
        var model: String? = null
        var agentRole: String? = null
        var tokens = AgentTokenTotals()
        var errorTitle: String? = null
        var errorMessage: String? = null
        var pendingLocal = false
        var local = false
    }

    private val messages = LinkedHashMap<String, MsgState>()
    val pendingPermissions = LinkedHashMap<String, AgentPermissionRequest>()

    var isTurnActive: Boolean = false
        private set
    var retryNotice: String? = null
        private set
    var compacting: Boolean = false
        private set
    var lastTitle: String? = null
        private set
    var lastModelId: String? = null
        private set
    var lastAgentRole: String? = null
        private set

    fun reset(newSessionId: String) {
        sessionId = newSessionId
        messages.clear()
        pendingPermissions.clear()
        isTurnActive = false
        retryNotice = null
        compacting = false
        lastTitle = null
        lastModelId = null
        lastAgentRole = null
    }

    fun addLocalPrompt(msgId: String, text: String) {
        val m = MsgState(msgId, "user", System.currentTimeMillis()).apply {
            this.text = text
            pendingLocal = true
            local = true
        }
        messages[msgId] = m
    }

    fun removeLocalPrompt(msgId: String) {
        val m = messages[msgId] ?: return
        if (m.local) messages.remove(msgId)
    }

    fun addError(title: String, detail: String) {
        val id = "err_${System.nanoTime()}"
        messages[id] = MsgState(id, "error", System.currentTimeMillis()).apply {
            errorTitle = title
            errorMessage = detail
            local = true
        }
    }

    fun loadHistory(items: List<JsonObject>, activeOnServer: Boolean) {
        val preservedLocals = messages.values.filter { it.local && it.pendingLocal }.toList()
        messages.clear()
        val sorted = items.sortedBy { it.obj("time")?.long("created") ?: 0L }
        for (item in sorted) {
            applyStored(item)
        }
        for (loc in preservedLocals) {
            if (!messages.containsKey(loc.id)) {
                messages[loc.id] = loc
            }
        }
        isTurnActive = activeOnServer
        if (!activeOnServer) {
            for (m in messages.values) {
                for (p in m.parts) {
                    p.streaming = false
                    if (p.kind == PartState.Kind.TOOL && p.toolStatus == "RUNNING") {
                        p.toolStatus = "TERMINATED"
                    }
                }
            }
        }
    }

    fun replacePermissions(items: List<JsonObject>) {
        pendingPermissions.clear()
        for (o in items) {
            val id = o.str("id") ?: continue
            val src = o.obj("source")
            pendingPermissions[id] = AgentPermissionRequest(
                id = id,
                sessionId = o.str("sessionID") ?: sessionId,
                action = o.str("action").orEmpty(),
                resources = o.strList("resources"),
                toolCallId = src?.str("id"),
                messageId = src?.str("messageID")
            )
        }
        syncAwaitingPermissionFlags()
    }

    private fun applyStored(m: JsonObject) {
        val id = m.str("id") ?: return
        val created = m.obj("time")?.long("created") ?: 0L
        when (m.str("type")) {
            "user" -> {
                val msg = MsgState(id, "user", created)
                msg.text = m.str("text") ?: m.obj("payload")?.str("text").orEmpty()
                messages[id] = msg
            }
            "assistant" -> {
                val msg = MsgState(id, "assistant", created)
                msg.model = modelRef(m.obj("model"))
                msg.agentRole = m.str("agent")
                msg.tokens = parseTokens(m.obj("tokens"), m.dbl("cost"))
                m.obj("error")?.let { err ->
                    msg.errorTitle = err.str("name") ?: "Error"
                    msg.errorMessage = err.str("message") ?: err.toString()
                }
                var textIdx = 0
                var reasonIdx = 0
                m.arr("content")?.forEach { el ->
                    val co = el.asObjOrNull() ?: return@forEach
                    when (co.str("type")) {
                        "text" -> msg.parts.add(PartState("text:${textIdx++}", PartState.Kind.TEXT).apply {
                            text.append(co.str("text").orEmpty())
                        })
                        "reasoning" -> msg.parts.add(PartState("reasoning:${reasonIdx++}", PartState.Kind.REASONING).apply {
                            text.append(co.str("text").orEmpty())
                        })
                        "tool" -> {
                            val tid = co.str("id") ?: "t_${msg.parts.size}"
                            val p = PartState("tool:$tid", PartState.Kind.TOOL)
                            p.toolName = co.str("name").orEmpty()
                            val state = co.obj("state")
                            p.toolInput = state?.obj("input")?.toString().orEmpty()
                            p.toolOutput = extractContentText(state?.arr("content"))
                            p.toolStatus = when (state?.str("status")) {
                                "completed" -> "SUCCESS"
                                "error", "failed" -> "FAILED"
                                else -> "RUNNING"
                            }
                            state?.obj("error")?.let {
                                p.toolError = it.str("message")
                                if (p.toolStatus == "RUNNING") p.toolStatus = "FAILED"
                            }
                            state?.obj("metadata")?.long("exit")?.let { p.exitCode = it.toInt() }
                            msg.parts.add(p)
                        }
                    }
                }
                messages[id] = msg
            }
        }
    }

    /**
     * Folds a single live OpenCode v2 SSE event `(type, data)`.
     * Returns `true` when visible state changed and callers should re-emit [snapshot].
     */
    fun applyEvent(type: String, d: JsonObject): Boolean {
        var changed = true
        when (type) {
            "session.execution.started" -> {
                isTurnActive = true
                retryNotice = null
            }
            "session.execution.succeeded", "session.idle", "session.execution.interrupted" -> {
                endTurn(null)
            }
            "session.execution.failed" -> {
                endTurn(d.obj("error"))
            }
            "session.inbox.enqueued" -> {
                val id = d.str("inboxID") ?: d.str("id") ?: return false
                val item = d.obj("item")
                if (item?.str("type") != "user") return false
                val existing = messages[id]
                if (existing != null) {
                    existing.pendingLocal = false
                } else {
                    messages[id] = MsgState(id, "user", System.currentTimeMillis()).apply {
                        text = item.obj("payload")?.str("text").orEmpty()
                    }
                }
            }
            "session.inbox.delivered" -> {
                messages[d.str("inboxID")]?.pendingLocal = false
            }
            "session.inbox.cancelled" -> {
                messages.remove(d.str("inboxID"))
            }
            "session.step.started" -> {
                isTurnActive = true
                retryNotice = null
                val mid = d.str("assistantMessageID") ?: return false
                val msg = ensureAssistant(mid, d.long("started"))
                msg.model = modelRef(d.obj("model")) ?: msg.model
                msg.agentRole = d.str("agent") ?: msg.agentRole
            }
            "session.step.ended" -> {
                val mid = d.str("assistantMessageID") ?: return false
                val msg = messages[mid] ?: return false
                msg.tokens = parseTokens(d.obj("tokens"), d.dbl("cost"))
                msg.parts.forEach { it.streaming = false }
            }
            "session.step.failed" -> {
                val mid = d.str("assistantMessageID") ?: return false
                val msg = messages[mid] ?: return false
                d.obj("error")?.let { err ->
                    msg.errorTitle = err.str("name") ?: "Step failed"
                    msg.errorMessage = err.str("message") ?: err.toString()
                }
                msg.parts.forEach { it.streaming = false }
            }
            "session.text.started", "session.text.delta", "session.text.ended",
            "session.reasoning.started", "session.reasoning.delta", "session.reasoning.ended" -> {
                val mid = d.str("assistantMessageID") ?: return false
                val msg = ensureAssistant(mid, null)
                val reasoning = type.startsWith("session.reasoning")
                val ordinal = d.long("ordinal") ?: 0L
                val key = (if (reasoning) "reasoning:" else "text:") + ordinal
                val part = msg.parts.firstOrNull { it.key == key }
                    ?: PartState(key, if (reasoning) PartState.Kind.REASONING else PartState.Kind.TEXT)
                        .also { msg.parts.add(it) }
                when {
                    type.endsWith(".started") -> {
                        part.streaming = true
                        retryNotice = null
                    }
                    type.endsWith(".delta") -> {
                        part.text.append(d.str("delta").orEmpty())
                        part.streaming = true
                        retryNotice = null
                    }
                    else -> {
                        d.str("text")?.let {
                            part.text.setLength(0)
                            part.text.append(it)
                        }
                        part.streaming = false
                    }
                }
            }
            "session.tool.input.started", "session.tool.input.ended", "session.tool.called",
            "session.tool.progress", "session.tool.success", "session.tool.failed" -> {
                val mid = d.str("assistantMessageID") ?: return false
                val toolId = d.str("id") ?: return false
                val msg = ensureAssistant(mid, null)
                val key = "tool:$toolId"
                val part = msg.parts.firstOrNull { it.key == key }
                    ?: PartState(key, PartState.Kind.TOOL).also { msg.parts.add(it) }
                d.str("name")?.let { part.toolName = it }
                when (type) {
                    "session.tool.input.started" -> {
                        part.toolStatus = "RUNNING"
                        part.startedAt = System.currentTimeMillis()
                    }
                    "session.tool.input.ended" -> {
                        d.str("text")?.let { part.toolInput = it }
                    }
                    "session.tool.called" -> {
                        d.obj("input")?.let { part.toolInput = it.toString() }
                    }
                    "session.tool.progress" -> {
                        val md = d.obj("metadata")
                        (md?.str("output") ?: md?.str("stdout"))?.let { part.toolOutput = it }
                    }
                    "session.tool.success" -> {
                        part.toolStatus = "SUCCESS"
                        part.awaitingPermission = false
                        val out = extractContentText(d.arr("content"))
                        if (out.isNotBlank()) part.toolOutput = out
                        d.obj("metadata")?.long("exit")?.let { part.exitCode = it.toInt() }
                        part.endedAt = System.currentTimeMillis()
                    }
                    "session.tool.failed" -> {
                        part.toolStatus = "FAILED"
                        part.awaitingPermission = false
                        part.toolError = d.obj("error")?.str("message") ?: "Tool failed"
                        val out = extractContentText(d.arr("content"))
                        if (out.isNotBlank()) part.toolOutput = out
                        part.endedAt = System.currentTimeMillis()
                    }
                }
            }
            "session.retry.scheduled" -> {
                val retryNum = d.long("attempt")?.let { (it - 1).coerceAtLeast(1L) } ?: 1L
                val why = d.obj("error")?.str("message").orEmpty().take(160)
                retryNotice = if (why.isNotBlank()) "Retrying (#$retryNum): $why" else "Retrying (#$retryNum)…"
            }
            "session.compaction.started" -> compacting = true
            "session.compaction.ended", "session.compaction.failed" -> compacting = false
            "session.renamed" -> lastTitle = d.str("title")
            "session.model.selected" -> lastModelId = modelRef(d.obj("model"))
            "session.agent.selected" -> lastAgentRole = d.str("agent")
            "permission.asked" -> {
                val id = d.str("id") ?: return false
                val src = d.obj("source")
                pendingPermissions[id] = AgentPermissionRequest(
                    id = id,
                    sessionId = d.str("sessionID") ?: sessionId,
                    action = d.str("action").orEmpty(),
                    resources = d.strList("resources"),
                    toolCallId = src?.str("id"),
                    messageId = src?.str("messageID")
                )
                syncAwaitingPermissionFlags()
            }
            "permission.replied" -> {
                val id = d.str("requestID") ?: d.str("id") ?: return false
                val rejected = d.str("reply") == "reject" || d.str("decision") == "reject"
                if (!removePermission(id, rejected)) return false
            }
            else -> changed = false
        }
        return changed
    }

    private fun endTurn(errorObj: JsonObject?) {
        isTurnActive = false
        retryNotice = null
        compacting = false
        for (m in messages.values) {
            for (p in m.parts) {
                p.streaming = false
                if (p.kind == PartState.Kind.TOOL && p.toolStatus == "RUNNING") {
                    p.toolStatus = if (errorObj != null) "FAILED" else "TERMINATED"
                }
            }
        }
        if (errorObj != null) {
            addError(
                errorObj.str("name") ?: "Execution failed",
                errorObj.str("message") ?: errorObj.toString()
            )
        }
    }

    private fun ensureAssistant(id: String, startedAt: Long?): MsgState =
        messages.getOrPut(id) {
            MsgState(id, "assistant", startedAt ?: System.currentTimeMillis())
        }

    fun removePermission(id: String, rejected: Boolean): Boolean {
        val perm = pendingPermissions.remove(id) ?: return false
        val callId = perm.toolCallId
        if (!callId.isNullOrBlank()) {
            val key = "tool:$callId"
            for (m in messages.values) {
                for (p in m.parts) {
                    if (p.key == key) {
                        p.awaitingPermission = false
                        if (rejected) {
                            p.toolStatus = "REJECTED"
                            p.endedAt = System.currentTimeMillis()
                        }
                    }
                }
            }
        }
        syncAwaitingPermissionFlags()
        return true
    }

    private fun syncAwaitingPermissionFlags() {
        val awaitingCallIds = pendingPermissions.values.mapNotNull { it.toolCallId }.toSet()
        for (m in messages.values) {
            for (p in m.parts) {
                if (p.kind == PartState.Kind.TOOL) {
                    val rawId = p.key.removePrefix("tool:")
                    p.awaitingPermission = rawId in awaitingCallIds
                }
            }
        }
    }

    /** Produces immutable [AgentMessage] snapshots merging consecutive assistant steps per user turn. */
    fun snapshot(): List<AgentMessage> {
        val out = ArrayList<AgentMessage>()
        val list = messages.values.toList()
        var i = 0
        while (i < list.size) {
            val m = list[i]
            when (m.role) {
                "user" -> {
                    out.add(
                        AgentMessage(
                            id = m.id,
                            role = AgentMessage.Role.USER,
                            text = m.text,
                            isPendingLocal = m.pendingLocal,
                            createdAt = m.createdAt
                        )
                    )
                    i++
                }
                "error" -> {
                    out.add(
                        AgentMessage(
                            id = m.id,
                            role = AgentMessage.Role.ERROR,
                            text = m.errorMessage.orEmpty(),
                            errorTitle = m.errorTitle,
                            errorMessage = m.errorMessage,
                            createdAt = m.createdAt
                        )
                    )
                    i++
                }
                else -> {
                    // Fold consecutive assistant step messages into one clean visual turn
                    val textBuf = StringBuilder()
                    val reasonBuf = StringBuilder()
                    val tools = ArrayList<AgentToolEvent>()
                    var streaming = false
                    var model: String? = null
                    var agentRole: String? = null
                    var errTitle: String? = null
                    var errMsg: String? = null
                    var inTok = 0L; var outTok = 0L; var reasTok = 0L; var cacheR = 0L; var cacheW = 0L; var cost = 0.0
                    val firstId = m.id
                    val firstCreated = m.createdAt
                    while (i < list.size && list[i].role == "assistant") {
                        val step = list[i]
                        model = step.model ?: model
                        agentRole = step.agentRole ?: agentRole
                        inTok += step.tokens.input
                        outTok += step.tokens.output
                        reasTok += step.tokens.reasoning
                        cacheR += step.tokens.cacheRead
                        cacheW += step.tokens.cacheWrite
                        cost += step.tokens.costUsd
                        if (step.errorMessage != null) {
                            errTitle = step.errorTitle
                            errMsg = step.errorMessage
                        }
                        for (p in step.parts) {
                            if (p.streaming) streaming = true
                            when (p.kind) {
                                PartState.Kind.TEXT -> {
                                    if (p.text.isNotEmpty()) {
                                        if (textBuf.isNotEmpty()) textBuf.append("\n\n")
                                        textBuf.append(p.text)
                                    }
                                }
                                PartState.Kind.REASONING -> {
                                    if (p.text.isNotEmpty()) {
                                        if (reasonBuf.isNotEmpty()) reasonBuf.append("\n\n")
                                        reasonBuf.append(p.text)
                                    }
                                }
                                PartState.Kind.TOOL -> {
                                    tools.add(
                                        AgentToolEvent(
                                            key = p.key,
                                            name = p.toolName.ifBlank { "tool" },
                                            status = p.toolStatus,
                                            inputSummary = p.toolInput.take(600),
                                            output = p.toolOutput,
                                            error = p.toolError,
                                            exitCode = p.exitCode,
                                            startedAt = p.startedAt,
                                            endedAt = p.endedAt,
                                            awaitingPermission = p.awaitingPermission
                                        )
                                    )
                                }
                            }
                        }
                        i++
                    }
                    out.add(
                        AgentMessage(
                            id = firstId,
                            role = AgentMessage.Role.ASSISTANT,
                            text = textBuf.toString(),
                            reasoning = reasonBuf.toString(),
                            tools = tools,
                            model = model,
                            agentRole = agentRole,
                            tokens = AgentTokenTotals(inTok, outTok, reasTok, cacheR, cacheW, cost),
                            errorTitle = errTitle,
                            errorMessage = errMsg,
                            isStreaming = streaming,
                            createdAt = firstCreated
                        )
                    )
                }
            }
        }
        return out
    }

    companion object {
        fun parseObject(raw: String): JsonObject? =
            runCatching { JsonParser.parseString(raw).asObjOrNull() }.getOrNull()

        fun modelRef(obj: JsonObject?): String? {
            obj ?: return null
            val p = obj.str("providerID") ?: return null
            val m = obj.str("id") ?: return null
            return "$p/$m"
        }

        private fun parseTokens(o: JsonObject?, cost: Double?): AgentTokenTotals {
            if (o == null && cost == null) return AgentTokenTotals()
            val cache = o?.obj("cache")
            return AgentTokenTotals(
                input = o?.long("input") ?: 0L,
                output = o?.long("output") ?: 0L,
                reasoning = o?.long("reasoning") ?: 0L,
                cacheRead = cache?.long("read") ?: 0L,
                cacheWrite = cache?.long("write") ?: 0L,
                costUsd = cost ?: 0.0
            )
        }

        private fun extractContentText(arr: JsonArray?): String {
            arr ?: return ""
            val sb = StringBuilder()
            for (el in arr) {
                val o = el.asObjOrNull() ?: continue
                if (o.str("type") == "text") {
                    val t = o.str("text").orEmpty()
                    if (t.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append('\n')
                        sb.append(t)
                    }
                }
            }
            return sb.toString()
        }
    }
}

// Shared Gson JSON helpers (internal to agents.opencode)
internal fun JsonElement?.asObjOrNull(): JsonObject? =
    if (this != null && isJsonObject) asJsonObject else null

internal fun JsonElement?.asArrOrNull(): JsonArray? =
    if (this != null && isJsonArray) asJsonArray else null

internal fun JsonObject?.str(key: String): String? {
    val el = this?.get(key) ?: return null
    return if (el.isJsonPrimitive) runCatching { el.asString }.getOrNull() else null
}

internal fun JsonObject?.long(key: String): Long? {
    val el = this?.get(key) ?: return null
    return if (el.isJsonPrimitive) runCatching { el.asLong }.getOrNull()
        ?: runCatching { el.asDouble.toLong() }.getOrNull()
    else null
}

internal fun JsonObject?.dbl(key: String): Double? {
    val el = this?.get(key) ?: return null
    return if (el.isJsonPrimitive) runCatching { el.asDouble }.getOrNull() else null
}

internal fun JsonObject?.bool(key: String): Boolean? {
    val el = this?.get(key) ?: return null
    return if (el.isJsonPrimitive) runCatching { el.asBoolean }.getOrNull() else null
}

internal fun JsonObject?.obj(key: String): JsonObject? = this?.get(key).asObjOrNull()

internal fun JsonObject?.arr(key: String): JsonArray? = this?.get(key).asArrOrNull()

internal fun JsonObject?.strList(key: String): List<String> =
    this?.get(key).asArrOrNull()?.mapNotNull { el ->
        if (el.isJsonPrimitive) runCatching { el.asString }.getOrNull() else null
    }.orEmpty()
