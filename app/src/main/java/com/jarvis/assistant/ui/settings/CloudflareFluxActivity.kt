package com.jarvis.assistant.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.R
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.tools.image.CloudflareFluxCatalog
import com.jarvis.assistant.tools.image.CloudflareFluxClient
import com.jarvis.assistant.tools.image.CloudflareFluxStore
import com.jarvis.assistant.tools.image.FluxConnectionStatus
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.LiquidGlassLayout
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.premium.PremiumOptionList
import com.jarvis.assistant.ui.premium.PremiumPalette
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Settings > AI & Models > Cloudflare FLUX Image Engine.
 * Dedicated configuration vault for Cloudflare Account ID, API Token, optional HTTPS Proxy URL,
 * FLUX.1 / FLUX.2 model selection, resolution/steps defaults, and live connection verification.
 */
class CloudflareFluxActivity : SettingsScreenActivity() {

    private lateinit var store: CloudflareFluxStore
    private lateinit var backdrop: GlassBackdropView
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var etAccountId: EditText
    private lateinit var etApiToken: EditText
    private lateinit var etProxyUrl: EditText
    private lateinit var tvSelectedModel: TextView
    private lateinit var tvResolutionSummary: TextView
    private lateinit var btnTest: TextView
    private lateinit var btnToggleToken: TextView
    private var tokenVisible = false
    private val client by lazy { CloudflareFluxClient(ProviderRuntime.transport()) }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()
    private fun sp(v: Float) = v

    private fun themeAttr(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (theme.resolveAttribute(attr, tv, true) &&
            tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT
        ) tv.data else fallback
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        store = CloudflareFluxStore(applicationContext)

        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val textPrimary = themeAttr(R.attr.themeTextPrimary, Color.WHITE)
        val textSecondary = themeAttr(R.attr.themeTextSecondary, Color.LTGRAY)
        val cardBg = themeAttr(R.attr.themeCardBg, ColorUtils.setAlphaComponent(accent, 22))
        val border = themeAttr(R.attr.themeCardBorder, ColorUtils.setAlphaComponent(accent, 90))

        val root = FrameLayout(this).apply {
            setBackgroundColor(themeAttr(R.attr.themeBg, Color.BLACK))
        }
        backdrop = GlassBackdropView(this).apply {
            id = View.generateViewId()
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(20f), dp(10f))
        }
        val backGlass = LiquidGlassLayout(this).apply {
            com.jarvis.assistant.ui.glass.LiquidGlass.apply(this, 24f, accent)
        }
        val btnBack = ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            background = null
            imageTintList = android.content.res.ColorStateList.valueOf(textPrimary)
            contentDescription = getString(R.string.desc_back)
            minimumWidth = dp(48f)
            minimumHeight = dp(48f)
            setOnClickListener { finish() }
        }
        backGlass.addView(btnBack, FrameLayout.LayoutParams(dp(48f), dp(48f)))
        topBar.addView(backGlass, LinearLayout.LayoutParams(dp(48f), dp(48f)))

        val title = TextView(this).apply {
            text = "Cloudflare FLUX"
            textSize = 24f
            typeface = JarvisFonts.serifSemibold
            setTextColor(textPrimary)
            setPadding(dp(14f), 0, 0, 0)
        }
        topBar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(6f), dp(18f), dp(36f))
        }

        // Status Card
        val statusCard = glassCard(accent, cardBg, border)
        val statusHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusHead.addView(TextView(this).apply {
            text = "ENGINE STATUS"
            textSize = 11f
            typeface = JarvisFonts.bold
            letterSpacing = 0.10f
            setTextColor(textSecondary)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        tvStatusBadge = TextView(this).apply {
            textSize = 11f
            typeface = JarvisFonts.bold
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
        }
        statusHead.addView(tvStatusBadge)
        statusCard.addView(statusHead)
        tvStatusDetail = TextView(this).apply {
            textSize = 13f
            typeface = JarvisFonts.regular
            setTextColor(textPrimary)
            setPadding(0, dp(8f), 0, 0)
        }
        statusCard.addView(tvStatusDetail)
        list.addView(statusCard)

        // Credentials & Endpoint Vault Card
        val credCard = glassCard(accent, cardBg, border)
        credCard.addView(sectionHeading("CLOUDFLARE CREDENTIALS (KEYSTORE VAULT)", accent))
        credCard.addView(TextView(this).apply {
            text = "Stored strictly on-device in AES-256 Android Keystore. Never logged or exposed in chat output. For direct Cloudflare setup, leave the optional proxy blank: JARVIS verifies your token automatically. Only enter your own HTTPS FLUX backend-proxy URL here; do not paste Cloudflare's /user/tokens/verify URL."
            textSize = 12f
            setTextColor(textSecondary)
            setPadding(0, dp(4f), 0, dp(10f))
        })

        credCard.addView(fieldLabel("Cloudflare Account ID", textPrimary))
        etAccountId = inputField("32-char Cloudflare Account ID", textPrimary, textSecondary, border, cardBg, secret = false)
        credCard.addView(etAccountId)
        credCard.addView(
            com.jarvis.assistant.ui.common.ApiKeyLinks.createLinkView(
                this, "Find Cloudflare Account ID ↗", com.jarvis.assistant.ui.common.ApiKeyLinks.CLOUDFLARE_DASH
            )
        )

        val tokenLabelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12f), 0, dp(4f))
        }
        tokenLabelRow.addView(TextView(this).apply {
            text = "Cloudflare Workers AI API Token"
            textSize = 12.5f
            typeface = JarvisFonts.medium
            setTextColor(textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        btnToggleToken = TextView(this).apply {
            text = "SHOW"
            textSize = 11.5f
            typeface = JarvisFonts.bold
            setTextColor(accent)
            minimumHeight = dp(48f)
            minimumWidth = dp(48f)
            gravity = Gravity.CENTER
            setOnClickListener {
                tokenVisible = !tokenVisible
                etApiToken.inputType = if (tokenVisible) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                etApiToken.setSelection(etApiToken.text?.length ?: 0)
                text = if (tokenVisible) "HIDE" else "SHOW"
            }
        }
        tokenLabelRow.addView(btnToggleToken)
        credCard.addView(tokenLabelRow)

        etApiToken = inputField("Workers AI API Bearer Token", textPrimary, textSecondary, border, cardBg, secret = true)
        credCard.addView(etApiToken)
        credCard.addView(
            com.jarvis.assistant.ui.common.ApiKeyLinks.createLinkView(
                this, "Get Cloudflare API Token ↗", com.jarvis.assistant.ui.common.ApiKeyLinks.CLOUDFLARE_TOKENS
            )
        )

        credCard.addView(fieldLabel("Secure HTTPS Backend Proxy URL (Optional)", textPrimary).apply { setPadding(0, dp(12f), 0, dp(4f)) })
        etProxyUrl = inputField("https://<project>.supabase.co/functions/v1/flux-proxy", textPrimary, textSecondary, border, cardBg, secret = false)
        credCard.addView(etProxyUrl)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14f), 0, 0)
        }
        val btnSave = actionButton("Save Vault", filled = true, accent = accent, secondary = secondary, textPrimary = textPrimary, border = border) {
            saveInputs(showToast = true)
        }
        btnTest = actionButton("Test Connection", filled = false, accent = accent, secondary = secondary, textPrimary = textPrimary, border = border) {
            saveInputs(showToast = false)
            runConnectionTest()
        }
        val btnClear = actionButton("Clear", filled = false, accent = ThemeManager.getThemeWarningColor(), secondary = secondary, textPrimary = ThemeManager.getThemeWarningColor(), border = border) {
            PremiumDialog.confirm(
                this,
                "CLOUDFLARE FLUX",
                "Clear saved credentials?",
                "Removes your Cloudflare Account ID, API Token, and proxy settings from encrypted storage.",
                "Clear",
                destructive = true
            ) {
                store.clearCredentials()
                store.proxyUrl = ""
                etAccountId.setText("")
                etApiToken.setText("")
                etProxyUrl.setText("")
                refreshStatusUi()
                Toast.makeText(this, "Cloudflare FLUX credentials cleared.", Toast.LENGTH_SHORT).show()
            }
        }
        btnRow.addView(btnSave, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(8f) })
        btnRow.addView(btnTest, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(8f) })
        btnRow.addView(btnClear, LinearLayout.LayoutParams(-2, dp(48f)))
        credCard.addView(btnRow)
        list.addView(credCard)

        // Model & Generation Parameters Card
        val modelCard = glassCard(accent, cardBg, border)
        modelCard.addView(sectionHeading("MODEL & QUALITY PARAMETERS", accent))

        tvSelectedModel = TextView(this).apply {
            textSize = 14f
            typeface = JarvisFonts.medium
            setTextColor(textPrimary)
            setPadding(0, dp(8f), 0, dp(4f))
        }
        modelCard.addView(tvSelectedModel)

        val pickModelBtn = actionButton("Select FLUX Model", filled = false, accent = accent, secondary = secondary, textPrimary = textPrimary, border = border) {
            showModelPicker()
        }
        modelCard.addView(pickModelBtn, LinearLayout.LayoutParams(-1, dp(48f)).apply { topMargin = dp(6f) })

        tvResolutionSummary = TextView(this).apply {
            textSize = 13f
            setTextColor(textSecondary)
            setPadding(0, dp(12f), 0, dp(4f))
        }
        modelCard.addView(tvResolutionSummary)

        val pickSizeBtn = actionButton("Configure Dimensions & Steps", filled = false, accent = accent, secondary = secondary, textPrimary = textPrimary, border = border) {
            showParamsDialog()
        }
        modelCard.addView(pickSizeBtn, LinearLayout.LayoutParams(-1, dp(48f)).apply { topMargin = dp(6f) })
        list.addView(modelCard)

        scroll.addView(list, ViewGroup.LayoutParams(-1, -2))
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        loadStoredValues()
        applyChrome(root, credCard, R.color.set_accent_ai, btnBack, title)
    }

    override fun onResume() {
        super.onResume()
        GlassBackdropView.refreshAll()
        refreshStatusUi()
    }

    private fun loadStoredValues() {
        etAccountId.setText(store.getAccountId())
        etApiToken.setText(store.getApiToken())
        etProxyUrl.setText(store.proxyUrl)
        refreshStatusUi()
    }

    private fun saveInputs(showToast: Boolean) {
        val acc = etAccountId.text?.toString().orEmpty().trim()
        val tok = etApiToken.text?.toString().orEmpty().trim()
        val proxy = etProxyUrl.text?.toString().orEmpty().trim()
        if (proxy.isNotEmpty() && !proxy.startsWith("https://", ignoreCase = true)) {
            Toast.makeText(this, "Proxy URL must start with https://", Toast.LENGTH_LONG).show()
            return
        }
        val savedCreds = store.saveCredentials(acc, tok)
        store.proxyUrl = proxy
        if (!savedCreds && (acc.isNotEmpty() || tok.isNotEmpty())) {
            Toast.makeText(this, "Encrypted Keystore storage is unavailable on this device.", Toast.LENGTH_LONG).show()
            return
        }
        refreshStatusUi()
        if (showToast) {
            Toast.makeText(this, "Cloudflare FLUX configuration saved securely.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun runConnectionTest() {
        btnTest.isEnabled = false
        btnTest.text = "Testing…"
        tvStatusDetail.text = "Verifying credentials with Cloudflare Workers AI…"
        lifecycleScope.launch {
            val status = client.testConnection(store.snapshot())
            store.saveTestStatus(status)
            btnTest.isEnabled = true
            btnTest.text = "Test Connection"
            refreshStatusUi(latestStatus = status)
            Toast.makeText(this@CloudflareFluxActivity, status.message, Toast.LENGTH_LONG).show()
        }
    }

    private fun refreshStatusUi(latestStatus: FluxConnectionStatus? = null) {
        val snap = store.snapshot()
        val spec = CloudflareFluxCatalog.specFor(snap.modelId)
        tvSelectedModel.text = "${spec.displayName}\n${spec.id} • ${spec.summary}"
        tvResolutionSummary.text = "Resolution: ${snap.width}×${snap.height}px • Diffusion Steps: ${snap.steps}" +
            (if (!spec.supportsDimensions) " (FLUX.1 schnell uses fixed 1024px output & JSON payload)" else " (FLUX.2 multipart payload)")

        val last = latestStatus ?: store.lastTestStatus()
        val accent = ThemeManager.getThemeAccentColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()

        when {
            !store.isVaultAvailable && !snap.usesProxy -> {
                tvStatusBadge.text = "VAULT UNAVAILABLE"
                tvStatusBadge.setTextColor(ChatThemeColors.onColor(warning))
                tvStatusBadge.background = ThemeManager.createDynamicBadgeDrawable(warning, warning, 10f, this)
                tvStatusDetail.text = "Android Keystore vault unavailable on this device."
            }
            !snap.isConfigured -> {
                tvStatusBadge.text = "NOT CONFIGURED"
                tvStatusBadge.setTextColor(ChatThemeColors.onColor(warning))
                tvStatusBadge.background = ThemeManager.createDynamicBadgeDrawable(warning, warning, 10f, this)
                tvStatusDetail.text = "Add your Cloudflare Account ID & Workers AI Token (or HTTPS Proxy URL) below to activate FLUX generation."
            }
            last != null && last.ok -> {
                val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(last.testedAtMs))
                tvStatusBadge.text = "✓ VERIFIED"
                tvStatusBadge.setTextColor(ChatThemeColors.onColor(success))
                tvStatusBadge.background = ThemeManager.createDynamicBadgeDrawable(success, success, 10f, this)
                tvStatusDetail.text = "${last.message} (checked $timeStr)"
            }
            last != null -> {
                tvStatusBadge.text = "AUTH / NET ERROR"
                tvStatusBadge.setTextColor(ChatThemeColors.onColor(warning))
                tvStatusBadge.background = ThemeManager.createDynamicBadgeDrawable(warning, warning, 10f, this)
                tvStatusDetail.text = last.message
            }
            else -> {
                tvStatusBadge.text = "CONFIGURED"
                tvStatusBadge.setTextColor(ChatThemeColors.onColor(accent))
                tvStatusBadge.background = ThemeManager.createDynamicBadgeDrawable(accent, accent, 10f, this)
                tvStatusDetail.text = if (snap.usesProxy) "Proxy URL configured. Tap Test Connection to verify."
                else "Credentials encrypted (${store.maskedToken()}). Tap Test Connection to verify."
            }
        }
    }

    private fun showModelPicker() {
        val models = CloudflareFluxCatalog.MODELS
        val currentIdx = models.indexOfFirst { it.id.equals(store.modelId, true) }.coerceAtLeast(0)
        PremiumDialog.choice(
            this,
            "WORKERS AI",
            "Select FLUX Engine",
            "FLUX.1 schnell uses JSON; FLUX.2 models use multipart/form-data with custom sizing.",
            models.map { "${it.displayName}\n${it.summary}" },
            currentIdx,
            instant = false,
            confirmLabel = "Apply"
        ) { idx ->
            val chosen = models[idx]
            store.modelId = chosen.id
            store.steps = chosen.defaultSteps
            refreshStatusUi()
        }
    }

    private fun showParamsDialog() {
        val d = PremiumDialog.create(this).eyebrow("GENERATION").title("Dimensions & Steps")
            .message("Select default output aspect/resolution and inference steps.")
        val dims = listOf(
            "1024 × 1024 (Square 1:1)" to (1024 to 1024),
            "1280 × 720 (Widescreen 16:9)" to (1280 to 720),
            "720 × 1280 (Portrait 9:16)" to (720 to 1280),
            "1152 × 896 (Editorial 4:3)" to (1152 to 896)
        )
        var pickedDim = dims.indexOfFirst { it.second.first == store.width && it.second.second == store.height }.coerceAtLeast(0)
        val spec = CloudflareFluxCatalog.specFor(store.modelId)
        val dimList = PremiumOptionList(this, d.palette, dims.map { it.first }, pickedDim) { pickedDim = it }
        val stepField = PremiumDialog.styledField(this, d.palette.accent1, "Steps (1..${spec.maxSteps})", store.steps.toString(), password = false)
        d.add(dimList.view)
            .add(PremiumDialog.fieldLabel(this, "Diffusion Steps (max ${spec.maxSteps})", d.palette.accent1))
            .add(stepField)
            .negative("Cancel")
            .positive("Save") {
                val (w, h) = dims[pickedDim].second
                store.width = w
                store.height = h
                val enteredSteps = stepField.text?.toString()?.trim()?.toIntOrNull() ?: spec.defaultSteps
                store.steps = enteredSteps.coerceIn(1, spec.maxSteps)
                refreshStatusUi()
                true
            }
            .show()
    }

    private fun glassCard(accent: Int, fill: Int, border: Int): LinearLayout {
        val lg = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
            background = ThemeManager.createDynamicCardDrawable(border, fill, 22f, 1.1f, this@CloudflareFluxActivity)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14f) }
        }
        return lg
    }

    private fun sectionHeading(label: String, accent: Int) = TextView(this).apply {
        text = label
        textSize = 11.5f
        typeface = JarvisFonts.bold
        letterSpacing = 0.08f
        setTextColor(accent)
    }

    private fun fieldLabel(label: String, color: Int) = TextView(this).apply {
        text = label
        textSize = 12.5f
        typeface = JarvisFonts.medium
        setTextColor(color)
        setPadding(0, dp(4f), 0, dp(4f))
    }

    private fun inputField(hintStr: String, textColor: Int, hintColor: Int, border: Int, fill: Int, secret: Boolean) = EditText(this).apply {
        hint = hintStr
        setTextColor(textColor)
        setHintTextColor(hintColor)
        textSize = 13.5f
        typeface = JarvisFonts.mono
        minHeight = dp(48f)
        setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
        inputType = if (secret) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        background = ThemeManager.createDynamicCardDrawable(border, ColorUtils.setAlphaComponent(fill, 210), 14f, 1f, context)
    }

    private fun actionButton(
        label: String,
        filled: Boolean,
        accent: Int,
        secondary: Int,
        textPrimary: Int,
        border: Int,
        onClick: () -> Unit
    ) = TextView(this).apply {
        text = label
        textSize = 13.5f
        typeface = JarvisFonts.bold
        gravity = Gravity.CENTER
        minHeight = dp(48f)
        minimumWidth = dp(48f)
        setPadding(dp(12f), 0, dp(12f), 0)
        background = if (filled) {
            ThemeManager.createDynamicBadgeDrawable(accent, secondary, 14f, this@CloudflareFluxActivity)
        } else {
            ThemeManager.createDynamicCardDrawable(border, ColorUtils.setAlphaComponent(accent, 22), 14f, 1f, this@CloudflareFluxActivity)
        }
        setTextColor(if (filled) ChatThemeColors.onColor(ColorUtils.blendARGB(accent, secondary, 0.5f)) else textPrimary)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            ViewSprings.pop(it, 0.94f, 1f)
            onClick()
        }
    }
}
