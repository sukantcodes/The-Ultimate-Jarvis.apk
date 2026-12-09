package com.jarvis.assistant.study.coding

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LiveCodingRouterTest {

    @Before
    fun setUp() = LiveCodingSessionStore.clear()

    @After
    fun tearDown() = LiveCodingSessionStore.clear()

    @Test
    fun codingRequestActivatesAndCreatesSession() {
        val d = LiveCodingRouter.route("Teach me Python functions") { "fixed-id" }
        assertTrue(d.activate)
        assertEquals(CodingIntentDetector.Intent.LIVE_CODING, d.intent)
        assertEquals("Python", d.language)
        assertEquals("functions", d.concept)
        assertNotNull(d.session)
        assertEquals("fixed-id", d.session!!.sessionId)
        // Session is registered so the Chatbox can reopen it.
        assertEquals(d.session, LiveCodingSessionStore.latest())
    }

    @Test
    fun recursionRequestWithoutLanguageDefaultsToPython() {
        val d = LiveCodingRouter.route("Explain recursion with an example")
        assertTrue(d.activate)
        assertEquals("Python", d.language)
        assertEquals("recursion", d.concept)
    }

    @Test
    fun ordinaryChatDoesNotActivateOrCreateSession() {
        val d = LiveCodingRouter.route("What's the weather like today?")
        assertFalse(d.activate)
        assertNull(d.session)
        assertEquals(0, LiveCodingSessionStore.size())
    }

    @Test
    fun textOnlyRequestStaysGeneralEducationNoBoard() {
        val d = LiveCodingRouter.route("Explain Python functions in words only, no code editor")
        assertFalse(d.activate)
        assertNull(d.session)
    }

    @Test
    fun examPhrasingSelectsExamMode() {
        val d = LiveCodingRouter.route("Teach me Java methods, exam mode, no hints")
        assertTrue(d.activate)
        assertEquals("Java", d.language)
        assertEquals(LiveCodingMode.EXAM, d.mode)
    }

    @Test
    fun lessonAndChallengeRebuildFromDecision() {
        val d = LiveCodingRouter.route("Explain recursion in python")
        val lesson = LiveCodingRouter.lessonFor(d.language, d.concept)
        val challenge = LiveCodingRouter.challengeFor(d.language, d.concept)
        assertTrue(lesson.isValid)
        assertEquals("recursion", lesson.concept)
        assertTrue(lesson.fullCode.contains("factorial"))
        assertEquals("factorial", challenge.functionName)
        assertEquals(3, challenge.hints.size)
    }

    @Test
    fun conceptExtractionPrefersSpecificConcept() {
        assertEquals("recursion", LiveCodingRouter.conceptOf("explain recursion"))
        assertEquals("loops", LiveCodingRouter.conceptOf("teach me for loops"))
        assertEquals("classes", LiveCodingRouter.conceptOf("object oriented programming"))
        assertEquals("basics", LiveCodingRouter.conceptOf("help me write some code"))
    }
}
