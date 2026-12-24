package com.jarvis.assistant.agents.ui

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.R
import com.jarvis.assistant.agents.model.AgentConnectionState
import com.jarvis.assistant.agents.model.AgentPermissionRequest
import com.jarvis.assistant.agents.model.AgentRuntimeMode
import com.jarvis.assistant.agents.opencode.AgentsSetupPhase
import com.jarvis.assistant.agents.opencode.AgentsSetupState
import com.jarvis.assistant.agents.opencode.OpenCodeAgentBackend
import com.jarvis.assistant.agents.opencode.OpenCodePreferences
import com.jarvis.assistant.ui.browser.ChromiumBrowserActivity
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.updates.WorkSpaceLauncher
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Simplified, premium liquid-glass JARVIS Agents Mode screen powered by the exact same
 * OpenCode infrastructure as JARVIS WorkSpace.
 *
 * First-time flow:  Install -> Installation Progress -> Installation Verified -> Start -> Select Model -> Chat
 * Returning flow:   Open Agents Mode -> Start -> Select Model -> Chat
 *
 * Secondary/power-user tools (Direct Server, Termux Local, Custom Providers, MCP, Diagnostics)
 * stay tucked neatly behind the overflow menu so the primary surface stays calm and focused.
 * 100% theme-synchronized via [ThemeManager] and [ChatThemeColors] (zero static hex colors).
 */
class AgentsActivity : AppCompatActivity() {

    private lateinit var backend: OpenCodeAgentBackend
    private val adapter = AgentMessageAdapter()

    private lateinit var rootFrame: LinearLayout
    private lateinit var headerBar: LinearLayout
    private lateinit var btnBack: ImageButton
    private lateinit var titleChip: LinearLayout
    private lateinit var statusDot: View
    private lateinit var titleText: TextView
    private lateinit var subtitleText: TextView
    private lateinit var btnBrowser: ImageButton
    private lateinit var btnSessions: ImageButton
    private lateinit var btnNew: ImageButton
    private lateinit var btnMore: ImageButton

    // Calm liquid-glass setup stage (shown while not READY)
    private lateinit var setupStage: ScrollView
    private lateinit var setupCard: LinearLayout
    private lateinit var setupIconFrame: FrameLayout
    private lateinit var setupIcon: ImageView
    private lateinit var setupBadge: TextView
    private lateinit var setupTitle: TextView
    private lateinit var setupMessage: TextView
    private lateinit var setupProgress: ProgressBar
    private lateinit var setupProgressLabel: TextView
    private lateinit var setupPrimaryBtn: TextView
    private lateinit var setupSecondaryBtn: TextView

    // Active chat stage (shown once READY)
    private lateinit var chatStage: LinearLayout
    private lateinit var usagePill: TextView
    private lateinit var permissionBanner: LinearLayout
    private lateinit var noticeBar: TextView
    private lateinit var messageFrame: FrameLayout
    private lateinit var recycler: RecyclerView
    private lateinit var chatEmptyView: LinearLayout

    // Floating liquid-glass composer
    private lateinit var composerCard: LinearLayout
    private lateinit var modelChip: LinearLayout
    private lateinit var modelChipLabel: TextView
    private lateinit var roleChip: TextView
    private lateinit var permChip: TextView
    private lateinit var etInput: EditText
    private lateinit var btnSendStop: ImageButton

    private var lastRenderedMsgCount = 0
    private var stickToBottom = true
    private var lastShownReady: Boolean? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        backend = OpenCodeAgentBackend.getInstance(applicationContext)
        setContentView(buildUi())
        applyTheme()
        backend.ensureConnectedOnce()
        observeState()
    }

    private fun buildUi(): View {
        rootFrame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        ViewCompat.setOnApplyWindowInsetsListener(rootFrame) { v, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = maxOf(sys.bottom, ime.bottom)
            v.setPadding(0, sys.top, 0, bottom)
            insets
        }

        // ---- Clean Minimal Header ----
        headerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(6))
        }
        btnBack = iconBtn(R.drawable.ic_kyraa_back, "Back to Chatbox") { finish() }
        headerBar.addView(btnBack, LinearLayout.LayoutParams(dp(44), dp(44)))

        titleChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                ViewSprings.pop(it, 0.96f, 1f)
                if (backend.setupState.value.phase == AgentsSetupPhase.READY) {
                    AgentsSheets.showModelProviderSheet(this@AgentsActivity, this@AgentsActivity, backend)
                } else {
                    backend.connect()
                }
            }
        }
        statusDot = View(this)
        titleChip.addView(statusDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) })
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleText = TextView(this).apply {
            text = "OpenCode"
            textSize = 14.5f
            typeface = JarvisFonts.bold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        subtitleText = TextView(this).apply {
            text = "Checking…"
            textSize = 11f
            typeface = JarvisFonts.medium
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(titleText)
        titleCol.addView(subtitleText)
        titleChip.addView(titleCol)
        headerBar.addView(titleChip, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(6)
            marginEnd = dp(6)
        })

        btnBrowser = iconBtn(R.drawable.ic_dyn_globe, "Open In-App Browser") {
            ChromiumBrowserActivity.launch(this)
        }
        btnSessions = iconBtn(R.drawable.ic_dyn_grid, "Sessions") {
            AgentsSheets.showSessionsSheet(this, backend)
        }
        btnNew = iconBtn(R.drawable.ic_sparkle, "New Chat") {
            backend.startNewChat()
            Toast.makeText(this, "Started new session", Toast.LENGTH_SHORT).show()
        }
        btnMore = iconBtn(R.drawable.ic_menu, "More options") { anchor ->
            showOverflowMenu(anchor)
        }
        headerBar.addView(btnBrowser, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(4) })
        headerBar.addView(btnSessions, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(4) })
        headerBar.addView(btnNew, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(4) })
        headerBar.addView(btnMore, LinearLayout.LayoutParams(dp(44), dp(44)))
        rootFrame.addView(headerBar)

        // ---- Setup Stage (Install / Progress / Verified / Start / Retry) ----
        setupStage = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val setupCenter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(24), dp(20), dp(28))
        }
        setupCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
        }
        setupIconFrame = FrameLayout(this)
        setupIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_dyn_terminal)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        setupIconFrame.addView(setupIcon, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
        setupCard.addView(setupIconFrame, LinearLayout.LayoutParams(dp(64), dp(64)).apply {
            bottomMargin = dp(16)
        })

        setupBadge = TextView(this).apply {
            text = "CHECKING"
            textSize = 10.5f
            typeface = JarvisFonts.monoBold
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(5), dp(12), dp(5))
        }
        setupCard.addView(setupBadge, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(14) })

        setupTitle = TextView(this).apply {
            text = "Connecting to OpenCode"
            textSize = 21f
            typeface = JarvisFonts.bold
            gravity = Gravity.CENTER
        }
        setupCard.addView(setupTitle, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        setupMessage = TextView(this).apply {
            text = "Checking JARVIS WorkSpace runtime…"
            textSize = 13.5f
            typeface = JarvisFonts.regular
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1.08f)
        }
        setupCard.addView(setupMessage, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })

        setupProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        setupCard.addView(setupProgress, LinearLayout.LayoutParams(-1, dp(6)).apply { bottomMargin = dp(8) })

        setupProgressLabel = TextView(this).apply {
            textSize = 11.5f
            typeface = JarvisFonts.mono
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        setupCard.addView(setupProgressLabel, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        setupPrimaryBtn = TextView(this).apply {
            text = "Install"
            textSize = 14.5f
            typeface = JarvisFonts.bold
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setOnClickListener {
                ViewSprings.pop(it, 0.96f, 1f)
                handleSetupPrimaryAction()
            }
        }
        setupCard.addView(setupPrimaryBtn, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(10) })

        setupSecondaryBtn = TextView(this).apply {
            text = "Refresh status"
            textSize = 13f
            typeface = JarvisFonts.semibold
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener {
                ViewSprings.pop(it, 0.96f, 1f)
                handleSetupSecondaryAction()
            }
        }
        setupCard.addView(setupSecondaryBtn, LinearLayout.LayoutParams(-2, dp(44)))

        setupCenter.addView(setupCard, LinearLayout.LayoutParams(-1, -2))
        setupStage.addView(setupCenter)

        // ---- Chat Stage (Shown once OpenCode is READY) ----
        chatStage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        usagePill = TextView(this).apply {
            textSize = 11f
            typeface = JarvisFonts.monoBold
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        chatStage.addView(usagePill, LinearLayout.LayoutParams(-2, -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(2)
            bottomMargin = dp(4)
        })

        permissionBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        chatStage.addView(permissionBanner, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(12), 0, dp(12), dp(6))
        })

        noticeBar = TextView(this).apply {
            textSize = 11.5f
            typeface = JarvisFonts.mono
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        chatStage.addView(noticeBar)

        messageFrame = FrameLayout(this)
        recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@AgentsActivity).apply { stackFromEnd = true }
            adapter = this@AgentsActivity.adapter
            itemAnimator = null
            clipToPadding = false
            setPadding(0, dp(6), 0, dp(12))
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) stickToBottom = false
                    else if (newState == RecyclerView.SCROLL_STATE_IDLE) stickToBottom = !rv.canScrollVertically(1)
                }
            })
        }
        chatEmptyView = buildChatEmptyView()
        messageFrame.addView(recycler, FrameLayout.LayoutParams(-1, -1))
        messageFrame.addView(chatEmptyView, FrameLayout.LayoutParams(-1, -1))
        chatStage.addView(messageFrame, LinearLayout.LayoutParams(-1, 0, 1f))

        // ---- Floating Liquid-Glass Composer ----
        composerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val railScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val rail = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        modelChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                AgentsSheets.showModelProviderSheet(this@AgentsActivity, this@AgentsActivity, backend)
            }
        }
        modelChipLabel = TextView(this).apply {
            text = "Select model  ▾"
            textSize = 12f
            typeface = JarvisFonts.monoBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(220)
        }
        modelChip.addView(modelChipLabel)
        rail.addView(modelChip, LinearLayout.LayoutParams(-2, dp(44)).apply { marginEnd = dp(6) })

        roleChip = TextView(this).apply {
            text = "build ▾"
            textSize = 11.5f
            typeface = JarvisFonts.monoBold
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                val roles = backend.agentRoles.value
                val curIdx = roles.indexOfFirst { it.id == backend.activeRole.value }.coerceAtLeast(0)
                val next = roles.getOrNull((curIdx + 1) % roles.size.coerceAtLeast(1)) ?: return@setOnClickListener
                backend.selectRole(next.id)
            }
        }
        rail.addView(roleChip, LinearLayout.LayoutParams(-2, dp(44)).apply { marginEnd = dp(6) })

        permChip = TextView(this).apply {
            text = "Ask ▾"
            textSize = 11.5f
            typeface = JarvisFonts.monoBold
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                val modes = listOf(OpenCodePreferences.MODE_ASK, OpenCodePreferences.MODE_AUTO, OpenCodePreferences.MODE_DEFAULT)
                val idx = modes.indexOf(backend.prefs.permissionMode.value).coerceAtLeast(0)
                backend.updatePermissionMode(modes[(idx + 1) % modes.size])
                syncComposerChips()
            }
        }
        rail.addView(permChip, LinearLayout.LayoutParams(-2, dp(44)))
        railScroll.addView(rail)
        composerCard.addView(railScroll)

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        etInput = EditText(this).apply {
            hint = "Ask OpenCode to code, debug, or build…"
            textSize = 14.5f
            typeface = JarvisFonts.regular
            background = null
            maxLines = 5
            minHeight = dp(46)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(8), dp(10), dp(8), dp(10))
        }
        btnSendStop = ImageButton(this).apply {
            setImageResource(R.drawable.ic_chat_send)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            contentDescription = "Send message"
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                ViewSprings.pop(it, 0.90f, 1f)
                if (backend.isStreaming.value) {
                    backend.stopStreaming()
                } else {
                    val text = etInput.text?.toString().orEmpty()
                    if (text.isNotBlank()) {
                        if (backend.selectedModelId.value.isBlank()) {
                            Toast.makeText(this@AgentsActivity, "Select a model first", Toast.LENGTH_SHORT).show()
                            AgentsSheets.showModelProviderSheet(this@AgentsActivity, this@AgentsActivity, backend)
                            return@setOnClickListener
                        }
                        stickToBottom = true
                        backend.sendMessage(text)
                        etInput.setText("")
                    }
                }
            }
        }
        inputRow.addView(etInput, LinearLayout.LayoutParams(0, -2, 1f))
        inputRow.addView(btnSendStop, LinearLayout.LayoutParams(dp(48), dp(48)))
        composerCard.addView(inputRow)
        chatStage.addView(composerCard, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(10), dp(4), dp(10), dp(10))
        })

        // Hold both stages cleanly
        val bodyContainer = FrameLayout(this)
        bodyContainer.addView(setupStage, FrameLayout.LayoutParams(-1, -1))
        bodyContainer.addView(chatStage, FrameLayout.LayoutParams(-1, -1))
        rootFrame.addView(bodyContainer, LinearLayout.LayoutParams(-1, 0, 1f))

        return rootFrame
    }

    private fun buildChatEmptyView(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(28), dp(24), dp(28), dp(24))
        addView(TextView(this@AgentsActivity).apply {
            text = "Ready to Build"
            textSize = 20f
            typeface = JarvisFonts.bold
            gravity = Gravity.CENTER
            tag = "empty_title"
        })
        addView(TextView(this@AgentsActivity).apply {
            text = "Select a model below and start coding, debugging, or managing projects with OpenCode."
            textSize = 13.5f
            typeface = JarvisFonts.regular
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1.08f)
            setPadding(0, dp(8), 0, dp(16))
            tag = "empty_body"
        })
        addView(TextView(this@AgentsActivity).apply {
            text = "Select Model"
            textSize = 13.5f
            typeface = JarvisFonts.bold
            gravity = Gravity.CENTER
            minimumHeight = dp(46)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            tag = "empty_cta"
            setOnClickListener {
                ViewSprings.pop(it, 0.96f, 1f)
                AgentsSheets.showModelProviderSheet(this@AgentsActivity, this@AgentsActivity, backend)
            }
        })
    }

    private fun handleSetupPrimaryAction() {
        val state = backend.setupState.value
        when (state.phase) {
            AgentsSetupPhase.WORKSPACE_MISSING -> WorkSpaceLauncher.openWorkSpaceUpdates(this)
            AgentsSetupPhase.BRIDGE_STOPPED, AgentsSetupPhase.OPENCODE_DISABLED -> {
                val err = WorkSpaceLauncher.launchInstalled(this)
                if (err != null) {
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                }
            }
            AgentsSetupPhase.NOT_INSTALLED -> {
                if (backend.prefs.runtimeMode.value == AgentRuntimeMode.BRIDGE_HTTP) {
                    backend.startBridgeInstall()
                } else {
                    AgentsSheets.showRuntimeAndSetupSheet(this, this, backend)
                }
            }
            AgentsSetupPhase.INSTALL_VERIFIED -> backend.startRuntime()
            AgentsSetupPhase.ERROR -> backend.connect()
            AgentsSetupPhase.READY -> Unit
            AgentsSetupPhase.CHECKING, AgentsSetupPhase.INSTALLING, AgentsSetupPhase.STARTING -> Unit
        }
    }

    private fun handleSetupSecondaryAction() {
        val state = backend.setupState.value
        when (state.phase) {
            AgentsSetupPhase.WORKSPACE_MISSING,
            AgentsSetupPhase.BRIDGE_STOPPED,
            AgentsSetupPhase.OPENCODE_DISABLED,
            AgentsSetupPhase.NOT_INSTALLED,
            AgentsSetupPhase.INSTALL_VERIFIED -> backend.connect()
            AgentsSetupPhase.ERROR -> {
                val err = WorkSpaceLauncher.launchInstalled(this)
                if (err != null) Toast.makeText(this, err, Toast.LENGTH_LONG).show()
            }
            else -> backend.connect()
        }
    }

    private fun showOverflowMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, "In-App Browser")
            menu.add(0, 2, 1, "Models & Providers")
            menu.add(0, 3, 2, "Sessions")
            if (backend.setupState.value.phase == AgentsSetupPhase.READY) {
                menu.add(0, 4, 3, "Restart Server")
                menu.add(0, 5, 4, "Stop Server")
            }
            menu.add(0, 6, 5, "Advanced Options")
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> ChromiumBrowserActivity.launch(this@AgentsActivity)
                    2 -> AgentsSheets.showModelProviderSheet(this@AgentsActivity, this@AgentsActivity, backend)
                    3 -> AgentsSheets.showSessionsSheet(this@AgentsActivity, backend)
                    4 -> backend.restartRuntime()
                    5 -> backend.stopRuntime()
                    6 -> AgentsSheets.showRuntimeAndSetupSheet(this@AgentsActivity, this@AgentsActivity, backend)
                }
                true
            }
            show()
        }
    }

    private fun iconBtn(resId: Int, desc: String, onClick: (View) -> Unit): ImageButton = ImageButton(this).apply {
        setImageResource(resId)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(11), dp(11), dp(11), dp(11))
        contentDescription = desc
        setOnClickListener {
            ViewSprings.pop(it, 0.92f, 1f)
            onClick(it)
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { ThemeManager.themeChanges.collect { applyTheme() } }
                launch { backend.setupState.collect { renderSetupState(it) } }
                launch { backend.connectionState.collect { syncHeaderStatus() } }
                launch { backend.currentConversation.collect { syncHeaderStatus() } }
                launch { backend.selectedModelId.collect { syncComposerChips() } }
                launch { backend.selectedVariant.collect { syncComposerChips() } }
                launch { backend.models.collect { syncComposerChips() } }
                launch { backend.activeRole.collect { syncComposerChips() } }
                launch {
                    backend.usageSnapshot.collect { snap ->
                        if (snap == null) {
                            usagePill.visibility = View.GONE
                        } else {
                            usagePill.visibility = View.VISIBLE
                            usagePill.text = "Usage · ${snap.compactLabel()}"
                        }
                    }
                }
                launch {
                    backend.isStreaming.collect { streaming ->
                        val bgCol = if (streaming) ChatThemeColors.error(this@AgentsActivity) else ChatThemeColors.accent(this@AgentsActivity)
                        btnSendStop.setImageResource(if (streaming) R.drawable.ic_chat_stop else R.drawable.ic_chat_send)
                        btnSendStop.contentDescription = if (streaming) "Stop generation" else "Send message"
                        btnSendStop.background = ChatThemeColors.circleDrawable(this@AgentsActivity, bgCol, Color.TRANSPARENT, 0f)
                        btnSendStop.setColorFilter(ChatThemeColors.onColor(bgCol))
                    }
                }
                launch {
                    backend.notice.collect { msg ->
                        if (msg.isNullOrBlank()) {
                            noticeBar.visibility = View.GONE
                        } else {
                            noticeBar.visibility = View.VISIBLE
                            noticeBar.text = msg
                        }
                    }
                }
                launch { backend.pendingPermissions.collect { renderPermissions(it) } }
                launch {
                    backend.messages.collect { list ->
                        chatEmptyView.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
                        recycler.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
                        adapter.submitList(list) {
                            if (list.isNotEmpty() && (stickToBottom || list.size > lastRenderedMsgCount)) {
                                recycler.scrollToPosition(list.size - 1)
                            }
                            lastRenderedMsgCount = list.size
                        }
                    }
                }
            }
        }
    }

    private fun renderSetupState(state: AgentsSetupState) {
        val isReady = state.phase == AgentsSetupPhase.READY
        if (lastShownReady != isReady) {
            lastShownReady = isReady
            val incoming = if (isReady) chatStage else setupStage
            val outgoing = if (isReady) setupStage else chatStage
            outgoing.animate().cancel()
            incoming.animate().cancel()
            incoming.alpha = 0f
            incoming.visibility = View.VISIBLE
            incoming.animate().alpha(1f).setDuration(220L).start()
            outgoing.animate().alpha(0f).setDuration(160L).withEndAction {
                outgoing.visibility = View.GONE
            }.start()
        }

        val accent = ChatThemeColors.accent(this)
        val success = ChatThemeColors.success(this)
        val warn = ChatThemeColors.warning(this)
        val err = ChatThemeColors.error(this)

        val (badgeText, badgeCol, primaryLabel, primaryEnabled, showProg, secondaryLabel) = when (state.phase) {
            AgentsSetupPhase.CHECKING -> SetupUiTuple("CHECKING", accent, "Checking…", false, true, "")
            AgentsSetupPhase.WORKSPACE_MISSING -> SetupUiTuple("SETUP", warn, "Install WorkSpace", true, false, "Refresh status")
            AgentsSetupPhase.BRIDGE_STOPPED -> SetupUiTuple("SLEEPING", warn, "Open WorkSpace", true, false, "Refresh status")
            AgentsSetupPhase.OPENCODE_DISABLED -> SetupUiTuple("OFF", warn, "Open WorkSpace", true, false, "Refresh status")
            AgentsSetupPhase.NOT_INSTALLED -> SetupUiTuple("NOT INSTALLED", accent, "Install", true, false, "Refresh status")
            AgentsSetupPhase.INSTALLING -> SetupUiTuple("INSTALLING", accent, "Installing…", false, true, "")
            AgentsSetupPhase.INSTALL_VERIFIED -> SetupUiTuple("VERIFIED", success, "Start", true, false, "Refresh status")
            AgentsSetupPhase.STARTING -> SetupUiTuple("STARTING", accent, "Starting…", false, true, "")
            AgentsSetupPhase.READY -> SetupUiTuple("CONNECTED", success, "Connected", false, false, "")
            AgentsSetupPhase.ERROR -> SetupUiTuple("RETRY", err, "Retry", true, false, "Open WorkSpace")
        }

        setupBadge.text = badgeText
        setupBadge.background = ChatThemeColors.cardDrawable(this, ColorUtils.setAlphaComponent(badgeCol, 34), badgeCol, 16f, 1f)
        setupBadge.setTextColor(badgeCol)

        setupIconFrame.background = ChatThemeColors.circleDrawable(this, ColorUtils.setAlphaComponent(badgeCol, 28), ColorUtils.setAlphaComponent(badgeCol, 90), 1.2f)
        setupIcon.setColorFilter(badgeCol)

        setupTitle.text = state.title
        setupMessage.text = state.message

        setupProgress.visibility = if (showProg) View.VISIBLE else View.GONE
        setupProgress.indeterminateTintList = ColorStateList.valueOf(badgeCol)
        if (state.progressLabel.isNotBlank() && showProg) {
            setupProgressLabel.visibility = View.VISIBLE
            setupProgressLabel.text = state.progressLabel
        } else {
            setupProgressLabel.visibility = View.GONE
        }

        setupPrimaryBtn.text = primaryLabel
        setupPrimaryBtn.isEnabled = primaryEnabled
        setupPrimaryBtn.alpha = if (primaryEnabled) 1f else 0.65f
        val fillCol = if (primaryEnabled) accent else ChatThemeColors.sheetSubtleFillColor(this)
        val inkCol = if (primaryEnabled) ChatThemeColors.onColor(accent) else ChatThemeColors.textSecondary(this)
        setupPrimaryBtn.background = ChatThemeColors.pillDrawable(this, fillCol, if (primaryEnabled) fillCol else ChatThemeColors.cardBorder(this), 24f)
        setupPrimaryBtn.setTextColor(inkCol)

        if (secondaryLabel.isNotBlank()) {
            setupSecondaryBtn.visibility = View.VISIBLE
            setupSecondaryBtn.text = secondaryLabel
        } else {
            setupSecondaryBtn.visibility = View.GONE
        }

        syncHeaderStatus()
    }

    private data class SetupUiTuple(
        val badgeText: String,
        val badgeColor: Int,
        val primaryLabel: String,
        val primaryEnabled: Boolean,
        val showProgress: Boolean,
        val secondaryLabel: String
    )

    private fun syncHeaderStatus() {
        val st = backend.connectionState.value
        val setup = backend.setupState.value
        val conv = backend.currentConversation.value
        val dotCol = when {
            setup.phase == AgentsSetupPhase.READY -> ChatThemeColors.success(this)
            setup.phase == AgentsSetupPhase.CHECKING ||
                setup.phase == AgentsSetupPhase.INSTALLING ||
                setup.phase == AgentsSetupPhase.STARTING -> ChatThemeColors.warning(this)
            setup.phase == AgentsSetupPhase.INSTALL_VERIFIED -> ChatThemeColors.success(this)
            else -> ChatThemeColors.error(this)
        }
        statusDot.background = ChatThemeColors.circleDrawable(this, dotCol, Color.TRANSPARENT, 0f)
        titleText.text = conv?.title?.takeIf {
            it.isNotBlank() && it != "New OpenCode session" && setup.phase == AgentsSetupPhase.READY
        } ?: "OpenCode"
        subtitleText.text = when (setup.phase) {
            AgentsSetupPhase.READY -> {
                val m = backend.selectedModelId.value.substringAfter('/')
                if (m.isNotBlank()) "Connected · $m" else "Connected · Select model"
            }
            AgentsSetupPhase.INSTALLING -> "Installing…"
            AgentsSetupPhase.INSTALL_VERIFIED -> "Installed · Tap Start"
            AgentsSetupPhase.STARTING -> "Starting…"
            else -> st.label
        }
    }

    private fun syncComposerChips() {
        val mid = backend.selectedModelId.value
        val model = backend.models.value.firstOrNull { it.id == mid }
        val variant = backend.selectedVariant.value
        modelChipLabel.text = buildString {
            if (model != null) {
                append(model.displayName)
                if (!variant.isNullOrBlank()) append(" · ").append(variant)
            } else if (mid.isNotBlank()) {
                append(mid.substringAfter('/'))
                if (!variant.isNullOrBlank()) append(" · ").append(variant)
            } else {
                append("Select model")
            }
            append("  ▾")
        }
        roleChip.text = "${backend.activeRole.value} ▾"
        permChip.text = when (backend.prefs.permissionMode.value) {
            OpenCodePreferences.MODE_AUTO -> "Auto ▾"
            OpenCodePreferences.MODE_DEFAULT -> "Default ▾"
            else -> "Ask ▾"
        }
        val emptyCta = chatEmptyView.findViewWithTag<TextView>("empty_cta")
        if (emptyCta != null) {
            emptyCta.visibility = if (mid.isBlank()) View.VISIBLE else View.GONE
        }
        syncHeaderStatus()
    }

    private fun renderPermissions(list: List<AgentPermissionRequest>) {
        permissionBanner.removeAllViews()
        if (list.isEmpty()) {
            permissionBanner.visibility = View.GONE
            return
        }
        permissionBanner.visibility = View.VISIBLE
        val warn = ChatThemeColors.warning(this)
        permissionBanner.background = ChatThemeColors.cardDrawable(
            this,
            ColorUtils.setAlphaComponent(warn, 26),
            warn,
            16f,
            1.2f
        )
        val req = list.first()
        permissionBanner.addView(TextView(this).apply {
            text = "Permission required: ${req.action}" +
                (req.resources.firstOrNull()?.let { "\n$it" } ?: "")
            textSize = 12.5f
            setTextColor(ChatThemeColors.textPrimary(this@AgentsActivity))
            typeface = JarvisFonts.medium
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        fun btn(label: String, reply: String, fill: Int) = TextView(this).apply {
            text = label
            textSize = 12f
            setTextColor(ChatThemeColors.onColor(fill))
            typeface = JarvisFonts.bold
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            background = ChatThemeColors.pillDrawable(this@AgentsActivity, fill, fill, 18f)
            setOnClickListener { backend.replyPermission(req.id, reply) }
        }
        row.addView(btn("Allow once", "once", ChatThemeColors.success(this)), LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        row.addView(btn("Always", "always", ChatThemeColors.accent(this)), LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(6) })
        row.addView(btn("Deny", "reject", ChatThemeColors.error(this)), LinearLayout.LayoutParams(0, dp(44), 1f))
        permissionBanner.addView(row)
    }

    private fun applyTheme() {
        val bg = ChatThemeColors.opaqueThemeBase(this)
        val card = ChatThemeColors.sheetCardFillColor(this)
        val subtle = ChatThemeColors.sheetSubtleFillColor(this)
        val border = ChatThemeColors.cardBorder(this)
        val txtP = ChatThemeColors.textPrimary(this)
        val txtS = ChatThemeColors.textSecondary(this)
        val accent = ChatThemeColors.accent(this)

        rootFrame.setBackgroundColor(bg)
        headerBar.setBackgroundColor(Color.TRANSPARENT)

        for (ib in listOf(btnBack, btnBrowser, btnSessions, btnNew, btnMore)) {
            ib.background = ChatThemeColors.circleDrawable(this, card, border, 1f)
            ib.setColorFilter(txtP)
        }
        titleChip.background = ChatThemeColors.cardDrawable(this, card, border, 20f, 1f)
        titleText.setTextColor(txtP)
        subtitleText.setTextColor(txtS)

        setupCard.background = ChatThemeColors.cardDrawable(this, card, border, 26f, 1f)
        setupTitle.setTextColor(txtP)
        setupMessage.setTextColor(txtS)
        setupProgressLabel.setTextColor(txtS)
        setupSecondaryBtn.setTextColor(accent)

        usagePill.background = ChatThemeColors.cardDrawable(this, subtle, border, 14f, 1f)
        usagePill.setTextColor(txtS)
        noticeBar.setTextColor(accent)

        composerCard.background = ChatThemeColors.cardDrawable(this, card, border, 24f, 1f)
        modelChip.background = ChatThemeColors.pillDrawable(this, subtle, subtle, 20f, accent, 1.2f)
        modelChipLabel.setTextColor(accent)
        roleChip.background = ChatThemeColors.pillDrawable(this, subtle, subtle, 20f, border, 1f)
        roleChip.setTextColor(txtP)
        permChip.background = ChatThemeColors.pillDrawable(this, subtle, subtle, 20f, border, 1f)
        permChip.setTextColor(txtS)

        etInput.setTextColor(txtP)
        etInput.setHintTextColor(ChatThemeColors.textMuted(this))
        val sendCol = if (backend.isStreaming.value) ChatThemeColors.error(this) else accent
        btnSendStop.background = ChatThemeColors.circleDrawable(this, sendCol, Color.TRANSPARENT, 0f)
        btnSendStop.setColorFilter(ChatThemeColors.onColor(sendCol))

        chatEmptyView.findViewWithTag<TextView>("empty_title")?.setTextColor(txtP)
        chatEmptyView.findViewWithTag<TextView>("empty_body")?.setTextColor(txtS)
        chatEmptyView.findViewWithTag<TextView>("empty_cta")?.let {
            it.background = ChatThemeColors.pillDrawable(this, accent, accent, 22f)
            it.setTextColor(ChatThemeColors.onColor(accent))
        }

        renderSetupState(backend.setupState.value)
        syncComposerChips()
    }

    override fun onResume() {
        super.onResume()
        backend.onAppForegrounded()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    companion object {
        fun open(context: Context) {
            context.startActivity(Intent(context, AgentsActivity::class.java))
        }
    }
}
