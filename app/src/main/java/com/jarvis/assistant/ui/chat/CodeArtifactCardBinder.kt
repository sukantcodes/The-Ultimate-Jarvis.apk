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
import com.jarvis.assistant.ui.chat.liquid.LiquidPane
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
        var glint: LiquidPane.GlintHandle? = null
    }

    private const val POD_KEY = 0x4A434450 // "JCDP"
    private val ui = Handler(Looper.getMainLooper())

    fun release(binding: LayoutCodeArtifactCardBinding) {
        val state = binding.root.tag as? CardState ?: return
        state.ticker?.let { ui.removeCallbacks(it) }
        state.ticker = null
        state.glint?.stop()
        state.glint = null
        LiquidPane.stopGlint(binding.root)
        GlassMotion.stopBreathe(binding.tvWritingStatus)
        WorkIconAnimator.stop(binding.ivCardIcon, binding.flCardIconContainer)
        binding.root.animate().cancel()
        binding.tvToggleTagText.animate().cancel()
        binding.tvWritingStatus.animate().cancel()
        binding.btnToggleMiniTerminal.animate().cancel()
        binding.btnCardCopy.animate().cancel()
        binding.btnCardExpand.animate().cancel()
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

        LiquidPane.ensure(binding.root, LiquidPane.Kind.INSET, 22f)
        LiquidPane.ensure(binding.layoutMiniTerminal, LiquidPane.Kind.WINDOW, 16f)

        val actionViews = listOf(binding.btnToggleMiniTerminal, binding.btnCardCopy, binding.btnCardExpand)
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

        val maxColPx = runCatching { res.getDimensionPixelSize(R.dimen.chat_content_max_width) }.getOrDefault(res.displayMetrics.widthPixels)
        val effectiveContainerPx = minOf(res.displayMetrics.widthPixels, maxColPx)
        val halfWidthPx = (effectiveContainerPx - 96f * density).toInt().coerceAtLeast((160f * density).toInt())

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
        binding.btnCardCopy.imageTintList = ColorStateList.valueOf(ChatThemeColors.textMuted(context))
        binding.btnCardExpand.setTextColor(ChatThemeColors.accent(context))

        // Theme-synchronized dark terminal palette & header dots
        val palette = CodeSyntaxHighlighter.themePalette(context)
        val headerBg = ColorUtils.blendARGB(palette.bgColor, Color.BLACK, 0.25f)
        binding.layoutTerminalHeaderBar.setBackgroundColor(headerBg)
        binding.dotTerminal1.backgroundTintList = ColorStateList.valueOf(ChatThemeColors.error(context))
        binding.dotTerminal2.backgroundTintList = ColorStateList.valueOf(ChatThemeColors.warning(context))
        binding.dotTerminal3.backgroundTintList = ColorStateList.valueOf(ChatThemeColors.success(context))
        binding.tvTerminalTitle.setTextColor(palette.commentColor)
        binding.tvPreviewLineNumbers.setTextColor(ColorUtils.setAlphaComponent(palette.commentColor, 195))

        // Reactive icon animation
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

        // Live status badge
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

        val charW = binding.tvPreviewCode.paint.measureText("M").coerceAtLeast(1f)
        val columnPx = halfWidthPx.toFloat()
        val maxChars = ((columnPx - 64f * density) / charW).toInt().coerceIn(12, 140)
        fun cut(l: String) = if (l.length > maxChars) l.take(maxChars - 1) + "…" else l

        fun render(from: Int, end: Int, cursor: Boolean) {
            val slice = lines.subList(from, end).joinToString("\n") { cut(it) } + if (cursor) "▌" else ""
            val nums = StringBuilder()
            for (n in (from + 1)..maxOf(end, from + 1)) { nums.append(n).append('\n') }
            binding.tvPreviewLineNumbers.text = nums.toString().trimEnd()
            binding.tvPreviewCode.text = CodeSyntaxHighlighter.highlight(slice, baseLang, palette)
        }

        fun updateToggleText(willShow: Boolean = binding.layoutMiniTerminal.visibility == View.VISIBLE, animate: Boolean = false) {
            binding.tvToggleTagText.text = "▼"
            binding.tvToggleTagText.animate().cancel()
            val targetRotation = if (willShow) 180f else 0f
            if (animate && GlassMotion.animationsOn(binding.tvToggleTagText) && binding.tvToggleTagText.isAttachedToWindow) {
                binding.tvToggleTagText.animate()
                    .rotation(targetRotation)
                    .setDuration(240L)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(1.3f))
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

        val targetTerminalVisible: Boolean
        var animateChevron = false
        if (isWriting) {
            binding.tvPreviewCode.minLines = windowLines
            binding.tvPreviewLineNumbers.minLines = windowLines
            binding.tvPreviewCode.maxLines = windowLines
            targetTerminalVisible = if (!state.userToggled) true else binding.layoutMiniTerminal.visibility == View.VISIBLE
            if (!state.userToggled) {
                animateChevron = state.wasWriting && binding.layoutMiniTerminal.visibility != View.VISIBLE
                GlassMotion.setExpanded(binding.layoutMiniTerminal, true, animate = state.wasWriting)
            }
            if (state.glint == null) binding.root.post {
                if (binding.root.tag === state && state.glint == null && state.wasWriting && binding.root.isAttachedToWindow) {
                    state.glint = LiquidPane.glintLoop(binding.root)
                }
            }
            state.shown = if (code.startsWith(state.lastCode)) minOf(state.shown, total) else 0
            state.lastCode = code
            state.wasWriting = true
            // Always paint initial visible slice immediately so prefetched / unattached ViewHolders never appear blank.
            val initialStep = maxOf(1, (total - state.shown) / 14)
            state.shown = minOf(total, state.shown + initialStep)
            render(maxOf(0, state.shown - windowLines), state.shown, cursor = true)
            if (state.shown < total && GlassMotion.animationsOn(binding.root)) {
                val tick = object : Runnable {
                    override fun run() {
                        if (binding.root.tag !== state || !binding.root.isAttachedToWindow) return
                        val step = maxOf(1, (total - state.shown) / 16)
                        state.shown = minOf(total, state.shown + step)
                        render(maxOf(0, state.shown - windowLines), state.shown, cursor = true)
                        if (state.shown < total) ui.postDelayed(this, 36L)
                    }
                }
                state.ticker = tick
                binding.root.post {
                    if (binding.root.tag === state && state.ticker === tick && binding.root.isAttachedToWindow) {
                        ui.postDelayed(tick, 36L)
                    }
                }
            } else if (state.shown < total) {
                state.shown = total
                render(maxOf(0, total - windowLines), total, cursor = true)
            }
        } else {
            binding.tvPreviewCode.minLines = 1
            binding.tvPreviewLineNumbers.minLines = 1
            binding.tvPreviewCode.maxLines = windowLines
            state.lastCode = code
            state.shown = total
            render(0, minOf(total, windowLines), cursor = false)
            val justFinished = state.wasWriting
            state.glint?.stop()
            state.glint = null
            if (justFinished) {
                LiquidPane.glint(binding.root)
                GlassMotion.pop(binding.tvWritingStatus)
            }
            targetTerminalVisible = if (!state.userToggled) false else binding.layoutMiniTerminal.visibility == View.VISIBLE
            if (!state.userToggled) {
                animateChevron = justFinished && binding.layoutMiniTerminal.visibility == View.VISIBLE
                GlassMotion.setExpanded(binding.layoutMiniTerminal, false, animate = justFinished)
            }
            state.wasWriting = false
        }
        updateToggleText(targetTerminalVisible, animate = animateChevron)

        binding.btnCardExpand.setOnClickListener {
            CodeViewerBottomSheet.show(context, baseLang, code, isWriting)
        }

        binding.btnCardCopy.setOnClickListener {
            try {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("$displayTitle code", code))
                Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(context, "Couldn't copy code", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
