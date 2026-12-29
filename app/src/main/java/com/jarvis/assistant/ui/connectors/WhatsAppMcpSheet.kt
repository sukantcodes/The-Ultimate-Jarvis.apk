package com.jarvis.assistant.ui.connectors

import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.jarvis.assistant.R
import com.jarvis.assistant.comm.client.JcieApiClient
import com.jarvis.assistant.comm.whatsapp.TermuxWhatsAppRuntimeManager
import com.jarvis.assistant.comm.whatsapp.WhatsAppRuntimeSnapshot
import com.jarvis.assistant.comm.whatsapp.WhatsAppRuntimeState
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.settings.UiKit
import com.jarvis.assistant.util.JarvisFonts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Zero-terminal WhatsApp MCP connector sheet powered by the real open-source
 * `edouard-claude/whatsapp-mcp` v0.2.0 runtime (Rust `wa-mcp` + Go `wa-bridge` on `whatsmeow`)
 * inside JARVIS's existing Termux environment.
 *
 * Strictly zero static hex colors, zero manual token/JSON pasting, real ZXing QR rendering,
 * honest 12-state status, and clear separation of Messaging vs Calling capabilities.
 */
object WhatsAppMcpSheet {

    fun show(
        activity: AppCompatActivity,
        @Suppress("UNUSED_PARAMETER") initialStatus: JcieApiClient.StatusSnapshot? = null,
        onChanged: () -> Unit
    ) {
        val dialog = BottomSheetDialog(activity)
        val sheetBg = ChatThemeColors.sheetSurfaceColor(activity)
        val accent = ChatThemeColors.accent(activity)
        val primary = ChatThemeColors.textPrimary(activity)
        val muted = ChatThemeColors.textSecondary(activity)
        val subtle = ChatThemeColors.sheetSubtleFillColor(activity)
        val border = ChatThemeColors.cardBorder(activity)
        val success = ChatThemeColors.success(activity)
        val warning = ChatThemeColors.warning(activity)
        val error = ChatThemeColors.error(activity)

        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(22))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(
                    dp(24).toFloat(), dp(24).toFloat(),
                    dp(24).toFloat(), dp(24).toFloat(),
                    0f, 0f, 0f, 0f
                )
                setColor(sheetBg)
                setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(border, 90))
            }
        }

        // Grabber
        root.addView(
            View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(2).toFloat()
                    setColor(ColorUtils.setAlphaComponent(muted, 95))
                }
            },
            LinearLayout.LayoutParams(dp(40), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(14)
            }
        )

        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
        }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        dialog.setContentView(root)
        dialog.setOnShowListener {
            val sheetView = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheetView?.setBackgroundColor(Color.TRANSPARENT)
            sheetView?.let {
                BottomSheetBehavior.from(it).apply {
                    state = BottomSheetBehavior.STATE_EXPANDED
                    skipCollapsed = true
                }
            }
        }

        var collectorJob: Job? = null
        var actionJob: Job? = null
        var showDiagnostics = false
        var lastQrRendered: String? = null
        var qrBitmapCache: Bitmap? = null

        fun alive(): Boolean = !activity.isDestroyed && !activity.isFinishing && dialog.isShowing
        fun toast(msg: String) {
            if (alive()) Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
        }

        fun card(): LinearLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(subtle)
                setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(border, 70))
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }

        fun txt(value: String, sizeSp: Float, color: Int = primary, bold: Boolean = false, mono: Boolean = false): TextView =
            TextView(activity).apply {
                text = value
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
                setTextColor(color)
                typeface = when {
                    mono -> JarvisFonts.mono
                    bold -> JarvisFonts.semibold
                    else -> JarvisFonts.regular
                }
            }

        fun pill(label: String, color: Int): TextView = TextView(activity).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.readableInkOverTint(activity, color, 0.14f))
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(ColorUtils.setAlphaComponent(color, 28))
                setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(color, 95))
            }
        }

        fun actionBtn(label: String, outlined: Boolean = false, danger: Boolean = false, onClick: () -> Unit): TextView {
            val tone = if (danger) error else accent
            return TextView(activity).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = JarvisFonts.semibold
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                setTextColor(
                    when {
                        danger -> error
                        outlined -> primary
                        else -> ChatThemeColors.onAccent(activity, accent)
                    }
                )
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(14).toFloat()
                    setColor(
                        when {
                            danger -> ColorUtils.setAlphaComponent(error, 20)
                            outlined -> ColorUtils.setAlphaComponent(primary, 12)
                            else -> tone
                        }
                    )
                    setStroke(
                        dp(1).coerceAtLeast(1),
                        if (outlined) ColorUtils.setAlphaComponent(border, 120) else ColorUtils.setAlphaComponent(tone, 140)
                    )
                }
                isClickable = true
                isFocusable = true
                LiquidMotion.pressFeel(this)
                setOnClickListener { onClick() }
            }
        }

        fun stateColor(state: WhatsAppRuntimeState): Int = when (state) {
            WhatsAppRuntimeState.CONNECTED -> success
            WhatsAppRuntimeState.AWAITING_PAIRING,
            WhatsAppRuntimeState.PAIRING,
            WhatsAppRuntimeState.RECONNECTING,
            WhatsAppRuntimeState.INSTALLING_DEPENDENCIES -> warning
            WhatsAppRuntimeState.STARTING_BRIDGE,
            WhatsAppRuntimeState.STARTING_MCP_SERVER,
            WhatsAppRuntimeState.CHECKING_RUNTIME -> accent
            WhatsAppRuntimeState.SESSION_EXPIRED,
            WhatsAppRuntimeState.RUNTIME_ERROR -> error
            WhatsAppRuntimeState.NOT_INSTALLED,
            WhatsAppRuntimeState.DISCONNECTED -> muted
        }

        fun launchAction(block: suspend () -> Unit) {
            actionJob?.cancel()
            actionJob = activity.lifecycleScope.launch {
                block()
                if (alive()) onChanged()
            }
        }

        fun renderPhonePairDialog() {
            val input = UiKit.input(activity, "e.g. 919876543210").apply {
                inputType = InputType.TYPE_CLASS_PHONE
                minHeight = dp(48)
            }
            val wrap = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), dp(4))
                addView(txt("Enter your full WhatsApp number in international digits without + or leading 0.", 12.5f, muted).apply {
                    setPadding(0, 0, 0, dp(10))
                })
                addView(input)
            }
            val ad = MaterialAlertDialogBuilder(activity)
                .setTitle("Pair with Phone Number")
                .setView(wrap)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Get 8-Char Code", null)
                .create()
            ad.setOnShowListener {
                ad.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val digits = input.text?.toString().orEmpty()
                    ad.dismiss()
                    launchAction {
                        val res = TermuxWhatsAppRuntimeManager.startPairingCode(activity, digits)
                        res.onFailure { toast(it.message ?: "Pairing failed") }
                    }
                }
            }
            ad.show()
        }

        fun render(snap: WhatsAppRuntimeSnapshot) {
            if (!alive()) return
            content.removeAllViews()
            val stColor = stateColor(snap.state)

            // Header
            val header = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, dp(12))
            }
            val iconFrame = FrameLayout(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(14).toFloat()
                    setColor(subtle)
                    setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(accent, 65))
                }
                val pad = dp(9)
                setPadding(pad, pad, pad, pad)
                addView(ImageView(activity).apply {
                    setImageResource(R.drawable.ic_conn_whatsapp)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }
            header.addView(iconFrame, LinearLayout.LayoutParams(dp(46), dp(46)))
            header.addView(
                LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, dp(8), 0)
                    addView(txt("WhatsApp MCP", 18f, primary, bold = true))
                    addView(txt("edouard-claude/whatsapp-mcp v${snap.upstreamVersion} · Termux", 11.5f, muted))
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            header.addView(pill(snap.state.label, stColor))
            content.addView(header)

            // Live status banner
            val statusCard = card()
            val statusRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (snap.state.isBusy) {
                statusRow.addView(
                    ProgressBar(activity).apply {
                        indeterminateTintList = ColorStateList.valueOf(stColor)
                    },
                    LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) }
                )
            }
            statusRow.addView(txt(snap.statusDetail, 13f, primary), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            statusCard.addView(statusRow)
            if (!snap.accountJid.isNullOrBlank()) {
                statusCard.addView(txt("Account: ${snap.accountAlias} (${snap.accountJid})", 11.5f, muted, mono = true).apply {
                    setPadding(0, dp(6), 0, 0)
                })
            }
            if (snap.lastConnectedAtMs != null) {
                val fmt = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(snap.lastConnectedAtMs))
                statusCard.addView(txt("Last verified: $fmt · ${snap.discoveredToolCount} tools", 11.5f, muted).apply {
                    setPadding(0, dp(2), 0, 0)
                })
            }
            if (!snap.lastError.isNullOrBlank() && snap.state == WhatsAppRuntimeState.RUNTIME_ERROR) {
                statusCard.addView(txt("Code: ${snap.lastError}", 11f, error, mono = true).apply {
                    setPadding(0, dp(4), 0, 0)
                })
            }
            content.addView(statusCard)

            // Live QR code panel (in-memory only, generated from real upstream whatsmeow QR payload)
            val qrPayload = snap.qrPayload
            if (!qrPayload.isNullOrBlank()) {
                val qrCard = card()
                qrCard.gravity = Gravity.CENTER_HORIZONTAL
                qrCard.addView(txt("Scan with WhatsApp → Linked Devices", 14f, primary, bold = true).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, dp(8))
                })
                val qrSizePx = minOf((activity.resources.displayMetrics.widthPixels * 0.62f).toInt(), dp(260))
                val qrView = ImageView(activity).apply {
                    contentDescription = "WhatsApp pairing QR code"
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(14).toFloat()
                        setColor(Color.WHITE) // Quiet zone required by QR scanners in dark themes.
                    }
                }
                qrCard.addView(qrView, LinearLayout.LayoutParams(qrSizePx, qrSizePx).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                })
                if (qrPayload == lastQrRendered && qrBitmapCache != null) {
                    qrView.setImageBitmap(qrBitmapCache)
                } else {
                    activity.lifecycleScope.launch {
                        val bmp = withContext(Dispatchers.Default) {
                            runCatching { generateQrBitmap(qrPayload, qrSizePx) }.getOrNull()
                        }
                        if (bmp != null && alive()) {
                            lastQrRendered = qrPayload
                            qrBitmapCache = bmp
                            qrView.setImageBitmap(bmp)
                        }
                    }
                }
                qrCard.addView(txt("QR refreshes automatically when WhatsApp rotates it.", 11f, muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(8), 0, dp(6))
                })
                qrCard.addView(actionBtn("Cancel Pairing", outlined = true) {
                    TermuxWhatsAppRuntimeManager.cancelActivePairing()
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                content.addView(qrCard)
            }

            // Live 8-char phone pairing code panel
            val pairCode = snap.pairCode
            if (!pairCode.isNullOrBlank()) {
                val codeCard = card()
                codeCard.addView(txt("Enter This Pairing Code in WhatsApp", 13.5f, primary, bold = true).apply {
                    gravity = Gravity.CENTER
                })
                codeCard.addView(txt(pairCode, 28f, accent, bold = true, mono = true).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(10), 0, dp(6))
                })
                codeCard.addView(txt("WhatsApp → Linked Devices → Link a Device → Link with phone number instead.", 11.5f, muted).apply {
                    gravity = Gravity.CENTER
                })
                content.addView(codeCard)
            }

            // Primary actions (responsive, single-focus, zero manual tokens or commands)
            val actionsCard = card()
            when {
                !snap.termuxInstalled -> {
                    actionsCard.addView(txt("JARVIS uses its Termux environment to run WhatsApp MCP locally on your device.", 12f, muted).apply {
                        setPadding(0, 0, 0, dp(8))
                    })
                    actionsCard.addView(actionBtn("Recheck Termux") {
                        launchAction { TermuxWhatsAppRuntimeManager.checkRuntime(activity) }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                !snap.runCommandGranted -> {
                    actionsCard.addView(txt("Grant JARVIS 'Run commands in Termux environment' permission and set allow-external-apps=true in ~/.termux/termux.properties.", 12f, muted).apply {
                        setPadding(0, 0, 0, dp(8))
                    })
                    actionsCard.addView(actionBtn("Recheck Permission") {
                        launchAction { TermuxWhatsAppRuntimeManager.checkRuntime(activity) }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                !snap.binariesInstalled -> {
                    actionsCard.addView(actionBtn("Install & Build WhatsApp MCP") {
                        launchAction {
                            val res = TermuxWhatsAppRuntimeManager.installOrRepair(activity)
                            res.onFailure { toast(it.message ?: "Install failed") }
                        }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                snap.state == WhatsAppRuntimeState.CONNECTED -> {
                    actionsCard.addView(actionBtn("Refresh & Verify") {
                        launchAction { TermuxWhatsAppRuntimeManager.checkRuntime(activity) }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                    actionsCard.addView(actionBtn("Reconnect Service", outlined = true) {
                        launchAction { TermuxWhatsAppRuntimeManager.reconnect(activity) }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                    actionsCard.addView(actionBtn("Disconnect (Keep Session)", outlined = true) {
                        launchAction { TermuxWhatsAppRuntimeManager.disconnect(activity, logoutAccount = false) }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                    actionsCard.addView(actionBtn("Unlink & Logout Account", danger = true) {
                        MaterialAlertDialogBuilder(activity)
                            .setTitle("Unlink WhatsApp?")
                            .setMessage("Removes this linked device from WhatsApp and clears local MCP access. Stored history remains in Termux.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Unlink") { _, _ ->
                                launchAction { TermuxWhatsAppRuntimeManager.disconnect(activity, logoutAccount = true) }
                            }
                            .show()
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                snap.sessionDbExists && snap.state != WhatsAppRuntimeState.SESSION_EXPIRED -> {
                    actionsCard.addView(actionBtn(if (snap.state == WhatsAppRuntimeState.RECONNECTING) "Force Reconnect" else "Connect Saved Session") {
                        launchAction { TermuxWhatsAppRuntimeManager.startServiceAndConnect(activity) }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                    actionsCard.addView(actionBtn("Re-Pair with QR Code", outlined = true) {
                        launchAction {
                            TermuxWhatsAppRuntimeManager.startPairingQr(activity).onFailure { toast(it.message ?: "QR pairing failed") }
                        }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                    actionsCard.addView(actionBtn("Pair with Phone Number", outlined = true) { renderPhonePairDialog() },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                else -> {
                    actionsCard.addView(actionBtn("Connect with QR Code") {
                        launchAction {
                            TermuxWhatsAppRuntimeManager.startPairingQr(activity).onFailure { toast(it.message ?: "QR pairing failed") }
                        }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                    actionsCard.addView(actionBtn("Pair with Phone Number", outlined = true) { renderPhonePairDialog() },
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                    actionsCard.addView(actionBtn("Refresh Status", outlined = true) {
                        launchAction { TermuxWhatsAppRuntimeManager.checkRuntime(activity) }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }
            content.addView(actionsCard)

            // Separate capability transparency card (Messaging vs Calling)
            val capCard = card()
            capCard.addView(txt("CAPABILITIES", 10.5f, muted, bold = true).apply {
                letterSpacing = 0.08f
                setPadding(0, 0, 0, dp(6))
            })
            listOf(
                Triple("WhatsApp Messaging", "Supported · 39 real MCP tools (read, FTS5 search, send, media, groups)", success),
                Triple("WhatsApp Voice & Video Calling", "Unsupported · Not exposed by edouard-claude/whatsapp-mcp v0.2.0", muted),
                Triple("JARVIS VoIP", "Not configured · Requires WebRTC SDK + TURN/signaling server", warning),
                Triple("Normal SIM Calling", "Android SDK permitted features only (no dual-sided call audio)", warning)
            ).forEach { (title, desc, col) ->
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                row.addView(View(activity).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) }
                }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
                row.addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(txt(title, 12.5f, primary, bold = true))
                    addView(txt(desc, 11f, muted))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                capCard.addView(row)
            }
            content.addView(capCard)

            // Battery optimization hint when active
            if (snap.batteryOptimized) {
                val batCard = card()
                batCard.addView(txt("Background Persistence Warning", 12.5f, warning, bold = true))
                batCard.addView(txt(TermuxWhatsAppRuntimeManager.oemBackgroundGuidance(), 11.5f, muted).apply {
                    setPadding(0, dp(3), 0, dp(8))
                })
                batCard.addView(actionBtn("Allow Unrestricted Battery", outlined = true) {
                    runCatching { activity.startActivity(TermuxWhatsAppRuntimeManager.batteryOptimizationIntent(activity)) }
                        .onFailure { toast("Open Android Settings → Apps → JARVIS → Battery.") }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                content.addView(batCard)
            }

            // Expandable diagnostics
            val diagToggle = actionBtn(if (showDiagnostics) "Hide Diagnostics ▴" else "Runtime Diagnostics ▾", outlined = true) {
                showDiagnostics = !showDiagnostics
                render(TermuxWhatsAppRuntimeManager.state.value)
            }
            content.addView(diagToggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
            if (showDiagnostics) {
                val diagCard = card()
                diagCard.addView(txt(
                    buildString {
                        appendLine("Termux installed: ${snap.termuxInstalled}")
                        appendLine("RUN_COMMAND permission: ${snap.runCommandGranted}")
                        appendLine("Termux:Boot installed: ${snap.termuxBootInstalled}")
                        appendLine("Architecture: ${snap.architecture}")
                        appendLine("Binaries built: ${snap.binariesInstalled}")
                        appendLine("Supervisor active: ${snap.supervisorRunning}")
                        appendLine("MCP /health (127.0.0.1:${snap.servicePort}): ${snap.mcpHealthy}")
                        appendLine("WhatsApp bridge alive: ${snap.bridgeAlive}")
                        appendLine("Saved session DB: ${snap.sessionDbExists}")
                        appendLine("Battery optimized (risk): ${snap.batteryOptimized}")
                        append("Notice: Unofficial WhatsApp Web client (MIT + whatsmeow MPL-2.0). Keep primary phone online periodically.")
                    },
                    11.5f,
                    muted,
                    mono = true
                ))
                if (snap.diagnosticsLog.isNotBlank()) {
                    diagCard.addView(txt("\n--- Recent Output (scrubbed) ---\n${snap.diagnosticsLog}", 10.5f, muted, mono = true))
                }
                if (snap.termuxInstalled && snap.runCommandGranted) {
                    diagCard.addView(actionBtn("Repair / Rebuild Binaries", outlined = true) {
                        launchAction { TermuxWhatsAppRuntimeManager.installOrRepair(activity) }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
                }
                content.addView(diagCard)
            }

            // Unofficial disclaimer
            content.addView(
                txt(
                    "Unofficial integration powered by edouard-claude/whatsapp-mcp (MIT) & whatsmeow (MPL-2.0). " +
                        "Not official Meta/WhatsApp API. Sessions and databases stay inside your device's Termux storage; " +
                        "automated or bulk messaging may risk account restrictions.",
                    10.5f,
                    muted
                ).apply { setPadding(dp(4), dp(2), dp(4), dp(4)) }
            )
        }

        collectorJob = activity.lifecycleScope.launch {
            TermuxWhatsAppRuntimeManager.state.collect { snap ->
                render(snap)
            }
        }
        dialog.setOnDismissListener {
            collectorJob?.cancel()
            actionJob?.cancel()
        }
        dialog.show()
        // Run live runtime probe asynchronously whenever sheet opens.
        launchAction { TermuxWhatsAppRuntimeManager.checkRuntime(activity) }
    }

    private fun generateQrBitmap(payload: String, sizePx: Int): Bitmap {
        val hints = mapOf(EncodeHintType.MARGIN to 1)
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val offset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
    }
}
