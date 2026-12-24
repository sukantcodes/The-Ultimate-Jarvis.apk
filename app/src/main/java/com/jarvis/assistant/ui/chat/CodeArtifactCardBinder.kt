package com.jarvis.assistant.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.InsetDrawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.databinding.LayoutCodeArtifactCardBinding

import com.jarvis.assistant.ui.glass.DockPods
import com.jarvis.assistant.ui.glass.GlassMode
import java.util.Locale

object CodeArtifactCardBinder {

    private class CardState {
        var shown = 0
        var lastCode = ""
        var wasWriting = false
        var userToggled = false
        var ticker: Runnable? = null
    }

    private const val POD_KEY = 0x4A434450 // "JCDP"
    private val ui = Handler(Looper.getMainLooper())

    fun release(binding: LayoutCodeArtifactCardBinding) {
        val state = binding.root.tag as? CardState ?: return
        state.ticker?.let { ui.removeCallbacks(it) }
        state.ticker = null
        GlassMotion.stopBreathe(binding.tvWritingStatus)
        WorkIconAnimator.stop(binding.ivCardIcon, binding.flCardIconContainer)
        binding.root.animate().cancel()
        binding.tvToggleTagText.animate().cancel()
        binding.tvWritingStatus.animate().cancel()
        binding.btnToggleMiniTerminal.animate().cancel()
        binding.btnCardMore.animate().cancel()
    }

    fun bind(
        binding: LayoutCodeArtifactCardBinding,
        language: String,
        code: String,
        isWriting: Boolean
    ) {
        val context = binding.root.context
        val res = context.resources
        val density = res.displayMetrics.density

        binding.root.setTag(com.jarvis.assistant.ui.glass.LiquidTouch.SKIP_TAG_KEY, true)
        binding.root.background = ChatThemeColors.cardDrawable(
            context,
            ChatThemeColors.attr(context, com.jarvis.assistant.R.attr.themeCardBg),
            ChatThemeColors.cardBorder(context),
            20f,
            1f
        )
        binding.layoutMiniTerminal.background = ChatThemeColors.cardDrawable(
            context,
            ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(context), 8),
            ChatThemeColors.cardBorder(context),
            16f,
            1f
        )

        val actionViews = listOf(binding.btnToggleMiniTerminal, binding.btnCardMore)
        val sig = ChatThemeColors.signature()
        for (v in actionViews) {
            if (GlassMode.plain()) {
                if (v.getTag(POD_KEY) != sig) {
                    val insetPx = (6f * density).toInt()
                    val pill = ChatThemeColors.circleDrawable(
                        context = context,
                        fillColor = ChatThemeColors.chipBg(context),
                        strokeColor = ChatThemeColors.cardBorder(context),
                        strokeWidthDp = 1f
                    )
                    v.background = InsetDrawable(pill, insetPx)
                    v.setTag(POD_KEY, sig)
                }
            } else if (v.getTag(POD_KEY) != "pod") {
                DockPods.install(v, heightDp = 32f, maxWidthDp = 44f, circle = true, group = "codeCard")
                v.setTag(POD_KEY, "pod")
            }
        }

        val hasTarget = language.contains(':')
        val baseLang = if (hasTarget) language.substringBefore(':').trim() else language.trim()
        val targetName = if (hasTarget) language.substringAfter(':').trim() else ""
        val workType = WorkActionType.resolve(baseLang, targetName)

        val displayTitle = when {
            targetName.isNotBlank() -> targetName
            baseLang.isNotBlank() -> baseLang.uppercase(Locale.ROOT)
            else -> "CODE"
        }
        binding.tvCardLanguage.text = displayTitle
        binding.tvCardLanguage.setTextColor(ChatThemeColors.textPrimary(context))
        binding.tvToggleTagText.setTextColor(ChatThemeColors.textMuted(context))
        binding.btnCardMore.setTextColor(ChatThemeColors.textMuted(context))

        val palette = CodeSyntaxHighlighter.themePalette(context)
        val headerBg = ColorUtils.blendARGB(palette.bgColor, Color.BLACK, 0.25f)
        binding.layoutTerminalHeaderBar.setBackgroundColor(headerBg)
        binding.dotTerminal1.backgroundTintList = ColorStateList.valueOf(ChatThemeColors.error(context))
        binding.dotTerminal2.backgroundTintList = ColorStateList.valueOf(ChatThemeColors.warning(context))
        binding.dotTerminal3.backgroundTintList = ColorStateList.valueOf(ChatThemeColors.success(context))
        binding.tvTerminalTitle.setTextColor(palette.commentColor)
        binding.tvPreviewLineNumbers.setTextColor(ColorUtils.setAlphaComponent(palette.commentColor, 195))

        WorkIconAnimator.applyWorkAnimation(
            iconView = binding.ivCardIcon,
            frameView = binding.flCardIconContainer,
            type = workType,
            isWriting = isWriting
        )

        if (workType == WorkActionType.TERMINAL) {
            binding.tvTerminalTitle.text = if (targetName.isNotBlank()) "terminal: ~/workspace $ $targetName" else "terminal ~/workspace"
        } else {
            binding.tvTerminalTitle.text = if (targetName.isNotBlank()) "file: $targetName" else "$displayTitle snippet"
        }

        if (isWriting) {
            val activeColor = workType.getDynamicColor(context)
            binding.tvWritingStatus.visibility = View.VISIBLE
            binding.tvWritingStatus.text = workType.activeBadgeText(targetName.ifBlank { baseLang })
            binding.tvWritingStatus.setTextColor(activeColor)
            binding.tvWritingStatus.background = ChatThemeColors.pillDrawable(
                context = context,
                startColor = ColorUtils.setAlphaComponent(activeColor, 30),
                strokeColor = ColorUtils.setAlphaComponent(activeColor, 110),
                cornerRadiusDp = 10f
            )
            binding.tvWritingStatus.clearAnimation()
            GlassMotion.breathe(binding.tvWritingStatus)
        } else {
            binding.tvWritingStatus.clearAnimation()
            GlassMotion.stopBreathe(binding.tvWritingStatus)
            binding.tvWritingStatus.visibility = View.VISIBLE
            binding.tvWritingStatus.text = workType.doneBadgeText(targetName.ifBlank { baseLang })
            val successColor = ChatThemeColors.success(context)
            binding.tvWritingStatus.setTextColor(successColor)
            binding.tvWritingStatus.background = ChatThemeColors.pillDrawable(
                context = context,
                startColor = ColorUtils.setAlphaComponent(successColor, 28),
                strokeColor = ColorUtils.setAlphaComponent(successColor, 100),
                cornerRadiusDp = 10f
            )
        }

        val tagPrefix = when (workType) {
            WorkActionType.TERMINAL -> "Terminal"
            WorkActionType.WEB_SEARCH -> "Output"
            else -> "Code"
        }

        val state = (binding.root.tag as? CardState) ?: CardState().also { binding.root.tag = it }
        state.ticker?.let { ui.removeCallbacks(it) }
        state.ticker = null

        val windowLines = res.getInteger(R.integer.chat_code_window_lines)
        val lines = code.split('\n')
        val total = lines.size
        binding.tvTerminalTitle.append(" · $total lines")
        binding.tvCardBottomHint.visibility = View.GONE

        // Intelligent line-number gutter width and viewport-aware window bounds
        val gutterEndPx = (ChatOutputWindowSizer.lineNumberEndPaddingDp(total) * density).toInt()
        binding.tvPreviewLineNumbers.setPadding(0, 0, gutterEndPx, 0)
        val screenHeightDp = res.configuration.screenHeightDp.takeIf { it > 0 }
            ?: (res.displayMetrics.heightPixels / density.coerceAtLeast(1f)).toInt()
        val smartHeightDp = ChatOutputWindowSizer.codeWindowHeightDp(
            screenHeightDp = screenHeightDp,
            lineCount = total,
            isWriting = isWriting
        )
        binding.scrollCodePreview.minHeightDp = if (isWriting) 64 else 40
        binding.scrollCodePreview.maxResizableHeightDp = 420
        binding.scrollCodePreview.maxHeightDp = smartHeightDp

        fun render(from: Int, end: Int, cursor: Boolean) {
            val safeFrom = from.coerceIn(0, total)
            val safeEnd = end.coerceIn(safeFrom, total)
            val slice = lines.subList(safeFrom, safeEnd).joinToString("\n") + if (cursor) "▌" else ""
            val nums = StringBuilder()
            for (n in (safeFrom + 1)..maxOf(safeEnd, safeFrom + 1)) { nums.append(n).append('\n') }
            binding.tvPreviewLineNumbers.text = nums.toString().trimEnd()
            binding.tvPreviewCode.text = CodeSyntaxHighlighter.highlight(slice, baseLang, palette)
            binding.scrollCodePreview.followBottomIfAnchored()
        }

        fun updateToggleText(willShow: Boolean = binding.layoutMiniTerminal.visibility == View.VISIBLE, animate: Boolean = false) {
            binding.tvToggleTagText.text = "▼"
            binding.tvToggleTagText.animate().cancel()
            val targetRotation = if (willShow) 180f else 0f
            if (animate && GlassMotion.animationsOn(binding.tvToggleTagText) && binding.tvToggleTagText.isAttachedToWindow) {
                binding.tvToggleTagText.animate()
                    .rotation(targetRotation)
                    .setDuration(280L)
                    .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f))
                    .start()
            } else {
                binding.tvToggleTagText.rotation = targetRotation
            }
            binding.btnToggleMiniTerminal.contentDescription = if (willShow) "Hide the $tagPrefix window" else "Show the $tagPrefix window"
        }

        binding.btnToggleMiniTerminal.setOnClickListener {
            state.userToggled = true
            val willShow = binding.layoutMiniTerminal.visibility != View.VISIBLE
            GlassMotion.setExpanded(binding.layoutMiniTerminal, willShow, animate = true)
            updateToggleText(willShow, animate = true)
        }

        val minLinesNeeded = ChatOutputWindowSizer.codeMinLines(total, isWriting, windowLines)
        binding.tvPreviewCode.minLines = minLinesNeeded
        binding.tvPreviewLineNumbers.minLines = minLinesNeeded
        binding.tvPreviewCode.maxLines = Int.MAX_VALUE

        val targetTerminalVisible: Boolean
        var animateChevron = false
        if (isWriting) {
            targetTerminalVisible = if (!state.userToggled) true else binding.layoutMiniTerminal.visibility == View.VISIBLE
            if (!state.userToggled) {
                animateChevron = state.wasWriting && binding.layoutMiniTerminal.visibility != View.VISIBLE
                GlassMotion.setExpanded(binding.layoutMiniTerminal, true, animate = state.wasWriting)
            }
            state.shown = if (code.startsWith(state.lastCode)) minOf(state.shown, total) else 0
            state.lastCode = code
            state.wasWriting = true
            val initialStep = maxOf(1, (total - state.shown) / 14)
            state.shown = minOf(total, state.shown + initialStep)
            render(0, state.shown, cursor = true)
            if (state.shown < total && GlassMotion.animationsOn(binding.root)) {
                // D56: Cancel any previously scheduled ticker so tickers never stack on rapid updates.
                state.ticker?.let { ui.removeCallbacks(it) }
                val tick = object : Runnable {
                    override fun run() {
                        if (binding.root.tag !== state || state.ticker !== this || !binding.root.isAttachedToWindow) return
                        val step = maxOf(1, (total - state.shown) / 16)
                        state.shown = minOf(total, state.shown + step)
                        render(0, state.shown, cursor = true)
                        if (state.shown < total) ui.postDelayed(this, 32L)
                    }
                }
                state.ticker = tick
                binding.root.post {
                    if (binding.root.tag === state && state.ticker === tick && binding.root.isAttachedToWindow) {
                        ui.postDelayed(tick, 32L)
                    }
                }
            } else if (state.shown < total) {
                state.ticker?.let { ui.removeCallbacks(it) }
                state.ticker = null
                state.shown = total
                render(0, total, cursor = true)
            }
        } else {
            // D56: Stop any lingering streaming ticker once writing finishes.
            state.ticker?.let { ui.removeCallbacks(it) }
            state.ticker = null
            state.lastCode = code
            state.shown = total
            val previewLimit = 120
            render(0, minOf(total, previewLimit), cursor = false)
            // #49: Tell the user honestly when the preview is truncated instead of silently dropping lines.
            if (total > previewLimit) {
                val hidden = total - previewLimit
                binding.tvPreviewCode.append("\n… (+$hidden more lines — tap full-screen to view all)")
            }
            val justFinished = state.wasWriting
            if (justFinished) {
                GlassMotion.pop(binding.tvWritingStatus)
            }
            // #48: Keep code card open when writing finishes so the user's code doesn't vanish mid-read.
            targetTerminalVisible = if (!state.userToggled) true else binding.layoutMiniTerminal.visibility == View.VISIBLE
            if (!state.userToggled) {
                animateChevron = false
                GlassMotion.setExpanded(binding.layoutMiniTerminal, true, animate = false)
            }
            state.wasWriting = false
        }
        updateToggleText(targetTerminalVisible, animate = animateChevron)

        // Secondary actions moved behind the header ⋯ menu; handlers unchanged.
        fun openFullscreen() {
            CodeViewerBottomSheet.show(context, baseLang, code, isWriting)
        }

        fun copyCode() {
            try {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("$displayTitle code", code))
                Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(context, "Couldn't copy code", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnCardMore.setOnClickListener { anchor ->
            showCardMenu(
                anchor,
                listOf(
                    CardMenuItem("Copy code") { copyCode() },
                    CardMenuItem("Open fullscreen viewer") { openFullscreen() }
                )
            )
        }
    }

    /** One entry in a card's ⋯ overflow menu. */
    private data class CardMenuItem(val title: String, val enabled: Boolean = true, val action: () -> Unit)

    /** Muse-style card overflow: secondary actions behind ⋯, same handlers as the old buttons. */
    private fun showCardMenu(anchor: View, items: List<CardMenuItem>) {
        val menu = android.widget.PopupMenu(anchor.context, anchor, android.view.Gravity.END)
        items.forEachIndexed { index, item ->
            menu.menu.add(android.view.Menu.NONE, index, index, item.title).isEnabled = item.enabled
        }
        menu.setOnMenuItemClickListener { chosen ->
            items.getOrNull(chosen.itemId)?.takeIf { it.enabled }?.action?.invoke()
            true
        }
        menu.show()
    }
}
