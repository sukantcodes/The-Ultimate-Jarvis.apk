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
 * Flat helper architecture avoids deeply nested local closures during Kotlin JVM codegen.
 * Strictly zero static hex colors (QR quiet zone/modules use ISO white/black only),
 * zero manual token/JSON pasting, real ZXing QR rendering, honest 12-state status,
 * and clear separation of Messaging vs Calling capabilities.
 */
object WhatsAppMcpSheet {

    private class SheetUi(
        val activity: AppCompatActivity,
        val dialog: BottomSheetDialog,
        val content: LinearLayout,
        val onChanged: () -> Unit
    ) {
        val sheetBg: Int = ChatThemeColors.sheetSurfaceColor(activity)
        val accent: Int = ChatThemeColors.accent(activity)
        val primary: Int = ChatThemeColors.textPrimary(activity)
        val muted: Int = ChatThemeColors.textSecondary(activity)
        val subtle: Int = ChatThemeColors.sheetSubtleFillColor(activity)
        val border: Int = ChatThemeColors.cardBorder(activity)
        val success: Int = ChatThemeColors.success(activity)
        val warning: Int = ChatThemeColors.warning(activity)
        val error: Int = ChatThemeColors.error(activity)
        val density: Float = activity.resources.displayMetrics.density

        var collectorJob: Job? = null
        var actionJob: Job? = null
        var showDiagnostics: Boolean = false
        var lastQrRendered: String? = null
        var qrBitmapCache: Bitmap? = null

        fun dp(v: Int): Int = (v * density).toInt()
        fun alive(): Boolean = !activity.isDestroyed && !activity.isFinishing && dialog.isShowing
        fun toast(msg: String) {
            if (alive()) Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
        }

        fun launchAction(block: suspend () -> Unit) {
            actionJob?.cancel()
            actionJob = activity.lifecycleScope.launch {
                block()
                if (alive()) onChanged()
            }
        }
    }

    fun show(
        activity: AppCompatActivity,
        @Suppress("UNUSED_PARAMETER") initialStatus: JcieApiClient.StatusSnapshot? = null,
        onChanged: () -> Unit
    ) {
        val dialog = BottomSheetDialog(activity)
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val ui = SheetUi(activity, dialog, content, onChanged)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(22))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(
                    ui.dp(24).toFloat(), ui.dp(24).toFloat(),
                    ui.dp(24).toFloat(), ui.dp(24).toFloat(),
                    0f, 0f, 0f, 0f
                )
                setColor(ui.sheetBg)
                setStroke(ui.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(ui.border, 90))
            }
        }

        root.addView(
            View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = ui.dp(2).toFloat()
                    setColor(ColorUtils.setAlphaComponent(ui.muted, 95))
                }
            },
            LinearLayout.LayoutParams(ui.dp(40), ui.dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = ui.dp(14)
            }
        )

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

        ui.collectorJob = activity.lifecycleScope.launch {
            TermuxWhatsAppRuntimeManager.state.collect { snap -> render(ui, snap) }
        }
        dialog.setOnDismissListener {
            ui.collectorJob?.cancel()
            ui.actionJob?.cancel()
        }
        dialog.show()
        ui.launchAction { TermuxWhatsAppRuntimeManager.checkRuntime(activity) }
    }

    private fun render(ui: SheetUi, snap: WhatsAppRuntimeSnapshot) {
        if (!ui.alive()) return
        val content = ui.content
        content.removeAllViews()
        val stColor = stateColor(ui, snap.state)

        content.addView(buildHeader(ui, snap, stColor))
        content.addView(buildStatusCard(ui, snap, stColor))
        buildQrCard(ui, snap)?.let(content::addView)
        buildPairCodeCard(ui, snap)?.let(content::addView)
        content.addView(buildActionsCard(ui, snap))
        content.addView(buildCapabilitiesCard(ui))
        buildBatteryCard(ui, snap)?.let(content::addView)
        addDiagnosticsSection(ui, content, snap)

        content.addView(
            makeText(
                ui,
                "Unofficial integration powered by edouard-claude/whatsapp-mcp (MIT) & whatsmeow (MPL-2.0). " +
                    "Not official Meta/WhatsApp API. Sessions and databases stay inside your device's Termux storage; " +
                    "automated or bulk messaging may risk account restrictions.",
                10.5f,
                ui.muted
            ).apply { setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(4)) }
        )
    }

    private fun buildHeader(ui: SheetUi, snap: WhatsAppRuntimeSnapshot, stColor: Int): View {
        val header = LinearLayout(ui.activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, ui.dp(12))
        }
        val iconFrame = FrameLayout(ui.activity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = ui.dp(14).toFloat()
                setColor(ui.subtle)
                setStroke(ui.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(ui.accent, 65))
            }
            val pad = ui.dp(9)
            setPadding(pad, pad, pad, pad)
            addView(ImageView(ui.activity).apply {
                setImageResource(R.drawable.ic_conn_whatsapp)
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }
        header.addView(iconFrame, LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)))
        header.addView(
            LinearLayout(ui.activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(12), 0, ui.dp(8), 0)
                addView(makeText(ui, "WhatsApp MCP", 18f, ui.primary, bold = true))
                addView(makeText(ui, "edouard-claude/whatsapp-mcp v${snap.upstreamVersion} · Termux", 11.5f, ui.muted))
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        header.addView(makePill(ui, snap.state.label, stColor))
        return header
    }

    private fun buildStatusCard(ui: SheetUi, snap: WhatsAppRuntimeSnapshot, stColor: Int): View {
        val card = makeCard(ui)
        val row = LinearLayout(ui.activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (snap.state.isBusy) {
            row.addView(
                ProgressBar(ui.activity).apply { indeterminateTintList = ColorStateList.valueOf(stColor) },
                LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)).apply { marginEnd = ui.dp(10) }
            )
        }
        row.addView(
            makeText(ui, snap.statusDetail, 13f, ui.primary),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        card.addView(row)
        if (!snap.accountJid.isNullOrBlank()) {
            card.addView(makeText(ui, "Account: ${snap.accountAlias} (${snap.accountJid})", 11.5f, ui.muted, mono = true).apply {
                setPadding(0, ui.dp(6), 0, 0)
            })
        }
        snap.lastConnectedAtMs?.let { ts ->
            val fmt = SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(ts))
            card.addView(makeText(ui, "Last verified: $fmt · ${snap.discoveredToolCount} tools", 11.5f, ui.muted).apply {
                setPadding(0, ui.dp(2), 0, 0)
            })
        }
        if (!snap.lastError.isNullOrBlank() && snap.state == WhatsAppRuntimeState.RUNTIME_ERROR) {
            card.addView(makeText(ui, "Code: ${snap.lastError}", 11f, ui.error, mono = true).apply {
                setPadding(0, ui.dp(4), 0, 0)
            })
        }
        return card
    }

    private fun buildQrCard(ui: SheetUi, snap: WhatsAppRuntimeSnapshot): View? {
        val qrPayload = snap.qrPayload?.takeIf { it.isNotBlank() } ?: return null
        val card = makeCard(ui).apply { gravity = Gravity.CENTER_HORIZONTAL }
        card.addView(makeText(ui, "Scan with WhatsApp → Linked Devices", 14f, ui.primary, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, ui.dp(8))
        })
        val qrSizePx = minOf((ui.activity.resources.displayMetrics.widthPixels * 0.62f).toInt(), ui.dp(260))
        val qrView = ImageView(ui.activity).apply {
            contentDescription = "WhatsApp pairing QR code"
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = ui.dp(14).toFloat()
                setColor(Color.WHITE) // Quiet zone required by QR scanners in dark themes.
            }
        }
        card.addView(qrView, LinearLayout.LayoutParams(qrSizePx, qrSizePx).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })
        if (qrPayload == ui.lastQrRendered && ui.qrBitmapCache != null) {
            qrView.setImageBitmap(ui.qrBitmapCache)
        } else {
            ui.activity.lifecycleScope.launch {
                val bmp = withContext(Dispatchers.Default) {
                    runCatching { generateQrBitmap(qrPayload, qrSizePx) }.getOrNull()
                }
                if (bmp != null && ui.alive()) {
                    ui.lastQrRendered = qrPayload
                    ui.qrBitmapCache = bmp
                    qrView.setImageBitmap(bmp)
                }
            }
        }
        card.addView(makeText(ui, "QR refreshes automatically when WhatsApp rotates it.", 11f, ui.muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, ui.dp(8), 0, ui.dp(6))
        })
        card.addView(
            makeActionButton(ui, "Cancel Pairing", outlined = true) { TermuxWhatsAppRuntimeManager.cancelActivePairing() },
            matchWrapParams(0)
        )
        return card
    }

    private fun buildPairCodeCard(ui: SheetUi, snap: WhatsAppRuntimeSnapshot): View? {
        val pairCode = snap.pairCode?.takeIf { it.isNotBlank() } ?: return null
        return makeCard(ui).apply {
            addView(makeText(ui, "Enter This Pairing Code in WhatsApp", 13.5f, ui.primary, bold = true).apply {
                gravity = Gravity.CENTER
            })
            addView(makeText(ui, pairCode, 28f, ui.accent, bold = true, mono = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, ui.dp(10), 0, ui.dp(6))
            })
            addView(makeText(ui, "WhatsApp → Linked Devices → Link a Device → Link with phone number instead.", 11.5f, ui.muted).apply {
                gravity = Gravity.CENTER
            })
        }
    }

    private fun buildActionsCard(ui: SheetUi, snap: WhatsAppRuntimeSnapshot): View {
        val card = makeCard(ui)
        val gap = ui.dp(8)
        when {
            !snap.termuxInstalled -> {
                card.addView(makeText(ui, "JARVIS uses its Termux environment to run WhatsApp MCP locally on your device.", 12f, ui.muted).apply {
                    setPadding(0, 0, 0, gap)
                })
                card.addView(makeActionButton(ui, "Recheck Termux") {
                    ui.launchAction { TermuxWhatsAppRuntimeManager.checkRuntime(ui.activity) }
                }, matchWrapParams(0))
            }
            !snap.runCommandGranted -> {
                card.addView(makeText(ui, "Grant JARVIS 'Run commands in Termux environment' permission and set allow-external-apps=true in ~/.termux/termux.properties.", 12f, ui.muted).apply {
                    setPadding(0, 0, 0, gap)
                })
                card.addView(makeActionButton(ui, "Recheck Permission") {
                    ui.launchAction { TermuxWhatsAppRuntimeManager.checkRuntime(ui.activity) }
                }, matchWrapParams(0))
            }
            !snap.binariesInstalled -> {
                card.addView(makeActionButton(ui, "Install & Build WhatsApp MCP") {
                    ui.launchAction {
                        TermuxWhatsAppRuntimeManager.installOrRepair(ui.activity)
                            .onFailure { ui.toast(it.message ?: "Install failed") }
                    }
                }, matchWrapParams(0))
            }
            snap.state == WhatsAppRuntimeState.CONNECTED -> {
                card.addView(makeActionButton(ui, "Refresh & Verify") {
                    ui.launchAction { TermuxWhatsAppRuntimeManager.checkRuntime(ui.activity) }
                }, matchWrapParams(gap))
                card.addView(makeActionButton(ui, "Reconnect Service", outlined = true) {
                    ui.launchAction { TermuxWhatsAppRuntimeManager.reconnect(ui.activity) }
                }, matchWrapParams(gap))
                card.addView(makeActionButton(ui, "Disconnect (Keep Session)", outlined = true) {
                    ui.launchAction { TermuxWhatsAppRuntimeManager.disconnect(ui.activity, logoutAccount = false) }
                }, matchWrapParams(gap))
                card.addView(makeActionButton(ui, "Unlink & Logout Account", danger = true) {
                    confirmUnlink(ui)
                }, matchWrapParams(0))
            }
            snap.sessionDbExists && snap.state != WhatsAppRuntimeState.SESSION_EXPIRED -> {
                val label = if (snap.state == WhatsAppRuntimeState.RECONNECTING) "Force Reconnect" else "Connect Saved Session"
                card.addView(makeActionButton(ui, label) {
                    ui.launchAction { TermuxWhatsAppRuntimeManager.startServiceAndConnect(ui.activity) }
                }, matchWrapParams(gap))
                card.addView(makeActionButton(ui, "Re-Pair with QR Code", outlined = true) {
                    ui.launchAction {
                        TermuxWhatsAppRuntimeManager.startPairingQr(ui.activity)
                            .onFailure { ui.toast(it.message ?: "QR pairing failed") }
                    }
                }, matchWrapParams(gap))
                card.addView(makeActionButton(ui, "Pair with Phone Number", outlined = true) {
                    showPhonePairDialog(ui)
                }, matchWrapParams(0))
            }
            else -> {
                card.addView(makeActionButton(ui, "Connect with QR Code") {
                    ui.launchAction {
                        TermuxWhatsAppRuntimeManager.startPairingQr(ui.activity)
                            .onFailure { ui.toast(it.message ?: "QR pairing failed") }
                    }
                }, matchWrapParams(gap))
                card.addView(makeActionButton(ui, "Pair with Phone Number", outlined = true) {
                    showPhonePairDialog(ui)
                }, matchWrapParams(gap))
                card.addView(makeActionButton(ui, "Refresh Status", outlined = true) {
                    ui.launchAction { TermuxWhatsAppRuntimeManager.checkRuntime(ui.activity) }
                }, matchWrapParams(0))
            }
        }
        return card
    }

    private fun confirmUnlink(ui: SheetUi) {
        MaterialAlertDialogBuilder(ui.activity)
            .setTitle("Unlink WhatsApp?")
            .setMessage("Removes this linked device from WhatsApp and clears local MCP access. Stored history remains in Termux.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Unlink") { _, _ ->
                ui.launchAction { TermuxWhatsAppRuntimeManager.disconnect(ui.activity, logoutAccount = true) }
            }
            .show()
    }

    private fun buildCapabilitiesCard(ui: SheetUi): View {
        val card = makeCard(ui)
        card.addView(makeText(ui, "CAPABILITIES", 10.5f, ui.muted, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(0, 0, 0, ui.dp(6))
        })
        val rows = listOf(
            Triple("WhatsApp Messaging", "Supported · 39 real MCP tools (read, FTS5 search, send, media, groups)", ui.success),
            Triple("WhatsApp Voice & Video Calling", "Unsupported · Not exposed by edouard-claude/whatsapp-mcp v0.2.0", ui.muted),
            Triple("JARVIS VoIP", "Not configured · Requires WebRTC SDK + TURN/signaling server", ui.warning),
            Triple("Normal SIM Calling", "Android SDK permitted features only (no dual-sided call audio)", ui.warning)
        )
        rows.forEach { (title, desc, col) ->
            val row = LinearLayout(ui.activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, ui.dp(4), 0, ui.dp(4))
            }
            row.addView(View(ui.activity).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(col) }
            }, LinearLayout.LayoutParams(ui.dp(7), ui.dp(7)).apply { marginEnd = ui.dp(8) })
            row.addView(LinearLayout(ui.activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(makeText(ui, title, 12.5f, ui.primary, bold = true))
                addView(makeText(ui, desc, 11f, ui.muted))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(row)
        }
        return card
    }

    private fun buildBatteryCard(ui: SheetUi, snap: WhatsAppRuntimeSnapshot): View? {
        if (!snap.batteryOptimized) return null
        return makeCard(ui).apply {
            addView(makeText(ui, "Background Persistence Warning", 12.5f, ui.warning, bold = true))
            addView(makeText(ui, TermuxWhatsAppRuntimeManager.oemBackgroundGuidance(), 11.5f, ui.muted).apply {
                setPadding(0, ui.dp(3), 0, ui.dp(8))
            })
            addView(makeActionButton(ui, "Allow Unrestricted Battery", outlined = true) {
                runCatching { ui.activity.startActivity(TermuxWhatsAppRuntimeManager.batteryOptimizationIntent(ui.activity)) }
                    .onFailure { ui.toast("Open Android Settings → Apps → JARVIS → Battery.") }
            }, matchWrapParams(0))
        }
    }

    private fun addDiagnosticsSection(ui: SheetUi, content: LinearLayout, snap: WhatsAppRuntimeSnapshot) {
        val toggleLabel = if (ui.showDiagnostics) "Hide Diagnostics ▴" else "Runtime Diagnostics ▾"
        content.addView(
            makeActionButton(ui, toggleLabel, outlined = true) {
                ui.showDiagnostics = !ui.showDiagnostics
                render(ui, TermuxWhatsAppRuntimeManager.state.value)
            },
            matchWrapParams(ui.dp(8))
        )
        if (!ui.showDiagnostics) return
        val diagCard = makeCard(ui)
        val summary = buildString {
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
        }
        diagCard.addView(makeText(ui, summary, 11.5f, ui.muted, mono = true))
        if (snap.diagnosticsLog.isNotBlank()) {
            diagCard.addView(makeText(ui, "\n--- Recent Output (scrubbed) ---\n${snap.diagnosticsLog}", 10.5f, ui.muted, mono = true))
        }
        if (snap.termuxInstalled && snap.runCommandGranted) {
            diagCard.addView(
                makeActionButton(ui, "Repair / Rebuild Binaries", outlined = true) {
                    ui.launchAction { TermuxWhatsAppRuntimeManager.installOrRepair(ui.activity) }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = ui.dp(8)
                }
            )
        }
        content.addView(diagCard)
    }

    private fun showPhonePairDialog(ui: SheetUi) {
        val input = UiKit.input(ui.activity, "e.g. 919876543210").apply {
            inputType = InputType.TYPE_CLASS_PHONE
            minHeight = ui.dp(48)
        }
        val wrap = LinearLayout(ui.activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(4))
            addView(makeText(ui, "Enter your full WhatsApp number in international digits without + or leading 0.", 12.5f, ui.muted).apply {
                setPadding(0, 0, 0, ui.dp(10))
            })
            addView(input)
        }
        val ad = MaterialAlertDialogBuilder(ui.activity)
            .setTitle("Pair with Phone Number")
            .setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Get 8-Char Code", null)
            .create()
        ad.setOnShowListener {
            ad.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val digits = input.text?.toString().orEmpty()
                ad.dismiss()
                ui.launchAction {
                    TermuxWhatsAppRuntimeManager.startPairingCode(ui.activity, digits)
                        .onFailure { ui.toast(it.message ?: "Pairing failed") }
                }
            }
        }
        ad.show()
    }

    private fun makeCard(ui: SheetUi): LinearLayout = LinearLayout(ui.activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = ui.dp(16).toFloat()
            setColor(ui.subtle)
            setStroke(ui.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(ui.border, 70))
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = ui.dp(10)
        }
    }

    private fun makeText(
        ui: SheetUi,
        value: String,
        sizeSp: Float,
        color: Int = ui.primary,
        bold: Boolean = false,
        mono: Boolean = false
    ): TextView = TextView(ui.activity).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = when {
            mono -> JarvisFonts.mono
            bold -> JarvisFonts.semibold
            else -> JarvisFonts.regular
        }
    }

    private fun makePill(ui: SheetUi, label: String, color: Int): TextView = TextView(ui.activity).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = JarvisFonts.semibold
        setTextColor(ChatThemeColors.readableInkOverTint(ui.activity, color, 0.14f))
        setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = ui.dp(10).toFloat()
            setColor(ColorUtils.setAlphaComponent(color, 28))
            setStroke(ui.dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(color, 95))
        }
    }

    private fun makeActionButton(
        ui: SheetUi,
        label: String,
        outlined: Boolean = false,
        danger: Boolean = false,
        onClick: () -> Unit
    ): TextView {
        val tone = if (danger) ui.error else ui.accent
        return TextView(ui.activity).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = JarvisFonts.semibold
            gravity = Gravity.CENTER
            minHeight = ui.dp(48)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
            setTextColor(
                when {
                    danger -> ui.error
                    outlined -> ui.primary
                    else -> ChatThemeColors.onAccent(ui.activity, ui.accent)
                }
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = ui.dp(14).toFloat()
                setColor(
                    when {
                        danger -> ColorUtils.setAlphaComponent(ui.error, 20)
                        outlined -> ColorUtils.setAlphaComponent(ui.primary, 12)
                        else -> tone
                    }
                )
                setStroke(
                    ui.dp(1).coerceAtLeast(1),
                    if (outlined) ColorUtils.setAlphaComponent(ui.border, 120) else ColorUtils.setAlphaComponent(tone, 140)
                )
            }
            isClickable = true
            isFocusable = true
            LiquidMotion.pressFeel(this)
            setOnClickListener { onClick() }
        }
    }

    private fun matchWrapParams(bottomMarginPx: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = bottomMarginPx
        }

    private fun stateColor(ui: SheetUi, state: WhatsAppRuntimeState): Int = when (state) {
        WhatsAppRuntimeState.CONNECTED -> ui.success
        WhatsAppRuntimeState.AWAITING_PAIRING,
        WhatsAppRuntimeState.PAIRING,
        WhatsAppRuntimeState.RECONNECTING,
        WhatsAppRuntimeState.INSTALLING_DEPENDENCIES -> ui.warning
        WhatsAppRuntimeState.STARTING_BRIDGE,
        WhatsAppRuntimeState.STARTING_MCP_SERVER,
        WhatsAppRuntimeState.CHECKING_RUNTIME -> ui.accent
        WhatsAppRuntimeState.SESSION_EXPIRED,
        WhatsAppRuntimeState.RUNTIME_ERROR -> ui.error
        WhatsAppRuntimeState.NOT_INSTALLED,
        WhatsAppRuntimeState.DISCONNECTED -> ui.muted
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
