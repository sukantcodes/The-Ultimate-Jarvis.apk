package com.jarvis.assistant.ui.subscription

import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.subscription.CurrencyCode
import com.jarvis.assistant.subscription.SubscriptionManager
import com.jarvis.assistant.util.ThemeManager

/**
 * Full Pro Settings & Preferences screen (persists local UI preferences cleanly; live sync deferred).
 */
class ProPreferencesActivity : AppCompatActivity() {

    private lateinit var column: LinearLayout
    private var quietHours = true
    private var upgradeHints = true
    private var profilePill = true
    private var betaChannel = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        val (root, col) = ProUiKit.scaffold(this)
        column = col
        setContentView(root)
        render()
    }

    private fun render() {
        val pal = ProUiKit.palette(this)
        val prefs = SubscriptionManager.preferences()
        val views = mutableListOf<View>()
        column.removeAllViews()

        val hdr = ProUiKit.header(this, pal, "PRO SETTINGS", "Preferences & Alerts")
        column.addView(hdr, ProUiKit.spaced(this, bottomDp = 14))
        views += hdr

        // Currency
        column.addView(ProUiKit.sectionLabel(this, pal, "Currency & Region"))
        val curCard = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 16)
        curCard.addView(ProUiKit.bodyText(this, pal, "Auto-detect uses your phone locale (India → ₹ INR, Global → $ USD).", 12f),
            ProUiKit.spaced(this, bottomDp = 10))
        curCard.addView(equalRow(this, 6, listOf(
            ProUiKit.segmentChip(this, pal, "Auto", prefs.preferredCurrency == CurrencyCode.AUTO) {
                SubscriptionManager.updatePreferences(prefs.copy(preferredCurrency = CurrencyCode.AUTO))
                render()
            },
            ProUiKit.segmentChip(this, pal, "₹ INR", prefs.preferredCurrency == CurrencyCode.INR) {
                SubscriptionManager.updatePreferences(prefs.copy(preferredCurrency = CurrencyCode.INR))
                render()
            },
            ProUiKit.segmentChip(this, pal, "$ USD", prefs.preferredCurrency == CurrencyCode.USD) {
                SubscriptionManager.updatePreferences(prefs.copy(preferredCurrency = CurrencyCode.USD))
                render()
            }
        )))
        column.addView(curCard, ProUiKit.spaced(this, bottomDp = 16))
        views += curCard

        // Alerts & Reminders
        column.addView(ProUiKit.sectionLabel(this, pal, "Alerts & Reminders"))
        val alertCard = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 16)
        alertCard.addView(ProUiKit.switchRow(
            this, pal, "Renewal & Trial Reminders",
            "Notify 7 days, 3 days, and 24 hours before expiry",
            prefs.renewalRemindersEnabled
        ) { SubscriptionManager.updatePreferences(prefs.copy(renewalRemindersEnabled = it)) })
        alertCard.addView(ProUiKit.divider(this, pal), ProUiKit.spaced(this, bottomDp = 2, topDp = 2).apply { height = 1 })

        val threshLabel = TextView(this).apply {
            text = "Low-Quota Alert Threshold: ${prefs.lowQuotaAlertPercent}%"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(pal.textPrimary)
            setPadding(0, ProUiKit.dp(this@ProPreferencesActivity, 10), 0, ProUiKit.dp(this@ProPreferencesActivity, 4))
        }
        val seek = SeekBar(this).apply {
            max = 45 // maps 50..95%
            progress = (prefs.lowQuotaAlertPercent - 50).coerceIn(0, 45)
            progressTintList = android.content.res.ColorStateList.valueOf(pal.accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(pal.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    val pct = 50 + value
                    threshLabel.text = "Low-Quota Alert Threshold: $pct%"
                    if (fromUser) {
                        val cur = SubscriptionManager.preferences()
                        SubscriptionManager.updatePreferences(cur.copy(lowQuotaAlertPercent = pct))
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }
        alertCard.addView(threshLabel)
        alertCard.addView(seek, ProUiKit.spaced(this, bottomDp = 8))
        alertCard.addView(ProUiKit.divider(this, pal), ProUiKit.spaced(this, bottomDp = 2, topDp = 2).apply { height = 1 })
        alertCard.addView(ProUiKit.switchRow(
            this, pal, "Respect Quiet Hours & Calls",
            "Never interrupt active voice calls, alarms or DND",
            quietHours
        ) { quietHours = it })
        column.addView(alertCard, ProUiKit.spaced(this, bottomDp = 16))
        views += alertCard

        // Interface & Display
        column.addView(ProUiKit.sectionLabel(this, pal, "Interface & Display"))
        val uiCard = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 16)
        uiCard.addView(ProUiKit.switchRow(
            this, pal, "Show Pro Badges in App",
            "Display subtle PRO pills on optional power items",
            prefs.showProBadges
        ) { SubscriptionManager.updatePreferences(prefs.copy(showProBadges = it)) })
        uiCard.addView(ProUiKit.divider(this, pal), ProUiKit.spaced(this, bottomDp = 2, topDp = 2).apply { height = 1 })
        uiCard.addView(ProUiKit.switchRow(
            this, pal, "Plan Pill on Settings Profile Card",
            "Keep compact FREE / PRO status pill visible",
            profilePill
        ) { profilePill = it })
        uiCard.addView(ProUiKit.divider(this, pal), ProUiKit.spaced(this, bottomDp = 2, topDp = 2).apply { height = 1 })
        uiCard.addView(ProUiKit.switchRow(
            this, pal, "Calm Upgrade Hints (Max 1 / 24h)",
            "Never spam or pop up unexpectedly",
            upgradeHints
        ) { upgradeHints = it })
        uiCard.addView(ProUiKit.divider(this, pal), ProUiKit.spaced(this, bottomDp = 2, topDp = 2).apply { height = 1 })
        uiCard.addView(ProUiKit.switchRow(
            this, pal, "Early-Access Beta Channel (Pro Perk)",
            "Receive beta build alerts before general rollout",
            betaChannel
        ) { betaChannel = it })
        column.addView(uiCard, ProUiKit.spaced(this, bottomDp = 16))
        views += uiCard

        // Sync & Security
        column.addView(ProUiKit.sectionLabel(this, pal, "Verification & Security"))
        val secCard = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 16)
        secCard.addView(ProUiKit.navRow(
            this, pal, "⛨", "Offline Grace & Clock Protection",
            "72h grace window · Monotonic elapsedRealtime guard",
            badge = "ACTIVE", badgeColor = pal.success, iconTint = pal.success
        ) {
            ProUiKit.showPreviewDialog(
                this, "Security Posture",
                "Entitlements are cached strictly inside EncryptedSharedPreferences keyed per account, with a 72-hour offline grace window and monotonic clock-tamper defense."
            )
        })
        secCard.addView(ProUiKit.divider(this, pal), ProUiKit.spaced(this, bottomDp = 2, topDp = 2).apply { height = 1 })
        secCard.addView(ProUiKit.navRow(
            this, pal, "↻", "Sync Status Now",
            "Last checked: UI preview (not connected yet)",
            iconTint = pal.accent
        ) { ProUiKit.toast(this, "Live sync connects when backend endpoints go live.") })
        column.addView(secCard, ProUiKit.spaced(this, bottomDp = 10))
        views += secCard

        ProUiKit.revealStaggered(views)
    }
}
