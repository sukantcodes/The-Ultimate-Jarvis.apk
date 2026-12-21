package com.jarvis.assistant.ui.chat

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * What a long-press on a message opens: a small sheet with Copy / Listen / Save / Edit.
 * The messages themselves stay clean (no icon rows under every bubble), like Muse.
 */
object MessageActionSheet {

    fun show(context: Context, actions: List<Pair<String, () -> Unit>>) {
        if (actions.isEmpty()) return
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8f), dp(12f), dp(8f), dp(20f))
        }
        root.addView(View(context).apply {
            background = ChatThemeColors.cardDrawable(
                context, ColorUtils.setAlphaComponent(ChatThemeColors.textMuted(context), 120),
                android.graphics.Color.TRANSPARENT, 3f, 1f
            )
        }, LinearLayout.LayoutParams(dp(40f), dp(5f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(10f)
        })
        val dialog = BottomSheetDialog(context)
        val ripple = android.util.TypedValue().also {
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        }.resourceId
        for ((label, run) in actions) {
            root.addView(TextView(context).apply {
                text = label
                textSize = 16.5f
                setTextColor(ChatThemeColors.textPrimary(context))
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(20f), 0, dp(20f), 0)
                if (ripple != 0) setBackgroundResource(ripple)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog.dismiss()
                    run()
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54f)))
        }
        dialog.setContentView(root)
        ChatThemeColors.applyBottomSheetSurface(dialog, root)
        dialog.show()
    }
}
