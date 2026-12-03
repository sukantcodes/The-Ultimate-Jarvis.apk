package com.jarvis.assistant.selfimprove

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfImprovePromptTest {
    private fun obs(id: String, text: String, count: Int = 1) = Observation(id, "tool:x", text, count, 1L, 2L)

    @Test fun explainsTheDiscussFirstRuleAndTheApprovalStep() {
        val text = SelfImprovePrompt.section(emptyList())
        assertTrue(text.contains("agreed in THIS conversation"))
        assertTrue(text.contains("cannot approve"))
        assertTrue(text.contains("password"))
        assertTrue(text.contains("self_improve_propose"))
    }

    @Test fun statesTheLimitsHonestly() {
        val text = SelfImprovePrompt.section(emptyList())
        assertTrue(text.contains("can never be changed automatically"))
        assertTrue(text.contains("published"))
    }

    @Test fun listsNothingWhenThereAreNoNotes() {
        assertFalse(SelfImprovePrompt.section(emptyList()).contains("have not discussed yet"))
    }

    @Test fun listsNotesWithIdsAndCounts() {
        val text = SelfImprovePrompt.section(listOf(obs("ab12", "search keeps timing out", 3)))
        assertTrue(text.contains("[ab12] search keeps timing out (seen 3 times)"))
    }

    @Test fun neverListsMoreThanFiveNotes() {
        val many = (1..9).map { obs("id$it", "problem number $it") }
        val text = SelfImprovePrompt.section(many)
        assertTrue(text.contains("[id5]"))
        assertFalse(text.contains("[id6]"))
    }
}
