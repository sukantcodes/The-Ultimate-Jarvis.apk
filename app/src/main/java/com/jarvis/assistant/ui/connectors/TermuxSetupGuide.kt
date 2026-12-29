package com.jarvis.assistant.ui.connectors

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.google.android.material.button.MaterialButton
import com.jarvis.assistant.R
import com.jarvis.assistant.comm.whatsapp.WhatsAppRuntimeSnapshot
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.common.ApiKeyLinks
import com.jarvis.assistant.util.ThemeManager

/**
 * Reusable step-by-step Termux setup guide with direct blue `Download app ↗` links
 * (F-Droid and GitHub Releases) and 1-tap copyable shell command blocks.
 *
 * Used by WhatsApp MCP, Custom/Local Termux MCPs, and OpenCode Local Termux runtime.
 */
object TermuxSetupGuide {

    enum class Mode {
        WHATSAPP_MCP,
        GENERIC_MCP,
        OPENCODE_LOCAL
    }

    const val CMD_ALLOW_EXTERNAL_APPS =
        "pkg update -y && pkg upgrade -y && mkdir -p ~/.termux && (grep -qxF 'allow-external-apps=true' ~/.termux/termux.properties 2>/dev/null || echo 'allow-external-apps=true' >> ~/.termux/termux.properties) && termux-reload-settings"

    const val CMD_SWITCH_ENGINE = "jpkg engine termux"

    const val CMD_WHATSAPP_DEPS =
        "pkg install -y git golang rust protobuf clang make pkg-config curl util-linux coreutils"

    val CMD_WHATSAPP_HEALTH =
        "curl -fsS http://127.0.0.1:${WhatsAppRuntimeSnapshot.DEFAULT_PORT}/health"

    const val CMD_MCP_RUNTIME_DEPS =
        "pkg install -y nodejs-lts python git curl"

    const val CMD_OPENCODE_CHECK =
        "pkg install -y nodejs-lts git && which node npm git"

    fun buildGuideView(context: Context, mode: Mode): LinearLayout {
        val dp = { v: Int -> (v * context.resources.displayMetrics.density).toInt() }
        val primary = ChatThemeColors.textPrimary(context)
        val muted = ChatThemeColors.textSecondary(context)
        val accent = ThemeManager.getThemeAccentColor()
        val cardBg = ChatThemeColors.attr(context, R.attr.themeCardBg, ColorUtils.setAlphaComponent(primary, 14))
        val border = ChatThemeColors.attr(context, R.attr.themeCardBorder, ColorUtils.setAlphaComponent(accent, 80))

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = border,
                fillColor = cardBg,
                cornerRadiusDp = 16f,
                strokeWidthDp = 1f,
                context = context
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }

            val title = when (mode) {
                Mode.WHATSAPP_MCP -> "Step-by-Step Termux & WhatsApp MCP Setup"
                Mode.GENERIC_MCP -> "Step-by-Step Termux Setup for Local MCPs"
                Mode.OPENCODE_LOCAL -> "Step-by-Step Termux Setup for Local OpenCode"
            }
            addView(stepTitle(context, title, primary, 14f))

            // Step 1: Download & install Termux (F-Droid / GitHub) with blue "Download app ↗" links
            addView(stepHeader(context, "1. Install Termux (avoid outdated Play Store build)", primary))
            addView(stepBody(context, "Install Termux from F-Droid or official GitHub Releases, then open it once to finish bootstrapping:", muted))
            addView(ApiKeyLinks.createLinkView(context, "Download app (F-Droid) ↗", ApiKeyLinks.TERMUX_FDROID))
            addView(ApiKeyLinks.createLinkView(context, "Download app (GitHub Releases) ↗", ApiKeyLinks.TERMUX_GITHUB))

            // Step 2: Update packages + enable external app commands
            addView(stepHeader(context, "2. Run inside Termux (enables JARVIS connection)", primary))
            addView(stepBody(context, "Copy and paste this command into Termux, then press Enter:", muted))
            addView(copyableCommandBox(context, CMD_ALLOW_EXTERNAL_APPS, primary, accent, border))

            // Step 3: Grant RUN_COMMAND permission
            addView(stepHeader(context, "3. Grant JARVIS the Termux permission", primary))
            addView(stepBody(context, "Allow 'Run commands in Termux environment' in Android App Info → Permissions.", muted))
            addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Open JARVIS App Permissions ↗"
                isAllCaps = false
                minimumHeight = dp(48)
                setTextColor(ApiKeyLinks.linkColor(context))
                setOnClickListener { openAppSettings(context) }
            }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(4); bottomMargin = dp(6) })

            // Step 4: Switch JARVIS Terminal backend to Termux
            addView(stepHeader(context, "4. Switch JARVIS Terminal to Termux", primary))
            addView(stepBody(context, "Open JARVIS Terminal and run:", muted))
            addView(copyableCommandBox(context, CMD_SWITCH_ENGINE, primary, accent, border))

            // Step 5: Mode-specific commands
            when (mode) {
                Mode.WHATSAPP_MCP -> {
                    addView(stepHeader(context, "5. Connect & auto-download pre-built binaries (~15–45s)", primary))
                    addView(stepBody(context, "Tapping 'Connect (Install & Pair QR)' downloads SHA-256 verified Android binaries and launches the WhatsApp QR code automatically — Go & Rust are NOT required. Only run this optional command if you want a local source-build fallback:", muted))
                    addView(copyableCommandBox(context, CMD_WHATSAPP_DEPS, primary, accent, border))
                    addView(stepHeader(context, "6. Verify WhatsApp MCP health & reboot persistence", primary))
                    addView(copyableCommandBox(context, CMD_WHATSAPP_HEALTH, primary, accent, border))
                    addView(stepBody(context, "Optional for automatic start after phone reboot:", muted))
                    addView(ApiKeyLinks.createLinkView(context, "Download app (Termux:Boot on F-Droid) ↗", ApiKeyLinks.TERMUX_BOOT_FDROID))
                }
                Mode.GENERIC_MCP -> {
                    addView(stepHeader(context, "5. Install Node.js, Python & Git for local MCPs", primary))
                    addView(copyableCommandBox(context, CMD_MCP_RUNTIME_DEPS, primary, accent, border))
                    addView(stepBody(context, "Start your local HTTP MCP server on 127.0.0.1 (for example port 3000), then add http://127.0.0.1:3000/mcp in Add MCP Server.", muted))
                    addView(copyableCommandBox(context, "npx -y @modelcontextprotocol/server-filesystem ~/storage/shared", primary, accent, border))
                    addView(ApiKeyLinks.createLinkView(context, "MCP Setup Docs ↗", ApiKeyLinks.MCP_DOCS))
                }
                Mode.OPENCODE_LOCAL -> {
                    addView(stepHeader(context, "5. Install Node.js & Git for local OpenCode", primary))
                    addView(copyableCommandBox(context, CMD_OPENCODE_CHECK, primary, accent, border))
                }
            }
        }
    }

    private fun copyableCommandBox(
        context: Context,
        command: String,
        primary: Int,
        accent: Int,
        border: Int
    ): LinearLayout {
        val dp = { v: Int -> (v * context.resources.displayMetrics.density).toInt() }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(ColorUtils.setAlphaComponent(accent, 14))
                setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(border, 95))
            }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(4)
                bottomMargin = dp(6)
            }
            val codeScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(TextView(context).apply {
                    text = command
                    textSize = 11.5f
                    typeface = Typeface.MONOSPACE
                    setTextColor(primary)
                    setTextIsSelectable(true)
                    setPadding(dp(2), dp(6), dp(8), dp(6))
                })
            }
            addView(codeScroll, LinearLayout.LayoutParams(0, -2, 1f))
            addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Copy"
                isAllCaps = false
                textSize = 11.5f
                minimumWidth = dp(56)
                minimumHeight = dp(48)
                setPadding(dp(10), 0, dp(10), 0)
                setTextColor(accent)
                contentDescription = "Copy command"
                setOnClickListener {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Termux command", command))
                    Toast.makeText(context, "Command copied to clipboard", Toast.LENGTH_SHORT).show()
                }
            }, LinearLayout.LayoutParams(-2, dp(48)))
        }
    }

    private fun openAppSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { Toast.makeText(context, "Open Android Settings → Apps → JARVIS → Permissions.", Toast.LENGTH_LONG).show() }
    }

    private fun stepTitle(context: Context, text: String, color: Int, sizeSp: Float) = TextView(context).apply {
        val dp = { v: Int -> (v * context.resources.displayMetrics.density).toInt() }
        this.text = text
        textSize = sizeSp
        typeface = Typeface.create(typeface, Typeface.BOLD)
        setTextColor(color)
        setPadding(0, 0, 0, dp(6))
    }

    private fun stepHeader(context: Context, text: String, color: Int) = TextView(context).apply {
        val dp = { v: Int -> (v * context.resources.displayMetrics.density).toInt() }
        this.text = text
        textSize = 12.5f
        typeface = Typeface.create(typeface, Typeface.BOLD)
        setTextColor(color)
        setPadding(0, dp(8), 0, dp(2))
    }

    private fun stepBody(context: Context, text: String, color: Int) = TextView(context).apply {
        this.text = text
        textSize = 11.5f
        setTextColor(color)
    }
}
