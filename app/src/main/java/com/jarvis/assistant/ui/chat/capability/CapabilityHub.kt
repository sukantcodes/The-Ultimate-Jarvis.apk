package com.jarvis.assistant.ui.chat.capability

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jarvis.assistant.skills.SkillStore
import com.jarvis.assistant.tools.ToolRuntime
import com.jarvis.assistant.tools.mcp.McpConfigStore
import com.jarvis.assistant.tools.mcp.McpRuntime
import com.jarvis.assistant.tools.mcp.McpState
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.skills.SkillStoreActivity
import com.jarvis.assistant.ui.chat.ChatboxTools
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * The ChatBox Capability Hub: the single surface behind the composer chip that shows, live and honestly,
 * what JARVIS can do in this conversation - agent backends, installed skills, native tool groups and MCP
 * connections - and lets the person switch agent, open the skill store, or wire up an MCP server inline.
 *
 * It replaces the old plain "TOOLS" text popup. Every row reflects real state; nothing is shown as
 * available unless its executor is wired.
 */
object CapabilityHub {

    fun show(
        context: Context,
        input: EditText,
        turns: List<com.jarvis.assistant.data.model.ChatTurn>,
        onAgentChanged: (String) -> Unit,
        onExportFormat: ((ChatboxTools.ExportFormat, String) -> Unit)? = null
    ) {
        val sheet = BottomSheetDialog(context, com.jarvis.assistant.R.style.ThemeOverlay_Jarvis_MaterialDialog)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 18), dp(context, 10), dp(context, 18), dp(context, 20))
        }
        sheet.setContentView(root)
        ChatThemeColors.applyBottomSheetSurface(sheet, root)
        render(context, root, input, turns, sheet, onAgentChanged, onExportFormat)
        // A server may finish connecting while the sheet is open; keep every row honest by re-rendering on change.
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
        val job = scope.launch {
            McpState.flow.drop(1).collect {
                if (sheet.isShowing) render(context, root, input, turns, sheet, onAgentChanged, onExportFormat)
            }
        }
        sheet.setOnDismissListener { job.cancel() }
        sheet.show()
    }

    private fun render(
        context: Context,
        root: LinearLayout,
        input: EditText,
        turns: List<com.jarvis.assistant.data.model.ChatTurn>,
        sheet: BottomSheetDialog,
        onAgentChanged: (String) -> Unit,
        onExportFormat: ((ChatboxTools.ExportFormat, String) -> Unit)?
    ) {
        root.removeAllViews()
        val accent = ChatThemeColors.accent(context)
        val muted = ChatThemeColors.textMuted(context)
        val primary = ChatThemeColors.textPrimary(context)

        // Grabber + title
        root.addView(TextView(context).apply {
            text = "  "
            height = dp(context, 4)
            background = ChatThemeColors.cardDrawable(context, ColorUtils.setAlphaComponent(primary, 60), Color.TRANSPARENT, 2f, 0f)
        }, LinearLayout.LayoutParams(dp(context, 42), dp(context, 4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(context, 14)
        })
        root.addView(title(context, "Capabilities", primary))
        root.addView(sectionLabel(context, CapabilityCatalog.summary(context), accent))

        // ---- Agents --------------------------------------------------------------------------------------
        root.addView(sectionLabel(context, "AGENT", muted))
        val snap = CapabilityCatalog.snapshot(context)
        for (agent in snap.agents) {
            val active = agent.id == snap.activeAgentId
            root.addView(row(
                context,
                glyph = if (agent.id == "jarvis") "◉" else "◇",
                title = agent.label,
                subtitle = agent.role,
                trailing = if (active) "ACTIVE" else "USE",
                highlighted = active
            ) {
                CapabilityCatalog.setActiveAgent(context, agent.id)
                onAgentChanged(agent.id)
                render(context, root, input, turns, sheet, onAgentChanged, onExportFormat)
                Toast.makeText(context, "${agent.label} selected", Toast.LENGTH_SHORT).show()
            })
        }

        // ---- Skills --------------------------------------------------------------------------------------
        root.addView(sectionLabel(context, "SKILLS", muted))
        if (snap.skills.isEmpty()) {
            root.addView(row(context, "✦", "No skills enabled", "Open the Skill Store to install playbooks", "OPEN", false) {
                openSkills(context)
            })
        } else {
            for (name in snap.skills.take(5)) {
                root.addView(row(context, "✦", name, "Available to the model as use_skill", "", false) {
                    input.setText("Use the $name skill and follow its steps.")
                    input.setSelection(input.text.length)
                    sheet.dismiss()
                })
            }
            root.addView(row(context, "＋", "Manage skills", "${snap.skills.size} enabled", "OPEN", false) { openSkills(context) })
        }

        // ---- Native tools -------------------------------------------------------------------------------
        root.addView(sectionLabel(context, "TOOLS", muted))
        root.addView(row(
            context, "⚙",
            "Native toolset",
            "${snap.nativeToolCount} tools · files, web, terminal, memory, phone, agents",
            "", false
        ) {})

        // ---- MCP -----------------------------------------------------------------------------------------
        root.addView(sectionLabel(context, "MCP SERVERS", muted))
        if (snap.integrations.isEmpty()) {
            root.addView(row(context, "⌁", "No MCP servers", "Connect one to give JARVIS its tools", "ADD", false) {
                promptAddServer(context, sheet)
            })
        } else {
            for (i in snap.integrations) {
                root.addView(row(
                    context,
                    if (i.connected) "●" else if (i.pending) "◌" else "○",
                    i.label,
                    if (i.pending && !i.connected) "Connecting…" else i.detail,
                    if (i.connected) "LIVE" else "",
                    i.connected
                ) {})
            }
            root.addView(row(context, "＋", "Add MCP server", "Name, URL and optional auth header", "ADD", false) {
                promptAddServer(context, sheet)
            })
        }
        McpState.current().servers.firstOrNull { !it.connected }?.let { bad ->
            root.addView(row(context, "⟳", "Retry ${bad.label}", bad.error ?: "Not reachable", "RETRY", false) {
                McpRuntime.refresh(context)
                Toast.makeText(context, "Retrying MCP connection…", Toast.LENGTH_SHORT).show()
            })
        }

        // ---- Export ---------------------------------------------------------------------------------------
        root.addView(sectionLabel(context, "EXPORT", muted))
        val transcript = turns.joinToString("\n\n") { "You · ${it.formattedTime}\n${it.userTranscript}\n\nJARVIS\n${it.jarvisResponse}" }
        if (turns.isNotEmpty() && onExportFormat != null) {
            root.addView(row(context, "⇩", "Export conversation", "Markdown · PDF · TXT", "", false) {
                onExportFormat(ChatboxTools.ExportFormat.MARKDOWN, transcript)
                sheet.dismiss()
            })
        }
        root.addView(row(context, "⧉", "Copy latest answer", "", "", false) {
            val latest = turns.lastOrNull()?.jarvisResponse.orEmpty()
            if (latest.isBlank()) Toast.makeText(context, "Nothing to copy yet", Toast.LENGTH_SHORT).show()
            else {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("JARVIS", latest))
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
            }
            sheet.dismiss()
        })
    }

    private fun openSkills(context: Context) {
        try {
            context.startActivity(android.content.Intent(context, SkillStoreActivity::class.java))
        } catch (_: Exception) {
            Toast.makeText(context, "Skill Store is unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    private fun promptAddServer(
        context: Context,
        sheet: BottomSheetDialog
    ) {
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 22), dp(context, 18), dp(context, 22), dp(context, 18))
        }
        val name = field(context, wrap, "Server name", "e.g. DeepWiki")
        val url = field(context, wrap, "Server URL", "https://host/mcp").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val header = field(context, wrap, "Authorization header (optional)", "Bearer sk-…").apply {
            // D123: hide MCP token input & prevent keyboard learning.
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
                imeOptions = imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            }
        }
        androidx.appcompat.app.AlertDialog.Builder(context, com.jarvis.assistant.R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Add MCP server")
            .setView(wrap)
            .setPositiveButton("Connect") { _, _ ->
                val key = name.text.toString().trim().ifBlank { "mcp" }
                val serverUrl = url.text.toString().trim()
                if (serverUrl.isBlank()) { Toast.makeText(context, "A URL is required", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val headers = LinkedHashMap<String, String>()
                header.text.toString().trim().takeIf { it.isNotBlank() }?.let { headers["Authorization"] = it }
                val safeKey = key.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(24)
                McpConfigStore.get(context).save(
                    com.jarvis.assistant.tools.mcp.McpServerConfig(safeKey, key, serverUrl, headers, enabled = true)
                )
                McpRuntime.refresh(context)
                Toast.makeText(context, "Connecting to $key…", Toast.LENGTH_SHORT).show()
                sheet.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun field(context: Context, parent: LinearLayout, hint: String, example: String): EditText {
        val input = EditText(context).apply {
            this.hint = "$hint  ($example)"
            setSingleLine(true)
            setTextColor(ChatThemeColors.textPrimary(context))
            setHintTextColor(ChatThemeColors.textMuted(context))
            textSize = 15f
            setPadding(0, dp(context, 8), 0, dp(context, 8))
        }
        parent.addView(input)
        return input
    }

    // ---- primitives -------------------------------------------------------------------------------------

    private fun title(context: Context, text: String, color: Int) = TextView(context).apply {
        this.text = text
        setTextColor(color)
        textSize = 20f
        typeface = Typeface.DEFAULT_BOLD
    }

    private fun sectionLabel(context: Context, text: String, color: Int) = TextView(context).apply {
        this.text = text
        setTextColor(color)
        textSize = 11f
        letterSpacing = 0.12f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(context, 2), dp(context, 14), 0, dp(context, 4))
    }

    private fun row(
        context: Context,
        glyph: String,
        title: String,
        subtitle: String,
        trailing: String,
        highlighted: Boolean,
        onClick: () -> Unit
    ): View {
        val accent = ChatThemeColors.accent(context)
        val primary = ChatThemeColors.textPrimary(context)
        val muted = ChatThemeColors.textMuted(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
            this.background = ChatThemeColors.cardDrawable(
                context,
                if (highlighted) ColorUtils.setAlphaComponent(accent, 22) else Color.TRANSPARENT,
                if (highlighted) ColorUtils.setAlphaComponent(accent, 120) else ColorUtils.setAlphaComponent(primary, 28),
                cornerRadiusDp = 16f
            )
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        (box.layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(context, 6)
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(context, 6)
        box.layoutParams = lp

        box.addView(TextView(context).apply {
            text = glyph
            setTextColor(if (highlighted) accent else muted)
            textSize = 16f
            gravity = Gravity.CENTER
            width = dp(context, 30)
        })
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        col.addView(TextView(context).apply {
            text = title
            setTextColor(primary)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        if (subtitle.isNotBlank()) col.addView(TextView(context).apply {
            text = subtitle
            setTextColor(muted)
            textSize = 12f
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        box.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(context, 8) })
        if (trailing.isNotBlank()) box.addView(TextView(context).apply {
            text = trailing
            setTextColor(if (highlighted) accent else muted)
            textSize = 10.5f
            letterSpacing = 0.08f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
            background = ChatThemeColors.cardDrawable(
                context,
                if (highlighted) ColorUtils.setAlphaComponent(accent, 30) else Color.TRANSPARENT,
                if (highlighted) ColorUtils.setAlphaComponent(accent, 130) else ColorUtils.setAlphaComponent(primary, 40),
                cornerRadiusDp = 10f
            )
        })
        return box
    }

    private fun dp(context: Context, v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
}
