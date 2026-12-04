package com.jarvis.assistant.provider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CraftLibraryTest {
    @Test fun creationRequestsGetTheMatchingSkills() {
        val site = CraftLibrary.forRequest("Create a 3d website for my bakery")
        assertTrue(site.contains("DESIGN RULES") && site.contains("three@0.160.0") && site.contains("BUILD FAST"))
        assertTrue(CraftLibrary.forRequest("make a snake game").contains("GAME RULES"))
        assertTrue(CraftLibrary.forRequest("make a PDF about solar power").contains("DOCUMENT CRAFT"))
    }

    @Test fun ordinaryChatGetsNothing() {
        assertEquals("", CraftLibrary.forRequest("what is the weather like today"))
    }
}
