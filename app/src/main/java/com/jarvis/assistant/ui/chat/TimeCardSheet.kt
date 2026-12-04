package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog

/** Cards from 5 minutes to 1 hour. Tapping a card starts the work with that time given to the model. */
object TimeCardSheet {
    private val options = listOf(5, 10, 15, 20, 30, 45, 60)

    fun label(min: Int) = if (min == 60) "1 hour" else "$min min"

    fun show(context: Context, request: String, onPick: (Int) -> Unit, onCancel: () -> Unit) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        var picked = false
        val dialog = BottomSheetDialog(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(26))
        }
        root.addView(TextView(context).apply {
            text = "How much time should Jarvis take?"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ChatThemeColors.textPrimary(context))
        })
        root.addView(TextView(context).apply {
            text = request.trim().take(140)
            textSize = 13f
            maxLines = 2
            setTextColor(ChatThemeColors.textSecondary(context))
            setPadding(0, dp(4), 0, dp(14))
        })
        val fill = ChatThemeColors.sheetCardFillColor(context)
        val border = ChatThemeColors.cardBorder(context)
        val accent = ChatThemeColors.accent(context)
        options.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { min ->
                row.addView(TextView(context).apply {
                    text = label(min)
                    textSize = 16f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setTextColor(ChatThemeColors.textPrimary(context))
                    background = ChatThemeColors.cardDrawable(context, fill, border, 16f)
                    setPadding(dp(8), dp(18), dp(8), dp(18))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        picked = true
                        dialog.dismiss()
                        onPick(min)
                    }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            if (pair.size == 1) row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            root.addView(row)
        }
        root.addView(TextView(context).apply {
            text = "Work starts as soon as you pick a card."
            textSize = 12f
            setTextColor(accent)
            setPadding(dp(4), dp(10), 0, 0)
        })
        dialog.setContentView(root)
        ChatThemeColors.applyBottomSheetSurface(dialog, root)
        dialog.setOnDismissListener { if (!picked) onCancel() }
        dialog.show()
    }
}
