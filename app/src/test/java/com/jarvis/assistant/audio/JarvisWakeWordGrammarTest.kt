package com.jarvis.assistant.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisWakeWordGrammarTest {
    @Test
    fun acceptsOnlyConfiguredFinalPhrases() {
        JarvisWakeWordGrammar.phrases.forEach { phrase ->
            assertTrue("Expected wake phrase: $phrase", JarvisWakeWordGrammar.isValidFinalPhrase(phrase))
        }
    }

    @Test
    fun rejectsUnknownNoiseAndSentencesContainingWakePhrase() {
        assertFalse(JarvisWakeWordGrammar.isValidFinalPhrase("[unk]"))
        assertFalse(JarvisWakeWordGrammar.isValidFinalPhrase("music"))
        assertFalse(JarvisWakeWordGrammar.isValidFinalPhrase("please hey jarvis open music"))
    }

    @Test
    fun normalizesCaseAndWhitespace() {
        assertTrue(JarvisWakeWordGrammar.isValidFinalPhrase("  HEY   JARVIS  "))
    }

    @Test
    fun grammarAndValidationPhraseSetsStayAligned() {
        val jsonPhrases = Regex("\"([^\"]+)\"")
            .findAll(JarvisWakeWordGrammar.VOSK_JSON)
            .map { it.groupValues[1] }
            .filter { it != JarvisWakeWordGrammar.UNKNOWN_TOKEN }
            .toSet()
        assertTrue(jsonPhrases.containsAll(JarvisWakeWordGrammar.phrases))
        assertTrue(JarvisWakeWordGrammar.phrases.containsAll(jsonPhrases))
    }

    @Test
    fun grammarKeepsTheUnknownTokenSoNoiseIsNotForcedIntoAWakePhrase() {
        assertTrue(JarvisWakeWordGrammar.VOSK_JSON.contains("\"[unk]\""))
    }

    @Test
    fun kyraaIsWokenBySayingKaiRaaAfterAGreeting() {
        assertTrue(JarvisWakeWordGrammar.isValidFinalPhrase("hey kai ra"))
        assertTrue(JarvisWakeWordGrammar.isValidFinalPhrase("hello kai rah"))
        assertTrue(JarvisWakeWordGrammar.isValidFinalPhrase("suno kai ra"))
        assertFalse(JarvisWakeWordGrammar.isValidFinalPhrase("kai ra"))
        assertFalse(JarvisWakeWordGrammar.isValidFinalPhrase("hey kai"))
        assertTrue(JarvisWakeWordGrammar.isKyraaWord("kai"))
        assertFalse(JarvisWakeWordGrammar.isKyraaWord("jarvis"))
    }

    @Test
    fun kyraaIsWokenWithAGreetingOnly() {
        assertTrue(JarvisWakeWordGrammar.isValidFinalPhrase("hey kyraa"))
        assertTrue(JarvisWakeWordGrammar.isValidFinalPhrase("hello kira"))
        assertFalse(JarvisWakeWordGrammar.isValidFinalPhrase("kyraa"))
        assertFalse(JarvisWakeWordGrammar.isValidFinalPhrase("kira"))
    }
}
