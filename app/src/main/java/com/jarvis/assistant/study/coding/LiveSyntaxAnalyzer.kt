package com.jarvis.assistant.study.coding

import java.util.Locale

enum class IssueSeverity { ERROR, WARNING }

/** One problem found in the student's code. [key] is stable so the same mistake is never announced twice. */
data class CodeIssue(val line: Int, val message: String, val hint: String, val severity: IssueSeverity, val kind: String) {
    val key: String get() = "$kind@$line"
}

/** Live static analysis: syntax problems, bracket/quote balance and task-aware logic mistakes. Pure and fast enough for every keystroke burst. */
object LiveSyntaxAnalyzer {

    fun analyze(language: String, code: String, challenge: CodingChallenge? = null): List<CodeIssue> {
        if (code.isBlank()) return emptyList()
        val issues = ArrayList<CodeIssue>()
        if (language.equals("Python", ignoreCase = true)) pythonSyntax(code, issues) else balance(code, issues)
        if (challenge != null && issues.none { it.severity == IssueSeverity.ERROR }) logic(code, challenge, issues)
        return issues.distinctBy { it.key }.sortedBy { it.line }
    }

    private fun pythonSyntax(code: String, out: MutableList<CodeIssue>) {
        val e = MiniPython.syntaxError(code) ?: return
        val m = e.message.orEmpty()
        val (msg, hint) = when {
            m.contains("expected ':'") -> "This line is missing a colon at the end." to "Lines that start a block, like def, if, for and while, must end with a colon."
            m.contains("expected an indented block") -> "The line after the colon must be indented." to "Add four spaces at the start of the next line."
            m.contains("unexpected indent") || m.contains("Unindent") -> "The indentation here doesn't line up." to "Keep lines in the same block at the same indentation."
            m.contains("unterminated string") -> "A string is missing its closing quote." to "Add the matching quote at the end of the text."
            m.contains("expected ')'") || m.contains("expected ',' or ')'") -> "A bracket is not closed or a comma is missing." to "Check that every opening ( has a matching )."
            m.contains("cannot assign") -> "You can only assign to a variable name here." to "Put a variable on the left of the = sign."
            m.contains("invalid syntax") -> "Python can't read this line." to "Look for a missing operator, comma, colon or quote near here."
            else -> m.replaceFirstChar { it.uppercase(Locale.ROOT) } to "Read this line again slowly and compare it with the lesson example."
        }
        out += CodeIssue(e.line.coerceAtLeast(1), msg, hint, IssueSeverity.ERROR, "syntax")
    }

    /** Bracket, quote and semicolon sanity for C-like, markup and SQL languages. */
    private fun balance(code: String, out: MutableList<CodeIssue>) {
        val stack = ArrayList<Pair<Char, Int>>()
        var line = 1; var i = 0
        var quote: Char? = null; var quoteLine = 0
        while (i < code.length) {
            val c = code[i]
            if (c == '\n') { if (quote != null && quote != '`') { out += CodeIssue(quoteLine, "A string is missing its closing quote.", "Add the matching quote at the end of the text.", IssueSeverity.ERROR, "quote"); quote = null }; line++ }
            else if (quote != null) { if (c == '\\') i++ else if (c == quote) quote = null }
            else if (c == '"' || c == '\'' || c == '`') { quote = c; quoteLine = line }
            else if (c == '/' && i + 1 < code.length && code[i + 1] == '/') { while (i < code.length && code[i] != '\n') i++; continue }
            else if (c == '(' || c == '[' || c == '{') stack.add(c to line)
            else if (c == ')' || c == ']' || c == '}') {
                val want = when (c) { ')' -> '('; ']' -> '['; else -> '{' }
                if (stack.isEmpty() || stack.last().first != want) out += CodeIssue(line, "This '$c' has no matching opening bracket.", "Remove it or add the missing opening bracket.", IssueSeverity.ERROR, "bracket")
                else stack.removeAt(stack.size - 1)
            }
            i++
        }
        for ((c, ln) in stack) out += CodeIssue(ln, "This '$c' is never closed.", "Add the matching closing bracket.", IssueSeverity.ERROR, "bracket")
    }

    private val OPERATOR_TASKS = listOf(
        Triple(listOf("sum", "add", "plus", "total of"), '+', "addition"),
        Triple(listOf("difference", "subtract", "minus"), '-', "subtraction"),
        Triple(listOf("product", "multiply", "times"), '*', "multiplication"),
        Triple(listOf("quotient", "divide", "division"), '/', "division")
    )

    /** Task-aware logic checks, e.g. the task says "sum" but the student returns a - b. */
    private fun logic(code: String, ch: CodingChallenge, out: MutableList<CodeIssue>) {
        val prompt = ch.prompt.lowercase(Locale.ROOT)
        val task = OPERATOR_TASKS.firstOrNull { (words, _, _) -> words.any { prompt.contains(it) } } ?: return
        val (_, wanted, label) = task
        code.split('\n').forEachIndexed { idx, raw ->
            val l = raw.trim()
            if (!l.startsWith("return ")) return@forEachIndexed
            val expr = l.removePrefix("return ")
            val ops = "+-*/".filter { op -> expr.drop(1).contains(op) }
            if (ops.isNotEmpty() && wanted !in ops) {
                val used = ops.first()
                val usedName = when (used) { '+' -> "addition"; '-' -> "subtraction"; '*' -> "multiplication"; else -> "division" }
                out += CodeIssue(idx + 1, "This line performs $usedName, but the task needs $label.", "Look at the operator in this return line. Which symbol does $label use?", IssueSeverity.WARNING, "logic-op")
            }
        }
        if (ch.functionName.isNotBlank() && code.contains("def ${ch.functionName}") && code.lines().none { it.trim().startsWith("return") } && !code.contains("print(")) {
            val ln = code.lines().indexOfFirst { it.contains("def ${ch.functionName}") } + 1
            out += CodeIssue(ln, "This function never returns a value.", "Use return to send the result back to the caller.", IssueSeverity.WARNING, "logic-noreturn")
        }
    }
}

/** Announces each distinct problem once; a problem that is fixed and later reappears is announced again. */
class IssueDeduper {
    private val announced = HashSet<String>()

    fun fresh(current: List<CodeIssue>): List<CodeIssue> {
        val keys = current.map { it.key }.toSet()
        announced.retainAll(keys)
        return current.filter { announced.add(it.key) }
    }

    fun reset() = announced.clear()
}
