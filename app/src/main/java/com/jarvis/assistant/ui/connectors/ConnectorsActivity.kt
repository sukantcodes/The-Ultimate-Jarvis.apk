package com.jarvis.assistant.ui.connectors

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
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
    private lateinit var body: LinearLayout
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
        bar.addView(UiKit.text(this, "  Connectors", 20f, bold = true))
        root.addView(bar)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(24)) }
        root.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        // MCP servers answer in the background; redraw as soon as they do.
        lifecycleScope.launch { McpState.flow.collect { render() } }
    }

    override fun onResume() {
        super.onResume()
        McpRuntime.start(applicationContext)
        render()
    }

    private fun render() {
        body.removeAllViews()
        body.addView(UiKit.text(this, "Apps jodo, phir Jarvis se chat mein seedha unka kaam karwao.", 13f, muted = true))
        heading("Apps")
        github()
        gmail()
        cloudflare()
        search()
        webhook()
        elevenLabs()
        heading("Custom connectors (MCP)")
        mcpServers()
    }

    private fun heading(title: String) {
        body.addView(UiKit.text(this, title, 13f, muted = true, bold = true).apply { setPadding(dp(4), dp(18), 0, dp(4)) })
    }

    /** One connector: logo, name, what it is for (or who is signed in) and a single action. */
    private fun connector(@DrawableRes logo: Int, name: String, detail: String, connected: Boolean, onClick: () -> Unit) {
        val card = UiKit.card(this)
        val row = UiKit.row(this).apply { minimumHeight = dp(56) }
        row.addView(ImageView(this).apply {
            setImageResource(logo)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(32), dp(32)))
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
        ) { githubDialog(store) }
    }

    private fun githubDialog(store: ToolRuntime.GitHubTokenStore) {
        val hint = UiKit.text(this, "1. \"Token banao\" dabao aur GitHub par token banao.\n2. Token copy karke yahan paste karo.\nToken encrypted storage mein rehta hai.", 13f, muted = true)
        val input = UiKit.input(this, "GitHub token", secret = true)
        val create = UiKit.button(this, "Token banao") { open("https://github.com/settings/personal-access-tokens/new") }
        val builder = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Connect GitHub")
            .setView(UiKit.form(this, hint, create, input))
            .setPositiveButton("Connect", null)
            .setNegativeButton("Cancel", null)
        if (store.isSaved) builder.setNeutralButton("Disconnect") { _, _ ->
            store.remove()
            toast("GitHub disconnected")
            render()
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val token = input.text.toString().trim()
                when {
                    token.length < 20 -> input.error = "Yeh GitHub token nahi lagta"
                    !store.save(token) -> toast("Is phone par secure storage available nahi hai")
                    else -> { toast("GitHub connected"); dialog.dismiss(); render() }
                }
            }
        }
        dialog.show()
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

    // ---- MCP ------------------------------------------------------------------------------------------------------

    private fun mcpServers() {
        val saved = McpConfigStore.get(this).all()
        val statuses = McpRuntime.state.servers.associateBy { it.key }
        saved.forEach { config ->
            val status = statuses[config.key]
            val detail = when {
                status == null -> "Connecting…"
                status.connected -> "${status.toolCount} tools ready"
                else -> status.error ?: "Server tak pahunch nahi paaye"
            }
            connector(R.drawable.ic_brand_mcp, config.label, detail, true) {
                manage(config.label, config.url, onSettings = null, onDisconnect = {
                    McpConfigStore.get(this).remove(config.key)
                    McpRuntime.refresh(applicationContext)
                    render()
                })
            }
        }
        McpConfigStore.TEMPLATES.firstOrNull { it.key == "deepwiki" }
            ?.takeIf { preset -> saved.none { it.key == preset.key } }
            ?.let { preset ->
                connector(R.drawable.ic_brand_mcp, preset.label, "GitHub repos ke docs, bina sign in", false) {
                    addServer(preset.copy(enabled = true))
                }
            }
        body.addView(UiKit.button(this, "+ Add custom connector") { addServerDialog() })
    }

    private fun addServer(config: McpServerConfig) {
        McpConfigStore.get(this).save(config)
        McpRuntime.refresh(applicationContext)
        toast("${config.label} connect ho raha hai…")
        render()
    }

    private fun addServerDialog() {
        val name = UiKit.input(this, "Naam (e.g. My tools)")
        val url = UiKit.input(this, "Server URL (https://…/mcp)")
        val token = UiKit.input(this, "Access token (optional)", secret = true)
        val dialog = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Add custom connector")
            .setView(UiKit.form(this, name, url, token))
            .setPositiveButton("Connect", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val label = name.text.toString().trim().ifBlank { "Custom" }
                val address = url.text.toString().trim()
                if (!address.startsWith("https://") && !address.startsWith("http://")) {
                    url.error = "URL https:// se shuru hona chahiye"
                    return@setOnClickListener
                }
                val secret = token.text.toString().trim()
                val headers = if (secret.isBlank()) emptyMap() else mapOf(
                    "Authorization" to if (secret.startsWith("Bearer ")) secret else "Bearer $secret"
                )
                val key = label.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(24)
                dialog.dismiss()
                addServer(McpServerConfig(key, label, address, headers, enabled = true))
            }
        }
        dialog.show()
    }

    // ---- shared ---------------------------------------------------------------------------------------------------

    private fun manage(title: String, message: String, onSettings: (() -> Unit)?, onDisconnect: () -> Unit) {
        val builder = MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton("Close", null)
            .setNeutralButton("Disconnect") { _, _ -> onDisconnect() }
        if (onSettings != null) builder.setPositiveButton("Settings") { _, _ -> onSettings() }
        builder.show()
    }

    private fun open(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { toast("Browser nahi khula") }
    }

    private fun dp(value: Int) = UiKit.dp(this, value)

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
