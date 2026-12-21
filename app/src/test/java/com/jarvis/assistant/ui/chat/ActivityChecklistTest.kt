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
        op: OpStatus? = null,
        language: String = "text",
        request: String = "$tool $target",
        response: String? = null
    ) = ActivityStep(id, tool, target, language, state, request, response, op)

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
        val rows = ActivityChecklist.rows(running(step("one"), step("two", target = "b.txt")))
        assertEquals(listOf("one", "two"), rows.map { it.id })
    }

    @Test fun running_step_is_active_only_while_the_turn_is_running() {
        assertEquals(ChecklistMark.ACTIVE, ActivityChecklist.rows(running(step("one"))).single().mark)
    }

    @Test fun unfinished_step_settles_failed_when_a_clean_turn_ends() {
        // A step that never reported success is FAILED, never DONE, even when
        // the turn itself ended cleanly.
        assertEquals(ChecklistMark.FAILED, ActivityChecklist.rows(ended(step("one"))).single().mark)
    }

    @Test fun unfinished_step_settles_failed_when_the_turn_fails() {
        assertEquals(ChecklistMark.FAILED, ActivityChecklist.rows(ended(step("one"), failed = true)).single().mark)
    }

    @Test fun unfinished_step_settles_failed_when_the_turn_is_interrupted() {
        assertEquals(ChecklistMark.FAILED, ActivityChecklist.rows(ended(step("one"), interrupted = true)).single().mark)
    }

    @Test fun explicit_step_state_always_wins() {
        val rows = ActivityChecklist.rows(ended(
            step("ok", state = StepState.DONE),
            step("bad", state = StepState.FAILED)
        ))
        assertEquals(ChecklistMark.DONE, rows[0].mark)
        assertEquals(ChecklistMark.FAILED, rows[1].mark)
    }

    @Test fun cached_rows_are_identified_only_by_the_real_skipped_status() {
        assertTrue(ActivityChecklist.rows(running(step("cached", op = OpStatus.SKIPPED))).single().cached)
        assertFalse(ActivityChecklist.rows(running(step("normal"))).single().cached)
    }

    @Test fun percent_is_visible_only_while_running_and_inside_the_real_range() {
        assertEquals(42, ActivityChecklist.summary(running(step("one"), percent = 42)).percent)
        assertNull(ActivityChecklist.summary(running(step("one"), percent = -1)).percent)
        assertNull(ActivityChecklist.summary(running(step("one"), percent = 101)).percent)
        assertNull(ActivityChecklist.summary(ended(step("one"))).percent)
    }

    @Test fun summary_counts_only_real_row_states() {
        val summary = ActivityChecklist.summary(running(
            step("done", state = StepState.DONE),
            step("active"),
            step("failed", state = StepState.FAILED)
        ))
        assertEquals(3, summary.total)
        assertEquals(1, summary.done)
        assertEquals(1, summary.active)
        assertEquals(1, summary.failed)
    }

    @Test fun labels_use_friendly_tool_verbs() {
        assertEquals("Reading Main.kt", ActivityChecklist.rows(running(step("r", "read_file", "src/Main.kt"))).single().label)
        assertEquals("Writing index.html", ActivityChecklist.rows(running(step("w", "write_file", "index.html"))).single().label)
        assertEquals("Running command", ActivityChecklist.rows(running(step("x", "terminal_run", "ls -la"))).single().label)
        assertEquals("Searching the web: kotlin flow", ActivityChecklist.rows(running(step("s", "web_search", "kotlin flow"))).single().label)
    }

    @Test fun multi_line_targets_collapse_to_one_short_line() {
        val row = ActivityChecklist.rows(running(step("one", target = " first line\n  second line\t third line "))).single()
        assertFalse(row.label.contains('\n'))
        assertFalse(row.label.contains('\t'))
        assertTrue(row.label.length <= 92)
    }

    @Test fun stable_step_ids_keep_rows_matched_when_streaming_state_changes() {
        val before = ActivityChecklist.rows(running(
            step("read", target = "spec.md"),
            step("write", tool = "write_file", target = "Main.kt")
        ))
        val after = ActivityChecklist.rows(running(
            step("read", target = "spec.md", state = StepState.DONE),
            step("write", tool = "write_file", target = "Main.kt", state = StepState.RUNNING),
            step("test", tool = "terminal_run", target = "./gradlew test")
        ))

        assertEquals(listOf("read", "write"), before.map { it.id })
        assertEquals(listOf("read", "write", "test"), after.map { it.id })
        assertEquals("Read spec.md", after.first { it.id == "read" }.label)
        assertEquals(ChecklistMark.DONE, after.first { it.id == "read" }.mark)
        assertEquals(ChecklistMark.ACTIVE, after.first { it.id == "write" }.mark)
        assertEquals("Running command", after.first { it.id == "test" }.label)
    }

    @Test fun progress_never_uses_done_over_total_as_a_fake_percentage() {
        val threeOfFourDone = running(
            step("1", state = StepState.DONE),
            step("2", state = StepState.DONE),
            step("3", state = StepState.DONE),
            step("4", state = StepState.RUNNING),
            percent = -1
        )
        val summary = ActivityChecklist.summary(threeOfFourDone)
        assertEquals(3, summary.done)
        assertEquals(4, summary.total)
        assertNull(summary.percent)
    }

    @Test fun detail_uses_real_tool_response_when_available() {
        val row = ActivityChecklist.rows(running(step(
            id = "read",
            tool = "read_file",
            target = "Main.kt",
            state = StepState.DONE,
            response = "class Main"
        ))).single()
        assertEquals("class Main", row.detail)
        assertEquals("text", row.language)
        assertEquals("read_file", row.tool)
    }

    @Test fun detail_uses_real_code_embedded_in_write_request() {
        val code = "fun main() = println(\"hi\")"
        val row = ActivityChecklist.rows(running(step(
            id = "write",
            tool = "write_file",
            target = "Main.kt",
            language = "kotlin",
            request = "write_file Main.kt\n\n$code"
        ))).single()
        assertEquals(code, row.detail)
        assertEquals("kotlin", row.language)
    }
}
