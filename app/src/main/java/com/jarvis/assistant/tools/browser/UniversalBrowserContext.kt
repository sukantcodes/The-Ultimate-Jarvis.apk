package com.jarvis.assistant.tools.browser

import com.jarvis.assistant.tools.web.InjectionScanner
import com.jarvis.assistant.tools.web.UntrustedContent
import java.lang.ref.WeakReference
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Authorized, sanitized snapshot of the single shared JARVIS In-App Browser state.
 *
 * Strictly NEVER holds cookies, passwords, authentication headers, localStorage dumps,
 * or session secrets. All page text is truncated, scrubbed, scanned for prompt injection,
 * and wrapped in [UntrustedContent] before reaching any AI prompt.
 */
data class UniversalBrowserSnapshot(
    val url: String,
    val title: String = "",
    val isLoading: Boolean = false,
    val tabId: String? = null,
    val profile: String = "default",
    val pageText: String = "",
    val metaDescription: String = "",
    val interactiveElements: List<DomElementSummary> = emptyList(),
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val lastError: String? = null,
    val securityWarnings: List<String> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val domain: String
        get() = WorkspaceBrowserRules.extractHost(url).orEmpty()

    val hasReadableContent: Boolean
        get() = url.isNotBlank() &&
            !WorkspaceBrowserRules.isGoogleSignInUrl(url) &&
            pageText.isNotBlank()
}

/**
 * Application-wide live browser context & control bus shared across:
 * Chatbox, Agents Mode, Voice (`VoiceCommandRouter`), and all 10 AI identities
 * (JARVIS, KYRAA, ULTRON, FRIDAY, EDITH, VISION, ARES, K2, HAL, VENOM).
 */
object UniversalBrowserContextProvider {

    interface BrowserHost {
        fun browserGoBack(): Boolean
        fun browserGoForward(): Boolean
        fun browserReload(): Boolean
        fun browserNavigate(url: String): Boolean
        fun browserSearchCurrentSite(query: String): Boolean
        fun browserRequestPageText(onResult: (String) -> Unit)
    }

    private const val MAX_PAGE_TEXT_CHARS = 4_000
    private const val MAX_PROMPT_TEXT_CHARS = 2_400
    private const val DEFAULT_CACHE_MS = 10_000L

    private val _snapshot = MutableStateFlow<UniversalBrowserSnapshot?>(null)
    val snapshot: StateFlow<UniversalBrowserSnapshot?> = _snapshot.asStateFlow()

    @Volatile private var activeHostRef: WeakReference<BrowserHost>? = null
    @Volatile private var lastScrapedUrl: String = ""
    @Volatile private var lastScrapedAtMs: Long = 0L

    // Scrub common credential/header patterns before storing or injecting into any AI prompt.
    private val SECRET_PATTERNS = listOf(
        Regex("""(?i)\b(authorization|cookie|set-cookie)\s*:\s*[^\r\n]+"""),
        Regex("""(?i)\bbearer\s+[A-Za-z0-9\-._~+/]+=*"""),
        Regex("""(?i)\b(password|passwd|pwd|api[_-]?key|access[_-]?token|refresh[_-]?token|session[_-]?id|client[_-]?secret)\s*[:=]\s*["']?[^\s"'&,;]{4,}["']?""")
    )

    private val PAGE_CONTEXT_HINTS = listOf(
        "this page", "current page", "open page", "this website", "current website",
        "this site", "current site", "this tab", "open tab", "active tab",
        "on screen", "what is written", "what's written", "read this", "read page",
        "read the page", "summarize this", "summarise this", "explain this page",
        "search on this", "search this site", "search this website", "browser",
        "is page", "ye page", "yeh page", "is website", "ye website", "is site",
        "kya likha", "page padho", "page batao", "go back", "go forward", "reload page"
    )

    fun attachHost(host: BrowserHost) {
        activeHostRef = WeakReference(host)
    }

    fun detachHost(host: BrowserHost) {
        if (activeHostRef?.get() === host) activeHostRef = null
    }

    fun activeHost(): BrowserHost? = activeHostRef?.get()

    fun current(): UniversalBrowserSnapshot? = _snapshot.value

    fun hasActivePage(): Boolean = !_snapshot.value?.url.isNullOrBlank()

    /** Updates lightweight navigation metadata without wiping already-extracted page text for the same URL. */
    fun updateNavigation(
        url: String,
        title: String = "",
        isLoading: Boolean = false,
        tabId: String? = null,
        profile: String = "default",
        canGoBack: Boolean = false,
        canGoForward: Boolean = false,
        lastError: String? = null
    ) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank() || cleanUrl == "about:blank") return
        val prev = _snapshot.value
        val sameUrl = prev != null && prev.url == cleanUrl
        val isSignIn = WorkspaceBrowserRules.isGoogleSignInUrl(cleanUrl)
        _snapshot.value = UniversalBrowserSnapshot(
            url = cleanUrl,
            title = title.ifBlank { if (sameUrl) prev?.title.orEmpty() else "" },
            isLoading = isLoading,
            tabId = tabId ?: if (sameUrl) prev?.tabId else null,
            profile = profile,
            pageText = if (isSignIn) "" else if (sameUrl) prev?.pageText.orEmpty() else "",
            metaDescription = if (isSignIn) "" else if (sameUrl) prev?.metaDescription.orEmpty() else "",
            interactiveElements = if (isSignIn) emptyList() else if (sameUrl) prev?.interactiveElements.orEmpty() else emptyList(),
            canGoBack = canGoBack,
            canGoForward = canGoForward,
            lastError = lastError,
            securityWarnings = if (isSignIn) emptyList() else if (sameUrl) prev?.securityWarnings.orEmpty() else emptyList(),
            updatedAtMs = System.currentTimeMillis()
        )
    }

    /** Records extracted page content after sanitization and prompt-injection scanning. */
    fun updatePageContent(
        url: String,
        title: String,
        rawText: String,
        metaDescription: String = "",
        interactiveElements: List<DomElementSummary> = emptyList(),
        tabId: String? = null,
        profile: String = "default",
        canGoBack: Boolean = _snapshot.value?.canGoBack ?: false,
        canGoForward: Boolean = _snapshot.value?.canGoForward ?: false,
        lastError: String? = null
    ) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank() || cleanUrl == "about:blank") return
        val isSignIn = WorkspaceBrowserRules.isGoogleSignInUrl(cleanUrl)
        val sanitized = if (isSignIn) "" else sanitizePageText(rawText)
        val safeMeta = if (isSignIn) "" else sanitizePageText(metaDescription).take(320)
        val warnings = if (isSignIn || sanitized.isBlank()) emptyList() else InjectionScanner.scan(sanitized)
        val now = System.currentTimeMillis()
        lastScrapedUrl = cleanUrl
        lastScrapedAtMs = now
        _snapshot.value = UniversalBrowserSnapshot(
            url = cleanUrl,
            title = title.trim().take(200),
            isLoading = false,
            tabId = tabId ?: _snapshot.value?.tabId,
            profile = profile,
            pageText = sanitized,
            metaDescription = safeMeta,
            interactiveElements = if (isSignIn) emptyList() else interactiveElements.take(20),
            canGoBack = canGoBack,
            canGoForward = canGoForward,
            lastError = lastError,
            securityWarnings = warnings,
            updatedAtMs = now
        )
    }

    fun publishInspectionReport(report: BrowserInspectionReport) {
        updatePageContent(
            url = report.finalUrl.ifBlank { report.requestedUrl },
            title = report.title,
            rawText = report.domTextExcerpt,
            interactiveElements = report.interactiveElements,
            tabId = report.tabId,
            profile = report.profile,
            lastError = report.consoleEvents.firstOrNull { it.level.equals("ERROR", true) }?.message
        )
    }

    /** Prevents needless re-scraping when the exact same page was captured moments ago. */
    fun needsRefresh(url: String, maxAgeMs: Long = DEFAULT_CACHE_MS): Boolean {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank() || WorkspaceBrowserRules.isGoogleSignInUrl(cleanUrl)) return false
        val snap = _snapshot.value ?: return true
        if (snap.url != cleanUrl) return true
        if (lastScrapedUrl != cleanUrl || snap.pageText.isBlank()) return true
        return (System.currentTimeMillis() - lastScrapedAtMs) > maxAgeMs
    }

    fun clear() {
        _snapshot.value = null
        lastScrapedUrl = ""
        lastScrapedAtMs = 0L
    }

    fun sanitizePageText(raw: String): String {
        if (raw.isBlank()) return ""
        var text = raw.replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
        for (pattern in SECRET_PATTERNS) {
            text = pattern.replace(text) { m ->
                val prefix = m.value.substringBefore(':').substringBefore('=').take(24)
                "$prefix: [REDACTED]"
            }
        }
        return text.replace(Regex("\\s{3,}"), "\n\n").trim().take(MAX_PAGE_TEXT_CHARS)
    }

    fun isPageContextQuery(userQuery: String): Boolean {
        val lower = userQuery.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return false
        return PAGE_CONTEXT_HINTS.any { lower.contains(it) }
    }

    /**
     * Returns compact, untrusted-data-wrapped browser context ONLY when the user's request refers
     * to the active page/browser (keeps unrelated coding/chat prompts clean and token-efficient).
     */
    fun promptContextIfRelevant(userQuery: String): String {
        val snap = _snapshot.value ?: return ""
        if (snap.url.isBlank()) return ""
        if (!isPageContextQuery(userQuery)) return ""
        return formatPromptBlock(snap)
    }

    fun formatPromptBlock(snap: UniversalBrowserSnapshot): String = buildString {
        appendLine("[ACTIVE_IN_APP_BROWSER_CONTEXT]")
        appendLine("URL: ${snap.url}")
        if (snap.title.isNotBlank()) appendLine("Title: ${snap.title}")
        if (snap.tabId != null) appendLine("Tab ID: ${snap.tabId}")
        appendLine("Loading: ${snap.isLoading} | CanGoBack: ${snap.canGoBack} | CanGoForward: ${snap.canGoForward}")
        if (!snap.lastError.isNullOrBlank()) appendLine("Last Browser Error: ${snap.lastError.take(200)}")
        if (WorkspaceBrowserRules.isGoogleSignInUrl(snap.url)) {
            append("Protected sign-in page: content reading is disabled by WorkSpace browser security rules.")
            return@buildString
        }
        if (snap.metaDescription.isNotBlank()) {
            appendLine("Meta: ${snap.metaDescription}")
        }
        if (snap.interactiveElements.isNotEmpty()) {
            appendLine("Interactive elements (${snap.interactiveElements.size.coerceAtMost(8)}):")
            snap.interactiveElements.take(8).forEach { el ->
                appendLine("  - ${el.selector}: \"${el.text.take(50)}\"")
            }
        }
        if (snap.pageText.isNotBlank()) {
            appendLine()
            append(
                UntrustedContent.wrap(
                    source = snap.url,
                    text = snap.pageText.take(MAX_PROMPT_TEXT_CHARS),
                    warnings = snap.securityWarnings
                )
            )
        }
    }.trim()
}
