package com.jarvis.assistant.ui.settings

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.GlassMotion
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.glass.GlassMode
import com.jarvis.assistant.ui.glass.SettingsGlassKit
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.updates.OtaConfig
import com.jarvis.assistant.updates.OtaFeed
import com.jarvis.assistant.updates.OtaFormat
import com.jarvis.assistant.updates.OtaManager
import com.jarvis.assistant.updates.OtaOrbitView
import com.jarvis.assistant.updates.OtaPromptPolicy
import com.jarvis.assistant.updates.OtaRelease
import com.jarvis.assistant.updates.OtaScheduler
import com.jarvis.assistant.updates.OtaSettings
import com.jarvis.assistant.updates.OtaState
import com.jarvis.assistant.updates.WorkSpaceInstalledInfo
import com.jarvis.assistant.updates.WorkSpaceLauncher
import com.jarvis.assistant.updates.WorkSpaceOtaConfig
import com.jarvis.assistant.updates.WorkSpaceOtaManager
import com.jarvis.assistant.updates.WorkSpaceOtaState
import com.jarvis.assistant.updates.WorkSpaceRelease
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisTypefaceSpan
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Settings → Privacy & About → Software Updates. Shows the live state of [OtaManager] and [WorkSpaceOtaManager]
 * with a serene animated orbit, concise release notes, themed bottom-sheet channel pickers, updater preferences,
 * and collapsible activity history. All colors come strictly from [ChatThemeColors] and fonts from [JarvisFonts].
 */
class SoftwareUpdatesActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FOCUS_WORKSPACE = "focus_workspace"
        const val EXTRA_TRIGGER_WORKSPACE_CHECK = "trigger_workspace_check"
        private const val COLLAPSED_HISTORY_LIMIT = 3
    }

    private data class SheetOption(
        val key: String,
        val title: String,
        val subtitle: String,
        val badge: String? = null
    )

    private lateinit var settings: OtaSettings
    private lateinit var mainScroll: ScrollView
    private lateinit var contentRoot: LinearLayout
    private lateinit var headerRow: View
    private lateinit var refreshButton: ImageView

    private lateinit var checkedLine: TextView
    private lateinit var branchChip: TextView
    private lateinit var orbit: OtaOrbitView
    private var lastProgressInfoMs: Long = 0L
    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var stepStrip: LinearLayout
    private lateinit var stepPills: List<TextView>
    private lateinit var progressInfoPill: TextView
    private lateinit var primaryButton: TextView
    private lateinit var secondaryButton: TextView

    private lateinit var notesCard: LinearLayout
    private lateinit var notesHeading: TextView
    private lateinit var notesMeta: TextView
    private lateinit var notesChevron: ImageView
    private lateinit var notesBody: LinearLayout
    private lateinit var notesList: LinearLayout
    private var notesExpanded = true

    private lateinit var wsSectionTitle: View
    private lateinit var wsVersionLine: TextView
    private lateinit var wsStateBadge: TextView
    private lateinit var wsChannelChipText: TextView
    private lateinit var wsStatusTitle: TextView
    private lateinit var wsStatusDetail: TextView
    private lateinit var wsProgress: ProgressBar
    private lateinit var wsProgressWrap: View
    private lateinit var wsProgressInfo: TextView
    private lateinit var wsNotesToggle: View
    private lateinit var wsNotesToggleLabel: TextView
    private lateinit var wsNotesChevron: ImageView
    private lateinit var wsNotesBody: LinearLayout
    private lateinit var wsNotesMeta: TextView
    private lateinit var wsNotesList: LinearLayout
    private lateinit var wsPrimaryButton: TextView
    private lateinit var wsSecondaryButton: TextView
    private var wsNotesExpanded = false
    private var wsProgressAnimator: ValueAnimator? = null

    private lateinit var branchSubLine: TextView
    private lateinit var historyList: LinearLayout
    private lateinit var historyToggle: TextView
    private var historyExpanded = false

    private var lastState: OtaState = OtaState.Idle
    private var lastWorkSpaceState: WorkSpaceOtaState = WorkSpaceOtaState.Idle
    private var lastOrbitMode: OtaOrbitView.Mode? = null
    private val progressEase = PathInterpolator(0.2f, 0f, 0f, 1f)

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        settings = OtaSettings(this)
        OtaManager.restoreAsync(applicationContext)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        mainScroll = scroll
        val hPad = responsiveHorizontalPadding()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(hPad, dp(16), hPad, dp(40))
        }
        contentRoot = content
        scroll.addView(
            content,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        setContentView(scroll)
        ThemeManager.applyDynamicBackground(scroll)

        buildHeader(content)
        buildStatusCard(content)
        buildNotesCard(content)
        buildWorkSpaceCard(content)
        buildSettingsCard(content)
        buildHistoryCard(content)

        // Start flow collectors once in onCreate so repeatOnLifecycle never stacks duplicate collectors across restarts.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { OtaManager.state.collect { renderState(it) } }
                launch { OtaManager.feed.collect { renderFeed(it) } }
                launch { WorkSpaceOtaManager.state.collect { renderWorkSpaceState(it) } }
                launch { WorkSpaceOtaManager.installed.collect { renderWorkSpaceInstalled(it) } }
            }
        }

        LiquidMotion.headerIn(headerRow, dropDp = 12f)
        content.post {
            val staggerTargets = ArrayList<View>()
            for (i in 1 until content.childCount) {
                val child = content.getChildAt(i)
                if (child.visibility == View.VISIBLE && child.layoutParams.height != dp(12)) {
                    staggerTargets += child
                }
            }
            if (staggerTargets.isNotEmpty()) {
                LiquidMotion.staggerIn(staggerTargets, startDelayMs = 30L, stepMs = 42L, riseDp = 14f)
            }
            if (intent?.getBooleanExtra(EXTRA_FOCUS_WORKSPACE, false) == true) {
                mainScroll.smoothScrollTo(0, wsSectionTitle.top.coerceAtLeast(0))
            }
        }
    }

    override fun onStart() {
        super.onStart()
        OtaManager.setVisible(OtaManager.SETTINGS_SCREEN, true)
        WorkSpaceOtaManager.setUiVisible(true)
        WorkSpaceOtaManager.refreshInstalledStatus(applicationContext)
        val focusWorkSpaceCheck = intent?.getBooleanExtra(EXTRA_TRIGGER_WORKSPACE_CHECK, false) == true
        if (settings.autoCheck) {
            lifecycleScope.launch { OtaManager.check(applicationContext, manual = false) }
            lifecycleScope.launch { WorkSpaceOtaManager.check(applicationContext, manual = focusWorkSpaceCheck) }
        } else if (focusWorkSpaceCheck) {
            lifecycleScope.launch { WorkSpaceOtaManager.check(applicationContext, manual = true) }
        }
        if (focusWorkSpaceCheck) {
            intent?.removeExtra(EXTRA_TRIGGER_WORKSPACE_CHECK)
        }
    }

    override fun onResume() {
        super.onResume()
        WorkSpaceOtaManager.setUiResumed(true)
        WorkSpaceOtaManager.onPermissionReturned(this)
        WorkSpaceOtaManager.onHostResumed(this)
        refreshOrbitColors()
        refreshBranchLine()
        if (lastState is OtaState.NeedsInstallPermission) renderState(lastState)
        if (lastWorkSpaceState is WorkSpaceOtaState.NeedsInstallPermission) renderWorkSpaceState(lastWorkSpaceState)
    }

    override fun onPause() {
        WorkSpaceOtaManager.setUiResumed(false)
        super.onPause()
    }

    override fun onStop() {
        WorkSpaceOtaManager.setUiVisible(false)
        OtaManager.setVisible(OtaManager.SETTINGS_SCREEN, false)
        super.onStop()
    }

    override fun onDestroy() {
        wsProgressAnimator?.cancel()
        wsProgressAnimator = null
        super.onDestroy()
    }

    // ---- Sections -----------------------------------------------------------------------------

    private fun buildHeader(content: LinearLayout) {
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }

        val back = ImageView(this).apply {
            setImageDrawable(ContextCompat.getDrawable(this@SoftwareUpdatesActivity, R.drawable.ic_back))
            imageTintList = ColorStateList.valueOf(ChatThemeColors.textPrimary(this@SoftwareUpdatesActivity))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = ChatThemeColors.circleDrawable(
                this@SoftwareUpdatesActivity,
                fillColor = ChatThemeColors.chipBg(this@SoftwareUpdatesActivity),
                strokeColor = ChatThemeColors.cardBorder(this@SoftwareUpdatesActivity),
                strokeWidthDp = 0.8f
            )
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) }
            contentDescription = getString(R.string.ota_back)
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
        }
        LiquidMotion.pressFeel(back)

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = getString(R.string.ota_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = JarvisFonts.bold
            setTextColor(ChatThemeColors.textPrimary(this@SoftwareUpdatesActivity))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val accent = ChatThemeColors.accent(this)
        val versionPill = TextView(this).apply {
            text = getString(R.string.ota_installed_pill, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.readableInkOverTint(this@SoftwareUpdatesActivity, accent, 0.14f))
            background = ChatThemeColors.pillDrawable(
                this@SoftwareUpdatesActivity,
                startColor = ColorUtils.setAlphaComponent(accent, 30),
                cornerRadiusDp = 10f,
                strokeColor = ColorUtils.setAlphaComponent(accent, 76),
                strokeWidthDp = 0.8f
            )
            setPadding(dp(9), dp(3), dp(9), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        titleCol.addView(versionPill)

        refreshButton = ImageView(this).apply {
            setImageDrawable(ContextCompat.getDrawable(this@SoftwareUpdatesActivity, R.drawable.udn_ic_refresh))
            imageTintList = ColorStateList.valueOf(accent)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = ChatThemeColors.circleDrawable(
                this@SoftwareUpdatesActivity,
                fillColor = ChatThemeColors.chipBg(this@SoftwareUpdatesActivity),
                strokeColor = ChatThemeColors.cardBorder(this@SoftwareUpdatesActivity),
                strokeWidthDp = 0.8f
            )
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(10) }
            contentDescription = getString(R.string.ota_refresh)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (GlassMotion.animationsOn(this)) {
                    animate().rotationBy(360f).setDuration(520L).setInterpolator(progressEase).start()
                    ViewSprings.pop(this, 0.9f, 1f)
                }
                lifecycleScope.launch { OtaManager.check(applicationContext, manual = true) }
            }
        }
        LiquidMotion.pressFeel(refreshButton)

        top.addView(back)
        top.addView(titleCol)
        top.addView(refreshButton)
        headerRow = top
        content.addView(top)
    }

    private fun buildStatusCard(content: LinearLayout) {
        val card = card().apply {
            setPadding(dp(20), dp(18), dp(20), dp(20))
        }

        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        checkedLine = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = JarvisFonts.regular
            setTextColor(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        branchChip = TextView(this).apply {
            text = settings.branch
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.accent(this@SoftwareUpdatesActivity))
            gravity = Gravity.CENTER
            minHeight = dp(32)
            setPadding(dp(11), dp(4), dp(11), dp(4))
            background = ChatThemeColors.pillDrawable(
                this@SoftwareUpdatesActivity,
                startColor = ColorUtils.setAlphaComponent(ChatThemeColors.accent(this@SoftwareUpdatesActivity), 24),
                cornerRadiusDp = 12f,
                strokeColor = ColorUtils.setAlphaComponent(ChatThemeColors.accent(this@SoftwareUpdatesActivity), 72),
                strokeWidthDp = 0.8f
            )
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val branchTapWrap = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            isClickable = true
            isFocusable = true
            setOnClickListener { showBranchPicker() }
            addView(branchChip)
        }
        LiquidMotion.pressFeel(branchTapWrap)
        metaRow.addView(checkedLine)
        metaRow.addView(branchTapWrap)

        orbit = OtaOrbitView(
            this,
            accent = ChatThemeColors.accent(this),
            second = ChatThemeColors.secondary(this),
            ink = ChatThemeColors.textPrimary(this),
            muted = ChatThemeColors.textMuted(this),
            success = ChatThemeColors.success(this),
            warning = ChatThemeColors.warning(this),
            error = ChatThemeColors.error(this)
        ).apply {
            visibility = View.VISIBLE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
        }
        orbit.show(OtaOrbitView.Mode.IDLE, 0, getString(R.string.ota_orbit_idle))

        statusTitle = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = JarvisFonts.bold
            setTextColor(ChatThemeColors.textPrimary(this@SoftwareUpdatesActivity))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), 0)
        }
        statusDetail = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = JarvisFonts.regular
            setTextColor(ChatThemeColors.textSecondary(this@SoftwareUpdatesActivity))
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.22f)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(8), dp(5), dp(8), 0)
        }

        val stepLabels = listOf(
            getString(R.string.ota_step_download),
            getString(R.string.ota_step_verify),
            getString(R.string.ota_step_install)
        )
        val createdStepPills = ArrayList<TextView>(stepLabels.size)
        stepStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14) }
        }
        stepLabels.forEachIndexed { idx, labelText ->
            if (idx > 0) {
                stepStrip.addView(View(this).apply {
                    setBackgroundColor(ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(this@SoftwareUpdatesActivity), 130))
                    layoutParams = LinearLayout.LayoutParams(dp(10), dp(1))
                })
            }
            val pill = TextView(this).apply {
                text = labelText
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = JarvisFonts.semibold
                setPadding(dp(10), dp(6), dp(10), dp(6))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            createdStepPills += pill
            stepStrip.addView(pill)
        }
        stepPills = createdStepPills

        progressInfoPill = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = JarvisFonts.medium
            setTextColor(ChatThemeColors.textPrimary(this@SoftwareUpdatesActivity))
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = ChatThemeColors.pillDrawable(
                this@SoftwareUpdatesActivity,
                startColor = ColorUtils.setAlphaComponent(ChatThemeColors.accent(this@SoftwareUpdatesActivity), 24),
                cornerRadiusDp = 14f,
                strokeColor = ColorUtils.setAlphaComponent(ChatThemeColors.accent(this@SoftwareUpdatesActivity), 72),
                strokeWidthDp = 0.8f
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(12)
            }
        }

        primaryButton = actionButton(emphasized = true) { onPrimary() }
        secondaryButton = actionButton(emphasized = false) { onSecondary() }
        val actions = responsiveActionsRow(primaryButton, secondaryButton)

        card.addView(metaRow)
        card.addView(orbit)
        card.addView(statusTitle)
        card.addView(statusDetail)
        card.addView(stepStrip)
        card.addView(progressInfoPill)
        card.addView(actions)
        content.addView(card)
    }

    private fun buildNotesCard(content: LinearLayout) {
        notesCard = card().apply { visibility = View.GONE }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                notesExpanded = !notesExpanded
                GlassMotion.setExpanded(notesBody, show = notesExpanded, animate = true)
                notesChevron.animate().rotation(if (notesExpanded) 180f else 0f).setDuration(220L).start()
            }
        }
        LiquidMotion.pressFeel(header)
        val headerText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        notesHeading = TextView(this).apply {
            text = getString(R.string.ota_notes_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = JarvisFonts.bold
            setTextColor(ChatThemeColors.textPrimary(this@SoftwareUpdatesActivity))
        }
        notesMeta = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = JarvisFonts.regular
            setTextColor(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
            setPadding(0, dp(2), 0, 0)
        }
        headerText.addView(notesHeading)
        headerText.addView(notesMeta)

        notesChevron = ImageView(this).apply {
            setImageDrawable(ContextCompat.getDrawable(this@SoftwareUpdatesActivity, R.drawable.ic_chevron_down))
            imageTintList = ColorStateList.valueOf(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
            rotation = if (notesExpanded) 180f else 0f
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(10) }
        }
        header.addView(headerText)
        header.addView(notesChevron)

        notesBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (notesExpanded) View.VISIBLE else View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        notesList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        notesBody.addView(divider())
        notesBody.addView(View(this), LinearLayout.LayoutParams(1, dp(8)))
        notesBody.addView(notesList)

        notesCard.addView(header)
        notesCard.addView(notesBody)
        content.addView(notesCard)
    }

    private fun buildWorkSpaceCard(content: LinearLayout) {
        wsSectionTitle = sectionTitle(getString(R.string.ws_ota_section_title))
        content.addView(wsSectionTitle)

        val card = card()
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
        }
        titleCol.addView(TextView(this).apply {
            text = getString(R.string.ws_ota_card_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = JarvisFonts.bold
            setTextColor(ChatThemeColors.textPrimary(this@SoftwareUpdatesActivity))
        })
        wsVersionLine = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = JarvisFonts.regular
            setTextColor(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
            setPadding(0, dp(2), 0, 0)
        }
        titleCol.addView(wsVersionLine)

        wsStateBadge = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = JarvisFonts.semibold
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        topRow.addView(titleCol)
        topRow.addView(wsStateBadge)

        val channelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            isClickable = true
            isFocusable = true
            setOnClickListener { showWorkSpaceChannelPicker() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        LiquidMotion.pressFeel(channelRow)
        val channelPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(8), dp(6))
            background = ChatThemeColors.pillDrawable(
                this@SoftwareUpdatesActivity,
                startColor = ColorUtils.setAlphaComponent(ChatThemeColors.accent(this@SoftwareUpdatesActivity), 22),
                cornerRadiusDp = 12f,
                strokeColor = ColorUtils.setAlphaComponent(ChatThemeColors.accent(this@SoftwareUpdatesActivity), 68),
                strokeWidthDp = 0.8f
            )
        }
        wsChannelChipText = TextView(this).apply {
            text = getString(R.string.ws_ota_channel_chip, WorkSpaceOtaManager.selectedChannel(this@SoftwareUpdatesActivity))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.accent(this@SoftwareUpdatesActivity))
        }
        val channelArrow = ImageView(this).apply {
            setImageDrawable(ContextCompat.getDrawable(this@SoftwareUpdatesActivity, R.drawable.ic_chevron_down))
            imageTintList = ColorStateList.valueOf(ChatThemeColors.accent(this@SoftwareUpdatesActivity))
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(4) }
        }
        channelPill.addView(wsChannelChipText)
        channelPill.addView(channelArrow)
        channelRow.addView(channelPill)

        wsStatusTitle = TextView(this).apply {
            text = getString(R.string.ws_ota_status_idle)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.textPrimary(this@SoftwareUpdatesActivity))
            setPadding(0, dp(8), 0, 0)
        }
        wsStatusDetail = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = JarvisFonts.regular
            setTextColor(ChatThemeColors.textSecondary(this@SoftwareUpdatesActivity))
            setLineSpacing(0f, 1.22f)
            setPadding(0, dp(4), 0, 0)
        }

        val accent = ChatThemeColors.accent(this)
        wsProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressDrawable = roundedProgressDrawable(
                accent,
                ColorUtils.setAlphaComponent(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity), 50)
            )
            indeterminateTintList = ColorStateList.valueOf(accent)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(7))
        }
        wsProgressWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(12), 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(wsProgress)
        }
        wsProgressInfo = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = JarvisFonts.medium
            setTextColor(ChatThemeColors.textSecondary(this@SoftwareUpdatesActivity))
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }

        val notesToggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
            setOnClickListener {
                wsNotesExpanded = !wsNotesExpanded
                GlassMotion.setExpanded(wsNotesBody, show = wsNotesExpanded, animate = true)
                wsNotesToggleLabel.text = getString(
                    if (wsNotesExpanded) R.string.ws_ota_notes_collapse else R.string.ws_ota_notes_expand
                )
                wsNotesChevron.animate().rotation(if (wsNotesExpanded) 180f else 0f).setDuration(220L).start()
            }
        }
        LiquidMotion.pressFeel(notesToggleRow)
        wsNotesToggleLabel = TextView(this).apply {
            text = getString(R.string.ws_ota_notes_expand)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = JarvisFonts.semibold
            setTextColor(accent)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        wsNotesChevron = ImageView(this).apply {
            setImageDrawable(ContextCompat.getDrawable(this@SoftwareUpdatesActivity, R.drawable.ic_chevron_down))
            imageTintList = ColorStateList.valueOf(accent)
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
        }
        notesToggleRow.addView(wsNotesToggleLabel)
        notesToggleRow.addView(wsNotesChevron)
        wsNotesToggle = notesToggleRow

        wsNotesBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(4), 0, dp(4))
        }
        wsNotesMeta = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = JarvisFonts.regular
            setTextColor(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
            setPadding(0, 0, 0, dp(4))
        }
        wsNotesList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wsNotesBody.addView(wsNotesMeta)
        wsNotesBody.addView(wsNotesList)

        wsPrimaryButton = actionButton(emphasized = true) { onWorkSpacePrimary() }
        wsSecondaryButton = actionButton(emphasized = false) { onWorkSpaceSecondary() }
        val actions = responsiveActionsRow(wsPrimaryButton, wsSecondaryButton)

        card.addView(topRow)
        card.addView(channelRow)
        card.addView(wsStatusTitle)
        card.addView(wsStatusDetail)
        card.addView(wsProgressWrap)
        card.addView(wsProgressInfo)
        card.addView(wsNotesToggle)
        card.addView(wsNotesBody)
        card.addView(actions)
        content.addView(card)

        renderWorkSpaceInstalled(WorkSpaceOtaManager.installed.value)
        renderWorkSpaceState(WorkSpaceOtaManager.state.value)
    }

    private fun buildSettingsCard(content: LinearLayout) {
        content.addView(sectionTitle(getString(R.string.ota_settings_title)))
        val card = card()

        val branchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            isFocusable = true
            setOnClickListener { showBranchPicker() }
        }
        LiquidMotion.pressFeel(branchRow)
        val branchInfo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        branchInfo.addView(TextView(this).apply {
            text = getString(R.string.ota_set_branch_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.textPrimary(this@SoftwareUpdatesActivity))
        })
        branchSubLine = TextView(this).apply {
            text = getString(R.string.ota_set_branch_sub, settings.branch)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = JarvisFonts.regular
            setTextColor(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
            setPadding(0, dp(2), 0, 0)
        }
        branchInfo.addView(branchSubLine)
        val branchChevron = ImageView(this).apply {
            setImageDrawable(ContextCompat.getDrawable(this@SoftwareUpdatesActivity, R.drawable.ic_arrow_right))
            imageTintList = ColorStateList.valueOf(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
        }
        branchRow.addView(branchInfo)
        branchRow.addView(branchChevron)

        card.addView(branchRow)
        card.addView(divider())
        card.addView(switchRow(R.string.ota_set_autocheck_title, R.string.ota_set_autocheck_sub, settings.autoCheck) {
            settings.autoCheck = it
            OtaScheduler.ensure(applicationContext)
        })
        card.addView(divider())
        card.addView(switchRow(R.string.ota_set_autodownload_title, R.string.ota_set_autodownload_sub, settings.autoDownload) {
            settings.autoDownload = it
        })
        card.addView(divider())
        card.addView(switchRow(R.string.ota_set_ask_title, R.string.ota_set_ask_sub, settings.askBeforeInstall) {
            settings.askBeforeInstall = it
        })
        card.addView(divider())
        card.addView(switchRow(R.string.ota_set_wifi_title, R.string.ota_set_wifi_sub, settings.wifiOnly) {
            settings.wifiOnly = it
        })
        content.addView(card)
    }

    private fun buildHistoryCard(content: LinearLayout) {
        content.addView(sectionTitle(getString(R.string.ota_history_title)))
        val card = card()
        historyList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        historyToggle = TextView(this).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.accent(this@SoftwareUpdatesActivity))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            setPadding(dp(12), dp(10), dp(12), dp(4))
            setOnClickListener {
                historyExpanded = !historyExpanded
                renderHistory()
            }
        }
        LiquidMotion.pressFeel(historyToggle)
        card.addView(historyList)
        card.addView(historyToggle)
        content.addView(card)
        renderHistory()
    }

    // ---- Rendering ----------------------------------------------------------------------------

    private fun refreshOrbitColors() {
        orbit.updateColors(
            accent = ChatThemeColors.accent(this),
            secondary = ChatThemeColors.secondary(this),
            success = ChatThemeColors.success(this),
            warning = ChatThemeColors.warning(this),
            error = ChatThemeColors.error(this),
            ink = ChatThemeColors.textPrimary(this),
            muted = ChatThemeColors.textMuted(this)
        )
    }

    private fun refreshBranchLine() {
        val branch = settings.branch
        branchSubLine.text = getString(R.string.ota_set_branch_sub, branch)
        branchChip.text = branch
    }

    private fun renderState(state: OtaState) {
        lastState = state
        refreshBranchLine()
        checkedLine.text = if (settings.lastCheckAt > 0L) {
            getString(
                R.string.ota_last_check,
                DateUtils.getRelativeTimeSpanString(settings.lastCheckAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            )
        } else {
            getString(R.string.ota_never_checked)
        }

        statusDetail.visibility = View.VISIBLE
        secondaryButton.visibility = View.GONE
        GlassMotion.setExpanded(progressInfoPill, show = false, animate = true)

        val nextMode: OtaOrbitView.Mode
        when (state) {
            OtaState.Idle -> {
                nextMode = OtaOrbitView.Mode.IDLE
                orbit.show(nextMode, 0, getString(R.string.ota_orbit_idle))
                statusTitle.text = getString(R.string.ota_status_idle)
                statusDetail.text = getString(R.string.ota_status_idle_sub)
                GlassMotion.setExpanded(stepStrip, show = false, animate = true)
                setPrimary(R.string.ota_btn_check, enabled = true)
            }
            OtaState.Checking -> {
                nextMode = OtaOrbitView.Mode.WORKING
                orbit.show(nextMode, 0, getString(R.string.ota_orbit_checking))
                statusTitle.text = getString(R.string.ota_status_checking)
                statusDetail.text = getString(R.string.ota_status_checking_sub)
                GlassMotion.setExpanded(stepStrip, show = false, animate = true)
                setPrimary(R.string.ota_btn_check, enabled = false)
            }
            is OtaState.UpToDate -> {
                nextMode = OtaOrbitView.Mode.UP_TO_DATE
                orbit.show(nextMode, 0, getString(R.string.ota_orbit_uptodate))
                statusTitle.text = getString(R.string.ota_status_uptodate)
                statusDetail.text = state.message
                statusDetail.visibility = if (state.message.isBlank()) View.GONE else View.VISIBLE
                GlassMotion.setExpanded(stepStrip, show = false, animate = true)
                setPrimary(R.string.ota_btn_check, enabled = true)
            }
            is OtaState.Available -> {
                nextMode = OtaOrbitView.Mode.AVAILABLE
                orbit.show(nextMode, 0, getString(R.string.ota_orbit_available))
                statusTitle.text = getString(R.string.ota_status_available, state.release.versionName)
                statusDetail.text = getString(R.string.ota_status_available_sub, OtaFormat.bytes(state.release.sizeBytes))
                GlassMotion.setExpanded(stepStrip, show = false, animate = true)
                setPrimary(R.string.ota_btn_download, enabled = true)
            }
            is OtaState.Downloading -> {
                nextMode = OtaOrbitView.Mode.PROGRESS
                val percent = OtaFormat.percent(state.bytes, state.total).coerceIn(0, 100)
                val fraction = if (state.total > 0L) (state.bytes.toFloat() / state.total).coerceIn(0f, 1f) else 0f
                orbit.show(nextMode, 0, getString(R.string.ota_step_download), fraction)
                statusTitle.text = getString(R.string.ota_status_downloading, state.release.versionName)
                statusDetail.text = state.note.orEmpty()
                statusDetail.visibility = if (state.note.isNullOrBlank()) View.GONE else View.VISIBLE
                updateStepStrip(activeStep = 0, completeAll = false)
                GlassMotion.setExpanded(stepStrip, show = true, animate = true)
                val remaining = (state.total - state.bytes).coerceAtLeast(0L)
                val eta = if (state.bytesPerSecond >= 1.0) OtaFormat.eta((remaining / state.bytesPerSecond).toLong()) else ""
                val nowMs = android.os.SystemClock.uptimeMillis()
                if (nowMs - lastProgressInfoMs >= 500L || percent == 0 || percent >= 100) {
                    lastProgressInfoMs = nowMs
                    progressInfoPill.text = if (eta.isEmpty()) {
                        getString(
                            R.string.ota_progress_line, percent, OtaFormat.bytes(state.bytes),
                            OtaFormat.bytes(state.total), OtaFormat.speed(state.bytesPerSecond)
                        )
                    } else {
                        getString(
                            R.string.ota_progress_line_eta, percent, OtaFormat.bytes(state.bytes),
                            OtaFormat.bytes(state.total), OtaFormat.speed(state.bytesPerSecond), eta
                        )
                    }
                }
                GlassMotion.setExpanded(progressInfoPill, show = true, animate = true)
                setPrimary(R.string.ota_btn_cancel, enabled = true)
            }
            is OtaState.Verifying -> {
                nextMode = OtaOrbitView.Mode.WORKING
                orbit.show(nextMode, 1, getString(R.string.ota_step_verify))
                statusTitle.text = getString(R.string.ota_status_verifying)
                statusDetail.text = getString(R.string.ota_verifying_detail)
                updateStepStrip(activeStep = 1, completeAll = false)
                GlassMotion.setExpanded(stepStrip, show = true, animate = true)
                setPrimary(R.string.ota_btn_install, enabled = false)
            }
            is OtaState.Ready -> {
                nextMode = OtaOrbitView.Mode.DONE
                orbit.show(nextMode, 1, getString(R.string.ota_orbit_ready))
                statusTitle.text = getString(R.string.ota_status_ready, state.release.versionName)
                statusDetail.text = getString(R.string.ota_ready_detail)
                updateStepStrip(activeStep = 2, completeAll = false)
                GlassMotion.setExpanded(stepStrip, show = true, animate = true)
                setPrimary(R.string.ota_btn_install, enabled = true)
            }
            is OtaState.NeedsInstallPermission -> {
                nextMode = OtaOrbitView.Mode.ERROR
                orbit.show(nextMode, 2, getString(R.string.ota_orbit_error))
                statusTitle.text = getString(R.string.ota_status_permission)
                statusDetail.text = getString(R.string.ota_status_permission_detail)
                updateStepStrip(activeStep = 2, completeAll = false)
                GlassMotion.setExpanded(stepStrip, show = true, animate = true)
                setPrimary(
                    if (packageManager.canRequestPackageInstalls()) R.string.ota_btn_install else R.string.ota_btn_permission,
                    enabled = true
                )
            }
            is OtaState.Installing -> {
                nextMode = OtaOrbitView.Mode.WORKING
                orbit.show(nextMode, 2, getString(R.string.ota_orbit_installing))
                statusTitle.text = getString(R.string.ota_status_installing)
                statusDetail.text = getString(R.string.ota_installing_detail)
                updateStepStrip(activeStep = 2, completeAll = true)
                GlassMotion.setExpanded(stepStrip, show = true, animate = true)
                setPrimary(R.string.ota_btn_install, enabled = false)
            }
            is OtaState.Failed -> {
                nextMode = OtaOrbitView.Mode.ERROR
                orbit.show(nextMode, 0, getString(R.string.ota_orbit_error))
                statusTitle.text = getString(R.string.ota_status_failed)
                statusDetail.text = state.message
                GlassMotion.setExpanded(stepStrip, show = false, animate = true)
                if (state.canRetry && state.release != null) {
                    setPrimary(R.string.ota_btn_retry, enabled = true)
                    setSecondary(R.string.ota_btn_check)
                } else {
                    setPrimary(R.string.ota_btn_check, enabled = true)
                }
            }
        }

        if (lastOrbitMode != nextMode) {
            if (lastOrbitMode != null &&
                (nextMode == OtaOrbitView.Mode.DONE || nextMode == OtaOrbitView.Mode.UP_TO_DATE || nextMode == OtaOrbitView.Mode.AVAILABLE)
            ) {
                if (GlassMotion.animationsOn(orbit)) ViewSprings.pop(orbit, 0.94f, 1f)
            }
            lastOrbitMode = nextMode
        }

        renderNotes(state.releaseOrNull() ?: OtaManager.feed.value?.release?.takeIf { it.versionCode > BuildConfig.VERSION_CODE })
        renderHistory()
    }

    private fun updateStepStrip(activeStep: Int, completeAll: Boolean) {
        val accent = ChatThemeColors.accent(this)
        val success = ChatThemeColors.success(this)
        val chipBg = ChatThemeColors.chipBg(this)
        val border = ChatThemeColors.cardBorder(this)
        val muted = ChatThemeColors.textMuted(this)

        stepPills.forEachIndexed { idx, pill ->
            when {
                completeAll || idx < activeStep -> {
                    pill.setTextColor(ChatThemeColors.readableInkOverTint(this, success, 0.16f))
                    pill.typeface = JarvisFonts.semibold
                    pill.background = ChatThemeColors.pillDrawable(
                        this,
                        startColor = ColorUtils.setAlphaComponent(success, 32),
                        cornerRadiusDp = 12f,
                        strokeColor = ColorUtils.setAlphaComponent(success, 100),
                        strokeWidthDp = 0.9f
                    )
                }
                idx == activeStep -> {
                    pill.setTextColor(ChatThemeColors.onAccent(this, accent))
                    pill.typeface = JarvisFonts.semibold
                    pill.background = ChatThemeColors.pillDrawable(
                        this,
                        startColor = accent,
                        cornerRadiusDp = 12f
                    )
                }
                else -> {
                    pill.setTextColor(muted)
                    pill.typeface = JarvisFonts.medium
                    pill.background = ChatThemeColors.pillDrawable(
                        this,
                        startColor = chipBg,
                        cornerRadiusDp = 12f,
                        strokeColor = ColorUtils.setAlphaComponent(border, 90),
                        strokeWidthDp = 0.8f
                    )
                }
            }
        }
    }

    private fun renderFeed(feed: OtaFeed?) {
        refreshBranchLine()
        val offered = feed?.release?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
        renderNotes(lastState.releaseOrNull() ?: offered)
        renderHistory()
    }

    private fun renderNotes(release: OtaRelease?) {
        if (release == null) {
            notesCard.visibility = View.GONE
            return
        }
        val points = OtaPromptPolicy.conciseNotes(release.releaseNotes, maxLines = 12, maxLineChars = 160)
        if (points.isEmpty()) {
            notesCard.visibility = View.GONE
            return
        }
        notesCard.visibility = View.VISIBLE
        notesHeading.text = getString(R.string.ota_notes_title) + " · " + getString(R.string.ota_version_pill, release.versionName)
        notesMeta.text = getString(
            R.string.ota_release_meta,
            release.versionCode,
            OtaFormat.bytes(release.sizeBytes),
            OtaFormat.published(release.publishedAt)
        )
        renderWhatsNewInto(notesList, points, getString(R.string.ota_notes_empty))
    }

    private fun renderWhatsNewInto(target: LinearLayout, points: List<String>, emptyText: String) {
        target.removeAllViews()
        if (points.isEmpty()) {
            target.addView(TextView(this).apply {
                text = emptyText
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = JarvisFonts.regular
                setTextColor(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
            })
            return
        }
        val accents = intArrayOf(ChatThemeColors.accent(this), ChatThemeColors.secondary(this))
        val primaryInk = ChatThemeColors.textPrimary(this)
        points.forEachIndexed { index, point ->
            val tone = accents[index % accents.size]
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(View(this).apply {
                background = ChatThemeColors.circleDrawable(this@SoftwareUpdatesActivity, tone)
                layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply {
                    topMargin = dp(7)
                    marginEnd = dp(12)
                }
            })
            row.addView(
                TextView(this).apply {
                    text = styledPoint(point, tone)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setLineSpacing(0f, 1.3f)
                    setTextColor(primaryInk)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            target.addView(row)
        }
    }

    private fun renderWorkSpaceInstalled(installed: WorkSpaceInstalledInfo) {
        val release = lastWorkSpaceState.releaseOrNull()
        val unknown = getString(R.string.ws_ota_unknown_version)
        val installedLabel = if (installed.installed) {
            "v${installed.versionName ?: unknown} (${installed.versionCode ?: 0L})"
        } else {
            getString(R.string.ws_ota_not_installed)
        }
        val latestLabel = release?.let { "v${it.versionName} (${it.versionCode})" }
            ?: getString(R.string.ws_ota_no_release)
        wsVersionLine.text = getString(R.string.ws_ota_installed_line, installedLabel, latestLabel)
    }

    private fun renderWorkSpaceState(state: WorkSpaceOtaState) {
        lastWorkSpaceState = state
        val installed = WorkSpaceOtaManager.installed.value
        renderWorkSpaceInstalled(installed)
        wsChannelChipText.text = getString(R.string.ws_ota_channel_chip, WorkSpaceOtaManager.selectedChannel(this))

        val accent = ChatThemeColors.accent(this)
        val success = ChatThemeColors.success(this)
        val warning = ChatThemeColors.warning(this)
        val error = ChatThemeColors.error(this)
        val muted = ChatThemeColors.textMuted(this)

        wsProgressInfo.visibility = View.GONE
        wsStatusDetail.visibility = View.VISIBLE
        wsSecondaryButton.visibility = View.GONE
        var showProgress = false
        var progressIndeterminate = true
        var progressTarget = 0

        when (state) {
            WorkSpaceOtaState.Idle -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_idle), muted)
                wsStatusTitle.text = getString(R.string.ws_ota_status_idle)
                wsStatusDetail.visibility = View.GONE
                setWsPrimary(R.string.ws_ota_btn_check, enabled = true)
                if (installed.installed) setWsSecondary(R.string.ws_ota_btn_launch)
            }
            WorkSpaceOtaState.Checking -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_checking), accent)
                wsStatusTitle.text = getString(R.string.ws_ota_status_checking)
                wsStatusDetail.visibility = View.GONE
                showProgress = true
                setWsPrimary(R.string.ws_ota_btn_check, enabled = false)
            }
            is WorkSpaceOtaState.NotInstalledAvailable -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_available), accent)
                wsStatusTitle.text = getString(R.string.ws_ota_status_ready_install, state.release.versionName)
                wsStatusDetail.text = getString(
                    R.string.ws_ota_detail_ready_install,
                    OtaFormat.bytes(state.release.sizeBytes),
                    WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID
                )
                setWsPrimary(R.string.ws_ota_btn_install, enabled = true)
                setWsSecondary(R.string.ws_ota_btn_check)
            }
            is WorkSpaceOtaState.UpdateAvailable -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_update), accent)
                wsStatusTitle.text = getString(R.string.ws_ota_status_update_available, state.release.versionName)
                wsStatusDetail.text = getString(
                    R.string.ws_ota_detail_update_available,
                    state.installed.versionName ?: getString(R.string.ws_ota_unknown_version),
                    state.release.versionName,
                    OtaFormat.bytes(state.release.sizeBytes)
                )
                setWsPrimary(R.string.ws_ota_btn_update, enabled = true)
                setWsSecondary(R.string.ws_ota_btn_launch)
            }
            is WorkSpaceOtaState.UpToDate -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_uptodate), success)
                wsStatusTitle.text = getString(R.string.ota_status_uptodate)
                wsStatusDetail.text = state.message
                if (state.installed.installed) {
                    setWsPrimary(R.string.ws_ota_btn_launch, enabled = true)
                    setWsSecondary(R.string.ws_ota_btn_check_again)
                } else {
                    setWsPrimary(R.string.ws_ota_btn_check, enabled = true)
                }
            }
            is WorkSpaceOtaState.NoReleasePublished -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_none), muted)
                wsStatusTitle.text = getString(R.string.ws_ota_card_title)
                wsStatusDetail.text = state.message
                if (state.installed.installed) {
                    setWsPrimary(R.string.ws_ota_btn_launch, enabled = true)
                    setWsSecondary(R.string.ws_ota_btn_check_again)
                } else {
                    setWsPrimary(R.string.ws_ota_btn_check, enabled = true)
                }
            }
            is WorkSpaceOtaState.Downloading -> {
                val percent = OtaFormat.percent(state.bytes, state.total).coerceIn(0, 100)
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_downloading, percent), accent)
                wsStatusTitle.text = getString(R.string.ota_status_downloading, state.release.versionName)
                wsStatusDetail.visibility = View.GONE
                showProgress = true
                progressIndeterminate = false
                progressTarget = percent
                val remaining = (state.total - state.bytes).coerceAtLeast(0L)
                val eta = if (state.bytesPerSecond >= 1.0) OtaFormat.eta((remaining / state.bytesPerSecond).toLong()) else ""
                wsProgressInfo.text = if (eta.isEmpty()) {
                    getString(
                        R.string.ota_progress_line, percent, OtaFormat.bytes(state.bytes),
                        OtaFormat.bytes(state.total), OtaFormat.speed(state.bytesPerSecond)
                    )
                } else {
                    getString(
                        R.string.ota_progress_line_eta, percent, OtaFormat.bytes(state.bytes),
                        OtaFormat.bytes(state.total), OtaFormat.speed(state.bytesPerSecond), eta
                    )
                }
                wsProgressInfo.visibility = View.VISIBLE
                setWsPrimary(R.string.ws_ota_btn_cancel, enabled = true)
            }
            is WorkSpaceOtaState.Verifying -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_verifying), accent)
                wsStatusTitle.text = getString(R.string.ota_status_verifying)
                wsStatusDetail.text = getString(R.string.ws_ota_detail_verifying, WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID)
                showProgress = true
                setWsPrimary(R.string.ws_ota_btn_install, enabled = false)
            }
            is WorkSpaceOtaState.Ready -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_ready), success)
                wsStatusTitle.text = getString(R.string.ota_status_ready, state.release.versionName)
                wsStatusDetail.text = state.verificationSummary.ifBlank { getString(R.string.ota_ready_detail) }
                setWsPrimary(R.string.ws_ota_btn_install, enabled = true)
            }
            is WorkSpaceOtaState.NeedsInstallPermission -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_permission), warning)
                wsStatusTitle.text = getString(R.string.ota_status_permission)
                wsStatusDetail.text = getString(R.string.ota_status_permission_detail)
                setWsPrimary(
                    if (packageManager.canRequestPackageInstalls()) R.string.ws_ota_btn_install else R.string.ws_ota_btn_permission,
                    enabled = true
                )
                setWsSecondary(R.string.ws_ota_btn_cancel)
            }
            is WorkSpaceOtaState.Installing -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_installing), accent)
                wsStatusTitle.text = getString(R.string.ota_status_installing)
                wsStatusDetail.text = getString(R.string.ota_installing_detail)
                showProgress = true
                setWsPrimary(R.string.ws_ota_btn_install, enabled = false)
            }
            is WorkSpaceOtaState.InstalledReady -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_installed), success)
                wsStatusTitle.text = getString(R.string.ws_ota_status_installed_ready)
                val ver = state.installed.versionName ?: state.release?.versionName
                wsStatusDetail.text = state.autoLaunchBlockedReason
                    ?: if (!ver.isNullOrBlank()) {
                        getString(R.string.ws_ota_detail_installed_ready, getString(R.string.ota_version_pill, ver))
                    } else {
                        getString(R.string.ws_ota_detail_installed_ready_short)
                    }
                setWsPrimary(R.string.ws_ota_btn_launch, enabled = true)
                setWsSecondary(R.string.ws_ota_btn_check_again)
            }
            is WorkSpaceOtaState.Failed -> {
                applyStateBadge(wsStateBadge, getString(R.string.ws_ota_badge_failed), error)
                wsStatusTitle.text = getString(R.string.ota_status_failed)
                wsStatusDetail.text = state.message
                if (state.canRetry && state.release != null) {
                    setWsPrimary(R.string.ota_btn_retry, enabled = true)
                    setWsSecondary(R.string.ws_ota_btn_check)
                } else {
                    setWsPrimary(R.string.ws_ota_btn_check, enabled = true)
                    if (installed.installed) setWsSecondary(R.string.ws_ota_btn_launch)
                }
            }
        }

        if (showProgress) {
            GlassMotion.setExpanded(wsProgressWrap, show = true, animate = true)
            if (progressIndeterminate) {
                wsProgressAnimator?.cancel()
                wsProgressAnimator = null
                wsProgress.isIndeterminate = true
            } else {
                animateWsProgress(progressTarget)
            }
        } else {
            wsProgressAnimator?.cancel()
            wsProgressAnimator = null
            GlassMotion.setExpanded(wsProgressWrap, show = false, animate = true)
        }

        renderWorkSpaceNotes(state.releaseOrNull())
    }

    private fun animateWsProgress(target: Int) {
        val clamped = target.coerceIn(0, 100)
        if (wsProgress.isIndeterminate) {
            wsProgress.isIndeterminate = false
            wsProgress.progress = clamped
            return
        }
        val start = wsProgress.progress
        if (start == clamped) return
        if (!GlassMotion.animationsOn(wsProgress)) {
            wsProgressAnimator?.cancel()
            wsProgress.progress = clamped
            return
        }
        wsProgressAnimator?.cancel()
        wsProgressAnimator = ValueAnimator.ofInt(start, clamped).apply {
            duration = 260L
            interpolator = progressEase
            addUpdateListener { wsProgress.progress = it.animatedValue as Int }
            start()
        }
    }

    private fun renderWorkSpaceNotes(release: WorkSpaceRelease?) {
        val points = release?.let {
            OtaPromptPolicy.conciseNotes(it.releaseNotes, maxLines = 8, maxLineChars = 160)
        }.orEmpty()
        if (release == null || points.isEmpty()) {
            wsNotesToggle.visibility = View.GONE
            wsNotesBody.visibility = View.GONE
            return
        }
        wsNotesToggle.visibility = View.VISIBLE
        wsNotesToggleLabel.text = getString(
            if (wsNotesExpanded) R.string.ws_ota_notes_collapse else R.string.ws_ota_notes_expand
        )
        wsNotesChevron.rotation = if (wsNotesExpanded) 180f else 0f
        wsNotesBody.visibility = if (wsNotesExpanded) View.VISIBLE else View.GONE
        wsNotesMeta.text = getString(
            R.string.ota_release_meta,
            release.versionCode,
            OtaFormat.bytes(release.sizeBytes),
            OtaFormat.published(release.publishedAt)
        )
        renderWhatsNewInto(wsNotesList, points, getString(R.string.ota_notes_empty))
    }

    private fun renderHistory() {
        historyList.removeAllViews()
        val entries = settings.history().asReversed()
        if (entries.isEmpty()) {
            historyToggle.visibility = View.GONE
            historyList.addView(TextView(this).apply {
                text = getString(R.string.ota_history_empty)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = JarvisFonts.regular
                setTextColor(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
            })
            return
        }

        val visible = if (historyExpanded) entries else entries.take(COLLAPSED_HISTORY_LIMIT)
        val now = System.currentTimeMillis()
        visible.forEachIndexed { index, entry ->
            if (index > 0) historyList.addView(divider())
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                setPadding(0, dp(10), 0, dp(10))
            }
            val dotColor = eventTone(entry.event)
            row.addView(View(this).apply {
                background = ChatThemeColors.circleDrawable(this@SoftwareUpdatesActivity, dotColor)
                layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                    topMargin = dp(6)
                    marginEnd = dp(12)
                }
            })
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val eventLabel = formatEventLabel(entry.event)
            val title = if (entry.versionName.isNotBlank()) {
                getString(R.string.ota_history_line, eventLabel, entry.versionName)
            } else {
                eventLabel
            }
            col.addView(TextView(this).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = JarvisFonts.semibold
                setTextColor(ChatThemeColors.textPrimary(this@SoftwareUpdatesActivity))
            })
            val relTime = DateUtils.getRelativeTimeSpanString(entry.timeMs, now, DateUtils.MINUTE_IN_MILLIS).toString()
            val detail = if (entry.detail.isBlank()) relTime else getString(R.string.ota_history_branch_meta, relTime, entry.detail)
            col.addView(TextView(this).apply {
                text = detail
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = JarvisFonts.regular
                setTextColor(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(col)
            historyList.addView(row)
        }

        if (entries.size > COLLAPSED_HISTORY_LIMIT) {
            historyToggle.visibility = View.VISIBLE
            historyToggle.text = if (historyExpanded) {
                getString(R.string.ota_history_show_less)
            } else {
                getString(R.string.ota_history_show_all, entries.size)
            }
        } else {
            historyToggle.visibility = View.GONE
        }
    }

    private fun eventTone(event: String): Int = when (event.lowercase(Locale.US)) {
        "installed", "downloaded" -> ChatThemeColors.success(this)
        "failed" -> ChatThemeColors.error(this)
        "cancelled" -> ChatThemeColors.warning(this)
        else -> ChatThemeColors.accent(this)
    }

    private fun formatEventLabel(event: String): String = when (event.lowercase(Locale.US)) {
        "installed" -> getString(R.string.ota_event_installed)
        "downloaded" -> getString(R.string.ota_event_downloaded)
        "download_started" -> getString(R.string.ota_event_download_started)
        "available" -> getString(R.string.ota_event_available)
        "cancelled" -> getString(R.string.ota_event_cancelled)
        "failed" -> getString(R.string.ota_event_failed)
        else -> event.replace('_', ' ').replaceFirstChar { it.titlecase(Locale.getDefault()) }
    }

    // ---- Themed Bottom Sheets -----------------------------------------------------------------

    private fun showWorkSpaceChannelPicker() {
        val stableKey = getString(R.string.ws_ota_channel_stable_key)
        val betaKey = getString(R.string.ws_ota_channel_beta_key)
        val options = listOf(
            SheetOption(
                key = stableKey,
                title = getString(R.string.ws_ota_channel_stable_title),
                subtitle = getString(R.string.ws_ota_channel_stable_desc),
                badge = getString(R.string.ota_branch_badge_default)
            ),
            SheetOption(
                key = betaKey,
                title = getString(R.string.ws_ota_channel_beta_title),
                subtitle = getString(R.string.ws_ota_channel_beta_desc)
            )
        )
        val current = WorkSpaceOtaManager.selectedChannel(this)
        showThemedChoiceSheet(
            title = getString(R.string.ws_ota_channel_sheet_title),
            subtitle = getString(R.string.ws_ota_channel_sheet_subtitle),
            options = options,
            selectedKey = current
        ) { picked ->
            WorkSpaceOtaManager.setChannel(applicationContext, picked.key)
            wsChannelChipText.text = getString(R.string.ws_ota_channel_chip, picked.key)
            lifecycleScope.launch {
                WorkSpaceOtaManager.check(applicationContext, manual = true)
            }
        }
    }

    private fun showBranchPicker() {
        val feedBranches = OtaManager.feed.value?.branches.orEmpty()
        val options = buildList {
            if (feedBranches.none { it.name == OtaConfig.DEFAULT_BRANCH }) {
                add(
                    SheetOption(
                        key = OtaConfig.DEFAULT_BRANCH,
                        title = OtaConfig.DEFAULT_BRANCH,
                        subtitle = getString(R.string.ota_branch_desc_default),
                        badge = getString(R.string.ota_branch_badge_default)
                    )
                )
            }
            feedBranches.forEach { branch ->
                add(
                    SheetOption(
                        key = branch.name,
                        title = branch.name,
                        subtitle = branch.description.ifBlank {
                            if (branch.isDefault) getString(R.string.ota_branch_desc_default)
                            else getString(R.string.ota_branch_desc_custom, branch.name)
                        },
                        badge = if (branch.isDefault) getString(R.string.ota_branch_badge_default) else null
                    )
                )
            }
        }.distinctBy { it.key }

        showThemedChoiceSheet(
            title = getString(R.string.ota_branch_picker_title),
            subtitle = getString(R.string.ota_branch_sheet_subtitle),
            options = options,
            selectedKey = settings.branch
        ) { picked ->
            if (picked.key != settings.branch) {
                settings.branch = picked.key
                refreshBranchLine()
                lifecycleScope.launch { OtaManager.check(applicationContext, manual = true) }
            }
        }
    }

    private fun showThemedChoiceSheet(
        title: String,
        subtitle: String,
        options: List<SheetOption>,
        selectedKey: String,
        onSelected: (SheetOption) -> Unit
    ) {
        val dialog = BottomSheetDialog(this, R.style.ThemeOverlay_Jarvis_BottomSheet)
        val accent = ChatThemeColors.accent(this)
        val primary = ChatThemeColors.textPrimary(this)
        val secondary = ChatThemeColors.textSecondary(this)
        val muted = ChatThemeColors.textMuted(this)
        val cardFill = ChatThemeColors.sheetCardFillColor(this)
        val border = ChatThemeColors.cardBorder(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(28))
        }
        val handle = View(this).apply {
            background = ChatThemeColors.pillDrawable(
                this@SoftwareUpdatesActivity,
                startColor = ColorUtils.setAlphaComponent(muted, 96),
                cornerRadiusDp = 2f
            )
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(18)
            }
        }
        root.addView(handle)
        root.addView(TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = JarvisFonts.bold
            setTextColor(primary)
        })
        root.addView(TextView(this).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = JarvisFonts.regular
            setTextColor(secondary)
            setPadding(0, dp(4), 0, dp(16))
        })

        options.forEachIndexed { idx, opt ->
            val selected = opt.key == selectedKey
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(60)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = ChatThemeColors.cardDrawable(
                    this@SoftwareUpdatesActivity,
                    fillColor = if (selected) ColorUtils.setAlphaComponent(accent, 26) else cardFill,
                    strokeColor = if (selected) accent else ColorUtils.setAlphaComponent(border, 120),
                    cornerRadiusDp = 16f,
                    strokeWidthDp = if (selected) 1.4f else 0.9f
                )
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { if (idx > 0) topMargin = dp(10) }
                setOnClickListener {
                    dialog.dismiss()
                    onSelected(opt)
                }
            }
            LiquidMotion.pressFeel(row)

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(12)
                }
            }
            val titleLine = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleLine.addView(TextView(this).apply {
                text = opt.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                typeface = JarvisFonts.semibold
                setTextColor(if (selected) accent else primary)
            })
            val badgeText = when {
                selected -> getString(R.string.ota_branch_badge_active)
                !opt.badge.isNullOrBlank() -> opt.badge
                else -> null
            }
            if (badgeText != null) {
                titleLine.addView(TextView(this).apply {
                    text = badgeText
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    typeface = JarvisFonts.semibold
                    val badgeTone = if (selected) accent else muted
                    setTextColor(ChatThemeColors.readableInkOverTint(this@SoftwareUpdatesActivity, badgeTone, 0.14f))
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                    background = ChatThemeColors.pillDrawable(
                        this@SoftwareUpdatesActivity,
                        startColor = ColorUtils.setAlphaComponent(badgeTone, 28),
                        cornerRadiusDp = 8f
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(8) }
                })
            }
            info.addView(titleLine)
            if (opt.subtitle.isNotBlank()) {
                info.addView(TextView(this).apply {
                    text = opt.subtitle
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = JarvisFonts.regular
                    setTextColor(secondary)
                    setPadding(0, dp(3), 0, 0)
                })
            }

            val radioOuter = View(this).apply {
                background = ChatThemeColors.circleDrawable(
                    this@SoftwareUpdatesActivity,
                    fillColor = if (selected) accent else ChatThemeColors.chipBg(this@SoftwareUpdatesActivity),
                    strokeColor = if (selected) accent else ColorUtils.setAlphaComponent(muted, 140),
                    strokeWidthDp = 1.5f
                )
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
            }
            row.addView(info)
            row.addView(radioOuter)
            root.addView(row)
        }

        ChatThemeColors.applyBottomSheetSurface(dialog, root)
        dialog.setContentView(root)
        dialog.show()
    }

    // ---- Actions ------------------------------------------------------------------------------

    private fun setPrimary(labelRes: Int, enabled: Boolean) {
        primaryButton.text = getString(labelRes)
        primaryButton.isEnabled = enabled
        primaryButton.alpha = if (enabled) 1f else 0.52f
    }

    private fun setSecondary(labelRes: Int) {
        secondaryButton.text = getString(labelRes)
        secondaryButton.visibility = View.VISIBLE
    }

    private fun onPrimary() {
        val app = applicationContext
        when (val state = lastState) {
            is OtaState.Available -> lifecycleScope.launch { OtaManager.download(app) }
            is OtaState.Downloading -> lifecycleScope.launch { OtaManager.cancelDownload(app) }
            is OtaState.Ready -> lifecycleScope.launch { OtaManager.install(app) }
            is OtaState.NeedsInstallPermission -> {
                if (packageManager.canRequestPackageInstalls()) {
                    lifecycleScope.launch { OtaManager.install(app) }
                } else {
                    runCatching { startActivity(OtaManager.installPermissionIntent(app)) }
                }
            }
            is OtaState.Failed -> {
                if (state.canRetry && state.release != null) {
                    lifecycleScope.launch { OtaManager.download(app) }
                } else {
                    lifecycleScope.launch { OtaManager.check(app, manual = true) }
                }
            }
            else -> lifecycleScope.launch { OtaManager.check(app, manual = true) }
        }
    }

    private fun onSecondary() {
        lifecycleScope.launch { OtaManager.check(applicationContext, manual = true) }
    }

    private fun setWsPrimary(labelRes: Int, enabled: Boolean) {
        wsPrimaryButton.text = getString(labelRes)
        wsPrimaryButton.isEnabled = enabled
        wsPrimaryButton.alpha = if (enabled) 1f else 0.52f
    }

    private fun setWsSecondary(labelRes: Int) {
        wsSecondaryButton.text = getString(labelRes)
        wsSecondaryButton.visibility = View.VISIBLE
    }

    private fun onWorkSpacePrimary() {
        val app = applicationContext
        when (val state = lastWorkSpaceState) {
            is WorkSpaceOtaState.NotInstalledAvailable -> WorkSpaceOtaManager.startDownload(app)
            is WorkSpaceOtaState.UpdateAvailable -> WorkSpaceOtaManager.startDownload(app)
            is WorkSpaceOtaState.Downloading -> WorkSpaceOtaManager.cancelDownload(app)
            is WorkSpaceOtaState.Ready -> WorkSpaceOtaManager.installDownloaded(app)
            is WorkSpaceOtaState.NeedsInstallPermission -> {
                if (packageManager.canRequestPackageInstalls()) {
                    WorkSpaceOtaManager.installDownloaded(app)
                } else {
                    runCatching { startActivity(WorkSpaceOtaManager.installPermissionIntent(app)) }
                }
            }
            is WorkSpaceOtaState.UpToDate -> {
                if (state.installed.installed) {
                    WorkSpaceLauncher.openOrOfferInstall(this)
                } else {
                    lifecycleScope.launch { WorkSpaceOtaManager.check(app, manual = true) }
                }
            }
            is WorkSpaceOtaState.NoReleasePublished -> {
                if (state.installed.installed) {
                    WorkSpaceLauncher.openOrOfferInstall(this)
                } else {
                    lifecycleScope.launch { WorkSpaceOtaManager.check(app, manual = true) }
                }
            }
            is WorkSpaceOtaState.InstalledReady -> {
                WorkSpaceLauncher.openOrOfferInstall(this)
            }
            is WorkSpaceOtaState.Failed -> {
                if (state.canRetry && state.release != null) {
                    WorkSpaceOtaManager.startDownload(app)
                } else {
                    lifecycleScope.launch { WorkSpaceOtaManager.check(app, manual = true) }
                }
            }
            else -> lifecycleScope.launch { WorkSpaceOtaManager.check(app, manual = true) }
        }
    }

    private fun onWorkSpaceSecondary() {
        val installed = WorkSpaceOtaManager.installed.value
        val state = lastWorkSpaceState
        when {
            state is WorkSpaceOtaState.NeedsInstallPermission -> WorkSpaceOtaManager.cancelDownload(applicationContext)
            state is WorkSpaceOtaState.NotInstalledAvailable -> lifecycleScope.launch { WorkSpaceOtaManager.check(applicationContext, manual = true) }
            state is WorkSpaceOtaState.Failed && state.canRetry && state.release != null -> lifecycleScope.launch { WorkSpaceOtaManager.check(applicationContext, manual = true) }
            state is WorkSpaceOtaState.UpToDate || state is WorkSpaceOtaState.NoReleasePublished || state is WorkSpaceOtaState.InstalledReady || state is WorkSpaceOtaState.Failed -> {
                lifecycleScope.launch { WorkSpaceOtaManager.check(applicationContext, manual = true) }
            }
            installed.installed -> WorkSpaceLauncher.openOrOfferInstall(this)
            else -> lifecycleScope.launch { WorkSpaceOtaManager.check(applicationContext, manual = true) }
        }
    }

    // ---- View helpers -------------------------------------------------------------------------

    private fun OtaState.releaseOrNull(): OtaRelease? = when (this) {
        is OtaState.Available -> release
        is OtaState.Downloading -> release
        is OtaState.Verifying -> release
        is OtaState.Ready -> release
        is OtaState.NeedsInstallPermission -> release
        is OtaState.Installing -> release
        is OtaState.Failed -> release
        else -> null
    }

    private fun WorkSpaceOtaState.releaseOrNull(): WorkSpaceRelease? = when (this) {
        is WorkSpaceOtaState.NotInstalledAvailable -> release
        is WorkSpaceOtaState.UpdateAvailable -> release
        is WorkSpaceOtaState.UpToDate -> release
        is WorkSpaceOtaState.Downloading -> release
        is WorkSpaceOtaState.Verifying -> release
        is WorkSpaceOtaState.Ready -> release
        is WorkSpaceOtaState.NeedsInstallPermission -> release
        is WorkSpaceOtaState.Installing -> release
        is WorkSpaceOtaState.InstalledReady -> release
        is WorkSpaceOtaState.Failed -> release
        else -> null
    }

    private fun styledPoint(point: String, tone: Int): CharSequence {
        val colon = point.indexOf(':')
        val out = SpannableStringBuilder()
        if (colon in 3..42 && colon < point.length - 1) {
            val lead = point.substring(0, colon + 1)
            out.append(lead)
            out.setSpan(JarvisTypefaceSpan(JarvisFonts.semibold), 0, lead.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(ForegroundColorSpan(tone), 0, lead.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val detail = point.substring(colon + 1)
            val start = out.length
            out.append(detail)
            out.setSpan(JarvisTypefaceSpan(JarvisFonts.regular), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else {
            out.append(point)
            out.setSpan(JarvisTypefaceSpan(JarvisFonts.medium), 0, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    private fun applyStateBadge(view: TextView, text: String, tone: Int) {
        view.text = text
        view.setTextColor(ChatThemeColors.readableInkOverTint(this, tone, 0.16f))
        view.background = ChatThemeColors.pillDrawable(
            this,
            startColor = ColorUtils.setAlphaComponent(tone, 34),
            cornerRadiusDp = 12f,
            strokeColor = ColorUtils.setAlphaComponent(tone, 92),
            strokeWidthDp = 0.9f
        )
    }

    private fun roundedProgressDrawable(fill: Int, track: Int): LayerDrawable {
        val radius = dp(4).toFloat()
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(track)
        }
        val fg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fill)
        }
        return LayerDrawable(arrayOf(bg, ClipDrawable(fg, Gravity.START, ClipDrawable.HORIZONTAL))).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    private fun responsiveHorizontalPadding(): Int {
        val screenDp = resources.configuration.screenWidthDp
        return when {
            screenDp >= 640 -> dp((screenDp - 560) / 2).coerceAtLeast(dp(24))
            screenDp < 360 -> dp(14)
            else -> dp(20)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        tag = SettingsGlassKit.CARD_TAG
        val fill = ChatThemeColors.attr(this@SoftwareUpdatesActivity, R.attr.themeCardBg, ChatThemeColors.sheetCardFillColor(this@SoftwareUpdatesActivity))
        background = ChatThemeColors.cardDrawable(
            this@SoftwareUpdatesActivity,
            fillColor = fill,
            strokeColor = ChatThemeColors.cardBorder(this@SoftwareUpdatesActivity),
            cornerRadiusDp = 24f,
            strokeWidthDp = 1f
        )
        if (GlassMode.plain()) elevation = dp(3).toFloat()
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(16) }
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(this@SoftwareUpdatesActivity), 110))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun sectionTitle(value: String): View = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        letterSpacing = 0.08f
        typeface = JarvisFonts.semibold
        setTextColor(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
        setPadding(dp(6), dp(4), dp(6), dp(8))
    }

    private fun responsiveActionsRow(primary: View, secondary: View): LinearLayout = LinearLayout(this).apply {
        val compact = resources.configuration.screenWidthDp < 360
        orientation = if (compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) }
        if (compact) {
            primary.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            secondary.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
            addView(primary)
            addView(secondary)
        } else {
            secondary.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(10)
            }
            primary.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(secondary)
            addView(primary)
        }
    }

    private fun actionButton(emphasized: Boolean, onClick: () -> Unit): TextView = TextView(this).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (emphasized) 14.5f else 14f)
        typeface = if (emphasized) JarvisFonts.semibold else JarvisFonts.medium
        val accent = ChatThemeColors.accent(this@SoftwareUpdatesActivity)
        setTextColor(if (emphasized) ChatThemeColors.onAccent(this@SoftwareUpdatesActivity, accent) else ChatThemeColors.textPrimary(this@SoftwareUpdatesActivity))
        setPadding(dp(18), dp(12), dp(18), dp(12))
        minimumHeight = dp(48)
        minimumWidth = dp(48)
        maxLines = 2
        background = if (emphasized) {
            ChatThemeColors.pillDrawable(this@SoftwareUpdatesActivity, startColor = accent, cornerRadiusDp = 16f)
        } else {
            ChatThemeColors.pillDrawable(
                this@SoftwareUpdatesActivity,
                startColor = ChatThemeColors.chipBg(this@SoftwareUpdatesActivity),
                cornerRadiusDp = 16f,
                strokeColor = ChatThemeColors.cardBorder(this@SoftwareUpdatesActivity),
                strokeWidthDp = 1f
            )
        }
        isClickable = true
        isFocusable = true
        LiquidMotion.pressFeel(this)
        setOnClickListener { onClick() }
    }

    private fun switchRow(titleRes: Int, subtitleRes: Int, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            isFocusable = true
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12)
            }
        }
        info.addView(TextView(this).apply {
            text = getString(titleRes)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.textPrimary(this@SoftwareUpdatesActivity))
        })
        info.addView(TextView(this).apply {
            text = getString(subtitleRes)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = JarvisFonts.regular
            setTextColor(ChatThemeColors.textMuted(this@SoftwareUpdatesActivity))
            setPadding(0, dp(2), 0, 0)
        })
        val toggle = SwitchCompat(this).apply {
            isChecked = checked
            contentDescription = getString(titleRes)
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        ThemeManager.tintSwitch(toggle, ChatThemeColors.accent(this))
        row.addView(info)
        row.addView(toggle)
        row.setOnClickListener { toggle.toggle() }
        return row
    }
}
