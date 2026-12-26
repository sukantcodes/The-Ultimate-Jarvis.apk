package com.jarvis.assistant.ui.subscription

import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.util.ThemeManager

/**
 * Tabbed Orders & Invoices, Activated Keys History, and Paired Devices Seat Manager (UI preview mode).
 */
class ProBillingHistoryActivity : AppCompatActivity() {

    private enum class Tab(val label: String) {
        ORDERS("Orders"),
        KEYS("Key History"),
        DEVICES("Devices")
    }

    private lateinit var column: LinearLayout
    private var tab: Tab = Tab.ORDERS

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
        val views = mutableListOf<View>()
        column.removeAllViews()

        val hdr = ProUiKit.header(this, pal, "HISTORY & SEATS", "Devices & Billing")
        column.addView(hdr, ProUiKit.spaced(this, bottomDp = 14))
        views += hdr

        val tabCard = ProUiKit.glassCard(this, pal, cornerDp = 20f, paddingDp = 6)
        tabCard.addView(equalRow(this, 6, Tab.entries.map { t ->
            ProUiKit.segmentChip(this, pal, t.label, tab == t) { tab = t; render() }
        }))
        column.addView(tabCard, ProUiKit.spaced(this, bottomDp = 14))
        views += tabCard

        when (tab) {
            Tab.ORDERS -> {
                val card = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 18)
                card.addView(ProUiKit.cardTitle(this, pal, "Prepaid Orders & Invoices", 16f))
                card.addView(ProUiKit.bodyText(this, pal, "Sample receipt layout preview — real orders appear here after gateway wiring.", 12f),
                    ProUiKit.spaced(this, bottomDp = 12, topDp = 4))
                card.addView(ProUiKit.navRow(
                    this, pal, "▤", "JARVIS Pro · 365-Day Pass",
                    "Invoice JAR-2026-0001 • UI Sample • ₹1,499",
                    badge = "SAMPLE", badgeColor = pal.warning
                ) {
                    ProUiKit.showPreviewDialog(
                        this, "Receipt Preview (JAR-2026-0001)",
                        "Plan: JARVIS Pro (365 Days Prepaid)\nSubtotal: ₹2,388\nYearly Discount: −₹889\nTotal Paid: ₹1,499\nPolicy: Non-refundable after activation\n\nReal downloadable invoices appear here once live payments connect."
                    )
                })
                column.addView(card, ProUiKit.spaced(this, bottomDp = 12))
                views += card
            }
            Tab.KEYS -> {
                val card = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 18)
                card.addView(ProUiKit.cardTitle(this, pal, "Activated License Keys", 16f))
                card.addView(ProUiKit.bodyText(this, pal,
                    "Keys redeemed from your website Admin panel are logged here with masked IDs and exact grant durations.",
                    12.5f), ProUiKit.spaced(this, bottomDp = 12, topDp = 4))
                val sample = ProUiKit.glassCard(this, pal, cornerDp = 16f, paddingDp = 14)
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(this).apply {
                    text = "JRV-PRO-••••-••••-7K9M"
                    typeface = android.graphics.Typeface.MONOSPACE
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setTextColor(pal.textPrimary)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(ProUiKit.pill(this, "+30D SAMPLE", pal.success))
                sample.addView(row)
                card.addView(sample)
                column.addView(card, ProUiKit.spaced(this, bottomDp = 12))
                views += card
            }
            Tab.DEVICES -> {
                val seatCard = ProUiKit.glassCard(this, pal, highlighted = true, cornerDp = 24f, paddingDp = 18)
                seatCard.addView(equalRow(this, 8, listOf(
                    ProUiKit.metricTile(this, pal, "Active Seats", "1 / 1 Free", pal.accent),
                    ProUiKit.metricTile(this, pal, "Pro Capacity", "Up to 5", pal.success)
                )))
                column.addView(seatCard, ProUiKit.spaced(this, bottomDp = 14))
                views += seatCard

                val devCard = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 18)
                devCard.addView(ProUiKit.cardTitle(this, pal, "Signed-in Android Devices", 16f), ProUiKit.spaced(this, bottomDp = 10))
                val thisRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val meta = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                meta.addView(ProUiKit.cardTitle(this, pal, Build.MODEL ?: "This Android Phone", 14.5f))
                meta.addView(ProUiKit.bodyText(this, pal, "Android ${Build.VERSION.RELEASE} • JARVIS v${BuildConfig.VERSION_NAME}", 12f))
                thisRow.addView(meta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                thisRow.addView(ProUiKit.pill(this, "THIS DEVICE", pal.success, filled = true))
                devCard.addView(thisRow, ProUiKit.spaced(this, bottomDp = 12))
                devCard.addView(ProUiKit.outlineButton(this, pal, "Manage / Remove Extra Devices", pal.textSecondary) {
                    ProUiKit.showPreviewDialog(
                        this, "Device Seat Control",
                        "When connected to Neon, you'll be able to revoke old phones from this screen anytime to free up a Pro seat immediately."
                    )
                })
                column.addView(devCard, ProUiKit.spaced(this, bottomDp = 12))
                views += devCard
            }
        }

        ProUiKit.revealStaggered(views)
    }
}
