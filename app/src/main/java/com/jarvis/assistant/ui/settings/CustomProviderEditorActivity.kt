package com.jarvis.assistant.ui.settings

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.databinding.ActivityCustomProviderEditorBinding
import com.jarvis.assistant.provider.ActivationResult
import com.jarvis.assistant.provider.AuthMethod
import com.jarvis.assistant.provider.CapabilityPolicy
import com.jarvis.assistant.provider.DiscoveryOutcome
import com.jarvis.assistant.provider.FreeProviderCatalog
import com.jarvis.assistant.provider.FreeProviderPreset
import com.jarvis.assistant.provider.ModelInfo
import com.jarvis.assistant.provider.ProviderConfigManager
import com.jarvis.assistant.provider.ProviderErrorKind
import com.jarvis.assistant.provider.ProviderProfile
import com.jarvis.assistant.provider.ProviderProtocol
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.provider.ProviderUrl
import com.jarvis.assistant.provider.StepStatus
import com.jarvis.assistant.provider.Support
import com.jarvis.assistant.ui.glass.GlassMode
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Add / edit one custom AI provider: address, its own key, protocol, authentication, real model discovery,
 * compatibility check, connection test, save and activate. The key is held only in the field while typing and
 * in the encrypted vault after saving; it is never shown again in full.
 */
class CustomProviderEditorActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCustomProviderEditorBinding
    private val manager: ProviderConfigManager by lazy { ProviderRuntime.manager(applicationContext) }

    private var profileId: String = ""
    private var isNew = true
    private var models: List<ModelInfo> = emptyList()
    private var selectedId: String = ""
    private var chatModelId: String = ""
    private var sttSupport: Support = Support.UNKNOWN
    private var lastRefreshAt = 0L
    private var lastRefreshStatus = ""
    private var busy = false
    private val authMethods = AuthMethod.values().toList()
    private var activePreset: FreeProviderPreset? = null
    private var activePresetsSheet: BottomSheetDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        com.jarvis.assistant.util.ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityCustomProviderEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        com.jarvis.assistant.util.ThemeManager.applyDynamicBackground(binding.root); com.jarvis.assistant.ui.glass.LiquidGlass.installBackdrop(binding.root, withBase = true); com.jarvis.assistant.ui.glass.LiquidGlass.glassify(binding.root)

        binding.etEndpointKey.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        binding.spAuth.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, authMethods.map { it.label })
        binding.spAuth.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = refreshAuthFields()
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        val existing = intent.getStringExtra(EXTRA_PROFILE_ID)?.let { manager.profile(it) }
        if (existing != null) load(existing) else {
            profileId = manager.newId()
            binding.tvEditorTitle.text = "Add AI Provider"
            binding.btnDeleteProvider.visibility = View.GONE
            binding.tvKeyHint.text = if (manager.canStoreKeys) "The key is stored encrypted on this phone and sent only to this provider."
            else "Secure storage is unavailable on this device, so a key cannot be saved."
        }
        refreshAuthFields()
        setupFreeProviderSection(savedInstanceState)
        renderModels()
        refreshSummary()

        binding.btnEditorBack.setOnClickListener { finish() }
        binding.btnToggleAdvanced.setOnClickListener {
            val show = binding.groupAdvanced.visibility != View.VISIBLE
            binding.groupAdvanced.visibility = if (show) View.VISIBLE else View.GONE
            binding.btnToggleAdvanced.text = if (show) "Advanced settings ▴" else "Advanced settings ▾"
        }
        binding.rgProtocol.setOnCheckedChangeListener { _, checked ->
            if (isNew && checked == binding.rbGemini.id && currentAuth() == AuthMethod.BEARER) {
                binding.spAuth.setSelection(authMethods.indexOf(AuthMethod.X_GOOG_API_KEY))
            } else if (isNew && checked == binding.rbOpenAi.id && currentAuth() == AuthMethod.X_GOOG_API_KEY) {
                binding.spAuth.setSelection(authMethods.indexOf(AuthMethod.BEARER))
            }
        }
        val searchDebouncer = com.jarvis.assistant.ui.Debouncer(binding.etModelFilter)
        binding.etModelFilter.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = searchDebouncer.submit { renderModels() }
        })
        binding.btnFetchModels.setOnClickListener { fetchModels() }
        binding.btnUseManual.setOnClickListener { useManualModel() }
        binding.btnPickChatModel.setOnClickListener { pickChatModel() }
        binding.btnCheckCompat.setOnClickListener { checkCompatibility() }
        binding.btnTestProvider.setOnClickListener { testConnection() }
        binding.btnSaveProvider.setOnClickListener { save(activate = false) }
        binding.btnActivateProvider.setOnClickListener { save(activate = true) }
        binding.btnDeleteProvider.setOnClickListener { confirmDelete() }
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            renderFreeProviderBadgesAndChips()
            activePreset?.let { renderPresetGuide(it, animate = false) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ACTIVE_PRESET_ID, activePreset?.id)
    }

    override fun onDestroy() {
        activePresetsSheet?.dismiss()
        activePresetsSheet = null
        // Do not leave the typed key sitting in a view after the screen closes.
        if (::binding.isInitialized) binding.etEndpointKey.text?.clear()
        super.onDestroy()
    }

    // ------------------------------------------------------------------------------------------------------
    // Free provider presets & setup guides
    // ------------------------------------------------------------------------------------------------------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun contrastTextOn(bgColor: Int): Int {
        val opaqueBg = ColorUtils.setAlphaComponent(bgColor, 255)
        val primary = themeColor(R.attr.themeTextPrimary)
        val bg = themeColor(R.attr.themeBg)
        return if (ColorUtils.calculateContrast(primary, opaqueBg) >= ColorUtils.calculateContrast(bg, opaqueBg)) {
            primary
        } else {
            bg
        }
    }

    private fun setupFreeProviderSection(savedInstanceState: Bundle?) {
        binding.tvFreeProvidersCount.text = "${FreeProviderCatalog.all.size} FREE"
        binding.btnBrowseFreePresets.setOnClickListener { showFreeProvidersSheet() }
        binding.btnDismissPresetGuide.setOnClickListener { hidePresetGuide() }
        binding.btnOpenPresetKeyUrl.setOnClickListener {
            activePreset?.let { openExternalUrl(it.apiKeyUrl, "${it.name} API keys") }
        }
        binding.btnCopyPresetEndpoint.setOnClickListener {
            activePreset?.let {
                copyToClipboard(it.baseUrl, "${it.name} endpoint", "Copied ${it.name} Base URL.")
            }
        }
        binding.btnOpenPresetWebsite.setOnClickListener {
            activePreset?.let { openExternalUrl(it.websiteUrl, it.name) }
        }
        binding.btnApplyPresetFilter.setOnClickListener {
            val hint = activePreset?.modelFilterHint.orEmpty()
            if (hint.isNotBlank()) {
                binding.etModelFilter.setText(hint)
                binding.editorScrollView.post {
                    try {
                        val rect = android.graphics.Rect()
                        binding.etModelFilter.getDrawingRect(rect)
                        binding.editorScrollView.offsetDescendantRectToMyCoords(binding.etModelFilter, rect)
                        binding.editorScrollView.smoothScrollTo(0, (rect.top - dp(24)).coerceAtLeast(0))
                        binding.etModelFilter.requestFocus()
                    } catch (_: IllegalArgumentException) {
                        // Ignore if view hierarchy changed during scroll.
                    }
                }
                val msg = if (models.isEmpty()) {
                    "Filter set to \"$hint\". Fetch models first to see matching free models."
                } else {
                    "Showing models matching \"$hint\"."
                }
                snack(msg)
            }
        }

        val matchedExisting = if (!isNew) FreeProviderCatalog.byBaseUrl(binding.etBaseUrl.text?.toString()) else null
        if (!isNew) {
            binding.hsvPresetQuickPicks.visibility = View.GONE
            binding.tvFreeProvidersSubtitle.text =
                "Need an API key link or setup steps? View the guide below or switch to another free provider."
            binding.btnBrowseFreePresets.text = "Browse free providers (${FreeProviderCatalog.all.size})"
            if (matchedExisting != null) {
                binding.btnShowMatchedPresetGuide.visibility = View.VISIBLE
                binding.btnShowMatchedPresetGuide.text = "View ${matchedExisting.name} API key & setup steps"
                binding.btnShowMatchedPresetGuide.setOnClickListener {
                    activePreset = matchedExisting
                    renderPresetGuide(matchedExisting, animate = true)
                }
            } else {
                binding.btnShowMatchedPresetGuide.visibility = View.GONE
            }
        } else {
            binding.hsvPresetQuickPicks.visibility = View.VISIBLE
            binding.btnBrowseFreePresets.text = "Browse all free providers (${FreeProviderCatalog.all.size})"
            binding.btnShowMatchedPresetGuide.visibility = View.GONE
        }

        renderFreeProviderBadgesAndChips()

        val restoredId = savedInstanceState?.getString(STATE_ACTIVE_PRESET_ID)
        val requestedPresetId = intent.getStringExtra(EXTRA_PRESET_ID)
        val initialPreset = FreeProviderCatalog.byId(restoredId) ?: FreeProviderCatalog.byId(requestedPresetId)
        if (initialPreset != null) {
            activePreset = initialPreset
            if (restoredId == null && requestedPresetId != null && isNew) {
                applyPreset(initialPreset, showFeedback = false)
            } else {
                renderPresetGuide(initialPreset, animate = false)
            }
        }

        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_OPEN_PRESETS, false) && initialPreset == null) {
            binding.root.post { if (!isFinishing && !isDestroyed) showFreeProvidersSheet() }
        }
    }

    private fun renderFreeProviderBadgesAndChips() {
        val accent = ThemeManager.getThemeAccentColor()
        val border = themeColor(R.attr.themeCardBorder)
        val textPrimary = themeColor(R.attr.themeTextPrimary)
        val chipBg = ColorUtils.setAlphaComponent(accent, 22)

        binding.tvFreeProvidersCount.background = ThemeManager.createDynamicCardDrawable(
            strokeColor = ColorUtils.setAlphaComponent(accent, 110),
            fillColor = chipBg,
            cornerRadiusDp = 12f,
            strokeWidthDp = 1f,
            context = this
        )
        binding.tvFreeProvidersCount.setTextColor(accent)

        if (binding.hsvPresetQuickPicks.visibility != View.VISIBLE) return
        val rail = binding.llPresetQuickPicks
        rail.removeAllViews()

        val featured = FreeProviderCatalog.featured()
        featured.forEachIndexed { index, preset ->
            val selected = activePreset?.id == preset.id
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                isClickable = true
                isFocusable = true
                contentDescription = "Apply ${preset.name} preset. ${preset.tierBadge}"
                background = ThemeManager.createDynamicCardDrawable(
                    strokeColor = if (selected) accent else border,
                    fillColor = if (selected) ColorUtils.setAlphaComponent(accent, 38) else chipBg,
                    cornerRadiusDp = 16f,
                    strokeWidthDp = if (selected) 1.5f else 1f,
                    context = this@CustomProviderEditorActivity
                )
                setOnClickListener { onPresetChosen(preset) }
            }
            chip.addView(TextView(this).apply {
                text = if (index == 0) "★ ${preset.name}" else preset.name
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (selected) accent else textPrimary)
            })
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(8)
            }
            rail.addView(chip, lp)
        }

        val moreChip = TextView(this).apply {
            text = "All ${FreeProviderCatalog.all.size} →"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setTextColor(accent)
            isClickable = true
            isFocusable = true
            contentDescription = "Browse all ${FreeProviderCatalog.all.size} free providers"
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = accent,
                fillColor = ColorUtils.setAlphaComponent(accent, 14),
                cornerRadiusDp = 16f,
                strokeWidthDp = 1f,
                context = this@CustomProviderEditorActivity
            )
            setOnClickListener { showFreeProvidersSheet() }
        }
        rail.addView(moreChip)
    }

    private fun onPresetChosen(preset: FreeProviderPreset) {
        val currentBase = binding.etBaseUrl.text?.toString()?.trim().orEmpty()
        val normalizedCurrent = (ProviderUrl.validateBase(currentBase) as? ProviderUrl.Check.Ok)?.url ?: currentBase
        val sameUrl = normalizedCurrent.equals(preset.baseUrl, ignoreCase = true)
        val shouldConfirm = (!isNew && !sameUrl) ||
            (currentBase.isNotBlank() && !sameUrl && FreeProviderCatalog.byBaseUrl(currentBase) == null)
        if (shouldConfirm) {
            MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
                .setTitle("Use ${preset.name}?")
                .setMessage(
                    "This replaces the provider name, Base URL, protocol, and authentication method with ${preset.name}'s settings.\n\n" +
                        "Your API key field is left untouched."
                )
                .setPositiveButton("Apply preset") { _, _ -> applyPreset(preset, showFeedback = true) }
                .setNegativeButton("Cancel", null)
                .create().also { com.jarvis.assistant.ui.glass.LiquidGlass.styleDialog(it) }.show()
        } else {
            applyPreset(preset, showFeedback = true)
        }
    }

    private fun applyPreset(preset: FreeProviderPreset, showFeedback: Boolean) {
        activePreset = preset
        binding.etProvName.setText(preset.name)
        binding.etBaseUrl.setText(preset.baseUrl)
        if (preset.protocol == ProviderProtocol.GEMINI) {
            binding.rbGemini.isChecked = true
        } else {
            binding.rbOpenAi.isChecked = true
        }
        val authIndex = authMethods.indexOf(preset.authMethod).coerceAtLeast(0)
        binding.spAuth.setSelection(authIndex)
        refreshAuthFields()

        if (isNew) {
            binding.tvKeyHint.text = if (!manager.canStoreKeys) {
                "Secure storage is unavailable on this device, so a key cannot be saved."
            } else if (preset.keyPrefixHint.isNotBlank()) {
                "Expected key format: ${preset.keyPrefixHint} · Stored encrypted on this phone and sent only to this provider."
            } else {
                "The key is stored encrypted on this phone and sent only to this provider."
            }
        }

        renderFreeProviderBadgesAndChips()
        renderPresetGuide(preset, animate = true)
        refreshSummary()

        if (showFeedback) {
            val message = if (preset.requiresBaseUrlEdit) {
                "Applied ${preset.name}. Replace YOUR_ACCOUNT_ID in Base URL with your Account ID."
            } else {
                "Applied ${preset.name}. Follow the steps above to get your free API key."
            }
            snack(message)
        }
    }

    private fun renderPresetGuide(preset: FreeProviderPreset, animate: Boolean) {
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val warning = ThemeManager.getThemeWarningColor()
        val border = themeColor(R.attr.themeCardBorder)
        val textPrimary = themeColor(R.attr.themeTextPrimary)
        val textSecondary = themeColor(R.attr.themeTextSecondary)

        binding.cardSelectedPresetGuide.background = ThemeManager.createDynamicCardDrawable(
            strokeColor = ColorUtils.setAlphaComponent(accent, 130),
            fillColor = ColorUtils.setAlphaComponent(accent, 16),
            cornerRadiusDp = 16f,
            strokeWidthDp = 1.25f,
            context = this
        )
        binding.tvPresetGuideTitle.text = preset.name
        binding.tvPresetGuideBadge.text = preset.tierBadge
        val badgeBg = ThemeManager.createDynamicBadgeDrawable(
            startColor = accent,
            endColor = secondary,
            cornerRadiusDp = 10f,
            context = this
        )
        binding.tvPresetGuideBadge.background = badgeBg
        binding.tvPresetGuideBadge.setTextColor(contrastTextOn(accent))

        binding.tvPresetGuideAllowance.text = preset.freeAllowance
        binding.tvPresetGuideEndpoint.text = "Endpoint: ${preset.baseUrl}"
        binding.tvPresetGuideEndpoint.background = ThemeManager.createDynamicCardDrawable(
            strokeColor = border,
            fillColor = ColorUtils.setAlphaComponent(themeColor(R.attr.themeCardBg), 180),
            cornerRadiusDp = 10f,
            strokeWidthDp = 1f,
            context = this
        )

        if (preset.requiresBaseUrlEdit) {
            binding.tvPresetGuideWarning.visibility = View.VISIBLE
            binding.tvPresetGuideWarning.text =
                "Action required: Replace YOUR_ACCOUNT_ID in the Base URL field below with your real account ID before fetching models."
            binding.tvPresetGuideWarning.background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ColorUtils.setAlphaComponent(warning, 160),
                fillColor = ColorUtils.setAlphaComponent(warning, 26),
                cornerRadiusDp = 10f,
                strokeWidthDp = 1f,
                context = this
            )
        } else {
            binding.tvPresetGuideWarning.visibility = View.GONE
        }

        binding.btnOpenPresetKeyUrl.text = "Get ${preset.name} API key ↗"

        val stepsContainer = binding.llPresetSteps
        stepsContainer.removeAllViews()
        preset.steps.forEachIndexed { index, stepText ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(0, dp(4), 0, dp(4))
            }
            val numBadge = TextView(this).apply {
                text = (index + 1).toString()
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(contrastTextOn(accent))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accent)
                }
            }
            row.addView(numBadge, LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                marginEnd = dp(10)
                topMargin = dp(1)
            })
            row.addView(TextView(this).apply {
                text = stepText
                textSize = 12.5f
                setTextColor(textPrimary)
                setLineSpacing(dp(2).toFloat(), 1f)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            stepsContainer.addView(row)
        }

        if (preset.modelFilterHint.isNotBlank()) {
            binding.btnApplyPresetFilter.visibility = View.VISIBLE
            binding.btnApplyPresetFilter.text = "Set model filter to \"${preset.modelFilterHint}\""
        } else {
            binding.btnApplyPresetFilter.visibility = View.GONE
        }

        if (preset.tip.isNotBlank()) {
            binding.tvPresetGuideTip.visibility = View.VISIBLE
            binding.tvPresetGuideTip.text = "Note: ${preset.tip}"
            binding.tvPresetGuideTip.setTextColor(textSecondary)
            binding.tvPresetGuideTip.background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ColorUtils.setAlphaComponent(warning, 100),
                fillColor = ColorUtils.setAlphaComponent(warning, 18),
                cornerRadiusDp = 10f,
                strokeWidthDp = 1f,
                context = this
            )
        } else {
            binding.tvPresetGuideTip.visibility = View.GONE
        }

        val guide = binding.cardSelectedPresetGuide
        val wasHidden = guide.visibility != View.VISIBLE
        guide.visibility = View.VISIBLE
        if (animate && wasHidden) {
            guide.alpha = 0f
            guide.translationY = dp(8).toFloat()
            guide.scaleX = 0.98f
            guide.scaleY = 0.98f
            guide.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        } else {
            guide.alpha = 1f
            guide.translationY = 0f
            guide.scaleX = 1f
            guide.scaleY = 1f
        }
    }

    private fun hidePresetGuide() {
        activePreset = null
        binding.cardSelectedPresetGuide.animate().cancel()
        binding.cardSelectedPresetGuide.visibility = View.GONE
        renderFreeProviderBadgesAndChips()
    }

    private fun showFreeProvidersSheet() {
        activePresetsSheet?.dismiss()
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_Jarvis_BottomSheet)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val prefs = JarvisApp.instance.preferences
        val light = ThemeManager.isCurrentThemeLight()
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val baseBg = ThemeManager.getThemeBgColor(ThemeManager.liveThemeKey(), prefs.customThemeColor)
        val surface = GlassMode.attrColor(this, R.attr.themeSurface, baseBg)
        val border = GlassMode.attrColor(this, R.attr.themeCardBorder, ColorUtils.setAlphaComponent(accent, 90))
        val textPrimary = themeColor(R.attr.themeTextPrimary)
        val textSecondary = themeColor(R.attr.themeTextSecondary)
        val textMuted = themeColor(R.attr.themeTextMuted)
        val sheetBg = ColorUtils.compositeColors(
            ColorUtils.setAlphaComponent(surface, if (light) 244 else 232),
            baseBg
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(20))
            background = GradientDrawable().apply {
                setColor(sheetBg)
                val r = dp(28).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke(dp(1), border)
            }
        }

        // Handle bar
        val handle = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(ColorUtils.setAlphaComponent(textMuted, 120))
            }
        }
        root.addView(handle, LinearLayout.LayoutParams(dp(42), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(12)
        })

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "Free AI Providers"
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textPrimary)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(this).apply {
            text = "✕"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(textMuted)
            isClickable = true
            isFocusable = true
            contentDescription = "Close provider list"
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(header)

        root.addView(TextView(this).apply {
            text = "Verified endpoints with free tiers, API key links, and step-by-step setup guides. Free limits are set by each provider."
            textSize = 12.5f
            setTextColor(textSecondary)
            setPadding(0, 0, 0, dp(12))
        })

        // Search input
        val searchTil = TextInputLayout(this).apply {
            hint = "Search (e.g. Token Harbor, NVIDIA, Groq, DeepSeek)"
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setBoxCornerRadii(dp(12).toFloat(), dp(12).toFloat(), dp(12).toFloat(), dp(12).toFloat())
            boxStrokeColor = accent
        }
        val searchEt = TextInputEditText(this).apply {
            isSingleLine = true
            textSize = 14f
            setTextColor(textPrimary)
            minimumHeight = dp(48)
        }
        searchTil.addView(searchEt)
        root.addView(searchTil, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(12)
        })

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val scroll = ScrollView(this).apply {
            isNestedScrollingEnabled = true
            isVerticalScrollBarEnabled = false
            addView(listContainer)
        }
        val maxScrollHeight = (resources.displayMetrics.heightPixels * 0.62f).toInt().coerceAtLeast(dp(260))
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            maxScrollHeight
        ))

        fun populate(query: String) {
            listContainer.removeAllViews()
            val results = FreeProviderCatalog.search(query)
            if (results.isEmpty()) {
                listContainer.addView(TextView(this).apply {
                    text = "No free provider matches \"$query\"."
                    textSize = 13f
                    setTextColor(textMuted)
                    setPadding(dp(8), dp(20), dp(8), dp(20))
                    gravity = Gravity.CENTER
                })
                return
            }
            results.forEach { preset ->
                val isSelected = activePreset?.id == preset.id
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    isClickable = true
                    isFocusable = true
                    background = ThemeManager.createDynamicCardDrawable(
                        strokeColor = if (isSelected) accent else border,
                        fillColor = if (isSelected) ColorUtils.setAlphaComponent(accent, 30)
                        else ColorUtils.setAlphaComponent(themeColor(R.attr.themeCardBg), if (light) 210 else 140),
                        cornerRadiusDp = 16f,
                        strokeWidthDp = if (isSelected) 1.5f else 1f,
                        context = this@CustomProviderEditorActivity
                    )
                    contentDescription = "${preset.name}. ${preset.tierBadge}. ${preset.tagline}"
                    setOnClickListener {
                        dialog.dismiss()
                        onPresetChosen(preset)
                    }
                }

                val topRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                topRow.addView(TextView(this).apply {
                    text = if (preset.id == "token_harbor") "★ ${preset.name}" else preset.name
                    textSize = 15f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(textPrimary)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                })
                topRow.addView(TextView(this).apply {
                    text = preset.tierBadge
                    textSize = 10f
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(8), dp(3), dp(8), dp(3))
                    background = ThemeManager.createDynamicBadgeDrawable(
                        startColor = accent,
                        endColor = secondary,
                        cornerRadiusDp = 10f,
                        context = this@CustomProviderEditorActivity
                    )
                    setTextColor(contrastTextOn(accent))
                })
                card.addView(topRow)

                card.addView(TextView(this).apply {
                    text = preset.tagline
                    textSize = 12.5f
                    setTextColor(accent)
                    setPadding(0, dp(3), 0, 0)
                })

                card.addView(TextView(this).apply {
                    text = preset.freeAllowance
                    textSize = 12f
                    setTextColor(textSecondary)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(0, dp(5), 0, 0)
                })

                val metaRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8), 0, 0)
                }
                metaRow.addView(TextView(this).apply {
                    val protocolShort = if (preset.protocol == ProviderProtocol.GEMINI) "Gemini Live" else "OpenAI-compat"
                    val extra = if (preset.requiresBaseUrlEdit) " · Edit Account ID" else ""
                    text = (if (preset.noCardRequired) "No card · " else "") + protocolShort + extra
                    textSize = 11f
                    setTextColor(if (preset.requiresBaseUrlEdit) warning else success)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                metaRow.addView(TextView(this).apply {
                    text = "Use & guide →"
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(accent)
                })
                card.addView(metaRow)

                listContainer.addView(card, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(10)
                })
            }
        }

        populate("")
        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = populate(s?.toString().orEmpty())
        })

        dialog.setContentView(root)
        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            bottomSheet?.background = null
            dialog.behavior.skipCollapsed = true
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.setOnDismissListener {
            if (activePresetsSheet === dialog) activePresetsSheet = null
        }
        activePresetsSheet = dialog
        dialog.show()
    }

    private fun openExternalUrl(rawUrl: String, label: String) {
        if (!rawUrl.startsWith("https://", ignoreCase = true)) {
            snack("Blocked non-HTTPS link for $label.")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(rawUrl))
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Snackbar.make(binding.root, "No browser found to open $label.", Snackbar.LENGTH_LONG)
                .setAction("Copy link") { copyToClipboard(rawUrl, label, "Copied $label link.") }
                .show()
        } catch (_: Exception) {
            Snackbar.make(binding.root, "Couldn't open $label.", Snackbar.LENGTH_LONG)
                .setAction("Copy link") { copyToClipboard(rawUrl, label, "Copied $label link.") }
                .show()
        }
    }

    private fun copyToClipboard(value: String, label: String, message: String) {
        try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
            snack(message)
        } catch (_: Exception) {
            snack("Couldn't copy to clipboard.")
        }
    }

    // ------------------------------------------------------------------------------------------------------

    private fun load(p: ProviderProfile) {
        isNew = false
        profileId = p.id
        binding.tvEditorTitle.text = "Edit AI Provider"
        binding.etProvName.setText(p.name)
        binding.etBaseUrl.setText(p.baseUrl)
        if (p.protocol == ProviderProtocol.GEMINI) binding.rbGemini.isChecked = true else binding.rbOpenAi.isChecked = true
        binding.spAuth.setSelection(authMethods.indexOf(p.authMethod).coerceAtLeast(0))
        binding.etAuthName.setText(p.authName)
        binding.etDiscoveryPath.setText(p.discoveryPath)
        binding.etRealtimeUrl.setText(p.realtimeUrl)
        binding.etSttModel.setText(p.sttModelId)
        binding.etTemperature.setText(p.settings[ProviderProfile.SETTING_TEMPERATURE].orEmpty())
        binding.etMaxTokens.setText(p.settings[ProviderProfile.SETTING_MAX_TOKENS].orEmpty())
        binding.etExtraHeaders.setText(p.settings[ProviderProfile.SETTING_EXTRA_HEADERS].orEmpty())
        models = p.models
        selectedId = p.selectedModelId
        chatModelId = p.chatModelId
        sttSupport = p.sttSupport
        lastRefreshAt = p.lastRefreshAt
        lastRefreshStatus = p.lastRefreshStatus
        val hint = manager.keyHint(p.id)
        binding.tvKeyHint.text = if (hint.isNotEmpty()) "Saved key: $hint. Leave the field empty to keep it, or type a new key to replace it."
        else "No key is saved for this provider yet."
        if (lastRefreshAt > 0) {
            binding.tvModelStatus.text = "Last refresh: ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(lastRefreshAt))} · $lastRefreshStatus"
        }
        if (models.isNotEmpty() || p.advancedUsed()) binding.btnToggleAdvanced.performClick()
    }

    private fun ProviderProfile.advancedUsed() =
        discoveryPath.isNotBlank() || realtimeUrl.isNotBlank() || sttModelId.isNotBlank() || settings.isNotEmpty()

    private fun currentAuth(): AuthMethod = authMethods.getOrElse(binding.spAuth.selectedItemPosition) { AuthMethod.BEARER }

    private fun refreshAuthFields() {
        val auth = currentAuth()
        binding.tilAuthName.visibility = if (auth.needsName) View.VISIBLE else View.GONE
        binding.tilAuthName.hint = if (auth == AuthMethod.QUERY_PARAM) "Query parameter name (e.g. key)" else "Header name (e.g. X-Api-Token)"
        binding.etEndpointKey.isEnabled = auth != AuthMethod.NONE
    }

    private fun draft(): ProviderProfile {
        val rawBase = binding.etBaseUrl.text?.toString()?.trim().orEmpty()
        val base = (ProviderUrl.validateBase(rawBase) as? ProviderUrl.Check.Ok)?.url ?: rawBase
        val settings = LinkedHashMap<String, String>()
        binding.etTemperature.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { settings[ProviderProfile.SETTING_TEMPERATURE] = it }
        binding.etMaxTokens.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { settings[ProviderProfile.SETTING_MAX_TOKENS] = it }
        binding.etExtraHeaders.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { settings[ProviderProfile.SETTING_EXTRA_HEADERS] = it }
        return ProviderProfile(
            id = profileId,
            name = binding.etProvName.text?.toString()?.trim().orEmpty(),
            baseUrl = base,
            protocol = if (binding.rbGemini.isChecked) ProviderProtocol.GEMINI else ProviderProtocol.OPENAI_COMPATIBLE,
            authMethod = currentAuth(),
            authName = if (currentAuth().needsName) binding.etAuthName.text?.toString()?.trim().orEmpty() else "",
            discoveryPath = binding.etDiscoveryPath.text?.toString()?.trim().orEmpty(),
            realtimeUrl = binding.etRealtimeUrl.text?.toString()?.trim().orEmpty(),
            models = models,
            selectedModelId = selectedId,
            chatModelId = chatModelId,
            sttModelId = binding.etSttModel.text?.toString()?.trim().orEmpty(),
            sttSupport = sttSupport,
            lastRefreshAt = lastRefreshAt,
            lastRefreshStatus = lastRefreshStatus,
            settings = settings
        )
    }

    private fun typedKey(): String? = binding.etEndpointKey.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    private fun setBusy(value: Boolean) {
        busy = value
        listOf(
            binding.btnFetchModels, binding.btnCheckCompat, binding.btnTestProvider,
            binding.btnSaveProvider, binding.btnActivateProvider, binding.btnDeleteProvider
        ).forEach { it.isEnabled = !value }
    }

    private fun snack(text: String) = Snackbar.make(binding.root, text, Snackbar.LENGTH_LONG).show()

    // ------------------------------------------------------------------------------------------------------
    // Models
    // ------------------------------------------------------------------------------------------------------

    private fun fetchModels() {
        if (busy) return
        val d = draft()
        manager.validate(d)?.let { binding.tvModelStatus.text = it; return }
        setBusy(true)
        binding.tvModelStatus.text = "Contacting ${d.displayName}…"
        lifecycleScope.launch {
            try {
                when (val outcome = manager.fetchModels(d, typedKey())) {
                    is DiscoveryOutcome.Success -> {
                        models = outcome.models
                        lastRefreshAt = System.currentTimeMillis()
                        lastRefreshStatus = "${models.size} models"
                        if (selectedId.isNotBlank() && models.none { it.id == selectedId }) {
                            val old = selectedId
                            selectedId = ""
                            binding.tvModelStatus.text = "\"$old\" is not in the refreshed list. Choose a model."
                        } else {
                            binding.tvModelStatus.text = "${models.size} models found" +
                                (if (outcome.truncated) " (list was very long and was cut off; filter or type an ID)" else "") +
                                " · refreshed just now"
                        }
                        renderModels()
                        refreshSummary()
                    }
                    is DiscoveryOutcome.Failure -> {
                        val e = outcome.error
                        lastRefreshStatus = "Failed"
                        binding.tvModelStatus.text = e.message +
                            if (e.kind == ProviderErrorKind.DISCOVERY_UNSUPPORTED || e.kind == ProviderErrorKind.NO_MODELS)
                                "\nYou can type a model ID below; it will be labelled manual."
                            else ""
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.tvModelStatus.text = "Something went wrong while fetching models (${e.javaClass.simpleName})."
            } finally {
                setBusy(false)
            }
        }
    }

    private fun badgeText(m: ModelInfo): String = CapabilityPolicy.badges(m).joinToString(" · ") { (cap, support) ->
        cap.label + when (support) { Support.YES -> " ✓"; Support.NO -> " ✗"; Support.UNKNOWN -> " ?" }
    }

    private fun renderModels() {
        val container = binding.llModels
        container.removeAllViews()
        val filter = binding.etModelFilter.text?.toString()?.trim().orEmpty()
        val shown = models.filter { filter.isEmpty() || it.id.contains(filter, true) || it.displayName.contains(filter, true) }
        if (models.isEmpty()) {
            container.addView(note("No models yet. Tap \"Fetch / refresh models\"."))
            return
        }
        val limit = 150
        shown.take(limit).forEach { m -> container.addView(modelRow(m)) }
        if (shown.size > limit) container.addView(note("Showing $limit of ${shown.size}. Type in the filter to narrow the list."))
        if (shown.isEmpty()) container.addView(note("No model matches \"$filter\"."))
    }

    private fun note(text: String) = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(themeColor(com.jarvis.assistant.R.attr.themeTextMuted))
        setPadding(0, 8, 0, 8)
    }

    private fun themeColor(attr: Int): Int {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return tv.data
    }

    private fun modelRow(m: ModelInfo): View {
        val selected = m.id == selectedId
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 14, 12, 14)
            isClickable = true
            isFocusable = true
            gravity = Gravity.START
            contentDescription = "${m.id}. ${badgeText(m)}" + if (selected) ". Selected" else ""
            alpha = if (selected) 1f else 0.92f
            if (selected) setBackgroundColor(themeColor(com.jarvis.assistant.R.attr.themeAccent) and 0x00FFFFFF or 0x22000000)
            setOnClickListener {
                selectedId = m.id
                renderModels()
                refreshSummary()
            }
        }
        row.addView(TextView(this).apply {
            text = (if (selected) "● " else "○ ") + m.label + if (m.manual) "  (manual)" else ""
            textSize = 14f
            setTextColor(themeColor(com.jarvis.assistant.R.attr.themeTextPrimary))
        })
        row.addView(TextView(this).apply {
            text = badgeText(m) + (if (m.contextWindow > 0) " · ${m.contextWindow / 1000}k ctx" else "")
            textSize = 11f
            setTextColor(themeColor(com.jarvis.assistant.R.attr.themeTextMuted))
        })
        return row
    }

    private fun useManualModel() {
        val id = binding.etManualModel.text?.toString()?.trim().orEmpty()
        if (id.isEmpty() || id.any { it.isWhitespace() } || id.length > 200) {
            snack("Enter a model ID without spaces.")
            return
        }
        if (models.none { it.id == id }) models = models + ModelInfo(id = id, manual = true)
        selectedId = id
        binding.etManualModel.setText("")
        renderModels()
        refreshSummary()
    }

    private fun pickChatModel() {
        if (models.isEmpty() && selectedId.isBlank()) { snack("Fetch or enter a model first."); return }
        val ids = (listOf("") + models.map { it.id }).take(301)
        val labels = ids.map { if (it.isEmpty()) "Same model as voice" else it }.toTypedArray()
        MaterialAlertDialogBuilder(this, com.jarvis.assistant.R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Model for ChatBox")
            .setSingleChoiceItems(labels, ids.indexOf(chatModelId).coerceAtLeast(0)) { dialog, which ->
                chatModelId = ids[which]
                dialog.dismiss()
                refreshSummary()
            }
            .setNegativeButton("Cancel", null)
            .create().also { com.jarvis.assistant.ui.glass.LiquidGlass.styleDialog(it) }.show()
    }

    private fun refreshSummary() {
        val d = draft()
        val model = d.selectedModel
        binding.tvSelectedSummary.text = if (model == null) "No model selected yet." else
            "Voice model: ${model.id}\n" + CapabilityPolicy.summary(d, model) + "\n" + CapabilityPolicy.voice(d, model).reason
        binding.tvChatModel.text = "ChatBox model: " + (if (chatModelId.isBlank()) "same as voice model" else chatModelId)
    }

    // ------------------------------------------------------------------------------------------------------
    // Compatibility and test
    // ------------------------------------------------------------------------------------------------------

    private fun requireModel(): Boolean {
        if (selectedId.isBlank()) { snack("Choose a model first."); return false }
        return true
    }

    private fun checkCompatibility() {
        if (busy || !requireModel()) return
        val d = draft()
        manager.validate(d)?.let { binding.tvCompat.text = it; return }
        setBusy(true)
        binding.tvCompat.text = "Checking what ${d.selectedModelId} really supports…"
        lifecycleScope.launch {
            try {
                val report = manager.checkCompatibility(d, typedKey(), d.selectedModelId, force = true)
                report.abort?.let { binding.tvCompat.text = it.message; return@launch }
                models = models.map { if (it.id == report.model.id) report.model else it }
                    .let { list -> if (list.none { it.id == report.model.id }) list + report.model.copy(manual = true) else list }
                report.sttSupport?.let { sttSupport = it }
                renderModels()
                refreshSummary()
                binding.tvCompat.text = buildString {
                    report.steps.forEach { step ->
                        val mark = when (step.result.support) { Support.YES -> "✓"; Support.NO -> "✗"; Support.UNKNOWN -> "?" }
                        append(mark).append(' ').append(step.capability.label)
                        if (step.result.note.isNotBlank()) append(" — ").append(step.result.note)
                        append('\n')
                    }
                    if (report.sttNote.isNotBlank()) append("Speech-to-text: ").append(report.sttNote).append('\n')
                    append("Results are saved with the provider when you tap Save.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.tvCompat.text = "The check could not finish (${e.javaClass.simpleName})."
            } finally {
                setBusy(false)
            }
        }
    }

    private fun testConnection() {
        if (busy) return
        val d = draft()
        manager.validate(d)?.let { binding.tvTestResult.text = it; return }
        setBusy(true)
        binding.tvTestResult.text = "Testing ${d.displayName}…"
        lifecycleScope.launch {
            try {
                val report = manager.testConnection(d, typedKey(), d.selectedModelId)
                report.models?.let { found ->
                    if (models.isEmpty()) { models = found; lastRefreshAt = System.currentTimeMillis(); lastRefreshStatus = "${found.size} models"; renderModels() }
                }
                binding.tvTestResult.text = (if (report.ok) "✓ " else "✗ ") + report.summary + "\n" +
                    report.steps.joinToString("\n") {
                        val mark = when (it.status) { StepStatus.PASS -> "✓"; StepStatus.WARN -> "!"; StepStatus.FAIL -> "✗"; StepStatus.SKIPPED -> "–" }
                        "$mark ${it.title}: ${it.detail}"
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                binding.tvTestResult.text = "The test could not finish (${e.javaClass.simpleName})."
            } finally {
                setBusy(false)
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------
    // Save / activate / delete
    // ------------------------------------------------------------------------------------------------------

    private fun save(activate: Boolean) {
        if (busy) return
        val d = draft()
        if (activate && d.selectedModelId.isBlank()) { snack("Choose a model before activating."); return }
        val problem = manager.save(d, typedKey())
        if (problem != null) { snack(problem); return }
        binding.etEndpointKey.text?.clear()
        isNew = false
        val wasActive = manager.activeProfile()?.id == d.id
        if (!activate) {
            if (wasActive) JarvisConversationService.restartSession()
            snack("Saved.")
            load(manager.profile(d.id) ?: d)
            return
        }
        setBusy(true)
        lifecycleScope.launch {
            try {
                when (val result = manager.activate(d.id)) {
                    is ActivationResult.Activated -> {
                        JarvisConversationService.clearLiveError()
                        JarvisConversationService.restartSession()
                        android.widget.Toast.makeText(
                            applicationContext,
                            "${result.profile.displayName} is now active" + (result.warning?.let { ". $it" } ?: "."),
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                        finish()
                    }
                    is ActivationResult.Rejected -> snack("Saved, but not activated: ${result.reason}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack("Activation failed (${e.javaClass.simpleName}). The previous setup is unchanged.")
            } finally {
                setBusy(false)
            }
        }
    }

    private fun confirmDelete() {
        val p = manager.profile(profileId) ?: run { finish(); return }
        MaterialAlertDialogBuilder(this, com.jarvis.assistant.R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Delete ${p.displayName}?")
            .setMessage("This removes the provider and its saved key from this phone. Your Google Gemini and Groq settings are not touched." +
                if (manager.activeProfile()?.id == p.id) "\n\nThis provider is active; JARVIS will return to its built-in engines." else "")
            .setPositiveButton("Delete") { _, _ ->
                val wasActive = manager.delete(p.id)
                if (wasActive) JarvisConversationService.restartSession()
                finish()
            }
            .setNegativeButton("Cancel", null)
            .create().also { com.jarvis.assistant.ui.glass.LiquidGlass.styleDialog(it) }.show()
    }

    companion object {
        const val EXTRA_PROFILE_ID = "provider_id"
        const val EXTRA_OPEN_PRESETS = "open_free_presets"
        const val EXTRA_PRESET_ID = "preset_id"
        private const val STATE_ACTIVE_PRESET_ID = "active_preset_id"
    }
}
