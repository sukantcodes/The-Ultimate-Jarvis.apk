package com.jarvis.assistant.ui.auth

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.R
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.auth.AuthSession
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

/**
 * Switch account and Log out, on one separate screen. Everything here is a raised 3D block, each separate from the next,
 * and the blocks rise into place one after another. Colours come from the selected app theme.
 */
class AccountSwitcherActivity : AppCompatActivity() {

    private lateinit var scroll: ScrollView
    private lateinit var column: LinearLayout
    private var statusView: TextView? = null
    private var logoutPanel: View? = null
    private var logoutButton: View? = null
    private var busy = false

    private val addAccount = registerForActivityResult(AuthActivity.RequireAccount()) { signedIn ->
        // The new account is now the active one: reload the app on it.
        if (signedIn) reloadApp()
    }

    // Theme colours, resolved once the theme overlay is applied.
    private var accent = 0
    private var cardFace = 0
    private var textPrimary = 0
    private var textSecondary = 0
    private var textMuted = 0
    private var success = 0
    private var danger = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        AuthManager.init(applicationContext)
        resolveColors()

        val root = FrameLayout(this)
        ThemeManager.applyDynamicBackground(root)
        scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(40))
        }
        scroll.addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(root)

        scroll.setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            insets
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!busy) finish()
            }
        })

        if (!AuthManager.isSignedIn) {
            // Nothing to switch or leave while signed out.
            finish()
            return
        }
        build()
    }

    // ── Colours and sizes ───────────────────────────────────────────────────────────────────────

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun attrColor(attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        if (!theme.resolveAttribute(attr, tv, true)) return fallback
        return if (tv.resourceId != 0) ContextCompat.getColor(this, tv.resourceId) else tv.data
    }

    private fun resolveColors() {
        accent = ThemeManager.getThemeAccentColor()
        val card = attrColor(R.attr.themeCardBg, ColorUtils.blendARGB(accent, Color.BLACK, 0.8f))
        cardFace = ColorUtils.setAlphaComponent(card, 255)
        textPrimary = attrColor(R.attr.themeTextPrimary, Color.WHITE)
        textSecondary = attrColor(R.attr.themeTextSecondary, ColorUtils.setAlphaComponent(textPrimary, 200))
        textMuted = attrColor(R.attr.themeTextMuted, ColorUtils.setAlphaComponent(textPrimary, 150))
        success = ThemeManager.getThemeSuccessColor()
        danger = ContextCompat.getColor(this, R.color.status_red)
    }

    /** Text colour that stays readable on a solid [face]. */
    private fun inkOn(face: Int): Int = if (ColorUtils.calculateLuminance(face) > 0.5) Color.BLACK else Color.WHITE

    // ── Screen ──────────────────────────────────────────────────────────────────────────────────

    private fun build() {
        column.removeAllViews()
        val active = AuthManager.session.value
        val others = AuthManager.savedAccounts().filter { it.userId != active?.userId }
        val rising = mutableListOf<View>()

        // Header: back + title
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = label("←", 22f, textPrimary, bold = true).apply {
            gravity = Gravity.CENTER
            minimumWidth = dp(52)
            minimumHeight = dp(52)
            contentDescription = getString(R.string.drawer_account_cancel)
            setOnClickListener { if (!busy) finish() }
        }
        Depth3D.raise(back, cardFace, depthDp = 5f, radiusDp = 16f)
        header.addView(back, LinearLayout.LayoutParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT))
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, 0, 0)
        }
        titles.addView(label(getString(R.string.account_screen_title), 26f, textPrimary, bold = true))
        titles.addView(label(getString(R.string.account_screen_subtitle), 13f, textMuted))
        header.addView(titles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(header, spaced(bottom = 22))
        rising += header

        statusView = label("", 14f, textSecondary).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(8), 0, dp(8), dp(12))
        }
        column.addView(statusView)

        // Current account
        if (active != null) {
            val hero = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(20), dp(24), dp(20), dp(22))
            }
            hero.addView(avatar(active, 76), LinearLayout.LayoutParams(dp(76), dp(76)))
            hero.addView(
                label(displayName(active), 20f, textPrimary, bold = true).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(14) }
            )
            if (active.email.isNotBlank() && active.email != displayName(active)) {
                hero.addView(label(active.email, 14f, textSecondary).apply { gravity = Gravity.CENTER })
            }
            val chip = label(getString(R.string.account_active_chip), 12f, success, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat()
                    setColor(ColorUtils.setAlphaComponent(success, 38))
                    setStroke(dp(1), ColorUtils.setAlphaComponent(success, 120))
                }
            }
            hero.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(12) })
            val ent = com.jarvis.assistant.subscription.SubscriptionManager.entitlement.value
            val planTone = if (ent.isPermanent) ThemeManager.getThemeWarningColor() else if (ent.isProActive) accent else textSecondary
            val planChip = label("PLAN · ${ent.badgeText()}", 11f, planTone, bold = true).apply {
                gravity = Gravity.CENTER
                minHeight = dp(44)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = ThemeManager.createDynamicCardDrawable(
                    strokeColor = ColorUtils.setAlphaComponent(planTone, 110),
                    fillColor = ColorUtils.setAlphaComponent(planTone, 28),
                    cornerRadiusDp = 20f,
                    strokeWidthDp = 1f,
                    context = this@AccountSwitcherActivity
                )
                setOnClickListener {
                    startActivity(Intent(this@AccountSwitcherActivity, com.jarvis.assistant.ui.subscription.ProSubscriptionActivity::class.java))
                }
            }
            hero.addView(planChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) })
            Depth3D.raise(hero, cardFace, depthDp = 9f, radiusDp = 26f, interactive = false)
            column.addView(hero, spaced(bottom = 26))
            rising += hero
        }

        // Other saved accounts
        column.addView(sectionLabel(getString(R.string.account_section_switch)), spaced(bottom = 10))
        if (others.isEmpty()) {
            column.addView(label(getString(R.string.account_none_other), 14f, textMuted).apply {
                setPadding(dp(4), dp(2), dp(4), dp(8))
            }, spaced(bottom = 12))
        } else {
            others.forEach { account ->
                val row = accountRow(account)
                column.addView(row, spaced(bottom = 14))
                rising += row
            }
        }

        // Add another account
        val addFace = accent
        val add = actionButton(getString(R.string.drawer_account_add), "＋", addFace, inkOn(addFace)).apply {
            setOnClickListener { if (!busy) addAccount.launch(Unit) }
        }
        column.addView(add, spaced(top = 8, bottom = 16))
        rising += add

        // Log out
        val out = actionButton(getString(R.string.drawer_account_logout), "⎋", danger, inkOn(danger)).apply {
            setOnClickListener { if (!busy) showLogoutConfirm() }
        }
        logoutButton = out
        column.addView(out, spaced(bottom = 4))
        rising += out

        logoutPanel = buildLogoutPanel(active).also {
            it.visibility = View.GONE
            column.addView(it, spaced(top = 4, bottom = 8))
        }

        riseIn(rising)
    }

    private fun spaced(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply {
                topMargin = dp(top)
                bottomMargin = dp(bottom)
            }

    private fun label(text: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) typeface = Typeface.create(typeface, Typeface.BOLD)
        includeFontPadding = false
    }

    private fun sectionLabel(text: String) = label(text.uppercase(), 12f, textMuted, bold = true).apply {
        letterSpacing = 0.14f
        setPadding(dp(6), 0, 0, 0)
    }

    private fun displayName(account: AuthSession): String =
        account.displayName.ifBlank { account.email.substringBefore('@').ifBlank { getString(R.string.drawer_account_fallback) } }

    private fun avatar(account: AuthSession, sizeDp: Int): View {
        val initial = displayName(account).trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        val face = accent
        return TextView(this).apply {
            text = initial
            gravity = Gravity.CENTER
            setTextColor(inkOn(face))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeDp * 0.4f)
            typeface = Typeface.create(typeface, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Depth3D.lighten(face, 0.25f), face, Depth3D.darken(face, 0.15f))
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(2), Depth3D.lighten(face, 0.4f))
            }
            elevation = dp(4).toFloat()
        }
    }

    private fun accountRow(account: AuthSession): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72)
            setPadding(dp(14), dp(12), dp(16), dp(12))
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.account_switch_to_format, account.email.ifBlank { displayName(account) })
        }
        row.addView(avatar(account, 46), LinearLayout.LayoutParams(dp(46), dp(46)))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
        }
        texts.addView(label(displayName(account), 16f, textPrimary, bold = true).apply { maxLines = 1 })
        if (account.email.isNotBlank()) {
            texts.addView(label(account.email, 13f, textSecondary).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(label("›", 26f, accent, bold = true))
        Depth3D.raise(row, ColorUtils.blendARGB(cardFace, accent, 0.12f), depthDp = 7f, radiusDp = 22f)
        row.setOnClickListener { switchTo(account) }
        return row
    }

    private fun actionButton(text: String, icon: String, face: Int, ink: Int): LinearLayout {
        val button = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(60)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            isClickable = true
            isFocusable = true
            contentDescription = text
        }
        button.addView(label(icon, 20f, ink, bold = true).apply { setPadding(0, 0, dp(12), 0) })
        button.addView(label(text, 17f, ink, bold = true))
        Depth3D.raise(button, face, depthDp = 8f, radiusDp = 22f)
        return button
    }

    private fun buildLogoutPanel(active: AuthSession?): View {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(16))
        }
        panel.addView(label(getString(R.string.drawer_account_logout_title), 18f, textPrimary, bold = true))
        val who = active?.email?.ifBlank { null } ?: getString(R.string.drawer_account_fallback)
        panel.addView(label(getString(R.string.drawer_account_logout_message, who), 14f, textSecondary).apply {
            setPadding(0, dp(8), 0, dp(16))
        })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cancel = actionButton(getString(R.string.drawer_account_cancel), "✕", cardFace, textPrimary).apply {
            setOnClickListener { if (!busy) hideLogoutConfirm() }
        }
        val confirm = actionButton(getString(R.string.drawer_account_logout), "⎋", danger, inkOn(danger)).apply {
            setOnClickListener { if (!busy) logOut() }
        }
        buttons.addView(cancel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        buttons.addView(confirm, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        panel.addView(buttons)
        Depth3D.raise(panel, cardFace, depthDp = 9f, radiusDp = 26f, interactive = false)
        return panel
    }

    // ── Motion ──────────────────────────────────────────────────────────────────────────────────

    /** Blocks rise into place one after another, each with a small overshoot. */
    private fun riseIn(views: List<View>) {
        views.forEachIndexed { index, view ->
            view.alpha = 0f
            view.translationY = dp(36).toFloat()
            view.scaleX = 0.94f
            view.scaleY = 0.94f
            view.animate()
                .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(70L * index)
                .setDuration(460L)
                .setInterpolator(OvershootInterpolator(1.1f))
                .start()
        }
    }

    private fun showLogoutConfirm() {
        val panel = logoutPanel ?: return
        logoutButton?.animate()?.alpha(0f)?.setDuration(160L)?.withEndAction { logoutButton?.visibility = View.GONE }?.start()
        panel.visibility = View.VISIBLE
        panel.alpha = 0f
        panel.scaleX = 0.92f
        panel.scaleY = 0.92f
        panel.translationY = dp(24).toFloat()
        panel.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
            .setDuration(380L).setInterpolator(OvershootInterpolator(1.3f)).start()
        scroll.post { scroll.smoothScrollTo(0, column.bottom) }
    }

    private fun hideLogoutConfirm() {
        val panel = logoutPanel ?: return
        panel.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(180L)
            .withEndAction { panel.visibility = View.GONE }.start()
        logoutButton?.apply {
            visibility = View.VISIBLE
            animate().alpha(1f).setDuration(220L).start()
        }
    }

    // ── Actions ─────────────────────────────────────────────────────────────────────────────────

    private fun setBusy(value: Boolean, message: String?) {
        busy = value
        column.alpha = if (value) 0.6f else 1f
        statusView?.apply {
            text = message.orEmpty()
            setTextColor(textSecondary)
            visibility = if (message.isNullOrBlank()) View.GONE else View.VISIBLE
        }
    }

    private fun switchTo(account: AuthSession) {
        if (busy) return
        setBusy(true, getString(R.string.account_switching_format, account.email.ifBlank { displayName(account) }))
        lifecycleScope.launch {
            when (val result = AuthManager.switchAccount(account.userId)) {
                is AuthResult.Success -> reloadApp()
                is AuthResult.Failure -> {
                    setBusy(false, null)
                    build()
                    statusView?.apply {
                        text = result.message
                        setTextColor(danger)
                        visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun logOut() {
        if (busy) return
        setBusy(true, getString(R.string.account_logging_out))
        lifecycleScope.launch {
            AuthManager.signOut()
            // Back to the sign-in screen with a clean back stack. Guest data on the device is untouched.
            startActivity(
                Intent(this@AccountSwitcherActivity, AuthActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
            finish()
        }
    }

    /** Everything on screen belongs to an account, so the app reloads on the newly active one. */
    private fun reloadApp() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        finish()
    }
}
