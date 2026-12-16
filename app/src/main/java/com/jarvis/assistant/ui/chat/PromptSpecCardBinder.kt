package com.jarvis.assistant.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.provider.EngineeredPromptSpec
import com.jarvis.assistant.provider.PromptEngineer
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.util.JarvisFonts

/**
 * Distinct, interactive Liquid Glass card for Feature 9 (Intelligent Prompt Engineer).
 * Displays structured requirements, clarifying quick-answer options, edited spec,
 * and actions: Review/Edit, Copy, Regenerate, and Approve & Execute.
 */
object PromptSpecCardBinder {
    /** A flat card surface: theme card fill, hairline rim. No glass, no gradient. */
    private fun flatSurface(context: Context, radiusDp: Float): android.graphics.drawable.Drawable =
        ChatThemeColors.cardDrawable(
            context,
            ChatThemeColors.attr(context, com.jarvis.assistant.R.attr.themeCardBg),
            androidx.core.graphics.ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 170),
            radiusDp,
            1f
        )


    fun bind(
        container: LinearLayout,
        spec: EngineeredPromptSpec?,
        onRegenerate: (EngineeredPromptSpec) -> Unit,
        onExecute: (EngineeredPromptSpec, String) -> Unit
    ) {
        if (spec == null) {
            container.visibility = View.GONE
            container.removeAllViews()
            container.tag = null
            return
        }
        container.visibility = View.VISIBLE
        val sig = "${spec.id}::${spec.enhancedPrompt.hashCode()}::${ChatThemeColors.signature()}"
        if (container.tag == sig) return
        container.tag = sig
        container.removeAllViews()

        val ctx = container.context
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()

        val accent = ChatThemeColors.accent(ctx)
        val secondary = ChatThemeColors.secondary(ctx)
        val textPrimary = ChatThemeColors.textPrimary(ctx)
        val textSecondary = ChatThemeColors.textSecondary(ctx)
        val border = ChatThemeColors.cardBorder(ctx)
        val answers = LinkedHashMap<String, String>()
        var editedPrompt = spec.enhancedPrompt

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = flatSurface(ctx, 18f)
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) }
        }

        // Badge + Engine route chip
        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = TextView(ctx).apply {
            text = "✦ PROMPT SPEC · ${spec.domain.targetEngineLabel.uppercase()}"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = JarvisFonts.bold
            letterSpacing = 0.06f
            setTextColor(ChatThemeColors.onColor(ColorUtils.blendARGB(accent, secondary, 0.5f)))
            background = ChatThemeColors.pillDrawable(ctx, accent, secondary, 12f)
            setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
        }
        topRow.addView(badge)
        card.addView(topRow)

        if (spec.assumptions.isNotEmpty()) {
            card.addView(TextView(ctx).apply {
                text = "Smart Defaults: " + spec.assumptions.joinToString(" • ")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(textSecondary)
                setPadding(0, dp(8f), 0, dp(4f))
            })
        }

        val promptPreview = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = JarvisFonts.mono
            setTextColor(textPrimary)
            background = ChatThemeColors.cardDrawable(
                ctx,
                ColorUtils.setAlphaComponent(textPrimary, 14),
                border,
                14f,
                1f
            )
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            setTextIsSelectable(true)
            text = editedPrompt
        }

        fun refreshPreviewWithAnswers() {
            val updated = spec.copy(enhancedPrompt = editedPrompt).withAnswers(answers)
            val reviewed = PromptEngineer.selfReview(updated)
            promptPreview.text = reviewed.enhancedPrompt
        }

        // Clarifying Questions with quick-answer chips
        if (spec.clarifications.isNotEmpty()) {
            spec.clarifications.forEach { q ->
                val qLabel = TextView(ctx).apply {
                    text = "? ${q.question}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = JarvisFonts.medium
                    setTextColor(accent)
                    setPadding(0, dp(10f), 0, dp(6f))
                }
                card.addView(qLabel)
                val hScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
                val chipRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                val chipViews = ArrayList<TextView>()

                fun updateChipSelection(chosenOpt: String) {
                    chipViews.forEach { cv ->
                        val active = cv.tag == chosenOpt
                        cv.setTextColor(if (active) ChatThemeColors.onColor(accent) else textPrimary)
                        cv.background = if (active) {
                            ChatThemeColors.pillDrawable(ctx, accent, secondary, 14f)
                        } else {
                            ChatThemeColors.cardDrawable(ctx, ColorUtils.setAlphaComponent(textPrimary, 18), border, 14f, 1f)
                        }
                    }
                }

                q.quickOptions.forEach { opt ->
                    val chip = TextView(ctx).apply {
                        text = opt
                        tag = opt
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        typeface = JarvisFonts.medium
                        gravity = Gravity.CENTER
                        minHeight = dp(44f)
                        setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                        setTextColor(textPrimary)
                        background = ChatThemeColors.cardDrawable(ctx, ColorUtils.setAlphaComponent(textPrimary, 18), border, 14f, 1f)
                        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8f) }
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            answers[q.id] = opt
                            updateChipSelection(opt)
                            refreshPreviewWithAnswers()
                        }
                    }
                    chipViews += chip
                    chipRow.addView(chip)
                }
                hScroll.addView(chipRow)
                card.addView(hScroll)
            }
        }

        val promptScroll = AutoFollowNestedScrollView(ctx).apply {
            val metrics = ChatOutputWindowSizer.resolve(ctx)
            minHeightDp = metrics.stepsMinHeightDp
            maxResizableHeightDp = metrics.stepsMaxHeightDp
            maxHeightDp = metrics.promptSpecMaxHeightDp
            addView(promptPreview, ViewGroup.LayoutParams(-1, -2))
        }
        card.addView(promptScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })

        // Action Bar: Copy | Edit | Regen | Approve & Execute (all >= 48dp height)
        val actionsTop = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) }
        }
        fun smallAction(label: String, onClick: () -> Unit) = TextView(ctx).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = JarvisFonts.bold
            setTextColor(accent)
            gravity = Gravity.CENTER
            minHeight = dp(48f)
            minimumWidth = dp(48f)
            background = flatSurface(ctx, 14f)
            LiquidMotion.pressFeel(this)
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6f) }
            setOnClickListener { onClick() }
        }

        actionsTop.addView(smallAction("✎ Edit") {
            PremiumDialog.input(
                ctx,
                "EDIT PROMPT SPEC",
                "Refine Execution Prompt",
                "Edit before sending to ${spec.domain.targetEngineLabel}.",
                promptPreview.text.toString(),
                "Prompt specification"
            ) { edited ->
                editedPrompt = edited
                answers.clear()
                promptPreview.text = edited
            }
        })
        actionsTop.addView(smallAction("⎘ Copy") {
            val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cb.setPrimaryClip(ClipData.newPlainText("Engineered Prompt", promptPreview.text.toString()))
            Toast.makeText(ctx, "Copied enhanced prompt", Toast.LENGTH_SHORT).show()
        })
        actionsTop.addView(smallAction("↻ Regen") {
            onRegenerate(spec)
        }.also { (it.layoutParams as LinearLayout.LayoutParams).marginEnd = 0 })
        card.addView(actionsTop)

        val approveBtn = TextView(ctx).apply {
            text = "✓ Approve & Execute (${spec.domain.targetEngineLabel})"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = JarvisFonts.bold
            gravity = Gravity.CENTER
            minHeight = dp(48f)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            setTextColor(ChatThemeColors.onColor(ColorUtils.blendARGB(accent, secondary, 0.5f)))
            background = ChatThemeColors.pillDrawable(ctx, accent, secondary, 16f)
            LiquidMotion.pressFeel(this)
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) }
            setOnClickListener {
                val finalSpec = spec.copy(enhancedPrompt = editedPrompt).withAnswers(answers)
                onExecute(finalSpec, promptPreview.text.toString())
            }
        }
        card.addView(approveBtn)
        container.addView(card)
    }
}
