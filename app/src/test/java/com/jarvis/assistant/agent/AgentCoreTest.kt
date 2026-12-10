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

    @Test fun todo_allows_only_one_step_in_progress() {
        val items = TodoBoard.parse(listOf("[~] A", "[~] B"))
        assertNotNull(TodoBoard.validate(items))
        assertNull(TodoBoard.validate(TodoBoard.parse(listOf("[x] A", "[~] B", "[ ] C"))))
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
