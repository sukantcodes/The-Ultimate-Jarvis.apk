package com.jarvis.assistant.agents.ui

import android.content.Context
import android.content.Intent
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
import com.jarvis.assistant.agents.model.AgentMessage
import com.jarvis.assistant.agents.model.AgentPermissionRequest
import com.jarvis.assistant.agents.opencode.OpenCodeAgentBackend
import com.jarvis.assistant.agents.opencode.OpenCodePreferences
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Independent native JARVIS Agents Mode screen (OpenCode v2 first-class integration).
 *
 * Completely isolated from Main Chat:
 * - Separate backend ([OpenCodeAgentBackend]), preferences ([OpenCodePreferences]), and persistence.
 * - Inline Model & Provider selector directly inside the composer rail (never buried in Settings).
 * - Full streaming SSE replies, live tool cards, permission approval prompts, session management,
 *   custom OpenAI/Anthropic provider CRUD, MCP controls, and explicit install/update/uninstall flows.
 * - 100% theme-synchronized via [ChatThemeColors] and [ThemeManager] (zero static hex colors).
 */
class AgentsActivity : AppCompatActivity() {

    private lateinit var backend: OpenCodeAgentBackend
    private val adapter = AgentMessageAdapter()

    private lateinit var rootFrame: LinearLayout
    private lateinit var headerBar: LinearLayout
    private lateinit var btnBack: ImageButton
    private lateinit var agentChip: LinearLayout
    private lateinit var agentDot: View
    private lateinit var agentTitle: TextView
    private lateinit var agentSub: TextView
    private lateinit var btnSessions: ImageButton
    private lateinit var btnSetup: ImageButton
    private lateinit var btnNew: ImageButton

    private lateinit var statusBanner: LinearLayout
    private lateinit var statusBannerText: TextView
    private lateinit var statusBannerCta: TextView

    private lateinit var permissionBanner: LinearLayout
    private lateinit var noticeBar: TextView

    private lateinit var messageStage: FrameLayout
    private lateinit var recycler: RecyclerView
    private lateinit var emptyState: LinearLayout

    private lateinit var composerCard: LinearLayout
    private lateinit var modelChip: LinearLayout
    private lateinit var modelChipLabel: TextView
    private lateinit var roleChip: TextView
    private lateinit var permChip: TextView
    private lateinit var etInput: EditText
    private lateinit var btnSendStop: ImageButton

    private var lastRenderedMsgCount = 0
    private var stickToBottom = true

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

        // ---- Header ----
        headerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        btnBack = iconBtn(R.drawable.ic_kyraa_back, "Back to Main Chat") { finish() }
        headerBar.addView(btnBack, LinearLayout.LayoutParams(dp(44), dp(44)))

        agentChip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                AgentsSheets.showAgentPicker(this@AgentsActivity) {
                    // OpenCode is currently the sole operational agent.
                    applyTheme()
                }
            }
        }
        agentDot = View(this)
        agentChip.addView(agentDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) })
        val chipTextCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        agentTitle = TextView(this).apply {
            text = "OpenCode  ▾"
            textSize = 14f
            typeface = JarvisFonts.bold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        agentSub = TextView(this).apply {
            text = "Disconnected"
            textSize = 10.5f
            typeface = JarvisFonts.mono
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        chipTextCol.addView(agentTitle)
        chipTextCol.addView(agentSub)
        agentChip.addView(chipTextCol)
        headerBar.addView(agentChip, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(6)
            marginEnd = dp(6)
        })

        btnSessions = iconBtn(R.drawable.ic_dyn_grid, "OpenCode sessions") {
            AgentsSheets.showSessionsSheet(this, backend)
        }
        btnSetup = iconBtn(R.drawable.ic_work_terminal, "Runtime setup, install & MCP") {
            AgentsSheets.showRuntimeAndSetupSheet(this, this, backend)
        }
        btnNew = iconBtn(R.drawable.ic_sparkle, "New OpenCode session") {
            backend.startNewChat()
            Toast.makeText(this, "Started new OpenCode session", Toast.LENGTH_SHORT).show()
        }
        headerBar.addView(btnSessions, LinearLayout.LayoutParams(dp(44), dp(44)))
        headerBar.addView(btnSetup, LinearLayout.LayoutParams(dp(44), dp(44)))
        headerBar.addView(btnNew, LinearLayout.LayoutParams(dp(44), dp(44)))
        rootFrame.addView(headerBar)

        // ---- Runtime / Setup Banner ----
        statusBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(12), dp(10))
            visibility = View.GONE
        }
        statusBannerText = TextView(this).apply {
            textSize = 12f
            typeface = JarvisFonts.medium
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }
        statusBannerCta = TextView(this).apply {
            text = "Setup"
            textSize = 11.5f
            typeface = JarvisFonts.bold
            gravity = Gravity.CENTER
            minimumHeight = dp(38)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                AgentsSheets.showRuntimeAndSetupSheet(this@AgentsActivity, this@AgentsActivity, backend)
            }
        }
        statusBanner.addView(statusBannerText, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
        statusBanner.addView(statusBannerCta)
        rootFrame.addView(statusBanner, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(12), dp(2), dp(12), dp(6))
        })

        // ---- Permission Approval Banner ----
        permissionBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        rootFrame.addView(permissionBanner, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(12), 0, dp(12), dp(6))
        })

        // ---- Streaming / Retry / Compacting Notice ----
        noticeBar = TextView(this).apply {
            textSize = 11.5f
            typeface = JarvisFonts.mono
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        rootFrame.addView(noticeBar)

        // ---- Message Canvas ----
        messageStage = FrameLayout(this)
        recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@AgentsActivity).apply { stackFromEnd = true }
            adapter = this@AgentsActivity.adapter
            itemAnimator = null // Zero layout jump while streaming deltas
            clipToPadding = false
            setPadding(0, dp(8), 0, dp(12))
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) stickToBottom = false
                    else if (newState == RecyclerView.SCROLL_STATE_IDLE) stickToBottom = !rv.canScrollVertically(1)
                }
            })
        }
        emptyState = buildEmptyState()
        messageStage.addView(recycler, FrameLayout.LayoutParams(-1, -1))
        messageStage.addView(emptyState, FrameLayout.LayoutParams(-1, -1))
        rootFrame.addView(messageStage, LinearLayout.LayoutParams(-1, 0, 1f))

        // ---- Composer Dock (with inline Model & Provider selector!) ----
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
            minimumHeight = dp(38)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                AgentsSheets.showModelProviderSheet(this@AgentsActivity, this@AgentsActivity, backend)
            }
        }
        modelChipLabel = TextView(this).apply {
            text = "Select model ▾"
            textSize = 11.5f
            typeface = JarvisFonts.monoBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(210)
        }
        modelChip.addView(modelChipLabel)
        rail.addView(modelChip, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(6) })

        roleChip = TextView(this).apply {
            text = "build ▾"
            textSize = 11f
            typeface = JarvisFonts.monoBold
            gravity = Gravity.CENTER
            minimumHeight = dp(38)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                val roles = backend.agentRoles.value
                val curIdx = roles.indexOfFirst { it.id == backend.activeRole.value }.coerceAtLeast(0)
                val next = roles.getOrNull((curIdx + 1) % roles.size.coerceAtLeast(1)) ?: return@setOnClickListener
                backend.selectRole(next.id)
            }
        }
        rail.addView(roleChip, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(6) })

        permChip = TextView(this).apply {
            text = "Ask ▾"
            textSize = 11f
            typeface = JarvisFonts.monoBold
            gravity = Gravity.CENTER
            minimumHeight = dp(38)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                val modes = listOf(OpenCodePreferences.MODE_ASK, OpenCodePreferences.MODE_AUTO, OpenCodePreferences.MODE_DEFAULT)
                val idx = modes.indexOf(backend.prefs.permissionMode.value).coerceAtLeast(0)
                backend.updatePermissionMode(modes[(idx + 1) % modes.size])
                syncComposerChips()
            }
        }
        rail.addView(permChip, LinearLayout.LayoutParams(-2, dp(38)))
        railScroll.addView(rail)
        composerCard.addView(railScroll)

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        etInput = EditText(this).apply {
            hint = "Message OpenCode agent…"
            textSize = 14.5f
            typeface = JarvisFonts.regular
            background = null
            maxLines = 5
            minHeight = dp(44)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(6), dp(10), dp(8), dp(10))
        }
        btnSendStop = ImageButton(this).apply {
            setImageResource(R.drawable.ic_chat_send)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(12), dp(12), dp(12), dp(12))
            contentDescription = "Send message"
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (backend.isStreaming.value) {
                    backend.stopStreaming()
                } else {
                    val text = etInput.text?.toString().orEmpty()
                    if (text.isNotBlank()) {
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

        rootFrame.addView(composerCard, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(10), dp(4), dp(10), dp(10))
        })

        return rootFrame
    }

    private fun buildEmptyState(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(28), dp(24), dp(28), dp(24))
        addView(TextView(this@AgentsActivity).apply {
            text = "OpenCode Agent"
            textSize = 20f
            typeface = JarvisFonts.bold
            gravity = Gravity.CENTER
            tag = "title"
        })
        addView(TextView(this@AgentsActivity).apply {
            text = "Independent coding agent workspace with separate history, dynamic provider & model discovery, real SSE streaming, and tool approvals.\n\nTap Setup above to connect via Workspace Bridge, Direct OpenCode Server, or Termux Local Runtime."
            textSize = 13f
            typeface = JarvisFonts.regular
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1.05f)
            setPadding(0, dp(10), 0, dp(16))
            tag = "body"
        })
        addView(TextView(this@AgentsActivity).apply {
            text = "Configure Runtime"
            textSize = 13f
            typeface = JarvisFonts.semibold
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            tag = "cta"
            setOnClickListener {
                AgentsSheets.showRuntimeAndSetupSheet(this@AgentsActivity, this@AgentsActivity, backend)
            }
        })
    }

    private fun iconBtn(resId: Int, desc: String, onClick: () -> Unit): ImageButton = ImageButton(this).apply {
        setImageResource(resId)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(11), dp(11), dp(11), dp(11))
        contentDescription = desc
        setOnClickListener { onClick() }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { ThemeManager.themeChanges.collect { applyTheme() } }
                launch { backend.connectionState.collect { syncStatusUi() } }
                launch { backend.error.collect { syncStatusUi() } }
                launch { backend.runtimeStatus.collect { syncStatusUi() } }
                launch { backend.cliJob.collect { syncStatusUi() } }
                launch { backend.selectedModelId.collect { syncComposerChips() } }
                launch { backend.selectedVariant.collect { syncComposerChips() } }
                launch { backend.models.collect { syncComposerChips() } }
                launch { backend.activeRole.collect { syncComposerChips() } }
                launch { backend.currentConversation.collect { syncStatusUi() } }
                launch {
                    backend.isStreaming.collect { streaming ->
                        val accent = ChatThemeColors.accent(this@AgentsActivity)
                        btnSendStop.setImageResource(if (streaming) R.drawable.ic_chat_stop else R.drawable.ic_chat_send)
                        btnSendStop.contentDescription = if (streaming) "Stop generation" else "Send message"
                        val bgCol = if (streaming) ChatThemeColors.error(this@AgentsActivity) else accent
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
                launch {
                    backend.pendingPermissions.collect { renderPermissions(it) }
                }
                launch {
                    backend.messages.collect { list ->
                        emptyState.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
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

    private fun syncStatusUi() {
        val st = backend.connectionState.value
        val conv = backend.currentConversation.value
        val err = backend.error.value
        val job = backend.cliJob.value
        val dotCol = when (st) {
            AgentConnectionState.CONNECTED -> ChatThemeColors.success(this)
            AgentConnectionState.CHECKING, AgentConnectionState.STARTING, AgentConnectionState.INSTALLING -> ChatThemeColors.warning(this)
            else -> ChatThemeColors.error(this)
        }
        agentDot.background = ChatThemeColors.circleDrawable(this, dotCol, Color.TRANSPARENT, 0f)
        agentTitle.text = (conv?.title?.takeIf { it.isNotBlank() && it != "New OpenCode session" } ?: "OpenCode") + "  ▾"
        agentSub.text = "${st.label} · ${backend.prefs.runtimeMode.value.label}"

        val showBanner = st.isBlocking || (job?.running == true)
        statusBanner.visibility = if (showBanner) View.VISIBLE else View.GONE
        if (showBanner) {
            statusBannerText.text = when {
                job?.running == true -> "${job.kind.replaceFirstChar { it.uppercase() }} in progress… Tap Setup to inspect log."
                !err.isNullOrBlank() -> err
                else -> "OpenCode is ${st.label.lowercase()}. Configure a runtime to start."
            }
            statusBannerCta.text = if (job?.running == true) "Log" else "Setup"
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
                if (model.supportsImages) append(" · ◈")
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
            14f,
            1.2f
        )
        val req = list.first()
        permissionBanner.addView(TextView(this).apply {
            text = "Permission required: ${req.action}" +
                (req.resources.firstOrNull()?.let { "\n$it" } ?: "")
            textSize = 12f
            setTextColor(ChatThemeColors.textPrimary(this@AgentsActivity))
            typeface = JarvisFonts.medium
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        fun btn(label: String, reply: String, fill: Int) = TextView(this).apply {
            text = label
            textSize = 11.5f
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

        for (ib in listOf(btnBack, btnSessions, btnSetup, btnNew)) {
            ib.background = ChatThemeColors.circleDrawable(this, card, border, 1f)
            ib.setColorFilter(txtP)
        }
        agentChip.background = ChatThemeColors.cardDrawable(this, card, border, 18f, 1f)
        agentTitle.setTextColor(txtP)
        agentSub.setTextColor(txtS)

        statusBanner.background = ChatThemeColors.cardDrawable(this, subtle, border, 14f, 1f)
        statusBannerText.setTextColor(txtP)
        statusBannerCta.background = ChatThemeColors.pillDrawable(this, accent, accent, 18f)
        statusBannerCta.setTextColor(ChatThemeColors.onColor(accent))

        noticeBar.setTextColor(accent)
        composerCard.background = ChatThemeColors.cardDrawable(this, card, border, 22f, 1f)
        modelChip.background = ChatThemeColors.pillDrawable(this, subtle, subtle, 18f, accent, 1f)
        modelChipLabel.setTextColor(accent)
        roleChip.background = ChatThemeColors.pillDrawable(this, subtle, subtle, 18f, border, 1f)
        roleChip.setTextColor(txtP)
        permChip.background = ChatThemeColors.pillDrawable(this, subtle, subtle, 18f, border, 1f)
        permChip.setTextColor(txtS)

        etInput.setTextColor(txtP)
        etInput.setHintTextColor(ChatThemeColors.textMuted(this))
        val sendCol = if (backend.isStreaming.value) ChatThemeColors.error(this) else accent
        btnSendStop.background = ChatThemeColors.circleDrawable(this, sendCol, Color.TRANSPARENT, 0f)
        btnSendStop.setColorFilter(ChatThemeColors.onColor(sendCol))

        (emptyState.findViewWithTag<TextView>("title"))?.setTextColor(txtP)
        (emptyState.findViewWithTag<TextView>("body"))?.setTextColor(txtS)
        (emptyState.findViewWithTag<TextView>("cta"))?.let {
            it.background = ChatThemeColors.pillDrawable(this, accent, accent, 18f)
            it.setTextColor(ChatThemeColors.onColor(accent))
        }
        syncStatusUi()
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
