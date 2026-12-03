package com.jarvis.assistant.tools.web

import android.content.Context
import com.google.gson.JsonParser
import com.jarvis.assistant.gmail.SkillHubStorage
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.HttpTransport
import com.jarvis.assistant.provider.TransportException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Search provider honoring optional Google Custom Search API credentials configured in
 * API & Email Skill Hub, with seamless automatic fallback to DuckDuckGo HTML search when
 * Custom Search is disabled or unconfigured.
 */
class ConfigurableSearchProvider @JvmOverloads constructor(
    context: Context,
    private val transport: HttpTransport,
    private val fallback: SearchProvider = DuckDuckGoHtmlSearch(transport),
    private val storage: SkillHubStorage = SkillHubStorage(context.applicationContext)
) : SearchProvider {

    override suspend fun search(query: String, limit: Int): List<SearchResult> {
        val cfg = runCatching { storage.getCustomSearchConfig() }.getOrNull()
        if (cfg == null || !cfg.enabled || !cfg.isConfigured) {
            return fallback.search(query, limit)
        }
        return try {
            googleCustomSearch(cfg.apiKey, cfg.engineId, query, limit)
        } catch (_: WebException) {
            // Degrade gracefully to keyless search if optional Custom Search hits quota/invalid key
            fallback.search(query, limit)
        }
    }

    suspend fun googleCustomSearch(
        apiKey: String,
        engineId: String,
        query: String,
        limit: Int = 6
    ): List<SearchResult> {
        val num = limit.coerceIn(1, 10)
        val encodedQ = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8.name())
        val encodedCx = URLEncoder.encode(engineId.trim(), StandardCharsets.UTF_8.name())
        val url = "https://customsearch.googleapis.com/customsearch/v1?cx=$encodedCx&q=$encodedQ&num=$num"
        val resp = try {
            transport.execute(
                HttpRequestSpec(
                    method = "GET",
                    url = url,
                    headers = mapOf(
                        "Accept" to "application/json",
                        "X-Goog-Api-Key" to apiKey.trim()
                    ),
                    body = null,
                    timeoutMs = 15_000L
                )
            )
        } catch (_: TransportException) {
            throw WebException(WebException.Kind.NETWORK, "Google Custom Search could not be reached.")
        }
        if (!resp.isSuccessful) {
            throw WebException(WebException.Kind.HTTP, "Google Custom Search answered with HTTP ${resp.code}.")
        }
        return parseGoogleResults(resp.body).take(num)
    }

    internal fun parseGoogleResults(body: String): List<SearchResult> {
        val root = try {
            JsonParser.parseString(body).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        val items = root.get("items")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val title = o.get("title")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            val link = o.get("link")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            val snippet = o.get("snippet")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            if (link.isNotBlank() && title.isNotBlank()) SearchResult(title, link, snippet) else null
        }
    }
}
