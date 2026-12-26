package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.tools.interaction.AskUserPrompt
import com.jarvis.assistant.tools.interaction.AskUserPromptBus
import com.jarvis.assistant.util.ThemeManager

/**
 * Lightweight dynamic-themed one-tap options widget bar (Section F #1).
 * Renders wrapped multi-line chips (>=44dp touch targets) directly above the composer
 * whenever [AskUserPromptBus] emits an active question. Zero static hex colors.
 */
class AskUserChipOverlay(
    private val context: Context,
    private val onChoiceSelected: (String) -> Unit
) {
    private val container = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        val padH = dp(14)
        val padV = dp(10)
        setPadding(padH, padV, padH, padV)
    }

    fun view(): View = container

    fun render(prompt: AskUserPrompt?) {
        container.removeAllViews()
        if (prompt == null) {
            container.visibility = View.GONE
            return
        }
        val accent = ThemeManager.getThemeAccentColor()
        val textPrimary = ThemeManager.getThemeTextPrimaryColor(context)
        val cardBg = ThemeManager.getThemeCardColor(context)

        container.background = ThemeManager.createDynamicCardDrawable(context, 20f)
        container.addView(TextView(context).apply {
            text = prompt.question
            textSize = 14f
            setTextColor(textPrimary)
            setPadding(dp(2), 0, dp(2), dp(8))
        })

        // Responsive wrapped rows (2 chips per row max, full-width wrap for long options).
        var currentRow: LinearLayout? = null
        var rowLen = 0
        for (choice in prompt.choices) {
            val forceOwnRow = choice.length > 22
            if (currentRow == null || forceOwnRow || rowLen >= 2) {
                currentRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.START
                }
                container.addView(
                    currentRow,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                )
                rowLen = 0
            }
            val chip = Button(context).apply {
                text = choice
                isAllCaps = false
                textSize = 13f
                minHeight = dp(44)
                isSingleLine = false
                setTextColor(textPrimary)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(22).toFloat()
                    setColor(cardBg)
                    setStroke(dp(1), accent)
                }
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    AskUserPromptBus.consume(prompt.id)
                    onChoiceSelected(choice)
                }
            }
            val weight = if (forceOwnRow) 1f else 1f
            currentRow.addView(
                chip,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply {
                    marginEnd = dp(6)
                }
            )
            rowLen += if (forceOwnRow) 2 else 1
        }
        container.visibility = View.VISIBLE
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()
}
