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
import com.jarvis.assistant.ui.chat.JarvisMascotView
import com.jarvis.assistant.ui.chat.ModeFlowStripView
import com.jarvis.assistant.ui.chat.ModeMotion
import com.jarvis.assistant.ui.chat.ModeMotionKind
import androidx.core.graphics.ColorUtils

/**
 * Small task HUD owned by the foreground conversation service.
 *
 * One calm hairline card: the goal, a thin progress line and the real
 * percent. No step titles or step rows here either — written steps live
 * only under the top pet in chat (PetStepsView). The mode defaults to
 * Develop (agent work) and can be pinned with [setMode]; every colour is
 * read from the active theme.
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
    private val flowStrip = ModeFlowStripView(context)
    private val progressText = label(10.5f, false).apply {
        typeface = com.jarvis.assistant.util.JarvisFonts.mono
        setTextColor(ChatThemeColors.textMuted(context))
    }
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
        // Circle-only pet, transparent outside the disc.
        headerRow.addView(mascot, LinearLayout.LayoutParams(dp(48), dp(48)))
        headerRow.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(header, matchWrap())
            addView(modeLabel, matchWrap().apply { topMargin = dp(2) })
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
        headerRow.addView(liveChip)
        pill.addView(headerRow, matchWrap())
        pill.addView(title, matchWrap().apply { topMargin = dp(12) })
        pill.addView(flowStrip, LinearLayout.LayoutParams(-1, dp(3)).apply { topMargin = dp(12) })
        pill.addView(progressText, matchWrap().apply { topMargin = dp(6) })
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
        // Pet animation follows the mode + what the agent is doing now.
        val currentTitle = snapshot.steps.firstOrNull { it.stepId == snapshot.currentStepId }?.title
        mascot.setTask(JarvisMascotView.taskFor(kind.key, currentTitle))
        liveChip.visibility = View.VISIBLE
        modeLabel.text = kind.label.uppercase()
        val accent = kind.accent(context)
        modeLabel.setTextColor(accent)
        title.text = snapshot.originalGoal.ifBlank { "Working on your task" }
        title.setTextColor(ChatThemeColors.textPrimary(context))

        val steps = snapshot.steps
        val completed = steps.count { it.status == TaskStepStatus.COMPLETED }
        val percent = snapshot.progressPercentage.coerceIn(0, 100)
        val currentStatus = steps.firstOrNull { it.stepId == snapshot.currentStepId }?.status
        val phase = when {
            steps.isNotEmpty() && completed == steps.size -> ChecklistPhase.DONE
            currentStatus in setOf(
                TaskStepStatus.BLOCKED, TaskStepStatus.FAILED, TaskStepStatus.CANCELLED
            ) -> ChecklistPhase.FAILED
            currentStatus == TaskStepStatus.WAITING_FOR_UI -> ChecklistPhase.INTERRUPTED
            else -> ChecklistPhase.RUNNING
        }
        flowStrip.bind(
            kind,
            ModeMotion.phaseColor(context, phase, accent),
            phase == ChecklistPhase.RUNNING,
            percent
        )
        progressText.visibility = View.VISIBLE
        progressText.text = "$percent%"
        try { windowManager.updateViewLayout(root, params) } catch (_: Exception) {}
    }

    private fun renderIdle() {
        mascot.setTask(JarvisMascotView.PetTask.IDLE)
        liveChip.visibility = View.GONE
        progressText.visibility = View.GONE
        modeLabel.text = kind.label.uppercase()
        val accent = kind.accent(context)
        modeLabel.setTextColor(accent)
        title.text = "Ready when you are"
        title.setTextColor(ChatThemeColors.textPrimary(context))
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
