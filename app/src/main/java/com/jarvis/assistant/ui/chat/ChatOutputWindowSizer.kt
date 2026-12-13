package com.jarvis.assistant.ui.chat

import android.content.Context
import kotlin.math.roundToInt

/**
 * Computes space-efficient ChatBox layout padding and intelligent viewport-aware text output window sizes
 * across compact phones, standard displays, foldables/tablets, landscape splits, and keyboard-open states.
 *
 * Pure dimension math lives in [compute] so every breakpoint and IME rule is unit-tested in plain JVM tests.
 */
object ChatOutputWindowSizer {

    data class WindowMetrics(
        val outerPadHDp: Int,
        val outerPadTopDp: Int,
        val outerPadBottomDp: Int,
        val assistantPanePadHDp: Int,
        val assistantPanePadTopDp: Int,
        val assistantPanePadBottomDp: Int,
        val userBubbleMaxWidthFraction: Float,
        val stepsDefaultHeightDp: Int,
        val stepsMinHeightDp: Int,
        val stepsMaxHeightDp: Int,
        val liveStreamHeightDp: Int,
        val stepDetailMaxHeightDp: Int,
        val promptSpecMaxHeightDp: Int,
        val compactWelcome: Boolean,
        val dockClearanceDp: Int = 0
    )

    fun resolve(context: Context, imeVisible: Boolean = false): WindowMetrics {
        val config = context.resources.configuration
        val dm = context.resources.displayMetrics
        val widthDp = config.screenWidthDp.takeIf { it > 0 }
            ?: (dm.widthPixels / dm.density.coerceAtLeast(1f)).roundToInt()
        val heightDp = config.screenHeightDp.takeIf { it > 0 }
            ?: (dm.heightPixels / dm.density.coerceAtLeast(1f)).roundToInt()
        return compute(widthDp, heightDp, imeVisible)
    }

    /**
     * Pure computation of ChatBox layout allocation and output window heights for a viewport of
     * [screenWidthDp] × [screenHeightDp].
     */
    fun compute(screenWidthDp: Int, screenHeightDp: Int, imeVisible: Boolean = false): WindowMetrics {
        val w = screenWidthDp.coerceAtLeast(240)
        val h = screenHeightDp.coerceAtLeast(320)

        val outerPadH = when {
            w >= 840 -> 18
            w >= 600 -> 12
            w < 360 -> 4
            else -> 6
        }
        val outerPadTop = if (w >= 600) 8 else 4
        // In ChatBox the bottom dock auto-tucks (swipe-up reveals it), so the composer
        // never reserves dock space — no dead gap. IME-open keeps the same tight clearance.
        val outerPadBottom = 6
        val dockClearanceDp = if (imeVisible) 0 else 86

        // Answers are borderless and full-width: the pane contributes no fixed inset.
        // Cards paint their own surfaces/padding; remaining breathing room comes only
        // from the RecyclerView outer padding and the card's internal padding.
        val panePadH = 0
        val panePadTop = 0
        val panePadBottom = 0

        val userMaxFraction = when {
            w >= 840 -> 0.66f
            w >= 600 -> 0.76f
            else -> 0.87f
        }

        // Effective chat reading height excludes header (~78dp) + composer (~104dp) + dock/IME allowance.
        val chromeBudget = if (imeVisible) 180 else 260
        val usableH = (h - chromeBudget).coerceAtLeast(180)

        val stepsMin = (usableH * 0.24f).roundToInt().coerceIn(96, 150)
        val stepsDefault = if (imeVisible) {
            (usableH * 0.36f).roundToInt().coerceIn(stepsMin, 210)
        } else {
            (usableH * 0.44f).roundToInt().coerceIn(150, 290)
        }
        val stepsMax = (h * 0.56f).roundToInt().coerceIn(stepsDefault + 40, 560)

        val liveStream = if (imeVisible) {
            (usableH * 0.34f).roundToInt().coerceIn(110, 195)
        } else {
            (usableH * 0.40f).roundToInt().coerceIn(150, 275)
        }

        val stepDetail = if (imeVisible) {
            (usableH * 0.26f).roundToInt().coerceIn(92, 160)
        } else {
            (usableH * 0.30f).roundToInt().coerceIn(120, 210)
        }

        val promptSpec = if (imeVisible) {
            (usableH * 0.32f).roundToInt().coerceIn(115, 190)
        } else {
            (usableH * 0.38f).roundToInt().coerceIn(150, 260)
        }

        return WindowMetrics(
            outerPadHDp = outerPadH,
            outerPadTopDp = outerPadTop,
            outerPadBottomDp = outerPadBottom,
            assistantPanePadHDp = panePadH,
            assistantPanePadTopDp = panePadTop,
            assistantPanePadBottomDp = panePadBottom,
            userBubbleMaxWidthFraction = userMaxFraction,
            stepsDefaultHeightDp = stepsDefault,
            stepsMinHeightDp = stepsMin,
            stepsMaxHeightDp = stepsMax,
            liveStreamHeightDp = liveStream,
            stepDetailMaxHeightDp = stepDetail,
            promptSpecMaxHeightDp = promptSpec,
            compactWelcome = h < 640 || imeVisible,
            dockClearanceDp = dockClearanceDp
        )
    }

    /**
     * Intelligently sizes an inline code/terminal preview window using BOTH the actual line count and available viewport.
     * - Short snippets (1–4 lines) hug their content instead of padding empty blank rows.
     * - Long snippets cap gracefully so they never hijack the screen or collide with the keyboard.
     */
    fun codeWindowHeightDp(
        screenHeightDp: Int,
        lineCount: Int,
        isWriting: Boolean,
        imeVisible: Boolean = false
    ): Int {
        val h = screenHeightDp.coerceAtLeast(320)
        val chrome = if (imeVisible) 180 else 255
        val usable = (h - chrome).coerceAtLeast(180)
        val maxCap = if (isWriting) {
            (usable * (if (imeVisible) 0.36f else 0.42f)).roundToInt().coerceIn(140, 260)
        } else {
            (usable * (if (imeVisible) 0.40f else 0.48f)).roundToInt().coerceIn(160, 320)
        }
        if (lineCount <= 0) return if (isWriting) 140 else 96
        // ~18.5dp per monospace line + 16dp vertical padding inside preview container
        val contentEstimate = (lineCount * 18.5f + 18f).roundToInt()
        val floor = if (isWriting) 92 else 46
        return contentEstimate.coerceIn(floor, maxCap)
    }

    /**
     * Computes intelligent minimum lines for the code preview: while actively streaming, reserves at least 3 lines
     * so the window doesn't jitter; once settled, never forces empty trailing lines under short snippets.
     */
    fun codeMinLines(lineCount: Int, isWriting: Boolean, windowLinesCap: Int): Int {
        val safeCap = windowLinesCap.coerceAtLeast(1)
        val safeLines = lineCount.coerceAtLeast(1)
        return if (isWriting) {
            safeLines.coerceIn(2, minOf(4, safeCap))
        } else {
            1
        }
    }

    /**
     * Clear horizontal breathing space on the opposite side of user bubbles so user prompts
     * stay cleanly anchored on the right side without congesting the center axis.
     */
    fun userOppositeMarginDp(screenWidthDp: Int): Int = when {
        screenWidthDp >= 840 -> 156
        screenWidthDp >= 600 -> 96
        screenWidthDp < 360 -> 40
        else -> 56
    }

    /**
     * Answers use the ENTIRE blank chat width and create their own layout from their
     * content — no reserved opposite-side margin. The user prompt keeps its boxed,
     * right-anchored treatment via [userOppositeMarginDp]; assistant content must
     * never be boxed into a pre-fixed pane.
     */
    fun assistantOppositeMarginDp(screenWidthDp: Int): Int = 0

    /**
     * Computes compact line-number gutter width padding (dp) so 1-digit snippets don't waste horizontal space.
     */
    fun lineNumberEndPaddingDp(totalLines: Int): Int = when {
        totalLines >= 1000 -> 10
        totalLines >= 100 -> 8
        else -> 6
    }
}
