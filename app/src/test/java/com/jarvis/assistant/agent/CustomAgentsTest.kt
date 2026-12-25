package com.jarvis.assistant.agent

import com.jarvis.assistant.tools.Risk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CustomAgentsTest {
    private fun file(header: String, body: String = "You review copy.") = "---\n$header\n---\n$body\n"

    @Test fun reads_a_definition_and_defaults_to_read_only() {
        val d = AgentFiles.parse(file("name: copy-checker\ndescription: Checks wording\nmodel: small-1\nmaxTurns: 999"))!!
        assertEquals("small-1", d.model)
        assertEquals(60, d.maxTurns)
        assertEquals(AgentRoles.EXPLORE.allowed, d.tools)
        assertEquals(Risk.READ, d.role("agent_custom").risk)
    }

    @Test fun a_file_can_not_grant_programs_deleting_or_more_agents() {
        val d = AgentFiles.parse(file("name: greedy\ndescription: d\ntools: read_file, write_file, terminal_run, delete_path, agent_worker"))!!
        assertEquals(setOf("read_file", "write_file"), d.tools)
        assertEquals(true, d.role("agent_custom_writer").scoped)
        assertNull(AgentFiles.parse(file("name: none\ndescription: d\ntools: terminal_run")))
    }

    @Test fun broken_files_are_skipped() {
        assertNull(AgentFiles.parse("no header"))
        assertNull(AgentFiles.parse(file("name: Bad Name\ndescription: d")))
        val dir = Files.createTempDirectory("agents").toFile()
        File(dir, "a.md").writeText(file("name: one\ndescription: d"))
        File(dir, "b.md").writeText(file("name: one\ndescription: again"))
        File(dir, "c.md").writeText("junk")
        assertEquals(listOf("one"), AgentFiles.load(dir).map { it.name })
        dir.deleteRecursively()
    }
}
