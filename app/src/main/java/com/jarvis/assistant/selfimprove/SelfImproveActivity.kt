package com.jarvis.assistant.selfimprove

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.R
import com.jarvis.assistant.owner.OwnerSession
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.LiquidGlass
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.util.ImmersiveStatusBar
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisHandlesInsets
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class SelfImproveActivity : AppCompatActivity(), JarvisHandlesInsets {

    private val api: SelfImproveApi = SelfImproveClient

    private enum class Filter { ALL, DRAFTS, ACTIVE, HISTORY }

    private var activeFilter = Filter.ALL
    private var cachedProposals: List<Proposal> = emptyList()
    private var cachedStatus: SelfImproveResult<PipelineStatus>? = null

    private lateinit var scrollView: NestedScrollView
    private lateinit var telemetryCard: LinearLayout
    private lateinit var chipContainer: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var loadingBar: ProgressBar
    private lateinit var refreshBtn: ImageButton

    private var refreshJob: Job? = null
    private var busy = false
    private val pulseAnims = mutableListOf<ObjectAnimator>()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        if (!SelfImproveAccess.isOwner()) {
            finish()
            return
        }
        setContentView(buildScreen())
        ImmersiveStatusBar.apply(window)
        GlassBackdropView.refreshAll()
    }

    override fun onStart() {
        super.onStart()
        if (!SelfImproveAccess.isOwner()) {
            finish()
            return
        }
        GlassBackdropView.refreshAll()
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            while (isActive) {
                refresh()
                delay(REFRESH_MS)
            }
        }
    }

    override fun onStop() {
        refreshJob?.cancel()
        super.onStop()
    }

    override fun onDestroy() {
        pulseAnims.forEach { it.cancel() }
        pulseAnims.clear()
        refreshJob?.cancel()
        super.onDestroy()
    }

    private fun onColorInk(bg: Int): Int =
        if (ThemeManager.isLight(bg)) Color.rgb(11, 16, 32) else Color.WHITE

    private fun cardSurface(tone: Int? = null, cornerDp: Float = 20f, strokeDp: Float = 1.15f) =
        ThemeManager.createDynamicCardDrawable(
            strokeColor = ColorUtils.setAlphaComponent(tone ?: ThemeManager.getThemeAccentColor(), if (tone != null) 145 else 72),
            fillColor = themeColor(
                R.attr.themeCardBg,
                if (ThemeManager.isCurrentThemeLight()) Color.argb(215, 255, 255, 255) else Color.argb(46, 20, 30, 52)
            ),
            cornerRadiusDp = cornerDp,
            strokeWidthDp = strokeDp,
            context = this
        )

    private fun badgeSurface(tone: Int, cornerDp: Float = 12f) = GradientDrawable().apply {
        cornerRadius = dp(cornerDp.toInt()).toFloat()
        setColor(ColorUtils.setAlphaComponent(tone, 36))
        setStroke(dp(1), ColorUtils.setAlphaComponent(tone, 130))
    }

    private fun buildScreen(): View {
        val accent = ThemeManager.getThemeAccentColor()
        val textPrimary = themeColor(R.attr.themeTextPrimary, onColorInk(themeColor(R.attr.themeBg, Color.BLACK)))
        val textSecondary = themeColor(R.attr.themeTextSecondary, ColorUtils.setAlphaComponent(textPrimary, 185))

        val root = FrameLayout(this).apply {
            setBackgroundColor(themeColor(R.attr.themeBg, if (ThemeManager.isCurrentThemeLight()) Color.WHITE else Color.rgb(8, 12, 24)))
        }
        root.addView(
            GlassBackdropView(this),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(28))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(14))
        }
        val btnBack = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            background = cardSurface(null, 16f, 1f)
            setImageResource(R.drawable.ic_back)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setColorFilter(textPrimary)
            contentDescription = getString(R.string.desc_back)
            setOnClickListener {
                ViewSprings.pop(it, 0.94f, 1f)
                finish()
            }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
                marginEnd = dp(10)
            }
        }
        titleCol.addView(TextView(this).apply {
            text = "AUTONOMOUS EVOLUTION ENGINE"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.12f
        })
        titleCol.addView(TextView(this).apply {
            text = "Self-Improvement"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
            typeface = JarvisFonts.displayBold
        })

        refreshBtn = ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            background = cardSurface(accent, 16f, 1f)
            setImageResource(R.drawable.ic_diag_refresh)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setColorFilter(accent)
            contentDescription = "Refresh proposals"
            setOnClickListener { btn ->
                ViewSprings.pop(btn, 0.94f, 1f)
                btn.animate().rotationBy(360f).setDuration(460L)
                    .setInterpolator(DecelerateInterpolator()).start()
                lifecycleScope.launch { refresh() }
            }
        }
        topBar.addView(btnBack)
        topBar.addView(titleCol)
        topBar.addView(refreshBtn)
        content.addView(topBar)

        telemetryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardSurface(accent, 20f, 1.25f)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        LiquidGlass.applySoft(telemetryCard, radiusDp = 20f)
        content.addView(telemetryCard)

        chipContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            addView(chipContainer)
        }
        content.addView(chipScroll)

        loadingBar = ProgressBar(this).apply {
            visibility = View.GONE
            indeterminateTintList = android.content.res.ColorStateList.valueOf(accent)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(12)
                bottomMargin = dp(12)
            }
        }
        content.addView(loadingBar)

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        content.addView(listContainer)

        scrollView = NestedScrollView(this).apply {
            clipToPadding = false
            isFillViewport = true
            addView(content)
        }
        ViewCompat.setOnApplyWindowInsetsListener(scrollView) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updatePadding(top = sys.top, bottom = sys.bottom)
            insets
        }
        root.addView(scrollView)

        renderTelemetry(null, emptyList())
        renderFilterChips(emptyList())
        return root
    }

    private suspend fun refresh() {
        loadingBar.visibility = if (cachedProposals.isEmpty()) View.VISIBLE else View.GONE
        val proposalsRes = api.list()
        val statusRes = api.status()
        loadingBar.visibility = View.GONE

        if (proposalsRes is SelfImproveResult.NeedsUnlock || statusRes is SelfImproveResult.NeedsUnlock) {
            OwnerSession.clear()
            finish()
            return
        }

        cachedStatus = statusRes
        when (proposalsRes) {
            is SelfImproveResult.Ok -> {
                cachedProposals = proposalsRes.value
                renderTelemetry(statusRes, cachedProposals)
                renderFilterChips(cachedProposals)
                renderProposalCards(cachedProposals)
            }
            SelfImproveResult.Network -> {
                renderTelemetry(statusRes, cachedProposals)
                showMessageCard("Connection interrupted", "Check internet connectivity and tap Refresh to resync.")
            }
            SelfImproveResult.Unavailable -> {
                renderTelemetry(statusRes, cachedProposals)
                showMessageCard("Pipeline not configured", "Self-improvement server endpoint is not active in this environment.")
            }
            is SelfImproveResult.Refused -> {
                renderTelemetry(statusRes, cachedProposals)
                showMessageCard("Request refused", proposalsRes.message)
            }
            else -> {
                renderTelemetry(statusRes, cachedProposals)
                showMessageCard("Telemetry error", "Could not retrieve autonomous proposals right now.")
            }
        }
    }

    private fun renderTelemetry(statusRes: SelfImproveResult<PipelineStatus>?, proposals: List<Proposal>) {
        pulseAnims.forEach { it.cancel() }
        pulseAnims.clear()
        telemetryCard.removeAllViews()

        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val textPrimary = themeColor(R.attr.themeTextPrimary, accent)
        val textSecondary = themeColor(R.attr.themeTextSecondary, textPrimary)

        val st = (statusRes as? SelfImproveResult.Ok)?.value
        val stateColor = when {
            st == null -> textSecondary
            !st.configured -> warning
            st.paused -> warning
            st.running -> accent
            else -> success
        }
        val stateText = when {
            st == null -> "SYNCING TELEMETRY…"
            !st.configured -> "SERVER UNCONFIGURED"
            st.paused -> "PAUSED BY SAFETY GUARD"
            st.running -> "EXECUTING BUILD PIPELINE"
            else -> "ENGINE READY • AUTO-SYNC 15s"
        }

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badgeWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = badgeSurface(stateColor)
            setPadding(dp(11), dp(5), dp(11), dp(5))
        }
        val dot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(stateColor)
            }
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(7) }
        }
        ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.28f).apply {
            duration = 920L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
            pulseAnims += this
        }
        badgeWrap.addView(dot)
        badgeWrap.addView(TextView(this).apply {
            text = stateText
            setTextColor(stateColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.06f
        })
        statusRow.addView(badgeWrap)

        val draftsCount = st?.openDrafts ?: proposals.count { it.isDraft }
        statusRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        statusRow.addView(TextView(this).apply {
            text = "$draftsCount DRAFT${if (draftsCount == 1) "" else "S"}"
            setTextColor(secondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = JarvisFonts.hudBold
            background = badgeSurface(secondary)
            setPadding(dp(10), dp(5), dp(10), dp(5))
        })
        telemetryCard.addView(statusRow)

        if (st != null) {
            val maxRuns = st.maxRunsPerDay.coerceAtLeast(1)
            val ratio = (st.runsToday.toFloat() / maxRuns.toFloat()).coerceIn(0f, 1f)

            val quotaHeader = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(12), 0, dp(6))
            }
            quotaHeader.addView(TextView(this).apply {
                text = "Daily Autonomous Build Quota"
                setTextColor(textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = JarvisFonts.semibold
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            quotaHeader.addView(TextView(this).apply {
                text = "${st.runsToday} / ${st.maxRunsPerDay} runs"
                setTextColor(accent)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = JarvisFonts.monoBold
            })
            telemetryCard.addView(quotaHeader)

            val track = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(ColorUtils.setAlphaComponent(accent, 38))
                }
            }
            val fill = View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(accent)
                }
            }
            track.addView(fill, FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
            track.post {
                val w = track.width
                if (w > 0) {
                    fill.layoutParams = (fill.layoutParams as FrameLayout.LayoutParams).apply {
                        width = (w * ratio).toInt().coerceAtLeast(if (st.runsToday > 0) dp(8) else 0)
                    }
                }
            }
            telemetryCard.addView(track)

            if (st.paused) {
                telemetryCard.addView(TextView(this).apply {
                    text = "RESUME AUTONOMOUS ENGINE"
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    setTextColor(onColorInk(warning))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = JarvisFonts.bold
                    letterSpacing = 0.06f
                    background = GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat()
                        setColor(ColorUtils.setAlphaComponent(warning, 235))
                    }
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(12) }
                    setOnClickListener { btn ->
                        ViewSprings.pop(btn, 0.94f, 1f)
                        act {
                            when (val r = api.resume()) {
                                is SelfImproveResult.Ok -> toast("Self-improvement engine resumed ✓")
                                is SelfImproveResult.Refused -> toast(r.message)
                                else -> toast("Could not resume engine right now.")
                            }
                        }
                    }
                })
            }
        }
    }

    private fun renderFilterChips(proposals: List<Proposal>) {
        chipContainer.removeAllViews()
        val accent = ThemeManager.getThemeAccentColor()
        val inkOnAccent = onColorInk(accent)
        val muted = themeColor(R.attr.themeTextSecondary, accent)

        val items = listOf(
            Filter.ALL to "ALL (${proposals.size})",
            Filter.DRAFTS to "NEEDS APPROVAL (${proposals.count { it.isDraft }})",
            Filter.ACTIVE to "ACTIVE (${proposals.count { it.isActive }})",
            Filter.HISTORY to "HISTORY (${proposals.count { !it.isDraft && !it.isActive }})"
        )
        items.forEachIndexed { idx, (filter, label) ->
            val selected = activeFilter == filter
            chipContainer.addView(TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = if (selected) JarvisFonts.bold else JarvisFonts.medium
                setTextColor(if (selected) inkOnAccent else muted)
                background = if (selected) {
                    GradientDrawable().apply {
                        cornerRadius = dp(15).toFloat()
                        setColor(ColorUtils.setAlphaComponent(accent, 236))
                    }
                } else {
                    cardSurface(null, 15f, 1f)
                }
                setPadding(dp(15), dp(8), dp(15), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = if (idx < items.lastIndex) dp(8) else 0
                }
                setOnClickListener { btn ->
                    ViewSprings.pop(btn, 0.94f, 1f)
                    if (activeFilter != filter) {
                        activeFilter = filter
                        renderFilterChips(cachedProposals)
                        renderProposalCards(cachedProposals)
                    }
                }
            })
        }
    }

    private fun renderProposalCards(proposals: List<Proposal>) {
        listContainer.removeAllViews()
        val filtered = when (activeFilter) {
            Filter.ALL -> proposals
            Filter.DRAFTS -> proposals.filter { it.isDraft }
            Filter.ACTIVE -> proposals.filter { it.isActive }
            Filter.HISTORY -> proposals.filter { !it.isDraft && !it.isActive }
        }
        if (filtered.isEmpty()) {
            showMessageCard(
                "No proposals in this view",
                "Jarvis logs recurring issues or self-diagnostics here once an improvement plan is generated."
            )
            return
        }
        filtered.forEachIndexed { index, p ->
            val card = buildProposalCard(p)
            card.alpha = 0f
            card.translationY = dp(10).toFloat()
            card.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(240L)
                .setStartDelay((index * 28L).coerceAtMost(210L))
                .setInterpolator(DecelerateInterpolator())
                .start()
            listContainer.addView(card)
        }
    }

    private fun showMessageCard(title: String, subtitle: String) {
        listContainer.removeAllViews()
        val accent = ThemeManager.getThemeAccentColor()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = cardSurface(null, 18f, 1.1f)
            setPadding(dp(20), dp(26), dp(20), dp(26))
        }
        card.addView(TextView(this).apply {
            text = title
            setTextColor(themeColor(R.attr.themeTextPrimary, accent))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = JarvisFonts.bold
            gravity = Gravity.CENTER
        })
        card.addView(TextView(this).apply {
            text = subtitle
            setTextColor(themeColor(R.attr.themeTextSecondary, accent))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = JarvisFonts.regular
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        listContainer.addView(card)
    }

    private fun buildProposalCard(p: Proposal): View {
        val accent = ThemeManager.getThemeAccentColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val error = themeColor(R.attr.themeError, warning)
        val textPrimary = themeColor(R.attr.themeTextPrimary, accent)
        val textSecondary = themeColor(R.attr.themeTextSecondary, textPrimary)

        val riskTone = when (p.risk.lowercase(Locale.US)) {
            "high", "critical" -> error
            "medium", "moderate" -> warning
            else -> success
        }
        val statusTone = when (p.status) {
            "published", "merged", "pr_open" -> success
            "failed", "rejected" -> error
            "running", "approved" -> accent
            else -> warning
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardSurface(statusTone, 20f, 1.15f)
            setPadding(dp(16), dp(15), dp(16), dp(15))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener {
                ViewSprings.pop(it, 0.94f, 1f)
                showProposalInspector(p)
            }
        }

        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        badgeRow.addView(TextView(this).apply {
            text = p.statusLabel.uppercase(Locale.US)
            setTextColor(statusTone)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = JarvisFonts.hudBold
            letterSpacing = 0.05f
            background = badgeSurface(statusTone)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        badgeRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), 1)
        })
        badgeRow.addView(TextView(this).apply {
            text = "RISK: ${p.risk.uppercase(Locale.US)}"
            setTextColor(riskTone)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = JarvisFonts.hudBold
            background = badgeSurface(riskTone)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        })
        card.addView(badgeRow)

        card.addView(TextView(this).apply {
            text = p.title
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = JarvisFonts.bold
        })

        if (p.updatedAt.isNotBlank()) {
            card.addView(TextView(this).apply {
                text = "Updated: ${p.updatedAt}"
                setTextColor(themeColor(R.attr.themeTextMuted, textSecondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = JarvisFonts.mono
                setPadding(0, dp(3), 0, 0)
            })
        }

        if (p.problem.isNotBlank()) {
            card.addView(TextView(this).apply {
                text = p.problem
                setTextColor(textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = JarvisFonts.regular
                setLineSpacing(dp(2).toFloat(), 1f)
                maxLines = 4
                setPadding(0, dp(8), 0, 0)
            })
        }

        if (p.plan.isNotBlank()) {
            card.addView(TextView(this).apply {
                text = "Plan: ${p.plan}"
                setTextColor(textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = JarvisFonts.medium
                setLineSpacing(dp(2).toFloat(), 1f)
                maxLines = 4
                setPadding(0, dp(8), 0, 0)
            })
        }

        p.result?.takeIf { it.isNotBlank() }?.let { outcome ->
            card.addView(TextView(this).apply {
                text = outcome
                setTextColor(statusTone)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = JarvisFonts.mono
                background = badgeSurface(statusTone)
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            })
        }

        val pr = safeLink(p.prUrl)
        val run = safeLink(p.runUrl)
        if (p.isDraft || pr != null || run != null) {
            val actionsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }
            if (p.isDraft) {
                actionsRow.addView(actionButton("APPROVE", filledTone = accent) { confirmApprove(p) })
                actionsRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
                actionsRow.addView(actionButton("REJECT", filledTone = null, strokeTone = error) { confirmReject(p) })
            }
            pr?.let { url ->
                if (actionsRow.childCount > 0) actionsRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
                actionsRow.addView(actionButton("VIEW PR", filledTone = null, strokeTone = accent) { openLink(url) })
            }
            run?.let { url ->
                if (actionsRow.childCount > 0) actionsRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
                actionsRow.addView(actionButton("CI RUN", filledTone = null, strokeTone = accent) { openLink(url) })
            }
            card.addView(actionsRow)
        }
        return card
    }

    private fun actionButton(label: String, filledTone: Int?, strokeTone: Int = 0, onClick: () -> Unit): TextView {
        val tone = filledTone ?: strokeTone
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = JarvisFonts.bold
            letterSpacing = 0.05f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            if (filledTone != null) {
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(ColorUtils.setAlphaComponent(filledTone, 238))
                }
                setTextColor(onColorInk(filledTone))
            } else {
                background = cardSurface(strokeTone, 14f, 1.2f)
                setTextColor(tone)
            }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { v ->
                ViewSprings.pop(v, 0.94f, 1f)
                onClick()
            }
        }
    }

    private fun showProposalInspector(p: Proposal) {
        val light = ThemeManager.isCurrentThemeLight()
        val ink = themeColor(R.attr.themeTextPrimary, if (light) Color.rgb(15, 23, 42) else Color.WHITE)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val details = buildString {
            appendLine("ID: ${p.id}")
            appendLine("Status: ${p.statusLabel} (${p.status})")
            appendLine("Risk Level: ${p.risk}")
            appendLine("Updated: ${p.updatedAt}")
            appendLine()
            appendLine("PROBLEM")
            appendLine(p.problem.ifBlank { "—" })
            appendLine()
            appendLine("EXECUTION PLAN")
            appendLine(p.plan.ifBlank { "—" })
            p.result?.takeIf { it.isNotBlank() }?.let {
                appendLine()
                appendLine("RESULT")
                appendLine(it)
            }
        }.trimEnd()
        content.addView(TextView(this).apply {
            text = details
            setTextColor(ink)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = JarvisFonts.regular
            setLineSpacing(dp(2).toFloat(), 1f)
        })

        val dialog = PremiumDialog.create(this)
            .eyebrow("PROPOSAL INSPECTOR")
            .title(p.title)
            .add(PremiumDialog.scrollOf(this, content, 0.56f))
            .negative("Copy Plan") {
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("jarvis_proposal", "${p.title}\n\n$details"))
                toast("Proposal details copied")
            }
        if (p.isDraft) {
            dialog.positive("Approve & Run") {
                confirmApprove(p)
                true
            }
        } else {
            dialog.positive("Close")
        }
        dialog.show()
    }

    private fun confirmApprove(p: Proposal) {
        PremiumDialog.confirm(
            ctx = this,
            eyebrow = "AUTHORIZE BUILD",
            title = "Approve Proposal?",
            message = "Approving lets the autonomous builder open an isolated Git branch and pull request for:\n\n${p.title}\n\nNothing changes on your phone until you merge and build.",
            confirmLabel = "Approve & Queue"
        ) {
            approve(p)
        }
    }

    private fun confirmReject(p: Proposal) {
        PremiumDialog.confirm(
            ctx = this,
            eyebrow = "DISCARD PROPOSAL",
            title = "Reject Proposal?",
            message = "Reject \"${p.title}\"? You can regenerate proposals anytime if diagnostics reoccur.",
            confirmLabel = "Reject Proposal",
            destructive = true
        ) {
            reject(p)
        }
    }

    private fun approve(p: Proposal) = act {
        when (val r = api.approve(p.id)) {
            is SelfImproveResult.Ok -> toast("Approved and queued for execution ✓")
            is SelfImproveResult.Refused -> toast(r.message)
            SelfImproveResult.NeedsUnlock -> finish()
            else -> toast("Could not approve right now. Try again.")
        }
    }

    private fun reject(p: Proposal) = act {
        when (val r = api.reject(p.id)) {
            is SelfImproveResult.Ok -> toast("Proposal rejected.")
            SelfImproveResult.NeedsUnlock -> finish()
            else -> toast("Could not reject right now.")
        }
    }

    private fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            try {
                block()
                refresh()
            } finally {
                busy = false
            }
        }
    }

    private fun safeLink(url: String?): String? =
        url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

    private fun openLink(url: String) {
        val safe = safeLink(url) ?: return
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)))
        }.onFailure {
            toast("No browser installed to open that link.")
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun themeColor(attr: Int, fallback: Int): Int {
        val out = TypedValue()
        return if (theme.resolveAttribute(attr, out, true)) out.data else fallback
    }

    companion object {
        private const val REFRESH_MS = 15_000L
    }
}
