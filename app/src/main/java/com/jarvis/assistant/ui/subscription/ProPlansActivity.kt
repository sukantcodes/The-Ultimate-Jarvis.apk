package com.jarvis.assistant.ui.subscription

import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jarvis.assistant.subscription.BillingInterval
import com.jarvis.assistant.subscription.CurrencyCode
import com.jarvis.assistant.subscription.SubscriptionManager
import com.jarvis.assistant.subscription.SubscriptionPolicy
import com.jarvis.assistant.ui.subscription.ProUiKit.proTap
import com.jarvis.assistant.util.ThemeManager

/**
 * Interactive Plans, Dual-Currency Pricing (₹ INR / $ USD), Full 18-Row Feature Matrix,
 * FAQ Accordion, and Prepaid Pass Checkout Preview Sheet.
 */
class ProPlansActivity : AppCompatActivity() {

    private lateinit var column: LinearLayout
    private var interval: BillingInterval = BillingInterval.YEAR
    private var currency: CurrencyCode = CurrencyCode.AUTO
    private val expandedFaq = mutableSetOf<Int>()

    private data class FeatureRow(val category: String, val label: String, val freeVal: String, val proVal: String)

    private val matrix = listOf(
        FeatureRow("Core (Always Free)", "Live Voice & Wake Word", "✓ Free", "✓ Free"),
        FeatureRow("Core (Always Free)", "ChatBox & File Previews", "✓ Free", "✓ Free"),
        FeatureRow("Core (Always Free)", "Phone Control, Clock & Gallery", "✓ Free", "✓ Free"),
        FeatureRow("Core (Always Free)", "Unlimited BYOK API Keys", "✓ Free", "✓ Free"),
        FeatureRow("Core (Always Free)", "Core Themes & Standard Orbs", "✓ Free", "✓ Free"),
        FeatureRow("AI & Power", "Hosted Daily Request Quota", "100 / day", "1,000 / day"),
        FeatureRow("AI & Power", "Hosted Monthly Request Quota", "500 / mo", "10,000 / mo"),
        FeatureRow("AI & Power", "Multi-Key Auto Rotation", "—", "✓ Included"),
        FeatureRow("AI & Power", "Agent Team Mode Runs", "2 / day", "Unlimited"),
        FeatureRow("Voice & Persona", "Live Call Voices", "Standard", "All 30 Voices"),
        FeatureRow("Voice & Persona", "Extended Kyraa / Ultron Moods", "Standard", "✓ Extended"),
        FeatureRow("Automation & MCP", "Active Schedules & Rules", "Up to 3", "Unlimited"),
        FeatureRow("Automation & MCP", "Connected MCP Apps", "Up to 5", "81+ Unlimited"),
        FeatureRow("Creation & Sync", "Pro PPTX / PDF / Web Templates", "Standard", "✓ Watermark-free"),
        FeatureRow("Creation & Sync", "Cloud Sync (Skills & Memory)", "Local (3)", "✓ Encrypted"),
        FeatureRow("Creation & Sync", "Paired Devices", "1 Device", "Up to 5"),
        FeatureRow("Cosmetics", "Exclusive Pro Orbs & 4K Scenes", "—", "✓ Unlocked"),
        FeatureRow("Perks", "Early-Access Beta Channel", "—", "✓ Included")
    )

    private val faqs = listOf(
        "Will basic JARVIS features ever get locked?" to "Never. Voice, wake word, ChatBox, phone automation, Clock, Gallery, local skills, core themes, and unlimited BYOK keys stay Free forever.",
        "Does JARVIS Pro auto-charge my card?" to "No. Prepaid Passes cover 30 or 365 days with zero automatic renewals. Buying early simply stacks extra days onto your expiry.",
        "How do manual Activation Keys work?" to "Paste any JRV-PRO-XXXX-XXXX-XXXX key inside the Redeem screen. Keys can grant fixed days, Lifetime access, or Founder badges.",
        "What happens if Pro expires?" to "Zero data loss! Your schedules, MCP configs, local skills, and memories stay intact. Extra items simply pause cleanly until renewed."
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        currency = SubscriptionManager.preferences().preferredCurrency
        val (root, col) = ProUiKit.scaffold(this)
        column = col
        setContentView(root)
        render()
    }

    private fun render() {
        val pal = ProUiKit.palette(this)
        val effectiveCur = SubscriptionPolicy.detectCurrency(currency)
        val views = mutableListOf<View>()
        column.removeAllViews()

        val hdr = ProUiKit.header(this, pal, "PLANS & PRICING", "Compare Free vs Pro")
        column.addView(hdr, ProUiKit.spaced(this, bottomDp = 14))
        views += hdr

        // Interval + Currency controls
        val controls = ProUiKit.glassCard(this, pal, cornerDp = 22f, paddingDp = 12)
        controls.addView(equalRow(this, 8, listOf(
            ProUiKit.segmentChip(this, pal, "30 Days", interval == BillingInterval.MONTH) {
                interval = BillingInterval.MONTH; render()
            },
            ProUiKit.segmentChip(this, pal, "365 Days · Save 37%", interval == BillingInterval.YEAR) {
                interval = BillingInterval.YEAR; render()
            }
        )), ProUiKit.spaced(this, bottomDp = 8))
        controls.addView(equalRow(this, 6, listOf(
            ProUiKit.segmentChip(this, pal, "Auto Region", currency == CurrencyCode.AUTO) {
                currency = CurrencyCode.AUTO; render()
            },
            ProUiKit.segmentChip(this, pal, "₹ INR", currency == CurrencyCode.INR) {
                currency = CurrencyCode.INR; render()
            },
            ProUiKit.segmentChip(this, pal, "$ USD", currency == CurrencyCode.USD) {
                currency = CurrencyCode.USD; render()
            }
        )))
        column.addView(controls, ProUiKit.spaced(this, bottomDp = 14))
        views += controls

        val monthly = SubscriptionPolicy.DEFAULT_PRO_PRICES.first { it.interval == BillingInterval.MONTH && it.currency == effectiveCur.wire }
        val yearly = SubscriptionPolicy.DEFAULT_PRO_PRICES.first { it.interval == BillingInterval.YEAR && it.currency == effectiveCur.wire }
        val activePrice = if (interval == BillingInterval.YEAR) yearly else monthly
        val priceFormatted = SubscriptionPolicy.formatPriceMinor(activePrice.amountMinor, effectiveCur.wire)
        val compareFormatted = activePrice.compareAtMinor?.let { SubscriptionPolicy.formatPriceMinor(it, effectiveCur.wire) }
        val savings = SubscriptionPolicy.savingsPercent(monthly.amountMinor, yearly.amountMinor)

        // Pro Hero Card
        val proCard = ProUiKit.glassCard(this, pal, highlighted = true, cornerDp = 26f, paddingDp = 20)
        val topBadges = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topBadges.addView(ProUiKit.pill(this, "JARVIS PRO", pal.accent, filled = true))
        topBadges.addView(
            ProUiKit.pill(this, if (interval == BillingInterval.YEAR) "SAVE $savings%" else "PREPAID 30D", pal.warning),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = ProUiKit.dp(this@ProPlansActivity, 8)
            }
        )
        proCard.addView(topBadges)

        val priceLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(0, ProUiKit.dp(this@ProPlansActivity, 12), 0, ProUiKit.dp(this@ProPlansActivity, 4))
        }
        priceLine.addView(TextView(this).apply {
            text = priceFormatted
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(pal.textPrimary)
        })
        if (compareFormatted != null) {
            priceLine.addView(TextView(this).apply {
                text = "  $compareFormatted"
                paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(pal.textSecondary)
            })
        }
        priceLine.addView(TextView(this).apply {
            text = if (interval == BillingInterval.YEAR) "  / 365 days" else "  / 30 days"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(pal.textSecondary)
        })
        proCard.addView(priceLine)

        if (interval == BillingInterval.YEAR) {
            val perMo = SubscriptionPolicy.formatPriceMinor(activePrice.amountMinor / 12, effectiveCur.wire)
            proCard.addView(TextView(this).apply {
                text = "Only $perMo / month · zero auto-debit"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(pal.accent)
            }, ProUiKit.spaced(this, bottomDp = 12))
        } else {
            proCard.addView(ProUiKit.bodyText(this, pal, "Stackable 30-day Prepaid Pass · zero auto-debit", 12.5f), ProUiKit.spaced(this, bottomDp = 12))
        }

        proCard.addView(ProUiKit.primaryButton(this, pal, "Preview Prepaid Checkout ($priceFormatted)") {
            showCheckoutPreviewSheet(pal, effectiveCur.wire, priceFormatted, activePrice.interval.days)
        }, ProUiKit.spaced(this, bottomDp = 10))
        proCard.addView(equalRow(this, 8, listOf(
            ProUiKit.outlineButton(this, pal, "7-Day Free Trial", pal.success) {
                ProUiKit.showPreviewDialog(
                    this, "7-Day Free Trial",
                    "The trial screen is ready! Once connected to the Neon backend, eligible verified accounts will unlock 7 days of Pro with zero card required."
                )
            },
            ProUiKit.outlineButton(this, pal, "Activate Key", pal.warning) {
                startActivity(Intent(this, ProRedeemActivity::class.java))
            }
        )))
        column.addView(proCard, ProUiKit.spaced(this, bottomDp = 14))
        views += proCard

        // Free Forever Summary Card
        val freeCard = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 18)
        val fTop = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fTop.addView(ProUiKit.cardTitle(this, pal, "JARVIS Free Forever", 17f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fTop.addView(ProUiKit.pill(this, if (effectiveCur == CurrencyCode.INR) "₹0" else "$0", pal.success, filled = true))
        freeCard.addView(fTop, ProUiKit.spaced(this, bottomDp = 6))
        freeCard.addView(ProUiKit.bodyText(this, pal,
            "Every basic voice, wake word, ChatBox, phone automation, Clock, Gallery, core theme & orb, and unlimited BYOK API key feature stays free forever.",
            12.5f))
        column.addView(freeCard, ProUiKit.spaced(this, bottomDp = 16))
        views += freeCard

        // Full Categorized Feature Comparison Matrix
        column.addView(ProUiKit.sectionLabel(this, pal, "Full Feature Comparison"))
        val tableCard = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 16)
        var lastCat = ""
        matrix.forEachIndexed { idx, row ->
            if (row.category != lastCat) {
                lastCat = row.category
                tableCard.addView(TextView(this).apply {
                    text = row.category.uppercase()
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    letterSpacing = 0.12f
                    setTextColor(pal.accent)
                    setPadding(0, if (idx == 0) 0 else ProUiKit.dp(this@ProPlansActivity, 12), 0, ProUiKit.dp(this@ProPlansActivity, 6))
                })
            }
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, ProUiKit.dp(this@ProPlansActivity, 7), 0, ProUiKit.dp(this@ProPlansActivity, 7))
            }
            line.addView(TextView(this).apply {
                text = row.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(pal.textPrimary)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.45f))
            line.addView(TextView(this).apply {
                text = row.freeVal
                gravity = Gravity.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(pal.textSecondary)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.72f))
            line.addView(TextView(this).apply {
                text = row.proVal
                gravity = Gravity.END
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(pal.accent)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f))
            tableCard.addView(line)
            if (idx < matrix.lastIndex && matrix[idx + 1].category == row.category) {
                tableCard.addView(ProUiKit.divider(this, pal), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
            }
        }
        column.addView(tableCard, ProUiKit.spaced(this, bottomDp = 16))
        views += tableCard

        // FAQ Accordion
        column.addView(ProUiKit.sectionLabel(this, pal, "Frequently Asked Questions"))
        val faqCard = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 16)
        faqs.forEachIndexed { idx, (q, a) ->
            val open = idx in expandedFaq
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = ProUiKit.dp(this@ProPlansActivity, 48)
                setPadding(0, ProUiKit.dp(this@ProPlansActivity, 8), 0, ProUiKit.dp(this@ProPlansActivity, 8))
                proTap()
                setOnClickListener {
                    if (open) expandedFaq.remove(idx) else expandedFaq.add(idx)
                    render()
                }
            }
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(TextView(this).apply {
                text = q
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(pal.textPrimary)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            head.addView(TextView(this).apply {
                text = if (open) "−" else "+"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTextColor(pal.accent)
            })
            item.addView(head)
            if (open) {
                item.addView(ProUiKit.bodyText(this, pal, a, 12.5f), ProUiKit.spaced(this, bottomDp = 2, topDp = 6))
            }
            faqCard.addView(item)
            if (idx < faqs.lastIndex) {
                faqCard.addView(ProUiKit.divider(this, pal), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
            }
        }
        column.addView(faqCard, ProUiKit.spaced(this, bottomDp = 12))
        views += faqCard

        ProUiKit.revealStaggered(views)
    }

    private fun showCheckoutPreviewSheet(pal: ProUiKit.Palette, currencyCode: String, formattedTotal: String, days: Int) {
        val sheet = BottomSheetDialog(this)
        val root = ProUiKit.glassCard(this, pal, highlighted = true, cornerDp = 28f, paddingDp = 22)
        root.addView(ProUiKit.pill(this, "CHECKOUT PREVIEW · $currencyCode", pal.accent, filled = true),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(ProUiKit.cardTitle(this, pal, "JARVIS Pro ($days Days)", 20f), ProUiKit.spaced(this, bottomDp = 8, topDp = 10))
        root.addView(ProUiKit.bodyText(this, pal, "Prepaid stackable pass · Total: $formattedTotal · Zero auto-debit.", 13.5f),
            ProUiKit.spaced(this, bottomDp = 12))

        val agree = CheckBox(this).apply {
            text = "I understand Prepaid Pro Passes are non-refundable after activation (7-day trial available first)."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(pal.textSecondary)
            minHeight = ProUiKit.dp(this@ProPlansActivity, 48)
        }
        root.addView(agree, ProUiKit.spaced(this, bottomDp = 14))

        root.addView(ProUiKit.primaryButton(this, pal, "Proceed (Gateway Connects Later)") {
            if (!agree.isChecked) {
                ProUiKit.toast(this, "Please confirm the no-refund policy checkbox first.")
                return@primaryButton
            }
            sheet.dismiss()
            ProUiKit.showPreviewDialog(
                this, "Free Payment Gateway Pending",
                "Your checkout UI is 100% ready! Once you connect your chosen free payment gateway, this button will launch real verified checkout cleanly."
            )
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ProUiKit.dp(this, 48)))

        sheet.setContentView(root)
        sheet.show()
    }
}
