package com.jarvis.assistant.ui.subscription

import android.app.Activity
import android.content.Intent
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jarvis.assistant.R

/**
 * Upgraded Liquid-Glass bottom sheet for Pro capabilities.
 * Features rotating theme-synced orb emblem, crisp bullets, 48dp buttons,
 * direct Activate Key shortcut, and honest Free-forever reassurance.
 */
object ProUpgradeSheet {

    fun show(
        activity: Activity,
        featureTitle: String,
        reason: String,
        onViewPlans: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val pal = ProUiKit.palette(activity)
        val dialog = BottomSheetDialog(activity)
        val root = ProUiKit.glassCard(activity, pal, highlighted = true, cornerDp = 28f, paddingDp = 22)

        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            frameSpacer(activity, ProOrbEmblemView(activity, pal.accent, pal.secondary), 52, 52),
            LinearLayout.LayoutParams(ProUiKit.dp(activity, 52), ProUiKit.dp(activity, 52))
        )
        val meta = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ProUiKit.dp(activity, 12), 0, 0, 0)
        }
        meta.addView(
            ProUiKit.pill(activity, "JARVIS PRO PREVIEW", pal.accent, filled = true),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        meta.addView(ProUiKit.cardTitle(activity, pal, featureTitle, 19f), ProUiKit.spaced(activity, bottomDp = 0, topDp = 6))
        topRow.addView(meta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(topRow, ProUiKit.spaced(activity, bottomDp = 12))

        root.addView(ProUiKit.bodyText(activity, pal, reason, 13.5f), ProUiKit.spaced(activity, bottomDp = 12))

        listOf(
            "✓  Stackable 30d / 365d Prepaid Pass — zero auto-debit",
            "✓  Activate anytime with a JRV-PRO license key",
            "✓  Every basic voice, ChatBox & BYOK feature stays Free"
        ).forEach { line ->
            root.addView(TextView(activity).apply {
                text = line
                textSize = 12.5f
                setTextColor(pal.textPrimary)
                setPadding(0, ProUiKit.dp(activity, 3), 0, ProUiKit.dp(activity, 3))
            })
        }

        val btnRow = equalRow(activity, 10, listOf(
            ProUiKit.primaryButton(activity, pal, "Explore Plans") {
                dialog.dismiss()
                onViewPlans()
            },
            ProUiKit.outlineButton(activity, pal, "Activate Key", pal.accent) {
                dialog.dismiss()
                activity.startActivity(Intent(activity, ProRedeemActivity::class.java))
            }
        ))
        root.addView(btnRow, ProUiKit.spaced(activity, bottomDp = 6, topDp = 18))

        val dismiss = ProUiKit.outlineButton(activity, pal, activity.getString(android.R.string.cancel), pal.textSecondary) {
            dialog.dismiss()
        }
        dismiss.text = "Not Now"
        dismiss.background = null
        root.addView(dismiss, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ProUiKit.dp(activity, 48)))

        dialog.setContentView(root)
        dialog.show()
    }
}
