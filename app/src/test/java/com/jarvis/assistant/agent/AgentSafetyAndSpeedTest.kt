package com.jarvis.assistant.agent

import com.google.gson.JsonParser
import com.jarvis.assistant.tools.ToolBackend
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AgentSafetyAndSpeedTest {

    @Test fun workers_with_separate_files_run_together_and_overlapping_ones_do_not() {
        val ids = PathClaims.parallelIds(
            listOf(
                "a" to listOf("site/style.css"),
                "b" to listOf("site/app.js"),
                "c" to listOf("site"),            // the whole folder overlaps both a and b
                "d" to emptyList()                 // no claim: never parallel
            )
        )
        assertTrue(ids.isEmpty())
        val ok = PathClaims.parallelIds(listOf("a" to listOf("site/style.css"), "b" to listOf("site/app.js"), "c" to listOf("docs/")))
        assertEquals(setOf("a", "b", "c"), ok)
    }

    @Test fun absolute_and_relative_paths_are_treated_as_possibly_the_same_place() {
        assertTrue(PathClaims.overlaps(listOf("/data/x/workspace/site"), listOf("site/a.js")))
        assertTrue(PathClaims.overlaps(listOf("../x"), listOf("y")))
        assertFalse(PathClaims.overlaps(listOf("a/one.txt"), listOf("a/two.txt")))
    }

    @Test fun a_folder_claim_covers_files_inside_it_but_not_a_lookalike_sibling() {
        val claim = File("/ws/site")
        assertTrue(PathClaims.covers(claim, File("/ws/site/css/a.css")))
        assertTrue(PathClaims.covers(claim, File("/ws/site")))
        assertFalse(PathClaims.covers(claim, File("/ws/site-old/a.css")))
    }

    @Test fun placeholders_are_caught_but_real_code_is_not_flagged() {
        assertNotNull(WorkChecks.placeholder("function a(){}\n// ... rest of the code here\n"))
        assertNotNull(WorkChecks.placeholder("<body>\n<!-- ... -->\n</body>"))
        assertNotNull(WorkChecks.placeholder("// TODO: implement login"))
        assertNull(WorkChecks.placeholder("const all = [...items, ...more];\nconsole.log('done');"))
        assertNull(WorkChecks.placeholder("function rest(a, ...args) { return args.length }"))
    }

    @Test fun verify_reports_missing_empty_placeholder_and_broken_files() {
        val dir = Files.createTempDirectory("wc").toFile()
        try {
            File(dir, "ok.js").writeText("console.log(1);")
            File(dir, "empty.css").writeText("")
            File(dir, "p.py").writeText("def f():\n    # ... rest of the code\n")
            File(dir, "bad.json").writeText("{a:1,}")
            File(dir, "cut.html").writeText("<html><body>hi")
            val problems = WorkChecks.verify(listOf(dir, File(dir, "missing.txt")))
            assertTrue(problems.any { it.contains("empty.css") && it.contains("empty") })
            assertTrue(problems.any { it.contains("p.py") && it.contains("placeholder") })
            assertTrue(problems.any { it.contains("bad.json") && it.contains("JSON") })
            assertTrue(problems.any { it.contains("cut.html") && it.contains("</html>") })
            assertTrue(problems.any { it.contains("missing.txt") })
            assertFalse(problems.any { it.contains("ok.js") })
        } finally { dir.deleteRecursively() }
    }

    private class Fake : ToolBackend {
        val ran = ArrayList<String>()
        override fun specs(): List<ToolSpec> = emptyList()
        override suspend fun execute(call: ToolCall): ToolResult { ran += call.name; return ToolResult.Ok("ran ${call.name}") }
    }

    private fun call(name: String, path: String) =
        ToolCall("1", name, JsonParser.parseString("""{"path":"$path"}""").asJsonObject, "t")

    @Test fun a_scoped_worker_can_write_only_inside_its_files() = runBlocking {
        val inner = Fake()
        val root = File("/ws")
        val backend = RestrictedBackend(
            inner, AgentRoles.WORKER.allowed,
            writeScope = listOf(File(root, "site/style.css")),
            resolve = { File(root, it) }
        )
        assertTrue(backend.execute(call("write_file", "site/style.css")) is ToolResult.Ok)
        assertTrue(backend.execute(call("write_file", "site/app.js")) is ToolResult.Denied)
        assertTrue(backend.execute(call("read_file", "site/app.js")) is ToolResult.Ok)       // reading is not limited
        assertTrue(backend.execute(call("terminal_run", "x")) is ToolResult.Denied)          // not an allowed tool at all
        assertEquals(listOf("write_file", "read_file"), inner.ran)
    }

    @Test fun every_helper_has_a_round_and_time_limit() {
        AgentRoles.ALL.forEach { r ->
            assertTrue(r.toolName, r.maxRounds in 1..60)
            assertTrue(r.toolName, r.budgetMs in 30_000L..600_000L)
        }
        assertTrue(AgentRoles.WORKER.scoped)
        assertFalse(AgentRoles.EXPLORE.scoped)
    }

    @Test fun placeholder_hook_warns_the_model_right_after_it_writes_one() {
        val c = ToolCall("1", "write_file", JsonParser.parseString("""{"path":"a.js","content":"// ... rest of the code\n"}""").asJsonObject, "t")
        val out = ToolHooks.runPost(c, ToolResult.Ok("Wrote a.js")) as ToolResult.Ok
        assertTrue(out.output.contains("WARNING"))
        val good = ToolCall("2", "write_file", JsonParser.parseString("""{"path":"a.js","content":"console.log(1);"}""").asJsonObject, "t")
        assertEquals("Wrote a.js", (ToolHooks.runPost(good, ToolResult.Ok("Wrote a.js")) as ToolResult.Ok).output)
    }
}
