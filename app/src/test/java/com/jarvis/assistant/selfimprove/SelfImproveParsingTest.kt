package com.jarvis.assistant.selfimprove

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfImproveParsingTest {
    private fun obj(json: String) = JsonParser.parseString(json).asJsonObject

    @Test fun parsesAFullProposal() {
        val p = SelfImproveParsing.proposal(obj("""{"id":"abc","title":"Fix clamp","problem":"p","plan":"q","risk":"medium","status":"running","pr_url":"https://github.com/o/r/pull/3","run_url":"https://github.com/o/r/actions/runs/9","result_summary":"ok","updated_at":"2026-12-02T10:00:00Z"}"""))!!
        assertEquals("abc", p.id)
        assertEquals("medium", p.risk)
        assertEquals("https://github.com/o/r/pull/3", p.prUrl)
        assertTrue(p.isActive)
        assertFalse(p.isDraft)
    }

    @Test fun missingOptionalFieldsGetSafeDefaults() {
        val p = SelfImproveParsing.proposal(obj("""{"id":"abc","title":"Fix clamp"}"""))!!
        assertEquals("draft", p.status)
        assertEquals("low", p.risk)
        assertNull(p.prUrl)
        assertTrue(p.isDraft)
    }

    @Test fun aProposalWithoutIdOrTitleIsDropped() {
        assertNull(SelfImproveParsing.proposal(obj("""{"title":"No id"}""")))
        assertNull(SelfImproveParsing.proposal(obj("""{"id":"x"}""")))
        assertNull(SelfImproveParsing.proposal(obj("""{"id":"x","title":"   "}""")))
    }

    @Test fun nullAndWrongTypedFieldsDoNotCrash() {
        val p = SelfImproveParsing.proposal(obj("""{"id":"x","title":"t","pr_url":null,"risk":{"a":1},"status":5}"""))!!
        assertNull(p.prUrl)
        assertEquals("low", p.risk)
    }

    @Test fun listSkipsBrokenEntries() {
        val list = SelfImproveParsing.proposals(obj("""{"proposals":[{"id":"a","title":"One"},5,{"title":"no id"},{"id":"b","title":"Two"}]}"""))
        assertEquals(listOf("a", "b"), list.map { it.id })
    }

    @Test fun listWithoutArrayIsEmpty() {
        assertTrue(SelfImproveParsing.proposals(obj("""{"proposals":"nope"}""")).isEmpty())
        assertTrue(SelfImproveParsing.proposals(obj("{}")).isEmpty())
    }

    @Test fun parsesPipelineStatus() {
        val s = SelfImproveParsing.status(obj("""{"paused":true,"running":false,"runs_today":1,"max_runs_per_day":2,"open_drafts":3,"configured":true}"""))
        assertTrue(s.paused)
        assertEquals(1, s.runsToday)
        assertEquals(2, s.maxRunsPerDay)
        assertTrue(s.configured)
    }

    @Test fun statusDefaultsAreTheCautiousOnes() {
        val s = SelfImproveParsing.status(obj("{}"))
        assertFalse(s.configured)
        assertFalse(s.paused)
        assertEquals(0, s.runsToday)
    }

    @Test fun everyStatusHasAPlainLabel() {
        val statuses = listOf("draft", "approved", "running", "pr_open", "merged", "published", "failed", "rejected")
        statuses.forEach { st ->
            val p = SelfImproveParsing.proposal(obj("""{"id":"x","title":"t","status":"$st"}"""))!!
            assertFalse(st, p.statusLabel == st)
        }
    }
}
