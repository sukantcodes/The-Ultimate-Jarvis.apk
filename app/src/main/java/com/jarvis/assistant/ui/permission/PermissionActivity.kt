package com.jarvis.assistant.ui.permission

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.jarvis.assistant.R
import com.jarvis.assistant.databinding.ActivityPermissionBinding
import com.jarvis.assistant.gallery.GalleryPermissionManager
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.LiquidGlass
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.theme.ChatThemeColors
import com.jarvis.assistant.util.ImmersiveStatusBar
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisHandlesInsets
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.util.ThemeManager
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class PermissionActivity : AppCompatActivity(), JarvisHandlesInsets {

    private lateinit var binding: ActivityPermissionBinding
    private lateinit var gaugeView: PermissionGaugeView

    private enum class Category { ALL, MISSING, ESSENTIAL, SYSTEM }

    private data class PermSpec(
        val key: String,
        val title: String,
        val subtitle: String,
        val iconRes: Int,
        val category: Category,
        val essential: Boolean,
        val isGranted: () -> Boolean,
        val runtimePermissions: () -> List<String> = { emptyList() },
        val onRequest: () -> Unit
    )

    private var activeFilter: Category = Category.ALL
    private val pulseAnimators = mutableListOf<ObjectAnimator>()
    private var specs: List<PermSpec> = emptyList()

    private val singleRuntimeLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshAll(animateEntrance = false)
        }

    private val multiRuntimeLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val grantedCount = results.values.count { it }
            if (results.isNotEmpty()) {
                val msg = if (grantedCount == results.size) {
                    "All requested runtime permissions granted ✓"
                } else {
                    "Granted $grantedCount of ${results.size} permissions"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            refreshAll(animateEntrance = false)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        binding = ActivityPermissionBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ImmersiveStatusBar.apply(this, !ThemeManager.isCurrentThemeLight(this))
        GlassBackdropView.refreshAll()

        applyWindowInsets()
        buildGaugeView()
        specs = buildCatalog()
        setupHeaderActions()
        refreshAll(animateEntrance = true)
    }

    override fun onResume() {
        super.onResume()
        GlassBackdropView.refreshAll()
        refreshAll(animateEntrance = false)
    }

    override fun onDestroy() {
        pulseAnimators.forEach { it.cancel() }
        pulseAnimators.clear()
        super.onDestroy()
    }

    private fun applyWindowInsets() {
        val baseTop = dp(12f)
        val baseBottom = dp(28f)
        ViewCompat.setOnApplyWindowInsetsListener(binding.scrollView) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = sys.top + baseTop, bottom = sys.bottom + baseBottom)
            insets
        }
    }

    private fun buildGaugeView() {
        gaugeView = PermissionGaugeView(this)
        binding.gaugeHost.removeAllViews()
        binding.gaugeHost.addView(
            gaugeView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        )
    }

    private fun setupHeaderActions() {
        val secondaryBg = ThemeManager.createDynamicCardDrawable(
            this,
            radiusDp = 16f,
            strokeWidthDp = 1f,
            accentColor = ThemeManager.getThemeAccentColor(this)
        )
        binding.btnBack.background = ThemeManager.createDynamicCardDrawable(this, radiusDp = 16f, strokeWidthDp = 1f)
        binding.btnRescan.background = secondaryBg

        binding.btnBack.setOnClickListener {
            ViewSprings.pop(it)
            finish()
        }
        binding.btnRescan.setOnClickListener { btn ->
            ViewSprings.pop(btn)
            btn.animate().rotationBy(360f).setDuration(480L)
                .setInterpolator(DecelerateInterpolator()).start()
            refreshAll(animateEntrance = true)
            Toast.makeText(this, "Enclave permissions verified", Toast.LENGTH_SHORT).show()
        }
        binding.btnOpenSettings.setOnClickListener {
            ViewSprings.pop(it)
            PermissionHelper.openAppSettings(this)
        }
        binding.btnGrantAll.setOnClickListener {
            ViewSprings.pop(it)
            handleGrantAllClick()
        }
    }

    private fun buildCatalog(): List<PermSpec> = buildList {
        add(
            PermSpec(
                key = "mic",
                title = "Microphone & Wake Engine",
                subtitle = "Continuous low-latency voice recognition and offline wake-word detection.",
                iconRes = R.drawable.ic_mic_jarvis,
                category = Category.ESSENTIAL,
                essential = true,
                isGranted = { PermissionHelper.hasRecordAudioPermission(this@PermissionActivity) },
                runtimePermissions = { listOf(Manifest.permission.RECORD_AUDIO) },
                onRequest = {
                    if (PermissionHelper.hasRecordAudioPermission(this@PermissionActivity)) {
                        PermissionHelper.openAppSettings(this@PermissionActivity)
                    } else {
                        singleRuntimeLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                    }
                }
            )
        )
        add(
            PermSpec(
                key = "location",
                title = "Spatial & Weather Location",
                subtitle = "Live hyperlocal weather telemetry, timezone sync, and proximity routines.",
                iconRes = R.drawable.ic_settings_wave,
                category = Category.ESSENTIAL,
                essential = true,
                isGranted = { PermissionHelper.hasLocationPermission(this@PermissionActivity) },
                runtimePermissions = {
                    listOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                },
                onRequest = {
                    if (PermissionHelper.hasLocationPermission(this@PermissionActivity)) {
                        PermissionHelper.openAppSettings(this@PermissionActivity)
                    } else {
                        singleRuntimeLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                }
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(
                PermSpec(
                    key = "notifications",
                    title = "Notifications & Live HUD Alerts",
                    subtitle = "Foreground assistant status, spoken reminders, alarm rings, and live briefs.",
                    iconRes = R.drawable.ic_nav_bell,
                    category = Category.ESSENTIAL,
                    essential = true,
                    isGranted = { PermissionHelper.hasNotificationPermission(this@PermissionActivity) },
                    runtimePermissions = { listOf(Manifest.permission.POST_NOTIFICATIONS) },
                    onRequest = {
                        if (PermissionHelper.hasNotificationPermission(this@PermissionActivity)) {
                            PermissionHelper.openAppSettings(this@PermissionActivity)
                        } else {
                            singleRuntimeLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                        }
                    }
                )
            )
        }
        add(
            PermSpec(
                key = "contacts",
                title = "Contacts Intelligence",
                subtitle = "Look up callers, dial saved people by voice, and resolve spoken names.",
                iconRes = R.drawable.ic_user_profile,
                category = Category.ESSENTIAL,
                essential = true,
                isGranted = { PermissionHelper.hasContactsPermission(this@PermissionActivity) },
                runtimePermissions = { listOf(Manifest.permission.READ_CONTACTS) },
                onRequest = {
                    if (PermissionHelper.hasContactsPermission(this@PermissionActivity)) {
                        PermissionHelper.openAppSettings(this@PermissionActivity)
                    } else {
                        singleRuntimeLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                    }
                }
            )
        )
        add(
            PermSpec(
                key = "phone",
                title = "Phone & Hands-Free Calling",
                subtitle = "Initiate direct voice-command calls cleanly when confirmed.",
                iconRes = R.drawable.ic_diag_apps,
                category = Category.ESSENTIAL,
                essential = false,
                isGranted = { hasRuntimePerm(Manifest.permission.CALL_PHONE) },
                runtimePermissions = { listOf(Manifest.permission.CALL_PHONE) },
                onRequest = {
                    if (hasRuntimePerm(Manifest.permission.CALL_PHONE)) {
                        PermissionHelper.openAppSettings(this@PermissionActivity)
                    } else {
                        singleRuntimeLauncher.launch(arrayOf(Manifest.permission.CALL_PHONE))
                    }
                }
            )
        )
        add(
            PermSpec(
                key = "sms",
                title = "SMS & Message Dispatch",
                subtitle = "Compose and send text dispatches directly through assistant commands.",
                iconRes = R.drawable.ic_chat_bubble,
                category = Category.ESSENTIAL,
                essential = false,
                isGranted = { hasRuntimePerm(Manifest.permission.SEND_SMS) },
                runtimePermissions = { listOf(Manifest.permission.SEND_SMS) },
                onRequest = {
                    if (hasRuntimePerm(Manifest.permission.SEND_SMS)) {
                        PermissionHelper.openAppSettings(this@PermissionActivity)
                    } else {
                        singleRuntimeLauncher.launch(arrayOf(Manifest.permission.SEND_SMS))
                    }
                }
            )
        )
        add(
            PermSpec(
                key = "camera",
                title = "Optical Scanner & Vision",
                subtitle = "Camera scan tab, study board photo import, and real-time multimodal capture.",
                iconRes = R.drawable.ic_chat_camera,
                category = Category.ESSENTIAL,
                essential = true,
                isGranted = { PermissionHelper.hasCameraPermission(this@PermissionActivity) },
                runtimePermissions = { listOf(Manifest.permission.CAMERA) },
                onRequest = {
                    if (PermissionHelper.hasCameraPermission(this@PermissionActivity)) {
                        PermissionHelper.openAppSettings(this@PermissionActivity)
                    } else {
                        singleRuntimeLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                    }
                }
            )
        )
        add(
            PermSpec(
                key = "media",
                title = "Media & Study Vault Access",
                subtitle = "Inspect images, documents, and study screenshots when opened in the Vault.",
                iconRes = R.drawable.ic_settings_image,
                category = Category.ESSENTIAL,
                essential = false,
                isGranted = { GalleryPermissionManager.hasAnyMediaAccess(this@PermissionActivity) },
                runtimePermissions = { GalleryPermissionManager.requiredPermissions().toList() },
                onRequest = {
                    if (GalleryPermissionManager.hasAnyMediaAccess(this@PermissionActivity)) {
                        PermissionHelper.openAppSettings(this@PermissionActivity)
                    } else {
                        singleRuntimeLauncher.launch(GalleryPermissionManager.requiredPermissions())
                    }
                }
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(
                PermSpec(
                    key = "bluetooth",
                    title = "Bluetooth Audio Routing",
                    subtitle = "Seamless headset microphone switching and UDN nearby device discovery.",
                    iconRes = R.drawable.ic_settings_chip,
                    category = Category.SYSTEM,
                    essential = false,
                    isGranted = { hasRuntimePerm(Manifest.permission.BLUETOOTH_CONNECT) },
                    runtimePermissions = { listOf(Manifest.permission.BLUETOOTH_CONNECT) },
                    onRequest = {
                        if (hasRuntimePerm(Manifest.permission.BLUETOOTH_CONNECT)) {
                            PermissionHelper.openAppSettings(this@PermissionActivity)
                        } else {
                            singleRuntimeLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
                        }
                    }
                )
            )
        }
        add(
            PermSpec(
                key = "overlay",
                title = "Floating HUD & Avatar Overlay",
                subtitle = "Render the floating holographic orb and ambient heads-up notifications above apps.",
                iconRes = R.drawable.ic_settings_orb,
                category = Category.SYSTEM,
                essential = true,
                isGranted = { PermissionHelper.hasOverlayPermission(this@PermissionActivity) },
                onRequest = { PermissionHelper.requestOverlayPermission(this@PermissionActivity) }
            )
        )
        add(
            PermSpec(
                key = "accessibility",
                title = "Accessibility UI Automation",
                subtitle = "Hands-free screen control, voice navigation, and cross-app task execution.",
                iconRes = R.drawable.ic_settings_automation,
                category = Category.SYSTEM,
                essential = false,
                isGranted = { PermissionHelper.isAccessibilityServiceEnabled(this@PermissionActivity) },
                onRequest = { PermissionHelper.openAccessibilitySettings(this@PermissionActivity) }
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(
                PermSpec(
                    key = "exact_alarm",
                    title = "Exact Alarms & Precision Timers",
                    subtitle = "Wake the device accurately on the second for Jarvis Clock alarms and timers.",
                    iconRes = R.drawable.ic_settings_clock,
                    category = Category.SYSTEM,
                    essential = true,
                    isGranted = { canScheduleExactAlarms() },
                    onRequest = { openExactAlarmSettings() }
                )
            )
        }
        add(
            PermSpec(
                key = "battery",
                title = "Unrestricted Background Enclave",
                subtitle = "Prevent Android Doze from sleeping the wake-word detector and active reminders.",
                iconRes = R.drawable.ic_settings_battery,
                category = Category.SYSTEM,
                essential = false,
                isGranted = { PermissionHelper.hasBatteryOptimizationPermission(this@PermissionActivity) },
                onRequest = { PermissionHelper.requestBatteryOptimization(this@PermissionActivity) }
            )
        )
        add(
            PermSpec(
                key = "write_settings",
                title = "System Brightness & Audio Control",
                subtitle = "Allow direct adjustment of screen brightness, rotation, and alarm volumes.",
                iconRes = R.drawable.ic_settings_plug,
                category = Category.SYSTEM,
                essential = false,
                isGranted = { PermissionHelper.hasWriteSettingsPermission(this@PermissionActivity) },
                onRequest = { PermissionHelper.requestWriteSettings(this@PermissionActivity) }
            )
        )
    }

    private fun refreshAll(animateEntrance: Boolean) {
        val accent = ThemeManager.getThemeAccentColor(this)
        val secondary = ThemeManager.getThemeSecondaryColor(this)
        val success = ThemeManager.getThemeSuccessColor(this)
        val warning = ThemeManager.getThemeWarningColor(this)

        val grantedMap = specs.associate { it.key to it.isGranted() }
        val total = specs.size
        val grantedCount = grantedMap.values.count { it }
        val missingSpecs = specs.filter { grantedMap[it.key] != true }
        val essentialMissing = missingSpecs.count { it.essential }
        val ratio = if (total == 0) 1f else grantedCount.toFloat() / total.toFloat()

        // Hero glass card styling
        binding.heroCard.background = ThemeManager.createDynamicCardDrawable(
            this,
            radiusDp = 22f,
            strokeWidthDp = 1.25f,
            accentColor = accent
        )
        LiquidGlass.applySoft(binding.heroCard, radiusDp = 22f)

        val badgeColor = if (missingSpecs.isEmpty()) success else if (essentialMissing > 0) warning else accent
        binding.tvHeroBadge.background = ThemeManager.createDynamicBadgeDrawable(this, badgeColor)
        binding.tvHeroBadge.setTextColor(badgeColor)
        binding.tvHeroBadge.text = when {
            missingSpecs.isEmpty() -> "ENCLAVE 100% READY"
            essentialMissing > 0 -> "$essentialMissing ESSENTIAL PENDING"
            else -> "${missingSpecs.size} OPTIONAL PENDING"
        }

        binding.tvHeroTitle.text = when {
            missingSpecs.isEmpty() -> "All Systems Synchronized"
            essentialMissing > 0 -> "Grant Core Permissions"
            else -> "Core Systems Active"
        }
        binding.tvHeroSubtitle.text = when {
            missingSpecs.isEmpty() -> "All $total hardware, voice, overlay, and timing privileges are active."
            else -> "$grantedCount of $total privileges active • Tap Grant below to finish setup."
        }

        gaugeView.setPalette(accent, secondary, success, resolveAttrColor(R.attr.themeTextPrimary), resolveAttrColor(R.attr.themeTextSecondary))
        gaugeView.setProgress(ratio, grantedCount, total, animate = true)

        // Hero primary button
        val missingRuntime = missingSpecs.flatMap { it.runtimePermissions() }.distinct()
        val missingSpecial = missingSpecs.filter { it.runtimePermissions().isEmpty() }

        if (missingSpecs.isEmpty()) {
            binding.btnGrantAll.text = "ALL SYSTEM PERMISSIONS ACTIVE ✓"
            binding.btnGrantAll.background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(ColorUtils.setAlphaComponent(success, 42))
                setStroke(dp(1.2f), ColorUtils.setAlphaComponent(success, 180))
            }
            binding.btnGrantAll.setTextColor(success)
            binding.btnGrantAll.isEnabled = false
            binding.btnGrantAll.alpha = 0.9f
        } else {
            binding.btnGrantAll.text = when {
                missingRuntime.isNotEmpty() -> "GRANT ${missingRuntime.size} RUNTIME PERMISSIONS"
                missingSpecial.isNotEmpty() -> "CONFIGURE ${missingSpecial.first().title.uppercase()}"
                else -> "GRANT MISSING PERMISSIONS"
            }
            binding.btnGrantAll.background = GradientDrawable().apply {
                cornerRadius = dp(16f).toFloat()
                setColor(ColorUtils.setAlphaComponent(accent, 238))
            }
            binding.btnGrantAll.setTextColor(ChatThemeColors.onColor(accent))
            binding.btnGrantAll.isEnabled = true
            binding.btnGrantAll.alpha = 1f
        }

        binding.btnOpenSettings.background = ThemeManager.createDynamicCardDrawable(
            this,
            radiusDp = 14f,
            strokeWidthDp = 1f,
            accentColor = secondary
        )

        renderFilterChips(total, missingSpecs.size, accent)
        renderPermissionCards(grantedMap, animateEntrance, accent, success, warning)
    }

    private fun handleGrantAllClick() {
        val missingRuntime = specs
            .filter { !it.isGranted() }
            .flatMap { it.runtimePermissions() }
            .distinct()
            .filter { !hasRuntimePerm(it) }

        if (missingRuntime.isNotEmpty()) {
            multiRuntimeLauncher.launch(missingRuntime.toTypedArray())
            return
        }

        val pendingSpecial = specs.filter { !it.isGranted() && it.runtimePermissions().isEmpty() }
        if (pendingSpecial.isEmpty()) {
            Toast.makeText(this, "All system permissions are already active", Toast.LENGTH_SHORT).show()
            return
        }

        if (pendingSpecial.size == 1) {
            pendingSpecial.first().onRequest()
            return
        }

        val accent = ThemeManager.getThemeAccentColor(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        pendingSpecial.forEach { spec ->
            val row = TextView(this).apply {
                text = "Open ${spec.title}"
                setTextColor(ChatThemeColors.onColor(accent))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = JarvisFonts.bold
                gravity = Gravity.CENTER
                minHeight = dp(48f)
                background = GradientDrawable().apply {
                    cornerRadius = dp(14f).toFloat()
                    setColor(ColorUtils.setAlphaComponent(accent, 230))
                }
                setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8f) }
                setOnClickListener {
                    ViewSprings.pop(it)
                    spec.onRequest()
                }
            }
            container.addView(row)
        }
        PremiumDialog.create(this)
            .eyebrow("SPECIAL OS PRIVILEGES")
            .title("${pendingSpecial.size} System Toggles Pending")
            .message("Android requires special OS toggles to be enabled inside system settings.")
            .add(PremiumDialog.scrollOf(this, container, 0.45f))
            .negative("Later")
            .positive("Open First") {
                pendingSpecial.first().onRequest()
                true
            }
            .show()
    }

    private fun renderFilterChips(total: Int, missing: Int, accent: Int) {
        val container = binding.chipFilterContainer
        container.removeAllViews()

        val items = listOf(
            Category.ALL to "ALL ($total)",
            Category.MISSING to "MISSING ($missing)",
            Category.ESSENTIAL to "ESSENTIAL",
            Category.SYSTEM to "SYSTEM & OS"
        )
        val inkOnAccent = ChatThemeColors.onColor(accent)
        val mutedInk = resolveAttrColor(R.attr.themeTextSecondary)

        items.forEachIndexed { idx, (cat, label) ->
            val selected = activeFilter == cat
            val chip = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                minHeight = dp(48f)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = if (selected) JarvisFonts.hudBold else JarvisFonts.semibold
                letterSpacing = 0.06f
                setTextColor(if (selected) inkOnAccent else mutedInk)
                setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
                background = if (selected) {
                    GradientDrawable().apply {
                        cornerRadius = dp(16f).toFloat()
                        setColor(ColorUtils.setAlphaComponent(accent, 238))
                    }
                } else {
                    ThemeManager.createDynamicCardDrawable(this@PermissionActivity, radiusDp = 16f, strokeWidthDp = 1f)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = if (idx < items.lastIndex) dp(8f) else 0
                }
                setOnClickListener { v ->
                    ViewSprings.pop(v)
                    if (activeFilter != cat) {
                        activeFilter = cat
                        refreshAll(animateEntrance = true)
                    }
                }
            }
            container.addView(chip)
        }
    }

    private fun renderPermissionCards(
        grantedMap: Map<String, Boolean>,
        animateEntrance: Boolean,
        accent: Int,
        success: Int,
        warning: Int
    ) {
        pulseAnimators.forEach { it.cancel() }
        pulseAnimators.clear()

        val filtered = when (activeFilter) {
            Category.ALL -> specs
            Category.MISSING -> specs.filter { grantedMap[it.key] != true }
            Category.ESSENTIAL -> specs.filter { it.category == Category.ESSENTIAL }
            Category.SYSTEM -> specs.filter { it.category == Category.SYSTEM }
        }

        binding.tvListHeader.text = when (activeFilter) {
            Category.ALL -> "ALL CAPABILITIES (${filtered.size})"
            Category.MISSING -> "PENDING PRIVILEGES (${filtered.size})"
            Category.ESSENTIAL -> "CORE ASSISTANT PERMISSIONS (${filtered.size})"
            Category.SYSTEM -> "SYSTEM & HARDWARE ACCESS (${filtered.size})"
        }

        val container = binding.permissionsListContainer
        container.removeAllViews()

        if (filtered.isEmpty()) {
            val emptyCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = ThemeManager.createDynamicCardDrawable(
                    this@PermissionActivity,
                    radiusDp = 18f,
                    strokeWidthDp = 1.2f,
                    accentColor = success
                )
                setPadding(dp(20f), dp(24f), dp(20f), dp(24f))
            }
            val emptyTitle = TextView(this).apply {
                text = "Zero Missing Permissions ✓"
                setTextColor(success)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = JarvisFonts.bold
                gravity = Gravity.CENTER
            }
            val emptySub = TextView(this).apply {
                text = "Every capability in this view is active and authorized."
                setTextColor(resolveAttrColor(R.attr.themeTextSecondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = JarvisFonts.regular
                gravity = Gravity.CENTER
                setPadding(0, dp(6f), 0, 0)
            }
            emptyCard.addView(emptyTitle)
            emptyCard.addView(emptySub)
            container.addView(emptyCard)
            return
        }

        val textPrimary = resolveAttrColor(R.attr.themeTextPrimary)
        val textSecondary = resolveAttrColor(R.attr.themeTextSecondary)

        filtered.forEachIndexed { index, spec ->
            val granted = grantedMap[spec.key] == true
            val stateColor = when {
                granted -> success
                spec.essential -> warning
                else -> accent
            }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ThemeManager.createDynamicCardDrawable(
                    this@PermissionActivity,
                    radiusDp = 18f,
                    strokeWidthDp = if (granted) 1f else 1.35f,
                    accentColor = if (granted) ColorUtils.setAlphaComponent(success, 140) else accent
                )
                setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10f) }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val iconBox = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    cornerRadius = dp(14f).toFloat()
                    setColor(ColorUtils.setAlphaComponent(stateColor, 34))
                    setStroke(dp(1f), ColorUtils.setAlphaComponent(stateColor, 110))
                }
                layoutParams = LinearLayout.LayoutParams(dp(44f), dp(44f))
            }
            val icon = ImageView(this).apply {
                setImageResource(spec.iconRes)
                setColorFilter(stateColor)
                layoutParams = LinearLayout.LayoutParams(dp(22f), dp(22f))
            }
            iconBox.addView(icon)

            val metaCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12f)
                    marginEnd = dp(8f)
                }
            }
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tvName = TextView(this).apply {
                text = spec.title
                setTextColor(textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = JarvisFonts.semibold
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            titleRow.addView(tvName)

            val statusRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3f), 0, 0)
            }
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(stateColor)
                }
                layoutParams = LinearLayout.LayoutParams(dp(7f), dp(7f)).apply { marginEnd = dp(6f) }
            }
            if (!granted) {
                ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.25f).apply {
                    duration = 880L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    start()
                    pulseAnimators += this
                }
            }
            val tvStatus = TextView(this).apply {
                text = when {
                    granted -> "ACTIVE & AUTHORIZED"
                    spec.essential -> "REQUIRED FOR CORE VOICE"
                    else -> "OPTIONAL CAPABILITY"
                }
                setTextColor(stateColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                typeface = JarvisFonts.hudBold
                letterSpacing = 0.06f
            }
            statusRow.addView(dot)
            statusRow.addView(tvStatus)

            metaCol.addView(titleRow)
            metaCol.addView(statusRow)

            topRow.addView(iconBox)
            topRow.addView(metaCol)

            val tvDesc = TextView(this).apply {
                text = spec.subtitle
                setTextColor(textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = JarvisFonts.regular
                setLineSpacing(dp(2f).toFloat(), 1f)
                setPadding(0, dp(10f), 0, dp(12f))
            }

            val btnAction = TextView(this).apply {
                text = if (granted) "MANAGE IN SYSTEM SETTINGS" else "GRANT ACCESS"
                gravity = Gravity.CENTER
                minHeight = dp(48f)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = JarvisFonts.bold
                letterSpacing = 0.06f
                setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
                if (granted) {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(14f).toFloat()
                        setColor(ColorUtils.setAlphaComponent(success, 28))
                        setStroke(dp(1f), ColorUtils.setAlphaComponent(success, 140))
                    }
                    setTextColor(success)
                } else {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(14f).toFloat()
                        setColor(ColorUtils.setAlphaComponent(accent, 238))
                    }
                    setTextColor(ChatThemeColors.onColor(accent))
                }
                setOnClickListener { btn ->
                    ViewSprings.pop(btn)
                    spec.onRequest()
                }
            }

            card.addView(topRow)
            card.addView(tvDesc)
            card.addView(btnAction)

            if (animateEntrance) {
                card.alpha = 0f
                card.translationY = dp(12f).toFloat()
                card.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(260L)
                    .setStartDelay((index * 28L).coerceAtMost(240L))
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }

            container.addView(card)
        }
    }

    private fun hasRuntimePerm(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun canScheduleExactAlarms(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return am.canScheduleExactAlarms()
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:$packageName")
                    )
                )
            }.onFailure {
                PermissionHelper.openAppSettings(this)
            }
        } else {
            PermissionHelper.openAppSettings(this)
        }
    }

    private fun resolveAttrColor(attr: Int): Int {
        val tv = TypedValue()
        return if (theme.resolveAttribute(attr, tv, true)) tv.data else ThemeManager.getThemeAccentColor(this)
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    /** Smooth animated circular readiness dial for the hero card. */
    private class PermissionGaugeView(context: Context) : View(context) {
        private var accent = ThemeManager.getThemeAccentColor(context)
        private var secondary = ThemeManager.getThemeSecondaryColor(context)
        private var success = ThemeManager.getThemeSuccessColor(context)
        private var textPrimary = ThemeManager.getThemeAccentColor(context)
        private var textSecondary = ThemeManager.getThemeSecondaryColor(context)

        private var targetRatio = 0f
        private var animatedRatio = 0f
        private var grantedCount = 0
        private var totalCount = 0
        private var animator: ValueAnimator? = null

        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val tipGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val pctPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = JarvisFonts.hudBold
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = JarvisFonts.monoBold
        }
        private val oval = RectF()

        fun setPalette(acc: Int, sec: Int, ok: Int, primaryInk: Int, secondaryInk: Int) {
            accent = acc
            secondary = sec
            success = ok
            textPrimary = primaryInk
            textSecondary = secondaryInk
            invalidate()
        }

        fun setProgress(ratio: Float, granted: Int, total: Int, animate: Boolean) {
            grantedCount = granted
            totalCount = total
            val clamped = ratio.coerceIn(0f, 1f)
            targetRatio = clamped
            animator?.cancel()
            if (!animate) {
                animatedRatio = clamped
                invalidate()
                return
            }
            animator = ValueAnimator.ofFloat(animatedRatio, clamped).apply {
                duration = 620L
                interpolator = DecelerateInterpolator(2f)
                addUpdateListener {
                    animatedRatio = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            super.onDetachedFromWindow()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val d = resources.displayMetrics.density
            val size = min(width, height).toFloat()
            if (size <= 0f) return
            val stroke = 7.5f * d
            val inset = stroke * 0.9f
            val cx = width / 2f
            val cy = height / 2f
            oval.set(cx - size / 2f + inset, cy - size / 2f + inset, cx + size / 2f - inset, cy + size / 2f - inset)

            trackPaint.strokeWidth = stroke
            trackPaint.color = ColorUtils.setAlphaComponent(accent, 38)
            canvas.drawArc(oval, -90f, 360f, false, trackPaint)

            val sweep = 360f * animatedRatio
            arcPaint.strokeWidth = stroke
            val endTone = if (targetRatio >= 0.999f) success else secondary
            arcPaint.shader = SweepGradient(
                cx,
                cy,
                intArrayOf(accent, endTone, accent),
                floatArrayOf(0f, 0.55f, 1f)
            )
            canvas.drawArc(oval, -90f, sweep, false, arcPaint)
            arcPaint.shader = null

            if (sweep > 4f) {
                val angleRad = Math.toRadians((-90f + sweep).toDouble())
                val r = oval.width() / 2f
                val tx = (cx + r * cos(angleRad)).toFloat()
                val ty = (cy + r * sin(angleRad)).toFloat()
                tipGlowPaint.color = ColorUtils.setAlphaComponent(endTone, 90)
                canvas.drawCircle(tx, ty, stroke * 0.85f, tipGlowPaint)
                tipGlowPaint.color = textPrimary
                canvas.drawCircle(tx, ty, stroke * 0.34f, tipGlowPaint)
            }

            pctPaint.color = textPrimary
            pctPaint.textSize = size * 0.23f
            val pctLabel = "${(animatedRatio * 100f).toInt()}%"
            canvas.drawText(pctLabel, cx, cy + pctPaint.textSize * 0.14f, pctPaint)

            subPaint.color = textSecondary
            subPaint.textSize = size * 0.12f
            canvas.drawText("$grantedCount/$totalCount", cx, cy + pctPaint.textSize * 0.88f, subPaint)
        }
    }
}
