package com.jarvis.assistant.tools.interaction

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.jarvis.assistant.provider.DailyUsageTracker
import com.jarvis.assistant.tools.memory.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SectionFFeaturesTest {

    @Test
    fun askUserToolParsesArrayAndFallbackStringChoicesAndConsumesCleanly() {
        val argsArr = JsonObject().apply {
            add("choices", JsonArray().apply { add("Yes"); add("No"); add("Yes"); add("Later"); add("Maybe"); add("Extra") })
        }
        val parsed = AskUserTool.parseChoices(argsArr)
        // Deduplicated and capped at 4 choices
        assertEquals(listOf("Yes", "No", "Later", "Maybe"), parsed)

        val prompt = AskUserPromptBus.show("Deploy now?", listOf("Yes", "Wait"))
        assertNotNull(prompt)
        assertEquals("Deploy now?", AskUserPromptBus.activePrompt.value?.question)
        AskUserPromptBus.consume(prompt!!.id)
        assertNull(AskUserPromptBus.activePrompt.value)
    }

    @Test
    fun memoryReplaceOrSaveReplacesOldFactInsteadOfDuplicating() {
        val tmp = File.createTempFile("jarvis_mem_test_", ".json").apply { delete(); deleteOnExit() }
        val store = MemoryStore(tmp)
        store.save("My favorite color is blue", "preference")
        assertEquals(1, store.list().size)

        store.replaceOrSave("favorite color", "My favorite color is emerald green", "preference")
        val after = store.list()
        assertEquals(1, after.size)
        assertTrue(after[0].text.contains("emerald green"))
        assertTrue(after.none { it.text.contains("blue") })
        tmp.delete()
    }

    @Test
    fun dailyUsageTrackerFingerprintsKeysSafelyAndFormatsResetCountdown() {
        val fp = DailyUsageTracker.fingerprintKey("Gemini", "AIzaSecretValue1234")
        assertTrue(fp.contains("gemini"))
        assertTrue(fp.endsWith("1234"))
        assertTrue(!fp.contains("SecretValue"))

        val countdown = DailyUsageTracker.resetCountdownText()
        assertTrue(countdown.contains("h") || countdown.contains("m"))
    }
}
