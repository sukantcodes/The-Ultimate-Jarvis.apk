package com.jarvis.assistant.ui.subscription

import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.subscription.SubscriptionManager
import com.jarvis.assistant.ui.subscription.ProUiKit.proTap
import com.jarvis.assistant.util.ThemeManager

/**
 * Flagship JARVIS Pro Membership Hub (UI-only preview mode until live backend wiring).
 *
 * Includes:
 * - Animated rotating Orb Emblem Hero Card (dynamically themed)
 * - Visual State Preview Tabs (Free / Trial / Pro / Owner Life) — purely visual, NEVER grants Pro!
 * - Animated Daily & Monthly Quota Meters
 * - 2×2 Quick Grid launching Plans, Redeem Key, Usage & Limits, and Devices & Billing
 * - Full navigation card for Pro Preferences, Perks Showcase, Billing Help & Policies
 * - Free-Forever Core Promise footer
 */
class ProSubscriptionActivity : AppCompatActivity() {

    private enum class PreviewTier(val label: String) {
        FREE("Free"),
        TRIAL("Trial"),
        PRO("Pro"),
        OWNER("Owner Life")
    }

    private lateinit var column: LinearLayout
    private var previewTier: PreviewTier = PreviewTier.FREE
    private var deepLinkKey: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        AuthManager.init(applicationContext)
        SubscriptionManager.init(applicationContext)

        val (root, col) = ProUiKit.scaffold(this)
        column = col
        setContentView(root)

        handleDeepLink(intent)
        render()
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
            if (key.isNotBlank()) {
                deepLinkKey = key
                startActivity(Intent(this, ProRedeemActivity::class.java).putExtra(ProRedeemActivity.EXTRA_KEY, key))
            }
        }
    }

    private fun render() {
        val pal = ProUiKit.palette(this)
        val views = mutableListOf<View>()
        column.removeAllViews()

        // Top Header
        val hdr = ProUiKit.header(
            this, pal,
            getString(R.string.pro_screen_eyebrow),
            getString(R.string.pro_screen_title),
            trailing = listOf(
                ProUiKit.iconAction(this, pal, "⚿", "Activate Key") {
                    startActivity(Intent(this, ProRedeemActivity::class.java).putExtra(ProRedeemActivity.EXTRA_KEY, deepLinkKey))
                },
                ProUiKit.iconAction(this, pal, "⚙", "Pro Preferences") {
                    startActivity(Intent(this, ProPreferencesActivity::class.java))
                }
            )
        )
        column.addView(hdr, ProUiKit.spaced(this, bottomDp = 14))
        views += hdr

        // Honest UI Preview Banner
        val banner = ProUiKit.previewBanner(
            this, pal,
            "UI Preview Mode — every screen & option is ready; live billing & activation connect next."
        )
        column.addView(banner, ProUiKit.spaced(this, bottomDp = 14))
        views += banner

        // Visual Tier Preview Switcher
        val switchWrap = ProUiKit.glassCard(this, pal, cornerDp = 20f, paddingDp = 6)
        val switchRow = equalRow(this, 6, PreviewTier.entries.map { tier ->
            ProUiKit.segmentChip(this, pal, tier.label, previewTier == tier) {
                previewTier = tier
                render()
            }
        })
        switchWrap.addView(switchRow)
        column.addView(switchWrap, ProUiKit.spaced(this, bottomDp = 14))
        views += switchWrap

        // Hero Membership Card (reflects selected visual preview ONLY)
        val hero = ProUiKit.glassCard(this, pal, highlighted = previewTier != PreviewTier.FREE, cornerDp = 28f, paddingDp = 20)
        val heroTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroTop.addView(
            frameSpacer(this, ProOrbEmblemView(this, pal.accent, pal.secondary), 68, 68),
            LinearLayout.LayoutParams(ProUiKit.dp(this, 68), ProUiKit.dp(this, 68))
        )

        val (badge, tone, heading, subline, dailyCap, monthlyCap, schedulesCap, deviceCap, pctDaily, pctMonth) =
            when (previewTier) {
                PreviewTier.FREE -> HeroSpec(
                    "FREE", pal.success, "JARVIS Free Forever",
                    "All basic voice, ChatBox, BYOK & phone automation active",
                    "100 / d", "500 / mo", "3 Rules", "1 Device", 24, 18
                )
                PreviewTier.TRIAL -> HeroSpec(
                    "TRIAL · 7D", pal.accent, "Pro Free Trial",
                    "Full Pro access preview · zero auto-debit · ends in 7 days",
                    "1,000 / d", "10k / mo", "Unlimited", "5 Devices", 12, 8
                )
                PreviewTier.PRO -> HeroSpec(
                    "PRO · 365D", pal.accent, "JARVIS Pro Power Pass",
                    "Prepaid pass preview · stackable days · next reminder in 358d",
                    "1,000 / d", "10k / mo", "Unlimited", "5 Devices", 34, 22
                )
                PreviewTier.OWNER -> HeroSpec(
                    "PRO · LIFE", pal.warning, "Permanent Owner Pro",
                    "Founder access preview · never expires · server-protected",
                    "1,000 / d", "10k / mo", "Unlimited", "5 Devices", 9, 6
                )
            }

        val heroMeta = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ProUiKit.dp(this@ProSubscriptionActivity, 14), 0, 0, 0)
        }
        val badges = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        badges.addView(ProUiKit.pill(this, badge, tone, filled = true))
        if (previewTier == PreviewTier.OWNER || previewTier == PreviewTier.PRO) {
            badges.addView(
                ProUiKit.pill(this, if (previewTier == PreviewTier.OWNER) "FOUNDER" else "PREPAID", pal.warning),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = ProUiKit.dp(this@ProSubscriptionActivity, 6)
                }
            )
        }
        heroMeta.addView(badges)
        heroMeta.addView(ProUiKit.cardTitle(this, pal, heading, 19f), ProUiKit.spaced(this, bottomDp = 2, topDp = 8))
        val accountEmail = AuthManager.session.value?.email?.ifBlank { null } ?: "Guest Mode (preview)"
        heroMeta.addView(ProUiKit.bodyText(this, pal, accountEmail, 11.5f))
        heroTop.addView(heroMeta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        hero.addView(heroTop, ProUiKit.spaced(this, bottomDp = 10))
        hero.addView(ProUiKit.bodyText(this, pal, subline, 12.5f), ProUiKit.spaced(this, bottomDp = 14))

        // 3 Metric Tiles
        hero.addView(
            equalRow(this, 8, listOf(
                ProUiKit.metricTile(this, pal, "Daily Quota", dailyCap, tone),
                ProUiKit.metricTile(this, pal, "Schedules", schedulesCap, pal.accent),
                ProUiKit.metricTile(this, pal, "Devices", deviceCap, pal.secondary)
            )),
            ProUiKit.spaced(this, bottomDp = 14)
        )

        // Animated Quota Bars
        hero.addView(meterLabel(pal, "Daily Requests (sample preview)", "$pctDaily% · $dailyCap"))
        hero.addView(ProUiKit.animatedBar(this, pal, pctDaily, tone), ProUiKit.spaced(this, bottomDp = 10, topDp = 4))
        hero.addView(meterLabel(pal, "Monthly Requests (sample preview)", "$pctMonth% · $monthlyCap"))
        hero.addView(ProUiKit.animatedBar(this, pal, pctMonth, pal.secondary), ProUiKit.spaced(this, bottomDp = 16, topDp = 4))

        // Hero CTAs
        hero.addView(
            equalRow(this, 10, listOf(
                ProUiKit.primaryButton(this, pal, if (previewTier == PreviewTier.FREE) "View Pro Plans" else "Extend Pass") {
                    startActivity(Intent(this, ProPlansActivity::class.java))
                },
                ProUiKit.outlineButton(this, pal, "Activate Key", pal.accent) {
                    startActivity(Intent(this, ProRedeemActivity::class.java))
                }
            ))
        )
        column.addView(hero, ProUiKit.spaced(this, bottomDp = 18))
        views += hero

        // 2x2 Quick Access Hub Grid
        val hubLabel = ProUiKit.sectionLabel(this, pal, "Membership Suite")
        column.addView(hubLabel)
        val row1 = equalRow(this, 12, listOf(
            quickTile(pal, "◈", "Plans & Pricing", "₹ INR / \$ USD · Compare", pal.accent) {
                startActivity(Intent(this, ProPlansActivity::class.java))
            },
            quickTile(pal, "⚿", "Keys & Promos", "Redeem JRV-PRO key", pal.warning) {
                startActivity(Intent(this, ProRedeemActivity::class.java))
            }
        ))
        val row2 = equalRow(this, 12, listOf(
            quickTile(pal, "▤", "Usage & Limits", "Meters & reset timers", pal.success) {
                startActivity(Intent(this, ProUsageLimitsActivity::class.java))
            },
            quickTile(pal, "◉", "Devices & Billing", "Seats, orders & receipts", pal.secondary) {
                startActivity(Intent(this, ProBillingHistoryActivity::class.java))
            }
        ))
        column.addView(row1, ProUiKit.spaced(this, bottomDp = 12))
        column.addView(row2, ProUiKit.spaced(this, bottomDp = 18))
        views += row1
        views += row2

        // Full Navigation Card
        column.addView(ProUiKit.sectionLabel(this, pal, "More Pro Options"))
        val moreCard = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 16)
        moreCard.addView(ProUiKit.navRow(
            this, pal, "✦", "Exclusive Pro Perks Showcase",
            "30 voices, Pro orbs, 4K scenes, Team Mode & templates",
            badge = "PREVIEW", badgeColor = pal.accent
        ) { startActivity(Intent(this, ProPerksShowcaseActivity::class.java)) })
        moreCard.addView(ProUiKit.divider(this, pal), ProUiKit.spaced(this, bottomDp = 2, topDp = 2).apply { height = 1 })
        moreCard.addView(ProUiKit.navRow(
            this, pal, "⚙", "Pro Preferences & Alerts",
            "Currency (INR/USD), renewal alerts, badges & sync security",
            iconTint = pal.secondary
        ) { startActivity(Intent(this, ProPreferencesActivity::class.java)) })
        moreCard.addView(ProUiKit.divider(this, pal), ProUiKit.spaced(this, bottomDp = 2, topDp = 2).apply { height = 1 })
        moreCard.addView(ProUiKit.navRow(
            this, pal, "?", "Billing Help & Support",
            "Report key activation or order issues with auto-context",
            iconTint = pal.success
        ) { startActivity(Intent(this, ProSupportActivity::class.java)) })
        moreCard.addView(ProUiKit.divider(this, pal), ProUiKit.spaced(this, bottomDp = 2, topDp = 2).apply { height = 1 })
        moreCard.addView(ProUiKit.navRow(
            this, pal, "§", "Terms, Privacy & No-Refund Policy",
            "7-day trial available · Prepaid passes are non-refundable",
            iconTint = pal.warning
        ) { ProUiKit.showPolicySheet(this) })
        column.addView(moreCard, ProUiKit.spaced(this, bottomDp = 16))
        views += moreCard

        // Free-Forever Promise Footer
        val footer = ProUiKit.glassCard(this, pal, cornerDp = 22f, paddingDp = 16)
        footer.addView(TextView(this).apply {
            text = "★  " + getString(R.string.pro_free_promise)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(pal.success)
            gravity = Gravity.CENTER
        })
        column.addView(footer, ProUiKit.spaced(this, bottomDp = 8))
        views += footer

        ProUiKit.revealStaggered(views)
    }

    private fun quickTile(
        pal: ProUiKit.Palette,
        symbol: String,
        title: String,
        subtitle: String,
        tone: Int,
        onClick: () -> Unit
    ): LinearLayout = ProUiKit.glassCard(this, pal, cornerDp = 22f, paddingDp = 15).apply {
        isClickable = true
        isFocusable = true
        minimumHeight = ProUiKit.dp(this@ProSubscriptionActivity, 108)
        proTap()
        setOnClickListener { onClick() }
        addView(TextView(this@ProSubscriptionActivity).apply {
            text = symbol
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(tone)
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ColorUtils.setAlphaComponent(tone, 80),
                fillColor = ColorUtils.setAlphaComponent(tone, 28),
                cornerRadiusDp = 13f,
                strokeWidthDp = 1f,
                context = this@ProSubscriptionActivity
            )
        }, LinearLayout.LayoutParams(ProUiKit.dp(this@ProSubscriptionActivity, 40), ProUiKit.dp(this@ProSubscriptionActivity, 40)))
        addView(ProUiKit.cardTitle(this@ProSubscriptionActivity, pal, title, 14.5f), ProUiKit.spaced(this@ProSubscriptionActivity, bottomDp = 2, topDp = 10))
        addView(ProUiKit.bodyText(this@ProSubscriptionActivity, pal, subtitle, 11.5f))
    }

    private fun meterLabel(pal: ProUiKit.Palette, left: String, right: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(TextView(this@ProSubscriptionActivity).apply {
            text = left
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(pal.textSecondary)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(TextView(this@ProSubscriptionActivity).apply {
            text = right
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(pal.textPrimary)
        })
    }

    private data class HeroSpec(
        val badge: String,
        val tone: Int,
        val heading: String,
        val subline: String,
        val dailyCap: String,
        val monthlyCap: String,
        val schedulesCap: String,
        val deviceCap: String,
        val pctDaily: Int,
        val pctMonth: Int
    )
}
