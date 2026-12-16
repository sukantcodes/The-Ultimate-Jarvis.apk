package com.jarvis.assistant.tools.mcp

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/**
 * One configured MCP server, stored locally in files (no secrets in source, nothing in the repo).
 * Headers often carry an API key, which is why the whole file lives under filesDir and is never logged.
 */
data class McpServerConfig(
    val key: String,
    val label: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val enabled: Boolean = true
) {
    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("key", key)
        addProperty("label", label)
        addProperty("url", url)
        addProperty("enabled", enabled)
        add("headers", JsonObject().apply { headers.forEach { (k, v) -> addProperty(k, v) } })
    }

    companion object {
        fun fromJson(o: JsonObject): McpServerConfig? {
            val key = o.get("key")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            val url = o.get("url")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            if (key.isBlank() || url.isBlank()) return null
            val headers = o.getAsJsonObject("headers")?.entrySet()
                ?.associate { (k, v) -> k to (v.takeIf { it.isJsonPrimitive }?.asString.orEmpty()) } ?: emptyMap()
            return McpServerConfig(
                key = key.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(24),
                label = o.get("label")?.takeIf { it.isJsonPrimitive }?.asString?.ifBlank { key } ?: key,
                url = url,
                headers = headers,
                enabled = o.get("enabled")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true
            )
        }
    }
}

/**
 * Stores the person's MCP servers in `filesDir/mcp/servers.json`.
 * A couple of well-known local endpoints are offered as one-tap templates; nothing is added silently.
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

    @Synchronized fun save(config: McpServerConfig) {
        val list = all().filterNot { it.key == config.key } + config
        write(list)
    }

    @Synchronized fun remove(key: String) = write(all().filterNot { it.key == key })

    @Synchronized fun setEnabled(key: String, enabled: Boolean) =
        write(all().map { if (it.key == key) it.copy(enabled = enabled) else it })

    private fun write(list: List<McpServerConfig>) {
        dir.mkdirs()
        val arr = com.google.gson.JsonArray().apply { list.forEach { add(it.toJson()) } }
        file.writeText(arr.toString())
    }

    companion object {
        @Volatile private var instance: McpConfigStore? = null

        fun get(context: Context): McpConfigStore =
            instance ?: synchronized(this) { instance ?: McpConfigStore(context.applicationContext).also { instance = it } }

        /** Ready-to-use presets; the person still has to add one explicitly. */
        val TEMPLATES = listOf(
            McpServerConfig("deepwiki", "DeepWiki", "https://mcp.deepwiki.com/mcp", enabled = false),
            McpServerConfig("local_host", "Local MCP (host:port)", "http://127.0.0.1:3000/mcp", enabled = false)
        )
    }
}
