package com.jarvis.assistant.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.view.LayoutInflater
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.ui.clay.ClayBottomSheetDialog as BottomSheetDialog
import com.jarvis.assistant.R
import com.jarvis.assistant.databinding.SheetCodeViewerBinding
import java.util.Locale

object CodeViewerBottomSheet {

    fun show(context: Context, language: String, code: String, isWriting: Boolean = false) {
        val dialog = BottomSheetDialog(context, R.style.ThemeOverlay_Jarvis_BottomSheet)
        val binding = SheetCodeViewerBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)
        ChatThemeColors.applyBottomSheetSurface(dialog, binding.root)

        val d = context.resources.displayMetrics.density
        val accent = ChatThemeColors.accent(context)
        val secondary = ChatThemeColors.secondary(context)
        val textPrimary = ChatThemeColors.textPrimary(context)
        val textSecondary = ChatThemeColors.textSecondary(context)
        val cardBorder = ChatThemeColors.cardBorder(context)
        val subtleFill = ChatThemeColors.sheetSubtleFillColor(context)

        binding.ivCodeViewerIcon.imageTintList = ColorStateList.valueOf(accent)
        binding.btnCodeCopy.imageTintList = ColorStateList.valueOf(textPrimary)
        binding.btnCodeClose.imageTintList = ColorStateList.valueOf(textPrimary)
        val iconBg = ChatThemeColors.circleDrawable(context, subtleFill, cardBorder, 1f)
        binding.btnCodeCopy.background = iconBg
        binding.btnCodeClose.background = iconBg.constantState?.newDrawable()?.mutate() ?: iconBg

        val langDisplay = language.ifBlank { "Code" }.uppercase(Locale.ROOT)
        binding.tvCodeTitle.text = if (isWriting) "$langDisplay (Writing…)" else "$langDisplay Snippet"

        val lines = code.split('\n')
        binding.tvCodeSubtitle.text = "${lines.size} lines · ${code.length} characters"

        val lineNums = StringBuilder()
        for (i in 1..lines.size) {
            lineNums.append(i).append('\n')
        }
        binding.tvLineNumbers.text = lineNums.toString().trimEnd()

        val insetV = (6f * d).toInt()
        fun renderTheme(theme: CodeSyntaxHighlighter.Theme) {
            val palette = if (theme == CodeSyntaxHighlighter.Theme.CYBER_DARK) {
                CodeSyntaxHighlighter.themePalette(context)
            } else {
                theme.toPalette()
            }
            binding.scrollCodeContainer.background = ChatThemeColors.cardDrawable(
                context = context,
                fillColor = palette.bgColor,
                strokeColor = cardBorder,
                cornerRadiusDp = 14f,
                strokeWidthDp = 1f
            )
            binding.tvLineNumbers.setTextColor(ColorUtils.setAlphaComponent(palette.commentColor, 200))
            binding.tvCodeContent.setTextColor(palette.defaultTextColor)
            binding.tvCodeContent.text = CodeSyntaxHighlighter.highlight(code, language, palette)

            fun updateChip(chip: TextView, active: Boolean) {
                val pill = if (active) {
                    ChatThemeColors.pillDrawable(context, accent, secondary, 16f)
                } else {
                    ChatThemeColors.cardDrawable(context, subtleFill, cardBorder, 16f, 1f)
                }
                chip.background = InsetDrawable(pill, 0, insetV, 0, insetV)
                chip.setTextColor(if (active) ChatThemeColors.onColor(ColorUtils.blendARGB(accent, secondary, 0.5f)) else textSecondary)
                chip.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }

            updateChip(binding.chipThemeCyber, theme == CodeSyntaxHighlighter.Theme.CYBER_DARK)
            updateChip(binding.chipThemeDracula, theme == CodeSyntaxHighlighter.Theme.DRACULA)
            updateChip(binding.chipThemeMonokai, theme == CodeSyntaxHighlighter.Theme.MONOKAI)
        }

        renderTheme(CodeSyntaxHighlighter.Theme.CYBER_DARK)

        binding.chipThemeCyber.setOnClickListener { renderTheme(CodeSyntaxHighlighter.Theme.CYBER_DARK) }
        binding.chipThemeDracula.setOnClickListener { renderTheme(CodeSyntaxHighlighter.Theme.DRACULA) }
        binding.chipThemeMonokai.setOnClickListener { renderTheme(CodeSyntaxHighlighter.Theme.MONOKAI) }

        binding.btnCodeCopy.setOnClickListener {
            try {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("$language code", code))
                Toast.makeText(context, "Copied code to clipboard", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(context, "Couldn't copy code", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnCodeClose.setOnClickListener { dialog.dismiss() }

        dialog.show()
    }
}
