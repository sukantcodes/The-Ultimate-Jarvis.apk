package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Test

class CodeIndenterTest {

    @Test fun pythonColonAddsFourSpaces() {
        assertEquals("    ", CodeIndenter.nextIndent("def add(a, b):\n", "Python"))
    }

    @Test fun pythonNestedColonKeepsStacking() {
        assertEquals("        ", CodeIndenter.nextIndent("def f():\n    if x:\n", "Python"))
    }

    @Test fun pythonPlainLineKeepsIndent() {
        assertEquals("    ", CodeIndenter.nextIndent("def f():\n    total = 0\n", "Python"))
    }

    @Test fun braceLanguageAddsTwoSpaces() {
        assertEquals("  ", CodeIndenter.nextIndent("function add(a, b) {\n", "JavaScript"))
    }

    @Test fun braceLanguageKeepsIndentWithoutOpener() {
        assertEquals("  ", CodeIndenter.nextIndent("function f() {\n  const x = 1;\n", "JavaScript"))
    }

    @Test fun topLevelStartsAtColumnZero() {
        assertEquals("", CodeIndenter.nextIndent("x = 1\n", "Python"))
    }

    @Test fun alsoWorksWhenCaretTextDoesNotEndInNewline() {
        assertEquals("    ", CodeIndenter.nextIndent("def f():", "Python"))
        assertEquals("  ", CodeIndenter.nextIndent("function f() {", "JavaScript"))
    }

    @Test fun indentUnitDiffersByLanguage() {
        assertEquals("    ", CodeIndenter.indentUnit("python"))
        assertEquals("  ", CodeIndenter.indentUnit("Java"))
    }
}
