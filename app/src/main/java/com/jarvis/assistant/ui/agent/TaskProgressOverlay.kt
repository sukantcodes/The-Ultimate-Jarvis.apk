package com.jarvis.assistant.ui.agent

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.MotionEvent
import android.view.Gravity
import android.view.WindowManager
import android.view.ViewConfiguration
import android.view.View
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.JarvisApp
import android.view.ViewGroup
import com.jarvis.assistant.automation.agent.AgentTaskSnapshot
import com.jarvis.assistant.automation.agent.TaskStepStatus
import com.jarvis.assistant.provider.ChatWorkMode
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.ChecklistPhase
import com.jarvis.assistant.ui.chat.GlassMotion
import com.jarvis.assistant.ui.chat.JarvisMascotView
import com.jarvis.assistant.ui.chat.ModeFlowStripView
import com.jarvis.assistant.ui.chat.ModeMotion
import com.jarvis.assistant.ui.chat.ModeMotionKind
import com.jarvis.assistant.ui.chat.StepSubStatus
import androidx.core.graphics.ColorUtils

/**
 * Small task HUD owned by the foreground conversation service.
 *
 * One calm hairline card that says what Jarvis is doing: the goal, the current step as the
 * headline action, the latest observation beneath, a thin progress line with the real percent,
 * and a short step list (completed steps ticked and faded, the live step highlighted, failures
 * in soft theme red). The mode defaults to Develop (agent work) and can be pinned with
 * [setMode]; every colour is read from the active theme.
 */
class TaskProgressOverlay(private val context: Context) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val assetLoader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
        .build()
    private val root = FrameLayout(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        clipChildren = false
        clipToPadding = false
    }
    private val pill = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(ColorUtils.setAlphaComponent(ChatThemeColors.sheetSurfaceColor(context), 248))
            setStroke(dp(1), ChatThemeColors.cardBorder(context))
        }
        elevation = dp(12).toFloat()
    }
    private val mascot = JarvisMascotView(context)
    private val liveChip = TextView(context).apply {
        text = "LIVE"
        textSize = 8.5f
        letterSpacing = 0.16f
        typeface = com.jarvis.assistant.util.JarvisFonts.semibold
        gravity = Gravity.CENTER
        setTextColor(ChatThemeColors.success(context))
        setPadding(dp(8), dp(3), dp(8), dp(3))
        background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(ColorUtils.setAlphaComponent(ChatThemeColors.success(context), 28))
            setStroke(dp(1), ColorUtils.setAlphaComponent(ChatThemeColors.success(context), 90))
        }
    }
    private val header = TextView(context).apply {
        text = "JARVIS"
        setTextColor(ChatThemeColors.textPrimary(context))
        letterSpacing = 0.24f
        textSize = 11f
        typeface = com.jarvis.assistant.util.JarvisFonts.semibold
        contentDescription = "Drag JARVIS task overlay anywhere on screen"
    }
    private val modeLabel = label(9f, true).apply {
        letterSpacing = 0.16f
        setTextColor(ChatThemeColors.accent(context))
    }
    /** The goal, in the user's words. */
    private val title = label(14f, true).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    /** What Jarvis is doing right now: the current step's title. */
    private val currentStepTitle = label(13f, true).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val statusWord = label(8.5f, true).apply {
        typeface = com.jarvis.assistant.util.JarvisFonts.mono
        letterSpacing = 0.1f
        gravity = Gravity.END
    }
    /** Latest observation / last action, quiet and secondary. */
    private val actionLine = label(11.5f, false).apply {
        setTextColor(ChatThemeColors.textSecondary(context))
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val flowStrip = ModeFlowStripView(context)
    private val progressText = label(10.5f, false).apply {
        typeface = com.jarvis.assistant.util.JarvisFonts.mono
        setTextColor(ChatThemeColors.textMuted(context))
    }
    private val stepList = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    private var lastStepTitle: String? = null
    private var lastListSignature = ""
    private var kind = ModeMotionKind.DEVELOP
    private val avatar = WebView(context).apply {
        setBackgroundColor(Color.TRANSPARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false
        }
        webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                assetLoader.shouldInterceptRequest(request.url)
        }
        visibility = View.VISIBLE
    }
    private val params = WindowManager.LayoutParams(
        minOf(dp(300), context.resources.displayMetrics.widthPixels - dp(16)),
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
        x = dp(8)
        y = dp(90)
    }
    private var attached = false
    private var avatarMode = true
    private var loadedAvatar = ""
    private var displayedTaskId: String? = null
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var currentEdge = ""
    private var dragging = false
    private var lastTapAt = 0L
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        pill.visibility = View.GONE
        avatar.visibility = View.VISIBLE
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(mascot, LinearLayout.LayoutParams(dp(38), dp(38)))
        headerRow.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(header, matchWrap())
            addView(modeLabel, matchWrap().apply { topMargin = dp(2) })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        headerRow.addView(liveChip)
        pill.addView(headerRow, matchWrap())
        pill.addView(title, matchWrap().apply { topMargin = dp(12) })
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actionRow.addView(currentStepTitle, LinearLayout.LayoutParams(0, -2, 1f))
        actionRow.addView(statusWord, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        pill.addView(actionRow, matchWrap().apply { topMargin = dp(8) })
        pill.addView(actionLine, matchWrap().apply { topMargin = dp(3) })
        pill.addView(flowStrip, LinearLayout.LayoutParams(-1, dp(3)).apply { topMargin = dp(12) })
        pill.addView(progressText, matchWrap().apply { topMargin = dp(6) })
        pill.addView(stepList, matchWrap().apply { topMargin = dp(10) })
        root.addView(pill, FrameLayout.LayoutParams(-1, -2))
        root.addView(avatar, FrameLayout.LayoutParams(dp(88), dp(88), Gravity.CENTER))
        pill.isClickable = true
        pill.setOnTouchListener { _, event -> handleOverlayTouch(event) }
        avatar.setOnTouchListener { _, event -> handleOverlayTouch(event) }
    }

    /** Parent wiring (optional): pin the overlay to a mode. Defaults to Develop. */
    fun setMode(newKind: ModeMotionKind) {
        kind = newKind
        flowStrip.setMode(newKind)
        modeLabel.text = newKind.label.uppercase()
        modeLabel.setTextColor(newKind.accent(context))
    }

    fun setMode(mode: ChatWorkMode) = setMode(ModeMotionKind.of(mode))
    fun setModeKey(key: String?) = setMode(ModeMotionKind.of(key))

    private fun subStatusOf(status: TaskStepStatus?): StepSubStatus = when (status) {
        TaskStepStatus.PENDING, TaskStepStatus.READY, null -> StepSubStatus.PENDING
        TaskStepStatus.RUNNING -> StepSubStatus.RUNNING
        TaskStepStatus.VERIFYING -> StepSubStatus.VERIFYING
        TaskStepStatus.WAITING_FOR_UI -> StepSubStatus.WAITING
        TaskStepStatus.RECOVERING -> StepSubStatus.RECOVERING
        TaskStepStatus.COMPLETED -> StepSubStatus.DONE
        TaskStepStatus.BLOCKED, TaskStepStatus.FAILED, TaskStepStatus.CANCELLED -> StepSubStatus.FAILED
    }

    fun update(snapshot: AgentTaskSnapshot?, showIdleAvatar: Boolean = false): Boolean {
        if (!Settings.canDrawOverlays(context)) {
            remove()
            return false
        }
        val preferences = JarvisApp.instance.preferences
        if (snapshot == null && !showIdleAvatar && preferences.taskOverlayMode != "always") {
            remove()
            displayedTaskId = null
            return true
        }
        if (!preferences.isTaskOverlayEnabled) {
            remove()
            return true
        }
        val selectedAvatar = preferences.taskOverlayAvatar
        if (selectedAvatar != loadedAvatar) {
            loadedAvatar = selectedAvatar
            avatar.loadUrl("https://appassets.androidplatform.net/assets/overlay-toys/$selectedAvatar.html")
        }
        val nextTaskId = snapshot?.taskId
        if (displayedTaskId != nextTaskId) {
            displayedTaskId = nextTaskId
            avatarMode = true
            lastStepTitle = null
            lastListSignature = ""
        }
        if (!attached) {
            try {
                if (preferences.taskOverlayFreePosition && preferences.taskOverlayX >= 0 && preferences.taskOverlayY >= 0) {
                    params.gravity = Gravity.TOP or Gravity.LEFT
                    params.x = preferences.taskOverlayX
                    params.y = preferences.taskOverlayY
                    clampPosition()
                    currentEdge = preferences.taskOverlayEdge
                }
                windowManager.addView(root, params)
                attached = true
            } catch (_: Exception) {
                attached = false
                return false
            }
        }
        if (currentEdge != preferences.taskOverlayEdge) applyEdge(preferences.taskOverlayEdge)
        if (snapshot == null) renderIdle() else render(snapshot)
        applyMode()
        return true
    }

    fun remove() {
        if (attached) {
            try { windowManager.removeView(root) } catch (_: Exception) {}
            attached = false
        }
    }

    private fun render(snapshot: AgentTaskSnapshot) {
        mascot.setExcited(true)
        liveChip.visibility = View.VISIBLE
        modeLabel.text = kind.label.uppercase()
        val accent = kind.accent(context)
        modeLabel.setTextColor(accent)
        title.text = snapshot.originalGoal.ifBlank { "Working on your task" }
        title.setTextColor(ChatThemeColors.textPrimary(context))

        val steps = snapshot.steps
        val activeIndex = steps.indexOfFirst { it.stepId == snapshot.currentStepId }
            .takeIf { it >= 0 }
            ?: steps.indexOfFirst {
                it.status in setOf(
                    TaskStepStatus.RUNNING, TaskStepStatus.VERIFYING,
                    TaskStepStatus.WAITING_FOR_UI, TaskStepStatus.RECOVERING
                )
            }.coerceAtLeast(0)
        val current = steps.getOrNull(activeIndex)
        val currentSub = subStatusOf(current?.status)
        val completed = steps.count { it.status == TaskStepStatus.COMPLETED }
        val percent = snapshot.progressPercentage.coerceIn(0, 100)
        val stateColor = ModeMotion.statusColor(context, currentSub, accent)
        val phase = when {
            steps.isNotEmpty() && completed == steps.size -> ChecklistPhase.DONE
            currentSub == StepSubStatus.FAILED -> ChecklistPhase.FAILED
            currentSub == StepSubStatus.WAITING -> ChecklistPhase.INTERRUPTED
            else -> ChecklistPhase.RUNNING
        }

        // Current action headline, cross-fading only when the step itself changes.
        val newTitle = current?.title ?: snapshot.currentStatus.ifBlank { "Finishing up" }
        if (lastStepTitle != newTitle) {
            val first = lastStepTitle == null
            lastStepTitle = newTitle
            currentStepTitle.text = newTitle
            if (!first && GlassMotion.animationsOn(pill)) {
                currentStepTitle.animate().cancel()
                currentStepTitle.alpha = 0.25f
                currentStepTitle.translationY = dp(3).toFloat()
                currentStepTitle.animate().alpha(1f).translationY(0f)
                    .setDuration(280L).setInterpolator(ModeMotion.emphasizedInterpolator()).start()
            }
        }
        currentStepTitle.setTextColor(
            if (currentSub == StepSubStatus.FAILED) ChatThemeColors.error(context)
            else ChatThemeColors.textPrimary(context)
        )
        statusWord.text = when {
            steps.isEmpty() -> currentSub.label
            else -> "${activeIndex + 1}/${steps.size} · ${currentSub.label}"
        }
        statusWord.setTextColor(stateColor)

        val observation = snapshot.currentObservation?.takeIf { it.isNotBlank() }
            ?: snapshot.lastAction?.takeIf { it.isNotBlank() }
        actionLine.text = when (current?.status) {
            TaskStepStatus.VERIFYING -> observation ?: "Verifying the result…"
            TaskStepStatus.WAITING_FOR_UI -> observation ?: "Waiting for the screen…"
            TaskStepStatus.RECOVERING -> observation ?: "Recovering and retrying…"
            TaskStepStatus.FAILED, TaskStepStatus.BLOCKED ->
                snapshot.failureReason?.takeIf { it.isNotBlank() } ?: observation ?: "Needs attention"
            TaskStepStatus.COMPLETED -> observation ?: "Done"
            TaskStepStatus.PENDING, TaskStepStatus.READY -> observation ?: "Queued…"
            else -> observation ?: "Working on this step…"
        }
        actionLine.visibility = if (actionLine.text.isNullOrBlank()) View.GONE else View.VISIBLE

        flowStrip.bind(
            kind,
            ModeMotion.phaseColor(context, phase, accent),
            phase == ChecklistPhase.RUNNING,
            percent
        )
        progressText.visibility = View.VISIBLE
        progressText.text = "$percent%  ·  $completed of ${steps.size} steps done"

        bindStepList(snapshot, activeIndex, accent)
        try { windowManager.updateViewLayout(root, params) } catch (_: Exception) {}
    }

    /** A short window of real steps around the live one; rebuilt only when it actually changes. */
    private fun bindStepList(snapshot: AgentTaskSnapshot, activeIndex: Int, accent: Int) {
        val steps = snapshot.steps
        if (steps.isEmpty()) {
            stepList.visibility = View.GONE
            lastListSignature = ""
            return
        }
        stepList.visibility = View.VISIBLE
        val windowStart = (activeIndex - 2).coerceIn(0, maxOf(0, steps.size - 5))
        val shown = steps.drop(windowStart).take(5)
        val signature = shown.joinToString("|") { "${it.stepId}:${it.status}:${it.title}" } + "@$windowStart"
        if (signature == lastListSignature) return
        lastListSignature = signature
        stepList.removeAllViews()
        shown.forEachIndexed { offset, step ->
            val sub = subStatusOf(step.status)
            val color = ModeMotion.statusColor(context, sub, accent)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
                alpha = if (sub == StepSubStatus.DONE) 0.72f else 1f
            }
            row.addView(TextView(context).apply {
                text = when (sub) {
                    StepSubStatus.DONE -> "✓"
                    StepSubStatus.FAILED -> "✕"
                    StepSubStatus.RUNNING -> "●"
                    StepSubStatus.VERIFYING -> "◐"
                    StepSubStatus.WAITING -> "❚❚"
                    StepSubStatus.RECOVERING -> "↻"
                    StepSubStatus.PENDING -> "○"
                }
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(color)
            }, LinearLayout.LayoutParams(dp(20), -2))
            row.addView(TextView(context).apply {
                text = step.title
                textSize = 12f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                typeface = if (sub.isLive) {
                    com.jarvis.assistant.util.JarvisFonts.semibold
                } else {
                    com.jarvis.assistant.util.JarvisFonts.regular
                }
                setTextColor(
                    when {
                        sub.isLive -> ChatThemeColors.textPrimary(context)
                        sub == StepSubStatus.FAILED -> ChatThemeColors.error(context)
                        sub == StepSubStatus.DONE -> ChatThemeColors.textMuted(context)
                        else -> ChatThemeColors.textSecondary(context)
                    }
                )
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
            stepList.addView(row, matchWrap())
            if (sub.isLive && GlassMotion.animationsOn(pill)) {
                row.alpha = 0f
                row.animate().alpha(1f).setDuration(300L)
                    .setInterpolator(ModeMotion.emphasizedInterpolator()).start()
            }
        }
    }

    private fun renderIdle() {
        mascot.setExcited(false)
        liveChip.visibility = View.GONE
        stepList.visibility = View.GONE
        progressText.visibility = View.GONE
        lastStepTitle = null
        lastListSignature = ""
        modeLabel.text = kind.label.uppercase()
        val accent = kind.accent(context)
        modeLabel.setTextColor(accent)
        title.text = "Ready when you are"
        title.setTextColor(ChatThemeColors.textPrimary(context))
        currentStepTitle.text = "Waiting for your command"
        currentStepTitle.setTextColor(ChatThemeColors.textPrimary(context))
        statusWord.text = StepSubStatus.WAITING.label
        statusWord.setTextColor(ModeMotion.statusColor(context, StepSubStatus.WAITING, accent))
        actionLine.text = "Give JARVIS a task and watch each step here. Double-tap to switch view · drag to move."
        actionLine.visibility = View.VISIBLE
        flowStrip.bind(kind, accent, isRunning = false, reportedPercent = null)
        try { windowManager.updateViewLayout(root, params) } catch (_: Exception) {}
    }

    private fun handleOverlayTouch(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                val location = IntArray(2)
                root.getLocationOnScreen(location)
                startX = location[0]
                startY = location[1]
                dragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (dragging || kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop) {
                    dragging = true
                    params.gravity = Gravity.TOP or Gravity.LEFT
                    params.x = startX + dx.toInt()
                    params.y = startY + dy.toInt()
                    clampPosition()
                    try { windowManager.updateViewLayout(root, params) } catch (_: Exception) {}
                    return true
                }
                return false
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    dragging = false
                    clampPosition()
                    val preferences = JarvisApp.instance.preferences
                    preferences.taskOverlayFreePosition = true
                    preferences.taskOverlayX = params.x
                    preferences.taskOverlayY = params.y
                    return true
                }
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastTapAt <= 360L) {
                    lastTapAt = 0L
                    toggleAvatarMode()
                    return true
                }
                lastTapAt = now
                return false
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                return false
            }
        }
        return false
    }

    private fun applyEdge(edge: String) {
        currentEdge = edge
        when (edge) {
            "left" -> { params.gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL; params.x = dp(8); params.y = 0 }
            "top" -> { params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; params.x = 0; params.y = dp(90) }
            "bottom" -> { params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; params.x = 0; params.y = dp(90) }
            else -> { params.gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL; params.x = dp(8); params.y = 0 }
        }
        try { if (attached) windowManager.updateViewLayout(root, params) } catch (_: Exception) {}
    }

    private fun toggleAvatarMode() {
        avatarMode = !avatarMode
        applyMode()
    }

    private fun applyMode() {
        pill.visibility = if (avatarMode) View.GONE else View.VISIBLE
        avatar.visibility = if (avatarMode) View.VISIBLE else View.GONE
        params.width = if (avatarMode) dp(88) else minOf(dp(300), context.resources.displayMetrics.widthPixels - dp(16))
        params.height = if (avatarMode) dp(88) else WindowManager.LayoutParams.WRAP_CONTENT
        if (JarvisApp.instance.preferences.taskOverlayFreePosition) clampPosition()
        try { windowManager.updateViewLayout(root, params) } catch (_: Exception) {}
    }

    private fun clampPosition() {
        val metrics = context.resources.displayMetrics
        val overlayWidth = root.width.takeIf { it > 0 } ?: params.width.takeIf { it > 0 } ?: dp(88)
        val overlayHeight = root.height.takeIf { it > 0 } ?: params.height.takeIf { it > 0 } ?: dp(88)
        params.gravity = Gravity.TOP or Gravity.LEFT
        params.x = params.x.coerceIn(0, (metrics.widthPixels - overlayWidth).coerceAtLeast(0))
        params.y = params.y.coerceIn(dp(24), (metrics.heightPixels - overlayHeight).coerceAtLeast(dp(24)))
    }

    private fun label(size: Float, bold: Boolean) = TextView(context).apply {
        setTextColor(ChatThemeColors.textPrimary(context))
        textSize = size
        if (bold) typeface = com.jarvis.assistant.util.JarvisFonts.bold
    }

    private fun matchWrap() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()
}
