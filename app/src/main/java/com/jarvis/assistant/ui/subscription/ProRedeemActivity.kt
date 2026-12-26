package com.jarvis.assistant.ui.subscription

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.subscription.SubscriptionPolicy
import com.jarvis.assistant.util.ThemeManager

/**
 * Manual License Key (`JRV-PRO-XXXX-XXXX-XXXX`) & Promo Code activation studio (UI preview mode).
 * Features live format checking, Clipboard Paste chip, 4-segment visual key display, and 3-step guide.
 */
class ProRedeemActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_KEY = "extra_activation_key"
    }

    private lateinit var column: LinearLayout
    private var tabKey = true
    private var rawKey = ""
    private var rawPromo = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        rawKey = intent.getStringExtra(EXTRA_KEY).orEmpty()
        val (root, col) = ProUiKit.scaffold(this)
        column = col
        setContentView(root)
        render()
    }

    private fun render() {
        val pal = ProUiKit.palette(this)
        val views = mutableListOf<View>()
        column.removeAllViews()

        val hdr = ProUiKit.header(this, pal, "ACTIVATE ACCESS", "Keys & Promo Codes")
        column.addView(hdr, ProUiKit.spaced(this, bottomDp = 14))
        views += hdr

        // Mode switcher
        val modeCard = ProUiKit.glassCard(this, pal, cornerDp = 20f, paddingDp = 6)
        modeCard.addView(equalRow(this, 6, listOf(
            ProUiKit.segmentChip(this, pal, "License Key", tabKey) { tabKey = true; render() },
            ProUiKit.segmentChip(this, pal, "Promo Code", !tabKey) { tabKey = false; render() }
        )))
        column.addView(modeCard, ProUiKit.spaced(this, bottomDp = 14))
        views += modeCard

        // Main input studio card
        val card = ProUiKit.glassCard(this, pal, highlighted = true, cornerDp = 26f, paddingDp = 20)
        card.addView(ProUiKit.cardTitle(
            this, pal,
            if (tabKey) "Enter Your Activation Key" else "Enter Your Promo Code",
            18f
        ))
        card.addView(ProUiKit.bodyText(
            this, pal,
            if (tabKey) "Paste a JRV-PRO key generated from your website Admin panel. Days stack automatically onto your pass."
            else "Apply a free-days campaign code or launch discount code.",
            12.5f
        ), ProUiKit.spaced(this, bottomDp = 12, topDp = 4))

        val statusTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, ProUiKit.dp(this@ProRedeemActivity, 8), 0, ProUiKit.dp(this@ProRedeemActivity, 6))
        }

        val input = EditText(this).apply {
            hint = if (tabKey) "JRV-PRO-XXXX-XXXX-XXXX" else "WELCOME7"
            setText(if (tabKey) rawKey else rawPromo)
            setSingleLine(true)
            gravity = Gravity.CENTER
            typeface = Typeface.MONOSPACE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(pal.textPrimary)
            setHintTextColor(pal.textSecondary)
            setPadding(ProUiKit.dp(this@ProRedeemActivity, 14), ProUiKit.dp(this@ProRedeemActivity, 12),
                ProUiKit.dp(this@ProRedeemActivity, 14), ProUiKit.dp(this@ProRedeemActivity, 12))
            background = ThemeManager.createDynamicCardDrawable(
                strokeColor = ColorUtils.setAlphaComponent(pal.accent, 110),
                fillColor = ColorUtils.setAlphaComponent(pal.textPrimary, 14),
                cornerRadiusDp = 18f,
                strokeWidthDp = 1.2f,
                context = this@ProRedeemActivity
            )
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val v = s?.toString().orEmpty()
                    if (tabKey) {
                        rawKey = v
                        val norm = SubscriptionPolicy.normalizeActivationKey(v)
                        statusTv.text = when {
                            v.isBlank() -> "Waiting for 12-character key (omits 0, O, 1, I, L)."
                            norm != null -> "✓ Valid key format: $norm"
                            else -> "Keep typing — format is JRV-PRO-XXXX-XXXX-XXXX"
                        }
                        statusTv.setTextColor(if (norm != null) pal.success else pal.textSecondary)
                    } else {
                        rawPromo = v
                        statusTv.text = if (v.trim().length >= 3) "✓ Ready to validate promo code" else "Enter at least 3 characters."
                        statusTv.setTextColor(if (v.trim().length >= 3) pal.success else pal.textSecondary)
                    }
                }
            })
        }
        // Trigger initial status text
        input.setText(input.text)
        card.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ProUiKit.dp(this, 52)))
        card.addView(statusTv)

        card.addView(equalRow(this, 8, listOf(
            ProUiKit.outlineButton(this, pal, "Paste Clipboard", pal.accent) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty().trim()
                if (clip.isBlank()) ProUiKit.toast(this, "Clipboard is empty")
                else input.setText(clip.uppercase())
            },
            ProUiKit.outlineButton(this, pal, "Clear", pal.textSecondary) {
                input.setText("")
            }
        )), ProUiKit.spaced(this, bottomDp = 12))

        card.addView(ProUiKit.primaryButton(
            this, pal,
            if (tabKey) "Validate & Activate Key" else "Apply Promo Code"
        ) {
            if (tabKey) {
                val norm = SubscriptionPolicy.normalizeActivationKey(rawKey)
                if (norm == null) {
                    ProUiKit.toast(this, "Enter a valid key formatted as JRV-PRO-XXXX-XXXX-XXXX.")
                    return@primaryButton
                }
                ProUiKit.showPreviewDialog(
                    this, "Key Format Verified",
                    "Key $norm passed local format validation.\n\nThis is the UI preview step — live server redemption against your Neon Admin keys connects next."
                )
            } else {
                val code = rawPromo.trim().uppercase()
                if (code.length < 3) {
                    ProUiKit.toast(this, "Enter a valid promo code.")
                    return@primaryButton
                }
                ProUiKit.showPreviewDialog(
                    this, "Promo Code Preview",
                    "Code \"$code\" is ready. Live validation and day-stacking will activate once connected to your Neon backend."
                )
            }
        })
        column.addView(card, ProUiKit.spaced(this, bottomDp = 16))
        views += card

        // 3-step visual guide
        column.addView(ProUiKit.sectionLabel(this, pal, "How It Works"))
        val guide = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 18)
        listOf(
            "01" to "Generate or receive a key (fixed days or Lifetime) from the owner Admin panel.",
            "02" to "Paste the key here or tap a shareable link to auto-fill via deep link.",
            "03" to "Server verifies atomically — time stacks without overwriting existing days."
        ).forEachIndexed { idx, (num, text) ->
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, ProUiKit.dp(this@ProRedeemActivity, 6), 0, ProUiKit.dp(this@ProRedeemActivity, 6))
            }
            r.addView(ProUiKit.pill(this, num, pal.accent, filled = true),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = ProUiKit.dp(this@ProRedeemActivity, 12)
                })
            r.addView(ProUiKit.bodyText(this, pal, text, 12.5f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            guide.addView(r)
            if (idx < 2) guide.addView(ProUiKit.divider(this, pal), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        }
        column.addView(guide, ProUiKit.spaced(this, bottomDp = 16))
        views += guide

        // Recent Redemptions preview card
        column.addView(ProUiKit.sectionLabel(this, pal, "Recent Activations (Sample Layout)"))
        val recent = ProUiKit.glassCard(this, pal, cornerDp = 24f, paddingDp = 16)
        recent.addView(ProUiKit.bodyText(
            this, pal,
            "No live keys redeemed yet. When connected, every activated key will appear here with masked ID (e.g. JRV-PRO-••••-••••-7K9M), granted duration, and timestamp.",
            12.5f
        ))
        column.addView(recent, ProUiKit.spaced(this, bottomDp = 10))
        views += recent

        ProUiKit.revealStaggered(views)
    }
}
