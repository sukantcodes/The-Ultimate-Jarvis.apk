package com.jarvis.assistant.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.tools.browser.BrowserConsoleEvent
import com.jarvis.assistant.tools.browser.BrowserNetworkEvent
import com.jarvis.assistant.tools.browser.BrowserPolicy
import com.jarvis.assistant.tools.browser.BrowserViewport
import com.jarvis.assistant.tools.browser.UniversalChromiumEngine
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.premium.PremiumOptionList
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import java.io.File
import java.io.FileOutputStream

/**
 * Interactive Black Liquid-Glass internal Chromium Browser & Developer Inspector UI.
 * Shares persistent profiles, multi-tab state, console/network buffers, and SSRF policy
 * directly with [UniversalChromiumEngine].
 */
class ChromiumBrowserActivity : AppCompatActivity() {

    private lateinit var engine: UniversalChromiumEngine
    private lateinit var backdrop: GlassBackdropView
    private lateinit var webView: WebView
    private lateinit var etUrl: EditText
    private lateinit var tvProfileChip: TextView
    private lateinit var tvTabCount: TextView
    private lateinit var tvViewportChip: TextView
    private lateinit var inspectorContainer: LinearLayout
    private lateinit var tvInspectorOutput: TextView
    private lateinit var etQuickJs: EditText

    private var activeTabId: String? = null
    private var activeProfile: String = "default"
    private var activeViewport: BrowserViewport = BrowserViewport.MOBILE
    private var inspectorTab = 0 // 0=Console, 1=Network, 2=DOM/JS

    private val localConsole = ArrayList<BrowserConsoleEvent>()
    private val localNetwork = ArrayList<BrowserNetworkEvent>()

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        engine = UniversalChromiumEngine.get(this)
        activeTabId = intent.getStringExtra(EXTRA_TAB_ID)
        activeProfile = intent.getStringExtra(EXTRA_PROFILE)?.takeIf { it.isNotBlank() } ?: "default"
        val initialUrl = intent.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() }
            ?: engine.sessionStore.getTab(activeTabId)?.url
            ?: "https://example.com"

        val c = ChatThemeColors.of(this)
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()

        val root = FrameLayout(this)
        backdrop = GlassBackdropView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(backdrop)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
        }

        // Top URL & Action Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 90),
                c.cardBg,
                16f,
                1f,
                this@ChromiumBrowserActivity
            )
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
        }

        val btnBack = actionButton("←", c.textPrimary) {
            if (::webView.isInitialized && webView.canGoBack()) webView.goBack() else finish()
        }
        topBar.addView(btnBack, LinearLayout.LayoutParams(dp(48f), dp(48f)))

        etUrl = EditText(this).apply {
            setText(initialUrl)
            hint = "https://..."
            setHintTextColor(c.textSecondary)
            setTextColor(c.textPrimary)
            textSize = 13f
            typeface = JarvisFonts.body(this@ChromiumBrowserActivity)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            background = null
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    navigateTo(text.toString())
                    true
                } else false
            }
        }
        topBar.addView(etUrl, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val btnGo = actionButton("↻", accent) { navigateTo(etUrl.text.toString()) }
        topBar.addView(btnGo, LinearLayout.LayoutParams(dp(48f), dp(48f)))

        val btnShot = actionButton("📷", secondary) { captureViewportPng() }
        topBar.addView(btnShot, LinearLayout.LayoutParams(dp(48f), dp(48f)))

        val btnClose = actionButton("✕", c.textSecondary) { finish() }
        topBar.addView(btnClose, LinearLayout.LayoutParams(dp(48f), dp(48f)))

        column.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Strip: Profile, Tabs, Viewport, Inspector toggle
        val strip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
        }

        tvProfileChip = pillChip("Profile: $activeProfile", accent, c.cardBg) { pickProfile() }
        strip.addView(tvProfileChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply {
            marginEnd = dp(6f)
        })

        tvTabCount = pillChip("Tabs (1)", secondary, c.cardBg) { openTabSwitcher() }
        strip.addView(tvTabCount, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply {
            marginEnd = dp(6f)
        })

        tvViewportChip = pillChip("View: Mobile", c.textPrimary, c.cardBg) { cycleViewport() }
        strip.addView(tvViewportChip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply {
            marginEnd = dp(6f)
        })

        val btnInspector = pillChip("Inspector ▾", accent, ColorUtils.setAlphaComponent(accent, 34)) {
            inspectorContainer.visibility =
                if (inspectorContainer.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            refreshInspectorText()
        }
        strip.addView(btnInspector, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)))

        column.addView(strip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Main Chromium WebView Card
        val webCard = FrameLayout(this).apply {
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 75),
                c.bg,
                16f,
                1f,
                this@ChromiumBrowserActivity
            )
            setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
        }

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                    localConsole += BrowserConsoleEvent(
                        msg.messageLevel().name,
                        msg.message(),
                        msg.sourceId().orEmpty(),
                        msg.lineNumber()
                    )
                    if (localConsole.size > 100) localConsole.removeAt(0)
                    refreshInspectorText()
                    return super.onConsoleMessage(msg)
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url?.toString().orEmpty()
                    return try {
                        BrowserPolicy.validateUrl(u, allowLocalPreview = true)
                        val sensitive = BrowserPolicy.sensitiveActionReason(u)
                        if (sensitive != null) {
                            Toast.makeText(this@ChromiumBrowserActivity, "Sensitive workflow detected: review carefully", Toast.LENGTH_LONG).show()
                        }
                        false
                    } catch (ex: Exception) {
                        localConsole += BrowserConsoleEvent("WARNING", "Blocked unsafe URL: $u (${ex.message})")
                        refreshInspectorText()
                        true
                    }
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    localNetwork += BrowserNetworkEvent(
                        request?.method ?: "GET",
                        request?.url?.toString().orEmpty(),
                        null,
                        false,
                        error?.description?.toString()
                    )
                    refreshInspectorText()
                }

                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                    localNetwork += BrowserNetworkEvent(
                        request?.method ?: "GET",
                        request?.url?.toString().orEmpty(),
                        errorResponse?.statusCode,
                        false,
                        errorResponse?.reasonPhrase
                    )
                    refreshInspectorText()
                }

                override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                    finishedUrl?.let { etUrl.setText(it) }
                    val tab = engine.sessionStore.openOrUpdateTab(
                        tabId = activeTabId,
                        url = finishedUrl ?: etUrl.text.toString(),
                        title = view?.title.orEmpty(),
                        profile = activeProfile,
                        viewport = activeViewport
                    )
                    activeTabId = tab.id
                    tvTabCount.text = "Tabs (${engine.sessionStore.listTabs().size})"
                    localNetwork += BrowserNetworkEvent("GET", finishedUrl.orEmpty(), 200, true, "Loaded")
                    refreshInspectorText()
                }
            }
        }
        webCard.addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        column.addView(webCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Collapsible Bottom Inspector Drawer
        inspectorContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(secondary, 100),
                c.cardBg,
                16f,
                1f,
                this@ChromiumBrowserActivity
            )
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        }

        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabsRow.addView(pillChip("Console", accent, c.bg) { inspectorTab = 0; refreshInspectorText() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(6f) })
        tabsRow.addView(pillChip("Network", secondary, c.bg) { inspectorTab = 1; refreshInspectorText() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(6f) })
        tabsRow.addView(pillChip("DOM / Eval", c.textPrimary, c.bg) { inspectorTab = 2; inspectLiveDom() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)))
        inspectorContainer.addView(tabsRow)

        val jsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4f), 0, dp(4f))
        }
        etQuickJs = EditText(this).apply {
            hint = "Eval JS (e.g. document.title)"
            setHintTextColor(c.textSecondary)
            setTextColor(c.textPrimary)
            textSize = 12f
            isSingleLine = true
            background = ThemeManager.createDynamicCardDrawable(ColorUtils.setAlphaComponent(accent, 65), c.bg, 10f, 1f, this@ChromiumBrowserActivity)
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        }
        jsRow.addView(etQuickJs, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) })
        jsRow.addView(pillChip("Run JS", accent, c.bg) { runQuickJs() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)))
        inspectorContainer.addView(jsRow)

        val scroll = ScrollView(this)
        tvInspectorOutput = TextView(this).apply {
            textSize = 11.5f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(c.textPrimary)
            setTextIsSelectable(true)
        }
        scroll.addView(tvInspectorOutput)
        inspectorContainer.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(160f)))

        column.addView(inspectorContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
        })

        root.addView(column)
        setContentView(root)
        applyProfileToWebView()
        navigateTo(initialUrl)
    }

    private fun navigateTo(raw: String) {
        val candidate = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw.trim() else "https://${raw.trim()}"
        try {
            val checked = BrowserPolicy.validateUrl(candidate, allowLocalPreview = true).toString()
            val sensitive = BrowserPolicy.sensitiveActionReason(checked)
            if (sensitive != null) {
                PremiumDialog.confirm(
                    context = this,
                    title = "Confirm Sensitive Navigation",
                    message = "$sensitive\n\nTarget: $checked",
                    positiveText = "Open Page",
                    negativeText = "Cancel",
                    isDestructive = true
                ) { confirmed ->
                    if (confirmed) webView.loadUrl(checked)
                }
                return
            }
            etUrl.setText(checked)
            webView.loadUrl(checked)
        } catch (ex: Exception) {
            Toast.makeText(this, ex.message ?: "Blocked/invalid URL", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyProfileToWebView() {
        val prof = engine.sessionStore.getOrCreateProfile(activeProfile)
        tvProfileChip.text = "Profile: ${prof.name}"
        runCatching {
            CookieManager.getInstance().setAcceptCookie(prof.persistCookies)
        }
        webView.settings.javaScriptEnabled = prof.javascriptEnabled
        webView.settings.domStorageEnabled = prof.domStorageEnabled
    }

    private fun pickProfile() {
        val profiles = engine.sessionStore.listProfiles().map { it.name }.ifEmpty { listOf("default", "dev_preview", "research") }
        val view = PremiumOptionList(
            context = this,
            options = profiles.map { name -> PremiumOptionList.Option(name, "Browser profile '$name'", name) },
            selectedId = activeProfile
        ).onSelect { chosen ->
            activeProfile = chosen.id
            applyProfileToWebView()
            Toast.makeText(this, "Switched to profile '$activeProfile'", Toast.LENGTH_SHORT).show()
        }.view
        PremiumDialog.create(this, "Chromium Profiles", customView = view, negativeText = "Close").show()
    }

    private fun openTabSwitcher() {
        val tabs = engine.sessionStore.listTabs()
        val options = tabs.map {
            PremiumOptionList.Option(it.id, it.title.ifBlank { it.url }.take(34), it.url.take(60))
        } + PremiumOptionList.Option("__new__", "+ New Tab (example.com)", "Open fresh Chromium tab")
        val view = PremiumOptionList(this, options, activeTabId).onSelect { opt ->
            if (opt.id == "__new__") {
                val created = engine.sessionStore.openOrUpdateTab(null, "https://example.com", profile = activeProfile)
                activeTabId = created.id
                navigateTo(created.url)
            } else {
                val switched = engine.sessionStore.switchTab(opt.id) ?: return@onSelect
                activeTabId = switched.id
                activeProfile = switched.profile
                applyProfileToWebView()
                navigateTo(switched.url)
            }
        }.view
        PremiumDialog.create(this, "Open Chromium Tabs (${tabs.size})", customView = view, negativeText = "Close").show()
    }

    private fun cycleViewport() {
        activeViewport = when (activeViewport) {
            BrowserViewport.MOBILE -> BrowserViewport.TABLET
            BrowserViewport.TABLET -> BrowserViewport.DESKTOP
            BrowserViewport.DESKTOP -> BrowserViewport.MOBILE
        }
        tvViewportChip.text = "View: ${activeViewport.label.replaceFirstChar { it.uppercase() }}"
        webView.settings.userAgentString = if (activeViewport == BrowserViewport.DESKTOP) {
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        } else {
            UniversalChromiumEngine.MOBILE_CHROME_UA
        }
        webView.reload()
    }

    private fun captureViewportPng() {
        val w = webView.width.coerceAtLeast(375)
        val h = webView.height.coerceAtLeast(640)
        runCatching {
            val dir = File(filesDir, "workspace/.jarvis_browser/screenshots").apply { mkdirs() }
            val out = File(dir, "manual_${System.currentTimeMillis()}.png")
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            webView.draw(canvas)
            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 92, it) }
            bmp.recycle()
            Toast.makeText(this, "Screenshot saved: ${out.name}", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Screenshot failed: ${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun inspectLiveDom() {
        webView.evaluateJavascript(
            "(function(){ return JSON.stringify({title: document.title, links: document.links.length, forms: document.forms.length, buttons: document.querySelectorAll('button').length, overflowPx: Math.max(0, document.documentElement.scrollWidth - window.innerWidth)}); })();"
        ) { res ->
            tvInspectorOutput.text = "DOM Snapshot:\n$res"
        }
    }

    private fun runQuickJs() {
        val js = etQuickJs.text?.toString()?.trim().orEmpty()
        if (js.isBlank()) return
        val sensitive = BrowserPolicy.sensitiveActionReason(etUrl.text.toString(), "js_eval", js)
        if (sensitive != null) {
            PremiumDialog.confirm(this, "Confirm Sensitive Script", sensitive, "Run JS", "Cancel", isDestructive = true) { ok ->
                if (ok) webView.evaluateJavascript(js) { res -> tvInspectorOutput.text = "JS Result:\n$res" }
            }
            return
        }
        webView.evaluateJavascript(js) { res -> tvInspectorOutput.text = "JS Result:\n$res" }
    }

    private fun refreshInspectorText() {
        if (!::tvInspectorOutput.isInitialized) return
        tvInspectorOutput.text = when (inspectorTab) {
            0 -> if (localConsole.isEmpty()) "No console messages captured yet." else localConsole.joinToString("\n") { "[${it.level}] ${it.message}" }
            1 -> if (localNetwork.isEmpty()) "No network events captured yet." else localNetwork.joinToString("\n") { "${if (it.ok) "OK" else "ERR"} ${it.statusCode ?: "-"} ${it.method} ${it.url}" }
            else -> tvInspectorOutput.text
        }
    }

    private fun actionButton(label: String, textColor: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 16f
            gravity = Gravity.CENTER
            minWidth = dp(48f)
            minHeight = dp(48f)
            setTextColor(textColor)
            setOnClickListener { ViewSprings.pop(it, 1f, 0.92f); onClick() }
        }

    private fun pillChip(label: String, textColor: Int, fillColor: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            minWidth = dp(48f)
            minHeight = dp(48f)
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
            setTextColor(textColor)
            typeface = JarvisFonts.body(this@ChromiumBrowserActivity)
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(textColor, 85),
                fillColor,
                14f,
                1f,
                this@ChromiumBrowserActivity
            )
            setOnClickListener { ViewSprings.pop(it, 1f, 0.94f); onClick() }
        }

    override fun onDestroy() {
        if (::webView.isInitialized) {
            runCatching { webView.destroy() }
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "url"
        const val EXTRA_TAB_ID = "tab_id"
        const val EXTRA_PROFILE = "profile"

        fun launch(context: Context, url: String? = null, tabId: String? = null, profile: String? = null) {
            val i = Intent(context, ChromiumBrowserActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                url?.let { putExtra(EXTRA_URL, it) }
                tabId?.let { putExtra(EXTRA_TAB_ID, it) }
                profile?.let { putExtra(EXTRA_PROFILE, it) }
            }
            context.startActivity(i)
        }
    }
}
