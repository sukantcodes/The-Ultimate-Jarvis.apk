package com.jarvis.assistant.selfimprove

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolRegistry
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.Workspace
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

private class FakeApi : SelfImproveApi {
    var proposeResult: SelfImproveResult<Proposal> = SelfImproveResult.Ok(
        Proposal("p1", "Fix clamp", "problem", "plan", "low", "draft", null, null, null, "")
    )
    var listResult: SelfImproveResult<List<Proposal>> = SelfImproveResult.Ok(emptyList())
    var proposeCalls = 0
    var lastHints: List<String> = emptyList()
    override suspend fun propose(title: String, problem: String, plan: String, risk: String, filesHint: List<String>): SelfImproveResult<Proposal> {
        proposeCalls++
        lastHints = filesHint
        return proposeResult
    }
    override suspend fun list() = listResult
    override suspend fun status(): SelfImproveResult<PipelineStatus> = SelfImproveResult.Error
    override suspend fun approve(id: String): SelfImproveResult<Proposal> = SelfImproveResult.Error
    override suspend fun reject(id: String): SelfImproveResult<Proposal> = SelfImproveResult.Error
    override suspend fun resume(): SelfImproveResult<Unit> = SelfImproveResult.Error
}

class SelfImproveToolsTest {
    private val dir: File = Files.createTempDirectory("jarvis-si").toFile()
    private val ctx = object : ToolContext { override val workspace = Workspace(dir) }
    private var stored: String? = null
    private val log = ObservationLog({ stored }, { stored = it })
    private val api = FakeApi()
    private var owner = true
    private val tools = SelfImproveTools(log, api) { owner }

    @After fun cleanup() { dir.deleteRecursively() }

    private fun tool(name: String): Tool = tools.all().first { it.spec.name == name }
    private fun args(json: String): JsonObject = JsonParser.parseString(json).asJsonObject
    private fun run(name: String, json: String = "{}"): ToolResult = runBlocking { tool(name).run(args(json), ctx) }

    private val goodPropose = """{"title":"Fix the clamp","problem":"clamp returns negative numbers for negative input","plan":"Return zero when the value is below zero and add a test.","risk":"low"}"""

    @Test fun everyToolBelongsToTheOwnerOnlyGroup() {
        assertEquals(5, tools.all().size)
        tools.all().forEach { assertEquals(SelfImproveAccess.GROUP, it.spec.group) }
    }

    @Test fun toolNamesAreValidForTheRegistry() {
        val registry = ToolRegistry()
        tools.all().forEach(registry::register)
        assertEquals(5, registry.specs().size)
    }

    @Test fun nonOwnersGetTheSameAnswerAsForAToolThatDoesNotExist() {
        owner = false
        tools.all().forEach { t ->
            val r = runBlocking { t.run(args(goodPropose), ctx) }
            assertEquals("Error: There is no tool named \"${t.spec.name}\".", r.text)
        }
        assertEquals(0, api.proposeCalls)
        assertTrue(log.list().isEmpty())
    }

    @Test fun registryHidesTheToolsFromEveryoneButTheOwner() {
        val registry = ToolRegistry()
        tools.all().forEach(registry::register)
        registry.visibility = { SelfImproveAccess.canSee(it, owner = false) }
        assertTrue(registry.specs().isEmpty())
        assertNull(registry.get("self_improve_propose"))
        assertTrue(registry.all().isEmpty())
        registry.visibility = { SelfImproveAccess.canSee(it, owner = true) }
        assertNotNull(registry.get("self_improve_propose"))
        assertEquals(5, registry.specs().size)
    }

    @Test fun noteIsSavedAndListed() {
        assertTrue(run("self_improve_note", """{"text":"The weather tool fails every morning"}""").isOk)
        val listed = run("self_improve_observations").text
        assertTrue(listed, listed.contains("The weather tool fails every morning"))
    }

    @Test fun aTooShortNoteIsRefusedWithAnExplanation() {
        val r = run("self_improve_note", """{"text":"bad"}""")
        assertFalse(r.isOk)
    }

    @Test fun emptyObservationsSayNothingNoted() {
        assertEquals("Nothing noted.", run("self_improve_observations").text)
    }

    @Test fun dismissForgetsANote() {
        val id = log.add("jarvis", "a problem worth forgetting")!!.id
        assertTrue(run("self_improve_dismiss", """{"id":"$id"}""").isOk)
        assertFalse(run("self_improve_dismiss", """{"id":"$id"}""").isOk)
    }

    @Test fun proposeCreatesADraftAndTellsTheOwnerWhereToApprove() {
        val r = run("self_improve_propose", goodPropose)
        assertTrue(r.text, r.isOk)
        assertTrue(r.text.contains("Settings"))
        assertTrue(r.text.contains("password"))
        assertEquals(1, api.proposeCalls)
    }

    @Test fun proposeForgetsTheNoteItCameFrom() {
        val id = log.add("jarvis", "clamp returns negative numbers")!!.id
        run("self_improve_propose", goodPropose.dropLast(1) + ""","note_id":"$id"}""")
        assertTrue(log.list().isEmpty())
    }

    @Test fun invalidProposalsNeverReachTheServer() {
        val bad = listOf(
            """{"title":"x","problem":"clamp returns negative numbers for negative input","plan":"Return zero when the value is below zero.","risk":"low"}""",
            """{"title":"Fix the clamp","problem":"short","plan":"Return zero when the value is below zero.","risk":"low"}""",
            """{"title":"Fix the clamp","problem":"clamp returns negative numbers for negative input","plan":"short","risk":"low"}""",
            """{"title":"Fix the clamp","problem":"clamp returns negative numbers for negative input","plan":"Return zero when the value is below zero.","risk":"extreme"}"""
        )
        bad.forEach { assertFalse(it, run("self_improve_propose", it).isOk) }
        assertEquals(0, api.proposeCalls)
    }

    @Test fun onlyPlainFilePathsAreForwardedAsHints() {
        val json = goodPropose.dropLast(1) + ""","files_hint":["app/src/main/java/A.kt","../../etc/passwd x","ok.kt",5]}"""
        run("self_improve_propose", json)
        assertEquals(listOf("app/src/main/java/A.kt", "ok.kt"), api.lastHints)
    }

    @Test fun aMalformedHintTypeDoesNotCrashTheTool() {
        val json = goodPropose.dropLast(1) + ""","files_hint":"not an array"}"""
        assertTrue(run("self_improve_propose", json).isOk)
        assertTrue(api.lastHints.isEmpty())
    }

    @Test fun serverRefusalsAreExplainedInPlainWords() {
        api.proposeResult = SelfImproveResult.Refused("rate_limited", "Daily limit of new proposals reached.")
        assertEquals("Error: Daily limit of new proposals reached.", run("self_improve_propose", goodPropose).text)
        api.proposeResult = SelfImproveResult.Network
        assertTrue(run("self_improve_propose", goodPropose).text.contains("could not reach"))
        api.proposeResult = SelfImproveResult.Unavailable
        assertTrue(run("self_improve_propose", goodPropose).text.contains("not available"))
    }

    @Test fun aFailedProposalKeepsTheNote() {
        api.proposeResult = SelfImproveResult.Error
        val id = log.add("jarvis", "clamp returns negative numbers")!!.id
        run("self_improve_propose", goodPropose.dropLast(1) + ""","note_id":"$id"}""")
        assertEquals(1, log.list().size)
    }

    @Test fun statusListsProposalsWithTheirPlainStatus() {
        api.listResult = SelfImproveResult.Ok(listOf(Proposal("p1", "Fix clamp", "p", "q", "low", "published", null, null, "Merged and published.", "")))
        val text = run("self_improve_status").text
        assertTrue(text, text.contains("Fix clamp"))
        assertTrue(text, text.contains("Published to your phone"))
        assertTrue(text, text.contains("Merged and published."))
    }

    @Test fun statusWithNothingSaysSo() {
        assertEquals("No proposals yet.", run("self_improve_status").text)
    }

    @Test fun proposeIsNetworkRiskSoItAsksBeforeRunning() {
        assertEquals(com.jarvis.assistant.tools.Risk.NETWORK, tool("self_improve_propose").spec.risk)
        val d = tool("self_improve_propose").describe(args(goodPropose))
        assertTrue(d, d.contains("Fix the clamp"))
        assertTrue(d, d.contains("approve it with your password"))
    }

    @Test fun validateMatchesTheServerLimits() {
        val t = "a".repeat(5); val p = "a".repeat(20); val l = "a".repeat(20)
        assertNull(SelfImproveTools.validate(t, p, l, "low"))
        assertNotNull(SelfImproveTools.validate("a".repeat(4), p, l, "low"))
        assertNotNull(SelfImproveTools.validate("a".repeat(121), p, l, "low"))
        assertNotNull(SelfImproveTools.validate(t, "a".repeat(19), l, "low"))
        assertNotNull(SelfImproveTools.validate(t, "a".repeat(2001), l, "low"))
        assertNotNull(SelfImproveTools.validate(t, p, "a".repeat(4001), "low"))
        assertNotNull(SelfImproveTools.validate(t, p, l, "LOW"))
    }
}
