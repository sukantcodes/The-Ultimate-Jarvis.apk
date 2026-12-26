package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.R

/**
 * Muse-style cards inside a reply: a choice / approval card (options you tap, the chosen one gets
 * a dark outline and a tick, the others stay dashed) and a secure-credentials card that opens the
 * [SecureCredentialSheet] so a key is never typed into the chat.
 *
 * The model asks for them with one directive per line, which is stripped from the visible text:
 *   [[approve: Title | What exactly will happen]]
 *   [[choice: Question | Option one | Option two]]
 *   [[secure: Provider name | api.host.com]]
 * A directive that is still streaming (no closing brackets yet) is hidden until it completes.
 */
object MuseCards {

    sealed class Card {
        abstract val key: String

        data class Secure(override val key: String, val name: String, val host: String) : Card()

        data class Choice(
            override val key: String,
            val title: String,
            val detail: String,
            val options: List<String>,
            val approval: Boolean,
            val connectKey: String? = null
        ) : Card()
    }

    data class Extracted(val clean: String, val cards: List<Card>)

    private val complete = Regex("""\[\[\s*(secure|approve|choice|connect)\s*:([^\]]*)\]\]""", RegexOption.IGNORE_CASE)
    private val partialTail = Regex("""\[\[\s*(?:(?:secure|approve|choice|connect)\s*:[^\]]*|[a-zA-Z]{0,7})\s*$""", RegexOption.IGNORE_CASE)

    fun extract(text: String): Extracted {
        if (!text.contains("[[")) return Extracted(text, emptyList())
        val cards = ArrayList<Card>()
        var index = 0
        var stripped = complete.replace(text) { m ->
            val kind = m.groupValues[1].lowercase()
            val parts = m.groupValues[2].split('|').map { it.trim() }.filter { it.isNotEmpty() }
            val key = kind + index++ + "_" + m.groupValues[2].hashCode()
            when (kind) {
                "secure" -> parts.firstOrNull()?.let { name ->
                    cards += Card.Secure(key, name, parts.getOrNull(1).orEmpty())
                }
                "approve" -> parts.firstOrNull()?.let { title ->
                    cards += Card.Choice(key, title, parts.getOrNull(1).orEmpty(), listOf("Approve", "Not now"), approval = true)
                }
                // Only catalog apps: a reply can never point the card at an address of its own.
                "connect" -> com.jarvis.assistant.tools.mcp.McpCatalog.APPS.firstOrNull { it.key == parts.firstOrNull() }?.let { app ->
                    cards += Card.Choice(key, "Connect " + app.name, app.about, listOf("Connect"), approval = false, connectKey = app.key)
                }
                else -> if (parts.size >= 3) {
                    cards += Card.Choice(key, parts[0], "", parts.drop(1), approval = false)
                }
            }
            ""
        }
        stripped = partialTail.replace(stripped, "")
        // Tidy the blank lines a removed directive leaves behind.
        stripped = stripped.replace(Regex("\n{3,}"), "\n\n").trimEnd()
        return Extracted(stripped, cards)
    }

    /**
     * Fills [container] with the cards. [chosen] maps a card key to the option the person picked
     * (or "saved" for a stored credential). The container is only rebuilt when something changed,
     * so a streaming reply does not flicker its cards.
     */
    fun bind(
        container: LinearLayout,
        cards: List<Card>,
        chosen: Map<String, String>,
        onChoice: (Card.Choice, String) -> Unit,
        onSecure: (Card.Secure) -> Unit
    ) {
        if (cards.isEmpty()) {
            container.visibility = View.GONE
            if (container.childCount > 0) container.removeAllViews()
            container.tag = null
            return
        }
        val signature = cards.joinToString("|") { it.key + "=" + (chosen[it.key] ?: "") } +
            "#" + ChatThemeColors.signature()
        container.visibility = View.VISIBLE
        if (container.tag == signature) return
        container.tag = signature
        container.removeAllViews()
        val ctx = container.context
        for (card in cards) {
            val view = when (card) {
                is Card.Choice -> choiceCard(ctx, card, chosen[card.key], onChoice)
                is Card.Secure -> secureCard(ctx, card, chosen[card.key] == "saved", onSecure)
            }
            container.addView(view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(ctx, 10f) })
        }
    }

    private fun dp(ctx: Context, v: Float) = (v * ctx.resources.displayMetrics.density).toInt()

    private fun choiceCard(ctx: Context, card: Card.Choice, picked: String?, onChoice: (Card.Choice, String) -> Unit): View {
        val primary = ChatThemeColors.textPrimary(ctx)
        val secondary = ChatThemeColors.textSecondary(ctx)
        val muted = ChatThemeColors.textMuted(ctx)
        val base = ChatThemeColors.opaqueThemeBase(ctx)
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 14f), dp(ctx, 14f), dp(ctx, 14f), dp(ctx, 14f))
            background = ChatThemeColors.cardDrawable(ctx, ChatThemeColors.sheetSubtleFillColor(ctx), ChatThemeColors.cardBorder(ctx), 18f, 1f)
        }
        box.addView(TextView(ctx).apply {
            text = card.title
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
        })
        if (card.detail.isNotBlank()) {
            box.addView(TextView(ctx).apply {
                text = card.detail
                textSize = 14f
                setTextColor(secondary)
                setLineSpacing(0f, 1.2f)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(ctx, 4f) })
        }
        for (option in card.options) {
            val selected = picked == option
            val row = FrameLayout(ctx).apply {
                minimumHeight = dp(ctx, 52f)
                background = if (selected) {
                    ChatThemeColors.cardDrawable(ctx, base, primary, 14f, 2f)
                } else {
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 14f * ctx.resources.displayMetrics.density
                        setColor(Color.TRANSPARENT)
                        setStroke(dp(ctx, 1.4f), muted, dp(ctx, 5f).toFloat(), dp(ctx, 4f).toFloat())
                    }
                }
                if (picked == null) {
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        it.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                        onChoice(card, option)
                    }
                }
                contentDescription = option
            }
            row.addView(TextView(ctx).apply {
                text = option
                textSize = 15f
                typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (selected) primary else if (picked == null) secondary else muted)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(ctx, 14f), dp(ctx, 12f), dp(ctx, 48f), dp(ctx, 12f))
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
            if (selected) {
                row.addView(TextView(ctx).apply {
                    text = "\u2713"
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setTextColor(base)
                    background = ChatThemeColors.circleDrawable(ctx, primary)
                }, FrameLayout.LayoutParams(dp(ctx, 24f), dp(ctx, 24f), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    marginEnd = dp(ctx, 14f)
                })
            }
            box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(ctx, 10f)
            })
        }
        return box
    }

    private fun secureCard(ctx: Context, card: Card.Secure, saved: Boolean, onSecure: (Card.Secure) -> Unit): View {
        val primary = ChatThemeColors.textPrimary(ctx)
        val muted = ChatThemeColors.textMuted(ctx)
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 12f), dp(ctx, 12f), dp(ctx, 16f), dp(ctx, 12f))
            background = ChatThemeColors.cardDrawable(ctx, ChatThemeColors.sheetSubtleFillColor(ctx), ChatThemeColors.cardBorder(ctx), 18f, 1f)
            if (!saved) {
                isClickable = true
                isFocusable = true
                setOnClickListener { onSecure(card) }
            }
            contentDescription = if (saved) "${card.name} credentials saved securely" else "Add ${card.name} credentials securely"
        }
        val badge = FrameLayout(ctx).apply {
            background = ChatThemeColors.cardDrawable(ctx, ChatThemeColors.chipBg(ctx), ChatThemeColors.cardBorder(ctx), 12f, 1f)
        }
        badge.addView(ImageView(ctx).apply {
            setImageResource(R.drawable.ic_dyn_lock)
            imageTintList = android.content.res.ColorStateList.valueOf(primary)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }, FrameLayout.LayoutParams(dp(ctx, 22f), dp(ctx, 22f), Gravity.CENTER))
        row.addView(badge, LinearLayout.LayoutParams(dp(ctx, 44f), dp(ctx, 44f)).apply { marginEnd = dp(ctx, 12f) })
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(ctx).apply {
            text = card.name
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        texts.addView(TextView(ctx).apply {
            text = if (saved) "Saved securely \u2713" else if (card.host.isNotBlank()) "Secure credentials \u00B7 ${card.host}" else "Secure credentials"
            textSize = 12.5f
            setTextColor(if (saved) ChatThemeColors.success(ctx) else muted)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (!saved) {
            row.addView(TextView(ctx).apply {
                text = "\u203A"
                textSize = 24f
                setTextColor(muted)
            })
        }
        return row
    }
}
