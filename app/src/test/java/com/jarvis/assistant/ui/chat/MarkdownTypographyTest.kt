package com.jarvis.assistant.ui.chat

import com.jarvis.assistant.ui.chat.MarkdownTypography.Block
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTypographyTest {

    @Test fun headings_get_smaller_as_they_go_deeper_and_stay_above_body_size() {
        val scales = (1..4).map { MarkdownTypography.headingScale(it) }
        assertEquals(scales, scales.sortedDescending())
        assertTrue(scales.all { it >= 1f })
    }

    @Test fun heading_scale_and_tracking_clamp_outside_the_real_range() {
        assertEquals(MarkdownTypography.headingScale(1), MarkdownTypography.headingScale(0), 0.0001f)
        assertEquals(MarkdownTypography.headingScale(4), MarkdownTypography.headingScale(9), 0.0001f)
        assertEquals(MarkdownTypography.headingTracking(1), MarkdownTypography.headingTracking(-3), 0.0001f)
    }

    @Test fun bigger_headings_are_tracked_tighter() {
        assertTrue(MarkdownTypography.headingTracking(1) < MarkdownTypography.headingTracking(2))
        assertTrue(MarkdownTypography.headingTracking(2) < MarkdownTypography.headingTracking(3))
        assertEquals(0f, MarkdownTypography.headingTracking(4), 0.0001f)
    }

    @Test fun only_the_top_two_heading_levels_get_a_rule() {
        assertTrue(MarkdownTypography.underlined(1))
        assertTrue(MarkdownTypography.underlined(2))
        assertFalse(MarkdownTypography.underlined(3))
        assertFalse(MarkdownTypography.underlined(4))
    }

    @Test fun the_first_block_of_an_answer_never_gets_a_gap_above_it() {
        for (kind in Block.values()) {
            assertEquals(0, MarkdownTypography.gapDp(kind, null, blankLineBetween = false, headingLevel = 1))
        }
    }

    @Test fun a_heading_owns_more_space_than_a_paragraph_and_more_the_higher_it_is() {
        val h1 = MarkdownTypography.gapDp(Block.HEADING, Block.PARAGRAPH, false, 1)
        val h2 = MarkdownTypography.gapDp(Block.HEADING, Block.PARAGRAPH, false, 2)
        val h4 = MarkdownTypography.gapDp(Block.HEADING, Block.PARAGRAPH, false, 4)
        val para = MarkdownTypography.gapDp(Block.PARAGRAPH, Block.PARAGRAPH, false)
        assertTrue(h1 > h2)
        assertTrue(h2 > h4)
        assertTrue(h4 > para)
    }

    @Test fun items_of_one_list_sit_close_together() {
        assertEquals(
            MarkdownTypography.TIGHT_GAP_DP,
            MarkdownTypography.gapDp(Block.LIST, Block.LIST, blankLineBetween = false)
        )
        assertEquals(
            MarkdownTypography.TIGHT_GAP_DP,
            MarkdownTypography.gapDp(Block.TASK, Block.LIST, blankLineBetween = false)
        )
    }

    @Test fun a_blank_line_in_the_markdown_separates_two_lists() {
        assertEquals(
            MarkdownTypography.PARAGRAPH_GAP_DP,
            MarkdownTypography.gapDp(Block.LIST, Block.LIST, blankLineBetween = true)
        )
    }

    @Test fun a_list_after_a_paragraph_gets_a_full_breath() {
        assertEquals(
            MarkdownTypography.PARAGRAPH_GAP_DP,
            MarkdownTypography.gapDp(Block.LIST, Block.PARAGRAPH, blankLineBetween = false)
        )
    }

    @Test fun quotes_and_code_group_when_they_follow_their_own_kind() {
        assertEquals(MarkdownTypography.TIGHT_GAP_DP, MarkdownTypography.gapDp(Block.QUOTE, Block.QUOTE, false))
        assertEquals(MarkdownTypography.TIGHT_GAP_DP, MarkdownTypography.gapDp(Block.CODE, Block.CODE, false))
        assertTrue(MarkdownTypography.gapDp(Block.QUOTE, Block.PARAGRAPH, false) > MarkdownTypography.TIGHT_GAP_DP)
        assertTrue(MarkdownTypography.gapDp(Block.CODE, Block.PARAGRAPH, false) > MarkdownTypography.TIGHT_GAP_DP)
    }

    @Test fun a_horizontal_rule_is_the_widest_separator() {
        val ruleGap = MarkdownTypography.gapDp(Block.RULE, Block.PARAGRAPH, false)
        assertTrue(ruleGap >= MarkdownTypography.gapDp(Block.TABLE, Block.PARAGRAPH, false))
        assertTrue(ruleGap > MarkdownTypography.PARAGRAPH_GAP_DP)
    }

    @Test fun nesting_is_read_from_the_indent_and_capped_at_three() {
        assertEquals(0, MarkdownTypography.nestingLevel(""))
        assertEquals(1, MarkdownTypography.nestingLevel("  "))
        assertEquals(2, MarkdownTypography.nestingLevel("    "))
        assertEquals(2, MarkdownTypography.nestingLevel("\t"))
        assertEquals(3, MarkdownTypography.nestingLevel(" ".repeat(40)))
    }

    @Test fun indents_grow_with_nesting_and_text_always_hangs_past_the_marker() {
        var previous = -1
        for (lv in 0..3) {
            val indent = MarkdownTypography.listIndentDp(lv)
            assertTrue(indent > previous)
            previous = indent
            assertTrue(MarkdownTypography.listHangingDp(lv) > indent)
            assertTrue(MarkdownTypography.numberHangingDp(lv) > MarkdownTypography.taskHangingDp(lv))
            assertTrue(MarkdownTypography.taskHangingDp(lv) > MarkdownTypography.listHangingDp(lv))
        }
    }

    @Test fun every_line_of_an_answer_gets_a_little_extra_leading() {
        assertTrue(MarkdownTypography.READING_LEADING_DP in 1..6)
    }
}
