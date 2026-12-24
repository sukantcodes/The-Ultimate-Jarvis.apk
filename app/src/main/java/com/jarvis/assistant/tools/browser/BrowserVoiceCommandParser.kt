package com.jarvis.assistant.tools.browser

import java.net.URLEncoder
import java.util.Locale

/**
 * Pure-Kotlin voice command parser for the shared Universal JARVIS Browser.
 * Supports English and Hinglish natural commands without hijacking unrelated phone/app commands.
 */
object BrowserVoiceCommandParser {

    sealed class Command {
        data class OpenUrl(val url: String, val label: String) : Command()
        data object ReadPage : Command()
        data class SearchCurrentSite(val query: String) : Command()
        data object GoBack : Command()
        data object GoForward : Command()
        data object Reload : Command()
        data object None : Command()
    }

    private val KNOWN_SITES = linkedMapOf(
        "youtube" to "https://www.youtube.com",
        "google" to "https://www.google.com",
        "github" to "https://github.com",
        "wikipedia" to "https://en.wikipedia.org",
        "reddit" to "https://www.reddit.com",
        "twitter" to "https://x.com",
        "x" to "https://x.com",
        "instagram" to "https://www.instagram.com",
        "facebook" to "https://www.facebook.com",
        "linkedin" to "https://www.linkedin.com",
        "stackoverflow" to "https://stackoverflow.com",
        "stack overflow" to "https://stackoverflow.com",
        "gmail" to "https://mail.google.com",
        "maps" to "https://maps.google.com",
        "amazon" to "https://www.amazon.in",
        "flipkart" to "https://www.flipkart.com",
        "netflix" to "https://www.netflix.com",
        "news" to "https://news.google.com"
    )

    private val LEADING_WAKE = Regex(
        """^(?:hey|hi|hello|ok|okay|suno|please)?[\s,]*(?:jarvis|kyraa|ultron|friday|edith|vision|ares|k2|hal|venom)?[\s,:;-]*""",
        RegexOption.IGNORE_CASE
    )

    private val DOMAIN_RE = Regex("""^[a-z0-9-]+(\.[a-z0-9-]+)+(/[^\s]*)?$""", RegexOption.IGNORE_CASE)

    fun parse(rawCommand: String, hasActiveBrowserPage: Boolean = false): Command {
        val cleaned = rawCommand.trim()
            .replace(LEADING_WAKE, "")
            .trim()
            .trimEnd('.', '!', '?', '।')
        if (cleaned.isEmpty()) return Command.None
        val lower = cleaned.lowercase(Locale.ROOT)

        // 1. Read / summarize current page
        if (lower in setOf(
                "read this page", "read page", "read the page", "read current page",
                "what is written on this page", "whats written on this page", "what's written on this page",
                "what does this page say", "what is on this page", "summarize this page",
                "summarise this page", "is page pe kya likha hai", "is page par kya likha hai",
                "ye page padho", "page padho", "page read karo", "is page ko padho"
            ) || (lower.contains("this page") && (lower.contains("read") || lower.contains("written") || lower.contains("summarize") || lower.contains("summarise") || lower.contains("explain")))
        ) {
            return Command.ReadPage
        }

        // 2. Navigation controls (go back / go forward / reload)
        if (lower in setOf("go back", "navigate back", "browser back", "back page", "previous page", "peeche jao", "piche jao", "wapas jao")) {
            return Command.GoBack
        }
        if (lower in setOf("go forward", "navigate forward", "browser forward", "next page", "aage jao")) {
            return Command.GoForward
        }
        if (lower in setOf("reload", "reload page", "reload this page", "refresh page", "refresh this page", "page refresh karo", "page reload karo")) {
            return Command.Reload
        }

        // 3. Search within current website
        val siteSearchEn = Regex(
            """^search(?:\s+for)?\s+(.+?)\s+(?:on|in)\s+(?:this|the\s+current|current)\s+(?:website|site|page)$""",
            RegexOption.IGNORE_CASE
        ).find(cleaned)
        if (siteSearchEn != null) {
            val q = siteSearchEn.groupValues[1].trim()
            if (q.isNotBlank()) return Command.SearchCurrentSite(q)
        }
        val siteSearchHi = Regex(
            """^(?:is|ye)\s+(?:website|site|page)\s+(?:pe|par)\s+(.+?)\s+(?:search|dhundo|khojo)(?:\s+karo)?$""",
            RegexOption.IGNORE_CASE
        ).find(cleaned)
        if (siteSearchHi != null) {
            val q = siteSearchHi.groupValues[1].trim()
            if (q.isNotBlank()) return Command.SearchCurrentSite(q)
        }

        // 4. Open website / known site / explicit domain (reject unsafe schemes!)
        val target = when {
            lower.startsWith("open website ") -> cleaned.substring(13).trim()
            lower.startsWith("open site ") -> cleaned.substring(10).trim()
            lower.startsWith("open browser ") -> cleaned.substring(13).trim()
            lower.startsWith("open in browser ") -> cleaned.substring(16).trim()
            lower.startsWith("open ") -> cleaned.substring(5).trim()
            lower.endsWith(" kholo") -> cleaned.removeSuffix("kholo").removeSuffix("Kholo").trim()
            lower.endsWith(" open karo") -> cleaned.dropLast(" open karo".length).trim()
            else -> ""
        }.trim().trimEnd('.', '!', '?')

        if (target.isNotEmpty()) {
            val tLower = target.lowercase(Locale.ROOT)
                .removePrefix("the ")
                .removeSuffix(" website")
                .removeSuffix(" site")
                .removeSuffix(" in browser")
                .removeSuffix(" in the browser")
                .trim()
            // Reject dangerous schemes explicitly
            if (tLower.startsWith("file://") || tLower.startsWith("javascript:") || tLower.startsWith("content://")) {
                return Command.None
            }
            if (tLower.startsWith("http://") || tLower.startsWith("https://")) {
                return Command.OpenUrl(target, target)
            }
            KNOWN_SITES[tLower]?.let { url ->
                return Command.OpenUrl(url, tLower.replaceFirstChar { it.uppercase(Locale.ROOT) })
            }
            if (DOMAIN_RE.matches(tLower)) {
                return Command.OpenUrl("https://$tLower", tLower)
            }
        }

        // 5. Fallback "read this" only when browser actually has an open page
        if (hasActiveBrowserPage && lower in setOf("read this", "what does this say", "kya likha hai")) {
            return Command.ReadPage
        }

        return Command.None
    }

    /** Builds a safe site-scoped search URL targeting [currentUrl]'s host. */
    fun buildSiteSearchUrl(currentUrl: String, query: String): String {
        val cleanQuery = query.trim()
        val host = WorkspaceBrowserRules.extractHost(currentUrl)
        val scoped = if (!host.isNullOrBlank()) "site:$host $cleanQuery" else cleanQuery
        val encoded = URLEncoder.encode(scoped, "UTF-8")
        return "https://www.google.com/search?q=$encoded"
    }
}
