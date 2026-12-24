package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jarvis.assistant.R
import com.jarvis.assistant.databinding.SheetTokenSettingsBinding
import com.jarvis.assistant.provider.TokenMode
import com.jarvis.assistant.provider.TokenModeStore
import com.jarvis.assistant.tools.PermissionPreferences
import com.jarvis.assistant.util.ThemeManager

object TokenSettingsBottomSheet {

    fun show(
        context: Context,
        currentTokensUsed: Int = 0,
        onModeChanged: ((TokenMode) -> Unit)? = null
    ) {
        val dialog = BottomSheetDialog(context, R.style.ThemeOverlay_Jarvis_BottomSheet)
        val binding = SheetTokenSettingsBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)
        ChatThemeColors.applyBottomSheetSurface(dialog, binding.root)

        var selected = TokenModeStore.get(context)
        val initialAutoApprove = PermissionPreferences.isAutoApproveAll(context)
        var autoApprove = initialAutoApprove
        var saved = false

        val themeAccent = ChatThemeColors.accent(context)
        val themeSecondary = ChatThemeColors.secondary(context)
        val themeSuccess = ChatThemeColors.success(context)
        val themeWarning = ChatThemeColors.warning(context)
        val textPrimary = ChatThemeColors.textPrimary(context)
        val textSecondary = ChatThemeColors.textSecondary(context)
        val textMuted = ChatThemeColors.textMuted(context)
        val cardFill = ChatThemeColors.sheetCardFillColor(context)
        val subtleFill = ChatThemeColors.sheetSubtleFillColor(context)
        val cardBorder = ChatThemeColors.cardBorder(context)
        val isLight = ChatThemeColors.isLight(context)

        binding.tvTokensUsedSubtitle.text = "Current conversation: $currentTokensUsed tokens used"

        // Dynamic theme bindings
        ThemeManager.tintSwitch(binding.switchAutoApproveAll, themeAccent)
        val applyBg = ThemeManager.createDynamicBadgeDrawable(themeAccent, themeSecondary, 14f, context)
        binding.btnApplyTokenSettings.background = applyBg
        binding.btnApplyTokenSettings.backgroundTintList = null
        binding.btnApplyTokenSettings.setTextColor(ChatThemeColors.onColor(ColorUtils.blendARGB(themeAccent, themeSecondary, 0.5f)))

        binding.cardTierBar.background = ChatThemeColors.cardDrawable(context, subtleFill, cardBorder, 12f, 1f)
        binding.cardOptimizationBanner.background = ChatThemeColors.cardDrawable(context, subtleFill, cardBorder, 12f, 1f)
        binding.tvOptimizationCheck.setTextColor(themeSuccess)

        val chipBg = ChatThemeColors.cardDrawable(context, subtleFill, cardBorder, 8f, 1f)
        listOf(binding.chipPermTerminal, binding.chipPermFiles, binding.chipPermWeb, binding.chipPermDestructive).forEach { chip ->
            chip.background = chipBg.constantState?.newDrawable()?.mutate() ?: chipBg
        }
        binding.chipPermTerminal.setTextColor(themeAccent)
        binding.chipPermFiles.setTextColor(themeAccent)
        binding.chipPermWeb.setTextColor(themeAccent)
        binding.chipPermDestructive.setTextColor(themeWarning)

        val badgeGradMid = ColorUtils.blendARGB(themeWarning, themeAccent, 0.5f)
        binding.tvMaxPremiumBadge.background = ChatThemeColors.pillDrawable(context, themeWarning, themeAccent, 12f)
        binding.tvMaxPremiumBadge.setTextColor(ChatThemeColors.onColor(badgeGradMid))

        fun updateAutoApproveUI() {
            binding.switchAutoApproveAll.isChecked = autoApprove
            if (autoApprove) {
                val activeFill = ColorUtils.blendARGB(cardFill, themeAccent, if (isLight) 0.08f else 0.14f)
                binding.cardAutoApproveAll.background = ChatThemeColors.cardDrawable(
                    context = context,
                    fillColor = activeFill,
                    strokeColor = themeAccent,
                    cornerRadiusDp = 14f,
                    strokeWidthDp = 1.6f
                )
                binding.tvAutoApproveBadge.background = ChatThemeColors.pillDrawable(
                    context = context,
                    startColor = themeAccent,
                    endColor = themeSecondary,
                    cornerRadiusDp = 12f
                )
                binding.tvAutoApproveBadge.text = "★ UNRESTRICTED"
                binding.tvAutoApproveBadge.setTextColor(ChatThemeColors.onColor(ColorUtils.blendARGB(themeAccent, themeSecondary, 0.5f)))
                binding.tvAutoApproveSubtitle.text = "Zero-prompt autonomy · Full permission bypass active"
                binding.tvAutoApproveSubtitle.setTextColor(themeAccent)
                binding.viewAutoApproveDot.backgroundTintList = ColorStateList.valueOf(themeSuccess)
                binding.tvAutoApproveStatusText.text = "ACTIVE · All permissions auto-approved without interruption"
                binding.tvAutoApproveStatusText.setTextColor(themeSuccess)
            } else {
                binding.cardAutoApproveAll.background = ChatThemeColors.cardDrawable(
                    context = context,
                    fillColor = cardFill,
                    strokeColor = cardBorder,
                    cornerRadiusDp = 14f,
                    strokeWidthDp = 1f
                )
                binding.tvAutoApproveBadge.background = ChatThemeColors.cardDrawable(
                    context = context,
                    fillColor = subtleFill,
                    strokeColor = cardBorder,
                    cornerRadiusDp = 12f,
                    strokeWidthDp = 1f
                )
                binding.tvAutoApproveBadge.text = "STANDARD PROMPTS"
                binding.tvAutoApproveBadge.setTextColor(textSecondary)
                binding.tvAutoApproveSubtitle.text = "Manual confirmation required for sensitive actions"
                binding.tvAutoApproveSubtitle.setTextColor(textMuted)
                binding.viewAutoApproveDot.backgroundTintList = ColorStateList.valueOf(textMuted)
                binding.tvAutoApproveStatusText.text = "INACTIVE · Write and execute tools will prompt first"
                binding.tvAutoApproveStatusText.setTextColor(textMuted)
            }
        }

        fun updateUI() {
            binding.pbPremiumBar.progress = selected.progressPercent
            binding.tvTierName.text = selected.tierLabel
            binding.tvTierCapacity.text = "${selected.progressPercent}% CAPACITY"

            val tintColor = when (selected) {
                TokenMode.LOW -> themeSuccess
                TokenMode.HIGH -> themeAccent
                TokenMode.MAX -> themeWarning
            }
            binding.pbPremiumBar.progressTintList = ColorStateList.valueOf(tintColor)
            binding.tvTierName.setTextColor(tintColor)

            // Low card state
            val isLow = selected == TokenMode.LOW
            binding.cardModeLow.background = if (isLow) {
                ChatThemeColors.cardDrawable(context, ColorUtils.blendARGB(cardFill, themeSuccess, if (isLight) 0.10f else 0.14f), themeSuccess, 12f, 1.8f)
            } else {
                ChatThemeColors.cardDrawable(context, cardFill, cardBorder, 12f, 1f)
            }
            binding.tvLowTitle.setTextColor(if (isLow) themeSuccess else textPrimary)
            binding.tvLowRadio.text = if (isLow) "●" else "○"
            binding.tvLowRadio.setTextColor(if (isLow) themeSuccess else textMuted)

            // High card state
            val isHigh = selected == TokenMode.HIGH
            binding.cardModeHigh.background = if (isHigh) {
                ChatThemeColors.cardDrawable(context, ColorUtils.blendARGB(cardFill, themeAccent, if (isLight) 0.10f else 0.14f), themeAccent, 12f, 1.8f)
            } else {
                ChatThemeColors.cardDrawable(context, cardFill, cardBorder, 12f, 1f)
            }
            binding.tvHighTitle.setTextColor(if (isHigh) themeAccent else textPrimary)
            binding.tvHighRadio.text = if (isHigh) "●" else "○"
            binding.tvHighRadio.setTextColor(if (isHigh) themeAccent else textMuted)

            // Max card state
            val isMax = selected == TokenMode.MAX
            binding.cardModeMax.background = if (isMax) {
                ChatThemeColors.cardDrawable(context, ColorUtils.blendARGB(cardFill, themeWarning, if (isLight) 0.10f else 0.14f), themeWarning, 12f, 1.8f)
            } else {
                ChatThemeColors.cardDrawable(context, cardFill, cardBorder, 12f, 1f)
            }
            binding.tvMaxTitle.setTextColor(if (isMax) themeWarning else textPrimary)
            binding.tvMaxRadio.text = if (isMax) "●" else "○"
            binding.tvMaxRadio.setTextColor(if (isMax) themeWarning else textMuted)
        }

        updateUI()
        updateAutoApproveUI()

        // #64A: Simple "Emoji vibration" toggle (default ON), applies immediately.
        val rootContainer = binding.cardAutoApproveAll.parent as? android.view.ViewGroup
        if (rootContainer != null) {
            val prefs = runCatching { com.jarvis.assistant.JarvisApp.instance.preferences }.getOrNull()
            val vibRow = android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = (48 * context.resources.displayMetrics.density).toInt()
                setPadding(
                    (14 * context.resources.displayMetrics.density).toInt(),
                    (8 * context.resources.displayMetrics.density).toInt(),
                    (14 * context.resources.displayMetrics.density).toInt(),
                    (8 * context.resources.displayMetrics.density).toInt()
                )
            }
            val vibTextCol = android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                layoutParams = android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            vibTextCol.addView(android.widget.TextView(context).apply {
                text = "Emoji vibration"
                setTextColor(textPrimary)
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            vibTextCol.addView(android.widget.TextView(context).apply {
                text = "Khaas emoji par halki vibration (turant lagu)"
                setTextColor(textMuted)
                textSize = 12f
            })
            val vibSwitch = com.google.android.material.materialswitch.MaterialSwitch(context).apply {
                isChecked = prefs?.emojiVibrationEnabled ?: true
                contentDescription = "Emoji vibration"
                minimumWidth = (48 * context.resources.displayMetrics.density).toInt()
                minimumHeight = (48 * context.resources.displayMetrics.density).toInt()
                setOnCheckedChangeListener { _, checked ->
                    prefs?.emojiVibrationEnabled = checked
                }
            }
            vibRow.addView(vibTextCol)
            vibRow.addView(vibSwitch)
            vibRow.setOnClickListener { vibSwitch.toggle() }
            val insertAt = (rootContainer.indexOfChild(binding.cardAutoApproveAll) + 1).coerceIn(0, rootContainer.childCount)
            rootContainer.addView(vibRow, insertAt)
        }

        binding.cardAutoApproveAll.setOnClickListener {
            autoApprove = !autoApprove
            PermissionPreferences.setAutoApproveAll(context, autoApprove)
            updateAutoApproveUI()
            val msg = if (autoApprove) "⚡ Auto-Approve Enabled: All permissions will be approved automatically" else "Auto-Approve Disabled: Safety prompts enabled"
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }

        binding.switchAutoApproveAll.setOnCheckedChangeListener { _, isChecked ->
            if (autoApprove != isChecked) {
                autoApprove = isChecked
                PermissionPreferences.setAutoApproveAll(context, autoApprove)
                updateAutoApproveUI()
                val msg = if (autoApprove) "⚡ Auto-Approve Enabled: All permissions will be approved automatically" else "Auto-Approve Disabled: Safety prompts enabled"
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }

        binding.cardModeLow.setOnClickListener {
            selected = TokenMode.LOW
            updateUI()
        }

        binding.cardModeHigh.setOnClickListener {
            selected = TokenMode.HIGH
            updateUI()
        }

        binding.cardModeMax.setOnClickListener {
            selected = TokenMode.MAX
            updateUI()
        }

        binding.btnApplyTokenSettings.setOnClickListener {
            saved = true
            TokenModeStore.set(context, selected)
            PermissionPreferences.setAutoApproveAll(context, autoApprove)
            Toast.makeText(context, "Settings applied: ${selected.label} tier active", Toast.LENGTH_SHORT).show()
            onModeChanged?.invoke(selected)
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            if (!saved && autoApprove != initialAutoApprove) {
                onModeChanged?.invoke(TokenModeStore.get(context))
            }
        }

        dialog.show()
    }
}
