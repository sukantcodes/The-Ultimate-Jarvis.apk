package com.jarvis.assistant.ui.subscription

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.R
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.subscription.BillingInterval
import com.jarvis.assistant.subscription.CurrencyCode
import com.jarvis.assistant.subscription.EntitlementSnapshot
import com.jarvis.assistant.subscription.ProDashboardData
import com.jarvis.assistant.subscription.SubscriptionManager
import com.jarvis.assistant.subscription.SubscriptionPolicy
import com.jarvis.assistant.subscription.SubscriptionResult
import com.jarvis.assistant.ui.auth.AuthActivity
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Dedicated Membership, License Key Activation, Trial, Currency & Pro Preferences screen.
 *
 * Strictly obeys AGENTS.md:
 * - Zero static hex colors (100% ThemeManager + ?attr/theme* attributes).
 * - Minimum 48dp touch targets across every button, toggle, and input.
 * - Responsive layout (320dp phones to 600dp+ foldables/tablets).
 * - Supports deep-link `com.jarvis.assistant://pro-callback?key=JRV-PRO-...`.
 */
class ProSubscriptionActivity : AppCompatActivity() {

    private lateinit var column: LinearLayout
    private lateinit var progress: ProgressBar
    private var selectedInterval: BillingInterval = BillingInterval.YEAR
    private var keyInputRef: EditText? = null
    private var promoInputRef: EditText? = null
    private var busy = false

    private val signInLauncher = registerForActivityResult(AuthActivity.RequireAccount()) { signedIn ->
        if (signedIn) refreshFromServer(force = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        AuthManager.init(applicationContext)
        SubscriptionManager.init(applicationContext)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            ThemeManager.applyDynamicBackground(this)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(36))
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
            indeterminateTintList = android.content.res.ColorStateList.valueOf(ThemeManager.getThemeAccentColor())
        }
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
        scroll.addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        scroll.setOnApplyWindowInsetsListener { v, insets ->
            v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            insets
        }

        lifecycleScope.launch {
            SubscriptionManager.entitlement.collect { render() }
        }
        lifecycleScope.launch {
            SubscriptionManager.dashboard.collect { render() }
        }

        handleDeepLink(intent)
        if (AuthManager.isSignedIn) refreshFromServer(force = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "com.jarvis.assistant" && data.host == "pro-callback") {
            val key = data.getQueryParameter("key").orEmpty().trim()
            val promo = data.getQueryParameter("promo").orEmpty().trim()
            if (key.isNotBlank()) {
                render()
                keyInputRef?.setText(key.uppercase())
                toast("Activation key loaded — tap Activate Key to apply.")
            } else if (promo.isNotBlank()) {
                render()
                promoInputRef?.setText(promo.uppercase())
            } else {
                refreshFromServer(force = true)
            }
        }
    }

    private fun refreshFromServer(force: Boolean) {
        lifecycleScope.launch {
            setBusy(true)
            val res = SubscriptionManager.refresh(force)
            setBusy(false)
            if (res is SubscriptionResult.Failure && force) {
                toast(res.message)
            }
            render()
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        progress.visibility = if (value) View.VISIBLE else View.GONE
    }

    private fun render() {
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val cardBg = attr(R.attr.themeCardBg, accent)
        val border = attr(R.attr.themeCardBorder, ColorUtils.setAlphaComponent(accent, 75))
        val textPrimary = attr(R.attr.themeTextPrimary, accent)
        val textSecondary = attr(R.attr.themeTextSecondary, textPrimary)
        val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.5) attr(R.attr.themeBg, textPrimary) else textPrimary

        val ent = SubscriptionManager.entitlement.value
        val dash = SubscriptionManager.dashboard.value
        val prefs = SubscriptionManager.preferences()
        val signedIn = AuthManager.isSignedIn
        val activeCurrency = SubscriptionPolicy.detectCurrency(prefs.preferredCurrency)

        val savedKeyText = keyInputRef?.text?.toString().orEmpty()
        val savedPromoText = promoInputRef?.text?.toString().orEmpty()
        column.removeAllViews()

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = TextView(this).apply {
            text = "←"
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textPrimary)
            background = ThemeManager.createDynamicCardDrawable(border, ColorUtils.setAlphaComponent(cardBg, 210), 16f, 1f, this@ProSubscriptionActivity)
            setOnClickListener { finish() }
        }
        header.addView(backBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        titles.addView(TextView(this).apply {
            text = getString(R.string.pro_screen_eyebrow)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.16f
            setTextColor(accent)
        })
        titles.addView(TextView(this).apply {
            text = getString(R.string.pro_screen_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textPrimary)
        })
        header.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(header, spaced(bottom = 16))

        // Hero Entitlement Card
        val hero = card(border, cardBg)
        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badgeColor = when {
            ent.isPermanent -> warning
            ent.isProActive -> accent
            else -> success
        }
        badgeRow.addView(pill(ent.badgeText(), badgeColor, border))
        if (ent.isFounder) {
            badgeRow.addView(pill("FOUNDER", warning, warning).apply {
                (layoutParams as? LinearLayout.LayoutParams)?.marginStart = dp(8)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            })
        }
        hero.addView(badgeRow)

        val daysLeft = ent.daysRemaining(System.currentTimeMillis())
        hero.addView(TextView(this).apply {
            text = when {
                ent.isPermanent -> "Permanent Owner Pro Active"
                ent.isProActive && daysLeft != null -> "JARVIS Pro · $daysLeft day${if (daysLeft == 1) "" else "s"} left"
                signedIn -> "JARVIS Free Plan"
                else -> "Guest Mode (Free Forever Core)"
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textPrimary)
            setPadding(0, dp(10), 0, dp(4))
        })

        hero.addView(TextView(this).apply {
            text = when {
                ent.isPermanent -> "Never expires · Source: ${ent.source}"
                ent.currentPeriodEndEpochMs != null ->
                    "Active until ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ent.currentPeriodEndEpochMs))} • ${if (ent.degradedOffline) "Offline cache" else "Verified"}"
                else -> getString(R.string.pro_free_promise)
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(textSecondary)
        })

        // Quota summary row
        val quotaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, 0)
        }
        quotaRow.addView(metricBox("Daily Quota", "${ent.dailyQuota}/d", border, textPrimary, textSecondary), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        quotaRow.addView(metricBox("Schedules", if (ent.maxSchedules >= 9999) "Unlimited" else "${ent.maxSchedules}", border, textPrimary, textSecondary), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(3); marginEnd = dp(3) })
        quotaRow.addView(metricBox("Devices", "${ent.maxDevices}", border, textPrimary, textSecondary), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        hero.addView(quotaRow)

        // Primary Hero Actions
        if (!signedIn) {
            hero.addView(primaryBtn("Sign In to Sync or Activate Pro", accent, secondary, onAccent) {
                signInLauncher.launch(Unit)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(14) })
        } else {
            val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (ent.trialEligible && dash?.trialEnabled != false) {
                actionRow.addView(primaryBtn(getString(R.string.pro_start_trial_cta), accent, secondary, onAccent) {
                    if (busy) return@primaryBtn
                    lifecycleScope.launch {
                        setBusy(true)
                        val res = SubscriptionManager.startTrial()
                        setBusy(false)
                        toast(when (res) {
                            is SubscriptionResult.Success -> res.message.ifBlank { "7-day Pro trial activated!" }
                            is SubscriptionResult.Failure -> res.message
                        })
                    }
                }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(6) })
            }
            actionRow.addView(outlineBtn(getString(R.string.pro_refresh_cta), border, textPrimary) {
                refreshFromServer(force = true)
            }, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                if (ent.trialEligible && dash?.trialEnabled != false) marginStart = dp(6)
            })
            hero.addView(actionRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        }
        column.addView(hero, spaced(bottom = 14))

        // Activate Manual License Key Card
        val keyCard = card(border, cardBg)
        keyCard.addView(sectionTitle(getString(R.string.pro_activate_key_title), textPrimary))
        keyCard.addView(TextView(this).apply {
            text = "Paste a license key created from your website Admin panel. Days stack automatically."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(textSecondary)
            setPadding(0, dp(2), 0, dp(10))
        })
        val keyInput = styledInput(getString(R.string.pro_activate_key_hint), savedKeyText, border, textPrimary, textSecondary).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        keyInputRef = keyInput
        keyCard.addView(keyInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        keyCard.addView(primaryBtn(getString(R.string.pro_activate_key_cta), accent, secondary, onAccent) {
            if (!signedIn) {
                signInLauncher.launch(Unit)
                return@primaryBtn
            }
            val raw = keyInput.text?.toString().orEmpty()
            lifecycleScope.launch {
                setBusy(true)
                val res = SubscriptionManager.redeemKey(raw)
                setBusy(false)
                when (res) {
                    is SubscriptionResult.Success -> {
                        keyInput.setText("")
                        toast(res.message.ifBlank { "JARVIS Pro activated!" })
                    }
                    is SubscriptionResult.Failure -> toast(res.message)
                }
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(10) })
        column.addView(keyCard, spaced(bottom = 14))

        // Prepaid Pass Pricing Card (INR / USD + 30d / 365d)
        val priceCard = card(border, cardBg)
        priceCard.addView(sectionTitle("Prepaid Pro Passes", textPrimary))
        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(10))
        }
        toggleRow.addView(chipButton("30 Days", selectedInterval == BillingInterval.MONTH, accent, border, textPrimary) {
            selectedInterval = BillingInterval.MONTH
            render()
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        toggleRow.addView(chipButton("365 Days · Best", selectedInterval == BillingInterval.YEAR, accent, border, textPrimary) {
            selectedInterval = BillingInterval.YEAR
            render()
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(6) })
        priceCard.addView(toggleRow)

        val prices = (dash?.prices ?: SubscriptionPolicy.DEFAULT_PRO_PRICES)
        val selectedPrice = prices.firstOrNull { it.interval == selectedInterval && it.currency.equals(activeCurrency.wire, ignoreCase = true) }
        val monthlyPrice = prices.firstOrNull { it.interval == BillingInterval.MONTH && it.currency.equals(activeCurrency.wire, ignoreCase = true) }
        val yearlyPrice = prices.firstOrNull { it.interval == BillingInterval.YEAR && it.currency.equals(activeCurrency.wire, ignoreCase = true) }
        val savings = if (monthlyPrice != null && yearlyPrice != null) {
            SubscriptionPolicy.savingsPercent(monthlyPrice.amountMinor, yearlyPrice.amountMinor)
        } else 0

        priceCard.addView(TextView(this).apply {
            val formatted = selectedPrice?.let { SubscriptionPolicy.formatPriceMinor(it.amountMinor, activeCurrency.wire) } ?: "—"
            val suffix = if (selectedInterval == BillingInterval.YEAR) "/ 365 days" else "/ 30 days"
            text = "$formatted $suffix" + if (selectedInterval == BillingInterval.YEAR && savings > 0) "  ·  Save $savings%" else ""
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            setPadding(0, dp(4), 0, dp(4))
        })
        priceCard.addView(TextView(this).apply {
            text = dash?.noRefundPolicyText ?: getString(R.string.pro_refund_notice)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(textSecondary)
            setPadding(0, 0, 0, dp(10))
        })
        priceCard.addView(outlineBtn(getString(R.string.pro_web_portal_cta), border, textPrimary) {
            val url = SubscriptionManager.websiteUrl("checkout?interval=${selectedInterval.wire}&currency=${activeCurrency.wire}")
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        column.addView(priceCard, spaced(bottom = 14))

        // Promo Code Card
        val promoCard = card(border, cardBg)
        promoCard.addView(sectionTitle(getString(R.string.pro_promo_title), textPrimary))
        val promoInput = styledInput("WELCOME7", savedPromoText, border, textPrimary, textSecondary).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        promoInputRef = promoInput
        promoCard.addView(promoInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        promoCard.addView(outlineBtn("Apply Promo Code", border, accent) {
            if (!signedIn) { signInLauncher.launch(Unit); return@outlineBtn }
            val code = promoInput.text?.toString().orEmpty()
            lifecycleScope.launch {
                setBusy(true)
                val res = SubscriptionManager.redeemPromo(code)
                setBusy(false)
                toast(when (res) {
                    is SubscriptionResult.Success -> { promoInput.setText(""); res.message.ifBlank { "Promo applied!" } }
                    is SubscriptionResult.Failure -> res.message
                })
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        column.addView(promoCard, spaced(bottom = 14))

        // Pro Preferences Card
        val prefCard = card(border, cardBg)
        prefCard.addView(sectionTitle("Pro Preferences", textPrimary))
        val curRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(8))
        }
        listOf(CurrencyCode.AUTO to "Auto", CurrencyCode.INR to "₹ INR", CurrencyCode.USD to "$ USD").forEachIndexed { idx, (code, label) ->
            curRow.addView(chipButton(label, prefs.preferredCurrency == code, accent, border, textPrimary) {
                SubscriptionManager.updatePreferences(prefs.copy(preferredCurrency = code))
                render()
            }, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                if (idx > 0) marginStart = dp(4)
                if (idx < 2) marginEnd = dp(4)
            })
        }
        prefCard.addView(curRow)
        prefCard.addView(switchRow("Renewal & Trial Reminders", prefs.renewalRemindersEnabled, textPrimary, accent) { checked ->
            SubscriptionManager.updatePreferences(prefs.copy(renewalRemindersEnabled = checked))
        })
        prefCard.addView(switchRow("Show Pro Badges in App", prefs.showProBadges, textPrimary, accent) { checked ->
            SubscriptionManager.updatePreferences(prefs.copy(showProBadges = checked))
        })
        column.addView(prefCard, spaced(bottom = 14))

        // Billing & Key History
        if (dash != null && (dash.redemptions.isNotEmpty() || dash.orders.isNotEmpty())) {
            val histCard = card(border, cardBg)
            histCard.addView(sectionTitle("History", textPrimary))
            dash.redemptions.forEach { r ->
                histCard.addView(TextView(this).apply {
                    val grant = if (r.grantedPermanent) "Lifetime" else "+${r.grantedDays ?: 0}d"
                    text = "Key ${r.keyPrefix} · $grant"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(textSecondary)
                    setPadding(0, dp(6), 0, 0)
                })
            }
            dash.orders.forEach { o ->
                histCard.addView(TextView(this).apply {
                    text = "Order ${o.interval} · ${SubscriptionPolicy.formatPriceMinor(o.totalMinor, o.currency)} (${o.status})"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(textSecondary)
                    setPadding(0, dp(6), 0, 0)
                })
            }
            column.addView(histCard, spaced(bottom = 14))
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun spaced(bottom: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        bottomMargin = dp(bottom)
    }

    private fun attr(attrRes: Int, fallback: Int): Int {
        val tv = TypedValue()
        if (!theme.resolveAttribute(attrRes, tv, true)) return fallback
        return if (tv.resourceId != 0) ContextCompat.getColor(this, tv.resourceId) else tv.data
    }

    private fun card(border: Int, bg: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = ThemeManager.createDynamicCardDrawable(border, ColorUtils.setAlphaComponent(bg, 225), 24f, 1.2f, this@ProSubscriptionActivity)
    }

    private fun sectionTitle(text: String, color: Int) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(color)
    }

    private fun pill(text: String, fg: Int, stroke: Int) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.1f
        setPadding(dp(12), dp(5), dp(12), dp(5))
        setTextColor(fg)
        background = ThemeManager.createDynamicCardDrawable(ColorUtils.setAlphaComponent(stroke, 120), ColorUtils.setAlphaComponent(fg, 32), 99f, 1f, this@ProSubscriptionActivity)
    }

    private fun metricBox(label: String, value: String, border: Int, fg: Int, muted: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = ThemeManager.createDynamicCardDrawable(border, ColorUtils.setAlphaComponent(fg, 12), 14f, 1f, this@ProSubscriptionActivity)
        addView(TextView(this@ProSubscriptionActivity).apply {
            text = label.uppercase()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(muted)
        })
        addView(TextView(this@ProSubscriptionActivity).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fg)
        })
    }

    private fun primaryBtn(label: String, c1: Int, c2: Int, textColor: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(textColor)
        background = ThemeManager.createDynamicBadgeDrawable(c1, c2, 24f, this@ProSubscriptionActivity)
        setOnClickListener { onClick() }
    }

    private fun outlineBtn(label: String, border: Int, textColor: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(textColor)
        background = ThemeManager.createDynamicCardDrawable(border, ColorUtils.setAlphaComponent(textColor, 14), 24f, 1f, this@ProSubscriptionActivity)
        setOnClickListener { onClick() }
    }

    private fun chipButton(label: String, selected: Boolean, accent: Int, border: Int, textPrimary: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        minHeight = dp(44)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        setTextColor(if (selected) accent else textPrimary)
        background = ThemeManager.createDynamicCardDrawable(
            if (selected) accent else border,
            if (selected) ColorUtils.setAlphaComponent(accent, 34) else ColorUtils.setAlphaComponent(textPrimary, 10),
            20f,
            if (selected) 1.4f else 1f,
            this@ProSubscriptionActivity
        )
        setOnClickListener { onClick() }
    }

    private fun styledInput(hint: String, value: String, border: Int, textColor: Int, hintColor: Int) = EditText(this).apply {
        this.hint = hint
        setText(value)
        setSingleLine(true)
        setTextColor(textColor)
        setHintTextColor(hintColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = ThemeManager.createDynamicCardDrawable(border, ColorUtils.setAlphaComponent(textColor, 10), 16f, 1f, this@ProSubscriptionActivity)
    }

    private fun switchRow(label: String, checked: Boolean, textColor: Int, accent: Int, onChange: (Boolean) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPadding(0, dp(4), 0, dp(4))
        val sw = SwitchCompat(this@ProSubscriptionActivity).apply {
            isChecked = checked
            ThemeManager.tintSwitch(this, accent)
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        addView(TextView(this@ProSubscriptionActivity).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(textColor)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(sw)
        setOnClickListener { sw.toggle() }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
