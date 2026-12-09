package com.jarvis.assistant.agent

import com.google.gson.JsonParser
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRobustnessTest {
    private val known = listOf("read_file", "write_file", "edit_file", "terminal_run", "search_files", "list_files", "todo_write", "web_search", "agent_explore")

    private val readSpec = ToolSpec("read_file", "x", listOf(ToolParam("path", required = true), ToolParam("max_chars", "integer")), Risk.READ, "files")
    private val todoSpec = ToolSpec("todo_write", "x", listOf(ToolParam("todos", "array", required = true)), Risk.READ, "tasks")
    private val flagSpec = ToolSpec("write_file", "x", listOf(ToolParam("path", required = true), ToolParam("content", required = true), ToolParam("overwrite", "boolean")), Risk.WRITE, "files")

    private fun call(name: String, json: String) =
        ToolCall("c1", name, JsonParser.parseString(json).asJsonObject, "test")

    @Test fun names_resolve_from_aliases_case_and_typos() {
        assertEquals("terminal_run", ToolCallRepair.resolveName("bash", known))
        assertEquals("read_file", ToolCallRepair.resolveName("ReadFile", known))
        assertEquals("read_file", ToolCallRepair.resolveName("functions.read_file", known))
        assertEquals("write_file", ToolCallRepair.resolveName("write_fil", known))
        assertEquals("todo_write", ToolCallRepair.resolveName("TodoWrite", known))
        assertNull(ToolCallRepair.resolveName("launch_rocket", known))
    }

    @Test fun argument_names_and_types_are_repaired() {
        val fixed = ToolCallRepair.repair(call("read", """{"file":"a.txt","max_chars":"500"}"""), listOf(readSpec))
        assertEquals("read_file", fixed.name)
        assertEquals("a.txt", fixed.args.get("path").asString)
        assertEquals(500, fixed.args.get("max_chars").asInt)
    }

    @Test fun string_lists_and_booleans_are_coerced() {
        val t = ToolCallRepair.repair(call("todo_write", """{"todos":"[\"[ ] a\",\"[~] b\"]"}"""), listOf(todoSpec))
        assertEquals(2, t.args.getAsJsonArray("todos").size())
        val w = ToolCallRepair.repair(call("write_file", """{"path":"a","content":"x","overwrite":"true"}"""), listOf(flagSpec))
        assertTrue(w.args.get("overwrite").asBoolean)
    }

    @Test fun a_correct_call_is_left_alone() {
        val c = call("read_file", """{"path":"a.txt"}""")
        assertEquals(c, ToolCallRepair.repair(c, listOf(readSpec)))
    }

    @Test fun promises_without_a_tool_call_are_nudged_but_answers_are_not() {
        assertTrue(NarratedNotActed.shouldNudge("I'm creating your website now...", 0, 0))
        assertTrue(NarratedNotActed.shouldNudge("Main abhi bana raha hu", 0, 1))
        assertFalse(NarratedNotActed.shouldNudge("I'm creating your website now...", 0, 2))
        assertFalse(NarratedNotActed.shouldNudge("Done. The site is ready in projects/site.", 3, 0))
        assertFalse(NarratedNotActed.shouldNudge("Which colour should I use?", 0, 0))
    }

    @Test fun slash_commands_add_their_rules() {
        assertTrue(SlashCommands.directiveFor("/plan build a game").contains("PLAN MODE"))
        assertEquals("", SlashCommands.directiveFor("plan something"))
        assertEquals("", SlashCommands.directiveFor("/unknown x"))
    }

    @Test fun hooks_flag_invalid_json_and_survive_crashing_hooks() {
        val bad = ToolCall("1", "write_file", JsonParser.parseString("""{"path":"a.json","content":"{a:1,}"}""").asJsonObject, "t")
        val out = ToolHooks.runPost(bad, ToolResult.Ok("Wrote a.json")) as ToolResult.Ok
        assertTrue(out.output.contains("not valid JSON"))
        val good = ToolCall("2", "write_file", JsonParser.parseString("""{"path":"a.json","content":"{\"a\":1}"}""").asJsonObject, "t")
        assertEquals("Wrote a.json", (ToolHooks.runPost(good, ToolResult.Ok("Wrote a.json")) as ToolResult.Ok).output)
        ToolHooks.addPost { _, _ -> throw IllegalStateException("boom") }
        assertEquals("Wrote a.json", (ToolHooks.runPost(good, ToolResult.Ok("Wrote a.json")) as ToolResult.Ok).output)
    }
}

class ModelProfileTest {
    @Test fun small_models_are_weak_and_big_ones_strong() {
        assertEquals(ModelStrength.WEAK, ModelProfile.classify("llama-3.1-8b-instant"))
        assertEquals(ModelStrength.WEAK, ModelProfile.classify("qwen2.5-7b-instruct"))
        assertEquals(ModelStrength.WEAK, ModelProfile.classify("gemini-2.0-flash-lite"))
        assertEquals(ModelStrength.STRONG, ModelProfile.classify("claude-sonnet-4"))
        assertEquals(ModelStrength.STRONG, ModelProfile.classify("deepseek-r1"))
        assertEquals(ModelStrength.MEDIUM, ModelProfile.classify("llama-3.3-70b-versatile"))
        assertEquals(ModelStrength.MEDIUM, ModelProfile.classify("gpt-4o-mini"))
        assertEquals(ModelStrength.MEDIUM, ModelProfile.classify(""))
    }

    @Test fun only_weak_models_get_the_step_by_step_rules() {
        assertEquals("", ModelProfile.directive(ModelStrength.STRONG))
        assertTrue(ModelProfile.directive(ModelStrength.WEAK).contains("todo_write"))
    }

    @Test fun spoken_mode_names_work_like_slash_commands() {
        assertTrue(SlashCommands.directiveFor("plan mode, build a todo app").contains("PLAN MODE"))
        assertEquals("", SlashCommands.directiveFor("let's plan the weekend"))
    }
}
