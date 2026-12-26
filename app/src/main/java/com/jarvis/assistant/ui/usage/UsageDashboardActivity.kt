package com.jarvis.assistant.ui.usage

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.provider.ChatTokenLedger
import com.jarvis.assistant.provider.DailyUsageTracker
import com.jarvis.assistant.util.ThemeManager

/**
 * Per-provider/key Daily Token Usage Dashboard (Section F #5).
 * Dynamic theme colors only, zero static hex, shows reset countdown & near-limit warnings.
 */
class UsageDashboardActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi(): ScrollView {
        val bg = ThemeManager.getThemeBackgroundColor(this)
        val accent = ThemeManager.getThemeAccentColor()
        val warning = ThemeManager.getThemeWarningColor()
        val textPrimary = ThemeManager.getThemeTextPrimaryColor(this)
        val textSecondary = ThemeManager.getThemeTextSecondaryColor(this)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(bg)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = Button(this).apply {
            text = "←"
            minWidth = dp(48)
            minHeight = dp(48)
            setTextColor(textPrimary)
            background = ThemeManager.createDynamicCardDrawable(this@UsageDashboardActivity, 24f)
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "Token Usage & Quotas"
            textSize = 22f
            setTextColor(textPrimary)
            setPadding(dp(12), 0, 0, 0)
        }
        header.addView(backBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(title)
        root.addView(header)

        // Active session card from ChatTokenLedger
        val snap = ChatTokenLedger.state.value
        val sessionCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = ThemeManager.createDynamicCardDrawable(this@UsageDashboardActivity, 20f)
        }
        sessionCard.addView(TextView(this).apply {
            text = "Current Chat Session"
            textSize = 14f
            setTextColor(textSecondary)
        })
        sessionCard.addView(TextView(this).apply {
            val approx = if (snap.approximate) " (est.)" else ""
            text = "${snap.total} tokens$approx"
            textSize = 26f
            setTextColor(textPrimary)
            setPadding(0, dp(4), 0, dp(4))
        })
        sessionCard.addView(TextView(this).apply {
            text = "Daily free-tier estimate resets in ${DailyUsageTracker.resetCountdownText()}"
            textSize = 13f
            setTextColor(accent)
        })
        root.addView(sessionCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })

        val buckets = DailyUsageTracker.todayBuckets(this)
        if (buckets.isEmpty()) {
            root.addView(TextView(this).apply {
                text = "No requests counted yet today (UTC). Numbers update automatically per provider/key as you chat."
                textSize = 14f
                setTextColor(textSecondary)
                setPadding(dp(8), dp(24), dp(8), dp(8))
            })
        } else {
            for (b in buckets) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(14), dp(16), dp(14))
                    background = ThemeManager.createDynamicCardDrawable(this@UsageDashboardActivity, 20f)
                }
                val pct = (b.usedRatio * 100.0).toInt().coerceIn(0, 100)
                val color = if (b.isNearLimit) warning else accent
                card.addView(TextView(this).apply {
                    text = "${b.providerLabel} · key …${b.keyId.takeLast(4)}"
                    textSize = 16f
                    setTextColor(textPrimary)
                })
                card.addView(TextView(this).apply {
                    text = "${b.tokensToday} used today (${b.requestsToday} req) · ~${b.remainingEstimate} remaining"
                    textSize = 13f
                    setTextColor(if (b.isNearLimit) warning else textSecondary)
                    setPadding(0, dp(4), 0, dp(8))
                })
                card.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    progress = pct
                    progressTintList = ColorStateList.valueOf(color)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)))
                root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
            }
        }

        scroll.addView(root)
        return scroll
    }
}
