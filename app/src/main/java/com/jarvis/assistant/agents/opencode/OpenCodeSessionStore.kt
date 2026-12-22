package com.jarvis.assistant.agents.opencode

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.jarvis.assistant.agents.model.AgentConversation
import com.jarvis.assistant.agents.model.AgentCustomProvider
import com.jarvis.assistant.agents.model.AgentMessage
import java.io.File

/**
 * Independent local persistence for OpenCode sessions, cached message snapshots, and direct-mode
 * custom providers (never touches Main Chat's `jarvis_chat_history` or `jarvis_providers`).
 */
class OpenCodeSessionStore(context: Context) {

    private val dir = File(context.applicationContext.filesDir, "agents/opencode").apply { mkdirs() }
    private val sessionsFile = File(dir, "sessions.json")
    private val messagesDir = File(dir, "messages").apply { mkdirs() }
    private val customProvidersFile = File(dir, "custom_providers.json")
    private val gson = Gson()
    private val lock = Any()

    fun loadSessions(): List<AgentConversation> = synchronized(lock) {
        if (!sessionsFile.exists()) return emptyList()
        return runCatching {
            val type = object : TypeToken<List<AgentConversation>>() {}.type
            gson.fromJson<List<AgentConversation>>(sessionsFile.readText(), type).orEmpty()
        }.getOrDefault(emptyList())
    }

    fun saveSessions(sessions: List<AgentConversation>) = synchronized(lock) {
        atomicWrite(sessionsFile, gson.toJson(sessions.sortedByDescending { it.updatedAt }))
    }

    fun loadMessages(sessionId: String): List<AgentMessage> = synchronized(lock) {
        val f = messageFile(sessionId) ?: return emptyList()
        if (!f.exists()) return emptyList()
        return runCatching {
            val type = object : TypeToken<List<AgentMessage>>() {}.type
            gson.fromJson<List<AgentMessage>>(f.readText(), type).orEmpty()
        }.getOrDefault(emptyList())
    }

    fun saveMessages(sessionId: String, messages: List<AgentMessage>) = synchronized(lock) {
        val f = messageFile(sessionId) ?: return
        // Strip streaming flag before persisting so a crashed process recovers cleanly.
        val stable = messages.takeLast(MAX_CACHED_MESSAGES).map { m ->
            if (m.isStreaming) m.copy(isStreaming = false) else m
        }
        atomicWrite(f, gson.toJson(stable))
    }

    fun deleteSessionData(sessionId: String) = synchronized(lock) {
        messageFile(sessionId)?.delete()
    }

    /** Direct/Termux mode custom provider metadata (API keys NEVER written here — vault only). */
    fun loadLocalCustomProviders(): List<AgentCustomProvider> = synchronized(lock) {
        if (!customProvidersFile.exists()) return emptyList()
        return runCatching {
            val type = object : TypeToken<List<AgentCustomProvider>>() {}.type
            gson.fromJson<List<AgentCustomProvider>>(customProvidersFile.readText(), type).orEmpty()
                .map { it.copy(apiKey = null) }
        }.getOrDefault(emptyList())
    }

    fun saveLocalCustomProviders(list: List<AgentCustomProvider>) = synchronized(lock) {
        val sanitized = list.map { it.copy(apiKey = null) }
        atomicWrite(customProvidersFile, gson.toJson(sanitized))
    }

    private fun messageFile(sessionId: String): File? {
        val safe = sessionId.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        if (safe.isBlank()) return null
        return File(messagesDir, "$safe.json")
    }

    private fun atomicWrite(target: File, content: String) {
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(content)
            if (!tmp.renameTo(target)) {
                target.writeText(content)
                tmp.delete()
            }
        }
    }

    companion object {
        private const val MAX_CACHED_MESSAGES = 180
    }
}
