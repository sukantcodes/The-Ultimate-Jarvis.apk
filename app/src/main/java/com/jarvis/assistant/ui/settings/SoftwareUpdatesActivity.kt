package com.jarvis.assistant.ui.settings

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.R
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
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/**
 * Settings → Privacy & About → Software Updates. Shows the live state of [OtaManager] (check, download progress and
 * speed, verification, install), the release notes of the offered build, the updater settings, and the update history.
 * Everything is drawn from theme attributes so it follows the JARVIS theme like the rest of the app.
 */
class SoftwareUpdatesActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FOCUS_WORKSPACE = "focus_workspace"
        const val EXTRA_TRIGGER_WORKSPACE_CHECK = "trigger_workspace_check"
    }

    private lateinit var settings: OtaSettings
    private lateinit var mainScroll: ScrollView

    private lateinit var versionLine: TextView
    private lateinit var checkedLine: TextView
    private lateinit var statusTitle: TextView
    private lateinit var statusDetail: TextView
    private lateinit var orbit: OtaOrbitView
    private lateinit var progressInfo: TextView
    private lateinit var primaryButton: TextView
    private lateinit var secondaryButton: TextView
    private lateinit var notesCard: LinearLayout
    private lateinit var notesHeading: TextView
    private lateinit var notesMeta: TextView
    private lateinit var notesList: LinearLayout
    private lateinit var historyList: LinearLayout
    private lateinit var branchSubLine: TextView

    private lateinit var wsSectionTitle: View
    private lateinit var wsVersionLine: TextView
    private lateinit var wsChannelLine: TextView
    private lateinit var wsStatusTitle: TextView
    private lateinit var wsStatusDetail: TextView
    private lateinit var wsVerificationBadge: TextView
    private lateinit var wsProgress: ProgressBar
    private lateinit var wsProgressInfo: TextView
    private lateinit var wsPrimaryButton: TextView
    private lateinit var wsSecondaryButton: TextView
    private lateinit var wsNotesMeta: TextView
    private lateinit var wsNotesList: LinearLayout

    private var lastState: OtaState = OtaState.Idle
    private var lastWorkSpaceState: WorkSpaceOtaState = WorkSpaceOtaState.Idle

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        settings = OtaSettings(this)
        OtaManager.restoreAsync(applicationContext)

        val scroll = ScrollView(this).apply { isFillViewport = true }
        mainScroll = scroll
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(40))
        }
        scroll.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(scroll)
        ThemeManager.applyDynamicBackground(scroll)

        buildHeader(content)
        buildStatusCard(content)
        buildNotesCard(content)
        buildWorkSpaceCard(content)
        buildSettingsCard(content)
        buildHistoryCard(content)

        if (intent?.getBooleanExtra(EXTRA_FOCUS_WORKSPACE, false) == true) {
            mainScroll.post { mainScroll.smoothScrollTo(0, wsSectionTitle.top.coerceAtLeast(0)) }
        }
    }

    override fun onStart() {
        super.onStart()
        OtaManager.setVisible(OtaManager.SETTINGS_SCREEN, true)
        WorkSpaceOtaManager.setUiVisible(true)
        WorkSpaceOtaManager.refreshInstalledStatus(applicationContext)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { OtaManager.state.collect { renderState(it) } }
                launch { OtaManager.feed.collect { renderFeed(it) } }
                launch { WorkSpaceOtaManager.state.collect { renderWorkSpaceState(it) } }
                launch { WorkSpaceOtaManager.installed.collect { renderWorkSpaceInstalled(it) } }
            }
        }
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

    // ---- Sections -----------------------------------------------------------------------------

    private fun buildHeader(content: LinearLayout) {
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val back = TextView(this).apply {
            text = "‹"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            setTextColor(themeColor(R.attr.themeTextPrimary))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(themeColor(R.attr.themeChipBg))
            }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) }
            contentDescription = getString(R.string.ota_back)
            isClickable = true
            isFocusable = true
            setOnClickListener { finish() }
        }
        top.addView(back)
        top.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(getString(R.string.ota_title), 25f, primary = true, bold = true))
            addView(text(getString(R.string.ota_subtitle), 12f, primary = false).apply { setPadding(0, dp(2), 0, 0) })
        })
        content.addView(top)
        content.addView(View(this), LinearLayout.LayoutParams(1, dp(16)))
    }

    private fun buildStatusCard(content: LinearLayout) {
        val card = card()
        versionLine = text(
            getString(R.string.ota_installed, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE), 13f, primary = false
        )
        checkedLine = text("", 12f, primary = false).apply { setPadding(0, dp(2), 0, dp(12)) }
        statusTitle = text("", 20f, primary = true, bold = true)
        statusDetail = text("", 13f, primary = false).apply { setPadding(0, dp(4), 0, 0) }
        orbit = OtaOrbitView(
            this, ThemeManager.getThemeAccentColor(), ThemeManager.getThemeSecondaryColor(),
            themeColor(R.attr.themeTextPrimary), themeColor(R.attr.themeTextMuted)
        ).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(12) }
        }
        progressInfo = text("", 12f, primary = false).apply {
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        primaryButton = button(emphasized = true) { onPrimary() }
        secondaryButton = button(emphasized = false) { onSecondary() }
        val actions = actionsFlowRow(secondaryButton, primaryButton)
        card.addView(versionLine)
        card.addView(checkedLine)
        card.addView(statusTitle)
        card.addView(statusDetail)
        card.addView(orbit)
        card.addView(progressInfo)
        card.addView(actions)
        content.addView(card)
    }

    private fun buildNotesCard(content: LinearLayout) {
        notesCard = card().apply { visibility = View.GONE }
        notesHeading = text(getString(R.string.ota_notes_title), 18f, primary = true, bold = true)
        notesMeta = text("", 12f, primary = false).apply { setPadding(0, dp(2), 0, dp(8)) }
        notesList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        notesCard.addView(notesHeading)
        notesCard.addView(notesMeta)
        notesCard.addView(notesList)
        content.addView(notesCard)
    }

    private fun buildWorkSpaceCard(content: LinearLayout) {
        wsSectionTitle = sectionTitle(getString(R.string.ws_ota_section_title))
        content.addView(wsSectionTitle)
        val card = card()
        wsVersionLine = text("", 13f, primary = false).apply { setPadding(0, 0, 0, dp(4)) }
        wsChannelLine = text(
            getString(R.string.ws_ota_channel_line, WorkSpaceOtaManager.selectedChannel(this)),
            12.5f,
            primary = false
        ).apply {
            minimumHeight = dp(44)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(8))
            isClickable = true
            isFocusable = true
            setTextColor(ThemeManager.getThemeAccentColor())
            setOnClickListener { showWorkSpaceChannelPicker() }
        }
        wsStatusTitle = text(getString(R.string.ws_ota_status_idle), 18f, primary = true, bold = true)
        wsStatusDetail = text("", 13f, primary = false).apply { setPadding(0, dp(4), 0, 0) }
        wsVerificationBadge = text("", 12f, primary = false, bold = true).apply {
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        wsProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressTintList = ColorStateList.valueOf(ThemeManager.getThemeAccentColor())
            indeterminateTintList = ColorStateList.valueOf(ThemeManager.getThemeAccentColor())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(12) }
        }
        wsProgressInfo = text("", 12f, primary = false).apply {
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        wsNotesMeta = text("", 12f, primary = false).apply {
            visibility = View.GONE
            setPadding(0, dp(10), 0, dp(4))
        }
        wsNotesList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        wsPrimaryButton = button(emphasized = true) { onWorkSpacePrimary() }
        wsSecondaryButton = button(emphasized = false) { onWorkSpaceSecondary() }
        val actions = actionsFlowRow(wsSecondaryButton, wsPrimaryButton)
        card.addView(wsVersionLine)
        card.addView(wsChannelLine)
        card.addView(wsStatusTitle)
        card.addView(wsStatusDetail)
        card.addView(wsVerificationBadge)
        card.addView(wsProgress)
        card.addView(wsProgressInfo)
        card.addView(wsNotesMeta)
        card.addView(wsNotesList)
        card.addView(actions)
        content.addView(card)
        renderWorkSpaceInstalled(WorkSpaceOtaManager.installed.value)
        renderWorkSpaceState(WorkSpaceOtaManager.state.value)
    }

    private fun buildSettingsCard(content: LinearLayout) {
        content.addView(sectionTitle(getString(R.string.ota_settings_title)))
        val card = card()
        val branchRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = dp(48)
            setPadding(0, dp(10), 0, dp(10))
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
            }
            setOnClickListener { showBranchPicker() }
        }
        branchRow.addView(text(getString(R.string.ota_set_branch_title), 16f, primary = true, bold = true))
        branchSubLine = text(getString(R.string.ota_set_branch_sub, settings.branch), 13f, primary = false)
            .apply { setPadding(0, dp(2), 0, 0) }
        branchRow.addView(branchSubLine)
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
        card.addView(historyList)
        content.addView(card)
        renderHistory()
    }

    // ---- Rendering ----------------------------------------------------------------------------

    private fun renderState(state: OtaState) {
        lastState = state
        checkedLine.text = if (settings.lastCheckAt > 0L) {
            getString(
                R.string.ota_last_check,
                DateUtils.getRelativeTimeSpanString(settings.lastCheckAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            )
        } else {
            getString(R.string.ota_never_checked)
        }
        // Hidden only for states without work, so a running animation is not restarted on every update.
        if (state !is OtaState.Downloading && state !is OtaState.Verifying && state !is OtaState.Ready &&
            state !is OtaState.Installing && state != OtaState.Checking
        ) orbit.visibility = View.GONE
        progressInfo.visibility = View.GONE
        statusDetail.visibility = View.VISIBLE
        secondaryButton.visibility = View.GONE

        when (state) {
            OtaState.Idle -> {
                statusTitle.text = getString(R.string.ota_status_idle)
                statusDetail.visibility = View.GONE
                setPrimary(R.string.ota_btn_check, enabled = true)
            }
            OtaState.Checking -> {
                statusTitle.text = getString(R.string.ota_status_checking)
                statusDetail.visibility = View.GONE
                orbit.show(OtaOrbitView.Mode.WORKING, 0, getString(R.string.ota_orbit_checking))
                setPrimary(R.string.ota_btn_check, enabled = false)
            }
            is OtaState.UpToDate -> {
                statusTitle.text = getString(R.string.ota_status_uptodate)
                statusDetail.text = state.message
                statusDetail.visibility = if (state.message.isBlank()) View.GONE else View.VISIBLE
                setPrimary(R.string.ota_btn_check, enabled = true)
            }
            is OtaState.Available -> {
                statusTitle.text = getString(R.string.ota_status_available, state.release.versionName)
                statusDetail.text = OtaFormat.bytes(state.release.sizeBytes)
                setPrimary(R.string.ota_btn_download, enabled = true)
            }
            is OtaState.Downloading -> {
                statusTitle.text = getString(R.string.ota_status_downloading, state.release.versionName)
                statusDetail.text = state.note.orEmpty()
                statusDetail.visibility = if (state.note.isNullOrBlank()) View.GONE else View.VISIBLE
                val percent = OtaFormat.percent(state.bytes, state.total)
                val fraction = if (state.total > 0L) state.bytes.toFloat() / state.total else 0f
                orbit.show(OtaOrbitView.Mode.PROGRESS, 0, getString(R.string.ota_step_download), fraction)
                val remaining = (state.total - state.bytes).coerceAtLeast(0L)
                val eta = if (state.bytesPerSecond >= 1.0) OtaFormat.eta((remaining / state.bytesPerSecond).toLong()) else ""
                progressInfo.text = if (eta.isEmpty()) {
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
                progressInfo.visibility = View.VISIBLE
                setPrimary(R.string.ota_btn_cancel, enabled = true)
            }
            is OtaState.Verifying -> {
                statusTitle.text = getString(R.string.ota_status_verifying)
                statusDetail.text = getString(R.string.ota_verifying_detail)
                orbit.show(OtaOrbitView.Mode.WORKING, 1, getString(R.string.ota_step_verify))
                setPrimary(R.string.ota_btn_install, enabled = false)
            }
            is OtaState.Ready -> {
                statusTitle.text = getString(R.string.ota_status_ready, state.release.versionName)
                statusDetail.text = getString(R.string.ota_ready_detail)
                orbit.show(OtaOrbitView.Mode.DONE, 1, getString(R.string.ota_orbit_ready))
                setPrimary(R.string.ota_btn_install, enabled = true)
            }
            is OtaState.NeedsInstallPermission -> {
                statusTitle.text = getString(R.string.ota_status_permission)
                statusDetail.text = getString(R.string.ota_status_permission_detail)
                setPrimary(
                    if (packageManager.canRequestPackageInstalls()) R.string.ota_btn_install else R.string.ota_btn_permission,
                    enabled = true
                )
            }
            is OtaState.Installing -> {
                statusTitle.text = getString(R.string.ota_status_installing)
                statusDetail.text = getString(R.string.ota_installing_detail)
                orbit.show(OtaOrbitView.Mode.WORKING, 2, getString(R.string.ota_step_install))
                setPrimary(R.string.ota_btn_install, enabled = false)
            }
            is OtaState.Failed -> {
                statusTitle.text = getString(R.string.ota_status_failed)
                statusDetail.text = state.message
                if (state.canRetry) {
                    setPrimary(R.string.ota_btn_retry, enabled = true)
                    secondaryButton.text = getString(R.string.ota_btn_check)
                    secondaryButton.visibility = View.VISIBLE
                } else {
                    setPrimary(R.string.ota_btn_check, enabled = true)
                }
            }
        }
        renderNotes(state.releaseOrNull() ?: OtaManager.feed.value?.release?.takeIf { it.versionCode > BuildConfig.VERSION_CODE })
        renderHistory()
    }

    private fun renderFeed(feed: OtaFeed?) {
        val offered = feed?.release?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
        renderNotes(lastState.releaseOrNull() ?: offered)
        renderHistory()
    }

    private fun renderNotes(release: OtaRelease?) {
        if (release == null) {
            notesCard.visibility = View.GONE
            return
        }
        notesCard.visibility = View.VISIBLE
        notesHeading.text = getString(R.string.ota_notes_title) + " · v" + release.versionName
        notesMeta.text = getString(
            R.string.ota_release_meta, release.versionCode, OtaFormat.bytes(release.sizeBytes),
            OtaFormat.published(release.publishedAt)
        )
        renderWhatsNew(OtaPromptPolicy.conciseNotes(release.releaseNotes, maxLines = 12, maxLineChars = 160))
    }

    /** "What's new" as coloured bullet points: a bold, accent-coloured lead-in (text before a colon) and a light detail. */
    private fun renderWhatsNew(points: List<String>) {
        renderWhatsNewInto(notesList, points, getString(R.string.ota_notes_empty))
    }

    private fun renderWhatsNewInto(target: LinearLayout, points: List<String>, emptyText: String) {
        target.removeAllViews()
        if (points.isEmpty()) {
            target.addView(text(emptyText, 14f, primary = false))
            return
        }
        val accents = intArrayOf(ThemeManager.getThemeAccentColor(), ThemeManager.getThemeSecondaryColor())
        points.forEachIndexed { index, point ->
            val tone = accents[index % accents.size]
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(6), 0, dp(6))
            }
            row.addView(
                TextView(this).apply {
                    text = "●"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTextColor(tone)
                    setPadding(0, dp(4), dp(12), 0)
                }
            )
            row.addView(
                TextView(this).apply {
                    text = styledPoint(point, tone)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setLineSpacing(0f, 1.15f)
                    setTextColor(themeColor(R.attr.themeTextPrimary))
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            target.addView(row)
        }
    }

    private fun renderWorkSpaceInstalled(installed: WorkSpaceInstalledInfo) {
        val release = lastWorkSpaceState.releaseOrNull()
        val installedLabel = if (installed.installed) {
            "v${installed.versionName ?: "?"} (${installed.versionCode ?: 0L})"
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

        wsProgress.visibility = View.GONE
        wsProgressInfo.visibility = View.GONE
        wsVerificationBadge.visibility = View.GONE
        wsStatusDetail.visibility = View.VISIBLE
        wsSecondaryButton.visibility = View.GONE

        when (state) {
            WorkSpaceOtaState.Idle -> {
                wsStatusTitle.text = getString(R.string.ws_ota_status_idle)
                wsStatusDetail.visibility = View.GONE
                setWsPrimary(R.string.ws_ota_btn_check, enabled = true)
                if (installed.installed) setWsSecondary(R.string.ws_ota_btn_launch)
            }
            WorkSpaceOtaState.Checking -> {
                wsStatusTitle.text = getString(R.string.ws_ota_status_checking)
                wsStatusDetail.visibility = View.GONE
                wsProgress.isIndeterminate = true
                wsProgress.visibility = View.VISIBLE
                setWsPrimary(R.string.ws_ota_btn_check, enabled = false)
            }
            is WorkSpaceOtaState.NotInstalledAvailable -> {
                wsStatusTitle.text = "Ready to install v${state.release.versionName}"
                wsStatusDetail.text = "${OtaFormat.bytes(state.release.sizeBytes)} · Independent package ${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}"
                setWsPrimary(R.string.ws_ota_btn_install, enabled = true)
                setWsSecondary(R.string.ws_ota_btn_check)
            }
            is WorkSpaceOtaState.UpdateAvailable -> {
                wsStatusTitle.text = "Update available: v${state.release.versionName}"
                wsStatusDetail.text = "Installed v${state.installed.versionName ?: "?"} -> v${state.release.versionName} (${OtaFormat.bytes(state.release.sizeBytes)})"
                setWsPrimary(R.string.ws_ota_btn_update, enabled = true)
                setWsSecondary(R.string.ws_ota_btn_launch)
            }
            is WorkSpaceOtaState.UpToDate -> {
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
                wsStatusTitle.text = getString(R.string.ws_ota_section_title)
                wsStatusDetail.text = state.message
                if (state.installed.installed) {
                    setWsPrimary(R.string.ws_ota_btn_launch, enabled = true)
                    setWsSecondary(R.string.ws_ota_btn_check_again)
                } else {
                    setWsPrimary(R.string.ws_ota_btn_check, enabled = true)
                }
            }
            is WorkSpaceOtaState.Downloading -> {
                wsStatusTitle.text = getString(R.string.ota_status_downloading, state.release.versionName)
                wsStatusDetail.visibility = View.GONE
                val percent = OtaFormat.percent(state.bytes, state.total)
                wsProgress.isIndeterminate = false
                wsProgress.progress = percent
                wsProgress.visibility = View.VISIBLE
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
                wsStatusTitle.text = getString(R.string.ota_status_verifying)
                wsStatusDetail.text = "Checking SHA-256, package ${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID}, and signing certificate…"
                wsProgress.isIndeterminate = true
                wsProgress.visibility = View.VISIBLE
                setWsPrimary(R.string.ws_ota_btn_install, enabled = false)
            }
            is WorkSpaceOtaState.Ready -> {
                wsStatusTitle.text = getString(R.string.ota_status_ready, state.release.versionName)
                wsStatusDetail.text = getString(R.string.ota_ready_detail)
                wsVerificationBadge.text = state.verificationSummary
                wsVerificationBadge.setTextColor(ThemeManager.getThemeSuccessColor())
                wsVerificationBadge.visibility = View.VISIBLE
                setWsPrimary(R.string.ws_ota_btn_install, enabled = true)
            }
            is WorkSpaceOtaState.NeedsInstallPermission -> {
                wsStatusTitle.text = getString(R.string.ota_status_permission)
                wsStatusDetail.text = getString(R.string.ota_status_permission_detail)
                setWsPrimary(
                    if (packageManager.canRequestPackageInstalls()) R.string.ws_ota_btn_install else R.string.ws_ota_btn_permission,
                    enabled = true
                )
                setWsSecondary(R.string.ws_ota_btn_cancel)
            }
            is WorkSpaceOtaState.Installing -> {
                wsStatusTitle.text = getString(R.string.ota_status_installing)
                wsStatusDetail.text = getString(R.string.ota_installing_detail)
                wsProgress.isIndeterminate = true
                wsProgress.visibility = View.VISIBLE
                setWsPrimary(R.string.ws_ota_btn_install, enabled = false)
            }
            is WorkSpaceOtaState.InstalledReady -> {
                wsStatusTitle.text = "JARVIS WorkSpace installed"
                wsStatusDetail.text = state.autoLaunchBlockedReason
                    ?: "Android confirmed installation of JARVIS WorkSpace v${state.installed.versionName ?: state.release?.versionName ?: ""}. Tap Open WorkSpace below to launch."
                wsVerificationBadge.text = "Confirmed by Android PackageInstaller (${WorkSpaceOtaConfig.WORKSPACE_PACKAGE_ID})"
                wsVerificationBadge.setTextColor(ThemeManager.getThemeSuccessColor())
                wsVerificationBadge.visibility = View.VISIBLE
                setWsPrimary(R.string.ws_ota_btn_launch, enabled = true)
                setWsSecondary(R.string.ws_ota_btn_check_again)
            }
            is WorkSpaceOtaState.Failed -> {
                wsStatusTitle.text = getString(R.string.ota_status_failed)
                wsStatusDetail.text = state.message
                wsVerificationBadge.text = state.message
                wsVerificationBadge.setTextColor(ThemeManager.getThemeWarningColor())
                wsVerificationBadge.visibility = View.VISIBLE
                if (state.canRetry && state.release != null) {
                    setWsPrimary(R.string.ota_btn_retry, enabled = true)
                    setWsSecondary(R.string.ws_ota_btn_check)
                } else {
                    setWsPrimary(R.string.ws_ota_btn_check, enabled = true)
                    if (installed.installed) setWsSecondary(R.string.ws_ota_btn_launch)
                }
            }
        }
        renderWorkSpaceNotes(state.releaseOrNull())
    }

    private fun renderWorkSpaceNotes(release: WorkSpaceRelease?) {
        if (release == null) {
            wsNotesMeta.visibility = View.GONE
            renderWhatsNewInto(wsNotesList, emptyList(), getString(R.string.ws_ota_notes_placeholder))
            return
        }
        wsNotesMeta.text = getString(
            R.string.ota_release_meta, release.versionCode, OtaFormat.bytes(release.sizeBytes),
            OtaFormat.published(release.publishedAt)
        )
        wsNotesMeta.visibility = View.VISIBLE
        renderWhatsNewInto(
            wsNotesList,
            OtaPromptPolicy.conciseNotes(release.releaseNotes, maxLines = 8, maxLineChars = 160),
            getString(R.string.ota_notes_empty)
        )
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

    private fun showWorkSpaceChannelPicker() {
        val channels = arrayOf("stable", "beta")
        val labels = arrayOf("Stable (Production)", "Beta (Early testing)")
        val cur = WorkSpaceOtaManager.selectedChannel(this)
        val idx = channels.indexOf(cur).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("JARVIS WorkSpace Release Channel")
            .setSingleChoiceItems(labels, idx) { dialog, which ->
                val picked = channels[which]
                WorkSpaceOtaManager.setChannel(applicationContext, picked)
                wsChannelLine.text = getString(R.string.ws_ota_channel_line, picked)
                lifecycleScope.launch {
                    WorkSpaceOtaManager.check(applicationContext, manual = true)
                }
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showBranchPicker() {
        val branches = buildList<String> {
            addAll(OtaManager.feed.value?.branches.orEmpty().map { it.name })
            if (OtaConfig.DEFAULT_BRANCH !in this) add(OtaConfig.DEFAULT_BRANCH)
            if ("Jarvis-WorkSpace" !in this) add("Jarvis-WorkSpace")
        }.distinct()
        val currentIdx = branches.indexOf(settings.branch).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.ota_branch_picker_title))
            .setSingleChoiceItems(branches.toTypedArray(), currentIdx) { dialog, which ->
                val picked = branches[which]
                if (picked != settings.branch) {
                    settings.branch = picked
                    branchSubLine.text = getString(R.string.ota_set_branch_sub, picked)
                    lifecycleScope.launch { OtaManager.check(applicationContext, manual = true) }
                }
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun styledPoint(point: String, tone: Int): CharSequence {
        val colon = point.indexOf(':')
        val out = SpannableStringBuilder()
        if (colon in 3..40 && colon < point.length - 1) {
            val lead = point.substring(0, colon + 1)
            out.append(lead)
            out.setSpan(StyleSpan(Typeface.BOLD), 0, lead.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(TypefaceSpan("sans-serif-medium"), 0, lead.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(ForegroundColorSpan(tone), 0, lead.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val detail = point.substring(colon + 1)
            val start = out.length
            out.append(detail)
            out.setSpan(TypefaceSpan("sans-serif-light"), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else {
            out.append(point)
            out.setSpan(TypefaceSpan("sans-serif-medium"), 0, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    private fun renderHistory() {
        historyList.removeAllViews()
        val entries = settings.history().asReversed().take(12)
        if (entries.isEmpty()) {
            historyList.addView(text(getString(R.string.ota_history_empty), 13f, primary = false))
            return
        }
        val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        entries.forEachIndexed { index, entry ->
            if (index > 0) historyList.addView(divider())
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            row.addView(
                text(getString(R.string.ota_history_line, entry.event, entry.versionName), 14f, primary = true, bold = true)
            )
            val detail = format.format(Date(entry.timeMs)) + if (entry.detail.isBlank()) "" else " · " + entry.detail
            row.addView(text(detail, 12f, primary = false).apply { setPadding(0, dp(2), 0, 0) })
            historyList.addView(row)
        }
    }

    // ---- Actions ------------------------------------------------------------------------------

    private fun setPrimary(labelRes: Int, enabled: Boolean) {
        primaryButton.text = getString(labelRes)
        primaryButton.isEnabled = enabled
        primaryButton.alpha = if (enabled) 1f else 0.5f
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
        wsPrimaryButton.alpha = if (enabled) 1f else 0.5f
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

    // ---- View helpers (same look as the Clock pages) --------------------------------------------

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

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun themeColor(attr: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return tv.data
    }

    private fun text(value: String, sizeSp: Float, primary: Boolean, bold: Boolean = false) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(themeColor(if (primary) R.attr.themeTextPrimary else R.attr.themeTextMuted))
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        // Tagged so the shared Settings glass kit turns it into the same lens-glass pane as every Settings card.
        // With Liquid Glass off the kit leaves it alone, so it keeps this flat card.
        tag = com.jarvis.assistant.ui.glass.SettingsGlassKit.CARD_TAG
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(themeColor(R.attr.themeCardBg))
            setStroke(dp(1), themeColor(R.attr.themeCardBorder))
        }
        if (com.jarvis.assistant.ui.glass.GlassMode.plain()) elevation = dp(3).toFloat()
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(16) }
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(themeColor(R.attr.themeCardBorder))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(6) }
    }

    private fun sectionTitle(value: String): View = text(value, 18f, primary = true, bold = true).apply {
        setPadding(0, 0, 0, dp(8))
    }

    private fun actionsFlowRow(vararg buttons: View): ViewGroup {
        val gap = dp(8)
        return object : ViewGroup(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val avail = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                    Int.MAX_VALUE
                } else {
                    (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
                }
                var rowW = 0
                var rowH = 0
                var totalH = 0
                var maxW = 0
                for (i in 0 until childCount) {
                    val c = getChildAt(i)
                    if (c.visibility == View.GONE) continue
                    measureChild(c, widthMeasureSpec, heightMeasureSpec)
                    val cw = c.measuredWidth
                    val ch = c.measuredHeight
                    val nextW = if (rowW == 0) cw else rowW + gap + cw
                    if (rowW > 0 && nextW > avail) {
                        maxW = maxOf(maxW, rowW)
                        totalH += rowH + gap
                        rowW = cw
                        rowH = ch
                    } else {
                        rowW = nextW
                        rowH = maxOf(rowH, ch)
                    }
                }
                if (rowW > 0) {
                    maxW = maxOf(maxW, rowW)
                    totalH += rowH
                }
                setMeasuredDimension(
                    resolveSize(maxW + paddingLeft + paddingRight, widthMeasureSpec),
                    resolveSize(totalH + paddingTop + paddingBottom, heightMeasureSpec)
                )
            }

            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                val contentW = (r - l - paddingLeft - paddingRight).coerceAtLeast(0)
                val rows = ArrayList<MutableList<View>>()
                var cur = mutableListOf<View>()
                var rowW = 0
                for (i in 0 until childCount) {
                    val c = getChildAt(i)
                    if (c.visibility == View.GONE) continue
                    val cw = c.measuredWidth
                    val nextW = if (rowW == 0) cw else rowW + gap + cw
                    if (cur.isNotEmpty() && nextW > contentW) {
                        rows += cur
                        cur = mutableListOf(c)
                        rowW = cw
                    } else {
                        cur += c
                        rowW = nextW
                    }
                }
                if (cur.isNotEmpty()) rows += cur
                var y = paddingTop
                for (row in rows) {
                    val rw = row.sumOf { it.measuredWidth } + gap * (row.size - 1).coerceAtLeast(0)
                    val rh = row.maxOf { it.measuredHeight }
                    var x = paddingLeft + (contentW - rw).coerceAtLeast(0)
                    for (c in row) {
                        val cy = y + (rh - c.measuredHeight) / 2
                        c.layout(x, cy, x + c.measuredWidth, cy + c.measuredHeight)
                        x += c.measuredWidth + gap
                    }
                    y += rh + gap
                }
            }
        }.apply {
            setPadding(0, dp(14), 0, 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            buttons.forEach { btn ->
                (btn.layoutParams as? ViewGroup.MarginLayoutParams)?.marginStart = 0
                addView(btn)
            }
        }
    }

    private fun button(emphasized: Boolean, onClick: () -> Unit) = TextView(this).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setTextColor(themeColor(R.attr.themeTextPrimary))
        setPadding(dp(18), dp(10), dp(18), dp(10))
        minimumHeight = dp(44)
        minimumWidth = dp(44)
        maxLines = 2
        background = GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(themeColor(R.attr.themeChipBg))
            if (emphasized) setStroke(dp(2), ThemeManager.getThemeAccentColor())
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = dp(8) }
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun switchRow(titleRes: Int, subtitleRes: Int, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(0, dp(10), 0, dp(10))
        }
        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(text(getString(titleRes), 16f, primary = true, bold = true))
        info.addView(text(getString(subtitleRes), 13f, primary = false).apply { setPadding(0, dp(2), dp(8), 0) })
        row.addView(info)
        val toggle = SwitchCompat(this).apply {
            isChecked = checked
            contentDescription = getString(titleRes)
            minimumHeight = dp(44)
            minimumWidth = dp(44)
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        ThemeManager.tintSwitch(toggle)
        row.addView(toggle)
        row.setOnClickListener { toggle.toggle() }
        return row
    }
}
