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
import android.widget.ProgressBar
import android.widget.TextView
import com.jarvis.assistant.JarvisApp
import android.view.ViewGroup
import com.jarvis.assistant.automation.agent.AgentTaskSnapshot
import com.jarvis.assistant.automation.agent.TaskStepStatus
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.JarvisMascotView
import androidx.core.graphics.ColorUtils

/** Small task HUD owned by the foreground conversation service. */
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
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ColorUtils.setAlphaComponent(ChatThemeColors.sheetSurfaceColor(context), 245),
                ColorUtils.blendARGB(
                    ChatThemeColors.sheetSurfaceColor(context),
                    ChatThemeColors.accent(context), 0.10f
                )
            )
        ).apply {
            cornerRadius = dp(26).toFloat()
            setStroke(dp(1), ChatThemeColors.cardBorder(context))
        }
        elevation = dp(16).toFloat()
    }
    private val mascot = JarvisMascotView(context)
    private val liveChip = TextView(context).apply {
        text = "● LIVE"
        textSize = 9f
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        setTextColor(ChatThemeColors.success(context))
        setPadding(dp(8), dp(3), dp(8), dp(3))
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(ColorUtils.setAlphaComponent(ChatThemeColors.success(context), 36))
            setStroke(dp(1), ColorUtils.setAlphaComponent(ChatThemeColors.success(context), 120))
        }
    }
    private val actionLine = label(10f, false).apply {
        setTextColor(ChatThemeColors.textMuted(context))
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val segments = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private val stepCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ColorUtils.blendARGB(ChatThemeColors.sheetSurfaceColor(context), ChatThemeColors.accent(context), 0.12f),
                ColorUtils.blendARGB(ChatThemeColors.sheetSurfaceColor(context), ChatThemeColors.secondary(context), 0.12f)
            )
        ).apply {
            cornerRadius = dp(18).toFloat()
            setStroke(dp(1), ChatThemeColors.cardBorder(context))
        }
        elevation = dp(4).toFloat()
    }
    private val stepLabel = label(9f, true).apply {
        setTextColor(ChatThemeColors.accent(context))
        letterSpacing = 0.12f
    }
    private val currentStepTitle = label(14f, true).apply {
        setTextColor(ChatThemeColors.textPrimary(context))
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val stepStatus = label(10f, false).apply {
        setTextColor(ChatThemeColors.secondary(context))
    }
    private val nextLine = label(10f, false).apply {
        setTextColor(ChatThemeColors.textMuted(context))
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private var lastStepTitle: String? = null
    private var stepAnimGeneration = 0
    private val header = TextView(context).apply {
        text = "JARVIS"
        setTextColor(ChatThemeColors.textPrimary(context))
        letterSpacing = 0.28f
        textSize = 12f
        typeface = com.jarvis.assistant.util.JarvisFonts.bold
        setPadding(0, 0, 0, dp(5))
        contentDescription = "Drag JARVIS task overlay anywhere on screen"
    }
    private val title = label(11f, true).apply { maxLines = 1 }
    private val progressText = label(11f, true).apply {
        setTextColor(ChatThemeColors.textMuted(context))
        textSize = 9f
        setPadding(0, dp(2), 0, 0)
    }
    private val stepRows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = android.content.res.ColorStateList.valueOf(ChatThemeColors.accent(context))
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(ColorUtils.setAlphaComponent(ChatThemeColors.textMuted(context), 55))
    }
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
        minOf(dp(236), context.resources.displayMetrics.widthPixels - dp(16)),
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
        headerRow.addView(mascot, LinearLayout.LayoutParams(dp(46), dp(46)))
        headerRow.addView(header, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        headerRow.addView(liveChip)
        pill.addView(headerRow, matchWrap())
        pill.addView(title, matchWrap().apply { topMargin = dp(8) })
        pill.addView(actionLine, matchWrap().apply { topMargin = dp(2) })
        pill.addView(segments, matchWrap().apply { topMargin = dp(10) })
        stepCard.addView(stepLabel, matchWrap())
        stepCard.addView(currentStepTitle, matchWrap().apply { topMargin = dp(3) })
        stepCard.addView(stepStatus, matchWrap().apply { topMargin = dp(2) })
        pill.addView(stepCard, matchWrap().apply { topMargin = dp(10) })
        pill.addView(nextLine, matchWrap().apply { topMargin = dp(8) })
        pill.addView(stepRows, matchWrap())
        pill.addView(progress, LinearLayout.LayoutParams(-1, dp(3)).apply { topMargin = dp(4); bottomMargin = dp(1) })
        pill.addView(progressText, matchWrap())
        root.addView(pill, FrameLayout.LayoutParams(-1, -2))
        root.addView(avatar, FrameLayout.LayoutParams(dp(88), dp(88), Gravity.CENTER))
        pill.isClickable = true
        pill.setOnTouchListener { _, event -> handleOverlayTouch(event) }
        avatar.setOnTouchListener { _, event -> handleOverlayTouch(event) }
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
        stepRows.visibility = View.GONE
        progress.visibility = View.GONE
        progressText.visibility = View.GONE
        title.text = snapshot.originalGoal.ifBlank { "Working on your task" }
        title.setTextColor(ChatThemeColors.textPrimary(context))
        title.textSize = 13f
        title.maxLines = 2
        actionLine.text = snapshot.currentObservation?.takeIf { it.isNotBlank() }
            ?: snapshot.lastAction?.takeIf { it.isNotBlank() }
            ?: "Working on it…"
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
        // Segmented progress: one glowing segment per step (max 8 shown).
        segments.removeAllViews()
        // Window of at most 8 segments that always includes the active step.
        val windowStart = (activeIndex - 3).coerceIn(0, maxOf(0, steps.size - 8))
        val shown = steps.drop(windowStart).take(8)
        shown.forEachIndexed { offset, step ->
            val index = windowStart + offset
            val segment = View(context)
            val colors = when {
                step.status == TaskStepStatus.COMPLETED ->
                    intArrayOf(ChatThemeColors.accent(context), ChatThemeColors.secondary(context))
                step.status == TaskStepStatus.FAILED || step.status == TaskStepStatus.BLOCKED ->
                    intArrayOf(ChatThemeColors.error(context), ChatThemeColors.error(context))
                index == activeIndex ->
                    intArrayOf(ChatThemeColors.secondary(context), ChatThemeColors.error(context))
                else -> intArrayOf(
                    ColorUtils.setAlphaComponent(ChatThemeColors.textMuted(context), 70),
                    ColorUtils.setAlphaComponent(ChatThemeColors.textMuted(context), 70)
                )
            }
            segment.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply {
                cornerRadius = dp(3).toFloat()
            }
            if (index == activeIndex && step.status != TaskStepStatus.COMPLETED) {
                segment.animate().alpha(0.45f).setDuration(650).withEndAction {
                    if (segment.isAttachedToWindow) {
                        segment.animate().alpha(1f).setDuration(650).start()
                    }
                }.start()
            }
            segments.addView(segment, LinearLayout.LayoutParams(0, dp(5), 1f).apply {
                if (index > 0) leftMargin = dp(5)
            })
        }
        segments.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
        // Current-step card, sliding in whenever the step changes.
        val newTitle = current?.title ?: snapshot.currentStatus.ifBlank { "Finishing up" }
        stepLabel.text = if (steps.isEmpty()) {
            "WORKING · ${snapshot.progressPercentage.coerceIn(0, 100)}%"
        } else {
            "STEP ${activeIndex + 1} OF ${steps.size} · ${snapshot.progressPercentage.coerceIn(0, 100)}%"
        }
        stepStatus.text = when (current?.status) {
            TaskStepStatus.VERIFYING -> "Verifying the result…"
            TaskStepStatus.WAITING_FOR_UI -> "Waiting for the screen…"
            TaskStepStatus.RECOVERING -> "Recovering and retrying…"
            TaskStepStatus.FAILED, TaskStepStatus.BLOCKED ->
                snapshot.failureReason?.takeIf { it.isNotBlank() } ?: "Needs attention"
            TaskStepStatus.COMPLETED -> "Done"
            else -> "Working on this step…"
        }
        if (lastStepTitle == newTitle) {
            stepCard.alpha = 1f
            stepCard.translationX = 0f
            currentStepTitle.text = newTitle
        } else {
            lastStepTitle = newTitle
            val generation = ++stepAnimGeneration
            stepCard.animate().cancel()
            stepCard.animate().alpha(0f).translationX(-dp(18).toFloat()).setDuration(160)
                .withEndAction {
                    if (generation != stepAnimGeneration) return@withEndAction
                    currentStepTitle.text = newTitle
                    stepCard.translationX = dp(22).toFloat()
                    stepCard.animate().alpha(1f).translationX(0f).setDuration(300)
                        .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
                }.start()
        }
        val next = steps.getOrNull(activeIndex + 1)
        val completed = steps.count { it.status == TaskStepStatus.COMPLETED }
        nextLine.text = when {
            next != null -> "Next: ${next.title}"
            steps.isNotEmpty() -> "$completed of ${steps.size} steps done"
            else -> ""
        }
        nextLine.visibility = if (nextLine.text.isNullOrBlank()) View.GONE else View.VISIBLE
        try { windowManager.updateViewLayout(root, params) } catch (_: Exception) {}
    }

    private fun renderIdle() {
        mascot.setExcited(false)
        liveChip.visibility = View.GONE
        stepRows.visibility = View.GONE
        progress.visibility = View.GONE
        progressText.visibility = View.GONE
        segments.visibility = View.GONE
        lastStepTitle = null
        title.text = "Ready when you are"
        title.setTextColor(ChatThemeColors.textPrimary(context))
        title.textSize = 13f
        actionLine.text = "Give JARVIS a task and watch each step here."
        stepLabel.text = "IDLE"
        currentStepTitle.text = "Waiting for your command"
        stepStatus.text = "Double-tap to switch view · drag to move"
        nextLine.visibility = View.GONE
        stepCard.alpha = 1f
        stepCard.translationX = 0f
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
