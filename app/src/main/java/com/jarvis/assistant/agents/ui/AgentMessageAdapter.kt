package com.jarvis.assistant.agents.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.agents.model.AgentMessage
import com.jarvis.assistant.agents.model.AgentToolEvent
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.MarkdownRenderer
import com.jarvis.assistant.util.JarvisFonts
import kotlin.math.roundToInt

/**
 * Diff-backed RecyclerView adapter for JARVIS Agents Mode.
 * Renders user turns, assistant Markdown, collapsible reasoning, expandable live tool cards,
 * token/cost footers, and error cards — 100% synced with [ChatThemeColors].
 */
class AgentMessageAdapter : ListAdapter<AgentMessage, AgentMessageAdapter.VH>(DIFF) {

    private val expandedTools = HashSet<String>()
    private val expandedReasoning = HashSet<String>()

    class VH(val root: LinearLayout) : RecyclerView.ViewHolder(root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val box = LinearLayout(parent.context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = RecyclerView.LayoutParams(
                RecyclerView.LayoutParams.MATCH_PARENT,
                RecyclerView.LayoutParams.WRAP_CONTENT
            )
        }
        return VH(box)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val msg = getItem(position)
        val ctx = holder.root.context
        holder.root.removeAllViews()
        val padH = dp(ctx, 14)
        holder.root.setPadding(padH, dp(ctx, 6), padH, dp(ctx, 6))

        when (msg.role) {
            AgentMessage.Role.USER -> bindUser(holder.root, ctx, msg)
            AgentMessage.Role.ERROR -> bindError(holder.root, ctx, msg)
            AgentMessage.Role.ASSISTANT -> bindAssistant(holder.root, ctx, msg)
        }
    }

    private fun bindUser(root: LinearLayout, ctx: Context, msg: AgentMessage) {
        root.gravity = Gravity.END
        val accent = ChatThemeColors.accent(ctx)
        val textP = ChatThemeColors.textPrimary(ctx)
        val fill = ColorUtils.blendARGB(ChatThemeColors.sheetCardFillColor(ctx), accent, 0.18f)
        val border = ColorUtils.setAlphaComponent(accent, 92)
        val bubble = TextView(ctx).apply {
            text = msg.text
            textSize = 14.5f
            setTextColor(textP)
            typeface = JarvisFonts.regular
            setTextIsSelectable(true)
            background = ChatThemeColors.cardDrawable(ctx, fill, border, 18f, 1f)
            setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10))
            maxWidth = (ctx.resources.displayMetrics.widthPixels * 0.84f).toInt()
        }
        root.addView(bubble, LinearLayout.LayoutParams(-2, -2))
        if (msg.isPendingLocal) {
            root.addView(TextView(ctx).apply {
                text = "Sending…"
                textSize = 10.5f
                setTextColor(ChatThemeColors.textMuted(ctx))
                typeface = JarvisFonts.mono
                setPadding(0, dp(ctx, 3), dp(ctx, 4), 0)
            })
        }
    }

    private fun bindError(root: LinearLayout, ctx: Context, msg: AgentMessage) {
        root.gravity = Gravity.START
        val errCol = ChatThemeColors.error(ctx)
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ChatThemeColors.cardDrawable(
                ctx,
                ColorUtils.setAlphaComponent(errCol, 28),
                ColorUtils.setAlphaComponent(errCol, 140),
                14f,
                1.2f
            )
            setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
        }
        card.addView(TextView(ctx).apply {
            text = msg.errorTitle ?: "Error"
            textSize = 12.5f
            setTextColor(errCol)
            typeface = JarvisFonts.bold
        })
        card.addView(TextView(ctx).apply {
            text = msg.errorMessage ?: msg.text
            textSize = 12.5f
            setTextColor(ChatThemeColors.textPrimary(ctx))
            typeface = JarvisFonts.regular
            setTextIsSelectable(true)
            setPadding(0, dp(ctx, 4), 0, 0)
        })
        root.addView(card, LinearLayout.LayoutParams(-1, -2))
    }

    private fun bindAssistant(root: LinearLayout, ctx: Context, msg: AgentMessage) {
        root.gravity = Gravity.START
        val accent = ChatThemeColors.accent(ctx)
        val textP = ChatThemeColors.textPrimary(ctx)
        val textS = ChatThemeColors.textSecondary(ctx)
        val textM = ChatThemeColors.textMuted(ctx)
        val cardFill = ChatThemeColors.sheetCardFillColor(ctx)
        val border = ChatThemeColors.cardBorder(ctx)

        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ChatThemeColors.cardDrawable(ctx, cardFill, border, 18f, 1f)
            setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
        }

        // Top metadata row (model + streaming dot + copy)
        val metaRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val label = buildString {
            append(msg.model?.substringAfter('/') ?: "OpenCode")
            if (!msg.agentRole.isNullOrBlank()) append(" · ").append(msg.agentRole)
            if (msg.isStreaming) append(" · live")
        }
        metaRow.addView(TextView(ctx).apply {
            text = label
            textSize = 10.5f
            setTextColor(if (msg.isStreaming) accent else textM)
            typeface = JarvisFonts.monoBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (msg.text.isNotBlank()) {
            val copyTv = TextView(ctx).apply {
                text = "Copy"
                textSize = 11f
                setTextColor(textS)
                typeface = JarvisFonts.medium
                minimumHeight = dp(ctx, 32)
                gravity = Gravity.CENTER
                setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4))
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("OpenCode response", msg.text))
                    Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
                }
            }
            metaRow.addView(copyTv)
        }
        col.addView(metaRow)

        // Collapsible reasoning block
        if (msg.reasoning.isNotBlank()) {
            val expanded = msg.id in expandedReasoning
            val toggle = TextView(ctx).apply {
                text = if (expanded) "▾ Hide reasoning" else "▸ Reasoning (${msg.reasoning.length} chars)"
                textSize = 11.5f
                setTextColor(accent)
                typeface = JarvisFonts.medium
                minimumHeight = dp(ctx, 38)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6))
                background = ChatThemeColors.cardDrawable(ctx, ChatThemeColors.sheetSubtleFillColor(ctx), border, 10f, 1f)
            }
            val body = TextView(ctx).apply {
                text = msg.reasoning
                textSize = 12f
                setTextColor(textS)
                typeface = JarvisFonts.regular
                setTextIsSelectable(true)
                visibility = if (expanded) View.VISIBLE else View.GONE
                setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 6))
            }
            toggle.setOnClickListener {
                val nowOpen = if (expandedReasoning.remove(msg.id)) false else { expandedReasoning.add(msg.id); true }
                toggle.text = if (nowOpen) "▾ Hide reasoning" else "▸ Reasoning (${msg.reasoning.length} chars)"
                body.visibility = if (nowOpen) View.VISIBLE else View.GONE
            }
            col.addView(toggle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(ctx, 8) })
            col.addView(body)
        }

        // Live / historical Tool Activity cards
        for (tool in msg.tools) {
            col.addView(buildToolCard(ctx, msg.id, tool), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(ctx, 8) })
        }

        // Main Markdown response body
        if (msg.text.isNotBlank()) {
            val tv = TextView(ctx).apply {
                text = MarkdownRenderer.render(msg.text, ctx.resources.displayMetrics.density, accent)
                textSize = 14.5f
                setTextColor(textP)
                typeface = JarvisFonts.regular
                setLineSpacing(dp(ctx, 2).toFloat(), 1.08f)
                setTextIsSelectable(true)
                setPadding(0, dp(ctx, 8), 0, 0)
            }
            col.addView(tv)
        } else if (msg.isStreaming && msg.tools.isEmpty()) {
            col.addView(TextView(ctx).apply {
                text = "Thinking…"
                textSize = 13f
                setTextColor(textS)
                typeface = Typeface.create(JarvisFonts.regular, Typeface.ITALIC)
                setPadding(0, dp(ctx, 8), 0, 0)
            })
        }

        // Step error banner if present
        if (!msg.errorMessage.isNullOrBlank()) {
            val errCol = ChatThemeColors.error(ctx)
            col.addView(TextView(ctx).apply {
                text = "${msg.errorTitle ?: "Error"}: ${msg.errorMessage}"
                textSize = 12f
                setTextColor(errCol)
                typeface = JarvisFonts.medium
                setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
                background = ChatThemeColors.cardDrawable(ctx, ColorUtils.setAlphaComponent(errCol, 24), errCol, 10f, 1f)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(ctx, 8) })
        }

        // Token & cost footer
        val t = msg.tokens
        if (t.input > 0L || t.output > 0L || t.costUsd > 0.0) {
            val footer = buildString {
                append("in ").append(t.input).append(" · out ").append(t.output)
                if (t.reasoning > 0L) append(" · reas ").append(t.reasoning)
                if (t.costUsd > 0.0) append(String.format(" · $%.4f", t.costUsd))
            }
            col.addView(TextView(ctx).apply {
                text = footer
                textSize = 10f
                setTextColor(textM)
                typeface = JarvisFonts.mono
                setPadding(0, dp(ctx, 8), 0, 0)
            })
        }

        root.addView(col, LinearLayout.LayoutParams(-1, -2))
    }

    private fun buildToolCard(ctx: Context, msgId: String, tool: AgentToolEvent): View {
        val uniqueKey = "$msgId::${tool.key}"
        val expanded = uniqueKey in expandedTools
        val statusColor = when {
            tool.awaitingPermission -> ChatThemeColors.warning(ctx)
            tool.status == "SUCCESS" -> ChatThemeColors.success(ctx)
            tool.status == "FAILED" -> ChatThemeColors.error(ctx)
            tool.status == "RUNNING" -> ChatThemeColors.accent(ctx)
            else -> ChatThemeColors.textMuted(ctx)
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = ChatThemeColors.cardDrawable(
                ctx,
                ChatThemeColors.sheetSubtleFillColor(ctx),
                ColorUtils.setAlphaComponent(statusColor, 140),
                12f,
                1f
            )
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
        }
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 32)
        }
        val badge = when {
            tool.awaitingPermission -> "APPROVAL"
            tool.status == "RUNNING" -> "RUN"
            tool.status == "SUCCESS" -> "OK"
            tool.status == "FAILED" -> "FAIL"
            else -> tool.status.take(4)
        }
        head.addView(TextView(ctx).apply {
            text = badge
            textSize = 9.5f
            setTextColor(ChatThemeColors.onColor(statusColor))
            typeface = JarvisFonts.monoBold
            background = ChatThemeColors.pillDrawable(ctx, statusColor, statusColor, 14f)
            setPadding(dp(ctx, 7), dp(ctx, 2), dp(ctx, 7), dp(ctx, 2))
        })
        head.addView(TextView(ctx).apply {
            text = tool.name + (tool.exitCode?.let { "  (exit $it)" } ?: "")
            textSize = 12f
            setTextColor(ChatThemeColors.textPrimary(ctx))
            typeface = JarvisFonts.monoBold
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(ctx, 8), 0, dp(ctx, 8), 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val chevron = TextView(ctx).apply {
            text = if (expanded) "▾" else "▸"
            textSize = 13f
            setTextColor(ChatThemeColors.textSecondary(ctx))
        }
        head.addView(chevron)
        box.addView(head)

        val detail = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (expanded) View.VISIBLE else View.GONE
            setPadding(0, dp(ctx, 6), 0, 0)
        }
        if (tool.inputSummary.isNotBlank()) {
            detail.addView(TextView(ctx).apply {
                text = "Input: ${tool.inputSummary}"
                textSize = 10.5f
                setTextColor(ChatThemeColors.textSecondary(ctx))
                typeface = JarvisFonts.mono
                setTextIsSelectable(true)
            })
        }
        if (tool.output.isNotBlank()) {
            val preview = if (tool.output.length > 4000) tool.output.take(4000) + "\n… (truncated)" else tool.output
            detail.addView(TextView(ctx).apply {
                text = preview
                textSize = 10.5f
                setTextColor(ChatThemeColors.textPrimary(ctx))
                typeface = JarvisFonts.mono
                setTextIsSelectable(true)
                setPadding(0, dp(ctx, 6), 0, 0)
            })
        }
        if (!tool.error.isNullOrBlank()) {
            detail.addView(TextView(ctx).apply {
                text = "Error: ${tool.error}"
                textSize = 11f
                setTextColor(ChatThemeColors.error(ctx))
                typeface = JarvisFonts.monoBold
                setTextIsSelectable(true)
                setPadding(0, dp(ctx, 6), 0, 0)
            })
        }
        box.addView(detail)

        head.setOnClickListener {
            val nowOpen = if (expandedTools.remove(uniqueKey)) false else { expandedTools.add(uniqueKey); true }
            chevron.text = if (nowOpen) "▾" else "▸"
            detail.visibility = if (nowOpen) View.VISIBLE else View.GONE
        }
        return box
    }

    private fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).roundToInt()

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<AgentMessage>() {
            override fun areItemsTheSame(oldItem: AgentMessage, newItem: AgentMessage): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: AgentMessage, newItem: AgentMessage): Boolean =
                oldItem == newItem
        }
    }
}
