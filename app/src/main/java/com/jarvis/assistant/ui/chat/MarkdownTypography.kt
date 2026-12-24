package com.jarvis.assistant.ui.chat

/**
 * The reading rhythm of an assistant answer, expressed as plain numbers.
 *
 * Kept free of Android so every heading size, every gap between blocks and every list indent can be checked by fast
 * JVM tests. [MarkdownRenderer] is the only caller; it turns these numbers into spans.
 *
 * The scale is built around one idea: vertical space should say what a block *is*. A heading owns the space above it,
 * list items that belong together sit close, and a new paragraph gets one clear breath.
 */
object MarkdownTypography {

    /** The kinds of block an answer is made of. Used to pick the gap between two neighbours. */
    enum class Block { PARAGRAPH, HEADING, LIST, TASK, QUOTE, CODE, TABLE, RULE }

    /** One clear breath between paragraphs: wider than a list item, narrower than a heading. */
    const val PARAGRAPH_GAP_DP = 12

    /** Items of the same list belong together, so they sit close. */
    const val TIGHT_GAP_DP = 6

    /** Extra leading added to every line of an answer so long replies stay easy to read. */
    const val READING_LEADING_DP = 2

    /**
     * Relative text size of a heading against body text. The editorial scale: a level-1 heading is a display line,
     * level-2 a section title, and the deeper levels stay close to body size so they read as labels, not titles.
     */
    fun headingScale(level: Int): Float = when (level.coerceIn(1, 4)) {
        1 -> 1.34f
        2 -> 1.22f
        3 -> 1.12f
        else -> 1.0f
    }

    /** Bigger headings are tracked tighter, so large titles never look loose. In em, as TextPaint wants it. */
    fun headingTracking(level: Int): Float = when (level.coerceIn(1, 4)) {
        1 -> -0.022f
        2 -> -0.014f
        3 -> -0.007f
        else -> 0f
    }

    /**
     * Space above a block.
     *
     * [previous] is the block before it, or null at the very start of the answer (no answer ever opens with a gap).
     * [blankLineBetween] is true when the author left an empty line in the markdown, which separates two lists that
     * would otherwise be glued together.
     */
    fun gapDp(
        kind: Block,
        previous: Block?,
        blankLineBetween: Boolean,
        headingLevel: Int = 0
    ): Int {
        if (previous == null) return 0
        return when (kind) {
            Block.HEADING -> when (headingLevel.coerceIn(1, 4)) {
                1 -> 22
                2 -> 19
                3 -> 16
                else -> 13
            }
            Block.LIST, Block.TASK ->
                if (!blankLineBetween && (previous == Block.LIST || previous == Block.TASK)) TIGHT_GAP_DP
                else PARAGRAPH_GAP_DP
            Block.QUOTE -> if (!blankLineBetween && previous == Block.QUOTE) TIGHT_GAP_DP else 12
            Block.CODE -> if (previous == Block.CODE) TIGHT_GAP_DP else 12
            Block.TABLE -> 12
            Block.RULE -> 16
            Block.PARAGRAPH -> PARAGRAPH_GAP_DP
        }
    }

    /** How far a nested list is pushed in. Nesting is capped at three so deep lists stay on screen. */
    fun listIndentDp(level: Int): Int = 14 * level.coerceIn(0, 3)

    /** Where the text of a bulleted item lines up, so wrapped lines hang under the first word, not under the bullet. */
    fun listHangingDp(level: Int): Int = listIndentDp(level) + 16

    /** Numbers are wider than bullets, so numbered items hang a little further in. */
    fun numberHangingDp(level: Int): Int = listIndentDp(level) + 22

    /** Check boxes sit between the two. */
    fun taskHangingDp(level: Int): Int = listIndentDp(level) + 20

    /** Indent level of a list item from the spaces in front of it. Tabs count as four spaces. */
    fun nestingLevel(indent: String): Int = (indent.replace("\t", "    ").length / 2).coerceIn(0, 3)
}
