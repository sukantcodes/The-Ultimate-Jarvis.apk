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
    fun alternatePersonaNamesDoNotWakeStandbyAssistant() {
        listOf(
            "hey kai ra", "hello kai rah", "suno kai ra", "kai ra", "hey kai",
            "hey kyraa", "hello kira", "kyraa", "kira",
            "hey venom", "hello k2", "suno ultron", "hey vision", "hey friday", "hey edith", "hey ares", "hey hal"
        ).forEach {
            assertFalse("Alternate persona must not wake on standby: $it", JarvisWakeWordGrammar.isValidFinalPhrase(it))
        }
        assertTrue(JarvisWakeWordGrammar.isKyraaWord("kai"))
        assertFalse(JarvisWakeWordGrammar.isKyraaWord("jarvis"))
    }

    @Test
    fun everyday_words_and_a_bare_name_do_not_wake_a_sleeping_assistant() {
        listOf("jarvis", "ok jarvis", "okay jarvis", "hi jarvis", "sun jarvis", "wake up jarvis", "jarvis jarvis", "okay kai ra", "hi kyraa").forEach {
            assertFalse(it, JarvisWakeWordGrammar.isValidFinalPhrase(it))
        }
        listOf("hey jarvis", "hello jarvis", "suno jarvis").forEach {
            assertTrue(it, JarvisWakeWordGrammar.isValidFinalPhrase(it))
        }
    }
}
