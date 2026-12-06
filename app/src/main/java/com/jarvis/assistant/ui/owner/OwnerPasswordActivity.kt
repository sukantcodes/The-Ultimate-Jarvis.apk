package com.jarvis.assistant.ui.owner

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.view.animation.CycleInterpolator
import android.view.inputmethod.EditorInfo
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.R
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.databinding.ActivityOwnerPasswordBinding
import com.jarvis.assistant.owner.OwnerDashboardClient
import com.jarvis.assistant.owner.OwnerResult
import com.jarvis.assistant.owner.OwnerSession
import com.jarvis.assistant.selfimprove.SelfImproveAccess
import com.jarvis.assistant.selfimprove.SelfImproveActivity
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.LiquidGlass
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.util.ImmersiveStatusBar
import com.jarvis.assistant.util.JarvisHandlesInsets
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

class OwnerPasswordActivity : AppCompatActivity(), JarvisHandlesInsets {

    private lateinit var binding: ActivityOwnerPasswordBinding
    private var busy = false
    private var emblemPulse: ObjectAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        binding = ActivityOwnerPasswordBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ImmersiveStatusBar.apply(window)
        GlassBackdropView.refreshAll()
        applyWindowInsets()
        applyCrystalTheme()

        val wantsSelfImprove = intent.getStringExtra(EXTRA_TARGET) == TARGET_SELF_IMPROVE &&
            SelfImproveAccess.isOwner()
        binding.tvTargetBadge.text = if (wantsSelfImprove) {
            "SELF-IMPROVEMENT ENGINE"
        } else {
            "OWNER COMMAND DASHBOARD"
        }

        binding.btnBack.setOnClickListener {
            ViewSprings.pop(it, 0.94f, 1f)
            finish()
        }
        binding.btnUnlock.setOnClickListener {
            ViewSprings.pop(it, 0.94f, 1f)
            submit()
        }
        binding.etPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else {
                false
            }
        }

        if (!AuthManager.isSignedIn) {
            showError(getString(R.string.owner_pw_need_account))
        }
    }

    override fun onResume() {
        super.onResume()
        GlassBackdropView.refreshAll()
        if (OwnerSession.hasSession) {
            routeUnlocked()
        }
    }

    override fun onDestroy() {
        emblemPulse?.cancel()
        super.onDestroy()
    }

    private fun onColorInk(bg: Int): Int =
        if (ThemeManager.isLight(bg)) Color.rgb(11, 16, 32) else Color.WHITE

    private fun cardSurface(tone: Int? = null, cornerDp: Float = 20f, strokeDp: Float = 1.2f) =
        ThemeManager.createDynamicCardDrawable(
            strokeColor = ColorUtils.setAlphaComponent(tone ?: ThemeManager.getThemeAccentColor(), if (tone != null) 145 else 72),
            fillColor = resolveAttrColor(
                R.attr.themeCardBg,
                if (ThemeManager.isCurrentThemeLight()) Color.argb(215, 255, 255, 255) else Color.argb(46, 20, 30, 52)
            ),
            cornerRadiusDp = cornerDp,
            strokeWidthDp = strokeDp,
            context = this
        )

    private fun badgeSurface(tone: Int) = GradientDrawable().apply {
        cornerRadius = dp(12f).toFloat()
        setColor(ColorUtils.setAlphaComponent(tone, 36))
        setStroke(dp(1f), ColorUtils.setAlphaComponent(tone, 130))
    }

    private fun applyWindowInsets() {
        val baseTop = dp(12f)
        val baseBottom = dp(24f)
        ViewCompat.setOnApplyWindowInsetsListener(binding.scrollView) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            v.updatePadding(top = bars.top + baseTop, bottom = bars.bottom + baseBottom)
            insets
        }
    }

    private fun applyCrystalTheme() {
        val accent = ThemeManager.getThemeAccentColor()
        val errorColor = resolveAttrColor(R.attr.themeError, ThemeManager.getThemeWarningColor())

        binding.btnBack.background = cardSurface(null, 16f, 1f)
        binding.lockHeroCard.background = cardSurface(accent, 24f, 1.3f)
        LiquidGlass.applySoft(binding.lockHeroCard, radiusDp = 24f)

        binding.lockEmblemContainer.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(ColorUtils.setAlphaComponent(accent, 34))
            setStroke(dp(1.4f), ColorUtils.setAlphaComponent(accent, 145))
        }
        emblemPulse = ObjectAnimator.ofFloat(binding.ivLockEmblem, View.ALPHA, 1f, 0.55f).apply {
            duration = 1200L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }

        binding.tvTargetBadge.background = badgeSurface(accent)
        binding.tvTargetBadge.setTextColor(accent)

        binding.tvPasswordError.background = badgeSurface(errorColor)
        binding.tvPasswordError.setTextColor(errorColor)

        binding.btnUnlock.background = GradientDrawable().apply {
            cornerRadius = dp(16f).toFloat()
            setColor(ColorUtils.setAlphaComponent(accent, 238))
        }
        binding.btnUnlock.setTextColor(onColorInk(accent))
    }

    private fun submit() {
        if (busy) return
        if (!AuthManager.isSignedIn) {
            showError(getString(R.string.owner_pw_need_account))
            return
        }
        val editable = binding.etPassword.text
        val len = editable?.length ?: 0
        if (len == 0) {
            showError("Enter the owner password.")
            return
        }
        val chars = CharArray(len)
        editable?.getChars(0, len, chars, 0)
        setBusy(true)
        binding.tvPasswordError.visibility = View.GONE

        lifecycleScope.launch {
            val result = OwnerDashboardClient.verify(chars)
            chars.fill('\u0000')
            setBusy(false)
            when (result) {
                is OwnerResult.Ok -> {
                    binding.etPassword.setText("")
                    routeUnlocked()
                }
                is OwnerResult.Locked -> showError(getString(R.string.owner_pw_locked, formatWait(result.retryAfterSec)))
                OwnerResult.Denied -> showError(getString(R.string.owner_pw_denied))
                OwnerResult.Unavailable -> showError(getString(R.string.owner_pw_unavailable))
                OwnerResult.Network -> showError(getString(R.string.owner_pw_network))
                OwnerResult.NotSignedIn -> showError(getString(R.string.owner_pw_need_account))
                else -> showError(getString(R.string.owner_pw_error))
            }
        }
    }

    private fun routeUnlocked() {
        val wantsSelfImprove = intent.getStringExtra(EXTRA_TARGET) == TARGET_SELF_IMPROVE &&
            SelfImproveAccess.isOwner()
        val next: Class<*> = if (wantsSelfImprove) SelfImproveActivity::class.java
        else OwnerDashboardActivity::class.java
        startActivity(Intent(this, next))
        finish()
    }

    private fun setBusy(value: Boolean) {
        busy = value
        binding.btnUnlock.isEnabled = !value
        binding.btnUnlock.alpha = if (value) 0.72f else 1f
        binding.etPassword.isEnabled = !value
        binding.btnUnlock.text = getString(if (value) R.string.owner_pw_verifying else R.string.owner_pw_unlock)
    }

    private fun showError(message: String) {
        binding.tvPasswordError.text = message
        binding.tvPasswordError.visibility = View.VISIBLE
        ObjectAnimator.ofFloat(binding.lockHeroCard, View.TRANSLATION_X, 0f, dp(8f).toFloat()).apply {
            duration = 320L
            interpolator = CycleInterpolator(3f)
            start()
        }
    }

    private fun formatWait(seconds: Int): String =
        if (seconds >= 60) "${(seconds + 59) / 60} min" else "$seconds s"

    private fun resolveAttrColor(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (theme.resolveAttribute(attr, tv, true)) tv.data else fallback
    }

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_TARGET = "target"
        const val TARGET_SELF_IMPROVE = "self_improve"
    }
}
