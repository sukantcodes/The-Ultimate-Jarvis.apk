package com.jarvis.assistant.agents

import android.content.Context
import com.jarvis.assistant.agents.core.AgentRegistry
import com.jarvis.assistant.agents.model.AgentConversation
import com.jarvis.assistant.agents.model.AgentKind
import com.jarvis.assistant.agents.model.AgentMessage
import com.jarvis.assistant.agents.opencode.OpenCodePreferences
import com.jarvis.assistant.agents.opencode.OpenCodeSessionStore
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.data.repository.ChatRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AgentsIsolationRoboTest {

    @Test
    fun agentsRegistryOnlyMarksOpenCodeOperational() {
        val all = AgentRegistry.listAll()
        assertEquals(AgentKind.entries.size, all.size)
        assertEquals(listOf(AgentKind.OPENCODE), all.filter { it.operational }.map { it.kind })
        assertFalse(AgentRegistry.isOperational(AgentKind.CLAUDE))
        assertFalse(AgentRegistry.isOperational(AgentKind.CODEX))
        assertFalse(AgentRegistry.isOperational(AgentKind.AGY))
        assertFalse(AgentRegistry.isOperational(AgentKind.DSH))
        assertFalse(AgentRegistry.isOperational(AgentKind.LOCAL))
    }

    @Test
    fun openCodePreferencesAndSessionsAreCompletelyIsolatedFromMainChat() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        val mainPrefs = AppPreferences(ctx)
        val mainRepo = ChatRepository(mainPrefs)
        mainRepo.addTurn("Main chat prompt", "Main chat answer")
        val mainModelBefore = mainPrefs.aiModel

        val ocPrefs = OpenCodePreferences(ctx)
        val ocStore = OpenCodeSessionStore(ctx)
        ocPrefs.setDefaultModelId("anthropic/claude-sonnet-4")
        ocPrefs.setSessionModel("ses_a", "openrouter/model-a")
        ocPrefs.setSessionModel("ses_b", "openai/gpt-4o")
        ocPrefs.setSessionVariant("ses_a", "high")

        val convA = AgentConversation(id = "ses_a", title = "Alpha", modelId = "openrouter/model-a")
        val convB = AgentConversation(id = "ses_b", title = "Beta", modelId = "openai/gpt-4o")
        ocStore.saveSessions(listOf(convA, convB))
        ocStore.saveMessages(
            "ses_a",
            listOf(AgentMessage(id = "m1", role = AgentMessage.Role.USER, text = "Hello OpenCode"))
        )

        // Switching Agents Mode model/sessions MUST NOT alter Main Chat history or settings
        assertEquals(mainModelBefore, mainPrefs.aiModel)
        assertEquals(1, mainRepo.turns.value.size)
        assertEquals("Main chat prompt", mainRepo.turns.value[0].userTranscript)

        // Independent per-session OpenCode persistence
        assertEquals("openrouter/model-a", ocPrefs.sessionModel("ses_a"))
        assertEquals("openai/gpt-4o", ocPrefs.sessionModel("ses_b"))
        assertNotEquals(ocPrefs.sessionModel("ses_a"), ocPrefs.sessionModel("ses_b"))
        assertEquals("high", ocPrefs.sessionVariant("ses_a"))

        // Re-reading from disk recovers both sessions & messages cleanly
        val reloaded = OpenCodeSessionStore(ctx)
        assertEquals(2, reloaded.loadSessions().size)
        assertEquals("Hello OpenCode", reloaded.loadMessages("ses_a")[0].text)
        assertTrue(reloaded.loadMessages("ses_b").isEmpty())
    }
}
