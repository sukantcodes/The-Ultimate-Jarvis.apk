package com.jarvis.assistant.study.coding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPythonSandboxTest {
    private val add = "def add(a, b):\n    return a + b\n"

    @Test fun evaluatesFunctionCalls() {
        val r = MiniPython.evaluate(add, "add(2, 3)")
        assertTrue(r.error, r.ok)
        assertEquals(5L, r.value)
    }
    @Test fun capturesPrintOutput() {
        assertEquals("hi 3\n", MiniPython.run("print('hi', 1 + 2)\n").output)
    }
    @Test fun loopsAndRange() {
        val code = "def sum_to(n):\n    total = 0\n    for i in range(1, n + 1):\n        total += i\n    return total\n"
        assertEquals(15L, MiniPython.evaluate(code, "sum_to(5)").value)
    }
    @Test fun recursionWorks() {
        val code = "def fact(n):\n    if n <= 1:\n        return 1\n    return n * fact(n - 1)\n"
        assertEquals(120L, MiniPython.evaluate(code, "fact(5)").value)
    }
    @Test fun stringMethodsListComprehensionAndFString() {
        assertEquals("ABC", MiniPython.evaluate("", "'abc'.upper()").value)
        val comp = MiniPython.evaluate("", "[x * x for x in range(4)]")
        assertTrue(MiniPython.equal(comp.value, MiniPython.literal("[0, 1, 4, 9]").value))
        assertEquals("Hi Ann!", MiniPython.evaluate("name = 'Ann'", "f'Hi {name}!'").value)
    }
    @Test fun infiniteLoopIsStoppedSafely() {
        val r = MiniPython.run("while True:\n    pass\n")
        assertFalse(r.ok)
        assertTrue(r.limit)
    }
    @Test fun runawayRecursionIsReported() {
        val r = MiniPython.evaluate("def f(n):\n    return f(n + 1)\n", "f(0)")
        assertFalse(r.ok)
        assertTrue(r.error, r.error!!.contains("RecursionError"))
    }
    @Test fun importsAreBlocked() {
        val r = MiniPython.run("import os\n")
        assertFalse(r.ok)
        assertTrue(r.error!!.contains("not available"))
    }
    @Test fun divisionByZeroIsAnErrorNotACrash() {
        val r = MiniPython.evaluate("", "1 / 0")
        assertFalse(r.ok)
        assertTrue(r.error!!.contains("ZeroDivisionError"))
    }
    @Test fun missingColonIsASyntaxErrorWithLine() {
        val e = MiniPython.syntaxError("def f(a)\n    return a\n")
        assertNotNull(e)
        assertEquals(1, e!!.line)
        assertNull(MiniPython.syntaxError(add))
    }
}
