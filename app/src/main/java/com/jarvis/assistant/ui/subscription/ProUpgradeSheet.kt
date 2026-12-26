package com.jarvis.assistant.ui.subscription

import android.app.Activity
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jarvis.assistant.R
import com.jarvis.assistant.util.ThemeManager

/**
 * Calm, dismissible, fully theme-synchronized bottom sheet shown when tapping a Pro-only feature.
 * Zero static hex colors; minimum 48dp touch targets; honest Free-forever messaging.
 */
object ProUpgradeSheet {

    fun show(
        activity: Activity,
        featureTitle: String,
        reason: String,
        onViewPlans: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val cardBg = resolveAttr(activity, R.attr.themeCardBg, accent)
        val border = resolveAttr(activity, R.attr.themeCardBorder, ColorUtils.setAlphaComponent(accent, 90))
        val textPrimary = resolveAttr(activity, R.attr.themeTextPrimary, accent)
        val textSecondary = resolveAttr(activity, R.attr.themeTextSecondary, textPrimary)
        val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.5) {
            resolveAttr(activity, R.attr.themeBg, textPrimary)
        } else {
            textPrimary
        }

        val dialog = BottomSheetDialog(activity)
        val dp = { v: Int -> (v * activity.resources.displayMetrics.density + 0.5f).toInt() }

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(26))
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = border,
                fillColor = ColorUtils.setAlphaComponent(cardBg, 245),
                cornerRadiusDp = 28f,
                strokeWidthDp = 1.2f,
                context = activity
            )
        }

        val badge = TextView(activity).apply {
            text = "JARVIS PRO"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.14f
            setPadding(dp(12), dp(5), dp(12), dp(5))
            setTextColor(accent)
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ColorUtils.setAlphaComponent(accent, 110),
                fillColor = ColorUtils.setAlphaComponent(accent, 32),
                cornerRadiusDp = 99f,
                strokeWidthDp = 1f,
                context = activity
            )
        }
        root.addView(badge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(TextView(activity).apply {
            text = featureTitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textPrimary)
            setPadding(0, dp(12), 0, dp(4))
        })

        root.addView(TextView(activity).apply {
            text = reason
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(textSecondary)
            setPadding(0, 0, 0, dp(8))
        })

        root.addView(TextView(activity).apply {
            text = activity.getString(R.string.pro_free_promise)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(ThemeManager.getThemeSuccessColor())
            setPadding(0, 0, 0, dp(18))
        })

        val upgradeBtn = TextView(activity).apply {
            text = "View Plans / Activate Key"
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(onAccent)
            background = ThemeManager.createDynamicBadgeDrawable(accent, secondary, 24f, activity)
            setOnClickListener {
                dialog.dismiss()
                onViewPlans()
            }
        }
        root.addView(upgradeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))

        val dismissBtn = TextView(activity).apply {
            text = "Not Now"
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(textSecondary)
            setOnClickListener { dialog.dismiss() }
        }
        root.addView(dismissBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
            topMargin = dp(8)
        })

        dialog.setContentView(root)
        dialog.show()
    }

    private fun resolveAttr(activity: Activity, attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        if (!activity.theme.resolveAttribute(attr, tv, true)) return fallback
        return if (tv.resourceId != 0) ContextCompat.getColor(activity, tv.resourceId) else tv.data
    }
}
