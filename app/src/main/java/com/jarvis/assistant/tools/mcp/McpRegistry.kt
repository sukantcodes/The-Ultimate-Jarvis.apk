package com.jarvis.assistant.tools.mcp

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.HttpTransport
import java.net.URLEncoder

/** Live search of the public MCP registry, for apps that are not in [McpCatalog]. Anyone can publish there. */
object McpRegistry {
    private const val BASE = "https://registry.modelcontextprotocol.io/v0.1/servers"

    data class Entry(val name: String, val label: String, val url: String, val about: String)

    suspend fun search(transport: HttpTransport, query: String): List<Entry> {
        val url = "$BASE?version=latest&limit=100&search=" + URLEncoder.encode(query.trim().lowercase(), "UTF-8")
        val response = transport.execute(HttpRequestSpec("GET", url, mapOf("Accept" to "application/json")))
        if (!response.isSuccessful) error("Registry HTTP ${response.code}")
        return parse(response.body)
    }

    /** Only hosted HTTPS servers can run from a phone; local packages and templated addresses are skipped. */
    fun parse(body: String): List<Entry> {
        val servers = JsonParser.parseString(body).asJsonObject.getAsJsonArray("servers") ?: return emptyList()
        return servers.mapNotNull { item ->
            val server = (item as? JsonObject)?.get("server") as? JsonObject ?: return@mapNotNull null
            val name = server.text("name") ?: return@mapNotNull null
            val address = (server.get("remotes") as? com.google.gson.JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.text("url") }
                ?.firstOrNull { it.startsWith("https://") && !it.contains('{') }
                ?: return@mapNotNull null
            Entry(name, server.text("title") ?: name.substringAfterLast('/'), address, server.text("description").orEmpty())
        }.distinctBy { it.url }
    }

    private fun JsonObject.text(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
}
