package com.jarvis.assistant.ui.connectors

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.jarvis.assistant.comm.client.JcieApiClient
import com.jarvis.assistant.comm.compat.DeviceCompatibilityProfile
import com.jarvis.assistant.tools.mcp.McpConfigStore
import com.jarvis.assistant.tools.mcp.McpRuntime
import com.jarvis.assistant.tools.mcp.McpServerConfig
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.util.JarvisFonts
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Guided connection, QR pairing, MCP tool wiring, policy management, and revocation sheet
 * for the primary open-source `lharries/whatsapp-mcp` backend (MIT License).
 *
 * Security & polish guarantees:
 * - Zero static hex colors (purely dynamic `ChatThemeColors` attributes; QR matrix uses theme contrast).
 * - Zero `SwitchCompat` rollback loops (`suppressToggle` guard).
 * - Cancels in-flight coroutines on dismiss and guards against destroyed Activity state.
 * - QR payloads are rendered directly in memory and never stored in SharedPreferences or logs.
 * - Validation failures keep dialogs open and preserve user input.
 */
object WhatsAppMcpSheet {

    private const val MCP_SERVER_KEY = "whatsapp_mcp"

    fun show(
        activity: AppCompatActivity,
        initialSnapshot: JcieApiClient.StatusSnapshot?,
        onStatusChanged: () -> Unit
    ) {
        val dialog = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(activity, 18)
            setPadding(p, p, p, dp(activity, 28))
        }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(root)
        }
        ChatThemeColors.applyBottomSheetSurface(dialog, scroll)

        val jobs = mutableListOf<Job>()
        var currentSnapshot = initialSnapshot
        var currentQr: JcieApiClient.PairingInfo? = null
        var busy = false

        fun alive(): Boolean = !activity.isFinishing && !activity.isDestroyed && dialog.isShowing

        fun track(block: suspend () -> Unit) {
            lateinit var job: Job
            job = activity.lifecycleScope.launch {
                try {
                    block()
                } finally {
                    jobs.remove(job)
                }
            }
            jobs.add(job)
        }

        lateinit var renderContent: () -> Unit

        fun refreshLive(fetchQr: Boolean = false) {
            track {
                val res = JcieApiClient.fetchStatus()
                if (!alive()) return@track
                when (res) {
                    is JcieApiClient.Result.Ok -> {
                        currentSnapshot = res.data
                        onStatusChanged()
                    }
                    is JcieApiClient.Result.Error -> {
                        if (currentSnapshot == null) {
                            toast(activity, res.message)
                        }
                    }
                }
                if (fetchQr && currentSnapshot?.whatsAppConnector() != null) {
                    val qrRes = JcieApiClient.pairingQr()
                    if (alive() && qrRes is JcieApiClient.Result.Ok) {
                        currentQr = qrRes.data
                    }
                }
                if (alive()) renderContent()
            }
        }

        dialog.setOnDismissListener {
            jobs.forEach { it.cancel() }
            jobs.clear()
        }

        renderContent = {
            if (alive()) {
                root.removeAllViews()
                val snap = currentSnapshot
                val conn = snap?.whatsAppConnector()
                val rawStatus = conn?.status ?: "disconnected"
                val connected = rawStatus == "connected"
                val paused = snap?.automationPaused ?: true

                val accent = ChatThemeColors.accent(activity)
                val primary = ChatThemeColors.textPrimary(activity)
                val muted = ChatThemeColors.textMuted(activity)
                val border = ChatThemeColors.cardBorder(activity)
                val okColor = ChatThemeColors.success(activity)
                val warnColor = ChatThemeColors.warning(activity)
                val errColor = ChatThemeColors.error(activity)

                // Header
                root.addView(text(activity, "WhatsApp MCP", 20f, primary, bold = true))
                val subtitle = when {
                    snap == null -> "Loading live Communication Core state…"
                    conn == null -> "Disconnected · Powered by open-source lharries/whatsapp-mcp"
                    rawStatus == "connected" && paused -> "Connected (Unofficial Bridge) · Automation paused"
                    rawStatus == "connected" -> "Connected (Unofficial Bridge) · Health: ${conn.healthStatus}"
                    rawStatus == "pairing" -> "Pairing · Scan the QR code below with WhatsApp"
                    rawStatus == "connecting" -> "Connecting to WhatsApp Web bridge…"
                    rawStatus == "reconnecting" -> "Reconnecting session…"
                    rawStatus == "paused" -> "Paused · Messages queued for human review"
                    rawStatus == "error" -> "Error: ${conn.lastErrorSummary ?: "Bridge check failed"}"
                    else -> "Status: $rawStatus"
                }
                root.addView(text(activity, subtitle, 12.5f, muted).apply {
                    setPadding(0, dp(activity, 4), 0, dp(activity, 12))
                })

                // Health & Security card
                val infoCard = card(activity)
                infoCard.addView(text(activity, "HEALTH, SECURITY & NOTICE", 10.5f, accent, bold = true))
                val workerLine = when {
                    snap == null -> "Cloud worker: checking…"
                    snap.workerOnline -> "Cloud worker: online"
                    else -> "Cloud worker: offline / no recent heartbeat"
                }
                infoCard.addView(text(activity, workerLine, 12.5f, primary).apply { setPadding(0, dp(activity, 6), 0, 0) })
                infoCard.addView(
                    text(
                        activity,
                        "Last sync: ${conn?.lastSyncAt ?: "Never"} · Pending: ${snap?.pendingEvents ?: 0} · Dead letters: ${snap?.deadLetters ?: 0} · MCP tokens: ${snap?.mcpTokensActive ?: 0}",
                        11.5f,
                        muted
                    ).apply { setPadding(0, dp(activity, 3), 0, 0) }
                )
                infoCard.addView(
                    text(
                        activity,
                        "Unofficial Notice: Uses open-source lharries/whatsapp-mcp (MIT) + whatsmeow (MPL-2.0). Not official Meta API; protocol updates or automation policies may break sessions or restrict accounts.",
                        11f,
                        warnColor
                    ).apply { setPadding(0, dp(activity, 6), 0, 0) }
                )
                infoCard.addView(
                    text(
                        activity,
                        "Credentials are AES-256-GCM encrypted server-side. No WhatsApp session or QR data is saved on this device.",
                        11f,
                        muted
                    ).apply { setPadding(0, dp(activity, 4), 0, 0) }
                )
                val compat = DeviceCompatibilityProfile.inspect(activity)
                infoCard.addView(
                    text(
                        activity,
                        "Device: ${compat.manufacturer} ${compat.model} (API ${compat.apiLevel}, ${compat.deviceClass.wireValue})",
                        11f,
                        muted
                    ).apply { setPadding(0, dp(activity, 4), 0, 0) }
                )
                root.addView(infoCard)

                // Live QR Pairing Card when configured and not yet connected
                val qrInfo = currentQr
                if (conn != null && !connected && qrInfo?.qrCode != null && qrInfo.qrCode.isNotBlank()) {
                    val qrCard = card(activity)
                    qrCard.gravity = Gravity.CENTER_HORIZONTAL
                    qrCard.addView(text(activity, "SCAN QR IN WHATSAPP", 10.5f, warnColor, bold = true))
                    val bmp = renderQrBitmap(
                        content = qrInfo.qrCode,
                        sizePx = dp(activity, 216),
                        fgColor = ChatThemeColors.textPrimary(activity),
                        bgColor = ChatThemeColors.opaqueThemeBase(activity)
                    )
                    if (bmp != null) {
                        qrCard.addView(
                            ImageView(activity).apply {
                                setImageBitmap(bmp)
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                contentDescription = "WhatsApp QR pairing code"
                            },
                            LinearLayout.LayoutParams(dp(activity, 216), dp(activity, 216)).apply {
                                topMargin = dp(activity, 10)
                                bottomMargin = dp(activity, 8)
                            }
                        )
                    }
                    qrCard.addView(text(activity, qrInfo.instructions, 11.5f, muted))
                    root.addView(qrCard)
                }

                // Automation controls card
                val controlCard = card(activity)
                controlCard.addView(text(activity, "AUTOMATION & POLICY CONTROLS", 10.5f, accent, bold = true))

                var suppressPauseToggle = false
                val pauseSwitch = SwitchCompat(activity)
                pauseSwitch.isChecked = paused
                pauseSwitch.minWidth = dp(activity, 48)
                pauseSwitch.minHeight = dp(activity, 48)
                tintSwitchDynamic(activity, pauseSwitch, accent)
                pauseSwitch.setOnCheckedChangeListener { _, checked ->
                    if (suppressPauseToggle || busy) return@setOnCheckedChangeListener
                    busy = true
                    pauseSwitch.isEnabled = false
                    track {
                        val res = JcieApiClient.setPause(
                            checked,
                            if (checked) "user_sheet_pause" else "user_sheet_resume"
                        )
                        busy = false
                        if (!alive()) return@track
                        pauseSwitch.isEnabled = true
                        when (res) {
                            is JcieApiClient.Result.Ok -> {
                                currentSnapshot = currentSnapshot?.copy(automationPaused = checked)
                                toast(activity, if (checked) "WhatsApp automation paused." else "Automation resumed.")
                                onStatusChanged()
                            }
                            is JcieApiClient.Result.Error -> {
                                suppressPauseToggle = true
                                pauseSwitch.isChecked = !checked
                                suppressPauseToggle = false
                                toast(activity, res.message)
                            }
                        }
                    }
                }
                controlCard.addView(switchRow(activity, "Emergency Pause (stop auto-replies)", primary, pauseSwitch))

                var suppressConsentToggle = false
                val consentSwitch = SwitchCompat(activity)
                consentSwitch.isChecked = snap?.autonomousAuthorized == true
                consentSwitch.minWidth = dp(activity, 48)
                consentSwitch.minHeight = dp(activity, 48)
                tintSwitchDynamic(activity, consentSwitch, accent)
                val delayMs = snap?.defaultReplyDelayMs ?: 3500
                consentSwitch.setOnCheckedChangeListener { _, checked ->
                    if (suppressConsentToggle || busy) return@setOnCheckedChangeListener
                    busy = true
                    consentSwitch.isEnabled = false
                    track {
                        val res = JcieApiClient.setAutonomousConsent(checked, delayMs)
                        busy = false
                        if (!alive()) return@track
                        consentSwitch.isEnabled = true
                        when (res) {
                            is JcieApiClient.Result.Ok -> {
                                currentSnapshot = currentSnapshot?.copy(autonomousAuthorized = checked)
                                toast(activity, if (checked) "Autonomous mode authorized." else "Autonomous mode revoked.")
                                onStatusChanged()
                            }
                            is JcieApiClient.Result.Error -> {
                                suppressConsentToggle = true
                                consentSwitch.isChecked = !checked
                                suppressConsentToggle = false
                                toast(activity, res.message)
                            }
                        }
                    }
                }
                controlCard.addView(switchRow(activity, "Authorize autonomous replies (per-contact)", primary, consentSwitch))

                controlCard.addView(
                    button(activity, "Manage Contact Policies (${snap?.policiesCount ?: 0})", true, primary, accent, border) {
                        showContactPoliciesDialog(activity) { refreshLive() }
                    }.apply {
                        layoutParams = fullWidthWrap(activity, topMarginDp = 6)
                    }
                )
                root.addView(controlCard)

                // Primary Setup & Actions
                root.addView(text(activity, "WHATSAPP-MCP CONNECTION", 10.5f, muted, bold = true).apply {
                    setPadding(dp(activity, 4), dp(activity, 8), 0, dp(activity, 6))
                })

                root.addView(
                    button(
                        activity,
                        if (conn == null) "Connect Self-Hosted WhatsApp-MCP Bridge" else "Update Bridge Endpoint & Token",
                        outlined = conn != null,
                        primary,
                        accent,
                        border
                    ) {
                        showBridgeSetupDialog(activity) {
                            refreshLive(fetchQr = true)
                        }
                    }.apply {
                        layoutParams = fullWidthWrap(activity, bottomMarginDp = 8)
                    }
                )

                if (conn != null) {
                    if (!connected) {
                        root.addView(
                            button(activity, "Start / Refresh QR Pairing Code", outlined = false, primary, warnColor, border) {
                                track {
                                    when (val p = JcieApiClient.pairingStart()) {
                                        is JcieApiClient.Result.Ok -> {
                                            currentQr = p.data
                                            toast(activity, p.data.instructions)
                                        }
                                        is JcieApiClient.Result.Error -> toast(activity, p.message)
                                    }
                                    refreshLive(fetchQr = true)
                                }
                            }.apply { layoutParams = fullWidthWrap(activity, bottomMarginDp = 8) }
                        )
                    }

                    // Wire live per-user MCP server token into Chatbox McpConfigStore
                    val mcpUrl = conn.mcpUrl
                    if (!mcpUrl.isNullOrBlank()) {
                        root.addView(
                            button(activity, "Sync WhatsApp Tools to Chatbox MCP", outlined = true, primary, okColor, border) {
                                track {
                                    when (val tok = JcieApiClient.issueMcpToken("Android Chatbox WhatsApp MCP")) {
                                        is JcieApiClient.Result.Ok -> {
                                            val cfg = McpServerConfig(
                                                key = MCP_SERVER_KEY,
                                                label = "WhatsApp MCP",
                                                url = mcpUrl,
                                                headers = mapOf("Authorization" to "Bearer ${tok.data.token}"),
                                                enabled = true
                                            )
                                            McpConfigStore.get(activity).save(cfg)
                                            McpRuntime.refreshServer(activity.applicationContext, MCP_SERVER_KEY)
                                            toast(activity, "WhatsApp MCP registered with Chatbox using per-user token.")
                                            refreshLive()
                                        }
                                        is JcieApiClient.Result.Error -> toast(activity, tok.message)
                                    }
                                }
                            }.apply { layoutParams = fullWidthWrap(activity, bottomMarginDp = 8) }
                        )
                    }

                    root.addView(
                        button(activity, "Verify Live Bridge Health", outlined = true, primary, if (connected) okColor else accent, border) {
                            track {
                                when (val res = JcieApiClient.verifyConnector()) {
                                    is JcieApiClient.Result.Ok -> toast(activity, "Live bridge state: ${res.data}")
                                    is JcieApiClient.Result.Error -> toast(activity, res.message)
                                }
                                refreshLive()
                            }
                        }.apply { layoutParams = fullWidthWrap(activity, bottomMarginDp = 8) }
                    )

                    root.addView(
                        button(activity, "Reconnect Session", outlined = true, primary, accent, border) {
                            track {
                                when (val res = JcieApiClient.reconnectConnector()) {
                                    is JcieApiClient.Result.Ok -> toast(activity, "Bridge reconnecting…")
                                    is JcieApiClient.Result.Error -> toast(activity, res.message)
                                }
                                refreshLive()
                            }
                        }.apply { layoutParams = fullWidthWrap(activity, bottomMarginDp = 8) }
                    )

                    root.addView(
                        button(activity, "Disconnect, Logout & Revoke", outlined = true, errColor, errColor, errColor) {
                            MaterialAlertDialogBuilder(activity)
                                .setTitle("Disconnect WhatsApp MCP?")
                                .setMessage("Logs out the WhatsApp-MCP bridge session, revokes Chatbox MCP tokens, and erases encrypted credentials.")
                                .setNegativeButton("Cancel", null)
                                .setPositiveButton("Revoke") { _, _ ->
                                    track {
                                        JcieApiClient.revokeMcpToken()
                                        McpConfigStore.get(activity).remove(MCP_SERVER_KEY)
                                        McpRuntime.refresh(activity.applicationContext)
                                        when (val res = JcieApiClient.disconnectConnector()) {
                                            is JcieApiClient.Result.Ok -> {
                                                currentQr = null
                                                toast(activity, "WhatsApp MCP disconnected and credentials revoked.")
                                                onStatusChanged()
                                                refreshLive()
                                            }
                                            is JcieApiClient.Result.Error -> toast(activity, res.message)
                                        }
                                    }
                                }
                                .show()
                        }.apply { layoutParams = fullWidthWrap(activity) }
                    )
                }
            }
        }

        renderContent()
        dialog.setContentView(scroll)
        dialog.show()
        refreshLive(fetchQr = true)
    }

    private fun showBridgeSetupDialog(activity: AppCompatActivity, onSuccess: () -> Unit) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(activity, 18)
            setPadding(p, dp(activity, 8), p, 0)
        }
        val scroll = ScrollView(activity).apply { addView(box) }
        box.addView(
            text(
                activity,
                "Deploy cloud-worker/ (docker-compose.yml) on your cloud container host, then enter its public HTTPS URLs below. This is an unofficial lharries/whatsapp-mcp integration.",
                12f,
                ChatThemeColors.warning(activity)
            )
        )
        val bridgeUrlInput = input(activity, "Bridge HTTPS origin (e.g. https://wa-bridge.example.com)")
        val bearerInput = input(activity, "Bridge Bearer Token (min 24 chars)", password = true)
        val mcpUrlInput = input(activity, "Worker MCP URL (optional, e.g. https://jcie-worker.example.com/mcp)")
        val ack = CheckBox(activity).apply {
            text = "I acknowledge lharries/whatsapp-mcp is unofficial and carries session/account-restriction risk."
            minHeight = dp(activity, 48)
            setTextColor(ChatThemeColors.textPrimary(activity))
        }
        box.addView(bridgeUrlInput)
        box.addView(bearerInput)
        box.addView(mcpUrlInput)
        box.addView(ack)

        val dlg = MaterialAlertDialogBuilder(activity)
            .setTitle("Connect WhatsApp-MCP Bridge")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Verify & Save", null)
            .create()

        dlg.setOnShowListener {
            val positive = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            positive.setOnClickListener {
                val url = bridgeUrlInput.text.toString().trim()
                val token = bearerInput.text.toString().trim()
                val mcpUrl = mcpUrlInput.text.toString().trim().ifBlank { null }
                when {
                    !ack.isChecked -> { toast(activity, "Acknowledge the unofficial warning first."); return@setOnClickListener }
                    !url.startsWith("https://") -> { toast(activity, "Bridge URL must start with https://"); return@setOnClickListener }
                    token.length < 24 -> { toast(activity, "Bearer token must be at least 24 characters."); return@setOnClickListener }
                    mcpUrl != null && !mcpUrl.startsWith("https://") -> { toast(activity, "MCP URL must start with https://"); return@setOnClickListener }
                }
                positive.isEnabled = false
                activity.lifecycleScope.launch {
                    val res = JcieApiClient.setupMcpBridge(url, token, mcpUrl, acknowledgeUnofficialRisk = true)
                    if (activity.isFinishing || activity.isDestroyed) return@launch
                    positive.isEnabled = true
                    when (res) {
                        is JcieApiClient.Result.Ok -> {
                            bearerInput.text?.clear()
                            toast(activity, "Bridge verified (status: ${res.data})")
                            dlg.dismiss()
                            onSuccess()
                        }
                        is JcieApiClient.Result.Error -> toast(activity, res.message)
                    }
                }
            }
        }
        dlg.show()
    }

    private fun showContactPoliciesDialog(activity: AppCompatActivity, onChanged: () -> Unit) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(activity, 18)
            setPadding(p, dp(activity, 8), p, 0)
        }
        val scroll = ScrollView(activity).apply { addView(box) }
        val statusTv = text(activity, "Loading saved contact policies…", 12f, ChatThemeColors.textMuted(activity))
        box.addView(statusTv)

        val dlg = MaterialAlertDialogBuilder(activity)
            .setTitle("Contact Automation Policies")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .setPositiveButton("+ Add / Edit") { _, _ ->
                showEditPolicyDialog(activity, onChanged)
            }
            .create()
        dlg.show()

        activity.lifecycleScope.launch {
            when (val res = JcieApiClient.listPolicies()) {
                is JcieApiClient.Result.Ok -> {
                    if (!dlg.isShowing) return@launch
                    box.removeAllViews()
                    if (res.data.isEmpty()) {
                        box.addView(text(activity, "No per-contact policies configured. All inbound messages default to human review.", 12.5f, ChatThemeColors.textMuted(activity)))
                    } else {
                        res.data.forEach { p ->
                            val rowCard = card(activity)
                            rowCard.addView(text(activity, p.displayLabel.ifBlank { p.contactId }, 13.5f, ChatThemeColors.textPrimary(activity), bold = true))
                            rowCard.addView(text(activity, "${p.contactId} · mode=${p.automationMode} · lang=${p.preferredLanguage} · max=${p.maxRepliesPerHour}/hr", 11.5f, ChatThemeColors.textMuted(activity)))
                            rowCard.addView(
                                button(activity, "Delete Policy", true, ChatThemeColors.error(activity), ChatThemeColors.error(activity), ChatThemeColors.error(activity)) {
                                    activity.lifecycleScope.launch {
                                        when (val del = JcieApiClient.deletePolicy(p.id)) {
                                            is JcieApiClient.Result.Ok -> {
                                                toast(activity, "Policy deleted.")
                                                dlg.dismiss()
                                                onChanged()
                                            }
                                            is JcieApiClient.Result.Error -> toast(activity, del.message)
                                        }
                                    }
                                }.apply { layoutParams = fullWidthWrap(activity, topMarginDp = 6) }
                            )
                            box.addView(rowCard)
                        }
                    }
                }
                is JcieApiClient.Result.Error -> {
                    if (dlg.isShowing) statusTv.text = res.message
                }
            }
        }
    }

    private fun showEditPolicyDialog(activity: AppCompatActivity, onSaved: () -> Unit) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(activity, 18)
            setPadding(p, dp(activity, 8), p, 0)
        }
        val scroll = ScrollView(activity).apply { addView(box) }
        val contactInput = input(activity, "Phone (E.164 digits) or JID")
        val labelInput = input(activity, "Display label (optional)")
        val modes = listOf("disabled", "human_review", "draft_only", "auto_reply")
        var selectedMode = "human_review"
        val modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val modeButtons = mutableListOf<TextView>()
        val langs = listOf("auto", "en", "hi", "hinglish")
        var selectedLang = "auto"

        fun paintModes() {
            val accent = ChatThemeColors.accent(activity)
            val textPri = ChatThemeColors.textPrimary(activity)
            val border = ChatThemeColors.cardBorder(activity)
            modeButtons.forEachIndexed { idx, tv ->
                val sel = modes[idx] == selectedMode
                tv.setTextColor(if (sel) ChatThemeColors.onAccent(activity, accent) else textPri)
                tv.background = ChatThemeColors.cardDrawable(
                    activity,
                    fillColor = if (sel) accent else ColorUtils.setAlphaComponent(textPri, 14),
                    strokeColor = if (sel) accent else ColorUtils.setAlphaComponent(border, 120),
                    cornerRadiusDp = 12f,
                    strokeWidthDp = 1f
                )
            }
        }
        modes.forEach { m ->
            val tv = TextView(activity).apply {
                text = m.replace('_', ' ')
                textSize = 10.5f
                typeface = JarvisFonts.semibold
                gravity = Gravity.CENTER
                minHeight = dp(activity, 44)
                setPadding(dp(activity, 8), dp(activity, 6), dp(activity, 8), dp(activity, 6))
                setOnClickListener { selectedMode = m; paintModes() }
            }
            modeButtons.add(tv)
            modeRow.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(activity, 4)
            })
        }
        paintModes()

        val delayInput = input(activity, "Reply delay ms (default 3500)").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val maxHrInput = input(activity, "Max replies/hour (default 6)").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val langInput = input(activity, "Language: auto | en | hi | hinglish").apply {
            setText(selectedLang)
        }
        val allowAuto = CheckBox(activity).apply {
            text = "Explicitly allow autonomous send (only if auto_reply selected)"
            minHeight = dp(activity, 48)
            setTextColor(ChatThemeColors.textPrimary(activity))
        }
        box.addView(contactInput)
        box.addView(labelInput)
        box.addView(text(activity, "MODE", 10.5f, ChatThemeColors.textMuted(activity), bold = true).apply {
            setPadding(0, dp(activity, 8), 0, dp(activity, 4))
        })
        box.addView(modeRow)
        box.addView(delayInput)
        box.addView(maxHrInput)
        box.addView(langInput)
        box.addView(allowAuto)

        val dlg = MaterialAlertDialogBuilder(activity)
            .setTitle("Save Contact Policy")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .create()

        dlg.setOnShowListener {
            val saveBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                val cid = contactInput.text.toString().trim()
                if (cid.isEmpty()) { toast(activity, "Enter a contact phone number or JID."); return@setOnClickListener }
                val lang = langInput.text.toString().trim().lowercase().takeIf { it in langs } ?: "auto"
                saveBtn.isEnabled = false
                activity.lifecycleScope.launch {
                    val res = JcieApiClient.upsertPolicy(
                        contactId = cid,
                        displayLabel = labelInput.text.toString(),
                        automationMode = selectedMode,
                        allowAutonomousSend = allowAuto.isChecked && selectedMode == "auto_reply",
                        replyDelayMs = delayInput.text.toString().toIntOrNull(),
                        preferredLanguage = lang,
                        maxRepliesPerHour = maxHrInput.text.toString().toIntOrNull() ?: 6
                    )
                    if (activity.isFinishing || activity.isDestroyed) return@launch
                    saveBtn.isEnabled = true
                    when (res) {
                        is JcieApiClient.Result.Ok -> {
                            toast(activity, "Contact policy saved.")
                            dlg.dismiss()
                            onSaved()
                        }
                        is JcieApiClient.Result.Error -> toast(activity, res.message)
                    }
                }
            }
        }
        dlg.show()
    }

    private fun renderQrBitmap(content: String, sizePx: Int, fgColor: Int, bgColor: Int): Bitmap? =
        runCatching {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val offset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[offset + x] = if (matrix.get(x, y)) fgColor else bgColor
                }
            }
            Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
        }.getOrNull()

    private fun tintSwitchDynamic(ctx: Context, sw: SwitchCompat, accent: Int) {
        val uncheckedTrack = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(ctx), 150)
        val uncheckedThumb = ChatThemeColors.textMuted(ctx)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf(-android.R.attr.state_checked))
        sw.trackTintList = ColorStateList(states, intArrayOf(ColorUtils.setAlphaComponent(accent, 130), uncheckedTrack))
        sw.thumbTintList = ColorStateList(states, intArrayOf(accent, uncheckedThumb))
    }

    private fun switchRow(ctx: Context, labelText: String, color: Int, sw: SwitchCompat): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 48)
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 4))
            addView(
                text(ctx, labelText, 13f, color),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(ctx, 12)
                }
            )
            addView(sw)
        }

    private fun fullWidthWrap(ctx: Context, topMarginDp: Int = 0, bottomMarginDp: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(ctx, topMarginDp)
            bottomMargin = dp(ctx, bottomMarginDp)
        }

    private fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(ctx, 14)
        setPadding(p, p, p, p)
        background = ChatThemeColors.cardDrawable(
            ctx,
            fillColor = ChatThemeColors.sheetCardFillColor(ctx),
            strokeColor = ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(ctx), 110),
            cornerRadiusDp = 18f,
            strokeWidthDp = 1f
        )
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(ctx, 10)
        }
    }

    private fun text(ctx: Context, s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = if (bold) JarvisFonts.semibold else JarvisFonts.regular
    }

    private fun input(ctx: Context, hintText: String, password: Boolean = false) = EditText(ctx).apply {
        hint = hintText
        minHeight = dp(ctx, 48)
        setTextColor(ChatThemeColors.textPrimary(ctx))
        setHintTextColor(ChatThemeColors.textMuted(ctx))
        inputType = if (password) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT
        }
    }

    private fun button(
        ctx: Context,
        label: String,
        outlined: Boolean,
        textColor: Int,
        accent: Int,
        borderColor: Int,
        onClick: () -> Unit
    ) = TextView(ctx).apply {
        text = label
        textSize = 13f
        typeface = JarvisFonts.semibold
        gravity = Gravity.CENTER
        minHeight = dp(ctx, 48)
        setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
        setTextColor(if (outlined) textColor else ChatThemeColors.onAccent(ctx, accent))
        background = ChatThemeColors.cardDrawable(
            ctx,
            fillColor = if (outlined) ColorUtils.setAlphaComponent(textColor, 14) else accent,
            strokeColor = if (outlined) ColorUtils.setAlphaComponent(borderColor, 130) else accent,
            cornerRadiusDp = 16f,
            strokeWidthDp = 1f
        )
        isClickable = true
        isFocusable = true
        LiquidMotion.pressFeel(this)
        setOnClickListener { onClick() }
    }

    private fun toast(ctx: Context, message: String) {
        Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
    }

    private fun dp(ctx: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()
}
