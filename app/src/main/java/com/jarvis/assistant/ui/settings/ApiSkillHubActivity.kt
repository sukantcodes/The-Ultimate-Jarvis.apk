package com.jarvis.assistant.ui.settings

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.format.DateFormat
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.gson.JsonObject
import com.jarvis.assistant.R
import com.jarvis.assistant.artifacts.ArtifactOpener
import com.jarvis.assistant.artifacts.ChatFileArtifact
import com.jarvis.assistant.databinding.ActivityApiSkillHubBinding
import com.jarvis.assistant.gmail.GmailAuditService
import com.jarvis.assistant.gmail.GmailAuthManager
import com.jarvis.assistant.gmail.GmailConnectionStatus
import com.jarvis.assistant.gmail.GmailReportScheduler
import com.jarvis.assistant.gmail.OAuthConfigParser
import com.jarvis.assistant.gmail.ReplyMode
import com.jarvis.assistant.gmail.ReportExecutionStatus
import com.jarvis.assistant.gmail.SkillHubCatalog
import com.jarvis.assistant.gmail.SkillHubStorage
import com.jarvis.assistant.network.ApiKeyCheck
import com.jarvis.assistant.network.ApiKeyValidator
import com.jarvis.assistant.provider.HttpBody
import com.jarvis.assistant.provider.HttpRequestSpec
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.provider.Route
import com.jarvis.assistant.provider.WorkCategory
import com.jarvis.assistant.tools.ToolRuntime
import com.jarvis.assistant.tools.web.ConfigurableSearchProvider
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Flagship settings screen: **API & Email Skill Hub**.
 *
 * Centralizes Keystore-encrypted Gemini configuration (Flash/Pro intelligence model + connection test),
 * Google Identity Gmail OAuth 2.0 (`gmail.modify`), expandable Optional APIs (Custom Search, GitHub PAT,
 * Webhook, ElevenLabs), Reply Confirmation Policy (Mode A vs Mode B), and Sunday Auto-Report Scheduler.
 */
class ApiSkillHubActivity : SettingsScreenActivity() {

    private lateinit var binding: ActivityApiSkillHubBinding
    private lateinit var storage: SkillHubStorage
    private lateinit var authManager: GmailAuthManager

    private var geminiInputVisible = false
    private var optionalExpanded = false
    private var pendingPickedAccountEmail: String? = null

    private val accountPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val pickedEmail = result.data?.getStringExtra(android.accounts.AccountManager.KEY_ACCOUNT_NAME)
            pendingPickedAccountEmail = pickedEmail
            launchGmailAuthorization(pickedEmail)
        } else {
            // Fall back cleanly to direct AuthorizationClient prompt without pre-selected account
            launchGmailAuthorization(null)
        }
    }

    private val gmailConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        lifecycleScope.launch {
            binding.tvGmailStatusBadge.text = "AUTHORIZING…"
            val outcome = authManager.handleAuthorizationIntentResult(
                resultCode = result.resultCode,
                data = result.data,
                selectedAccountEmail = pendingPickedAccountEmail
            )
            handleAuthOutcome(outcome)
        }
    }

    private val oauthJsonPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                }.getOrDefault("")
            }
            applyImportedOAuthJson(raw)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityApiSkillHubBinding.inflate(layoutInflater)
        setContentView(binding.root)

        storage = SkillHubStorage(applicationContext, redactor = ToolRuntime.redactorIfBuilt())
        authManager = GmailAuthManager(applicationContext, storage = storage)

        applyChrome(binding.root, binding.glassCardHub, R.color.set_accent_ai, binding.btnBack, binding.tvScreenTitle)

        setupGeminiSection()
        setupGmailSection()
        setupOptionalApisSection()
        setupReplyModeSection()
        setupSundaySchedulerSection()
        applyDynamicHubTheme()
        attachApiKeyLinks()
        showSection(savedInstanceState == null)
    }

    private var githubKeyLinkView: View? = null

    private fun attachApiKeyLinks() {
        fun insertLinkAfter(anchor: View, label: String, url: String): View? {
            val parent = anchor.parent as? android.widget.LinearLayout ?: return null
            val idx = parent.indexOfChild(anchor)
            if (idx < 0) return null
            val link = com.jarvis.assistant.ui.common.ApiKeyLinks.createLinkView(this, label, url)
            parent.addView(link, idx + 1)
            return link
        }
        // Gemini key input sits inside a horizontal row; attach the link directly below that row.
        val geminiRow = binding.etGeminiKeyInput.parent as? View ?: binding.etGeminiKeyInput
        insertLinkAfter(geminiRow, "Get Gemini API key ↗", com.jarvis.assistant.ui.common.ApiKeyLinks.GEMINI)
        insertLinkAfter(binding.etCseApiKey, "Get Google Search API key ↗", com.jarvis.assistant.ui.common.ApiKeyLinks.GOOGLE_CSE_KEY)
        insertLinkAfter(binding.etCseEngineId, "Get Search Engine ID (cx) ↗", com.jarvis.assistant.ui.common.ApiKeyLinks.GOOGLE_CSE_CX)
        githubKeyLinkView = insertLinkAfter(binding.etGithubPat, "Get GitHub Personal Access Token ↗", com.jarvis.assistant.ui.common.ApiKeyLinks.GITHUB_PAT)
        insertLinkAfter(binding.etElevenLabsKey, "Get ElevenLabs API key ↗", com.jarvis.assistant.ui.common.ApiKeyLinks.ELEVENLABS)
    }

    /** Connectors opens one part of this screen; opened from Settings it shows only the Gemini hub. */
    private fun showSection(firstOpen: Boolean) {
        val section = intent.getStringExtra(EXTRA_SECTION)
        fun show(card: View, visible: Boolean) {
            val pane = card.parent as? com.jarvis.assistant.ui.glass.LiquidGlassLayout ?: card
            pane.visibility = if (visible) View.VISIBLE else View.GONE
        }
        show(binding.cardGeminiHub, section == null)
        show(binding.cardGmailOAuth, section == SECTION_GMAIL)
        show(binding.cardReplyMode, section == SECTION_GMAIL)
        show(binding.cardSundayReport, section == SECTION_GMAIL)
        show(binding.cardOptionalApis, section == SECTION_APIS)
        binding.tvScreenTitle.text = when (section) {
            SECTION_GMAIL -> "Gmail"
            SECTION_APIS -> "Search, Webhook & Voice"
            else -> "Gemini Skill Hub"
        }
        if (section == SECTION_APIS) {
            optionalExpanded = true
            binding.layoutOptionalBody.visibility = View.VISIBLE
            binding.tvOptionalChevron.text = "▲"
            binding.tvOptionalSummary.text = "Custom Search, Webhook, ElevenLabs"
            // GitHub connects straight from the Connectors screen.
            val body = binding.layoutOptionalBody
            val title = body.getChildAt(body.indexOfChild(binding.tvGithubStatus) - 1)
            listOfNotNull(title, binding.tvGithubStatus, binding.etGithubPat, githubKeyLinkView, binding.btnGithubSave.parent as View)
                .forEach { it.visibility = View.GONE }
        }
        if (section == SECTION_GMAIL && firstOpen && intent.getBooleanExtra(EXTRA_CONNECT, false)) {
            binding.btnConnectGmail.post { binding.btnConnectGmail.performClick() }
        }
    }

    companion object {
        const val EXTRA_SECTION = "section"
        const val EXTRA_CONNECT = "connect_now"
        const val SECTION_GMAIL = "gmail"
        const val SECTION_APIS = "apis"
    }

    override fun onResume() {
        super.onResume()
        applyDynamicHubTheme()
        refreshAllState()
    }

    // ------------------------------------------------------------------------------------------
    // Dynamic Theme Synchronization (Zero Static Hex Colors)
    // ------------------------------------------------------------------------------------------

    private fun applyDynamicHubTheme() {
        val accent = ThemeManager.getThemeAccentColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val textPrimary = ChatThemeColors.textPrimary(this)
        val textSecondary = ChatThemeColors.textSecondary(this)

        listOf(
            binding.btnSelectGeminiModel,
            binding.btnPickReportTime,
            binding.etGeminiKeyInput,
            binding.etCseApiKey,
            binding.etCseEngineId,
            binding.etGithubPat,
            binding.etWebhookUrl,
            binding.etWebhookSecret,
            binding.etElevenLabsKey
        ).forEach { v ->
            v.background = cardBg(accent)
        }

        stylePrimaryButton(binding.btnGeminiSave, accent)
        stylePrimaryButton(binding.btnConnectGmail, accent)
        stylePrimaryButton(binding.btnSundayRunNow, accent)
        stylePrimaryButton(binding.btnCseSave, accent)
        stylePrimaryButton(binding.btnGithubSave, accent)
        stylePrimaryButton(binding.btnWebhookSave, accent)
        stylePrimaryButton(binding.btnElevenLabsSave, accent)

        styleSecondaryButton(binding.btnGeminiTest, accent, textPrimary)
        styleSecondaryButton(binding.btnReauthGmail, accent, textPrimary)
        styleSecondaryButton(binding.btnImportOAuthJson, accent, textPrimary)
        styleSecondaryButton(binding.btnSundayOpenLastPdf, success, textPrimary)
        styleSecondaryButton(binding.btnCseTest, accent, textPrimary)
        styleSecondaryButton(binding.btnGithubTest, accent, textPrimary)
        styleSecondaryButton(binding.btnWebhookTest, accent, textPrimary)

        styleSecondaryButton(binding.btnToggleGeminiVisibility, textSecondary, textSecondary)
        styleSecondaryButton(binding.btnGeminiClear, warning, textSecondary)
        styleSecondaryButton(binding.btnDisconnectGmail, warning, textSecondary)
        styleSecondaryButton(binding.btnGmailSetupGuide, textSecondary, textSecondary)
        styleSecondaryButton(binding.btnGithubClear, warning, textSecondary)
        styleSecondaryButton(binding.btnElevenLabsClear, warning, textSecondary)

        ThemeManager.tintSwitch(binding.switchCseEnabled)
        ThemeManager.tintSwitch(binding.switchWebhookEnabled)
        ThemeManager.tintSwitch(binding.switchSundayEnabled)

        renderReplyModeSelection()
    }

    private fun stylePrimaryButton(tv: TextView, color: Int) {
        tv.background = badgeBg(color, 52)
        tv.setTextColor(color)
        LiquidMotion.pressFeel(tv)
    }

    private fun styleSecondaryButton(tv: TextView, borderTint: Int, textColor: Int) {
        tv.background = badgeBg(borderTint, 22)
        tv.setTextColor(textColor)
        LiquidMotion.pressFeel(tv)
    }

    private fun cardBg(accent: Int, cornerRadiusDp: Float = 12f) = ThemeManager.createDynamicCardDrawable(
        strokeColor = ColorUtils.setAlphaComponent(accent, 110),
        fillColor = ColorUtils.setAlphaComponent(accent, 16),
        cornerRadiusDp = cornerRadiusDp,
        strokeWidthDp = 1.2f,
        context = this
    )

    private fun badgeBg(color: Int, alpha: Int) = ThemeManager.createDynamicBadgeDrawable(
        startColor = ColorUtils.setAlphaComponent(color, alpha),
        endColor = ColorUtils.setAlphaComponent(color, (alpha * 0.7f).toInt().coerceIn(8, 255)),
        cornerRadiusDp = 12f,
        context = this
    )

    private fun refreshAllState() {
        syncingUi = true
        try {
            refreshGeminiState()
            refreshGmailState()
            refreshOptionalState()
            renderReplyModeSelection()
            refreshSundayState()
        } finally {
            syncingUi = false
        }
    }

    // ------------------------------------------------------------------------------------------
    // 1. Gemini API Config
    // ------------------------------------------------------------------------------------------

    private fun setupGeminiSection() {
        binding.btnToggleGeminiVisibility.setOnClickListener {
            geminiInputVisible = !geminiInputVisible
            binding.etGeminiKeyInput.inputType = if (geminiInputVisible) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            binding.etGeminiKeyInput.setSelection(binding.etGeminiKeyInput.text?.length ?: 0)
            binding.btnToggleGeminiVisibility.text = if (geminiInputVisible) "Hide" else "Show"
        }

        binding.btnSelectGeminiModel.setOnClickListener {
            val models = SkillHubCatalog.INTELLIGENCE_MODELS
            val currentId = storage.selectedIntelligenceModel
            val currentIdx = models.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
            val labels = models.map { "${it.displayName} [${it.tier}] — ${it.summary}" }
            PremiumDialog.choice(
                ctx = this,
                eyebrow = "GEMINI INTELLIGENCE",
                title = "Select Flash / Pro Model",
                message = "Used for Gmail audit synthesis, PDF report summaries, and built-in Gemini fallback when no custom provider is active.",
                items = labels,
                selected = currentIdx,
                instant = false,
                confirmLabel = "Apply"
            ) { index ->
                val chosen = models[index]
                storage.selectedIntelligenceModel = chosen.id
                refreshGeminiState()
                toast("Selected ${chosen.displayName}")
            }
        }

        binding.btnGeminiSave.setOnClickListener {
            val rawInput = binding.etGeminiKeyInput.text?.toString()?.trim().orEmpty()
            if (rawInput.isEmpty()) {
                showGeminiFeedback("Enter a Gemini API key first (existing saved key is kept masked).", isError = true)
                return@setOnClickListener
            }
            if (rawInput.length < 16) {
                showGeminiFeedback("This key looks too short. Paste the full Google AI Studio Gemini API key.", isError = true)
                return@setOnClickListener
            }
            storage.saveGeminiApiKey(rawInput)
            // Clear plain text field immediately so the complete key is never exposed after saving
            binding.etGeminiKeyInput.setText("")
            geminiInputVisible = false
            binding.etGeminiKeyInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            binding.btnToggleGeminiVisibility.text = "Show"
            refreshGeminiState()
            showGeminiFeedback("Gemini API key encrypted and saved safely (${storage.getMaskedGeminiKey()}).", isError = false)
        }

        binding.btnGeminiTest.setOnClickListener {
            val candidate = binding.etGeminiKeyInput.text?.toString()?.trim().orEmpty()
                .ifEmpty { storage.getGeminiApiKey() }
            if (candidate.isEmpty()) {
                showGeminiFeedback("Save or enter a Gemini API key before testing.", isError = true)
                return@setOnClickListener
            }
            binding.layoutGeminiTestProgress.visibility = View.VISIBLE
            binding.tvGeminiFeedback.visibility = View.GONE
            binding.btnGeminiTest.isEnabled = false
            lifecycleScope.launch {
                val res = ApiKeyValidator.validate(candidate)
                binding.layoutGeminiTestProgress.visibility = View.GONE
                binding.btnGeminiTest.isEnabled = true
                when (res) {
                    is ApiKeyCheck.Valid -> {
                        if (binding.etGeminiKeyInput.text?.isNotBlank() == true) {
                            storage.saveGeminiApiKey(candidate)
                            binding.etGeminiKeyInput.setText("")
                        }
                        refreshGeminiState()
                        showGeminiFeedback("Connected (${res.latencyMs} ms) — Google accepted this Gemini key.", isError = false)
                    }
                    else -> {
                        showGeminiFeedback(ApiKeyValidator.describe(res), isError = true)
                    }
                }
            }
        }

        binding.btnGeminiClear.setOnClickListener {
            storage.clearGeminiApiKey()
            binding.etGeminiKeyInput.setText("")
            refreshGeminiState()
            showGeminiFeedback("Saved Gemini API key cleared.", isError = false)
        }
    }

    private fun refreshGeminiState() {
        val accent = ThemeManager.getThemeAccentColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val hasKey = storage.hasGeminiApiKey()
        binding.tvGeminiStatusBadge.text = if (hasKey) "CONFIGURED" else "NOT SET"
        binding.tvGeminiStatusBadge.setTextColor(if (hasKey) success else warning)
        binding.tvGeminiStatusBadge.background = badgeBg(if (hasKey) success else warning, 34)

        binding.tvGeminiKeyMasked.text = if (hasKey) {
            "Saved Key: ${storage.getMaskedGeminiKey()} (encrypted)"
        } else {
            "Saved Key: None"
        }
        val opt = SkillHubCatalog.INTELLIGENCE_MODELS.firstOrNull { it.id == storage.selectedIntelligenceModel }
        binding.btnSelectGeminiModel.text = if (opt != null) {
            "${opt.displayName} [${opt.tier}] • Tap to change"
        } else {
            "${storage.selectedIntelligenceModel} • Tap to change"
        }
        binding.btnSelectGeminiModel.setTextColor(ChatThemeColors.textPrimary(this))
        @Suppress("UNUSED_VARIABLE")
        val unused = accent
    }

    private fun showGeminiFeedback(message: String, isError: Boolean) {
        val color = if (isError) ChatThemeColors.error(this) else ThemeManager.getThemeSuccessColor()
        binding.tvGeminiFeedback.visibility = View.VISIBLE
        binding.tvGeminiFeedback.text = message
        binding.tvGeminiFeedback.setTextColor(color)
    }

    // ------------------------------------------------------------------------------------------
    // 2. Gmail OAuth Integration
    // ------------------------------------------------------------------------------------------

    private fun setupGmailSection() {
        binding.btnConnectGmail.setOnClickListener {
            runCatching {
                accountPickerLauncher.launch(authManager.createGoogleAccountPickerIntent(storage.getConnectedGmailEmail().ifBlank { null }))
            }.onFailure {
                launchGmailAuthorization(null)
            }
        }
        binding.btnReauthGmail.setOnClickListener {
            val current = storage.getConnectedGmailEmail().ifBlank { null }
            launchGmailAuthorization(current)
        }
        binding.btnDisconnectGmail.setOnClickListener {
            lifecycleScope.launch {
                authManager.disconnectAndRevoke()
                refreshGmailState()
                toast("Gmail disconnected and credentials wiped securely.")
            }
        }
        binding.btnImportOAuthJson.setOnClickListener {
            showImportOAuthDialog()
        }
        binding.btnGmailSetupGuide.setOnClickListener {
            showSetupGuideDialog()
        }
    }

    private fun launchGmailAuthorization(accountEmail: String?) {
        binding.tvGmailStatusBadge.text = "CONNECTING…"
        binding.tvGmailErrorBanner.visibility = View.GONE
        lifecycleScope.launch {
            when (val outcome = authManager.startAuthorization(accountEmail)) {
                is GmailAuthManager.InteractiveAuthOutcome.NeedsResolution -> {
                    val req = IntentSenderRequest.Builder(outcome.pendingIntent.intentSender).build()
                    runCatching { gmailConsentLauncher.launch(req) }.onFailure { err ->
                        storage.markGmailError(GmailConnectionStatus.ERROR, err.message ?: "Consent dialog failed.")
                        refreshGmailState()
                    }
                }
                else -> handleAuthOutcome(outcome)
            }
        }
    }

    private fun handleAuthOutcome(outcome: GmailAuthManager.InteractiveAuthOutcome) {
        when (outcome) {
            is GmailAuthManager.InteractiveAuthOutcome.Authorized -> {
                toast("Connected Gmail: ${outcome.email}")
                refreshGmailState()
            }
            is GmailAuthManager.InteractiveAuthOutcome.Error -> {
                binding.tvGmailErrorBanner.visibility = View.VISIBLE
                binding.tvGmailErrorBanner.text = outcome.message
                binding.tvGmailErrorBanner.setTextColor(ChatThemeColors.error(this))
                refreshGmailState()
            }
            is GmailAuthManager.InteractiveAuthOutcome.NeedsResolution -> Unit
        }
    }

    private fun refreshGmailState() {
        val status = storage.getGmailStatus()
        val email = storage.getConnectedGmailEmail()
        val err = storage.getGmailLastError()

        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val error = ChatThemeColors.error(this)
        val muted = ChatThemeColors.textSecondary(this)

        val (badgeText, badgeColor) = when (status) {
            GmailConnectionStatus.CONNECTED -> "CONNECTED" to success
            GmailConnectionStatus.REAUTH_REQUIRED -> "RE-AUTH NEEDED" to warning
            GmailConnectionStatus.ERROR -> "ERROR" to error
            GmailConnectionStatus.DISCONNECTED -> "DISCONNECTED" to muted
        }
        binding.tvGmailStatusBadge.text = badgeText
        binding.tvGmailStatusBadge.setTextColor(badgeColor)
        binding.tvGmailStatusBadge.background = badgeBg(badgeColor, 34)

        binding.tvGmailAccountEmail.text = if (email.isNotEmpty() && status != GmailConnectionStatus.DISCONNECTED) {
            "Connected Gmail: $email"
        } else {
            "Account: Not connected"
        }

        if (err.isNotBlank() && status != GmailConnectionStatus.CONNECTED) {
            binding.tvGmailErrorBanner.visibility = View.VISIBLE
            binding.tvGmailErrorBanner.text = err
            binding.tvGmailErrorBanner.setTextColor(if (status == GmailConnectionStatus.ERROR) error else warning)
        } else {
            binding.tvGmailErrorBanner.visibility = View.GONE
        }

        binding.tvOAuthConfigSummary.text = "OAuth Config: ${storage.getImportedOAuthSummary()}"
        binding.btnDisconnectGmail.visibility = if (status == GmailConnectionStatus.DISCONNECTED) View.GONE else View.VISIBLE
        binding.btnReauthGmail.visibility = if (status == GmailConnectionStatus.DISCONNECTED) View.GONE else View.VISIBLE
    }

    private fun showImportOAuthDialog() {
        val d = PremiumDialog.create(this)
            .eyebrow("PUBLIC OAUTH METADATA")
            .title("Import OAuth Config JSON")
            .message("Paste your Google OAuth JSON / google-services.json below, or tap Choose File below the field. Any client_secret fields are discarded automatically.")
        val et = EditText(this).apply {
            hint = "Paste JSON here (optional if choosing a file)"
            minLines = 3
            maxLines = 6
            setTextColor(ChatThemeColors.textPrimary(this@ApiSkillHubActivity))
            setHintTextColor(ChatThemeColors.textMuted(this@ApiSkillHubActivity))
            textSize = 12.5f
        }
        val pickFileBtn = TextView(this).apply {
            text = "Choose JSON File from Device…"
            textSize = 13.5f
            minHeight = (48 * resources.displayMetrics.density).toInt()
            gravity = android.view.Gravity.CENTER
            setTextColor(ThemeManager.getThemeAccentColor())
            background = badgeBg(ThemeManager.getThemeAccentColor(), 28)
            setOnClickListener {
                d.dismiss()
                oauthJsonPickerLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
        }
        d.add(et)
            .add(pickFileBtn)
            .positive("Import Pasted JSON") {
                applyImportedOAuthJson(et.text?.toString().orEmpty())
                true
            }
            .negative("Cancel")
            .show()
    }

    private fun applyImportedOAuthJson(raw: String) {
        when (val res = OAuthConfigParser.parse(raw)) {
            is OAuthConfigParser.ParseResult.Valid -> {
                storage.saveImportedPublicOAuthConfig(res.config)
                refreshGmailState()
                val note = if (res.config.strippedClientSecret) {
                    "Public OAuth Client ID saved (confidential secret stripped cleanly)."
                } else {
                    "Public OAuth Client ID imported: ${storage.getImportedOAuthSummary()}"
                }
                toast(note)
            }
            is OAuthConfigParser.ParseResult.Invalid -> {
                toast(res.reason)
            }
        }
    }

    private fun showSetupGuideDialog() {
        PremiumDialog.info(
            ctx = this,
            eyebrow = "GMAIL OAUTH SETUP",
            title = "Google Cloud Setup Checklist",
            message = "1. Open Google Cloud Console & enable Gmail API.\n" +
                "2. Configure OAuth Consent Screen (External, Testing mode).\n" +
                "3. Add your Gmail address under Test Users.\n" +
                "4. Add scope: ${SkillHubCatalog.GMAIL_SCOPE}\n" +
                "5. Create an Android OAuth 2.0 Client ID using package 'com.jarvis.assistant' and your signing certificate SHA-1.\n" +
                "6. Never embed client_secret in Android APK. See GMAIL_SETUP.md in the repository for step-by-step details.",
            closeLabel = "Got it"
        )
    }

    // ------------------------------------------------------------------------------------------
    // 3. Expandable Optional APIs
    // ------------------------------------------------------------------------------------------

    private fun setupOptionalApisSection() {
        binding.rowOptionalHeader.setOnClickListener {
            optionalExpanded = !optionalExpanded
            binding.layoutOptionalBody.visibility = if (optionalExpanded) View.VISIBLE else View.GONE
            binding.tvOptionalChevron.text = if (optionalExpanded) "▲" else "▼"
        }

        // 3a. Custom Search
        binding.switchCseEnabled.setOnCheckedChangeListener { _, checked ->
            if (syncingUi) return@setOnCheckedChangeListener
            storage.setCustomSearchEnabled(checked)
            refreshOptionalState()
        }
        binding.btnCseSave.setOnClickListener {
            val key = binding.etCseApiKey.text?.toString()?.trim()
            val cx = binding.etCseEngineId.text?.toString()?.trim().orEmpty()
            val enabled = binding.switchCseEnabled.isChecked || (!key.isNullOrBlank() && cx.isNotBlank())
            storage.saveCustomSearchConfig(key?.takeIf { it.isNotEmpty() }, cx, enabled)
            binding.etCseApiKey.setText("")
            refreshOptionalState()
            toast("Custom Search settings saved.")
        }
        binding.btnCseTest.setOnClickListener {
            val cfg = storage.getCustomSearchConfig()
            val key = binding.etCseApiKey.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: cfg.apiKey
            val cx = binding.etCseEngineId.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: cfg.engineId
            if (key.isEmpty() || cx.isEmpty()) {
                toast("Enter both Custom Search API key and Engine ID (cx).")
                return@setOnClickListener
            }
            binding.btnCseTest.isEnabled = false
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        ConfigurableSearchProvider(applicationContext, ProviderRuntime.transport())
                            .googleCustomSearch(key, cx, "Jarvis AI", limit = 2)
                    }
                }
                binding.btnCseTest.isEnabled = true
                res.onSuccess { hits ->
                    toast("Google Custom Search OK (${hits.size} result(s) returned).")
                }.onFailure { err ->
                    toast("Custom Search test failed: ${err.message ?: "error"}")
                }
            }
        }

        // 3b. GitHub PAT
        binding.btnGithubSave.setOnClickListener {
            val token = binding.etGithubPat.text?.toString()?.trim().orEmpty()
            if (token.isEmpty()) {
                toast("Paste a GitHub PAT first.")
                return@setOnClickListener
            }
            val saved = ToolRuntime.githubTokenStore(applicationContext).save(token)
            binding.etGithubPat.setText("")
            refreshOptionalState()
            toast(if (saved) "GitHub PAT stored in encrypted Keystore." else "Failed storing GitHub PAT.")
        }
        binding.btnGithubTest.setOnClickListener {
            val token = binding.etGithubPat.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: ToolRuntime.githubTokenStore(applicationContext).get()
            if (token.isNullOrBlank()) {
                toast("Save or enter a GitHub PAT first.")
                return@setOnClickListener
            }
            binding.btnGithubTest.isEnabled = false
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        ProviderRuntime.transport().execute(
                            HttpRequestSpec(
                                method = "GET",
                                url = "https://api.github.com/user",
                                headers = mapOf(
                                    "Authorization" to "Bearer $token",
                                    "Accept" to "application/vnd.github+json",
                                    "User-Agent" to "JarvisAssistant"
                                ),
                                timeoutMs = 12_000L
                            )
                        )
                    }
                }
                binding.btnGithubTest.isEnabled = true
                res.onSuccess { r ->
                    if (r.isSuccessful) toast("GitHub PAT verified (HTTP ${r.code}).")
                    else toast("GitHub rejected token (HTTP ${r.code}).")
                }.onFailure { err ->
                    toast("GitHub test failed: ${err.message ?: "network error"}")
                }
            }
        }
        binding.btnGithubClear.setOnClickListener {
            ToolRuntime.githubTokenStore(applicationContext).remove()
            binding.etGithubPat.setText("")
            refreshOptionalState()
            toast("GitHub PAT removed.")
        }

        // 3c. Custom Webhook
        binding.switchWebhookEnabled.setOnCheckedChangeListener { _, checked ->
            if (syncingUi) return@setOnCheckedChangeListener
            storage.setWebhookEnabled(checked)
            refreshOptionalState()
        }
        binding.btnWebhookSave.setOnClickListener {
            val url = binding.etWebhookUrl.text?.toString()?.trim().orEmpty()
            val secret = binding.etWebhookSecret.text?.toString()?.trim()
            if (url.isNotEmpty() && !url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
                toast("Webhook URL must start with https:// or http://")
                return@setOnClickListener
            }
            val existing = storage.getWebhookConfig()
            val resolvedUrl = url.ifEmpty { existing.url }
            storage.saveWebhookConfig(resolvedUrl, secret?.takeIf { it.isNotEmpty() }, binding.switchWebhookEnabled.isChecked || resolvedUrl.isNotEmpty())
            binding.etWebhookSecret.setText("")
            refreshOptionalState()
            toast("Webhook configuration saved.")
        }
        binding.btnWebhookTest.setOnClickListener {
            val cfg = storage.getWebhookConfig()
            val url = binding.etWebhookUrl.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: cfg.url
            if (url.isEmpty()) {
                toast("Enter a Webhook URL first.")
                return@setOnClickListener
            }
            binding.btnWebhookTest.isEnabled = false
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    val payload = JsonObject().apply {
                        addProperty("event", "jarvis_skill_hub_ping")
                        addProperty("timestamp", System.currentTimeMillis())
                    }.toString()
                    val headers = LinkedHashMap<String, String>().apply {
                        put("Content-Type", "application/json")
                        if (cfg.secret.isNotBlank()) put("X-Jarvis-Token", cfg.secret)
                    }
                    runCatching {
                        ProviderRuntime.transport().execute(
                            HttpRequestSpec("POST", url, headers, HttpBody.Text("application/json; charset=utf-8", payload), 12_000L)
                        )
                    }
                }
                binding.btnWebhookTest.isEnabled = true
                res.onSuccess { r ->
                    toast(if (r.isSuccessful) "Webhook ping delivered (HTTP ${r.code})." else "Webhook responded with HTTP ${r.code}.")
                }.onFailure { err ->
                    toast("Webhook ping failed: ${err.message ?: "network error"}")
                }
            }
        }

        // 3d. ElevenLabs
        binding.btnElevenLabsSave.setOnClickListener {
            val k = binding.etElevenLabsKey.text?.toString()?.trim().orEmpty()
            if (k.isEmpty()) {
                toast("Enter an ElevenLabs key first.")
                return@setOnClickListener
            }
            preferences.elevenLabsApiKey = k
            binding.etElevenLabsKey.setText("")
            refreshOptionalState()
            toast("ElevenLabs key saved (${OAuthConfigParser.maskSecret(k)}).")
        }
        binding.btnElevenLabsClear.setOnClickListener {
            preferences.elevenLabsApiKey = ""
            binding.etElevenLabsKey.setText("")
            refreshOptionalState()
            toast("ElevenLabs key cleared.")
        }
    }

    private fun refreshOptionalState() {
        val cse = storage.getCustomSearchConfig()
        binding.switchCseEnabled.isChecked = cse.enabled
        binding.etCseEngineId.setText(cse.engineId)
        binding.tvCseStatus.text = when {
            cse.enabled && cse.isConfigured -> "Active • Key ${OAuthConfigParser.maskSecret(cse.apiKey)} • CX ${cse.engineId}"
            cse.isConfigured -> "Configured (${OAuthConfigParser.maskSecret(cse.apiKey)}) • Disabled"
            else -> "Optional • Uses keyless search until enabled"
        }

        val ghStore = ToolRuntime.githubTokenStore(applicationContext)
        binding.tvGithubStatus.text = if (ghStore.isSaved) "Connected • ${ghStore.masked()}" else "Not connected"

        val wh = storage.getWebhookConfig()
        binding.switchWebhookEnabled.isChecked = wh.enabled
        if (binding.etWebhookUrl.text.isNullOrBlank() && wh.url.isNotEmpty()) {
            binding.etWebhookUrl.setText(wh.url)
        }
        binding.tvWebhookStatus.text = when {
            wh.enabled && wh.isConfigured -> "Enabled • ${OAuthConfigParser.maskSecret(wh.url)}"
            wh.isConfigured -> "Configured • Disabled"
            else -> "Not configured"
        }

        val eleven = preferences.elevenLabsApiKey.trim()
        binding.tvElevenLabsStatus.text = if (eleven.isNotEmpty()) {
            "Saved • ${OAuthConfigParser.maskSecret(eleven)}"
        } else {
            "Not configured"
        }

        val activeCount = listOf(
            cse.enabled && cse.isConfigured,
            ghStore.isSaved,
            wh.enabled && wh.isConfigured,
            eleven.isNotEmpty()
        ).count { it }
        binding.tvOptionalSummary.text = if (activeCount == 0) {
            "Custom Search, GitHub PAT, Webhook, ElevenLabs • None required"
        } else {
            "$activeCount optional integration(s) active • Tap to manage"
        }
    }

    // ------------------------------------------------------------------------------------------
    // 4. Autonomous Reply Configuration
    // ------------------------------------------------------------------------------------------

    private fun setupReplyModeSection() {
        binding.optionModeConfirmation.setOnClickListener {
            storage.replyMode = ReplyMode.CONFIRMATION_REQUIRED
            renderReplyModeSelection()
            toast("Mode A active: Confirmation preview card required before sending.")
        }
        binding.optionModeAutonomous.setOnClickListener {
            storage.replyMode = ReplyMode.AUTONOMOUS_SENDING
            renderReplyModeSelection()
            toast("Mode B active: Autonomous sending allowed on explicit send commands.")
        }
    }

    private fun renderReplyModeSelection() {
        val mode = storage.replyMode
        val accent = ThemeManager.getThemeAccentColor()
        val success = ThemeManager.getThemeSuccessColor()
        val muted = ChatThemeColors.textSecondary(this)

        val isA = mode == ReplyMode.CONFIRMATION_REQUIRED
        binding.optionModeConfirmation.background = cardBg(if (isA) accent else muted, cornerRadiusDp = 14f)
        binding.optionModeAutonomous.background = cardBg(if (!isA) success else muted, cornerRadiusDp = 14f)
        binding.tvModeATitle.setTextColor(if (isA) accent else ChatThemeColors.textPrimary(this))
        binding.tvModeBTitle.setTextColor(if (!isA) success else ChatThemeColors.textPrimary(this))
    }

    // ------------------------------------------------------------------------------------------
    // 5. Sunday Auto-Report Configuration & Execution
    // ------------------------------------------------------------------------------------------

    private fun setupSundaySchedulerSection() {
        binding.switchSundayEnabled.setOnCheckedChangeListener { _, checked ->
            if (syncingUi) return@setOnCheckedChangeListener
            val cur = storage.getSundayScheduleState()
            val next = if (checked) {
                GmailReportScheduler.nextSundayTriggerAtMs(hour = cur.hour, minute = cur.minute)
            } else 0L
            storage.updateSundayScheduleConfig(checked, cur.hour, cur.minute, next)
            GmailReportScheduler.syncSchedule(applicationContext)
            refreshSundayState()
            toast(if (checked) "Sunday Weekly Report enabled." else "Sunday Weekly Report paused.")
        }

        binding.btnPickReportTime.setOnClickListener {
            val cur = storage.getSundayScheduleState()
            TimePickerDialog(
                this,
                { _, pickedHour, pickedMinute ->
                    val next = if (cur.enabled) {
                        GmailReportScheduler.nextSundayTriggerAtMs(hour = pickedHour, minute = pickedMinute)
                    } else 0L
                    storage.updateSundayScheduleConfig(cur.enabled, pickedHour, pickedMinute, next)
                    GmailReportScheduler.syncSchedule(applicationContext)
                    refreshSundayState()
                    toast("Sunday report time updated cleanly.")
                },
                cur.hour,
                cur.minute,
                DateFormat.is24HourFormat(this)
            ).show()
        }

        binding.btnSundayRunNow.setOnClickListener {
            binding.layoutSundayRunProgress.visibility = View.VISIBLE
            binding.btnSundayRunNow.isEnabled = false
            storage.recordSundayRunStatus(ReportExecutionStatus.RUNNING, "Running manual Gmail audit…")
            refreshSundayState()

            lifecycleScope.launch {
                val audit = GmailAuditService(applicationContext)
                when (val outcome = audit.runAuditAndDeliver(userPromptLabel = "On-Demand Gmail Intelligence Report")) {
                    is GmailAuditService.AuditOutcome.Success -> {
                        storage.recordSundayRunStatus(
                            status = ReportExecutionStatus.SUCCEEDED,
                            message = "Scanned ${outcome.report.totalThreadsScanned} threads • ${outcome.pdfFile.name}",
                            pdfPath = outcome.pdfFile.absolutePath,
                            turnId = outcome.turnId
                        )
                        GmailReportScheduler.postReportReadyNotification(
                            context = applicationContext,
                            turnId = outcome.turnId,
                            pdfArtifact = outcome.pdfArtifact,
                            summaryLine = outcome.narrativeSummary.lineSequence().firstOrNull().orEmpty()
                        )
                        toast("Report ready in ChatBox (${outcome.pdfFile.name})!")
                    }
                    is GmailAuditService.AuditOutcome.SkippedNoAuth -> {
                        storage.recordSundayRunStatus(ReportExecutionStatus.SKIPPED_NO_AUTH, outcome.reason)
                        toast(outcome.reason)
                    }
                    is GmailAuditService.AuditOutcome.Failed -> {
                        storage.recordSundayRunStatus(ReportExecutionStatus.FAILED, outcome.reason)
                        toast("Audit failed: ${outcome.reason}")
                    }
                }
                binding.layoutSundayRunProgress.visibility = View.GONE
                binding.btnSundayRunNow.isEnabled = true
                refreshSundayState()
            }
        }

        binding.btnSundayOpenLastPdf.setOnClickListener {
            val path = storage.getSundayScheduleState().lastPdfPath ?: return@setOnClickListener
            val f = File(path)
            if (!f.isFile) {
                toast("Previous PDF file no longer exists on device.")
                refreshSundayState()
                return@setOnClickListener
            }
            val art = ChatFileArtifact(
                fileName = f.name,
                internalPath = f.absolutePath,
                mimeType = "application/pdf",
                fileSizeBytes = f.length()
            )
            ArtifactOpener.openArtifact(this, art)
        }
    }

    private fun refreshSundayState() {
        val state = storage.getSundayScheduleState { enabled, h, m ->
            if (enabled) GmailReportScheduler.nextSundayTriggerAtMs(hour = h, minute = m) else 0L
        }
        binding.switchSundayEnabled.isChecked = state.enabled

        val amPm = if (state.hour >= 12) "PM" else "AM"
        val h12 = when {
            state.hour == 0 -> 12
            state.hour > 12 -> state.hour - 12
            else -> state.hour
        }
        val minStr = String.format(Locale.US, "%02d", state.minute)
        binding.btnPickReportTime.text = "Schedule: Every Sunday at $h12:$minStr $amPm • Tap to change"

        val fmt = SimpleDateFormat("EEE, dd MMM yyyy • hh:mm a", Locale.getDefault())
        binding.tvSundayNextRun.text = if (state.enabled && state.nextRunAtMs > 0L) {
            "Next Scheduled Execution: ${fmt.format(Date(state.nextRunAtMs))}"
        } else {
            "Next Scheduled Execution: Paused"
        }
        binding.tvSundayLastSuccess.text = if (state.lastSuccessAtMs > 0L) {
            "Last Successful Report: ${fmt.format(Date(state.lastSuccessAtMs))}"
        } else {
            "Last Successful Report: None yet"
        }
        val detail = state.lastMessage.takeIf { it.isNotBlank() }?.let { " — $it" }.orEmpty()
        binding.tvSundayLastStatus.text = "Last Status: ${state.lastStatus.label}$detail"

        val pdfExists = state.lastPdfPath?.let { File(it).isFile } == true
        binding.btnSundayOpenLastPdf.visibility = if (pdfExists) View.VISIBLE else View.GONE
    }
}
