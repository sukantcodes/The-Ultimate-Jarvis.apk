package com.jarvis.assistant.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AgentCoreTest {

    @Test fun todo_parse_reads_status_prefixes() {
        val items = TodoBoard.parse(listOf("[x] Plan", "[~] Build", "[ ] Test", "Deploy"))
        assertEquals(listOf(TodoStatus.DONE, TodoStatus.IN_PROGRESS, TodoStatus.PENDING, TodoStatus.PENDING), items.map { it.status })
        assertEquals("Build", items[1].text)
    }

    @Test fun todo_allows_parallel_steps_up_to_the_limit() {
        assertNull(TodoBoard.validate(TodoBoard.parse(listOf("[~] A", "[~] B"))))
        val tooMany = (1..TodoBoard.MAX_ACTIVE + 1).map { "[~] $it" }
        assertNotNull(TodoBoard.validate(TodoBoard.parse(tooMany)))
    }

    @Test fun todo_empty_list_is_rejected() {
        assertNotNull(TodoBoard.validate(emptyList()))
    }

    @Test fun todo_render_counts_done_steps() {
        val text = TodoBoard.render(TodoBoard.parse(listOf("[x] A", "[~] B")))
        assertTrue(text.startsWith("Todo list (1/2 done)"))
    }

    @Test fun todo_nudge_tells_the_model_what_comes_next() {
        assertTrue(TodoBoard.nudge(TodoBoard.parse(listOf("[x] A", "[x] B"))).contains("final report"))
        assertTrue(TodoBoard.nudge(TodoBoard.parse(listOf("[x] A", "[ ] B"))).contains("next pending"))
    }

    @Test fun read_tracker_blocks_unread_and_stale_files() {
        val f = Files.createTempFile("track", ".txt").toFile()
        try {
            f.writeText("one")
            FileReadTracker.forget(f)
            assertNotNull(FileReadTracker.checkBeforeEdit(f, "a.txt"))
            FileReadTracker.markKnown(f)
            assertNull(FileReadTracker.checkBeforeEdit(f, "a.txt"))
            f.writeText("two")
            f.setLastModified(f.lastModified() + 5_000)
            assertTrue(FileReadTracker.checkBeforeEdit(f, "a.txt")!!.contains("changed"))
        } finally { f.delete(); FileReadTracker.clear() }
    }

    @Test fun project_memory_reads_workspace_rules_and_ignores_missing() {
        val dir = Files.createTempDirectory("ws").toFile()
        val none = File(dir, "nowhere")
        try {
            assertEquals("", AgentPrompt.projectMemory(dir, none))
            File(dir, "JARVIS.md").writeText("Always use Kotlin.")
            val out = AgentPrompt.projectMemory(dir, none)
            assertTrue(out.contains("Always use Kotlin."))
            assertTrue(out.contains("STANDING INSTRUCTIONS"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun operating_manual_covers_the_core_agent_rules() {
        val m = AgentPrompt.OPERATING_MANUAL
        listOf("todo_write", "edit_file", "parallel", "VERIFYING", "REPORTING").forEach { assertTrue(it, m.contains(it)) }
    }

    @Test fun voice_rules_are_short_and_cover_acting_not_promising() {
        val v = AgentPrompt.VOICE_RULES
        assertTrue(v.length < 1200)
        listOf("todo_write", "agent_explore", "exact tool names").forEach { assertTrue(it, v.contains(it)) }
    }
}

class AgentRolesTest {
    @Test fun explorer_and_reviewer_cannot_change_anything() {
        val writers = setOf("write_file", "edit_file", "append_file", "make_directory", "terminal_run", "delete_path", "move_path")
        listOf(AgentRoles.EXPLORE, AgentRoles.REVIEW).forEach { r ->
            assertTrue(r.toolName, r.allowed.none { it in writers })
            assertEquals(com.jarvis.assistant.tools.Risk.READ, r.risk)
        }
    }

    @Test fun worker_can_write_files_but_not_run_programs_or_start_agents() {
        val w = AgentRoles.WORKER.allowed
        assertTrue("write_file" in w && "edit_file" in w)
        assertTrue(w.none { it == "terminal_run" || it.startsWith("agent_") })
    }

    @Test fun no_helper_can_start_another_helper() {
        AgentRoles.ALL.forEach { r -> assertTrue(r.toolName, r.allowed.none { it.startsWith("agent_") }) }
    }

    @Test fun helper_names_are_unique_and_the_worker_asks_for_verification() {
        assertEquals(AgentRoles.ALL.size, AgentRoles.ALL.map { it.toolName }.toSet().size)
        assertTrue(AgentRoles.WORKER.resultNote.contains("agent_review"))
    }
}
