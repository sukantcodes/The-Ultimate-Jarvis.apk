package com.jarvis.assistant.tools.mcp

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.net.URI
import java.security.MessageDigest

/**
 * One configured MCP server, stored locally in files (no secrets in source, nothing in the repo).
 * Headers often carry an API key, which is why the whole file lives under filesDir and is never logged.
 */
data class McpServerConfig(
    val key: String,
    val label: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val enabled: Boolean = true,
    val disabledTools: Set<String> = emptySet()
) {
    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("key", key)
        addProperty("label", label)
        addProperty("url", url)
        addProperty("enabled", enabled)
        add("headers", JsonObject().apply { headers.forEach { (k, v) -> addProperty(k, v) } })
        if (disabledTools.isNotEmpty()) {
            add("disabledTools", JsonArray().apply { disabledTools.sorted().forEach { add(it) } })
        }
    }

    companion object {
        fun fromJson(o: JsonObject): McpServerConfig? {
            val key = o.get("key")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            val url = o.get("url")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            if (key.isBlank() || url.isBlank()) return null
            val headers = o.getAsJsonObject("headers")?.entrySet()
                ?.associate { (k, v) -> k to (v.takeIf { it.isJsonPrimitive }?.asString.orEmpty()) } ?: emptyMap()
            val disabledTools = o.getAsJsonArray("disabledTools")
                ?.mapNotNull { el -> el.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() } }
                ?.toSet()
                .orEmpty()
            return McpServerConfig(
                key = sanitizeKey(key),
                label = o.get("label")?.takeIf { it.isJsonPrimitive }?.asString?.ifBlank { key } ?: key,
                url = url,
                headers = headers,
                enabled = o.get("enabled")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true,
                disabledTools = disabledTools
            )
        }

        internal fun sanitizeKey(raw: String): String =
            raw.lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_').take(24).ifBlank { "mcp" }
    }
}

/**
 * Stores the person's MCP servers in `filesDir/mcp/servers.json`.
 * A couple of well-known endpoints are offered as one-tap templates; nothing is added silently.
 */
class McpConfigStore private constructor(private val context: Context) {

    private val dir: File get() = File(context.filesDir, "mcp")
    private val file: File get() = File(dir, "servers.json")

    @Synchronized fun all(): List<McpServerConfig> = try {
        if (!file.isFile) emptyList() else {
            val parsed = JsonParser.parseString(file.readText())
            parsed.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { e ->
                (e as? JsonObject)?.let { McpServerConfig.fromJson(it) }
            } ?: emptyList()
        }
    } catch (_: Exception) { emptyList() }

    @Synchronized fun find(key: String): McpServerConfig? = all().firstOrNull { it.key == key }

    @Synchronized fun save(config: McpServerConfig) {
        val list = all().filterNot { it.key == config.key } + config
        write(list)
    }

    @Synchronized fun remove(key: String) = write(all().filterNot { it.key == key })

    @Synchronized fun setEnabled(key: String, enabled: Boolean) =
        write(all().map { if (it.key == key) it.copy(enabled = enabled) else it })

    @Synchronized fun setToolEnabled(serverKey: String, remoteToolName: String, enabled: Boolean) {
        val trimmed = remoteToolName.trim()
        if (trimmed.isEmpty()) return
        write(
            all().map { cfg ->
                if (cfg.key != serverKey) cfg
                else {
                    val updated = if (enabled) cfg.disabledTools - trimmed else cfg.disabledTools + trimmed
                    cfg.copy(disabledTools = updated)
                }
            }
        )
    }

    @Synchronized fun setDisabledTools(serverKey: String, disabled: Set<String>) =
        write(all().map { if (it.key == serverKey) it.copy(disabledTools = disabled) else it })

    /**
     * Generates a collision-free key for a custom MCP server, keeping it within the 24-character limit.
     * Collisions append a short deterministic hash of the URL (with a numeric fallback if needed).
     */
    @Synchronized fun uniqueCustomKey(label: String, url: String): String =
        uniqueCustomKey(label, url, all().map { it.key }.toSet())

    private fun write(list: List<McpServerConfig>) {
        dir.mkdirs()
        val arr = JsonArray().apply { list.forEach { add(it.toJson()) } }
        file.writeText(arr.toString())
    }

    companion object {
        @Volatile private var instance: McpConfigStore? = null

        fun get(context: Context): McpConfigStore =
            instance ?: synchronized(this) { instance ?: McpConfigStore(context.applicationContext).also { instance = it } }

        /** Validates remote endpoints require HTTPS while loopback hosts allow HTTP for local dev MCP servers. */
        fun isValidEndpointUrl(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return false
            val uri = try { URI(trimmed) } catch (_: Exception) { return false }
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return false
            return when (scheme) {
                "https" -> true
                "http" -> isLoopbackHost(host)
                else -> false
            }
        }

        fun isLoopbackHost(host: String): Boolean =
            host == "127.0.0.1" || host == "localhost" || host == "::1" || host == "[::1]"

        fun uniqueCustomKey(label: String, url: String, existingKeys: Set<String>): String {
            val slug = label.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(12).ifBlank { "server" }
            val base = ("custom_$slug").take(24)
            if (base !in existingKeys) return base
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(url.trim().lowercase().toByteArray(Charsets.UTF_8))
            val shortHash = digest.take(3).joinToString("") { "%02x".format(it) }.take(4)
            val hashed = ("custom_${slug.take(12)}_$shortHash").take(24)
            if (hashed !in existingKeys) return hashed
            var index = 2
            while (true) {
                val suffix = "_$index"
                val candidate = base.take(24 - suffix.length) + suffix
                if (candidate !in existingKeys) return candidate
                index++
            }
        }

        /** Ready-to-use presets; the person still has to add one explicitly. */
        val TEMPLATES = listOf(
            McpServerConfig("deepwiki", "DeepWiki", "https://mcp.deepwiki.com/mcp", enabled = false),
            McpServerConfig("local_host", "Local MCP (host:port)", "http://127.0.0.1:3000/mcp", enabled = false)
        )
    }
}
