package com.jarvis.assistant.tools.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.HttpTransport
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.tools.terminal.TermuxBackend
import com.jarvis.assistant.tools.web.HtmlText
import com.jarvis.assistant.tools.web.InjectionScanner
import com.jarvis.assistant.tools.web.UntrustedContent
import com.jarvis.assistant.tools.web.UrlGuard
import com.jarvis.assistant.tools.web.WebException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

enum class BrowserViewport(val label: String, val widthPx: Int, val heightPx: Int) {
    MOBILE("mobile", 375, 812),
    TABLET("tablet", 768, 1024),
    DESKTOP("desktop", 1280, 800);

    companion object {
        fun parse(raw: String?): BrowserViewport = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "tablet", "ipad" -> TABLET
            "desktop", "wide" -> DESKTOP
            else -> MOBILE
        }
    }
}

data class BrowserProfile(
    val name: String = "default",
    val persistCookies: Boolean = true,
    val javascriptEnabled: Boolean = true,
    val domStorageEnabled: Boolean = true,
    val customUserAgent: String? = null,
    val viewport: String = "mobile",
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class BrowserTabState(
    val id: String,
    val title: String,
    val url: String,
    val profile: String,
    val viewport: String = "mobile",
    val lastStatus: Int? = null,
    val lastScreenshotPath: String? = null,
    val lastDomSummary: String = "",
    val consoleErrors: List<String> = emptyList(),
    val networkErrors: List<String> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class BrowserConsoleEvent(
    val level: String,
    val message: String,
    val source: String = "",
    val line: Int = 0,
    val timestampMs: Long = System.currentTimeMillis()
)

data class BrowserNetworkEvent(
    val method: String,
    val url: String,
    val statusCode: Int?,
    val ok: Boolean,
    val error: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

data class DomElementSummary(
    val tag: String,
    val selector: String,
    val text: String,
    val type: String = ""
)

data class BrowserInspectionReport(
    val tabId: String,
    val profile: String,
    val requestedUrl: String,
    val finalUrl: String,
    val title: String,
    val viewport: BrowserViewport,
    val usedLiveWebView: Boolean,
    val webGlSupported: Boolean?,
    val horizontalOverflowPx: Int?,
    val domTextExcerpt: String,
    val interactiveElements: List<DomElementSummary>,
    val consoleEvents: List<BrowserConsoleEvent>,
    val networkEvents: List<BrowserNetworkEvent>,
    val screenshotFile: File?,
    val evalResult: String? = null,
    val securityWarnings: List<String> = emptyList()
)

data class BrowserRuntimeCapabilities(
    val embeddedChromiumAvailable: Boolean,
    val termuxInstalled: Boolean,
    val externalChromiumPath: String?,
    val playwrightCliPath: String?,
    val engineSummary: String
)

/**
 * Pure Kotlin URL, SSRF, and sensitive-action policy shared across every JARVIS browser consumer.
 */
object BrowserPolicy {
    private val SENSITIVE_URL_KEYWORDS = Regex(
        """(checkout|payment|pay\b|billing|card|bank|transfer|wire|delete[-_]?account|close[-_]?account|oauth/authorize|password|2fa|purchase|order/confirm)""",
        RegexOption.IGNORE_CASE
    )
    private val SENSITIVE_DOM_OR_JS_KEYWORDS = Regex(
        """(pay\s*now|submit\s*order|place\s*order|confirm\s*purchase|checkout|card\s*number|cvv|routing\s*number|delete\s*account|change\s*password|send\s*money|authorize\s*app|transfer\s*funds|document\.forms.*submit)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Validates [rawUrl]. External URLs must pass strict SSRF [UrlGuard]; explicit local JARVIS
     * dev previews (`http://127.0.0.1:<port>` or `http://localhost:<port>`) are permitted only
     * when [allowLocalPreview] is true and port >= 1024.
     */
    fun validateUrl(rawUrl: String, allowLocalPreview: Boolean = true, guard: UrlGuard = UrlGuard()): URI {
        val trimmed = rawUrl.trim()
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            throw WebException(WebException.Kind.INVALID, "Malformed URL: $rawUrl")
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") {
            throw WebException(WebException.Kind.BLOCKED, "Only http and https URLs are permitted in JARVIS Chromium Engine.")
        }
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        val port = if (uri.port == -1) (if (scheme == "https") 443 else 80) else uri.port
        if (allowLocalPreview && (host == "127.0.0.1" || host == "localhost") && port >= 1024) {
            return uri
        }
        return guard.check(trimmed)
    }

    /** Returns non-null reason if navigating, clicking, typing, or evaluating JS appears consequential. */
    fun sensitiveActionReason(url: String, actionOrSelector: String = "", jsOrValue: String = ""): String? {
        val combined = "$url | $actionOrSelector | $jsOrValue"
        SENSITIVE_URL_KEYWORDS.find(url)?.let {
            return "Target URL matches a sensitive workflow ('${it.value}'). Explicit user approval is required before automated interaction."
        }
        SENSITIVE_DOM_OR_JS_KEYWORDS.find(combined)?.let {
            return "Requested browser action touches a consequential workflow ('${it.value}' — payment, credential, or account submission)."
        }
        return null
    }
}

/**
 * Persistent multi-tab & named-profile registry backed cleanly by JSON files under `<filesDir>/browser_profiles/`.
 * Thread-safe and testable without Android WebView instantiation.
 */
class BrowserSessionStore(private val rootDir: File) {
    private val lock = Any()
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val tabsFile = File(rootDir, "tabs.json")
    private val profilesFile = File(rootDir, "profiles.json")

    private val tabs = LinkedHashMap<String, BrowserTabState>()
    private val profiles = LinkedHashMap<String, BrowserProfile>()
    @Volatile var activeTabId: String? = null
        private set

    init {
        rootDir.mkdirs()
        load()
        if (profiles.isEmpty()) {
            profiles["default"] = BrowserProfile("default", persistCookies = true, javascriptEnabled = true)
            profiles["dev_preview"] = BrowserProfile("dev_preview", persistCookies = false, javascriptEnabled = true, viewport = "mobile")
            profiles["research"] = BrowserProfile("research", persistCookies = true, javascriptEnabled = true, viewport = "desktop")
            saveProfilesLocked()
        }
    }

    fun getOrCreateProfile(name: String): BrowserProfile = synchronized(lock) {
        val clean = sanitizeName(name).ifBlank { "default" }
        profiles.getOrPut(clean) {
            BrowserProfile(clean).also { saveProfilesLocked() }
        }
    }

    fun updateProfile(profile: BrowserProfile) = synchronized(lock) {
        val clean = sanitizeName(profile.name).ifBlank { "default" }
        profiles[clean] = profile.copy(name = clean, updatedAtMs = System.currentTimeMillis())
        saveProfilesLocked()
    }

    fun listProfiles(): List<BrowserProfile> = synchronized(lock) { profiles.values.toList() }

    fun openOrUpdateTab(
        tabId: String?,
        url: String,
        title: String = "",
        profile: String = "default",
        viewport: BrowserViewport = BrowserViewport.MOBILE,
        switchTo: Boolean = true
    ): BrowserTabState = synchronized(lock) {
        getOrCreateProfile(profile)
        val existing = tabId?.takeIf { it.isNotBlank() }?.let { tabs[it] }
        val id = existing?.id ?: tabId?.takeIf { it.isNotBlank() } ?: "tab_${UUID.randomUUID().toString().take(8)}"
        val now = System.currentTimeMillis()
        val updated = (existing ?: BrowserTabState(
            id = id,
            title = title.ifBlank { url },
            url = url,
            profile = sanitizeName(profile),
            viewport = viewport.label,
            createdAtMs = now
        )).copy(
            url = url,
            title = title.ifBlank { existing?.title?.ifBlank { url } ?: url },
            profile = sanitizeName(profile),
            viewport = viewport.label,
            updatedAtMs = now
        )
        tabs[id] = updated
        // Keep tab cap tidy (max 24 tabs)
        while (tabs.size > 24) {
            val oldest = tabs.entries.minByOrNull { it.value.updatedAtMs }?.key ?: break
            tabs.remove(oldest)
        }
        if (switchTo || activeTabId == null) {
            activeTabId = id
        }
        saveTabsLocked()
        updated
    }

    fun recordInspection(tabId: String, report: BrowserInspectionReport) = synchronized(lock) {
        val cur = tabs[tabId] ?: return@synchronized
        tabs[tabId] = cur.copy(
            url = report.finalUrl.ifBlank { cur.url },
            title = report.title.ifBlank { cur.title },
            lastScreenshotPath = report.screenshotFile?.absolutePath ?: cur.lastScreenshotPath,
            lastDomSummary = report.domTextExcerpt.take(360),
            consoleErrors = report.consoleEvents.filter { it.level.equals("ERROR", true) }.map { it.message }.takeLast(12),
            networkErrors = report.networkEvents.filter { !it.ok }.map { "${it.statusCode ?: "ERR"} ${it.url}" }.takeLast(12),
            updatedAtMs = System.currentTimeMillis()
        )
        saveTabsLocked()
    }

    fun listTabs(): List<BrowserTabState> = synchronized(lock) {
        tabs.values.sortedByDescending { it.updatedAtMs }
    }

    fun getTab(tabId: String?): BrowserTabState? = synchronized(lock) {
        if (tabId.isNullOrBlank()) activeTabId?.let { tabs[it] } else tabs[tabId]
    }

    fun switchTab(tabId: String): BrowserTabState? = synchronized(lock) {
        val t = tabs[tabId] ?: return@synchronized null
        activeTabId = idFor(t)
        tabs[tabId] = t.copy(updatedAtMs = System.currentTimeMillis())
        saveTabsLocked()
        tabs[tabId]
    }

    fun closeTab(tabId: String): Boolean = synchronized(lock) {
        val removed = tabs.remove(tabId) != null
        if (removed) {
            if (activeTabId == tabId) {
                activeTabId = tabs.values.maxByOrNull { it.updatedAtMs }?.id
            }
            saveTabsLocked()
        }
        removed
    }

    private fun idFor(t: BrowserTabState) = t.id

    private fun sanitizeName(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "_").take(32)

    private fun load() {
        runCatching {
            if (profilesFile.isFile) {
                val type = object : TypeToken<List<BrowserProfile>>() {}.type
                val list: List<BrowserProfile> = gson.fromJson(profilesFile.readText(), type) ?: emptyList()
                list.forEach { profiles[it.name] = it }
            }
        }
        runCatching {
            if (tabsFile.isFile) {
                val type = object : TypeToken<List<BrowserTabState>>() {}.type
                val list: List<BrowserTabState> = gson.fromJson(tabsFile.readText(), type) ?: emptyList()
                list.forEach { tabs[it.id] = it }
                activeTabId = tabs.values.maxByOrNull { it.updatedAtMs }?.id
            }
        }
    }

    private fun saveTabsLocked() {
        runCatching { tabsFile.writeText(gson.toJson(tabs.values.toList())) }
    }

    private fun saveProfilesLocked() {
        runCatching { profilesFile.writeText(gson.toJson(profiles.values.toList())) }
    }
}

/**
 * Shared internal **Universal Chromium Engine** across all JARVIS subsystems:
 * ChatBox, Web Research, Website Creation & Validation, Skill Store, Automation, and Interactive Inspector UI.
 *
 * Uses Android's embedded Chromium engine ([WebView] + [WebSettings] + [CookieManager]) for full DOM/JS/CSS/WebGL
 * rendering, console & network capture, and screenshot snapshotting, plus optional detection of external Termux
 * Chromium/Playwright runtimes when installed, with clean HTTP fallback in non-UI JVM tests.
 */
class UniversalChromiumEngine(
    private val appContext: Context,
    private val transport: HttpTransport = ProviderRuntime.transport()
) {
    private val baseDir = File(appContext.filesDir, "workspace/.jarvis_browser").apply { mkdirs() }
    val sessionStore = BrowserSessionStore(baseDir)
    private val liveEventsLock = Any()
    private val consoleHistoryByTab = LinkedHashMap<String, MutableList<BrowserConsoleEvent>>()
    private val networkHistoryByTab = LinkedHashMap<String, MutableList<BrowserNetworkEvent>>()

    fun probeRuntimeCapabilities(): BrowserRuntimeCapabilities {
        val termux = runCatching { TermuxBackend.isInstalled(appContext) }.getOrDefault(false)
        val candidatesChromium = listOf(
            "/data/data/com.termux/files/usr/bin/chromium",
            "/data/data/com.termux/files/usr/bin/chromium-browser"
        )
        val candidatesPw = listOf(
            "/data/data/com.termux/files/usr/bin/playwright",
            "/data/data/com.termux/files/usr/local/bin/playwright"
        )
        val chromiumBin = candidatesChromium.firstOrNull { File(it).canExecute() }
        val pwBin = candidatesPw.firstOrNull { File(it).canExecute() }
        val summary = buildString {
            append("Embedded Android Chromium WebView (active)")
            if (termux) append(" | Termux detected")
            if (chromiumBin != null) append(" | Termux Chromium: $chromiumBin")
            if (pwBin != null) append(" | Playwright CLI: $pwBin")
            else append(" | External Playwright runtime not installed (using native Android Chromium instrumentation)")
        }
        return BrowserRuntimeCapabilities(
            embeddedChromiumAvailable = !isRobolectric(),
            termuxInstalled = termux,
            externalChromiumPath = chromiumBin,
            playwrightCliPath = pwBin,
            engineSummary = summary
        )
    }

    fun recentConsole(tabId: String): List<BrowserConsoleEvent> = synchronized(liveEventsLock) {
        consoleHistoryByTab[tabId]?.toList().orEmpty()
    }

    fun recentNetwork(tabId: String): List<BrowserNetworkEvent> = synchronized(liveEventsLock) {
        networkHistoryByTab[tabId]?.toList().orEmpty()
    }

    internal fun appendTelemetry(tabId: String, console: List<BrowserConsoleEvent>, network: List<BrowserNetworkEvent>) {
        synchronized(liveEventsLock) {
            val cList = consoleHistoryByTab.getOrPut(tabId) { ArrayList() }
            cList.addAll(console)
            if (cList.size > 120) cList.subList(0, cList.size - 120).clear()

            val nList = networkHistoryByTab.getOrPut(tabId) { ArrayList() }
            nList.addAll(network)
            if (nList.size > 120) nList.subList(0, nList.size - 120).clear()
        }
    }

    /**
     * Opens [url] in a tab/profile, waits for DOM + scripts + async network activity to settle,
     * runs optional [evalJs], inspects DOM/overflow/console/network, and optionally captures a PNG
     * screenshot to [screenshotOutDir].
     *
     * The tab's WebView stays alive between calls. With [navigate] = false (inspect/eval/action/screenshot
     * on the page already open) the live page is reused as-is — no reload — so typed form values, scroll
     * position and SPA state survive from one tool call to the next. Only an explicit open (or a first
     * load, or a profile change) navigates. If no live page exists yet (app restart), it loads [url] once.
     */
    suspend fun openAndInspect(
        url: String,
        tabId: String? = null,
        profileName: String = "default",
        viewport: BrowserViewport = BrowserViewport.MOBILE,
        captureScreenshot: Boolean = true,
        allowLocalPreview: Boolean = true,
        evalJs: String? = null,
        waitMsAfterLoad: Long = 650L,
        screenshotOutDir: File = File(baseDir, "screenshots"),
        navigate: Boolean = true
    ): BrowserInspectionReport {
        val checkedUri = BrowserPolicy.validateUrl(url, allowLocalPreview = allowLocalPreview)
        val cleanUrl = checkedUri.toString()
        val profile = sessionStore.getOrCreateProfile(profileName)
        val tab = sessionStore.openOrUpdateTab(tabId, cleanUrl, profile = profile.name, viewport = viewport)

        val report = if (!isRobolectric() && canRunMainLooper()) {
            runEmbeddedChromium(
                tab = tab,
                profile = profile,
                url = cleanUrl,
                viewport = viewport,
                captureScreenshot = captureScreenshot,
                evalJs = evalJs,
                waitMsAfterLoad = waitMsAfterLoad,
                screenshotOutDir = screenshotOutDir,
                navigate = navigate
            )
        } else {
            runHttpFallbackInspection(tab, cleanUrl, viewport, evalJs)
        }

        appendTelemetry(tab.id, report.consoleEvents, report.networkEvents)
        sessionStore.recordInspection(tab.id, report)
        UniversalBrowserContextProvider.publishInspectionReport(report)
        return report
    }

    /** One in-flight embedded-browser operation. [finished] flips exactly once: report, timeout or cancel. */
    private class BrowserOp(
        val tab: BrowserTabState,
        val profile: BrowserProfile,
        val url: String,
        val viewport: BrowserViewport,
        val captureScreenshot: Boolean,
        val evalJs: String?,
        val waitMsAfterLoad: Long,
        val screenshotOutDir: File
    ) {
        val deferred = CompletableDeferred<BrowserInspectionReport>()
        val finished = AtomicBoolean(false)
        val inspectorStarted = AtomicBoolean(false)
        @Volatile var awaitingLoad: Boolean = false
        val consoleEvents: MutableList<BrowserConsoleEvent> =
            Collections.synchronizedList(mutableListOf())
        val networkEvents: MutableList<BrowserNetworkEvent> =
            Collections.synchronizedList(mutableListOf())
    }

    /** A tab's live WebView, kept between tool calls so page state is not thrown away per action. */
    private class LiveTab(val webView: WebView, val profileName: String) {
        @Volatile var loadedUrl: String? = null
        @Volatile var currentOp: BrowserOp? = null
        @Volatile var lastUsedMs: Long = System.currentTimeMillis()
        /** Native-only callback: inspection data comes back through evaluateJavascript, never a JS bridge. */
        @Volatile var inspectionHandler: ((String) -> Unit)? = null
    }

    private val liveTabs = ConcurrentHashMap<String, LiveTab>()
    private val browserMutex = Mutex()
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Destroys the tab's live WebView (tab closed). Safe to call for a tab that has none. */
    fun closeLiveTab(tabId: String) {
        val live = liveTabs.remove(tabId) ?: return
        live.currentOp?.finished?.set(true)
        live.currentOp = null
        mainHandler.post { destroyLive(live) }
    }

    private fun destroyLive(live: LiveTab) {
        runCatching {
            live.inspectionHandler = null
            live.webView.stopLoading()
            live.webView.webChromeClient = null
            live.webView.destroy()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runEmbeddedChromium(
        tab: BrowserTabState,
        profile: BrowserProfile,
        url: String,
        viewport: BrowserViewport,
        captureScreenshot: Boolean,
        evalJs: String?,
        waitMsAfterLoad: Long,
        screenshotOutDir: File,
        navigate: Boolean
    ): BrowserInspectionReport = browserMutex.withLock {
        val op = BrowserOp(tab, profile, url, viewport, captureScreenshot, evalJs, waitMsAfterLoad, screenshotOutDir)
        mainHandler.post {
            try {
                startOp(op, navigate)
            } catch (t: Throwable) {
                if (op.finished.compareAndSet(false, true)) {
                    op.deferred.complete(
                        BrowserInspectionReport(
                            tabId = tab.id,
                            profile = profile.name,
                            requestedUrl = url,
                            finalUrl = url,
                            title = "",
                            viewport = viewport,
                            usedLiveWebView = false,
                            webGlSupported = null,
                            horizontalOverflowPx = null,
                            domTextExcerpt = "",
                            interactiveElements = emptyList(),
                            consoleEvents = listOf(BrowserConsoleEvent("ERROR", t.message ?: "WebView init error")),
                            networkEvents = emptyList(),
                            screenshotFile = null
                        )
                    )
                }
            }
        }
        val report = try {
            withTimeoutOrNull(EMBEDDED_TIMEOUT_MS) { op.deferred.await() }
        } catch (e: CancellationException) {
            // Stop pressed / executor timeout: cancel the op so its script can not run late, stop the load,
            // and let cancellation propagate instead of returning a fake result.
            cancelOp(op)
            throw e
        }
        if (report != null) return@withLock report
        // Timed out. Mark the op finished BEFORE anything else: a page that finishes loading afterwards
        // finds no live op and must not evaluate the (possibly click/submit) script late. stopLoading
        // also keeps the retained WebView from leaking a load nobody is waiting for.
        cancelOp(op)
        val warning = if (evalJs.isNullOrBlank()) {
            "Live Chromium WebView timed out after ${EMBEDDED_TIMEOUT_MS / 1000}s; HTTP snapshot returned instead. The tab page was left as-is."
        } else {
            "Live Chromium WebView timed out after ${EMBEDDED_TIMEOUT_MS / 1000}s; HTTP snapshot returned instead. " +
                "The script/action may already have executed on the page — inspect the tab before retrying; do not blindly repeat a click or submit."
        }
        runHttpFallbackInspection(tab, url, viewport, evalJs).copy(
            consoleEvents = listOf(BrowserConsoleEvent("WARNING", warning))
        )
    }

    private fun cancelOp(op: BrowserOp) {
        if (!op.finished.compareAndSet(false, true)) return
        val live = liveTabs[op.tab.id]
        mainHandler.post {
            if (live != null && live.currentOp === op) {
                live.currentOp = null
                runCatching { live.webView.stopLoading() }
                // A load that never finished leaves the page state unknown: force the next op to reload
                // rather than act on a half-loaded page. A timed-out eval on a loaded page keeps its state.
                if (op.awaitingLoad) live.loadedUrl = null
            }
        }
    }

    /** Runs on the main thread: reuse the tab's live page when allowed, otherwise navigate. */
    private fun startOp(op: BrowserOp, navigate: Boolean) {
        if (op.finished.get()) return
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(op.profile.persistCookies)
        }
        var live = liveTabs[op.tab.id]
        if (live != null && live.profileName != op.profile.name) {
            liveTabs.remove(op.tab.id)
            destroyLive(live)
            live = null
        }
        if (live == null) {
            live = createLiveTab(op)
            liveTabs[op.tab.id] = live
            evictLiveTabs(keepTabId = op.tab.id)
        }
        live.lastUsedMs = System.currentTimeMillis()
        live.currentOp = op
        live.webView.layout(0, 0, op.viewport.widthPx, op.viewport.heightPx)
        if (!navigate && live.loadedUrl != null) {
            // Act on the page exactly as the previous call left it: form values and SPA state intact.
            op.awaitingLoad = false
            runInspector(live, op)
        } else {
            op.awaitingLoad = true
            live.loadedUrl = null
            live.webView.loadUrl(op.url)
        }
    }

    private fun evictLiveTabs(keepTabId: String) {
        while (liveTabs.size > MAX_LIVE_TABS) {
            val victim = liveTabs.entries
                .filter { it.key != keepTabId && it.value.currentOp == null }
                .minByOrNull { it.value.lastUsedMs } ?: return
            liveTabs.remove(victim.key)
            destroyLive(victim.value)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createLiveTab(op: BrowserOp): LiveTab {
        val profile = op.profile
        lateinit var live: LiveTab
        val webView = WebView(appContext).apply {
            settings.javaScriptEnabled = profile.javascriptEnabled
            settings.domStorageEnabled = profile.domStorageEnabled
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            profile.customUserAgent?.takeIf { it.isNotBlank() }?.let {
                settings.userAgentString = it
            }
            layout(0, 0, op.viewport.widthPx, op.viewport.heightPx)
        }
        live = LiveTab(webView, profile.name)

        val inspectorReporter = object {
            fun reportInspection(jsonPayload: String) {
                val current = live.currentOp ?: return
                if (!current.finished.compareAndSet(false, true)) return
                if (live.currentOp === current) live.currentOp = null
                live.lastUsedMs = System.currentTimeMillis()
                try {
                    val root = JsonParser.parseString(jsonPayload).asJsonObject
                    val finalUrl = root.get("finalUrl")?.takeIf { !it.isJsonNull }?.asString ?: current.url
                    live.loadedUrl = finalUrl
                    val title = root.get("title")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    val overflow = root.get("overflowPx")?.takeIf { !it.isJsonNull }?.asInt
                    val webgl = root.get("webgl")?.takeIf { !it.isJsonNull }?.asBoolean
                    val textExcerpt = root.get("text")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    val evalOut = root.get("evalResult")?.takeIf { !it.isJsonNull }?.asString

                    root.getAsJsonArray("jsErrors")?.forEach { el ->
                        el.takeIf { it.isJsonPrimitive }?.asString?.let { msg ->
                            current.consoleEvents += BrowserConsoleEvent("ERROR", msg, "window/console")
                        }
                    }
                    root.getAsJsonArray("netEvents")?.forEach { el ->
                        val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                        current.networkEvents += BrowserNetworkEvent(
                            method = o.get("method")?.asString ?: "GET",
                            url = o.get("url")?.asString.orEmpty(),
                            statusCode = o.get("status")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt,
                            ok = o.get("ok")?.asBoolean == true,
                            error = o.get("error")?.takeIf { !it.isJsonNull }?.asString
                        )
                    }
                    val interactive = root.getAsJsonArray("interactive")?.mapNotNull { el ->
                        val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                        DomElementSummary(
                            tag = o.get("tag")?.asString.orEmpty(),
                            selector = o.get("selector")?.asString.orEmpty(),
                            text = o.get("text")?.asString.orEmpty(),
                            type = o.get("type")?.asString.orEmpty()
                        )
                    }.orEmpty()

                    var shotFile: File? = null
                    if (current.captureScreenshot) {
                        runCatching {
                            current.screenshotOutDir.mkdirs()
                            val bmp = Bitmap.createBitmap(current.viewport.widthPx, current.viewport.heightPx, Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(bmp)
                            webView.draw(canvas)
                            val file = File(current.screenshotOutDir, "${current.tab.id}_${current.viewport.label}_${System.currentTimeMillis()}.png")
                            FileOutputStream(file).use { fos -> bmp.compress(Bitmap.CompressFormat.PNG, 92, fos) }
                            bmp.recycle()
                            shotFile = file
                        }
                    }

                    val secWarnings = InjectionScanner.scan(textExcerpt)
                    current.deferred.complete(
                        BrowserInspectionReport(
                            tabId = current.tab.id,
                            profile = current.profile.name,
                            requestedUrl = current.url,
                            finalUrl = finalUrl,
                            title = title,
                            viewport = current.viewport,
                            usedLiveWebView = true,
                            webGlSupported = webgl,
                            horizontalOverflowPx = overflow,
                            domTextExcerpt = textExcerpt.take(8_000),
                            interactiveElements = interactive,
                            consoleEvents = synchronized(current.consoleEvents) { current.consoleEvents.toList() }.distinctBy { "${it.level}:${it.message}" },
                            networkEvents = synchronized(current.networkEvents) { current.networkEvents.toList() },
                            screenshotFile = shotFile,
                            evalResult = evalOut,
                            securityWarnings = secWarnings
                        )
                    )
                } catch (t: Throwable) {
                    current.deferred.complete(
                        BrowserInspectionReport(
                            tabId = current.tab.id,
                            profile = current.profile.name,
                            requestedUrl = current.url,
                            finalUrl = live.loadedUrl ?: current.url,
                            title = "",
                            viewport = current.viewport,
                            usedLiveWebView = true,
                            webGlSupported = null,
                            horizontalOverflowPx = null,
                            domTextExcerpt = "",
                            interactiveElements = emptyList(),
                            consoleEvents = synchronized(current.consoleEvents) { current.consoleEvents.toList() } +
                                BrowserConsoleEvent("ERROR", t.message ?: "Inspection parse error"),
                            networkEvents = synchronized(current.networkEvents) { current.networkEvents.toList() },
                            screenshotFile = null
                        )
                    )
                }
            }
        }

        live.inspectionHandler = { json -> inspectorReporter.reportInspection(json) }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                live.currentOp?.takeIf { !it.finished.get() }?.consoleEvents?.add(
                    BrowserConsoleEvent(
                        level = msg.messageLevel().name,
                        message = msg.message(),
                        source = msg.sourceId().orEmpty(),
                        line = msg.lineNumber()
                    )
                )
                return super.onConsoleMessage(msg)
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val nextUrl = request?.url?.toString().orEmpty()
                return try {
                    BrowserPolicy.validateUrl(nextUrl, allowLocalPreview = true)
                    false
                } catch (_: WebException) {
                    live.currentOp?.consoleEvents?.add(BrowserConsoleEvent("WARNING", "Blocked unsafe redirect: $nextUrl"))
                    true
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                live.currentOp?.takeIf { !it.finished.get() }?.networkEvents?.add(
                    BrowserNetworkEvent(
                        method = request?.method ?: "GET",
                        url = request?.url?.toString().orEmpty(),
                        statusCode = null,
                        ok = false,
                        error = error?.description?.toString()
                    )
                )
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                live.currentOp?.takeIf { !it.finished.get() }?.networkEvents?.add(
                    BrowserNetworkEvent(
                        method = request?.method ?: "GET",
                        url = request?.url?.toString().orEmpty(),
                        statusCode = errorResponse?.statusCode,
                        ok = false,
                        error = errorResponse?.reasonPhrase
                    )
                )
            }

            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                if (!finishedUrl.isNullOrBlank()) live.loadedUrl = finishedUrl
                // Only an op still waiting for this load may evaluate its script. If the op timed out or
                // was cancelled, currentOp is gone/finished and nothing runs late on the page.
                val current = live.currentOp ?: return
                if (current.finished.get() || !current.awaitingLoad) return
                runInspector(live, current)
            }
        }
        return live
    }

    private fun runInspector(live: LiveTab, op: BrowserOp) {
        if (op.finished.get()) return
        if (!op.inspectorStarted.compareAndSet(false, true)) return
        op.awaitingLoad = false
        live.webView.evaluateJavascript(inspectorPrepareJs(op), null)
        val delayMs = op.waitMsAfterLoad.coerceIn(150L, 4_000L)
        mainHandler.postDelayed({
            if (op.finished.get()) return@postDelayed
            runCatching {
                live.webView.evaluateJavascript(inspectorCollectJs()) { raw ->
                    val payload = decodeJavascriptString(raw)
                    if (payload != null) {
                        live.inspectionHandler?.invoke(payload)
                    } else {
                        failInspection(live, op, "Inspection script returned no data.")
                    }
                }
            }.onFailure { err ->
                failInspection(live, op, err.message ?: "Inspection script failed.")
            }
        }, delayMs)
    }

    /** evaluateJavascript returns a JSON-encoded value; a string result is decoded one level here. */
    private fun decodeJavascriptString(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching {
            val parsed = JsonParser.parseString(raw)
            if (parsed.isJsonPrimitive && parsed.asJsonPrimitive.isString) parsed.asString else null
        }.getOrNull()
    }

    /** Completes the op with an honest error report when the page cannot return inspection data. */
    private fun failInspection(live: LiveTab, op: BrowserOp, message: String) {
        if (!op.finished.compareAndSet(false, true)) return
        if (live.currentOp === op) live.currentOp = null
        live.lastUsedMs = System.currentTimeMillis()
        op.deferred.complete(
            BrowserInspectionReport(
                tabId = op.tab.id,
                profile = op.profile.name,
                requestedUrl = op.url,
                finalUrl = live.loadedUrl ?: op.url,
                title = "",
                viewport = op.viewport,
                usedLiveWebView = true,
                webGlSupported = null,
                horizontalOverflowPx = null,
                domTextExcerpt = "",
                interactiveElements = emptyList(),
                consoleEvents = synchronized(op.consoleEvents) { op.consoleEvents.toList() } +
                    BrowserConsoleEvent("ERROR", message),
                networkEvents = synchronized(op.networkEvents) { op.networkEvents.toList() },
                screenshotFile = null
            )
        )
    }

    private fun inspectorPrepareJs(op: BrowserOp): String {
        val safeUserJsJson = Gson().toJson(op.evalJs.orEmpty())
        return """
            (function(){
  
  
              // The page now stays alive between tool calls, so hooks are installed once and report
              // into per-operation arrays that are reset here — re-wrapping fetch/console on every
              // action would stack wrappers and duplicate events.
              window.__jarvisJsErrors = [];
              window.__jarvisNetEvents = [];
              const jsErrors = window.__jarvisJsErrors;
              const netEvents = window.__jarvisNetEvents;
              if (!window.__jarvisHooksInstalled) {
                window.__jarvisHooksInstalled = true;
                const origErr = console.error;
                console.error = function(){
                  if (window.__jarvisJsErrors) window.__jarvisJsErrors.push(Array.from(arguments).join(' '));
                  return origErr.apply(console, arguments);
                };
                window.addEventListener('error', function(e){
                  if (window.__jarvisJsErrors) window.__jarvisJsErrors.push((e.message || 'script error') + (e.filename ? ' @ ' + e.filename : ''));
                });
                if (window.fetch) {
                  const origFetch = window.fetch;
                  window.fetch = function(res, init){
                    const method = (init && init.method) || 'GET';
                    const u = typeof res === 'string' ? res : (res && res.url) || '';
                    return origFetch.apply(this, arguments).then(function(r){
                      if (window.__jarvisNetEvents) window.__jarvisNetEvents.push({method: method, url: u, status: r.status, ok: r.ok});
                      return r;
                    }).catch(function(err){
                      if (window.__jarvisNetEvents) window.__jarvisNetEvents.push({method: method, url: u, status: null, ok: false, error: String(err)});
                      throw err;
                    });
                  };
                }
              }
              const userScript = $safeUserJsJson;
              let evalOut = null;
              if (userScript && userScript.trim().length > 0) {
                try {
                  const res = (0, eval)(userScript);
                  evalOut = typeof res === 'string' ? res : JSON.stringify(res);
                } catch (e) {
                  evalOut = 'JS Error: ' + (e && e.message ? e.message : String(e));
                  jsErrors.push(evalOut);
                }
              }
              window.__jarvisEvalOut = evalOut;
            })();
        """.trimIndent()
    }

    /** Runs after waitMsAfterLoad and returns the report as a JSON string through evaluateJavascript. */
    private fun inspectorCollectJs(): String {
        return """
        (function(){
          try {
            const jsErrors = window.__jarvisJsErrors || [];
            const netEvents = window.__jarvisNetEvents || [];
            const evalOut = typeof window.__jarvisEvalOut === 'undefined' ? null : window.__jarvisEvalOut;
                  const overflow = Math.max(0, (document.documentElement.scrollWidth || 0) - (window.innerWidth || 0));
                  let webgl = false;
                  try {
                    const cv = document.createElement('canvas');
                    webgl = !!(cv.getContext('webgl2') || cv.getContext('webgl'));
                  } catch (_) {}
                  const interactive = [];
                  const els = document.querySelectorAll('a,button,input,select,textarea,[role="button"]');
                  for (let i = 0; i < els.length && interactive.length < 30; i++) {
                    const el = els[i];
                    const tag = (el.tagName || '').toLowerCase();
                    const idPart = el.id ? '#' + el.id : '';
                    const namePart = el.getAttribute('name') ? '[name="' + el.getAttribute('name') + '"]' : '';
                    const ariaPart = el.getAttribute('aria-label') ? '[aria-label="' + el.getAttribute('aria-label') + '"]' : '';
                    const selector = tag + idPart + namePart + ariaPart;
                    const txt = (el.innerText || el.value || el.getAttribute('placeholder') || el.getAttribute('aria-label') || '').trim().slice(0, 70);
                    interactive.push({ tag: tag, selector: selector, text: txt, type: el.type || '' });
                  }
                  const bodyText = ((document.body && document.body.innerText) || '').replace(/\s+\n/g, '\n').slice(0, 8000);
                  return JSON.stringify({
                    finalUrl: window.location.href,
                    title: document.title || '',
                    overflowPx: overflow,
                    webgl: webgl,
                    text: bodyText,
                    interactive: interactive,
                    jsErrors: jsErrors,
                    netEvents: netEvents,
                    evalResult: evalOut
                  });
                } catch (err) {
                  return JSON.stringify({
                    finalUrl: window.location.href,
                    title: document.title || '',
                    overflowPx: null,
                    webgl: null,
                    text: '',
                    interactive: [],
                    jsErrors: [String(err)],
                    netEvents: window.__jarvisNetEvents || [],
                    evalResult: typeof window.__jarvisEvalOut === 'undefined' ? null : window.__jarvisEvalOut
                  });
                }
        })();
        """.trimIndent()
    }

    private suspend fun runHttpFallbackInspection(
        tab: BrowserTabState,
        url: String,
        viewport: BrowserViewport,
        evalJs: String?
    ): BrowserInspectionReport {
        val resp = runCatching {
            transport.execute(
                HttpRequestSpec(
                    method = "GET",
                    url = url,
                    headers = mapOf("User-Agent" to MOBILE_CHROME_UA, "Accept" to "text/html,application/xhtml+xml,*/*"),
                    body = null,
                    timeoutMs = 15_000L
                )
            )
        }.getOrElse { ex ->
            return BrowserInspectionReport(
                tabId = tab.id,
                profile = tab.profile,
                requestedUrl = url,
                finalUrl = url,
                title = "",
                viewport = viewport,
                usedLiveWebView = false,
                webGlSupported = null,
                horizontalOverflowPx = null,
                domTextExcerpt = "",
                interactiveElements = emptyList(),
                consoleEvents = listOf(BrowserConsoleEvent("ERROR", ex.message ?: "HTTP fetch failed")),
                networkEvents = listOf(BrowserNetworkEvent("GET", url, null, false, ex.message)),
                screenshotFile = null
            )
        }

        val netEvent = BrowserNetworkEvent("GET", url, resp.code, resp.isSuccessful, if (resp.isSuccessful) null else "HTTP ${resp.code}")
        val (title, text, links) = HtmlText.extract(resp.body, runCatching { URI(url) }.getOrNull())
        val interactive = links.take(20).map { (lbl, href) ->
            DomElementSummary("a", "a[href=\"$href\"]", lbl.take(60), "link")
        }
        val evalNote = if (!evalJs.isNullOrBlank()) {
            "JS evaluation requires an active Android Chromium WebView runtime (not available in headless JVM fallback)."
        } else null
        return BrowserInspectionReport(
            tabId = tab.id,
            profile = tab.profile,
            requestedUrl = url,
            finalUrl = url,
            title = title,
            viewport = viewport,
            usedLiveWebView = false,
            webGlSupported = null,
            horizontalOverflowPx = null,
            domTextExcerpt = text.take(8_000),
            interactiveElements = interactive,
            consoleEvents = emptyList(),
            networkEvents = listOf(netEvent),
            screenshotFile = null,
            evalResult = evalNote,
            securityWarnings = InjectionScanner.scan(text)
        )
    }

    fun formatInspectionSummary(report: BrowserInspectionReport, includeDomText: Boolean = true): String = buildString {
        appendLine("Browser Tab: ${report.tabId} (Profile: ${report.profile}, Viewport: ${report.viewport.label} ${report.viewport.widthPx}x${report.viewport.heightPx})")
        appendLine("Engine Mode: " + if (report.usedLiveWebView) "Live Android Chromium WebView" else "Headless HTTP Inspection Fallback")
        appendLine("Title: ${report.title.ifBlank { "(untitled)" }}")
        appendLine("URL: ${report.finalUrl}")
        report.webGlSupported?.let { appendLine("WebGL Supported: $it") }
        report.horizontalOverflowPx?.let { appendLine("Horizontal Overflow: ${it}px") }
        if (report.consoleEvents.isNotEmpty()) {
            appendLine("Console Events (${report.consoleEvents.size}):")
            report.consoleEvents.take(8).forEach { appendLine("  [${it.level}] ${it.message.take(180)}") }
        }
        val failedNet = report.networkEvents.filter { !it.ok }
        if (failedNet.isNotEmpty()) {
            appendLine("Failed Network Requests (${failedNet.size}):")
            failedNet.take(8).forEach { appendLine("  - ${it.method} ${it.url} -> ${it.statusCode ?: it.error ?: "failed"}") }
        }
        if (report.interactiveElements.isNotEmpty()) {
            appendLine("Interactive Elements (${report.interactiveElements.size} sampled):")
            report.interactiveElements.take(12).forEach { el ->
                appendLine("  - ${el.selector} : \"${el.text}\"")
            }
        }
        report.evalResult?.let {
            appendLine("JS Evaluation Output:")
            appendLine(it.take(2_500))
        }
        report.screenshotFile?.let {
            appendLine("Screenshot Saved: ${it.absolutePath}")
        }
        if (includeDomText && report.domTextExcerpt.isNotBlank()) {
            appendLine()
            append(UntrustedContent.wrap(report.finalUrl, report.domTextExcerpt.take(5_000), report.securityWarnings))
        }
    }.trim()

    companion object {
        private const val EMBEDDED_TIMEOUT_MS = 18_000L
        private const val MAX_LIVE_TABS = 4
        const val MOBILE_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

        @Volatile private var instance: UniversalChromiumEngine? = null

        fun get(context: Context): UniversalChromiumEngine {
            return instance ?: synchronized(this) {
                instance ?: UniversalChromiumEngine(context.applicationContext).also { instance = it }
            }
        }

        private fun isRobolectric(): Boolean =
            Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

        private fun canRunMainLooper(): Boolean = runCatching {
            Looper.getMainLooper() != null
        }.getOrDefault(false)
    }
}
