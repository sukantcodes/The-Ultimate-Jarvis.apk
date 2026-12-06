package com.jarvis.assistant.ui.settings

import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.security.AppLockManager
import com.jarvis.assistant.security.BiometricCapability
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.StudioColors
import com.jarvis.assistant.ui.glass.StudioUiTheme
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.security.AppLockActivity
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager

/**
 * Black Liquid-Glass settings studio for JARVIS Biometric App Lock, Fallback PIN/Password,
 * Auto-Lock Timeout, Background Relock, and Android Biometric Enrollment status.
 */
class AppLockSettingsActivity : SettingsScreenActivity() {

    private lateinit var lockManager: AppLockManager
    private lateinit var colors: StudioColors
    private lateinit var tvLockState: TextView
    private lateinit var tvBiometricCap: TextView
    private lateinit var tvTimeoutState: TextView
    private lateinit var tvBgLockState: TextView

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lockManager = AppLockManager.get(this)
        colors = StudioUiTheme.colors(this)
        val accent = colors.accent
        val secondary = colors.secondary

        val root = FrameLayout(this)
        root.addView(GlassBackdropView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })

        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(16f), dp(18f), dp(32f))
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16f))
        }
        topBar.addView(TextView(this).apply {
            text = "←"
            textSize = 20f
            gravity = Gravity.CENTER
            minWidth = dp(48f)
            minHeight = dp(48f)
            setTextColor(colors.textPrimary)
            setOnClickListener { finish() }
        })
        topBar.addView(TextView(this).apply {
            text = "App Lock & Biometrics"
            textSize = 20f
            typeface = JarvisFonts.bold
            setTextColor(colors.textPrimary)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(topBar)

        // Hero Status Card
        val heroCard = cardBox(accent)
        tvLockState = TextView(this).apply {
            textSize = 15.5f
            typeface = JarvisFonts.bold
            setTextColor(colors.textPrimary)
        }
        tvBiometricCap = TextView(this).apply {
            textSize = 12.5f
            setTextColor(colors.textSecondary)
            setPadding(0, dp(6f), 0, dp(12f))
        }
        heroCard.addView(tvLockState)
        heroCard.addView(tvBiometricCap)
        heroCard.addView(actionButton("Toggle App Lock (On / Off)", accent, colors.bg) {
            if (!lockManager.isAppLockEnabled && !lockManager.hasPasscode()) {
                Toast.makeText(this, "Set a fallback JARVIS PIN / Password first so you are never locked out.", Toast.LENGTH_LONG).show()
                showSetPasscodeDialog()
            } else {
                lockManager.isAppLockEnabled = !lockManager.isAppLockEnabled
                if (lockManager.isAppLockEnabled) lockManager.markUnlocked()
                refreshStatus()
            }
        })
        col.addView(heroCard)

        // Credentials & Timeout Card
        val ctrlCard = cardBox(secondary)
        ctrlCard.addView(sectionRow("Set / Change Fallback PIN or Password", "Salted SHA-256 stored inside Android Keystore") {
            showSetPasscodeDialog()
        })

        tvBiometricCap // handled in refresh
        ctrlCard.addView(sectionRow("Use Android Biometrics (Face / Fingerprint)", "Tap to toggle or open Android enrollment if missing") {
            val cap = lockManager.probeBiometricCapability()
            if (cap == BiometricCapability.NONE_ENROLLED) {
                runCatching { startActivity(lockManager.createEnrollBiometricIntent()) }
            } else if (cap == BiometricCapability.AVAILABLE) {
                lockManager.isBiometricEnabled = !lockManager.isBiometricEnabled
                refreshStatus()
                Toast.makeText(this, "Biometric Unlock ${if (lockManager.isBiometricEnabled) "Enabled" else "Disabled"}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, cap.label, Toast.LENGTH_LONG).show()
            }
        })

        tvTimeoutState = sectionRow("Relock Timeout", "Current: ...") { pickTimeout() }
        ctrlCard.addView(tvTimeoutState)

        tvBgLockState = sectionRow("Lock on Background Return", "Protect deep links, notifications & task switching") {
            lockManager.lockOnBackground = !lockManager.lockOnBackground
            refreshStatus()
        }
        ctrlCard.addView(tvBgLockState)

        ctrlCard.addView(actionButton("Test App Lock Screen Now", secondary, colors.bg) {
            if (!lockManager.hasPasscode() && lockManager.probeBiometricCapability() != BiometricCapability.AVAILABLE) {
                Toast.makeText(this, "Configure a PIN or enable biometrics first.", Toast.LENGTH_SHORT).show()
            } else {
                lockManager.isAppLockEnabled = true
                lockManager.forceLockNow()
                AppLockActivity.launch(this)
            }
        })
        col.addView(ctrlCard)

        // Bridge to Voice Screen Unlock & Guided Face Setup
        val bridgeCard = cardBox(accent)
        bridgeCard.addView(sectionRow("Phone Screen Voice Unlock", "Open Screen Unlock credential settings for OS unlock") {
            open(ScreenUnlockActivity::class.java)
        })
        bridgeCard.addView(sectionRow("Guided Face Angle Trainer (Preview)", "Open MLKit face pose check helper") {
            open(FaceLockActivity::class.java)
        })
        col.addView(bridgeCard)

        scroll.addView(col)
        root.addView(scroll)
        setContentView(root)
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val enabled = lockManager.isAppLockEnabled
        val pinSet = lockManager.hasPasscode()
        val cap = lockManager.probeBiometricCapability()
        tvLockState.text = if (enabled) "JARVIS App Lock: ACTIVE" else "JARVIS App Lock: OFF"
        tvBiometricCap.text = buildString {
            appendLine("Fallback PIN/Password: " + if (pinSet) "Configured (Keystore SHA-256)" else "Not configured yet")
            appendLine("Biometric Unlock Preference: " + if (lockManager.isBiometricEnabled) "Enabled" else "Disabled")
            append("Device Hardware: ${cap.label}")
        }
        val tSec = lockManager.lockTimeoutSeconds
        val tLabel = when (tSec) {
            0 -> "Immediately when leaving JARVIS"
            30 -> "After 30 seconds"
            60 -> "After 1 minute"
            300 -> "After 5 minutes"
            else -> "After ${tSec / 60} minutes"
        }
        tvTimeoutState.text = "Relock Timeout\n$tLabel"
        tvBgLockState.text = "Lock on Background Return\n" + if (lockManager.lockOnBackground) "Enabled (Recommended)" else "Disabled"
    }

    private fun showSetPasscodeDialog() {
        val input = EditText(this).apply {
            hint = "Enter 4+ digit PIN or Password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(colors.textPrimary)
            setHintTextColor(colors.textSecondary)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        }
        StudioUiTheme.promptView(
            context = this,
            eyebrow = "APP SECURITY",
            title = "Set JARVIS Fallback PIN / Password",
            message = "Stored as a salted SHA-256 hash inside Android Keystore. Used whenever biometrics fail or are unavailable.",
            customView = input,
            positiveLabel = "Save Passcode",
            negativeLabel = "Cancel"
        ) {
            val raw = input.text?.toString().orEmpty().trim()
            if (raw.length < 4) {
                Toast.makeText(this, "Passcode must be at least 4 characters.", Toast.LENGTH_SHORT).show()
            } else if (lockManager.setPasscode(raw)) {
                lockManager.isAppLockEnabled = true
                lockManager.markUnlocked()
                Toast.makeText(this, "JARVIS PIN/Password saved & App Lock enabled!", Toast.LENGTH_SHORT).show()
                refreshStatus()
            }
        }
    }

    private fun pickTimeout() {
        val values = listOf(0, 30, 60, 300)
        val labels = listOf(
            "Immediate (when leaving JARVIS)",
            "After 30 seconds",
            "After 1 minute",
            "After 5 minutes"
        )
        val sel = values.indexOf(lockManager.lockTimeoutSeconds).coerceAtLeast(0)
        StudioUiTheme.choice(this, "AUTO-LOCK", "Relock Timeout", labels, sel) { idx ->
            lockManager.lockTimeoutSeconds = values[idx]
            refreshStatus()
        }
    }

    private fun cardBox(borderColor: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
        background = ThemeManager.createDynamicCardDrawable(
            ColorUtils.setAlphaComponent(borderColor, 95), colors.cardBg, 18f, 1.1f, this@AppLockSettingsActivity
        )
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14f)
        }
    }

    private fun sectionRow(title: String, subtitle: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = "$title\n$subtitle"
        textSize = 13.5f
        setTextColor(colors.textPrimary)
        minHeight = dp(52f)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6f), dp(10f), dp(6f), dp(10f))
        setOnClickListener { ViewSprings.pop(it, 1f, 0.96f); onClick() }
    }

    private fun actionButton(label: String, textColor: Int, fillColor: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            minHeight = dp(48f)
            typeface = JarvisFonts.bold
            setTextColor(textColor)
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(textColor, 95), fillColor, 14f, 1f, this@AppLockSettingsActivity
            )
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)).apply {
                topMargin = dp(8f)
            }
            setOnClickListener { ViewSprings.pop(it, 1f, 0.94f); onClick() }
        }
}
