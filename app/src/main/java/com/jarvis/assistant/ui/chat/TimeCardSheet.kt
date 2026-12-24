package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jarvis.assistant.provider.TaskAnalysis
import com.jarvis.assistant.provider.TaskTimeEstimator
import java.lang.ref.WeakReference

/**
 * Time-budget selection cards (5 min to 1 hour) with prompt analysis summary and recommended duration highlight.
 * Selecting a card (or picking via Voice) starts the model immediately with strict completion pacing.
 */
object TimeCardSheet {
    private val options = TaskTimeEstimator.BUDGET_OPTIONS
    @Volatile private var activeDialogRef: WeakReference<BottomSheetDialog>? = null
    // D43: Per-dialog flag so dismissing an older sheet never cancels a newly opened TimeCardSheet.
    private val suppressedDialogs = java.util.Collections.newSetFromMap(java.util.WeakHashMap<BottomSheetDialog, Boolean>())

    fun label(min: Int) = if (min == 60) "1 hour" else "$min min"

    /** Dismisses the currently open sheet cleanly (used when the user confirms a time by voice). */
    fun dismissActive() {
        val d = activeDialogRef?.get() ?: return
        suppressedDialogs.add(d)
        activeDialogRef = null
        try {
            if (d.isShowing) d.dismiss()
        } catch (_: Throwable) { }
    }

    fun show(
        context: Context,
        request: String,
        analysis: TaskAnalysis? = null,
        onPick: (Int) -> Unit,
        onCancel: () -> Unit
    ) {
        dismissActive()
        val resolvedAnalysis = analysis ?: TaskTimeEstimator.analyze(request)
        val recommended = resolvedAnalysis.recommendedMinutes

        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        var picked = false
        val dialog = BottomSheetDialog(context)
        activeDialogRef = WeakReference(dialog)

        val accent = ChatThemeColors.accent(context)
        val textPrimary = ChatThemeColors.textPrimary(context)
        val textSecondary = ChatThemeColors.textSecondary(context)
        val fill = ChatThemeColors.sheetCardFillColor(context)
        val border = ChatThemeColors.cardBorder(context)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(26))
        }
        root.addView(TextView(context).apply {
            text = "How much time should Jarvis take?"
            textSize = 18.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textPrimary)
        })
        root.addView(TextView(context).apply {
            text = request.trim().take(140)
            textSize = 13f
            maxLines = 2
            setTextColor(textSecondary)
            setPadding(0, dp(4), 0, dp(10))
        })

        // Analysis summary banner showing complexity, prompt enrichment state & recommended rationale.
        val analysisBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = 14f * d
                setColor(ColorUtils.setAlphaComponent(accent, 22))
                setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 90))
            }
        }
        val tagLine = buildString {
            append(resolvedAnalysis.complexityLabel)
            if (resolvedAnalysis.promptWasElaborated) append("  ·  Prompt Engineered")
            append("  ·  Rec: ").append(label(recommended))
        }
        analysisBox.addView(TextView(context).apply {
            text = tagLine
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
        })
        analysisBox.addView(TextView(context).apply {
            text = resolvedAnalysis.rationale
            textSize = 12f
            setTextColor(textPrimary)
            setPadding(0, dp(3), 0, 0)
        })
        root.addView(analysisBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(12)) })

        options.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { min ->
                val isRec = min == recommended
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    minimumHeight = dp(58)
                    background = if (isRec) {
                        GradientDrawable().apply {
                            cornerRadius = 16f * d
                            setColor(ColorUtils.setAlphaComponent(accent, 34))
                            setStroke((2f * d).toInt().coerceAtLeast(2), accent)
                        }
                    } else {
                        ChatThemeColors.cardDrawable(context, fill, border, 16f)
                    }
                    setPadding(dp(10), dp(12), dp(10), dp(12))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        picked = true
                        activeDialogRef = null
                        dialog.dismiss()
                        onPick(min)
                    }
                }
                card.addView(TextView(context).apply {
                    text = label(min)
                    textSize = 16f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setTextColor(textPrimary)
                })
                if (isRec) {
                    card.addView(TextView(context).apply {
                        text = "★ RECOMMENDED"
                        textSize = 10f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        setTextColor(ChatThemeColors.onColor(accent))
                        background = GradientDrawable().apply {
                            cornerRadius = 999f
                            setColor(accent)
                        }
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                    }, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(4) })
                }
                row.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(4), dp(4), dp(4), dp(4))
                })
            }
            if (pair.size == 1) row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            root.addView(row)
        }
        root.addView(TextView(context).apply {
            text = "Strict deadline: Jarvis completes and delivers 100% of the work inside your selected time."
            textSize = 11.5f
            setTextColor(textSecondary)
            setPadding(dp(4), dp(10), 0, 0)
        })
        dialog.setContentView(root)
        ChatThemeColors.applyBottomSheetSurface(dialog, root)
        dialog.setOnDismissListener {
            if (activeDialogRef?.get() === dialog) activeDialogRef = null
            val wasSuppressed = suppressedDialogs.remove(dialog)
            if (!picked && !wasSuppressed) onCancel()
        }
        dialog.show()
    }
}
