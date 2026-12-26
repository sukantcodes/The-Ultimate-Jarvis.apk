package com.jarvis.assistant.ui.connectors

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.skills.SkillParser
import com.jarvis.assistant.tools.github.GitHubDeviceLogin
import com.jarvis.assistant.tools.mcp.McpCatalog
import com.jarvis.assistant.tools.mcp.McpRegistry
import com.jarvis.assistant.tools.mcp.McpOAuth
import com.jarvis.assistant.tools.mcp.McpSignIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.gmail.GmailAuthManager
import com.jarvis.assistant.gmail.GmailConnectionStatus
import com.jarvis.assistant.gmail.SkillHubStorage
import com.jarvis.assistant.tools.ToolRuntime
import com.jarvis.assistant.tools.image.CloudflareFluxStore
import com.jarvis.assistant.tools.mcp.McpConfigStore
import com.jarvis.assistant.tools.mcp.McpRuntime
import com.jarvis.assistant.tools.mcp.McpServerConfig
import com.jarvis.assistant.tools.mcp.McpState
import com.jarvis.assistant.ui.settings.ApiSkillHubActivity
import com.jarvis.assistant.ui.settings.CloudflareFluxActivity
import com.jarvis.assistant.ui.settings.UiKit
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

/**
 * Every app Jarvis can connect to, in one list: real logo, live status and one button. Opened from the navigation
 * drawer and from the typing box's "+" menu.
 */
class ConnectorsActivity : AppCompatActivity() {
    private companion object {
        const val PREFS = "connectors"
        const val KEY_SKILLS = "skills_tab"
        const val KEY_GITHUB_CLIENT = "github_client_id"
    }

    private lateinit var body: LinearLayout
    private lateinit var tabs: LinearLayout
    private var showingSkills = false
    private val skills: SkillsTab by lazy { SkillsTab(this) { skillFile.launch(arrayOf("text/*", "application/octet-stream")) } }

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
            toast("File padhi nahi gayi")
        } else {
            // The person sees and confirms what an imported file will tell Jarvis to do.
            val parsed = SkillParser.parse(text)
            skills.editor(parsed?.name.orEmpty(), parsed?.description.orEmpty(), parsed?.body ?: text.take(SkillParser.MAX_BODY))
        }
    }
    private val storage by lazy { SkillHubStorage(applicationContext, redactor = ToolRuntime.redactorIfBuilt()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        ThemeManager.applyDynamicBackground(root)
        com.jarvis.assistant.ui.glass.LiquidGlass.installBackdrop(root, withBase = true)
        com.jarvis.assistant.ui.glass.LiquidGlass.glassify(root)
        val bar = UiKit.row(this).apply { setPadding(dp(8), dp(12), dp(16), dp(8)) }
        bar.addView(UiKit.button(this, "‹ Back") { finish() })
        bar.addView(UiKit.text(this, "  Connectors & Skills", 20f, bold = true))
        root.addView(bar)
        showingSkills = savedInstanceState?.getBoolean(KEY_SKILLS) ?: false
        tabs = UiKit.row(this).apply { setPadding(dp(16), 0, dp(16), dp(4)) }
        root.addView(tabs)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(24)) }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        // MCP servers answer in the background; redraw as soon as they do.
        lifecycleScope.launch { McpState.flow.collect { if (!showingSkills) render() } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_SKILLS, showingSkills)
    }

    private fun renderTabs() {
        tabs.removeAllViews()
        listOf(false to "Connectors", true to "Skills").forEach { (isSkills, label) ->
            tabs.addView(UiKit.button(this, label, outlined = showingSkills != isSkills) {
                if (showingSkills != isSkills) { showingSkills = isSkills; render(force = true) }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        }
    }

    override fun onResume() {
        super.onResume()
        McpRuntime.start(applicationContext)
        render()
    }

    private fun render(force: Boolean = false) {
        renderTabs()
        // Connector status updates must not rebuild the skills list while the person is typing in its search box.
        if (showingSkills && !force && body.tag == KEY_SKILLS) { skills.render(); return }
        body.removeAllViews()
        body.tag = if (showingSkills) KEY_SKILLS else null
        if (showingSkills) { skills.attach(body); return }
        body.addView(UiKit.text(this, "Apps jodo, phir Jarvis se chat mein seedha unka kaam karwao.", 13f, muted = true))
        heading("Account se login")
        github()
        gmail()
        accountApps()
        heading("API key wale")
        cloudflare()
        search()
        webhook()
        elevenLabs()
        heading("Universal connector")
        body.addView(UiKit.button(this, "Saare apps dhundo (MCP registry)") { searchRegistryDialog() })
        customServers()
    }

    private fun heading(title: String) {
        body.addView(UiKit.text(this, title, 13f, muted = true, bold = true).apply { setPadding(dp(4), dp(18), 0, dp(4)) })
    }

    /** One connector: logo, name, what it is for (or who is signed in) and a single action. */
    private fun connector(@DrawableRes logo: Int, name: String, detail: String, connected: Boolean, onClick: () -> Unit, site: String? = null) {
        val card = UiKit.card(this)
        val row = UiKit.row(this).apply { minimumHeight = dp(56) }
        row.addView(ImageView(this).apply {
            setImageResource(logo)
            if (logo == R.drawable.ic_brand_mcp && site != null) loadLogo(this, site)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            // Account apps ship full-colour logos (some black), so they sit on a white brand tile.
            if (McpCatalog.APPS.any { it.logo == logo && it.logo != R.drawable.ic_brand_mcp }) {
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(android.graphics.Color.WHITE)
                    cornerRadius = dp(10).toFloat()
                }
                setPadding(dp(5), dp(5), dp(5), dp(5))
            }
        }, LinearLayout.LayoutParams(dp(36), dp(36)))
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(UiKit.text(this, name, 16f, bold = true))
        texts.addView(UiKit.text(this, detail, 12f, muted = true))
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(14)
            marginEnd = dp(8)
        })
        row.addView(UiKit.button(this, if (connected) "✓ Manage" else "Connect", outlined = connected) { onClick() })
        card.addView(row)
        body.addView(card)
    }

    // ---- GitHub ---------------------------------------------------------------------------------------------------

    private fun github() {
        val store = ToolRuntime.githubTokenStore(applicationContext)
        connector(
            R.drawable.ic_brand_github, "GitHub",
            if (store.isSaved) "Connected (${store.masked()})" else "Repos, issues, pull requests aur Actions",
            store.isSaved
        ) {
            when {
                store.isSaved -> manage("GitHub", "Connected (${store.masked()})", onSettings = null, onDisconnect = { store.remove(); render() })
                githubClientId().isBlank() -> githubSetupDialog(store)
                else -> githubLogin(store, githubClientId())
            }
        }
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
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("GitHub code", code.userCode))
                val waiting = coroutineContext[Job]
                dialog = MaterialAlertDialogBuilder(this@ConnectorsActivity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                    .setTitle(code.userCode)
                    .setMessage("Code copy ho gaya hai. GitHub par paste karke Authorize dabao, phir yahan wapas aao.")
                    .setPositiveButton("GitHub kholo", null)
                    .setNegativeButton("Cancel") { _, _ -> waiting?.cancel() }
                    .setCancelable(false)
                    .show()
                dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener { open(code.verificationUri) }
                open(code.verificationUri)
                val token = login.awaitToken(code)
                toast(if (store.save(token)) "GitHub connected" else "Is phone par secure storage available nahi hai")
                render()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message ?: "GitHub login fail ho gaya")
                if (dialog == null) getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_GITHUB_CLIENT).apply()
            } finally {
                dialog?.dismiss()
            }
        }
    }

    /**
     * GitHub only lets a registered OAuth app ask people to authorise, so the app's owner adds its public client id
     * once (or ships it in the build). After that, Connect goes straight to GitHub's authorise page.
     */
    private fun githubSetupDialog(store: ToolRuntime.GitHubTokenStore) {
        val hint = UiKit.text(this, "Sirf ek baar (app owner ke liye): GitHub par OAuth app banao, \"Enable Device Flow\" tick karo, aur uski Client ID yahan daalo. Uske baad Connect dabate hi seedha Authorize page khulega.", 13f, muted = true)
        val create = UiKit.button(this, "GitHub par app banao") { open("https://github.com/settings/applications/new") }
        val client = UiKit.input(this, "Client ID")
        val dialog = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("GitHub login setup")
            .setView(UiKit.form(this, hint, create, client))
            .setPositiveButton("Connect", null)
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Token use karo") { _, _ -> githubTokenDialog(store) }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val id = client.text.toString().trim()
                if (id.length < 10) { client.error = "Client ID daalo"; return@setOnClickListener }
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_GITHUB_CLIENT, id).apply()
                dialog.dismiss()
                githubLogin(store, id)
            }
        }
        dialog.show()
    }

    private fun githubTokenDialog(store: ToolRuntime.GitHubTokenStore) {
        val token = UiKit.input(this, "GitHub token", secret = true)
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("GitHub token")
            .setView(UiKit.form(this, token))
            .setPositiveButton("Save") { _, _ ->
                val value = token.text.toString().trim()
                toast(if (value.length >= 20 && store.save(value)) "GitHub connected" else "Token save nahi hua")
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- Apps with their own sign-in screen -----------------------------------------------------------------------

    private fun gmail() {
        val status = storage.getGmailStatus()
        val connected = status == GmailConnectionStatus.CONNECTED
        val detail = when (status) {
            GmailConnectionStatus.CONNECTED -> storage.getConnectedGmailEmail()
            GmailConnectionStatus.REAUTH_REQUIRED -> "Dobara sign in karna hoga"
            else -> "Email padhna, draft aur weekly report"
        }
        connector(R.drawable.ic_brand_gmail, "Gmail", detail, connected) {
            if (!connected) openHub(ApiSkillHubActivity.SECTION_GMAIL, connectNow = true) else manage(
                "Gmail", detail,
                onSettings = { openHub(ApiSkillHubActivity.SECTION_GMAIL) },
                onDisconnect = {
                    lifecycleScope.launch {
                        GmailAuthManager(applicationContext, storage = storage).disconnectAndRevoke()
                        toast("Gmail disconnected")
                        render()
                    }
                }
            )
        }
    }

    private fun cloudflare() {
        val store = CloudflareFluxStore(applicationContext)
        val connected = store.getApiToken().isNotBlank() || store.proxyUrl.isNotBlank()
        connector(
            R.drawable.ic_brand_cloudflare, "Cloudflare FLUX",
            if (connected) "Image generation ready" else "Images banane ke liye", connected
        ) { startActivity(Intent(this, CloudflareFluxActivity::class.java)) }
    }

    private fun search() {
        val config = storage.getCustomSearchConfig()
        val connected = config.enabled && config.isConfigured
        connector(
            R.drawable.ic_brand_google, "Google Search",
            if (connected) "Custom Search active" else "Apni Custom Search API jodo", connected
        ) { openHub(ApiSkillHubActivity.SECTION_APIS) }
    }

    private fun webhook() {
        val config = storage.getWebhookConfig()
        val connected = config.enabled && config.url.isNotBlank()
        connector(
            R.drawable.ic_brand_webhooks, "Webhook",
            if (connected) "Automation webhook active" else "Apne automation se jodo", connected
        ) { openHub(ApiSkillHubActivity.SECTION_APIS) }
    }

    private fun elevenLabs() {
        val connected = JarvisApp.instance.preferences.elevenLabsApiKey.isNotBlank()
        connector(
            R.drawable.ic_brand_elevenlabs, "ElevenLabs",
            if (connected) "Voice key saved" else "Premium voices", connected
        ) { openHub(ApiSkillHubActivity.SECTION_APIS) }
    }

    private fun openHub(section: String, connectNow: Boolean = false) {
        startActivity(
            Intent(this, ApiSkillHubActivity::class.java)
                .putExtra(ApiSkillHubActivity.EXTRA_SECTION, section)
                .putExtra(ApiSkillHubActivity.EXTRA_CONNECT, connectNow)
        )
    }

    // ---- account apps and MCP -------------------------------------------------------------------------------------

    private fun accountApps() {
        val saved = McpConfigStore.get(this).all().associateBy { it.key }
        // Connected apps come first; the rest stay in most-used order.
        McpCatalog.APPS.sortedByDescending { saved[it.key]?.url == it.url }.forEach { app ->
            val config = saved[app.key]?.takeIf { it.url == app.url }
            if (config != null) connected(app.logo, config)
            else connector(app.logo, app.name, app.about, false, { connect(McpServerConfig(app.key, app.name, app.url)) }, app.url)
        }
    }

    private fun customServers() {
        val catalog = McpCatalog.APPS.associateBy { it.key }
        McpConfigStore.get(this).all()
            .filter { catalog[it.key]?.url != it.url }
            .forEach { connected(R.drawable.ic_brand_mcp, it) }
        body.addView(UiKit.button(this, "+ Koi bhi app jodo (URL)") { addServerDialog() })
    }

    private fun connected(@DrawableRes logo: Int, config: McpServerConfig) {
        val status = McpRuntime.state.servers.firstOrNull { it.key == config.key }
        val detail = when {
            status == null -> "Connecting…"
            status.connected -> "${status.toolCount} tools ready"
            else -> status.error ?: "Server tak pahunch nahi paaye"
        }
        connector(logo, config.label, detail, true, site = config.url, onClick = {
            manage(config.label, config.url, onSettings = { connect(config) }, onDisconnect = {
                McpConfigStore.get(this).remove(config.key)
                McpSignIn.oauth(applicationContext).signOut(config.key)
                McpRuntime.refresh(applicationContext)
                render()
            }, settingsLabel = "Dobara login")
        })
    }

    /** The app's own site icon, for apps without a bundled logo. Only the domain is sent to the icon service. */
    private fun loadLogo(view: ImageView, url: String) {
        val host = android.net.Uri.parse(url).host ?: return
        val domain = host.replace(Regex("^(mcp|api|setup|drivemcp|calendarmcp)\\.(?=.+\\.)"), "")
        logos[domain]?.let { view.setImageBitmap(it); return }
        lifecycleScope.launch {
            val bytes = try {
                ProviderRuntime.transport().execute(
                    HttpRequestSpec("GET", "https://www.google.com/s2/favicons?sz=128&domain=$domain")
                ).takeIf { it.isSuccessful }?.bodyBytes
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null // Offline: the generic icon stays.
            } ?: return@launch
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@launch
            logos[domain] = bitmap
            view.setImageBitmap(bitmap)
        }
    }

    private val logos = HashMap<String, android.graphics.Bitmap>()

    /** One tap: ask the server how it wants to be joined, then do exactly that. */
    private fun connect(config: McpServerConfig) {
        toast("${config.label} se connect ho raha hai…")
        lifecycleScope.launch {
            val probe = try {
                McpSignIn.oauth(applicationContext).probe(config.url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                McpOAuth.Probe.Failed(e.message ?: "Server tak pahunch nahi paaye")
            }
            when (probe) {
                is McpOAuth.Probe.Open -> addServer(config)
                is McpOAuth.Probe.SignIn -> McpSignIn.start(applicationContext, config, probe.server) { problem ->
                    toast(problem ?: "${config.label} connected")
                    if (!isDestroyed) render()
                }
                is McpOAuth.Probe.TokenOnly -> tokenDialog(config)
                is McpOAuth.Probe.Failed -> toast("${config.label}: ${probe.reason}")
            }
        }
    }

    private fun tokenDialog(config: McpServerConfig) {
        val hint = UiKit.text(this, "${config.label} naye apps ko account login nahi deta. Iska access token paste karo.", 13f, muted = true)
        val token = UiKit.input(this, "Access token", secret = true)
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(config.label)
            .setView(UiKit.form(this, hint, token))
            .setPositiveButton("Connect") { _, _ ->
                val secret = token.text.toString().trim().removePrefix("Bearer ")
                if (secret.isNotBlank()) addServer(config.copy(headers = mapOf("Authorization" to "Bearer $secret")))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addServer(config: McpServerConfig) {
        McpConfigStore.get(this).save(config)
        McpRuntime.refresh(applicationContext)
        render()
    }

    private fun searchRegistryDialog() {
        val query = UiKit.input(this, "App ka naam (e.g. trello)")
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Saare apps dhundo")
            .setView(UiKit.form(this, query))
            .setPositiveButton("Search") { _, _ -> searchRegistry(query.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun searchRegistry(query: String) {
        if (query.isBlank()) return
        toast("Dhund rahe hain…")
        lifecycleScope.launch {
            val found = try {
                McpRegistry.search(ProviderRuntime.transport(), query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.message ?: "Registry tak pahunch nahi paaye")
                return@launch
            }
            if (isDestroyed) return@launch
            if (found.isEmpty()) return@launch toast("Koi hosted app nahi mila")
            MaterialAlertDialogBuilder(this@ConnectorsActivity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                .setTitle("${found.size} apps")
                .setItems(found.map { "${it.label}\n${android.net.Uri.parse(it.url).host}" }.toTypedArray()) { _, i -> confirmRegistryApp(found[i]) }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    /** Registry entries are not vetted, so the address is shown before anything is connected. */
    private fun confirmRegistryApp(app: McpRegistry.Entry) {
        val key = "reg_" + app.url.hashCode().toUInt().toString(16)
        MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(app.label)
            .setMessage("${app.about}\n\n${app.url}\n\nYe registry entry verified nahi hai. Bharosa ho tabhi jodo.")
            .setPositiveButton("Connect") { _, _ -> connect(McpServerConfig(key, app.label, app.url)) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addServerDialog() {
        val name = UiKit.input(this, "Naam (e.g. My tools)")
        val url = UiKit.input(this, "MCP server URL (https://…/mcp)")
        val dialog = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Koi bhi app jodo")
            .setView(UiKit.form(this, name, url))
            .setPositiveButton("Connect", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val label = name.text.toString().trim().ifBlank { "Custom" }
                val address = url.text.toString().trim()
                if (!address.startsWith("https://")) {
                    url.error = "URL https:// se shuru hona chahiye"
                    return@setOnClickListener
                }
                val key = "custom_" + label.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(16)
                dialog.dismiss()
                connect(McpServerConfig(key, label, address))
            }
        }
        dialog.show()
    }

    // ---- shared ---------------------------------------------------------------------------------------------------

    private fun manage(title: String, message: String, onSettings: (() -> Unit)?, onDisconnect: () -> Unit, settingsLabel: String = "Settings") {
        val builder = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("Close", null)
            .setNeutralButton("Disconnect") { _, _ -> onDisconnect() }
        if (onSettings != null) builder.setPositiveButton(settingsLabel) { _, _ -> onSettings() }
        builder.show()
    }

    private fun open(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { toast("Browser nahi khula") }
    }

    private fun dp(value: Int) = UiKit.dp(this, value)

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
