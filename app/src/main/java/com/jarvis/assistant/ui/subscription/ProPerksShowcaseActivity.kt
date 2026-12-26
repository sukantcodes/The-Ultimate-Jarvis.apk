package com.jarvis.assistant.ui.subscription

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.ui.subscription.ProUiKit.proTap
import com.jarvis.assistant.util.ThemeManager

/**
 * Interactive visual showcase of exclusive JARVIS Pro upgrades (UI preview only).
 */
class ProPerksShowcaseActivity : AppCompatActivity() {

    private data class Perk(val symbol: String, val tag: String, val title: String, val desc: String)

    private val perks = listOf(
        Perk("♪", "VOICE", "All 30 Live Call Voices", "Unlock the complete expressive voice catalog, custom tuning & quick persona switching across calls."),
        Perk("◎", "COSMETICS", "Exclusive Pro 3D Orbs & 4K Scenes", "Core themes and standard orbs stay Free. Pro unlocks signature orbs, 4K Daydream scenes & icon packs."),
        Perk("◈", "AGENTS", "Unlimited Agent Team Mode", "Parallel planners, builders, reviewers & judges with zero daily cap and priority retries."),
        Perk("⇄", "AI POOL", "Multi-Key BYOK Auto-Rotation", "Pool multiple API keys per provider with automatic failover & latency-aware routing."),
        Perk("☁", "CLOUD SYNC", "Encrypted Skills & Memory Backup", "Keep your Lifetime Skills and Neural Memory synced across up to 5 paired Android devices."),
        Perk("▤", "CREATION", "Watermark-Free Pro Templates", "Premium PPTX slide decks, PDF report layouts & website generator blueprints."),
        Perk("⚡", "AUTOMATION", "Unlimited Schedules & 81+ MCP Apps", "Go beyond 3 schedules & 5 connectors with zero caps on Automation Studio rules.")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        val (root, column) = ProUiKit.scaffold(this)
        setContentView(root)
        val pal = ProUiKit.palette(this)
        val views = mutableListOf<View>()

        val hdr = ProUiKit.header(this, pal, "PRO SHOWCASE", "Exclusive Perks")
        column.addView(hdr, ProUiKit.spaced(this, bottomDp = 14))
        views += hdr

        // Mini Orbit Gallery Hero
        val gallery = ProUiKit.glassCard(this, pal, highlighted = true, cornerDp = 26f, paddingDp = 18)
        gallery.addView(ProUiKit.cardTitle(this, pal, "Theme-Synced Holographic Orbs", 16f))
        gallery.addView(ProUiKit.bodyText(this, pal, "Every orb reacts live to whichever JARVIS theme you pick.", 12f),
            ProUiKit.spaced(this, bottomDp = 12, topDp = 3))
        gallery.addView(equalRow(this, 8, listOf(
            frameSpacer(this, ProOrbEmblemView(this, pal.accent, pal.secondary), 64, 64),
            frameSpacer(this, ProOrbEmblemView(this, pal.secondary, pal.success), 64, 64),
            frameSpacer(this, ProOrbEmblemView(this, pal.warning, pal.accent), 64, 64)
        )))
        column.addView(gallery, ProUiKit.spaced(this, bottomDp = 16))
        views += gallery

        perks.forEachIndexed { idx, perk ->
            val tone = when (idx % 3) { 0 -> pal.accent; 1 -> pal.secondary; else -> pal.warning }
            val card = ProUiKit.glassCard(this, pal, cornerDp = 22f, paddingDp = 16).apply {
                isClickable = true
                isFocusable = true
                proTap()
                setOnClickListener {
                    ProUpgradeSheet.show(this@ProPerksShowcaseActivity, perk.title, perk.desc) {
                        startActivity(Intent(this@ProPerksShowcaseActivity, ProPlansActivity::class.java))
                    }
                }
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(ProUiKit.pill(this, perk.tag, tone, filled = true))
            row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            row.addView(ProUiKit.pill(this, "PRO", pal.textSecondary))
            card.addView(row)
            card.addView(ProUiKit.cardTitle(this, pal, "${perk.symbol}  ${perk.title}", 15.5f), ProUiKit.spaced(this, bottomDp = 4, topDp = 10))
            card.addView(ProUiKit.bodyText(this, pal, perk.desc, 12.5f))
            column.addView(card, ProUiKit.spaced(this, bottomDp = 12))
            views += card
        }

        ProUiKit.revealStaggered(views)
    }
}
