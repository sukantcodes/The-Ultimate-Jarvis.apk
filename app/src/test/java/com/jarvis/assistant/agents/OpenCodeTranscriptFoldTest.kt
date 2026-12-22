package com.jarvis.assistant.agents

import com.google.gson.JsonParser
import com.jarvis.assistant.agents.model.AgentMessage
import com.jarvis.assistant.agents.opencode.OpenCodeTranscriptFold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeTranscriptFoldTest {

    @Test
    fun foldsLiveStreamingTextReasoningToolsPermissionsAndTokens() {
        val fold = OpenCodeTranscriptFold("ses_1")
        fold.addLocalPrompt("msg_u1", "Fix the bug in Main.kt")

        // Enqueue echoes local user message -> marks not pending
        fold.applyEvent(
            "session.inbox.enqueued",
            JsonParser.parseString("""{"inboxID":"msg_u1","item":{"type":"user","payload":{"text":"Fix the bug in Main.kt"}}}""").asJsonObject
        )
        fold.applyEvent("session.execution.started", JsonParser.parseString("""{}""").asJsonObject)
        assertTrue(fold.isTurnActive)

        fold.applyEvent(
            "session.step.started",
            JsonParser.parseString("""{"assistantMessageID":"msg_a1","model":{"providerID":"anthropic","id":"claude-sonnet-4"},"agent":"build"}""").asJsonObject
        )
        fold.applyEvent(
            "session.reasoning.delta",
            JsonParser.parseString("""{"assistantMessageID":"msg_a1","ordinal":0,"delta":"Checking null guard..."}""").asJsonObject
        )
        fold.applyEvent(
            "session.tool.input.started",
            JsonParser.parseString("""{"assistantMessageID":"msg_a1","id":"call_1","name":"shell"}""").asJsonObject
        )
        fold.applyEvent(
            "session.tool.called",
            JsonParser.parseString("""{"assistantMessageID":"msg_a1","id":"call_1","name":"shell","input":{"command":"./gradlew test"}}""").asJsonObject
        )
        // Permission raised while tool awaits user decision
        fold.applyEvent(
            "permission.asked",
            JsonParser.parseString("""{"id":"perm_1","sessionID":"ses_1","action":"shell","resources":["./gradlew test"],"source":{"id":"call_1","messageID":"msg_a1"}}""").asJsonObject
        )
        assertEquals(1, fold.pendingPermissions.size)
        assertTrue(fold.snapshot().last().tools.first().awaitingPermission)

        // Reply clears awaiting flag
        fold.applyEvent("permission.replied", JsonParser.parseString("""{"requestID":"perm_1"}""").asJsonObject)
        assertTrue(fold.pendingPermissions.isEmpty())

        fold.applyEvent(
            "session.tool.success",
            JsonParser.parseString("""{"assistantMessageID":"msg_a1","id":"call_1","content":[{"type":"text","text":"BUILD SUCCESSFUL"}],"metadata":{"exit":0}}""").asJsonObject
        )
        fold.applyEvent(
            "session.text.delta",
            JsonParser.parseString("""{"assistantMessageID":"msg_a1","ordinal":0,"delta":"Fixed and verified."}""").asJsonObject
        )
        fold.applyEvent(
            "session.step.ended",
            JsonParser.parseString("""{"assistantMessageID":"msg_a1","tokens":{"input":120,"output":45,"reasoning":20},"cost":0.0025}""").asJsonObject
        )
        fold.applyEvent("session.execution.succeeded", JsonParser.parseString("""{}""").asJsonObject)

        assertFalse(fold.isTurnActive)
        val snap = fold.snapshot()
        assertEquals(2, snap.size)
        assertEquals(AgentMessage.Role.USER, snap[0].role)
        assertFalse(snap[0].isPendingLocal)

        val assistant = snap[1]
        assertEquals("anthropic/claude-sonnet-4", assistant.model)
        assertEquals("build", assistant.agentRole)
        assertEquals("Checking null guard...", assistant.reasoning)
        assertEquals("Fixed and verified.", assistant.text)
        assertEquals(1, assistant.tools.size)
        assertEquals("SUCCESS", assistant.tools[0].status)
        assertEquals(0, assistant.tools[0].exitCode)
        assertEquals("BUILD SUCCESSFUL", assistant.tools[0].output)
        assertEquals(120L, assistant.tokens.input)
        assertEquals(45L, assistant.tokens.output)
        assertEquals(0.0025, assistant.tokens.costUsd, 0.00001)
    }

    @Test
    fun loadsStoredHistoryAndMarksInterruptedToolsWhenInactive() {
        val fold = OpenCodeTranscriptFold("ses_2")
        val stored = listOf(
            JsonParser.parseString("""{"id":"u1","type":"user","text":"Inspect repo","time":{"created":100}}""").asJsonObject,
            JsonParser.parseString(
                """{"id":"a1","type":"assistant","time":{"created":200},"model":{"providerID":"openai","id":"gpt-4o"},
                   "content":[{"type":"tool","id":"t1","name":"read","state":{"status":"running","input":{"path":"README.md"},"content":[]}}]}"""
            ).asJsonObject
        )
        fold.loadHistory(stored, activeOnServer = false)
        val snap = fold.snapshot()
        assertEquals(2, snap.size)
        assertEquals("TERMINATED", snap[1].tools[0].status)
        assertFalse(snap[1].isStreaming)
    }

    @Test
    fun handlesRetryNoticeCompactionRenameAndExecutionFailure() {
        val fold = OpenCodeTranscriptFold("ses_3")
        fold.applyEvent("session.retry.scheduled", JsonParser.parseString("""{"attempt":2,"error":{"message":"rate limit"}}""").asJsonObject)
        assertTrue(fold.retryNotice!!.contains("rate limit"))
        fold.applyEvent("session.compaction.started", JsonParser.parseString("""{}""").asJsonObject)
        assertTrue(fold.compacting)
        fold.applyEvent("session.renamed", JsonParser.parseString("""{"title":"Refactor Auth"}""").asJsonObject)
        assertEquals("Refactor Auth", fold.lastTitle)
        fold.applyEvent("session.execution.failed", JsonParser.parseString("""{"error":{"name":"ProviderError","message":"Invalid API key"}}""").asJsonObject)
        assertFalse(fold.isTurnActive)
        assertFalse(fold.compacting)
        assertEquals(AgentMessage.Role.ERROR, fold.snapshot().last().role)
        assertEquals("Invalid API key", fold.snapshot().last().errorMessage)
    }
}
