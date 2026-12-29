package com.jarvis.assistant.ui.connectors

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.VectorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.gmail.GmailAuthManager
import com.jarvis.assistant.gmail.GmailConnectionStatus
import com.jarvis.assistant.gmail.SkillHubStorage
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.skills.SkillParser
import com.jarvis.assistant.tools.ToolRuntime
import com.jarvis.assistant.tools.github.GitHubDeviceLogin
import com.jarvis.assistant.tools.image.CloudflareFluxStore
import com.jarvis.assistant.tools.mcp.McpCatalog
import com.jarvis.assistant.tools.mcp.McpConfigStore
import com.jarvis.assistant.tools.mcp.McpOAuth
import com.jarvis.assistant.tools.mcp.McpRegistry
import com.jarvis.assistant.tools.mcp.McpRuntime
import com.jarvis.assistant.tools.mcp.McpServerConfig
import com.jarvis.assistant.tools.mcp.McpSignIn
import com.jarvis.assistant.tools.mcp.McpState
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.comm.client.JcieApiClient
import com.jarvis.assistant.comm.compat.CapabilityReporter
import com.jarvis.assistant.comm.whatsapp.TermuxWhatsAppRuntimeManager
import com.jarvis.assistant.comm.whatsapp.WhatsAppRuntimeSnapshot
import com.jarvis.assistant.comm.whatsapp.WhatsAppRuntimeState
import com.jarvis.assistant.ui.Debouncer
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.glass.GlassMode
import com.jarvis.assistant.ui.glass.LiquidGlass
import com.jarvis.assistant.ui.glass.SettingsGlassKit
import com.jarvis.assistant.ui.settings.ApiSkillHubActivity
import com.jarvis.assistant.ui.settings.CloudflareFluxActivity
import com.jarvis.assistant.ui.settings.UiKit
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Every app and skill Jarvis can connect to, in one screen: real logos, search, category filters,
 * live status, per-connector enable/disable toggles, tool-level controls, and quick skill management.
 */
class ConnectorsActivity : AppCompatActivity() {
    private companion object {
        const val PREFS = "connectors"
        const val KEY_SKILLS = "skills_tab"
        const val KEY_GITHUB_CLIENT = "github_client_id"
        const val CHIP_ALL = "All"
        const val CHIP_CONNECTED = "Connected"
        const val CAT_MESSAGING = "Messaging"
        const val CAT_AI = "AI & Models"
        const val CAT_PRODUCTIVITY = "Productivity"
        const val CAT_CLOUD = "Cloud & Storage"
        const val CAT_DEV = "Developer Tools"
        const val CAT_OTHER = "Other"
        const val BUILT_IN_COUNT = 7
    }

    private lateinit var tabs: LinearLayout
    private lateinit var connectorChrome: LinearLayout
    private lateinit var statsText: TextView
    private lateinit var healthPillHost: FrameLayout
    private lateinit var chipRow: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var searchDebouncer: Debouncer
    private lateinit var body: LinearLayout

    private var showingSkills = false
    private var query = ""
    private var selectedCategory = CHIP_ALL
    private var updatingUi = false
    private var jcieStatus: JcieApiClient.StatusSnapshot? = null
    private var jcieError: String? = null
    private var jcieUserId: String? = null
    private var jcieLoadJob: Job? = null

    private val skills: SkillsTab by lazy {
        SkillsTab(this) { skillFile.launch(arrayOf("text/*", "application/octet-stream")) }
    }

    private val skillFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val text = runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                val buffer = CharArray(SkillParser.MAX_BODY + 2_000)
                var size = 0
                while (size < buffer.size) {
                    val read = reader.read(buffer, size, buffer.size - size)
                    if (read < 0) break
                    size += read
                }
                String(buffer, 0, size)
            }
        }.getOrNull()
        if (text.isNullOrBlank()) {
            toast("File could not be read")
        } else {
            val parsed = SkillParser.parse(text)
            skills.editor(
                parsed?.name.orEmpty(),
                parsed?.description.orEmpty(),
                parsed?.body ?: text.take(SkillParser.MAX_BODY)
            )
        }
    }

    private val storage by lazy {
        SkillHubStorage(applicationContext, redactor = ToolRuntime.redactorIfBuilt())
    }

    private val filterChips: List<String> = listOf(
        CHIP_ALL,
        CHIP_CONNECTED,
        CAT_MESSAGING,
        CAT_AI,
        CAT_PRODUCTIVITY,
        CAT_CLOUD,
        CAT_DEV,
        CAT_OTHER
    )

    private fun uiCategoryForApp(app: McpCatalog.App): String = when {
        app.key in setOf("slack", "zoom", "intercom") -> CAT_MESSAGING
        app.key == "box" -> CAT_CLOUD
        app.category == McpCatalog.CAT_AI -> CAT_AI
        app.category == McpCatalog.CAT_CLOUD -> CAT_CLOUD
        app.category == McpCatalog.CAT_DEV -> CAT_DEV
        app.category == McpCatalog.CAT_WORKSPACE || app.category == McpCatalog.CAT_DESIGN -> CAT_PRODUCTIVITY
        else -> CAT_OTHER
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
        }
        ThemeManager.applyDynamicBackground(root)
        LiquidGlass.installBackdrop(root, withBase = true)
        LiquidGlass.glassify(root)

        // Compact liquid-glass header bar
        val bar = UiKit.row(this).apply {
            setPadding(dp(14), dp(12), dp(16), dp(8))
        }
        val backBtn = makePillButton("‹ Back", outlined = true) { finish() }
        bar.addView(backBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)))
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        titleCol.addView(label("Connectors & Skills", 19f, bold = true))
        statsText = label("Checking health…", 11.5f, muted = true)
        titleCol.addView(statsText)
        bar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        healthPillHost = FrameLayout(this)
        bar.addView(healthPillHost, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(bar)

        showingSkills = savedInstanceState?.getBoolean(KEY_SKILLS) ?: false

        // Segmented tabs
        tabs = UiKit.row(this).apply { setPadding(dp(16), dp(4), dp(16), dp(8)) }
        root.addView(tabs)

        // Persistent search + category chips for Connectors tab (never destroyed on background updates)
        connectorChrome = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(6))
        }
        searchInput = UiKit.input(this, "Search connectors or MCP tools…", query).apply {
            typeface = JarvisFonts.regular
            textSize = 14f
            minHeight = dp(48)
            contentDescription = "Search connectors"
        }
        searchDebouncer = Debouncer(searchInput, 200L)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val next = s?.toString().orEmpty().trim()
                searchDebouncer.submit {
                    if (!isDestroyed && query != next) {
                        query = next
                        renderConnectors()
                    }
                }
            }
        })
        connectorChrome.addView(searchInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        })

        chipRow = UiKit.row(this)
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }
        connectorChrome.addView(chipScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(connectorChrome)

        // Main scrollable content
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(28))
        }
        root.addView(
            ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                addView(body)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        setContentView(root)

        lifecycleScope.launch {
            McpState.flow.collect {
                updateStats()
                if (!showingSkills && !updatingUi) renderConnectors()
            }
        }
        lifecycleScope.launch {
            TermuxWhatsAppRuntimeManager.state.collect {
                updateStats()
                if (!showingSkills && !updatingUi) renderConnectors()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_SKILLS, showingSkills)
    }

    /** A chat connect card opens this screen and starts that app's sign-in once. */
    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val key = intent.getStringExtra("connect_app") ?: return
        if (key == "whatsapp_mcp") {
            WhatsAppMcpSheet.show(this, jcieStatus) { refreshJcieStatus() }
            return
        }
        McpCatalog.APPS.firstOrNull { it.key == key }?.let { connect(McpServerConfig(it.key, it.name, it.url)) }
    }

    override fun onResume() {
        super.onResume()
        McpRuntime.start(applicationContext)
        refreshJcieStatus()
        render(force = true)
    }

    private fun refreshJcieStatus() {
        jcieLoadJob?.cancel()
        val currentUser = if (AuthManager.isSignedIn) AuthManager.session.value?.userId else null
        if (currentUser == null) {
            jcieUserId = null
            jcieStatus = null
            jcieError = null
            updateStats()
            if (!showingSkills && !updatingUi) renderConnectors()
            return
        }
        if (jcieUserId != currentUser) {
            jcieUserId = currentUser
            jcieStatus = null
            jcieError = null
        }
        jcieLoadJob = lifecycleScope.launch {
            runCatching { CapabilityReporter.syncIfDue(applicationContext) }
            when (val res = JcieApiClient.fetchStatus()) {
                is JcieApiClient.Result.Ok -> {
                    if (AuthManager.session.value?.userId != currentUser) return@launch
                    jcieStatus = res.data
                    jcieError = null
                    updateStats()
                    if (!showingSkills && !updatingUi) renderConnectors()
                }
                is JcieApiClient.Result.Error -> {
                    if (AuthManager.session.value?.userId != currentUser) return@launch
                    jcieError = res.message
                    updateStats()
                    if (!showingSkills && !updatingUi) renderConnectors()
                }
            }
        }
    }

    private fun renderTabs() {
        tabs.removeAllViews()
        listOf(false to "Connectors", true to "Skills").forEachIndexed { idx, (isSkills, text) ->
            val selected = showingSkills == isSkills
            val btn = makePillButton(text, outlined = !selected) {
                if (showingSkills != isSkills) {
                    showingSkills = isSkills
                    render(force = true)
                }
            }
            tabs.addView(
                btn,
                LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    if (idx == 0) marginEnd = dp(8)
                }
            )
        }
    }

    private fun renderChips() {
        chipRow.removeAllViews()
        val accent = ChatThemeColors.accent(this)
        val muted = ChatThemeColors.textSecondary(this)
        val chipBg = ChatThemeColors.chipBg(this)
        val border = ChatThemeColors.cardBorder(this)
        filterChips.forEach { cat ->
            val active = selectedCategory == cat
            val chip = TextView(this).apply {
                text = cat
                textSize = 12.5f
                typeface = if (active) JarvisFonts.semibold else JarvisFonts.medium
                setTextColor(if (active) ChatThemeColors.onAccent(this@ConnectorsActivity, accent) else muted)
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = ChatThemeColors.cardDrawable(
                    this@ConnectorsActivity,
                    fillColor = if (active) accent else chipBg,
                    strokeColor = if (active) accent else ColorUtils.setAlphaComponent(border, 90),
                    cornerRadiusDp = 22f,
                    strokeWidthDp = 1f
                )
                isClickable = true
                isFocusable = true
                contentDescription = "Filter by $cat"
                LiquidMotion.pressFeel(this)
                setOnClickListener {
                    if (selectedCategory != cat) {
                        selectedCategory = cat
                        renderChips()
                        renderConnectors()
                    }
                }
            }
            chipRow.addView(
                chip,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply {
                    marginEnd = dp(8)
                }
            )
        }
    }

    private fun updateStats() {
        val snap = McpRuntime.state
        val wa = TermuxWhatsAppRuntimeManager.state.value
        val savedMcp = McpConfigStore.get(this).all().filter { it.key != WhatsAppRuntimeSnapshot.MCP_SERVER_KEY }
        val builtInConnected = countBuiltInConnected()
        val mcpConnected = snap.servers.count { it.connected && it.key != WhatsAppRuntimeSnapshot.MCP_SERVER_KEY }
        val totalConnected = builtInConnected + mcpConnected
        val totalCatalog = McpCatalog.APPS.size + BUILT_IN_COUNT
        val available = (totalCatalog - totalConnected).coerceAtLeast(0)
        val hasIssue = wa.state == WhatsAppRuntimeState.RUNTIME_ERROR ||
            wa.state == WhatsAppRuntimeState.SESSION_EXPIRED ||
            snap.servers.any { it.enabled && !it.connected }
        val parts = ArrayList<String>()
        parts.add("$totalConnected connected")
        parts.add("$available available")
        if (snap.toolCount > 0) parts.add("${snap.toolCount} tools live")
        val paused = savedMcp.count { !it.enabled }
        if (paused > 0) parts.add("$paused paused")
        statsText.text = parts.joinToString(" · ")

        if (::healthPillHost.isInitialized) {
            healthPillHost.removeAllViews()
            val (hLabel, hColor) = when {
                hasIssue -> "Attention" to ChatThemeColors.warning(this)
                totalConnected > 0 -> "Healthy" to ChatThemeColors.success(this)
                else -> "Ready" to ChatThemeColors.textMuted(this)
            }
            healthPillHost.addView(statusBadge(hLabel, hColor))
        }
    }

    private fun render(force: Boolean = false) {
        renderTabs()
        updateStats()
        connectorChrome.visibility = if (showingSkills) View.GONE else View.VISIBLE
        if (showingSkills) {
            if (!force && body.tag == KEY_SKILLS) {
                skills.render()
                return
            }
            body.removeAllViews()
            body.tag = KEY_SKILLS
            skills.attach(body)
            return
        }
        body.tag = null
        renderChips()
        renderConnectors()
    }

    private fun matchesQuery(vararg fields: String): Boolean {
        if (query.isEmpty()) return true
        return fields.any { it.contains(query, ignoreCase = true) }
    }

    private fun matchesCategory(category: String, isConnected: Boolean): Boolean = when (selectedCategory) {
        CHIP_ALL -> true
        CHIP_CONNECTED -> isConnected
        else -> category == selectedCategory
    }

    private fun countBuiltInConnected(): Int {
        var count = 0
        if (ToolRuntime.githubTokenStore(applicationContext).isSaved) count++
        if (storage.getGmailStatus() == GmailConnectionStatus.CONNECTED) count++
        val flux = CloudflareFluxStore(applicationContext)
        if (flux.getApiToken().isNotBlank() || flux.proxyUrl.isNotBlank()) count++
        val cs = storage.getCustomSearchConfig()
        if (cs.enabled && cs.isConfigured) count++
        val wh = storage.getWebhookConfig()
        if (wh.enabled && wh.url.isNotBlank()) count++
        if (JarvisApp.instance.preferences.elevenLabsApiKey.isNotBlank()) count++
        if (TermuxWhatsAppRuntimeManager.state.value.state == WhatsAppRuntimeState.CONNECTED) count++
        return count
    }

    private fun renderWhatsAppMcp() {
        val wa = TermuxWhatsAppRuntimeManager.state.value
        val isConnected = wa.state == WhatsAppRuntimeState.CONNECTED
        val badgeColor = when (wa.state) {
            WhatsAppRuntimeState.CONNECTED -> ChatThemeColors.success(this)
            WhatsAppRuntimeState.AWAITING_PAIRING,
            WhatsAppRuntimeState.PAIRING,
            WhatsAppRuntimeState.RECONNECTING,
            WhatsAppRuntimeState.INSTALLING_DEPENDENCIES -> ChatThemeColors.warning(this)
            WhatsAppRuntimeState.STARTING_BRIDGE,
            WhatsAppRuntimeState.STARTING_MCP_SERVER,
            WhatsAppRuntimeState.CHECKING_RUNTIME -> ChatThemeColors.accent(this)
            WhatsAppRuntimeState.SESSION_EXPIRED,
            WhatsAppRuntimeState.RUNTIME_ERROR -> ChatThemeColors.error(this)
            WhatsAppRuntimeState.NOT_INSTALLED,
            WhatsAppRuntimeState.DISCONNECTED -> ChatThemeColors.textMuted(this)
        }
        val subtitle = when (wa.state) {
            WhatsAppRuntimeState.CONNECTED -> {
                val acct = wa.accountJid?.let { " · $it" }.orEmpty()
                "Messaging live · ${wa.discoveredToolCount} MCP tools$acct"
            }
            WhatsAppRuntimeState.AWAITING_PAIRING -> "Open to scan QR code with WhatsApp"
            WhatsAppRuntimeState.NOT_INSTALLED -> "Ready to install via ${wa.terminalBackendName} (cached build)"
            WhatsAppRuntimeState.SESSION_EXPIRED -> "Session expired · Re-pair with WhatsApp QR"
            WhatsAppRuntimeState.RUNTIME_ERROR -> wa.statusDetail.take(80)
            else -> wa.statusDetail.take(80)
        }
        val actionText = when (wa.state) {
            WhatsAppRuntimeState.CONNECTED -> "Manage"
            WhatsAppRuntimeState.AWAITING_PAIRING -> "Pair QR"
            WhatsAppRuntimeState.SESSION_EXPIRED,
            WhatsAppRuntimeState.RUNTIME_ERROR -> "Fix"
            WhatsAppRuntimeState.RECONNECTING -> "Status"
            else -> "Connect"
        }
        renderBuiltInCard(
            logo = R.drawable.ic_conn_whatsapp,
            name = "WhatsApp",
            detail = subtitle,
            badgeLabel = wa.state.label,
            badgeColor = badgeColor,
            connected = isConnected,
            actionText = actionText
        ) {
            WhatsAppMcpSheet.show(this, jcieStatus) { refreshJcieStatus() }
        }
    }

    /** Packs newly added section cards into 2 balanced columns on tablets / landscape (>= 600dp). */
    private fun addCardsResponsive(builders: List<() -> Unit>) {
        if (builders.isEmpty()) return
        val twoCol = resources.configuration.screenWidthDp >= 600
        if (!twoCol) {
            builders.forEach { it() }
            return
        }
        val startIdx = body.childCount
        builders.forEach { it() }
        val views = ArrayList<View>(body.childCount - startIdx)
        while (body.childCount > startIdx) {
            val v = body.getChildAt(startIdx)
            body.removeViewAt(startIdx)
            views.add(v)
        }
        var i = 0
        while (i < views.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val left = views[i]
            row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
                bottomMargin = dp(10)
            })
            if (i + 1 < views.size) {
                val right = views[i + 1]
                row.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(6)
                    bottomMargin = dp(10)
                })
            } else {
                row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(6) })
            }
            body.addView(row)
            i += 2
        }
    }

    private fun renderConnectors() {
        if (showingSkills) return
        updatingUi = true
        try {
            body.removeAllViews()
            val savedAll = McpConfigStore.get(this).all()
            val savedByKey = savedAll.associateBy { it.key }
            val catalogByKey = McpCatalog.APPS.associateBy { it.key }

            // 1) Built-in connectors (ordered cleanly inside requested categories)
            val builtIns = ArrayList<() -> Unit>()
            val waConnected = TermuxWhatsAppRuntimeManager.state.value.state == WhatsAppRuntimeState.CONNECTED
            if (matchesCategory(CAT_MESSAGING, waConnected) &&
                matchesQuery("WhatsApp", "WhatsApp MCP", "Messaging", "Termux", "edouard-claude", CAT_MESSAGING)
            ) {
                builtIns.add { renderWhatsAppMcp() }
            }
            val ghStore = ToolRuntime.githubTokenStore(applicationContext)
            if (matchesCategory(CAT_DEV, ghStore.isSaved) &&
                matchesQuery("GitHub", "Repos, issues, pull requests, Actions", CAT_DEV)
            ) {
                builtIns.add { renderGitHub(ghStore) }
            }
            val gmailStatus = storage.getGmailStatus()
            val gmailConnected = gmailStatus == GmailConnectionStatus.CONNECTED
            if (matchesCategory(CAT_PRODUCTIVITY, gmailConnected) &&
                matchesQuery("Gmail", "Email, drafts, weekly report", CAT_PRODUCTIVITY)
            ) {
                builtIns.add { renderGmail(gmailStatus, gmailConnected) }
            }
            val fluxStore = CloudflareFluxStore(applicationContext)
            val fluxConnected = fluxStore.getApiToken().isNotBlank() || fluxStore.proxyUrl.isNotBlank()
            if (matchesCategory(CAT_AI, fluxConnected) &&
                matchesQuery("Cloudflare FLUX", "Image generation", CAT_AI)
            ) {
                builtIns.add { renderCloudflareFlux(fluxStore, fluxConnected) }
            }
            val searchCfg = storage.getCustomSearchConfig()
            val searchConnected = searchCfg.enabled && searchCfg.isConfigured
            if (matchesCategory(CAT_AI, searchConnected) &&
                matchesQuery("Google Search", "Custom Search API", CAT_AI)
            ) {
                builtIns.add { renderGoogleSearch(searchConnected) }
            }
            val elevenConnected = JarvisApp.instance.preferences.elevenLabsApiKey.isNotBlank()
            if (matchesCategory(CAT_AI, elevenConnected) &&
                matchesQuery("ElevenLabs", "Premium voices", CAT_AI)
            ) {
                builtIns.add { renderElevenLabs(elevenConnected) }
            }
            val webhookCfg = storage.getWebhookConfig()
            val webhookConnected = webhookCfg.enabled && webhookCfg.url.isNotBlank()
            if (matchesCategory(CAT_OTHER, webhookConnected) &&
                matchesQuery("Webhook", "Automation webhook", CAT_OTHER)
            ) {
                builtIns.add { renderWebhook(webhookConnected) }
            }

            if (builtIns.isNotEmpty()) {
                heading("Built-in Connectors (${builtIns.size})")
                addCardsResponsive(builtIns)
            }

            // 2) Configured custom MCP servers (exclude whatsapp_mcp — managed by built-in WhatsApp card above)
            val customList = savedAll
                .filter { it.key != WhatsAppRuntimeSnapshot.MCP_SERVER_KEY }
                .filter { catalogByKey[it.key]?.url != it.url }
                .filter { selectedCategory == CHIP_ALL || selectedCategory == CHIP_CONNECTED || selectedCategory == CAT_DEV }
                .filter { matchesQuery(it.label, it.url, it.key, "custom mcp") }

            if (customList.isNotEmpty()) {
                heading("Custom MCP Servers (${customList.size})")
                addCardsResponsive(customList.map { cfg ->
                    { renderMcpCard(R.drawable.ic_brand_mcp, cfg, isCustom = true, category = "Custom MCP", site = cfg.url) }
                })
            }

            // 3) Connected catalog MCP apps pinned near top
            val connectedCatalog = McpCatalog.APPS.filter { app ->
                val cfg = savedByKey[app.key]?.takeIf { it.url == app.url } ?: return@filter false
                matchesCategory(uiCategoryForApp(app), isConnected = true) &&
                    matchesQuery(app.name, app.about, app.url, uiCategoryForApp(app), cfg.label)
            }
            if (connectedCatalog.isNotEmpty()) {
                heading("Connected MCP Apps (${connectedCatalog.size})")
                addCardsResponsive(connectedCatalog.map { app ->
                    val cfg = savedByKey[app.key]!!
                    { renderMcpCard(app.logo, cfg, isCustom = false, category = uiCategoryForApp(app), site = app.url) }
                })
            }

            // 4) Available catalog MCP apps grouped cleanly into the 6 requested categories
            val availableCatalog = if (selectedCategory == CHIP_CONNECTED) emptyList() else {
                McpCatalog.APPS.filter { app ->
                    val isSaved = savedByKey[app.key]?.url == app.url
                    !isSaved &&
                        matchesCategory(uiCategoryForApp(app), isConnected = false) &&
                        matchesQuery(app.name, app.about, app.url, uiCategoryForApp(app))
                }
            }

            if (availableCatalog.isNotEmpty()) {
                val categoryOrder = listOf(CAT_MESSAGING, CAT_AI, CAT_PRODUCTIVITY, CAT_CLOUD, CAT_DEV, CAT_OTHER)
                if (selectedCategory == CHIP_ALL && query.isEmpty()) {
                    val grouped = availableCatalog.groupBy { uiCategoryForApp(it) }
                    categoryOrder.forEach { cat ->
                        val apps = grouped[cat].orEmpty()
                        if (apps.isNotEmpty()) {
                            heading("$cat (${apps.size})")
                            addCardsResponsive(apps.map { app -> { renderAvailableApp(app) } })
                        }
                    }
                } else {
                    heading("Available (${availableCatalog.size})")
                    addCardsResponsive(availableCatalog.map { app -> { renderAvailableApp(app) } })
                }
            }

            if (builtIns.isEmpty() && customList.isEmpty() && connectedCatalog.isEmpty() && availableCatalog.isEmpty()) {
                val emptyCard = themedCard()
                emptyCard.addView(label(if (selectedCategory == CHIP_CONNECTED) "No connectors connected here yet" else "No matching connectors", 15f, bold = true))
                emptyCard.addView(label("Try another category, clear search, or add any remote MCP server URL below.", 12.5f, muted = true))
                body.addView(emptyCard)
            }

            // 5) Universal custom connector CTA + live MCP registry search
            heading("Universal Connector")
            val registryBtn = makePillButton("Search MCP Registry (All Apps)", outlined = true) { searchRegistryDialog() }
            body.addView(registryBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                bottomMargin = dp(8)
            })
            val addBtn = makePillButton("+ Add any MCP server (URL)", outlined = false) { addServerDialog() }
            body.addView(addBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                bottomMargin = dp(8)
            })
            val termuxGuideBtn = makePillButton("Termux Setup Guide (Local MCPs) ↗", outlined = true) {
                val guide = ScrollView(this).apply {
                    addView(TermuxSetupGuide.buildGuideView(this@ConnectorsActivity, TermuxSetupGuide.Mode.GENERIC_MCP))
                }
                MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                    .setTitle("Termux Setup for Local MCPs")
                    .setView(guide)
                    .setPositiveButton("Close", null)
                    .show()
            }
            body.addView(termuxGuideBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                bottomMargin = dp(8)
            })
            val localHint = label("Supports remote HTTPS MCP servers (OAuth or Bearer) and local Termux/dev endpoints on 127.0.0.1.", 11.5f, muted = true)
            body.addView(localHint)
        } finally {
            updatingUi = false
        }
    }

    // ---- Shared card & theming primitives -----------------------------------------------------------------------

    private fun themedCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        tag = SettingsGlassKit.CARD_TAG
        background = GlassMode.plainCardBackground(this@ConnectorsActivity, dp(20).toFloat())
        val p = dp(14)
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(10) }
    }

    private fun heading(title: String) {
        body.addView(
            TextView(this).apply {
                text = title.uppercase()
                textSize = 11f
                letterSpacing = 0.08f
                typeface = JarvisFonts.bold
                setTextColor(ChatThemeColors.textMuted(this@ConnectorsActivity))
                setPadding(dp(4), dp(14), 0, dp(6))
            }
        )
    }

    private fun label(text: String, sizeSp: Float, muted: Boolean = false, bold: Boolean = false, mono: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sizeSp
            typeface = when {
                mono -> JarvisFonts.mono
                bold -> JarvisFonts.semibold
                else -> JarvisFonts.regular
            }
            setTextColor(if (muted) ChatThemeColors.textMuted(this@ConnectorsActivity) else ChatThemeColors.textPrimary(this@ConnectorsActivity))
        }

    private fun makePillButton(text: String, outlined: Boolean, onClick: () -> Unit): TextView {
        val accent = ChatThemeColors.accent(this)
        val primary = ChatThemeColors.textPrimary(this)
        val border = ChatThemeColors.cardBorder(this)
        return TextView(this).apply {
            this.text = text
            textSize = 13f
            typeface = JarvisFonts.semibold
            gravity = Gravity.CENTER
            minHeight = dp(48)
            minWidth = dp(48)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setTextColor(if (outlined) primary else ChatThemeColors.onAccent(this@ConnectorsActivity, accent))
            background = ChatThemeColors.cardDrawable(
                this@ConnectorsActivity,
                fillColor = if (outlined) ColorUtils.setAlphaComponent(primary, 14) else accent,
                strokeColor = if (outlined) ColorUtils.setAlphaComponent(border, 130) else accent,
                cornerRadiusDp = 16f,
                strokeWidthDp = 1f
            )
            isClickable = true
            isFocusable = true
            LiquidMotion.pressFeel(this)
            setOnClickListener { onClick() }
        }
    }

    private fun makeDangerButton(text: String, onClick: () -> Unit): TextView {
        val err = ChatThemeColors.error(this)
        return TextView(this).apply {
            this.text = text
            textSize = 13f
            typeface = JarvisFonts.semibold
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setTextColor(err)
            background = ChatThemeColors.cardDrawable(
                this@ConnectorsActivity,
                fillColor = ColorUtils.setAlphaComponent(err, 20),
                strokeColor = ColorUtils.setAlphaComponent(err, 110),
                cornerRadiusDp = 16f,
                strokeWidthDp = 1f
            )
            isClickable = true
            isFocusable = true
            LiquidMotion.pressFeel(this)
            setOnClickListener { onClick() }
        }
    }

    private fun statusBadge(text: String, color: Int): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = ChatThemeColors.cardDrawable(
                this@ConnectorsActivity,
                fillColor = ColorUtils.setAlphaComponent(color, 26),
                strokeColor = ColorUtils.setAlphaComponent(color, 90),
                cornerRadiusDp = 10f,
                strokeWidthDp = 1f
            )
            addView(View(this@ConnectorsActivity).apply {
                background = ChatThemeColors.circleDrawable(this@ConnectorsActivity, color)
            }, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(5) })
            addView(TextView(this@ConnectorsActivity).apply {
                this.text = text
                textSize = 10.5f
                typeface = JarvisFonts.semibold
                setTextColor(ChatThemeColors.readableInkOverTint(this@ConnectorsActivity, color, 0.14f))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
    }

    private fun styleSwitch(switch: SwitchCompat) {
        val accent = ChatThemeColors.accent(this)
        val muted = ChatThemeColors.textMuted(this)
        val subtle = ChatThemeColors.sheetSubtleFillColor(this)
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        switch.trackTintList = ColorStateList(
            states,
            intArrayOf(
                ColorUtils.setAlphaComponent(accent, 130),
                ColorUtils.blendARGB(subtle, muted, 0.35f)
            )
        )
        switch.thumbTintList = ColorStateList(
            states,
            intArrayOf(accent, ChatThemeColors.textSecondary(this))
        )
        switch.minHeight = dp(48)
        switch.minWidth = dp(48)
    }

    private val logos = HashMap<String, Bitmap>()

    private fun logoDomainFor(url: String): String? {
        val host = Uri.parse(url).host?.lowercase() ?: return null
        if (host == "127.0.0.1" || host == "localhost" || host == "10.0.2.2") return null
        return when (host) {
            "drivemcp.googleapis.com" -> "drive.google.com"
            "calendarmcp.googleapis.com" -> "calendar.google.com"
            else -> host.replace(Regex("^(mcp|api|setup|drivemcp|calendarmcp)\\.(?=.+\\.)"), "")
        }
    }

    private fun applyLoadedLogoTile(frame: FrameLayout, img: ImageView, bitmap: Bitmap) {
        val isLight = ChatThemeColors.isLight(this)
        val accent = ChatThemeColors.accent(this)
        val liftFill = if (isLight) {
            ChatThemeColors.sheetCardFillColor(this)
        } else {
            ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(this), 232)
        }
        frame.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(liftFill)
            setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(accent, if (isLight) 42 else 58))
        }
        img.setImageBitmap(bitmap)
    }

    /** Loads the app's own site icon for apps without a bundled logo. Only the domain is sent to the icon service. */
    private fun loadLogo(frame: FrameLayout, view: ImageView, url: String) {
        val domain = logoDomainFor(url) ?: return
        view.tag = domain
        logos[domain]?.let {
            applyLoadedLogoTile(frame, view, it)
            return
        }
        lifecycleScope.launch {
            val bytes = try {
                ProviderRuntime.transport().execute(
                    HttpRequestSpec("GET", "https://www.google.com/s2/favicons?sz=128&domain=$domain")
                ).takeIf { it.isSuccessful }?.bodyBytes
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // Offline: keep the generic bundled icon.
            } ?: return@launch
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@launch
            logos[domain] = bitmap
            if (!isDestroyed && view.tag == domain) {
                applyLoadedLogoTile(frame, view, bitmap)
            }
        }
    }

    private fun logoTile(@DrawableRes logo: Int, sizeDp: Int = 40, site: String? = null): FrameLayout {
        if (logo == R.drawable.ic_conn_whatsapp) {
            return WhatsAppBrandIcon.createTile(this, sizeDp)
        }
        val isVector = runCatching { ContextCompat.getDrawable(this, logo) is VectorDrawable }.getOrDefault(false)
        val isLight = ChatThemeColors.isLight(this)
        val accent = ChatThemeColors.accent(this)
        val tileFill = when {
            isVector -> ChatThemeColors.sheetSubtleFillColor(this)
            isLight -> ChatThemeColors.sheetCardFillColor(this)
            // Existing full-color PNG marks can contain dark ink; lift the tile dynamically from the theme's light text token.
            else -> ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(this), 232)
        }
        val tileStroke = ColorUtils.setAlphaComponent(accent, if (isLight) 42 else 58)
        val frame = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(tileFill)
                setStroke(dp(1).coerceAtLeast(1), tileStroke)
            }
            val pad = dp(7)
            setPadding(pad, pad, pad, pad)
        }
        val image = ImageView(this).apply {
            setImageResource(logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        frame.addView(
            image,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        if (logo == R.drawable.ic_brand_mcp && site != null) {
            loadLogo(frame, image, site)
        }
        frame.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        return frame
    }

    private fun renderAvailableApp(app: McpCatalog.App) {
        val card = themedCard()
        val row = UiKit.row(this).apply { minimumHeight = dp(56) }
        row.addView(logoTile(app.logo, site = app.url))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(app.name, 15.5f, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(label(app.about, 12f, muted = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(12)
            marginEnd = dp(8)
        })
        val connectBtn = makePillButton("Connect", outlined = true) {
            connect(McpServerConfig(app.key, app.name, app.url))
        }
        row.addView(connectBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)))
        card.addView(row)
        body.addView(card)
    }

    private fun renderBuiltInCard(
        @DrawableRes logo: Int,
        name: String,
        detail: String,
        badgeLabel: String?,
        badgeColor: Int,
        connected: Boolean,
        actionText: String = if (connected) "Manage" else "Connect",
        onClick: () -> Unit
    ) {
        val card = themedCard()
        card.isClickable = true
        card.isFocusable = true
        LiquidMotion.pressFeel(card)
        card.setOnClickListener { onClick() }

        val row = UiKit.row(this).apply { minimumHeight = dp(56) }
        row.addView(logoTile(logo))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(name, 15.5f, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(label(detail, 12f, muted = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (!badgeLabel.isNullOrBlank()) {
            col.addView(statusBadge(badgeLabel, badgeColor), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
            })
        }
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(12)
            marginEnd = dp(8)
        })
        val btn = makePillButton(actionText, outlined = connected) { onClick() }
        row.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)))
        card.addView(row)
        body.addView(card)
    }

    private fun renderMcpCard(
        @DrawableRes logo: Int,
        config: McpServerConfig,
        isCustom: Boolean,
        category: String,
        site: String? = null
    ) {
        val status = McpRuntime.state.servers.firstOrNull { it.key == config.key }
        val discovered = McpRuntime.state.toolsByServer[config.key].orEmpty()
        val (badgeText, badgeColor, subText) = mcpStatusPresentation(config, status, discovered.size)

        val card = themedCard()
        card.isClickable = true
        card.isFocusable = true
        LiquidMotion.pressFeel(card)
        card.setOnClickListener { openMcpManageSheet(logo, config, isCustom, category) }

        val topRow = UiKit.row(this).apply { minimumHeight = dp(56) }
        topRow.addView(logoTile(logo, site = site ?: config.url))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(config.label, 15.5f, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(label(subText, 12f, muted = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        topRow.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(12)
            marginEnd = dp(6)
        })

        val toggle = SwitchCompat(this).apply {
            isChecked = config.enabled
            contentDescription = "Enable or pause ${config.label}"
            styleSwitch(this)
            setOnCheckedChangeListener { _, on ->
                McpConfigStore.get(applicationContext).setEnabled(config.key, on)
                lifecycleScope.launch {
                    val result = McpRuntime.refreshServer(applicationContext, config.key)
                    if (!isDestroyed) {
                        val msg = if (!on) "${config.label} paused (login saved)"
                        else if (result.connected) "${config.label} live · ${result.toolCount} tools"
                        else "${config.label}: ${result.error ?: "Could not connect"}"
                        toast(msg)
                        renderConnectors()
                    }
                }
            }
        }
        topRow.addView(toggle)
        card.addView(topRow)

        val bottomRow = UiKit.row(this).apply {
            setPadding(0, dp(8), 0, 0)
        }
        bottomRow.addView(statusBadge(badgeText, badgeColor))
        bottomRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val manageBtn = makePillButton("Manage", outlined = true) {
            openMcpManageSheet(logo, config, isCustom, category)
        }
        bottomRow.addView(manageBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        card.addView(bottomRow)
        body.addView(card)
    }

    private fun mcpStatusPresentation(
        config: McpServerConfig,
        status: McpRuntime.ServerStatus?,
        discoveredTotal: Int
    ): Triple<String, Int, String> {
        val okColor = ChatThemeColors.success(this)
        val warnColor = ChatThemeColors.warning(this)
        val errColor = ChatThemeColors.error(this)
        val mutedColor = ChatThemeColors.textMuted(this)
        if (!config.enabled) {
            return Triple("Paused", mutedColor, "Login saved · switch ON to resume")
        }
        if (status == null) {
            return Triple("Connecting…", warnColor, config.url)
        }
        if (status.connected) {
            val toolSummary = if (discoveredTotal > status.toolCount && discoveredTotal > 0) {
                "${status.toolCount}/$discoveredTotal tools"
            } else {
                "${status.toolCount} tools"
            }
            val ms = status.latencyMs?.let { " · ${it}ms" }.orEmpty()
            return Triple("LIVE · $toolSummary", okColor, "${config.url}$ms")
        }
        val err = status.error.orEmpty()
        val needsAuth = err.contains("401") || err.contains("403") || err.contains("auth", ignoreCase = true) || err.contains("login", ignoreCase = true)
        return if (needsAuth) {
            Triple("Needs login", warnColor, err.ifBlank { "Sign in again to restore access" })
        } else {
            Triple("Error", errColor, err.ifBlank { "Could not reach server" })
        }
    }

    // ---- Built-in connectors ------------------------------------------------------------------------------------

    private fun renderGitHub(store: ToolRuntime.GitHubTokenStore) {
        renderBuiltInCard(
            logo = R.drawable.ic_brand_github,
            name = "GitHub",
            detail = if (store.isSaved) "Token ${store.masked()} · repos, PRs & Actions" else "Repos, issues, pull requests & Actions",
            badgeLabel = if (store.isSaved) "Connected" else null,
            badgeColor = ChatThemeColors.success(this),
            connected = store.isSaved
        ) {
            when {
                store.isSaved -> openGitHubManageSheet(store)
                githubClientId().isBlank() -> githubSetupDialog(store)
                else -> githubLogin(store, githubClientId())
            }
        }
    }

    private fun openGitHubManageSheet(store: ToolRuntime.GitHubTokenStore) {
        val sheet = BottomSheetDialog(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
        val root = sheetRoot()
        sheet.setContentView(root)
        ChatThemeColors.applyBottomSheetSurface(sheet, root)

        addSheetGrabber(root)
        addSheetHeader(root, R.drawable.ic_brand_github, "GitHub", "Saved token: ${store.masked()}")
        root.addView(statusBadge("Connected", ChatThemeColors.success(this)), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        })
        root.addView(makePillButton("Re-authenticate (Browser / Device Flow)", outlined = true) {
            sheet.dismiss()
            if (githubClientId().isBlank()) githubSetupDialog(store) else githubLogin(store, githubClientId())
        }, fullWidthGap(8))
        root.addView(makePillButton("Update Personal Access Token", outlined = true) {
            sheet.dismiss()
            githubTokenDialog(store)
        }, fullWidthGap(8))
        root.addView(makeDangerButton("Disconnect GitHub") {
            confirmDisconnect("GitHub", "Remove your saved GitHub token from encrypted storage?") {
                store.remove()
                sheet.dismiss()
                toast("GitHub disconnected")
                renderConnectors()
            }
        }, fullWidthGap(4))
        sheet.show()
    }

    private fun githubClientId(): String =
        getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_GITHUB_CLIENT, null)?.takeIf { it.isNotBlank() }
            ?: BuildConfig.GITHUB_OAUTH_CLIENT_ID

    private fun githubLogin(store: ToolRuntime.GitHubTokenStore, clientId: String) {
        val login = GitHubDeviceLogin(ProviderRuntime.transport(), clientId)
        lifecycleScope.launch {
            var dialog: androidx.appcompat.app.AlertDialog? = null
            try {
                val code = login.requestCode()
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("GitHub code", code.userCode))
                val waiting = coroutineContext[Job]
                dialog = MaterialAlertDialogBuilder(this@ConnectorsActivity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                    .setTitle(code.userCode)
                    .setMessage("Code copied. Paste it on GitHub, approve access, then come back here.")
                    .setPositiveButton("Open GitHub", null)
                    .setNegativeButton("Cancel") { _, _ -> waiting?.cancel() }
                    .setCancelable(false)
                    .show()
                dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
                    .setOnClickListener { open(code.verificationUri) }
                open(code.verificationUri)
                val token = login.awaitToken(code)
                toast(if (store.save(token)) "GitHub connected" else "Secure storage is unavailable on this device")
                renderConnectors()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message ?: "GitHub login failed")
                if (dialog == null) getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_GITHUB_CLIENT).apply()
            } finally {
                dialog?.dismiss()
            }
        }
    }

    private fun githubSetupDialog(store: ToolRuntime.GitHubTokenStore) {
        val hint = UiKit.text(
            this,
            "One-time setup: create a GitHub OAuth app, enable Device Flow, and paste its public Client ID below.",
            13f,
            muted = true
        )
        val create = makePillButton("Create OAuth app on GitHub", outlined = true) {
            open("https://github.com/settings/applications/new")
        }
        val client = UiKit.input(this, "Client ID")
        val dialog = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("GitHub login setup")
            .setView(UiKit.form(this, hint, UiKit.gap(this, 8), create, UiKit.gap(this, 8), client))
            .setPositiveButton("Connect", null)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Use token") { _, _ -> githubTokenDialog(store) }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val id = client.text.toString().trim()
                if (id.length < 10) {
                    client.error = "Enter a valid Client ID"
                    return@setOnClickListener
                }
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_GITHUB_CLIENT, id).apply()
                dialog.dismiss()
                githubLogin(store, id)
            }
        }
        dialog.show()
    }

    private fun githubTokenDialog(store: ToolRuntime.GitHubTokenStore) {
        val token = maskedSecretInput("GitHub Personal Access Token")
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("GitHub token")
            .setView(UiKit.form(this, token))
            .setPositiveButton("Save") { _, _ ->
                val value = token.text.toString().trim()
                toast(if (value.length >= 20 && store.save(value)) "GitHub token updated" else "Invalid token (at least 20 characters)")
                renderConnectors()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun renderGmail(status: GmailConnectionStatus, connected: Boolean) {
        val detail = when (status) {
            GmailConnectionStatus.CONNECTED -> storage.getConnectedGmailEmail().ifBlank { "Connected" }
            GmailConnectionStatus.REAUTH_REQUIRED -> "Sign in again to resume"
            else -> "Read email, drafts & weekly report"
        }
        val (badge, color) = when (status) {
            GmailConnectionStatus.CONNECTED -> "Connected" to ChatThemeColors.success(this)
            GmailConnectionStatus.REAUTH_REQUIRED -> "Needs login" to ChatThemeColors.warning(this)
            else -> null to ChatThemeColors.textMuted(this)
        }
        renderBuiltInCard(R.drawable.ic_brand_gmail, "Gmail", detail, badge, color, connected) {
            if (!connected) openHub(ApiSkillHubActivity.SECTION_GMAIL, connectNow = true)
            else openGmailManageSheet(detail)
        }
    }

    private fun openGmailManageSheet(email: String) {
        val sheet = BottomSheetDialog(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
        val root = sheetRoot()
        sheet.setContentView(root)
        ChatThemeColors.applyBottomSheetSurface(sheet, root)

        addSheetGrabber(root)
        addSheetHeader(root, R.drawable.ic_brand_gmail, "Gmail", email)
        root.addView(statusBadge("Connected", ChatThemeColors.success(this)), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        })
        root.addView(makePillButton("Gmail Settings", outlined = true) {
            sheet.dismiss()
            openHub(ApiSkillHubActivity.SECTION_GMAIL)
        }, fullWidthGap(8))
        root.addView(makeDangerButton("Disconnect Gmail") {
            confirmDisconnect("Gmail", "Disconnect and revoke access for $email?") {
                lifecycleScope.launch {
                    GmailAuthManager(applicationContext, storage = storage).disconnectAndRevoke()
                    sheet.dismiss()
                    toast("Gmail disconnected")
                    renderConnectors()
                }
            }
        }, fullWidthGap(4))
        sheet.show()
    }

    private fun renderCloudflareFlux(store: CloudflareFluxStore, connected: Boolean) {
        val detail = if (connected) "Image generation ready · ${store.maskedToken()}" else "Generate images with Cloudflare FLUX"
        renderBuiltInCard(
            R.drawable.ic_brand_cloudflare,
            "Cloudflare FLUX",
            detail,
            if (connected) "Ready" else null,
            ChatThemeColors.success(this),
            connected
        ) {
            if (!connected) startActivity(Intent(this, CloudflareFluxActivity::class.java))
            else openFluxManageSheet(store)
        }
    }

    private fun openFluxManageSheet(store: CloudflareFluxStore) {
        val sheet = BottomSheetDialog(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
        val root = sheetRoot()
        sheet.setContentView(root)
        ChatThemeColors.applyBottomSheetSurface(sheet, root)

        addSheetGrabber(root)
        addSheetHeader(root, R.drawable.ic_brand_cloudflare, "Cloudflare FLUX", "Token: ${store.maskedToken()}")
        root.addView(statusBadge("Ready", ChatThemeColors.success(this)), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        })
        root.addView(makePillButton("Configure FLUX & Proxy", outlined = true) {
            sheet.dismiss()
            startActivity(Intent(this, CloudflareFluxActivity::class.java))
        }, fullWidthGap(8))
        root.addView(makeDangerButton("Clear Credentials & Disconnect") {
            confirmDisconnect("Cloudflare FLUX", "Clear your saved Cloudflare Account ID, API token, and proxy URL?") {
                store.clearCredentials()
                store.proxyUrl = ""
                sheet.dismiss()
                toast("Cloudflare FLUX cleared")
                renderConnectors()
            }
        }, fullWidthGap(4))
        sheet.show()
    }

    private fun renderGoogleSearch(connected: Boolean) {
        renderBuiltInCard(
            R.drawable.ic_brand_google,
            "Google Search",
            if (connected) "Custom Search API active" else "Connect your Custom Search API",
            if (connected) "Active" else null,
            ChatThemeColors.success(this),
            connected,
            actionText = if (connected) "Configure" else "Connect"
        ) { openHub(ApiSkillHubActivity.SECTION_APIS) }
    }

    private fun renderWebhook(connected: Boolean) {
        renderBuiltInCard(
            R.drawable.ic_brand_webhooks,
            "Webhook",
            if (connected) "Automation webhook active" else "Connect an automation webhook",
            if (connected) "Active" else null,
            ChatThemeColors.success(this),
            connected,
            actionText = if (connected) "Configure" else "Connect"
        ) { openHub(ApiSkillHubActivity.SECTION_APIS) }
    }

    private fun renderElevenLabs(connected: Boolean) {
        renderBuiltInCard(
            R.drawable.ic_brand_elevenlabs,
            "ElevenLabs",
            if (connected) "Voice API key saved" else "Premium natural voices",
            if (connected) "Active" else null,
            ChatThemeColors.success(this),
            connected,
            actionText = if (connected) "Configure" else "Connect"
        ) { openHub(ApiSkillHubActivity.SECTION_APIS) }
    }

    private fun openHub(section: String, connectNow: Boolean = false) {
        startActivity(
            Intent(this, ApiSkillHubActivity::class.java)
                .putExtra(ApiSkillHubActivity.EXTRA_SECTION, section)
                .putExtra(ApiSkillHubActivity.EXTRA_CONNECT, connectNow)
        )
    }

    // ---- MCP Manage Bottom Sheet --------------------------------------------------------------------------------

    private fun openMcpManageSheet(@DrawableRes logo: Int, initialConfig: McpServerConfig, isCustom: Boolean, category: String) {
        val sheet = BottomSheetDialog(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val root = sheetRoot()
        scroll.addView(root)
        sheet.setContentView(scroll)
        ChatThemeColors.applyBottomSheetSurface(sheet, scroll)

        val liveStatusText = label("", 12.5f, muted = true)
        val toolsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val toolsHeader = makePillButton("Inspect & Control Tools", outlined = true) {}
        var toolsExpanded = false

        fun currentConfig(): McpServerConfig = McpConfigStore.get(applicationContext).find(initialConfig.key) ?: initialConfig

        fun renderToolsList() {
            toolsContainer.removeAllViews()
            if (!toolsExpanded) {
                toolsContainer.visibility = View.GONE
                return
            }
            toolsContainer.visibility = View.VISIBLE
            val cfg = currentConfig()
            val discovered = McpRuntime.state.toolsByServer[cfg.key].orEmpty()
            toolsHeader.text = "Hide Tools (${discovered.size})"
            if (discovered.isEmpty()) {
                toolsContainer.addView(
                    label(
                        if (!cfg.enabled) "Server is paused. Resume it to inspect tools."
                        else "No discovered tools yet. Tap Refresh Tools or Test Connection.",
                        12f, muted = true
                    ).apply { setPadding(dp(4), dp(8), dp(4), dp(8)) }
                )
                return
            }
            discovered.forEach { tool ->
                val enabled = tool.name !in cfg.disabledTools
                val item = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(8), dp(10), dp(8))
                    background = ChatThemeColors.cardDrawable(
                        this@ConnectorsActivity,
                        fillColor = ChatThemeColors.sheetCardFillColor(this@ConnectorsActivity),
                        strokeColor = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(this@ConnectorsActivity), 80),
                        cornerRadiusDp = 14f,
                        strokeWidthDp = 1f
                    )
                }
                val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                textCol.addView(label(tool.name, 12.5f, bold = true, mono = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                if (tool.description.isNotBlank()) {
                    textCol.addView(label(tool.description, 11.5f, muted = true).apply {
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                item.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                })
                val sw = SwitchCompat(this).apply {
                    isChecked = enabled
                    contentDescription = "Toggle tool ${tool.name}"
                    styleSwitch(this)
                    setOnCheckedChangeListener { _, on ->
                        McpConfigStore.get(applicationContext).setToolEnabled(cfg.key, tool.name, on)
                        lifecycleScope.launch {
                            McpRuntime.applyLocalToolFilter(applicationContext, cfg.key)
                            if (!isDestroyed) {
                                val updated = McpRuntime.state.servers.firstOrNull { it.key == cfg.key }
                                liveStatusText.text = if (updated != null && updated.connected) {
                                    "Live · ${updated.toolCount}/${discovered.size} tools enabled"
                                } else {
                                    "Saved tool filter"
                                }
                            }
                        }
                    }
                }
                item.addView(sw)
                toolsContainer.addView(item, fullWidthGap(6))
            }
        }

        val cfgNow = currentConfig()
        val statusNow = McpRuntime.state.servers.firstOrNull { it.key == cfgNow.key }
        val discoveredNow = McpRuntime.state.toolsByServer[cfgNow.key].orEmpty()
        val (badgeLabel, badgeColor, detailLine) = mcpStatusPresentation(cfgNow, statusNow, discoveredNow.size)

        addSheetGrabber(root)
        addSheetHeader(root, logo, cfgNow.label, cfgNow.url, monoSub = true, site = cfgNow.url)

        val metaRow = UiKit.row(this).apply { setPadding(0, 0, 0, dp(10)) }
        metaRow.addView(statusBadge(badgeLabel, badgeColor))
        metaRow.addView(label("  ·  $category", 11.5f, muted = true))
        root.addView(metaRow)

        liveStatusText.text = detailLine
        liveStatusText.setPadding(dp(2), 0, dp(2), dp(12))
        root.addView(liveStatusText)

        // Enable / Pause switch inside manage sheet too
        val pauseRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(6), dp(10), dp(6))
            background = ChatThemeColors.cardDrawable(
                this@ConnectorsActivity,
                fillColor = ChatThemeColors.sheetCardFillColor(this@ConnectorsActivity),
                strokeColor = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(this@ConnectorsActivity), 90),
                cornerRadiusDp = 16f
            )
        }
        pauseRow.addView(label("Server enabled", 14f, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        pauseRow.addView(SwitchCompat(this).apply {
            isChecked = cfgNow.enabled
            styleSwitch(this)
            setOnCheckedChangeListener { _, on ->
                McpConfigStore.get(applicationContext).setEnabled(cfgNow.key, on)
                liveStatusText.text = if (on) "Reconnecting…" else "Paused (login kept saved)"
                lifecycleScope.launch {
                    val res = McpRuntime.refreshServer(applicationContext, cfgNow.key)
                    if (!isDestroyed) {
                        liveStatusText.text = when {
                            !on -> "Paused (login saved)"
                            res.connected -> "Live · ${res.latencyMs ?: 0} ms · ${res.toolCount} tools active"
                            else -> res.error ?: "Failed to connect"
                        }
                        renderToolsList()
                        renderConnectors()
                    }
                }
            }
        })
        root.addView(pauseRow, fullWidthGap(10))

        // Ping + Refresh row
        val actionRow = UiKit.row(this)
        val pingBtn = makePillButton("Test / Ping", outlined = false) {}
        val refreshBtn = makePillButton("Refresh Tools", outlined = true) {}
        pingBtn.setOnClickListener {
            liveStatusText.text = "Testing connection…"
            pingBtn.isEnabled = false
            lifecycleScope.launch {
                val res = McpRuntime.pingServer(applicationContext, cfgNow.key)
                if (!isDestroyed) {
                    pingBtn.isEnabled = true
                    res.onSuccess { msg -> liveStatusText.text = msg }
                        .onFailure { err -> liveStatusText.text = "Ping failed: ${err.message ?: "Unreachable"}" }
                    renderToolsList()
                    renderConnectors()
                }
            }
        }
        refreshBtn.setOnClickListener {
            liveStatusText.text = "Refreshing tools…"
            refreshBtn.isEnabled = false
            lifecycleScope.launch {
                val res = McpRuntime.refreshServer(applicationContext, cfgNow.key)
                if (!isDestroyed) {
                    refreshBtn.isEnabled = true
                    liveStatusText.text = if (res.connected) {
                        "Refreshed · ${res.latencyMs ?: 0} ms · ${res.toolCount} tools active"
                    } else {
                        res.error ?: "Refresh failed"
                    }
                    renderToolsList()
                    renderConnectors()
                }
            }
        }
        actionRow.addView(pingBtn, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
        actionRow.addView(refreshBtn, LinearLayout.LayoutParams(0, dp(48), 1f))
        root.addView(actionRow, fullWidthGap(10))

        // Expandable tool inspector
        toolsHeader.text = "Inspect & Control Tools (${discoveredNow.size})"
        toolsHeader.setOnClickListener {
            toolsExpanded = !toolsExpanded
            toolsHeader.text = if (toolsExpanded) "Hide Tools (${McpRuntime.state.toolsByServer[cfgNow.key]?.size ?: 0})"
            else "Inspect & Control Tools (${McpRuntime.state.toolsByServer[cfgNow.key]?.size ?: 0})"
            renderToolsList()
        }
        root.addView(toolsHeader, fullWidthGap(8))
        toolsContainer.visibility = View.GONE
        root.addView(toolsContainer, fullWidthGap(6))

        // Reconnect / Re-auth
        root.addView(makePillButton("Reconnect / Re-authenticate", outlined = true) {
            sheet.dismiss()
            connect(currentConfig())
        }, fullWidthGap(8))

        // Rotate bearer token directly
        root.addView(makePillButton("Set / Rotate Bearer Token", outlined = true) {
            sheet.dismiss()
            tokenDialog(currentConfig())
        }, fullWidthGap(8))

        // Edit custom server details
        if (isCustom) {
            root.addView(makePillButton("Edit URL / Label / Headers", outlined = true) {
                sheet.dismiss()
                editCustomServerDialog(currentConfig())
            }, fullWidthGap(8))
        }

        // Disconnect with confirmation
        root.addView(makeDangerButton("Disconnect & Remove") {
            confirmDisconnect(cfgNow.label, "Disconnect ${cfgNow.label}, clear its login token, and remove its tools?") {
                McpConfigStore.get(applicationContext).remove(cfgNow.key)
                McpSignIn.oauth(applicationContext).signOut(cfgNow.key)
                sheet.dismiss()
                lifecycleScope.launch {
                    McpRuntime.refreshServer(applicationContext, cfgNow.key)
                    if (!isDestroyed) {
                        toast("${cfgNow.label} disconnected")
                        renderConnectors()
                    }
                }
            }
        }, fullWidthGap(4))

        sheet.show()
    }

    // ---- OAuth & server dialogs ---------------------------------------------------------------------------------

    private fun connect(config: McpServerConfig) {
        toast("Connecting to ${config.label}…")
        lifecycleScope.launch {
            val probe = try {
                McpSignIn.oauth(applicationContext).probe(config.url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                McpOAuth.Probe.Failed(e.message ?: "Could not reach server")
            }
            when (probe) {
                is McpOAuth.Probe.Open -> addServer(config)
                is McpOAuth.Probe.SignIn -> McpSignIn.start(applicationContext, config, probe.server) { problem ->
                    toast(problem ?: "${config.label} connected")
                    if (!isDestroyed) renderConnectors()
                }
                is McpOAuth.Probe.TokenOnly -> tokenDialog(config)
                is McpOAuth.Probe.Failed -> toast("${config.label}: ${probe.reason}")
            }
        }
    }

    private fun tokenDialog(config: McpServerConfig) {
        val hint = UiKit.text(
            this,
            "${config.label} uses a Bearer access token. Paste it below to store locally and connect.",
            13f,
            muted = true
        )
        val token = maskedSecretInput("Access token (Bearer)")
        val (linkLabel, linkUrl) = com.jarvis.assistant.ui.common.ApiKeyLinks.mcpTokenUrl(config.key, config.label, config.url)
        val linkView = com.jarvis.assistant.ui.common.ApiKeyLinks.createLinkView(this, linkLabel, linkUrl)
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(config.label)
            .setView(UiKit.form(this, hint, UiKit.gap(this, 8), token, UiKit.gap(this, 4), linkView))
            .setPositiveButton("Connect") { _, _ ->
                val secret = token.text.toString().trim().removePrefix("Bearer ").trim()
                if (secret.isNotBlank()) {
                    val updatedHeaders = config.headers.toMutableMap().apply { put("Authorization", "Bearer $secret") }
                    addServer(config.copy(headers = updatedHeaders, enabled = true))
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addServer(config: McpServerConfig) {
        McpConfigStore.get(applicationContext).save(config)
        lifecycleScope.launch {
            val res = McpRuntime.refreshServer(applicationContext, config.key)
            if (!isDestroyed) {
                toast(if (res.connected) "${config.label} live · ${res.toolCount} tools" else "${config.label}: ${res.error ?: "Failed"}")
                renderConnectors()
            }
        }
        renderConnectors()
    }

    private fun searchRegistryDialog() {
        val queryInput = UiKit.input(this, "App or service name (e.g. trello)")
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Search MCP Registry")
            .setView(UiKit.form(this, queryInput))
            .setPositiveButton("Search") { _, _ -> searchRegistry(queryInput.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun searchRegistry(registryQuery: String) {
        if (registryQuery.isBlank()) return
        toast("Searching registry…")
        lifecycleScope.launch {
            val found = try {
                McpRegistry.search(ProviderRuntime.transport(), registryQuery)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message ?: "Could not reach MCP registry")
                return@launch
            }
            if (isDestroyed) return@launch
            if (found.isEmpty()) return@launch toast("No hosted MCP servers found")
            MaterialAlertDialogBuilder(this@ConnectorsActivity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                .setTitle("${found.size} apps found")
                .setItems(found.map { "${it.label}\n${Uri.parse(it.url).host}" }.toTypedArray()) { _, i -> confirmRegistryApp(found[i]) }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    /** Registry entries are not vetted, so the address is shown before anything is connected. */
    private fun confirmRegistryApp(app: McpRegistry.Entry) {
        val key = "reg_" + app.url.hashCode().toUInt().toString(16)
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(app.label)
            .setMessage("${app.about}\n\n${app.url}\n\nThis registry entry is unverified. Connect only if you trust this server.")
            .setPositiveButton("Connect") { _, _ -> connect(McpServerConfig(key, app.label, app.url)) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addServerDialog() {
        val name = UiKit.input(this, "Name (e.g. My Dev MCP)")
        val url = UiKit.input(this, "URL (https://…/mcp or http://127.0.0.1:3000/mcp)").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val auth = maskedSecretInput("Authorization header (optional, e.g. Bearer …)")
        val headerName = UiKit.input(this, "Extra header name (optional)")
        val headerVal = maskedSecretInput("Extra header value (optional)")

        val templatesRow = UiKit.row(this)
        McpConfigStore.TEMPLATES.forEachIndexed { idx, tpl ->
            templatesRow.addView(
                makePillButton(tpl.label, outlined = true) {
                    name.setText(tpl.label)
                    url.setText(tpl.url)
                },
                LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    if (idx == 0) marginEnd = dp(6)
                }
            )
        }

        val docsLink = com.jarvis.assistant.ui.common.ApiKeyLinks.createLinkView(
            this, "MCP Setup Docs ↗", com.jarvis.assistant.ui.common.ApiKeyLinks.MCP_DOCS
        )
        val termuxGuideView = TermuxSetupGuide.buildGuideView(this, TermuxSetupGuide.Mode.GENERIC_MCP)

        val form = ScrollView(this).apply {
            addView(
                UiKit.form(
                    this@ConnectorsActivity,
                    label("Quick templates", 12f, muted = true, bold = true),
                    UiKit.gap(this@ConnectorsActivity, 6),
                    templatesRow,
                    UiKit.gap(this@ConnectorsActivity, 10),
                    name, UiKit.gap(this@ConnectorsActivity, 6),
                    url, UiKit.gap(this@ConnectorsActivity, 6),
                    auth, UiKit.gap(this@ConnectorsActivity, 6),
                    headerName, UiKit.gap(this@ConnectorsActivity, 6),
                    headerVal,
                    docsLink,
                    UiKit.gap(this@ConnectorsActivity, 8),
                    termuxGuideView
                )
            )
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Add MCP Server")
            .setView(form)
            .setPositiveButton("Connect", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val labelStr = name.text.toString().trim().ifBlank { "Custom MCP" }
                val address = url.text.toString().trim()
                if (!McpConfigStore.isValidEndpointUrl(address)) {
                    url.error = "Use https:// for remote servers, or http://127.0.0.1 / localhost for local dev"
                    return@setOnClickListener
                }
                val headers = buildHeaders(auth.text.toString(), headerName.text.toString(), headerVal.text.toString())
                val key = McpConfigStore.get(applicationContext).uniqueCustomKey(labelStr, address)
                val cfg = McpServerConfig(key, labelStr, address, headers = headers, enabled = true)
                dialog.dismiss()
                if (headers.isNotEmpty()) addServer(cfg) else connect(cfg)
            }
        }
        dialog.show()
    }

    private fun editCustomServerDialog(existing: McpServerConfig) {
        val name = UiKit.input(this, "Name", existing.label)
        val url = UiKit.input(this, "Server URL", existing.url).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val extraEntry = existing.headers.entries.firstOrNull { !it.key.equals("Authorization", ignoreCase = true) }
        val auth = maskedSecretInput("Authorization header (blank keeps current)").apply {
            hint = if (existing.headers.keys.any { it.equals("Authorization", ignoreCase = true) }) {
                "Authorization saved (enter to replace)"
            } else {
                "Authorization header (optional)"
            }
        }
        val headerName = UiKit.input(this, "Extra header name (optional)", extraEntry?.key.orEmpty())
        val headerVal = maskedSecretInput("Extra header value (blank keeps current)").apply {
            if (extraEntry != null) hint = "${extraEntry.key} saved (enter to replace)"
        }

        val form = ScrollView(this).apply {
            addView(
                UiKit.form(
                    this@ConnectorsActivity,
                    name, UiKit.gap(this@ConnectorsActivity, 6),
                    url, UiKit.gap(this@ConnectorsActivity, 6),
                    auth, UiKit.gap(this@ConnectorsActivity, 6),
                    headerName, UiKit.gap(this@ConnectorsActivity, 6),
                    headerVal
                )
            )
        }

        val dialog = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Edit ${existing.label}")
            .setView(form)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val labelStr = name.text.toString().trim().ifBlank { existing.label }
                val address = url.text.toString().trim()
                if (!McpConfigStore.isValidEndpointUrl(address)) {
                    url.error = "Use https:// for remote servers, or http://127.0.0.1 / localhost for local dev"
                    return@setOnClickListener
                }
                val merged = LinkedHashMap<String, String>()
                existing.headers.forEach { (k, v) -> merged[k] = v }
                val newAuth = auth.text.toString().trim()
                if (newAuth.isNotBlank()) {
                    merged.keys.removeAll { it.equals("Authorization", ignoreCase = true) }
                    merged["Authorization"] = if (newAuth.contains(' ')) newAuth else "Bearer $newAuth"
                }
                val hn = headerName.text.toString().trim()
                val hv = headerVal.text.toString().trim()
                if (hn.isNotBlank() && hv.isNotBlank()) {
                    merged[hn] = hv
                } else if (hn.isBlank() && extraEntry != null) {
                    merged.remove(extraEntry.key)
                }
                val updated = existing.copy(label = labelStr, url = address, headers = merged)
                dialog.dismiss()
                addServer(updated)
            }
        }
        dialog.show()
    }

    private fun buildHeaders(authRaw: String, extraNameRaw: String, extraValRaw: String): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        val auth = authRaw.trim()
        if (auth.isNotBlank()) {
            headers["Authorization"] = if (auth.contains(' ')) auth else "Bearer $auth"
        }
        val hn = extraNameRaw.trim()
        val hv = extraValRaw.trim()
        if (hn.isNotBlank() && hv.isNotBlank()) headers[hn] = hv
        return headers
    }

    private fun maskedSecretInput(hint: String): EditText = UiKit.input(this, hint, secret = true).apply {
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
    }

    private fun confirmDisconnect(title: String, message: String, onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Disconnect $title?")
            .setMessage(message)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Disconnect") { _, _ -> onConfirm() }
            .show()
    }

    private fun sheetRoot(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(24))
    }

    private fun addSheetGrabber(root: LinearLayout) {
        val grabber = View(this).apply {
            background = ChatThemeColors.cardDrawable(
                this@ConnectorsActivity,
                fillColor = ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(this@ConnectorsActivity), 64),
                strokeColor = Color.TRANSPARENT,
                cornerRadiusDp = 2f,
                strokeWidthDp = 0f
            )
        }
        root.addView(grabber, LinearLayout.LayoutParams(dp(42), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(14)
        })
    }

    private fun addSheetHeader(
        root: LinearLayout,
        @DrawableRes logo: Int,
        title: String,
        subtitle: String,
        monoSub: Boolean = false,
        site: String? = null
    ) {
        val row = UiKit.row(this).apply { setPadding(0, 0, 0, dp(10)) }
        row.addView(logoTile(logo, sizeDp = 44, site = site))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        col.addView(label(title, 18f, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(label(subtitle, 12f, muted = true, mono = monoSub).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(row)
    }

    private fun fullWidthGap(bottomDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(bottomDp)
        }

    private fun open(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { toast("Could not open browser") }
    }

    private fun dp(value: Int) = UiKit.dp(this, value)

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
