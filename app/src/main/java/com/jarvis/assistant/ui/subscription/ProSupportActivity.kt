package com.jarvis.assistant.ui.subscription

import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.owner.DeviceTelemetry
import com.jarvis.assistant.util.ThemeManager

/**
 * Billing Help, Key Activation Support & Policy Center screen (UI preview mode).
 */
class ProSupportActivity : AppCompatActivity() {

    private lateinit var column: LinearLayout
    private var category = "Billing"
    private var messageDraft = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        val (root, col) = ProUiKit.scaffold(this)
        column = col
        setContentView(root)
        render()
    }

    private fun render() {
        val pal = ProUiKit.palette(this)
        val views = mutableListOf<View>()
        column.removeAllViews()

        val hdr = ProUiKit.header(this, pal, "SUPPORT & POLICIES", "Billing Help")
        column.addView(hdr, ProUiKit.spaced(this, bottomDp = 14))
        views += hdr

        val card = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 18)
        card.addView(ProUiKit.cardTitle(this, pal, "Send a Billing / Key Ticket", 16.5f))
        card.addView(ProUiKit.bodyText(this, pal, "Non-secret diagnostic context is attached automatically so we can resolve issues fast.", 12f),
            ProUiKit.spaced(this, bottomDp = 12, topDp = 4))

        val cats1 = listOf("Billing", "Key Issue", "Devices")
        val cats2 = listOf("Trial", "Bug", "Other")
        card.addView(equalRow(this, 6, cats1.map { c ->
            ProUiKit.segmentChip(this, pal, c, category == c) { category = c; render() }
        }), ProUiKit.spaced(this, bottomDp = 6))
        card.addView(equalRow(this, 6, cats2.map { c ->
            ProUiKit.segmentChip(this, pal, c, category == c) { category = c; render() }
        }), ProUiKit.spaced(this, bottomDp = 12))

        val msgInput = EditText(this).apply {
            hint = "Describe your question, order ID, or masked key..."
            setText(messageDraft)
            gravity = Gravity.TOP or Gravity.START
            minLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(pal.textPrimary)
            setHintTextColor(pal.textSecondary)
            setPadding(ProUiKit.dp(this@ProSupportActivity, 14), ProUiKit.dp(this@ProSupportActivity, 12),
                ProUiKit.dp(this@ProSupportActivity, 14), ProUiKit.dp(this@ProSupportActivity, 12))
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = pal.cardBorder,
                fillColor = ColorUtils.setAlphaComponent(pal.textPrimary, 12),
                cornerRadiusDp = 16f,
                strokeWidthDp = 1f,
                context = this@ProSupportActivity
            )
        }
        card.addView(msgInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Auto-attached context box
        val email = AuthManager.session.value?.email?.ifBlank { null } ?: "Guest Mode"
        val installShort = runCatching { DeviceTelemetry.getOrCreateInstallId(this).take(8) }.getOrDefault("local")
        val ctxBox = ProUiKit.glassCard(this, pal, cornerDp = 14f, paddingDp = 12)
        ctxBox.addView(ProUiKit.bodyText(
            this, pal,
            "Attached: $email • v${BuildConfig.VERSION_NAME} • Install #$installShort • Category: $category",
            11f
        ))
        card.addView(ctxBox, ProUiKit.spaced(this, bottomDp = 14, topDp = 10))

        card.addView(ProUiKit.primaryButton(this, pal, "Submit Ticket (Preview)") {
            messageDraft = msgInput.text?.toString().orEmpty().trim()
            if (messageDraft.length < 10) {
                ProUiKit.toast(this, "Please write at least 10 characters.")
                return@primaryButton
            }
            ProUiKit.showPreviewDialog(
                this, "Ticket Form Ready",
                "Your $category ticket passed validation. Once live Neon endpoints connect, submitting sends directly to your Admin Tickets queue & owner webhook."
            )
        })
        column.addView(card, ProUiKit.spaced(this, bottomDp = 16))
        views += card

        val polCard = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 16)
        polCard.addView(ProUiKit.navRow(
            this, pal, "§", "Terms, Privacy & Refund Policy",
            "No refunds after activation · 7-day trial lets you test first",
            iconTint = pal.warning
        ) { ProUiKit.showPolicySheet(this) })
        column.addView(polCard, ProUiKit.spaced(this, bottomDp = 10))
        views += polCard

        ProUiKit.revealStaggered(views)
    }
}
