package com.jarvis.assistant.util

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Android compiles patterns with ICU, which rejects a literal closing brace that the desktop JVM accepts, so such a
 * pattern passes unit tests and then throws PatternSyntaxException on the phone. This reads the sources instead.
 */
class AndroidRegexCompatibilityTest {
    private val rawPattern = Regex("Regex\\(\\s*\"\"\"(.*?)\"\"\"")

    private fun hasLoneClosingBrace(pattern: String): Boolean {
        val rest = pattern
            .replace(Regex("\\$\\{[^\\}]*\\}"), "x")
            .replace(Regex("\\\\[pPxN]\\{[^\\}]*\\}"), "x")
            .replace(Regex("\\\\."), "x")
            .replace(Regex("\\[\\^?\\]?(?:[^\\]\\[]|\\[[^\\]]*\\])*\\]"), "c")
            .replace(Regex("\\{\\d+(,\\d*)?\\}"), "q")
        return '}' in rest
    }

    @Test fun detectsThePatternThatBrokeImageSearch() {
        assertTrue(hasLoneClosingBrace("""\sm="(\{[^"]*})""" + "\""))
        assertTrue(!hasLoneClosingBrace("""\sm="(\{[^"]*\})""" + "\""))
    }

    @Test fun noRawPatternHasALiteralClosingBraceWithoutEscape() {
        val root = File("src/main/java").takeIf { it.isDirectory } ?: File("app/src/main/java")
        val broken = root.walkTopDown().filter { it.extension == "kt" }.flatMap { file ->
            file.readLines().asSequence().mapIndexedNotNull { index, line ->
                val found = rawPattern.findAll(line).any { hasLoneClosingBrace(it.groupValues[1]) }
                if (found) "${file.name}:${index + 1}" else null
            }
        }.toList()
        assertTrue("Escape the closing brace in: $broken", broken.isEmpty())
    }
}
