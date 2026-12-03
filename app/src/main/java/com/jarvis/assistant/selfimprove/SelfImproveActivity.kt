package com.jarvis.assistant.selfimprove

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.owner.OwnerDashboardClient
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Where the owner approves improvements JARVIS proposed in conversation. It is only reachable through the owner
 * password screen, closes itself for anyone else, and every decision is re-checked by the server. Approving here is the
 * one step no AI model, tool call or auto-approve setting can perform.
 */
class SelfImproveActivity : AppCompatActivity() {

    private val api: SelfImproveApi = SelfImproveClient
    private lateinit var list: LinearLayout
    private lateinit var banner: TextView
    private var refreshJob: Job? = null
    private var busy = false

    private var textPrimary = Color.WHITE
    private var textMuted = Color.LTGRAY
    private var accent = Color.CYAN
    private var screenColor = Color.BLACK

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        if (!SelfImproveAccess.isOwner()) {
            finish()
            return
        }
        // Keeps proposals out of screenshots and the recent-apps preview, like the rest of the owner area.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        textPrimary = themeColor(R.attr.themeTextPrimary, textPrimary)
        textMuted = themeColor(R.attr.themeTextMuted, textMuted)
        accent = themeColor(R.attr.themeAccent, accent)
        screenColor = themeColor(R.attr.themeBg, screenColor)
        setContentView(buildScreen())
    }

    override fun onStart() {
        super.onStart()
        if (!SelfImproveAccess.isOwner()) return
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            while (isActive) {
                refresh()
                delay(REFRESH_MS)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        refreshJob?.cancel()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Leaving the screen ends the password session on the server, like the dashboard does.
        if (isFinishing) CoroutineScope(Dispatchers.IO).launch { OwnerDashboardClient.endSession() }
    }

    // ── Screen ──────────────────────────────────────────────────────────────────────────────────

    private fun buildScreen(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(screenColor)
            fitsSystemWindows = true
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(16), dp(8))
        }
        bar.addView(button("Back", filled = false) { finish() })
        bar.addView(TextView(this).apply {
            text = "Self-improvement"
            setTextColor(textPrimary)
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        bar.addView(button("Refresh", filled = false) { lifecycleScope.launch { refresh() } })
        root.addView(bar)

        banner = TextView(this).apply {
            setTextColor(textMuted)
            textSize = 14f
            setPadding(dp(20), dp(4), dp(20), dp(8))
            text = "Loading..."
        }
        root.addView(banner)

        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(32))
        }
        root.addView(
            ScrollView(this).apply {
                isFillViewport = true
                addView(list)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        return root
    }

    private suspend fun refresh() {
        val proposals = api.list()
        val status = api.status()
        if (proposals is SelfImproveResult.NeedsUnlock || status is SelfImproveResult.NeedsUnlock) {
            Toast.makeText(this, "Locked. Open it again with your password.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        if (proposals is SelfImproveResult.Unavailable) {
            finish()
            return
        }
        banner.text = bannerText(status)
        list.removeAllViews()
        when (proposals) {
            is SelfImproveResult.Ok -> {
                if (proposals.value.isEmpty()) {
                    list.addView(emptyState())
                } else {
                    proposals.value.forEach { list.addView(card(it)) }
                }
            }
            SelfImproveResult.Network -> banner.text = "No connection. Pull to refresh when you are back online."
            else -> banner.text = "Could not load proposals right now."
        }
    }

    private fun bannerText(status: SelfImproveResult<PipelineStatus>): String {
        val s = (status as? SelfImproveResult.Ok<PipelineStatus>)?.value ?: return "Status unavailable."
        return when {
            !s.configured -> "Not fully set up yet: the GitHub connection is missing on the server."
            s.paused -> "Paused after repeated failures. Nothing runs until you resume."
            s.running -> "An improvement is being written and tested right now."
            else -> "Ready. ${s.runsToday} of ${s.maxRunsPerDay} improvements used today."
        }
    }

    private fun emptyState(): View = TextView(this).apply {
        text = "No proposals yet. When JARVIS notices something worth fixing it will talk it through with you first, " +
            "then it will appear here for your approval."
        setTextColor(textMuted)
        textSize = 15f
        setPadding(dp(8), dp(24), dp(8), dp(24))
    }

    private fun card(p: Proposal): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(ColorUtils.setAlphaComponent(textPrimary, 22))
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(12) }
        }
        card.addView(label(p.title, 17f, textPrimary, bold = true))
        card.addView(label("${p.statusLabel}  |  risk: ${p.risk}", 13f, accent, topDp = 4))
        card.addView(label("Problem", 12f, textMuted, bold = true, topDp = 10))
        card.addView(label(p.problem, 14f, textPrimary, topDp = 2))
        card.addView(label("Plan", 12f, textMuted, bold = true, topDp = 10))
        card.addView(label(p.plan, 14f, textPrimary, topDp = 2))
        p.result?.let { card.addView(label(it, 13f, textMuted, topDp = 10)) }

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(12) }
        }
        if (p.isDraft) {
            buttons.addView(button("Reject", filled = false) { reject(p) })
            buttons.addView(button("Approve", filled = true) { confirmApprove(p) })
        }
        safeLink(p.prUrl)?.let { url -> buttons.addView(button("Open pull request", filled = false) { openLink(url) }) }
        if (buttons.childCount > 0) card.addView(buttons)
        return card
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false, topDp: Int = 0): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(topDp) }
        }

    private fun button(text: String, filled: Boolean, onClick: () -> Unit): MaterialButton =
        MaterialButton(this).apply {
            this.text = text
            if (!filled) {
                backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                setTextColor(accent)
                elevation = 0f
            }
            setOnClickListener { onClick() }
        }

    // ── Actions ─────────────────────────────────────────────────────────────────────────────────

    private fun confirmApprove(p: Proposal) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Approve this improvement?")
            .setMessage(
                "JARVIS will write the code, build the app and run every test. It only goes live if all checks pass, " +
                    "and the update then appears on your phone.\n\n${p.title}"
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Approve") { _, _ -> approve(p) }
            .show()
    }

    private fun approve(p: Proposal) = act {
        when (val r = api.approve(p.id)) {
            is SelfImproveResult.Ok -> toast("Approved. JARVIS is working on it.")
            SelfImproveResult.NeedsUnlock -> { toast("Locked. Open it again with your password."); finish() }
            else -> toast(SelfImproveTools.explain(r))
        }
    }

    private fun reject(p: Proposal) = act {
        when (val r = api.reject(p.id)) {
            is SelfImproveResult.Ok -> toast("Rejected.")
            else -> toast(SelfImproveTools.explain(r))
        }
    }

    /** One action at a time, then a refresh, so a double tap can never approve twice. */
    private fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            try {
                block()
                if (!isFinishing) refresh()
            } finally {
                busy = false
            }
        }
    }

    /** Only ever opens a GitHub web address, never anything the server could smuggle in. */
    private fun safeLink(url: String?): String? =
        url?.takeIf { it.startsWith("https://github.com/") && it.length < 300 }

    private fun openLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            toast("No app can open this link.")
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun themeColor(attr: Int, fallback: Int): Int {
        val out = TypedValue()
        return if (theme.resolveAttribute(attr, out, true) && out.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) out.data else fallback
    }

    companion object {
        private const val REFRESH_MS = 15_000L
    }
}
