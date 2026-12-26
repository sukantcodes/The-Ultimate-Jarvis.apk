package com.jarvis.assistant.ui.home

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.GlassMotion
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.premium.dp
import com.jarvis.assistant.updates.OtaFormat
import com.jarvis.assistant.updates.OtaManager
import com.jarvis.assistant.updates.OtaPromptPolicy
import com.jarvis.assistant.updates.OtaRelease
import com.jarvis.assistant.updates.OtaSettings
import com.jarvis.assistant.updates.OtaState
import com.jarvis.assistant.util.JarvisFonts
import kotlinx.coroutines.launch

/**
 * The "Update Available" popup shown on Home when a newer build exists.
 *
 * Preserves [OtaPromptPolicy] snooze behaviour verbatim:
 *  - "Later" / drag-dismiss / outside tap / back remembers postponedCode so that version is never asked again.
 *  - Newer builds offer again; one prompt per version per app-run.
 *
 * Morphs phases (Offer → Progress → Permission / Failure / Success) inside ONE dialog card (zero flicker),
 * with a shimmer progress bar, 28sp count-up percent, 600ms "Ready ✓" success moment, haptics, and
 * TalkBack announcements every 10%.
 */
internal class UpdatePromptController(private val activity: AppCompatActivity) {

    private enum class Phase { NONE, OFFER, PROGRESS, PERMISSION, FAILURE, SUCCESS }

    private val settings = OtaSettings(activity)
    private var phase = Phase.NONE
    private var dialog: PremiumDialog? = null
    private var statusView: TextView? = null
    private var bigPercentView: TextView? = null
    private var barView: ProgressBar? = null
    private var shimmerView: View? = null
    private var detailView: TextView? = null
    private var stepViews: List<TextView> = emptyList()
    private var progressAnimator: ValueAnimator? = null
    private var shimmerAnimator: ValueAnimator? = null
    private var awaitingPermission = false
    private var lastAnnouncedDecile = -1
    private var lastDetailUpdateMs = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val progressEase = PathInterpolator(0.2f, 0f, 0f, 1f)

    fun attach() {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                OtaManager.setVisible(OtaManager.UPDATE_PROMPT, true)
            }

            override fun onResume(owner: LifecycleOwner) {
                continueAfterPermission()
            }

            override fun onStop(owner: LifecycleOwner) {
                OtaManager.setVisible(OtaManager.UPDATE_PROMPT, false)
            }

            override fun onDestroy(owner: LifecycleOwner) {
                mainHandler.removeCallbacksAndMessages(null)
                clearProgressUi()
                val open = dialog
                dialog = null
                phase = Phase.NONE
                open?.dismiss()
            }
        })
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                OtaManager.state.collect { render(it) }
            }
        }
    }

    private fun render(state: OtaState) {
        if (activity.isFinishing || activity.isDestroyed) return
        when (state) {
            is OtaState.Available -> offer(state.release, ready = false)
            is OtaState.Ready -> {
                if (phase == Phase.NONE) offer(state.release, ready = true)
                else if (phase == Phase.PROGRESS) showSuccessMoment()
            }
            is OtaState.Downloading -> if (phase == Phase.PROGRESS) showDownloading(state)
            is OtaState.Verifying -> if (phase == Phase.PROGRESS) showStatus(activity.getString(R.string.ota_popup_verifying), activeStep = 1)
            is OtaState.Installing -> if (phase == Phase.PROGRESS) showSuccessMoment() else handOverToAndroid()
            is OtaState.NeedsInstallPermission -> if (phase == Phase.PROGRESS) showPermission()
            is OtaState.Failed -> if (phase == Phase.PROGRESS || phase == Phase.PERMISSION) showFailure(state)
            else -> Unit
        }
    }

    private fun offer(release: OtaRelease, ready: Boolean) {
        if (phase != Phase.NONE) return
        val allowed = OtaPromptPolicy.shouldPrompt(
            release, BuildConfig.VERSION_CODE.toLong(), Build.VERSION.SDK_INT, settings.postponedCode, promptedThisRun
        )
        if (!allowed) return
        promptedThisRun.add(release.versionCode)
        phase = Phase.OFFER

        val d = PremiumDialog.create(activity)
            .eyebrow(activity.getString(R.string.ota_popup_eyebrow))
            .title(activity.getString(R.string.ota_popup_title))
            .enableDragToDismiss(true) {
                if (phase == Phase.OFFER) postpone(release)
            }
        d.add(offerBody(release, ready, ChatThemeColors.accent(activity)))
        d.negative(activity.getString(R.string.ota_popup_later)) { postpone(release) }
        d.positive(activity.getString(R.string.ota_popup_update)) {
            phase = Phase.PROGRESS
            d.setDragActive(false)
            morphToProgress(d)
            beginUpdate()
            false // Keep the SAME dialog open and morph in place!
        }
        d.onDismissed {
            if (dialog === d) {
                clearProgressUi()
                dialog = null
                if (phase == Phase.OFFER) postpone(release)
                else phase = Phase.NONE
            }
        }
        dialog = d
        d.show()
    }

    private fun postpone(release: OtaRelease) {
        settings.postponedCode = OtaPromptPolicy.postponedAfterLater(settings.postponedCode, release)
        phase = Phase.NONE
    }

    private fun beginUpdate() {
        activity.lifecycleScope.launch { OtaManager.startUpdate(activity.applicationContext) }
    }

    private fun cancelUpdate() {
        phase = Phase.NONE
        clearProgressUi()
        val app = activity.applicationContext
        activity.lifecycleScope.launch { OtaManager.cancelDownload(app) }
    }

    private fun handOverToAndroid() {
        if (phase == Phase.NONE) return
        phase = Phase.NONE
        clearProgressUi()
        val open = dialog
        dialog = null
        open?.dismiss()
    }

    private fun continueAfterPermission() {
        if (!awaitingPermission || !activity.packageManager.canRequestPackageInstalls()) return
        if (OtaManager.state.value !is OtaState.NeedsInstallPermission) return
        awaitingPermission = false
        phase = Phase.PROGRESS
        val d = ensureDialog()
        d.setDragActive(false)
        morphToProgress(d)
        showStatus(activity.getString(R.string.ota_popup_verifying), activeStep = 1)
        val app = activity.applicationContext
        activity.lifecycleScope.launch { OtaManager.install(app) }
    }

    private fun ensureDialog(): PremiumDialog {
        dialog?.let { return it }
        val d = PremiumDialog.create(activity)
            .eyebrow(activity.getString(R.string.ota_popup_eyebrow))
            .title(activity.getString(R.string.ota_popup_progress_title))
        d.onDismissed {
            if (dialog === d) {
                clearProgressUi()
                dialog = null
                phase = Phase.NONE
            }
        }
        dialog = d
        d.show()
        return d
    }

    private fun morphToProgress(d: PremiumDialog) {
        clearProgressUi()
        lastAnnouncedDecile = -1
        val accent = ChatThemeColors.accent(activity)
        val muted = ChatThemeColors.textMuted(activity)
        val primary = ChatThemeColors.textPrimary(activity)

        val stepsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val labels = listOf(
            activity.getString(R.string.ota_popup_step_download),
            activity.getString(R.string.ota_popup_step_verify),
            activity.getString(R.string.ota_popup_step_install)
        )
        val createdSteps = ArrayList<TextView>(labels.size)
        labels.forEachIndexed { index, text ->
            val pill = TextView(activity).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = JarvisFonts.semibold
                gravity = Gravity.CENTER
                setPadding(activity.dp(8f).toInt(), activity.dp(4f).toInt(), activity.dp(8f).toInt(), activity.dp(4f).toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (index > 0) marginStart = activity.dp(8f).toInt()
                }
            }
            createdSteps += pill
            stepsRow.addView(pill)
        }

        val percentLabel = TextView(activity).apply {
            text = "0%"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = JarvisFonts.bold
            setTextColor(accent)
            gravity = Gravity.CENTER
            visibility = View.VISIBLE
        }
        val status = label(activity.getString(R.string.ota_popup_starting), 14f, primary, bold = true).apply {
            gravity = Gravity.CENTER
        }
        val barContainer = FrameLayout(activity).apply {
            clipChildren = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(8f).toInt()).apply {
                topMargin = activity.dp(12f).toInt()
            }
        }
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
            progressDrawable = roundedProgressDrawable(accent, ColorUtils.setAlphaComponent(muted, 56))
            indeterminateTintList = ColorStateList.valueOf(accent)
        }
        val shimmer = View(activity).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    ColorUtils.setAlphaComponent(ChatThemeColors.onAccent(activity, accent), 0),
                    ColorUtils.setAlphaComponent(ChatThemeColors.onAccent(activity, accent), 120),
                    ColorUtils.setAlphaComponent(ChatThemeColors.onAccent(activity, accent), 0)
                )
            )
            alpha = 0f
        }
        barContainer.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        barContainer.addView(shimmer, FrameLayout.LayoutParams(activity.dp(64f).toInt(), ViewGroup.LayoutParams.MATCH_PARENT))

        val detail = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = JarvisFonts.medium
            setTextColor(ChatThemeColors.textSecondary(activity))
            background = ChatThemeColors.pillDrawable(
                activity,
                startColor = ColorUtils.setAlphaComponent(accent, 22),
                cornerRadiusDp = 12f,
                strokeColor = ColorUtils.setAlphaComponent(accent, 52),
                strokeWidthDp = 0.8f
            )
            setPadding(activity.dp(12f).toInt(), activity.dp(4f).toInt(), activity.dp(12f).toInt(), activity.dp(4f).toInt())
            visibility = View.GONE
        }

        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(stepsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = activity.dp(12f).toInt()
            })
            addView(percentLabel)
            addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dp(4f).toInt()
            })
            addView(barContainer)
            addView(detail, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dp(12f).toInt()
            })
        }

        statusView = status
        bigPercentView = percentLabel
        barView = bar
        shimmerView = shimmer
        detailView = detail
        stepViews = createdSteps
        updateStepBadges(activeStep = 0)
        startShimmer(shimmer, barContainer)

        d.morphContent(
            eyebrow = activity.getString(R.string.ota_popup_eyebrow),
            title = activity.getString(R.string.ota_popup_progress_title),
            message = null,
            body = body,
            destructive = false,
            negLabel = activity.getString(R.string.ota_popup_cancel),
            negAction = { cancelUpdate() },
            posLabel = activity.getString(R.string.ota_popup_hide),
            posAction = { true }
        )
    }

    private fun startShimmer(shimmer: View, container: View) {
        shimmerAnimator?.cancel()
        if (!GlassMotion.animationsOn(container)) {
            shimmer.alpha = 0f
            return
        }
        shimmer.alpha = 1f
        shimmerAnimator = ValueAnimator.ofFloat(-0.3f, 1.3f).apply {
            duration = 1200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val w = container.width.toFloat().coerceAtLeast(1f)
                shimmer.translationX = f * w
            }
            start()
        }
    }

    private fun showDownloading(state: OtaState.Downloading) {
        val status = statusView ?: return
        val bar = barView ?: return
        val percent = OtaFormat.percent(state.bytes, state.total).coerceIn(0, 100)
        status.text = activity.getString(R.string.ota_popup_downloading, percent)
        updateStepBadges(activeStep = 0)
        animateProgress(bar, percent)
        val decile = percent / 10
        if (decile > lastAnnouncedDecile && decile in 1..10) {
            lastAnnouncedDecile = decile
            status.announceForAccessibility(status.text)
        }
        val nowMs = android.os.SystemClock.uptimeMillis()
        if (nowMs - lastDetailUpdateMs >= 500L || percent == 0 || percent >= 100) {
            lastDetailUpdateMs = nowMs
            val remaining = (state.total - state.bytes).coerceAtLeast(0L)
            val eta = if (state.bytesPerSecond >= 1.0) OtaFormat.eta((remaining / state.bytesPerSecond).toLong()) else ""
            val line = OtaFormat.bytes(state.bytes) + " / " + OtaFormat.bytes(state.total) +
                (if (state.bytesPerSecond >= 1.0) " · " + OtaFormat.speed(state.bytesPerSecond) else "") +
                (if (eta.isNotEmpty()) " · $eta" else "")
            val text = if (state.note.isNullOrBlank()) line else state.note + "\n" + line
            detailView?.let {
                it.text = text
                it.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
            }
        }
    }

    private fun showStatus(text: String, activeStep: Int) {
        statusView?.text = text
        updateStepBadges(activeStep = activeStep)
        barView?.let { bar ->
            progressAnimator?.cancel()
            progressAnimator = null
            bar.isIndeterminate = true
        }
        bigPercentView?.visibility = if (activeStep == 0) View.VISIBLE else View.GONE
        detailView?.let {
            it.text = ""
            it.visibility = View.GONE
        }
    }

    private fun showSuccessMoment() {
        if (phase == Phase.SUCCESS) return
        phase = Phase.SUCCESS
        dialog?.hapticConfirm()
        updateStepBadges(activeStep = 3)
        barView?.let { animateProgress(it, 100) }
        bigPercentView?.text = "✓"
        statusView?.text = activity.getString(R.string.ota_orbit_ready)
        shimmerAnimator?.cancel()
        shimmerView?.alpha = 0f
        mainHandler.postDelayed({ handOverToAndroid() }, 600L)
    }

    private fun animateProgress(bar: ProgressBar, target: Int) {
        val clamped = target.coerceIn(0, 100)
        if (bar.isIndeterminate) {
            bar.isIndeterminate = false
            bar.progress = clamped
            bigPercentView?.text = "$clamped%"
            return
        }
        val start = bar.progress
        if (start == clamped) return
        if (!GlassMotion.animationsOn(bar)) {
            progressAnimator?.cancel()
            bar.progress = clamped
            bigPercentView?.text = "$clamped%"
            return
        }
        progressAnimator?.cancel()
        progressAnimator = ValueAnimator.ofInt(start, clamped).apply {
            duration = 260L
            interpolator = progressEase
            addUpdateListener {
                val v = it.animatedValue as Int
                bar.progress = v
                bigPercentView?.text = "$v%"
            }
            start()
        }
    }

    private fun updateStepBadges(activeStep: Int) {
        if (stepViews.isEmpty()) return
        val accent = ChatThemeColors.accent(activity)
        val success = ChatThemeColors.success(activity)
        val chipBg = ChatThemeColors.chipBg(activity)
        val border = ChatThemeColors.cardBorder(activity)
        val muted = ChatThemeColors.textMuted(activity)
        stepViews.forEachIndexed { index, view ->
            when {
                index < activeStep -> {
                    view.setTextColor(success)
                    view.typeface = JarvisFonts.semibold
                    view.background = ChatThemeColors.pillDrawable(
                        activity,
                        startColor = ColorUtils.setAlphaComponent(success, 26),
                        cornerRadiusDp = 12f,
                        strokeColor = ColorUtils.setAlphaComponent(success, 90),
                        strokeWidthDp = 0.8f
                    )
                }
                index == activeStep -> {
                    view.setTextColor(ChatThemeColors.onAccent(activity, accent))
                    view.typeface = JarvisFonts.semibold
                    view.background = ChatThemeColors.pillDrawable(
                        activity,
                        startColor = accent,
                        cornerRadiusDp = 12f
                    )
                }
                else -> {
                    view.setTextColor(muted)
                    view.typeface = JarvisFonts.medium
                    view.background = ChatThemeColors.pillDrawable(
                        activity,
                        startColor = chipBg,
                        cornerRadiusDp = 12f,
                        strokeColor = ColorUtils.setAlphaComponent(border, 90),
                        strokeWidthDp = 0.8f
                    )
                }
            }
        }
    }

    private fun roundedProgressDrawable(fill: Int, track: Int): LayerDrawable {
        val radius = activity.dp(4f)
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
        val clip = ClipDrawable(fg, Gravity.START, ClipDrawable.HORIZONTAL)
        return LayerDrawable(arrayOf(bg, clip)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    private fun showPermission() {
        phase = Phase.PERMISSION
        val d = ensureDialog()
        d.setDragActive(false)
        clearProgressUi()
        d.morphContent(
            eyebrow = activity.getString(R.string.ota_popup_eyebrow),
            title = activity.getString(R.string.ota_popup_permission_title),
            message = activity.getString(R.string.ota_popup_permission_message),
            body = null,
            destructive = false,
            negLabel = activity.getString(R.string.ota_popup_not_now),
            negAction = { phase = Phase.NONE },
            posLabel = activity.getString(R.string.ota_popup_permission_open),
            posAction = {
                awaitingPermission = true
                phase = Phase.NONE
                runCatching { activity.startActivity(OtaManager.installPermissionIntent(activity)) }
                true
            }
        )
    }

    private fun showFailure(state: OtaState.Failed) {
        phase = Phase.FAILURE
        val d = ensureDialog()
        d.setDragActive(false)
        d.hapticReject()
        clearProgressUi()
        d.morphContent(
            eyebrow = activity.getString(R.string.ota_popup_eyebrow),
            title = activity.getString(R.string.ota_popup_failed_title),
            message = state.message,
            body = null,
            destructive = true,
            negLabel = activity.getString(R.string.ota_popup_close),
            negAction = { phase = Phase.NONE },
            posLabel = if (state.canRetry) activity.getString(R.string.ota_popup_retry) else activity.getString(R.string.ota_popup_close),
            posAction = {
                if (state.canRetry) {
                    phase = Phase.PROGRESS
                    morphToProgress(d)
                    beginUpdate()
                    false
                } else {
                    phase = Phase.NONE
                    true
                }
            }
        )
    }

    private fun clearProgressUi() {
        progressAnimator?.cancel()
        progressAnimator = null
        shimmerAnimator?.cancel()
        shimmerAnimator = null
        statusView = null
        bigPercentView = null
        barView = null
        shimmerView = null
        detailView = null
        stepViews = emptyList()
    }

    private fun offerBody(release: OtaRelease, ready: Boolean, accent: Int): LinearLayout {
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val primary = ChatThemeColors.textPrimary(activity)
        val secondary = ChatThemeColors.textSecondary(activity)
        val muted = ChatThemeColors.textMuted(activity)

        val versionPill = TextView(activity).apply {
            text = activity.getString(R.string.ota_popup_arrow_meta, BuildConfig.VERSION_NAME, release.versionName)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = JarvisFonts.semibold
            setTextColor(accent)
            background = ChatThemeColors.pillDrawable(
                activity,
                startColor = ColorUtils.setAlphaComponent(accent, 24),
                cornerRadiusDp = 12f,
                strokeColor = ColorUtils.setAlphaComponent(accent, 78),
                strokeWidthDp = 0.8f
            )
            setPadding(activity.dp(12f).toInt(), activity.dp(6f).toInt(), activity.dp(12f).toInt(), activity.dp(6f).toInt())
        }
        body.addView(
            versionPill,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        body.addView(
            label(
                activity.getString(R.string.ota_popup_current, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE) +
                    "  ·  " +
                    activity.getString(R.string.ota_popup_new, release.versionName, release.versionCode),
                12f,
                muted
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dp(8f).toInt()
            }
        )

        val notes = OtaPromptPolicy.conciseNotes(release.releaseNotes)
        if (notes.isNotEmpty()) {
            val notesBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            notes.forEachIndexed { idx, line ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    setPadding(0, if (idx == 0) 0 else activity.dp(4f).toInt(), 0, 0)
                }
                val dot = View(activity).apply {
                    background = ChatThemeColors.circleDrawable(activity, accent)
                    layoutParams = LinearLayout.LayoutParams(activity.dp(5f).toInt(), activity.dp(5f).toInt()).apply {
                        topMargin = activity.dp(7f).toInt()
                        marginEnd = activity.dp(8f).toInt()
                    }
                }
                row.addView(dot)
                row.addView(
                    label(line, 13f, secondary).apply { setLineSpacing(activity.dp(2f), 1.05f) },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                )
                notesBox.addView(row)
            }
            body.addView(
                notesBox,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = activity.dp(12f).toInt()
                }
            )
        }

        val note = if (ready) activity.getString(R.string.ota_popup_ready_note)
        else activity.getString(R.string.ota_popup_size, OtaFormat.bytes(release.sizeBytes))
        body.addView(
            label(note, 12f, if (ready) primary else muted, bold = ready),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = activity.dp(12f).toInt()
            }
        )
        return body
    }

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean = false) = TextView(activity).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = if (bold) JarvisFonts.semibold else JarvisFonts.regular
    }

    private companion object {
        val promptedThisRun: MutableSet<Long> = java.util.Collections.synchronizedSet(HashSet())
    }
}
