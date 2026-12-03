package com.jarvis.assistant.gmail

import com.jarvis.assistant.provider.WorkJournal
import com.jarvis.assistant.provider.WorkJournalStore
import com.jarvis.assistant.selfimprove.ObservationLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SkillHubSerializationTest {

    @Test
    fun parameterizedTypeTokensWorkWithoutAnonymousSignatureDependency() {
        var stored: String? = null
        val obsLog = ObservationLog(
            read = { stored },
            write = { stored = it }
        )
        val saved = obsLog.add("test", "Release shrinker signature check succeeded")
        assertTrue(saved != null)
        val reloaded = obsLog.list()
        assertEquals(1, reloaded.size)
        assertEquals("Release shrinker signature check succeeded", reloaded.single().text)

        val tempDir = Files.createTempDirectory("jarvis-journal-test").toFile()
        try {
            val journalFile = File(tempDir, "journals.json")
            val store1 = WorkJournalStore(journalFile)
            store1.begin("t1", "Check Gmail")
            store1.finished("t1")

            val store2 = WorkJournalStore(journalFile)
            assertTrue(journalFile.isFile)
            // Completed journal reloads cleanly without crashing in TypeToken creation
            assertEquals(null, store2.latestResumable())
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
