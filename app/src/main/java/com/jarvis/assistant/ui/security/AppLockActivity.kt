package com.jarvis.assistant.ui.security

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.security.AppLockManager
import com.jarvis.assistant.security.BiometricCapability
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager

/**
 * Bypass-proof Black Liquid-Glass App Lock Gate powered by Android BiometricPrompt
 * (Face Unlock / Fingerprint) and cryptographically hashed PIN/Password fallback.
 */
class AppLockActivity : AppCompatActivity() {

    private lateinit var lockManager: AppLockManager
    private lateinit var tvStatus: TextView
    private lateinit var etPin: EditText
    private lateinit var btnBiometric: TextView
    private val uiHandler = Handler(Looper.getMainLooper())
    private var promptLaunched = false

    private val cooldownTicker = object : Runnable {
        override fun run() {
            val rem = lockManager.cooldownRemainingMs()
            if (rem > 0L) {
                tvStatus.text = "Too many incorrect attempts. Try again in ${(rem / 1000L) + 1}s."
                uiHandler.postDelayed(this, 1000L)
            } else if (!isFinishing) {
                updateBiometricStatusText()
            }
        }
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)

        lockManager = AppLockManager.get(this)
        val colors = ChatThemeColors.of(this)
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()

        // Pressing system Back minimizes the app instead of bypassing the lock gate
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                moveTaskToBack(true)
            }
        })

        val root = FrameLayout(this)
        root.addView(GlassBackdropView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24f), dp(28f), dp(24f), dp(28f))
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 110),
                colors.cardBg,
                24f,
                1.2f,
                this@AppLockActivity
            )
        }

        val shieldIcon = TextView(this).apply {
            text = "🛡️"
            textSize = 36f
            gravity = Gravity.CENTER
            minWidth = dp(64f)
            minHeight = dp(64f)
            background = ThemeManager.createDynamicBadgeDrawable(
                ColorUtils.setAlphaComponent(accent, 45),
                ColorUtils.setAlphaComponent(secondary, 45),
                32f,
                this@AppLockActivity
            )
        }
        card.addView(shieldIcon)

        card.addView(TextView(this).apply {
            text = "J.A.R.V.I.S. Locked"
            textSize = 22f
            gravity = Gravity.CENTER
            typeface = JarvisFonts.display(this@AppLockActivity)
            setTextColor(colors.textPrimary)
            setPadding(0, dp(14f), 0, dp(4f))
        })

        tvStatus = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(colors.textSecondary)
            setPadding(0, 0, 0, dp(18f))
        }
        card.addView(tvStatus)

        etPin = EditText(this).apply {
            hint = "Enter JARVIS PIN / Password"
            setHintTextColor(colors.textSecondary)
            setTextColor(colors.textPrimary)
            textSize = 16f
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            minHeight = dp(52f)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 85),
                colors.bg,
                14f,
                1f,
                this@AppLockActivity
            )
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    attemptPasscodeUnlock()
                    true
                } else false
            }
        }
        card.addView(etPin, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val btnUnlock = TextView(this).apply {
            text = "Unlock JARVIS"
            textSize = 14.5f
            gravity = Gravity.CENTER
            minHeight = dp(50f)
            typeface = JarvisFonts.display(this@AppLockActivity)
            setTextColor(colors.textPrimary)
            background = ThemeManager.createDynamicBadgeDrawable(
                ColorUtils.setAlphaComponent(accent, 210),
                ColorUtils.setAlphaComponent(secondary, 210),
                14f,
                this@AppLockActivity
            )
            setOnClickListener { ViewSprings.pop(it, 1f, 0.94f); attemptPasscodeUnlock() }
        }
        card.addView(btnUnlock, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50f)).apply {
            topMargin = dp(12f)
        })

        btnBiometric = TextView(this).apply {
            text = "Use Face / Fingerprint Biometrics"
            textSize = 13.5f
            gravity = Gravity.CENTER
            minHeight = dp(48f)
            typeface = JarvisFonts.body(this@AppLockActivity)
            setTextColor(accent)
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 90),
                colors.bg,
                14f,
                1f,
                this@AppLockActivity
            )
            setOnClickListener { ViewSprings.pop(it, 1f, 0.94f); showBiometricPrompt() }
        }
        card.addView(btnBiometric, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)).apply {
            topMargin = dp(10f)
        })

        val cardWrap = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            setMargins(dp(22f), dp(22f), dp(22f), dp(22f))
        }
        root.addView(card, cardWrap)
        setContentView(root)

        updateBiometricStatusText()
        if (lockManager.cooldownRemainingMs() > 0L) {
            uiHandler.post(cooldownTicker)
        }
    }

    override fun onResume() {
        super.onResume()
        val rem = lockManager.cooldownRemainingMs()
        if (!promptLaunched && rem == 0L && lockManager.isBiometricEnabled &&
            lockManager.probeBiometricCapability() == BiometricCapability.AVAILABLE
        ) {
            promptLaunched = true
            uiHandler.postDelayed({ if (!isFinishing) showBiometricPrompt() }, 180L)
        }
    }

    private fun updateBiometricStatusText() {
        val cap = lockManager.probeBiometricCapability()
        val bioActive = lockManager.isBiometricEnabled && cap == BiometricCapability.AVAILABLE
        btnBiometric.visibility = if (lockManager.isBiometricEnabled) android.view.View.VISIBLE else android.view.View.GONE
        tvStatus.text = when {
            bioActive -> "Authenticate with Android Biometrics (Face / Fingerprint) or your JARVIS PIN."
            cap == BiometricCapability.NONE_ENROLLED -> "No biometric enrolled in Android Settings — enter your JARVIS PIN."
            else -> "Enter your JARVIS PIN / Password to unlock workspace & tools."
        }
    }

    private fun attemptPasscodeUnlock() {
        val rem = lockManager.cooldownRemainingMs()
        if (rem > 0L) {
            uiHandler.removeCallbacks(cooldownTicker)
            uiHandler.post(cooldownTicker)
            return
        }
        val input = etPin.text?.toString().orEmpty()
        if (input.isBlank()) {
            tvStatus.text = "Enter your JARVIS PIN or Password."
            return
        }
        if (lockManager.verifyPasscode(input)) {
            Toast.makeText(this, "JARVIS Unlocked", Toast.LENGTH_SHORT).show()
            finish()
        } else {
            etPin.text?.clear()
            val newRem = lockManager.cooldownRemainingMs()
            if (newRem > 0L) {
                uiHandler.post(cooldownTicker)
            } else {
                val left = (AppLockManager.MAX_ATTEMPTS_BEFORE_COOLDOWN - lockManager.getFailedAttempts()).coerceAtLeast(1)
                tvStatus.text = "Incorrect PIN / Password ($left attempts before 30s lock)"
            }
        }
    }

    private fun showBiometricPrompt() {
        val cap = lockManager.probeBiometricCapability()
        if (cap == BiometricCapability.NONE_ENROLLED) {
            tvStatus.text = "No biometrics enrolled on this device. Opening Android Biometric Settings…"
            runCatching { startActivity(lockManager.createEnrollBiometricIntent()) }
            return
        }
        if (cap != BiometricCapability.AVAILABLE) {
            tvStatus.text = cap.label
            return
        }

        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                lockManager.markUnlocked()
                finish()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                tvStatus.text = if (lockManager.hasPasscode()) {
                    "$errString · Use your JARVIS PIN below."
                } else {
                    "$errString · Tap Biometrics to try again."
                }
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                tvStatus.text = "Biometric did not match — try again or use PIN."
            }
        })

        val infoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock J.A.R.V.I.S.")
            .setSubtitle("Verify Face Unlock or Fingerprint")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK)
        if (lockManager.hasPasscode()) {
            infoBuilder.setNegativeButtonText("Use JARVIS PIN")
        } else {
            infoBuilder.setNegativeButtonText("Cancel")
        }
        prompt.authenticate(infoBuilder.build())
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(cooldownTicker)
        super.onDestroy()
    }

    companion object {
        fun launch(context: Context) {
            val i = Intent(context, AppLockActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            context.startActivity(i)
        }
    }
}
