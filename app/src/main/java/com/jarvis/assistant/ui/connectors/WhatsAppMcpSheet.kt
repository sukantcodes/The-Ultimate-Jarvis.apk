package com.jarvis.assistant.ui.connectors

import android.content.Context
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.comm.client.JcieApiClient
import com.jarvis.assistant.comm.compat.DeviceCompatibilityProfile
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

/**
 * Guided connection, health, policy, and security bottom sheet for the WhatsApp MCP connector.
 * Uses only dynamic ThemeManager/ChatThemeColors tokens (zero static hex colors) and >=48dp touch targets.
 * Provider credentials are transmitted directly over HTTPS to `jcie-api` for AES-256-GCM server-side
 * storage and are never saved in SharedPreferences, logs, or APK storage.
 */
object WhatsAppMcpSheet {

    fun show(
        activity: AppCompatActivity,
        snapshot: JcieApiClient.StatusSnapshot?,
        onStatusChanged: () -> Unit
    ) {
        val dialog = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(activity, 18)
            setPadding(p, p, p, dp(activity, 26))
        }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(root)
        }
        ChatThemeColors.applyBottomSheetSurface(dialog, scroll)

        val accent = ChatThemeColors.accent(activity)
        val primary = ChatThemeColors.textPrimary(activity)
        val muted = ChatThemeColors.textMuted(activity)
        val border = ChatThemeColors.cardBorder(activity)
        val okColor = ChatThemeColors.success(activity)
        val warnColor = ChatThemeColors.warning(activity)
        val errColor = ChatThemeColors.error(activity)

        val conn = snapshot?.whatsAppConnector()
        val connected = conn?.status == "connected"
        val paused = snapshot?.automationPaused ?: true

        // Header
        root.addView(text(activity, "WhatsApp MCP", 20f, primary, bold = true))
        val statusSummary = when {
            snapshot == null -> "Checking live JARVIS Communication Core status…"
            conn == null -> "Disconnected · Choose an integration method below"
            conn.status == "connected" && paused -> "Connected (${providerTag(conn.official)}) · Automation paused"
            conn.status == "connected" -> "Connected (${providerTag(conn.official)}) · Health: ${conn.healthStatus}"
            conn.status == "pairing_required" -> "Pairing required · Scan QR in your cloud worker"
            conn.status == "connecting" -> "Connecting & verifying with backend…"
            conn.status == "error" -> "Error: ${conn.lastErrorSummary ?: "Verification failed"}"
            else -> "Status: ${conn.status}"
        }
        root.addView(text(activity, statusSummary, 12.5f, muted).apply {
            setPadding(0, dp(activity, 4), 0, dp(activity, 12))
        })

        // Status & Security Card
        val infoCard = card(activity)
        infoCard.addView(text(activity, "HEALTH & SECURITY", 10.5f, accent, bold = true))
        val workerHealthy = snapshot?.workers?.any { it.healthy } == true
        val workerLine = when {
            snapshot == null -> "Cloud worker: unknown"
            snapshot.workers.isEmpty() -> "Cloud worker: no heartbeat recorded yet"
            workerHealthy -> "Cloud worker: healthy (${snapshot.workers.first().version})"
            else -> "Cloud worker: degraded / stale heartbeat"
        }
        infoCard.addView(text(activity, workerLine, 12.5f, primary).apply { setPadding(0, dp(activity, 6), 0, 0) })
        infoCard.addView(
            text(
                activity,
                "Last sync: ${conn?.lastSyncAt ?: "Never"} · Pending events: ${snapshot?.pendingEvents ?: 0} · Dead letters: ${snapshot?.deadLetters ?: 0}",
                11.5f,
                muted
            ).apply { setPadding(0, dp(activity, 3), 0, 0) }
        )
        infoCard.addView(
            text(
                activity,
                "Secrets are encrypted server-side (AES-256-GCM). No WhatsApp tokens or QR sessions are stored on this phone.",
                11.5f,
                muted
            ).apply { setPadding(0, dp(activity, 6), 0, 0) }
        )
        val compat = DeviceCompatibilityProfile.inspect(activity)
        infoCard.addView(
            text(
                activity,
                "Device profile: ${compat.manufacturer} ${compat.model} (API ${compat.apiLevel}, ${compat.deviceClass.wireValue})",
                11f,
                muted
            ).apply { setPadding(0, dp(activity, 4), 0, 0) }
        )
        root.addView(infoCard)

        // Emergency Pause & Autonomous Consent controls
        val controlCard = card(activity)
        controlCard.addView(text(activity, "AUTOMATION CONTROLS", 10.5f, accent, bold = true))

        val pauseRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(activity, 48)
            setPadding(0, dp(activity, 6), 0, dp(activity, 4))
        }
        pauseRow.addView(
            text(activity, "Emergency Pause (stop all auto-replies)", 13f, primary),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val pauseSwitch = SwitchCompat(activity).apply {
            isChecked = paused
            minWidth = dp(activity, 48)
            minHeight = dp(activity, 48)
            ThemeManager.tintSwitch(this, accent)
            setOnCheckedChangeListener { _, checked ->
                activity.lifecycleScope.launch {
                    when (val res = JcieApiClient.setPause(checked, if (checked) "user_sheet_pause" else "user_sheet_resume")) {
                        is JcieApiClient.Result.Ok -> {
                            toast(activity, if (checked) "WhatsApp automation paused." else "Automation resumed.")
                            onStatusChanged()
                        }
                        is JcieApiClient.Result.Error -> {
                            isChecked = !checked
                            toast(activity, res.message)
                        }
                    }
                }
            }
        }
        pauseRow.addView(pauseSwitch)
        controlCard.addView(pauseRow)

        val consentRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(activity, 48)
        }
        consentRow.addView(
            text(activity, "Authorize autonomous replies (per-contact)", 13f, primary),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val delayMs = snapshot?.defaultReplyDelayMs ?: 3500
        val consentSwitch = SwitchCompat(activity).apply {
            isChecked = snapshot?.autonomousAuthorized == true
            minWidth = dp(activity, 48)
            minHeight = dp(activity, 48)
            ThemeManager.tintSwitch(this, accent)
            setOnCheckedChangeListener { _, checked ->
                activity.lifecycleScope.launch {
                    when (val res = JcieApiClient.setAutonomousConsent(checked, delayMs)) {
                        is JcieApiClient.Result.Ok -> {
                            toast(activity, if (checked) "Autonomous mode authorized." else "Autonomous mode revoked.")
                            onStatusChanged()
                        }
                        is JcieApiClient.Result.Error -> {
                            isChecked = !checked
                            toast(activity, res.message)
                        }
                    }
                }
            }
        }
        consentRow.addView(consentSwitch)
        controlCard.addView(consentRow)
        controlCard.addView(
            button(activity, "Configure Contact Policy", outlined = true, primary, accent, border) {
                showContactPolicyDialog(activity) { onStatusChanged() }
            }
        )
        root.addView(controlCard)

        // Connection method actions
        root.addView(text(activity, "SUPPORTED CONNECTION METHODS", 10.5f, muted, bold = true).apply {
            setPadding(dp(activity, 4), dp(activity, 8), 0, dp(activity, 6))
        })

        // Method 1: Official Meta WhatsApp Business Cloud API
        root.addView(
            button(activity, "1. Official WhatsApp Business Cloud API (Recommended)", outlined = false, primary, accent, border) {
                showCloudApiDialog(activity) {
                    dialog.dismiss()
                    onStatusChanged()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 50)).apply {
                    bottomMargin = dp(activity, 8)
                }
            }
        )

        // Method 2: Community Unofficial WhatsApp MCP Bridge
        root.addView(
            button(activity, "2. Self-hosted WhatsApp MCP Bridge (Unofficial)", outlined = true, primary, accent, border) {
                showBridgeDialog(activity) {
                    dialog.dismiss()
                    onStatusChanged()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 50)).apply {
                    bottomMargin = dp(activity, 8)
                }
            }
        )

        if (conn?.status == "pairing_required") {
            root.addView(
                button(activity, "Check QR Pairing Status", outlined = true, primary, warnColor, border) {
                    activity.lifecycleScope.launch {
                        when (val p = JcieApiClient.pairingStatus()) {
                            is JcieApiClient.Result.Ok -> toast(activity, "${p.data.status}: ${p.data.instructions}")
                            is JcieApiClient.Result.Error -> toast(activity, p.message)
                        }
                        onStatusChanged()
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 48)).apply {
                        bottomMargin = dp(activity, 8)
                    }
                }
            )
        }

        if (conn != null) {
            val verifyColor = if (connected) okColor else accent
            root.addView(
                button(activity, "Verify Connection Health", outlined = true, primary, verifyColor, border) {
                    activity.lifecycleScope.launch {
                        when (val res = JcieApiClient.verifyConnector(conn.providerType)) {
                            is JcieApiClient.Result.Ok -> toast(
                                activity,
                                if (res.data) "Verified: WhatsApp MCP is connected." else "Not connected yet."
                            )
                            is JcieApiClient.Result.Error -> toast(activity, res.message)
                        }
                        onStatusChanged()
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 48)).apply {
                        bottomMargin = dp(activity, 8)
                    }
                }
            )
            root.addView(
                button(activity, "Disconnect & Revoke Credentials", outlined = true, errColor, errColor, errColor) {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("Disconnect WhatsApp MCP?")
                        .setMessage("This revokes the connector and deletes its encrypted credentials from the JARVIS backend.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Revoke") { _, _ ->
                            activity.lifecycleScope.launch {
                                when (val res = JcieApiClient.disconnectConnector(conn.providerType)) {
                                    is JcieApiClient.Result.Ok -> {
                                        toast(activity, "WhatsApp MCP disconnected and credentials revoked.")
                                        dialog.dismiss()
                                        onStatusChanged()
                                    }
                                    is JcieApiClient.Result.Error -> toast(activity, res.message)
                                }
                            }
                        }
                        .show()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 48))
                }
            )
        }

        dialog.setContentView(scroll)
        dialog.show()
    }

    private fun showCloudApiDialog(activity: AppCompatActivity, onDone: () -> Unit) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(activity, 18)
            setPadding(p, dp(activity, 8), p, 0)
        }
        val phoneId = input(activity, "Meta Phone Number ID (numeric)")
        val token = input(activity, "Permanent System User Access Token", password = true)
        val verifyToken = input(activity, "Webhook Verify Token (optional)")
        box.addView(text(activity, "Credentials are encrypted server-side and verified live against Meta Graph API before marking Connected.", 12f, ChatThemeColors.textMuted(activity)))
        box.addView(phoneId)
        box.addView(token)
        box.addView(verifyToken)

        MaterialAlertDialogBuilder(activity)
            .setTitle("Connect Official Cloud API")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Verify & Connect") { _, _ ->
                val pId = phoneId.text.toString().trim()
                val tok = token.text.toString().trim()
                val vTok = verifyToken.text.toString().trim()
                token.text?.clear()
                activity.lifecycleScope.launch {
                    when (val res = JcieApiClient.setupCloudApi(pId, tok, vTok)) {
                        is JcieApiClient.Result.Ok -> {
                            toast(activity, "Verified & connected: ${res.data}")
                            onDone()
                        }
                        is JcieApiClient.Result.Error -> toast(activity, res.message)
                    }
                }
            }
            .show()
    }

    private fun showBridgeDialog(activity: AppCompatActivity, onDone: () -> Unit) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(activity, 18)
            setPadding(p, dp(activity, 8), p, 0)
        }
        box.addView(
            text(
                activity,
                "Warning: Community WhatsApp Web/MCP bridges (e.g., lharries/whatsapp-mcp / whatsmeow) are UNOFFICIAL, not endorsed by Meta, may break after protocol updates, and carry account-restriction risk.",
                12f,
                ChatThemeColors.warning(activity)
            )
        )
        val urlInput = input(activity, "Bridge HTTPS URL (e.g. https://wa-bridge.example.com)")
        val bearerInput = input(activity, "Bridge Bearer Token", password = true)
        val ack = CheckBox(activity).apply {
            text = "I understand this is unofficial and acknowledge the risk."
            minHeight = dp(activity, 48)
            setTextColor(ChatThemeColors.textPrimary(activity))
        }
        box.addView(urlInput)
        box.addView(bearerInput)
        box.addView(ack)

        MaterialAlertDialogBuilder(activity)
            .setTitle("Connect Unofficial MCP Bridge")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save & Check") { _, _ ->
                if (!ack.isChecked) {
                    toast(activity, "Please acknowledge the unofficial bridge warning first.")
                    return@setPositiveButton
                }
                val u = urlInput.text.toString().trim()
                val b = bearerInput.text.toString().trim()
                bearerInput.text?.clear()
                activity.lifecycleScope.launch {
                    when (val res = JcieApiClient.setupMcpBridge(u, b, acknowledgeUnofficialRisk = true)) {
                        is JcieApiClient.Result.Ok -> {
                            toast(activity, "Bridge status: ${res.data}")
                            onDone()
                        }
                        is JcieApiClient.Result.Error -> toast(activity, res.message)
                    }
                }
            }
            .show()
    }

    private fun showContactPolicyDialog(activity: AppCompatActivity, onDone: () -> Unit) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(activity, 18)
            setPadding(p, dp(activity, 8), p, 0)
        }
        val contactId = input(activity, "Contact ID / phone (E.164 digits)")
        val labelInput = input(activity, "Display label (optional)")
        val modeInput = input(activity, "Mode: disabled | human_review | draft_only | auto_reply")
        modeInput.setText("human_review")
        val delayInput = input(activity, "Reply delay ms (default 3500)").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val allowAuto = CheckBox(activity).apply {
            text = "Explicitly allow autonomous send for this contact"
            minHeight = dp(activity, 48)
            setTextColor(ChatThemeColors.textPrimary(activity))
        }
        box.addView(contactId)
        box.addView(labelInput)
        box.addView(modeInput)
        box.addView(delayInput)
        box.addView(allowAuto)

        MaterialAlertDialogBuilder(activity)
            .setTitle("Per-Contact Automation Policy")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save Policy") { _, _ ->
                val cid = contactId.text.toString().trim()
                val mode = modeInput.text.toString().trim().lowercase()
                val delayVal = delayInput.text.toString().toIntOrNull()
                activity.lifecycleScope.launch {
                    when (val res = JcieApiClient.upsertPolicy(
                        contactId = cid,
                        displayLabel = labelInput.text.toString(),
                        automationMode = mode,
                        allowAutonomousSend = allowAuto.isChecked && mode == "auto_reply",
                        replyDelayMs = delayVal
                    )) {
                        is JcieApiClient.Result.Ok -> {
                            toast(activity, "Contact policy saved.")
                            onDone()
                        }
                        is JcieApiClient.Result.Error -> toast(activity, res.message)
                    }
                }
            }
            .show()
    }

    private fun providerTag(official: Boolean): String = if (official) "Official" else "Unofficial"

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
        setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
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
