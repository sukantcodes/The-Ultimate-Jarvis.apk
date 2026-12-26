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
import com.jarvis.assistant.util.ThemeManager

/**
 * Animated Usage Meters, Quota Comparison (Free vs Pro), Reset Timers,
 * and Zero-Data-Loss Downgrade Guarantee screen (UI preview mode).
 */
class ProUsageLimitsActivity : AppCompatActivity() {

    private data class Meter(val title: String, val used: String, val freeCap: String, val proCap: String, val pct: Int)

    private val meters = listOf(
        Meter("Hosted Daily Requests", "24 used", "100 / day", "1,000 / day", 24),
        Meter("Hosted Monthly Requests", "92 used", "500 / mo", "10,000 / mo", 18),
        Meter("Agent Team Mode Runs", "1 used", "2 / day", "Unlimited", 50),
        Meter("Active Schedules & Rules", "2 active", "3 max", "Unlimited", 66),
        Meter("Connected MCP Apps", "3 linked", "5 max", "81+ Unlimited", 60),
        Meter("Cloud Lifetime Skills", "2 synced", "3 local", "Unlimited", 66),
        Meter("Paired Android Devices", "1 paired", "1 max", "Up to 5", 100)
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        val (root, column) = ProUiKit.scaffold(this)
        setContentView(root)
        val pal = ProUiKit.palette(this)
        val views = mutableListOf<View>()

        val hdr = ProUiKit.header(this, pal, "QUOTAS & METERS", "Usage & Limits")
        column.addView(hdr, ProUiKit.spaced(this, bottomDp = 14))
        views += hdr

        val banner = ProUiKit.previewBanner(this, pal, "Showing sample UI meters — live counters sync once connected.")
        column.addView(banner, ProUiKit.spaced(this, bottomDp = 14))
        views += banner

        // Reset Timers Card
        val resets = ProUiKit.glassCard(this, pal, highlighted = true, cornerDp = 24f, paddingDp = 16)
        resets.addView(equalRow(this, 8, listOf(
            ProUiKit.metricTile(this, pal, "Daily Reset", "00:00 UTC", pal.accent),
            ProUiKit.metricTile(this, pal, "Monthly Reset", "1st of Month", pal.secondary)
        )))
        column.addView(resets, ProUiKit.spaced(this, bottomDp = 14))
        views += resets

        // Meters Card
        column.addView(ProUiKit.sectionLabel(this, pal, "Live Resource Allowances"))
        val card = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 18)
        meters.forEachIndexed { idx, m ->
            val tone = when {
                m.pct >= 85 -> pal.warning
                m.pct >= 55 -> pal.accent
                else -> pal.success
            }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(ProUiKit.cardTitle(this, pal, m.title, 13.5f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(TextView(this).apply {
                text = m.used
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(tone)
            })
            card.addView(top)
            card.addView(ProUiKit.animatedBar(this, pal, m.pct, tone), ProUiKit.spaced(this, bottomDp = 4, topDp = 6))
            card.addView(TextView(this).apply {
                text = "Free: ${m.freeCap}   •   Pro: ${m.proCap}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(pal.textSecondary)
            }, ProUiKit.spaced(this, bottomDp = if (idx < meters.lastIndex) 12 else 2))
        }
        column.addView(card, ProUiKit.spaced(this, bottomDp = 16))
        views += card

        // Zero-Data-Loss Downgrade Guarantee
        val safe = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 18)
        safe.addView(ProUiKit.pill(this, "ZERO-DATA-LOSS GUARANTEE", pal.success, filled = true),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        safe.addView(ProUiKit.cardTitle(this, pal, "What happens if Pro expires?", 16f), ProUiKit.spaced(this, bottomDp = 4, topDp = 10))
        safe.addView(ProUiKit.bodyText(
            this, pal,
            "JARVIS never deletes your data. Extra schedules, MCP apps, local skills, and memories remain safely stored and simply pause until you renew or remove extras.",
            12.5f
        ), ProUiKit.spaced(this, bottomDp = 12))
        safe.addView(ProUiKit.primaryButton(this, pal, "Expand Limits with Pro") {
            startActivity(Intent(this, ProPlansActivity::class.java))
        })
        column.addView(safe, ProUiKit.spaced(this, bottomDp = 10))
        views += safe

        ProUiKit.revealStaggered(views)
    }
}
