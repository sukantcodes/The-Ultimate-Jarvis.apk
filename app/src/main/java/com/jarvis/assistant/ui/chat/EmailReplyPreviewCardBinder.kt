package com.jarvis.assistant.ui.chat

import android.content.Intent
import android.content.Context
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.artifacts.EmailActionStatus
import com.jarvis.assistant.artifacts.EmailReplyAction
import com.jarvis.assistant.gmail.EmailActionCoordinator
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.util.ActivityLauncherHelper
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Renders interactive Gmail Reply Preview Cards inside existing chat messages.
 * All surfaces, borders, badges, and buttons synchronize dynamically with [ThemeManager] & [ChatThemeColors].
 */
object EmailReplyPreviewCardBinder {
    /** A flat card surface: theme card fill, hairline rim. No glass, no gradient. */
    private fun flatSurface(context: Context, radiusDp: Float): android.graphics.drawable.Drawable =
        ChatThemeColors.cardDrawable(
            context,
            ChatThemeColors.attr(context, com.jarvis.assistant.R.attr.themeCardBg),
            androidx.core.graphics.ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 170),
            radiusDp,
            1f
        )


    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun bind(container: LinearLayout, actions: List<EmailReplyAction>) {
        if (actions.isEmpty()) {
            container.visibility = View.GONE
            container.removeAllViews()
            container.tag = null
            return
        }
        container.visibility = View.VISIBLE
        val sig = actions.joinToString("|") {
            "${it.actionId}:${it.status}:${it.updatedAtMs}:${it.statusMessage}"
        } + "::" + ChatThemeColors.signature()
        if (container.tag == sig) return
        container.tag = sig

        container.removeAllViews()
        val inflater = LayoutInflater.from(container.context)
        for (action in actions) {
            val view = inflater.inflate(R.layout.layout_email_reply_preview_card, container, false)
            bindCardView(view, action)
            container.addView(view)
        }
    }

    private fun bindCardView(cardView: View, action: EmailReplyAction) {
        val ctx = cardView.context
        val accent = ThemeManager.getThemeAccentColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val error = ChatThemeColors.error(ctx)
        val textPrimary = ChatThemeColors.textPrimary(ctx)
        val textSecondary = ChatThemeColors.textSecondary(ctx)

        val cardTone = when (action.status) {
            EmailActionStatus.SENT, EmailActionStatus.DRAFT_SAVED -> success
            EmailActionStatus.FAILED -> error
            EmailActionStatus.CANCELLED -> textSecondary
            else -> accent
        }
        cardView.setTag(com.jarvis.assistant.ui.glass.LiquidTouch.SKIP_TAG_KEY, true)
        cardView.background = ChatThemeColors.cardDrawable(
            ctx,
            ChatThemeColors.attr(ctx, com.jarvis.assistant.R.attr.themeCardBg),
            ColorUtils.setAlphaComponent(cardTone, 120),
            14f,
            1f
        )

        val statusBadge = cardView.findViewById<TextView>(R.id.tvEmailStatusBadge)
        val openThreadBtn = cardView.findViewById<TextView>(R.id.btnEmailOpenThread)
        val toTv = cardView.findViewById<TextView>(R.id.tvEmailTo)
        val subjectTv = cardView.findViewById<TextView>(R.id.tvEmailSubject)
        val bodyTv = cardView.findViewById<TextView>(R.id.tvEmailBody)
        val statusDetailTv = cardView.findViewById<TextView>(R.id.tvEmailStatusDetail)
        val btnRow = cardView.findViewById<View>(R.id.layoutEmailButtons)
        val btnSend = cardView.findViewById<TextView>(R.id.btnEmailSend)
        val btnDraft = cardView.findViewById<TextView>(R.id.btnEmailSaveDraft)
        val btnCancel = cardView.findViewById<TextView>(R.id.btnEmailCancel)

        val (badgeLabel, badgeColor) = when (action.status) {
            EmailActionStatus.PENDING_APPROVAL -> "EMAIL REPLY PREVIEW • AWAITING APPROVAL" to accent
            EmailActionStatus.SENDING -> "SENDING REPLY…" to warning
            EmailActionStatus.SENT -> "✓ SENT VIA GMAIL" to success
            EmailActionStatus.SAVING_DRAFT -> "SAVING DRAFT…" to warning
            EmailActionStatus.DRAFT_SAVED -> "✓ DRAFT SAVED" to success
            EmailActionStatus.CANCELLED -> "CANCELLED" to textSecondary
            EmailActionStatus.FAILED -> "SEND FAILED — TAP TO RETRY" to error
        }

        statusBadge.text = badgeLabel
        statusBadge.setTextColor(badgeColor)
        statusBadge.background = badgeBg(ctx, badgeColor, 34)

        openThreadBtn.setTextColor(accent)
        LiquidMotion.pressFeel(openThreadBtn)
        openThreadBtn.setOnClickListener {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(action.threadUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (!ActivityLauncherHelper.startActivitySafely(ctx, intent)) {
                Toast.makeText(ctx, "No browser available to open ${action.threadUrl}", Toast.LENGTH_SHORT).show()
            }
        }

        toTv.text = "To: ${action.to}"
        toTv.setTextColor(textSecondary)
        subjectTv.text = "Subject: ${action.subject}"
        subjectTv.setTextColor(textPrimary)

        bodyTv.text = action.body
        bodyTv.setTextColor(textPrimary)
        bodyTv.background = flatSurface(ctx, 12f)

        statusDetailTv.text = action.statusMessage.ifBlank {
            when (action.status) {
                EmailActionStatus.PENDING_APPROVAL -> "Review recipient & message, or say \"Yes, send it.\""
                EmailActionStatus.SENT -> "Delivered to ${action.to}"
                EmailActionStatus.DRAFT_SAVED -> "Draft saved in your Gmail account"
                EmailActionStatus.CANCELLED -> "Reply discarded locally."
                else -> ""
            }
        }
        statusDetailTv.setTextColor(if (action.status == EmailActionStatus.FAILED) error else textSecondary)

        val canInteract = action.status == EmailActionStatus.PENDING_APPROVAL ||
            action.status == EmailActionStatus.FAILED

        btnRow.visibility = if (action.status == EmailActionStatus.SENT ||
            action.status == EmailActionStatus.CANCELLED ||
            action.status == EmailActionStatus.DRAFT_SAVED
        ) View.GONE else View.VISIBLE

        btnSend.background = badgeBg(ctx, accent, 44)
        btnSend.setTextColor(accent)
        btnSend.text = if (action.status == EmailActionStatus.FAILED) "Retry Send" else "Send"
        btnSend.isEnabled = canInteract
        LiquidMotion.pressFeel(btnSend)

        btnDraft.background = badgeBg(ctx, accent, 22)
        btnDraft.setTextColor(textPrimary)
        btnDraft.isEnabled = canInteract
        LiquidMotion.pressFeel(btnDraft)

        btnCancel.background = badgeBg(ctx, textSecondary, 22)
        btnCancel.setTextColor(textSecondary)
        btnCancel.isEnabled = canInteract
        LiquidMotion.pressFeel(btnCancel)

        btnSend.setOnClickListener {
            btnSend.isEnabled = false
            btnDraft.isEnabled = false
            btnCancel.isEnabled = false
            scope.launch {
                val res = EmailActionCoordinator(ctx.applicationContext).approveAndSendAction(action.actionId)
                val msg = when (res) {
                    is EmailActionCoordinator.CardActionResult.Success -> res.message
                    is EmailActionCoordinator.CardActionResult.Failed -> res.message
                }
                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
            }
        }

        btnDraft.setOnClickListener {
            btnSend.isEnabled = false
            btnDraft.isEnabled = false
            btnCancel.isEnabled = false
            scope.launch {
                val res = EmailActionCoordinator(ctx.applicationContext).saveActionAsDraft(action.actionId)
                val msg = when (res) {
                    is EmailActionCoordinator.CardActionResult.Success -> res.message
                    is EmailActionCoordinator.CardActionResult.Failed -> res.message
                }
                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
            }
        }

        btnCancel.setOnClickListener {
            btnSend.isEnabled = false
            btnDraft.isEnabled = false
            btnCancel.isEnabled = false
            scope.launch {
                val res = EmailActionCoordinator(ctx.applicationContext).cancelPendingAction(action.actionId)
                val msg = when (res) {
                    is EmailActionCoordinator.CardActionResult.Success -> res.message
                    is EmailActionCoordinator.CardActionResult.Failed -> res.message
                }
                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun badgeBg(ctx: android.content.Context, color: Int, alpha: Int) =
        ChatThemeColors.pillDrawable(
            ctx,
            ColorUtils.setAlphaComponent(color, alpha),
            strokeColor = ColorUtils.setAlphaComponent(color, (alpha + 40).coerceAtMost(255)),
            cornerRadiusDp = 12f
        )
}
