package com.jarvis.assistant.ui.chat

import com.jarvis.assistant.provider.ActivityStep
import com.jarvis.assistant.provider.OpStatus
import com.jarvis.assistant.provider.StepState
import com.jarvis.assistant.provider.TurnActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityChecklistTest {

    private fun step(
        id: String,
        tool: String = "read_file",
        target: String = "a.txt",
        state: StepState = StepState.RUNNING,
        op: OpStatus? = null
    ) = ActivityStep(id, tool, target, "text", state, "$tool $target", opStatus = op)

    private fun running(vararg steps: ActivityStep, percent: Int = -1) =
        TurnActivity(turnId = "t", startedAt = 1_000L, steps = steps.toList(), percent = percent)

    private fun ended(vararg steps: ActivityStep, failed: Boolean = false, interrupted: Boolean = false) =
        TurnActivity(turnId = "t", startedAt = 1_000L, endedAt = 9_000L, steps = steps.toList(), failed = failed, interrupted = interrupted)

    @Test fun no_steps_means_an_empty_list_and_never_invented_tasks() {
        val a = running()
        assertTrue(ActivityChecklist.rows(a).isEmpty())
        assertEquals("Starting", ActivityChecklist.summary(a).text)
    }

    @Test fun rows_follow_the_real_steps_in_order() {
        val a = running(
            step("s1", state = StepState.DONE),
            step("s2", tool = "write_file", target = "index.html", state = StepState.RUNNING)
        )
        val rows = ActivityChecklist.rows(a)
        assertEquals(listOf("s1", "s2"), rows.map { it.id })
        assertEquals(ChecklistMark.DONE, rows[0].mark)
        assertEquals(ChecklistMark.ACTIVE, rows[1].mark)
        assertEquals("Writing index.html", rows[1].label)
    }

    @Test fun a_failed_step_is_shown_failed_and_counted() {
        val a = running(step("s1", state = StepState.FAILED), step("s2", state = StepState.DONE))
        val s = ActivityChecklist.summary(a)
        assertEquals(1, s.failed)
        assertEquals(1, s.done)
        assertEquals("1 done \u00B7 1 failed", s.text)
    }

    @Test fun percent_is_shown_only_when_the_work_reports_it_and_is_still_running() {
        assertNull(ActivityChecklist.summary(running(step("s1"), percent = -1)).percent)
        assertEquals(42, ActivityChecklist.summary(running(step("s1"), percent = 42)).percent)
        assertEquals(0, ActivityChecklist.summary(running(step("s1"), percent = 0)).percent)
        val finished = TurnActivity("t", 1_000L, endedAt = 5_000L, steps = listOf(step("s1", state = StepState.DONE)), percent = 80)
        assertNull(ActivityChecklist.summary(finished).percent)
    }

    @Test fun percent_is_never_guessed_from_step_counts() {
        val a = running(step("s1", state = StepState.DONE), step("s2", state = StepState.DONE), step("s3"))
        assertNull(ActivityChecklist.summary(a).percent)
    }

    @Test fun phase_reflects_how_the_job_really_ended() {
        assertEquals(ChecklistPhase.RUNNING, ActivityChecklist.phase(running()))
        assertEquals(ChecklistPhase.DONE, ActivityChecklist.phase(ended(step("s1", state = StepState.DONE))))
        assertEquals(ChecklistPhase.FAILED, ActivityChecklist.phase(ended(step("s1", state = StepState.FAILED), failed = true)))
        assertEquals(ChecklistPhase.INTERRUPTED, ActivityChecklist.phase(ended(step("s1", state = StepState.DONE), interrupted = true)))
    }

    @Test fun interrupted_wins_over_failed() {
        assertEquals(ChecklistPhase.INTERRUPTED, ActivityChecklist.phase(ended(failed = true, interrupted = true)))
    }

    @Test fun a_running_step_inside_a_finished_job_never_keeps_spinning() {
        val okJob = ended(step("s1", state = StepState.RUNNING))
        assertEquals(ChecklistMark.DONE, ActivityChecklist.rows(okJob).single().mark)
        val failedJob = ended(step("s1", state = StepState.RUNNING), failed = true)
        assertEquals(ChecklistMark.FAILED, ActivityChecklist.rows(failedJob).single().mark)
        val stoppedJob = ended(step("s1", state = StepState.RUNNING), interrupted = true)
        assertEquals(ChecklistMark.FAILED, ActivityChecklist.rows(stoppedJob).single().mark)
    }

    @Test fun finished_summary_reads_done_of_total() {
        val a = ended(step("s1", state = StepState.DONE), step("s2", state = StepState.DONE), step("s3", state = StepState.DONE))
        assertEquals("3 of 3 done", ActivityChecklist.summary(a).text)
    }

    @Test fun running_summary_counts_done_and_running() {
        val a = running(step("s1", state = StepState.DONE), step("s2"))
        assertEquals("1 done \u00B7 1 running", ActivityChecklist.summary(a).text)
    }

    @Test fun cached_steps_are_flagged() {
        val a = running(step("s1", state = StepState.DONE, op = OpStatus.SKIPPED), step("s2", state = StepState.DONE, op = OpStatus.COMPLETED))
        val rows = ActivityChecklist.rows(a)
        assertTrue(rows[0].cached)
        assertFalse(rows[1].cached)
    }

    @Test fun labels_use_friendly_verbs_and_humanize_unknown_tools() {
        assertEquals("Running ls -la", ActivityChecklist.label(step("s1", tool = "terminal_run", target = "ls -la")))
        assertEquals("Web search kotlin flow", ActivityChecklist.label(step("s1", tool = "web_search", target = "kotlin flow")))
        assertEquals("Reading", ActivityChecklist.label(step("s1", tool = "read_file", target = "")))
        assertEquals("Working", ActivityChecklist.label(step("s1", tool = "", target = "")))
    }

    @Test fun long_multiline_targets_are_collapsed_to_one_short_line() {
        val long = "line one\n\n   line two " + "x".repeat(200)
        val label = ActivityChecklist.label(step("s1", tool = "terminal_run", target = long))
        assertFalse(label.contains('\n'))
        assertTrue(label.startsWith("Running line one line two"))
        assertTrue(label.endsWith("\u2026"))
        assertTrue(label.length <= "Running ".length + 80)
    }
}
