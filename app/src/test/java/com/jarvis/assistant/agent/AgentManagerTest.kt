package com.jarvis.assistant.agent

import com.google.gson.JsonParser
import com.jarvis.assistant.tools.ToolCall
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AgentManagerTest {
    private suspend fun AgentManager.waitFor(id: String, status: AgentStatus) =
        withTimeout(5_000) { while (get(id)?.status != status) delay(10) }

    @Test fun background_runs_finish_and_survive_a_restart() = runBlocking {
        val dir = Files.createTempDirectory("runs").toFile()
        val manager = AgentManager(dir)
        val done = manager.startBackground("agent_explore", "look", emptyList()) { "found it" }
        manager.waitFor(done.id, AgentStatus.DONE)
        assertEquals("found it", AgentManager(dir).get(done.id)?.report)
        dir.deleteRecursively()
        Unit
    }

    @Test fun writers_can_not_share_files_and_stop_frees_them() = runBlocking {
        val manager = AgentManager(null)
        val first = manager.startBackground("agent_worker", "a", listOf("site")) { awaitCancellation() }
        assertThrows(IllegalStateException::class.java) {
            manager.startBackground("agent_worker", "b", listOf("site/a.css")) { "" }
        }
        assertEquals(true, manager.stop(first.id))
        assertEquals(AgentStatus.STOPPED, manager.get(first.id)?.status)
        val next = manager.startBackground("agent_worker", "b", listOf("site/a.css")) { "ok" }
        manager.waitFor(next.id, AgentStatus.DONE)
    }

    @Test fun stopping_a_waited_for_agent_lets_the_caller_carry_on() = runBlocking {
        val manager = AgentManager(null)
        var reply = ""
        val caller = launch { reply = manager.runForeground("agent_plan", "p", emptyList(), {}) { awaitCancellation() } }
        withTimeout(5_000) { while (manager.list().isEmpty()) delay(10) }
        delay(20)
        manager.stop(manager.list().first().id)
        caller.join()
        assertEquals("The user stopped this agent before it finished.", reply)
    }

    @Test fun memory_keeps_marked_lines_and_hooks_block() {
        val dir = Files.createTempDirectory("extras").toFile()
        val notes = File(dir, "m.md")
        AgentMemory.absorb("done\nREMEMBER: likes short replies", notes)
        assertEquals("- likes short replies\n", notes.readText())
        val hooks = File(dir, "hooks.json")
        hooks.writeText("""{"block":[{"tool":"write_file","contains":".env"}]}""")
        fun call(path: String) = ToolCall("1", "write_file", JsonParser.parseString("""{"path":"$path"}""").asJsonObject, "t")
        assertNotNull(AgentHooks.blocked(hooks, call("app/.env")))
        assertNull(AgentHooks.blocked(hooks, call("a.txt")))
        dir.deleteRecursively()
    }
}
