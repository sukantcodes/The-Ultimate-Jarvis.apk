package com.jarvis.assistant.study.coding

/**
 * A small, self-contained interpreter for a safe Python subset used to run student challenge code.
 * There is deliberately no import, file, network, reflection or process access: the only side effect is captured print output.
 * Execution is bounded by a step budget, a wall-clock limit, a recursion limit and output/collection size caps.
 */
class PySyntaxError(message: String, val line: Int) : Exception(message)
class PyRuntimeError(message: String, val line: Int = 0) : Exception(message)
class PyLimitError(message: String) : Exception(message)

data class PyResult(
    val ok: Boolean,
    val output: String,
    val error: String?,
    val errorLine: Int,
    val steps: Int,
    val value: Any? = null,
    val limit: Boolean = false
)

private enum class T { NAME, NUM, STR, FSTR, OP, NEWLINE, INDENT, DEDENT, EOF }
private class Tok(val t: T, val s: String, val line: Int, val v: Any? = null)

private sealed class E { var line: Int = 0 }
private class Lit(val v: Any?) : E()
private class Nm(val n: String) : E()
private class Bin(val op: String, val l: E, val r: E) : E()
private class Un(val op: String, val x: E) : E()
private class BoolOp(val isAnd: Boolean, val l: E, val r: E) : E()
private class Cmp(val first: E, val ops: List<String>, val rest: List<E>) : E()
private class Call(val fn: E, val args: List<E>, val kw: List<Pair<String, E>>) : E()
private class Attr(val o: E, val name: String) : E()
private class Idx(val o: E, val i: E) : E()
private class Sl(val o: E, val lo: E?, val hi: E?) : E()
private class ListE(val items: List<E>) : E()
private class TupE(val items: List<E>) : E()
private class DictE(val keys: List<E>, val vals: List<E>) : E()
private class Tern(val c: E, val a: E, val b: E) : E()
private class Comp(val e: E, val target: List<E>, val iter: E, val cond: E?) : E()
private class FStr(val parts: List<Any>) : E()

private sealed class S { var line: Int = 0 }
private class ExprS(val e: E) : S()
private class Assign(val targets: List<E>, val v: E) : S()
private class Aug(val target: E, val op: String, val v: E) : S()
private class Ret(val v: E?) : S()
private class If(val c: E, val body: List<S>, val orelse: List<S>) : S()
private class While(val c: E, val body: List<S>) : S()
private class For(val target: List<E>, val iter: E, val body: List<S>) : S()
private class Def(val name: String, val params: List<String>, val defaults: Map<String, E>, val body: List<S>) : S()
private object Pass : S()
private object Brk : S()
private object Cont : S()

private class ReturnEx(val v: Any?) : RuntimeException(null, null, false, false)
private object BreakEx : RuntimeException(null, null, false, false) { private fun readResolve(): Any = BreakEx }
private object ContinueEx : RuntimeException(null, null, false, false) { private fun readResolve(): Any = ContinueEx }

class PyTuple(val items: List<Any?>)
private class PyFunc(val def: Def, val env: Env, val defaults: Map<String, Any?>)
private class Env(val parent: Env?) {
    val vars = HashMap<String, Any?>()
    fun lookup(n: String): Pair<Boolean, Any?> {
        var e: Env? = this
        while (e != null) { if (e.vars.containsKey(n)) return true to e.vars[n]; e = e.parent }
        return false to null
    }
}

private object Lexer {
    private val OPS3 = listOf("//=", "**=")
    private val OPS2 = listOf("**", "//", "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%=", "->")

    fun lex(src: String): List<Tok> {
        val toks = ArrayList<Tok>()
        val indents = ArrayList<Int>().also { it.add(0) }
        var i = 0; var line = 1; var depth = 0; var atStart = true
        val n = src.length
        while (i < n) {
            if (atStart && depth == 0) {
                var col = 0; var j = i
                while (j < n && (src[j] == ' ' || src[j] == '\t')) { col += if (src[j] == '\t') 4 else 1; j++ }
                if (j >= n) { i = j; break }
                if (src[j] == '\n' || src[j] == '\r' || src[j] == '#') {
                    while (j < n && src[j] != '\n') j++
                    i = if (j < n) j + 1 else j
                    line++
                    continue
                }
                if (col > indents.last()) { indents.add(col); toks.add(Tok(T.INDENT, "", line)) }
                else {
                    while (col < indents.last()) { indents.removeAt(indents.size - 1); toks.add(Tok(T.DEDENT, "", line)) }
                    if (col != indents.last()) throw PySyntaxError("Unindent does not match any outer indentation level", line)
                }
                i = j; atStart = false
            }
            val c = src[i]
            if (c == '\n') {
                if (depth == 0) { toks.add(Tok(T.NEWLINE, "", line)); atStart = true }
                line++; i++
            } else if (c == ' ' || c == '\t' || c == '\r') {
                i++
            } else if (c == '#') {
                while (i < n && src[i] != '\n') i++
            } else if (c == '\\' && i + 1 < n && src[i + 1] == '\n') {
                i += 2; line++
            } else if (c.isDigit() || (c == '.' && i + 1 < n && src[i + 1].isDigit())) {
                var j = i; var isFloat = false
                while (j < n && (src[j].isDigit() || src[j] == '.' || src[j] == '_')) { if (src[j] == '.') isFloat = true; j++ }
                val txt = src.substring(i, j).replace("_", "")
                val v: Any = if (isFloat) txt.toDoubleOrNull() ?: throw PySyntaxError("invalid number", line)
                else txt.toLongOrNull() ?: throw PySyntaxError("number too large", line)
                toks.add(Tok(T.NUM, txt, line, v)); i = j
            } else if (c.isLetter() || c == '_') {
                var j = i
                while (j < n && (src[j].isLetterOrDigit() || src[j] == '_')) j++
                val word = src.substring(i, j)
                val lw = word.lowercase()
                if (j < n && (src[j] == '"' || src[j] == '\'') && lw in setOf("f", "r", "b", "u", "fr", "rf")) {
                    val r = readString(src, j, line, raw = 'r' in lw)
                    toks.add(Tok(if ('f' in lw) T.FSTR else T.STR, r.first, line, r.first)); line += r.third; i = r.second
                } else { toks.add(Tok(T.NAME, word, line)); i = j }
            } else if (c == '"' || c == '\'') {
                val r = readString(src, i, line, raw = false)
                toks.add(Tok(T.STR, r.first, line, r.first)); line += r.third; i = r.second
            } else {
                val op = OPS3.firstOrNull { src.startsWith(it, i) } ?: OPS2.firstOrNull { src.startsWith(it, i) } ?: c.toString()
                if (op.length == 1 && op[0] !in "+-*/%()[]{}:,.=<>@") throw PySyntaxError("invalid character '$op'", line)
                if (op == "(" || op == "[" || op == "{") depth++
                if (op == ")" || op == "]" || op == "}") depth = (depth - 1).coerceAtLeast(0)
                toks.add(Tok(T.OP, op, line)); i += op.length
            }
        }
        if (toks.isNotEmpty() && toks.last().t != T.NEWLINE) toks.add(Tok(T.NEWLINE, "", line))
        while (indents.size > 1) { indents.removeAt(indents.size - 1); toks.add(Tok(T.DEDENT, "", line)) }
        toks.add(Tok(T.EOF, "", line))
        return toks
    }

    /** Returns (content, indexAfter, newlinesConsumed). */
    private fun readString(src: String, start: Int, line: Int, raw: Boolean): Triple<String, Int, Int> {
        val q = src[start]
        val triple = src.startsWith("$q$q$q", start)
        var i = start + (if (triple) 3 else 1)
        val sb = StringBuilder(); var nl = 0
        while (true) {
            if (i >= src.length) throw PySyntaxError("unterminated string literal", line)
            val c = src[i]
            if (triple) { if (src.startsWith("$q$q$q", i)) return Triple(sb.toString(), i + 3, nl) }
            else if (c == q) return Triple(sb.toString(), i + 1, nl)
            else if (c == '\n') throw PySyntaxError("unterminated string literal", line)
            if (c == '\n') nl++
            if (c == '\\' && i + 1 < src.length && !raw) {
                val d = src[i + 1]
                when (d) { 'n' -> sb.append('\n'); 't' -> sb.append('\t'); '\\' -> sb.append('\\'); '\'' -> sb.append('\''); '"' -> sb.append('"'); '\n' -> nl++; else -> sb.append('\\').append(d) }
                i += 2
            } else { sb.append(c); i++ }
        }
    }
}

private class Parser(private val toks: List<Tok>) {
    private var p = 0
    private val cur get() = toks[p]
    private fun isOp(s: String) = cur.t == T.OP && cur.s == s
    private fun isKw(s: String) = cur.t == T.NAME && cur.s == s
    private fun err(msg: String): Nothing = throw PySyntaxError(msg, cur.line)
    private fun expectOp(s: String) { if (!isOp(s)) err("expected '$s'"); p++ }
    private fun expectKw(s: String) { if (!isKw(s)) err("expected '$s'"); p++ }

    fun program(): List<S> {
        val out = ArrayList<S>()
        while (cur.t != T.EOF) { if (cur.t == T.NEWLINE) p++ else if (cur.t == T.INDENT) err("unexpected indent") else out.add(stmt()) }
        return out
    }

    private fun block(): List<S> {
        expectOp(":")
        if (cur.t == T.NEWLINE) {
            p++
            if (cur.t != T.INDENT) err("expected an indented block")
            p++
            val out = ArrayList<S>()
            while (cur.t != T.DEDENT && cur.t != T.EOF) { if (cur.t == T.NEWLINE) p++ else out.add(stmt()) }
            if (cur.t == T.DEDENT) p++
            return out
        }
        return listOf(simple())
    }

    private fun stmt(): S {
        val line = cur.line
        val s: S = if (cur.t == T.NAME) when (cur.s) {
            "def" -> defStmt()
            "if" -> ifStmt()
            "while" -> { p++; val c = ternary(); While(c, block()) }
            "for" -> {
                p++
                val targets = ArrayList<E>().also { it.add(postfix()) }
                while (isOp(",")) { p++; targets.add(postfix()) }
                expectKw("in")
                val it = tupleOrTernary()
                For(targets, it, block())
            }
            "import", "from" -> err("imports are not available in the sandbox")
            "class" -> err("classes are not supported in the sandbox")
            else -> simple()
        } else simple()
        s.line = line
        return s
    }

    private fun defStmt(): S {
        p++
        if (cur.t != T.NAME) err("expected function name")
        val name = cur.s; p++
        expectOp("(")
        val params = ArrayList<String>(); val defaults = LinkedHashMap<String, E>()
        while (!isOp(")")) {
            if (cur.t != T.NAME) err("expected parameter name")
            val pn = cur.s; p++; params.add(pn)
            if (isOp("=")) { p++; defaults[pn] = ternary() }
            if (isOp(",")) p++ else if (!isOp(")")) err("expected ',' or ')'")
        }
        expectOp(")")
        if (isOp("->")) { p++; ternary() }
        return Def(name, params, defaults, block())
    }

    private fun ifStmt(): S {
        p++
        val c = ternary()
        val body = block()
        val orelse: List<S> = when {
            isKw("elif") -> listOf(ifStmt().also { })
            isKw("else") -> { p++; block() }
            else -> emptyList()
        }
        return If(c, body, orelse)
    }

    private fun simple(): S {
        val line = cur.line
        val s: S = if (cur.t == T.NAME && cur.s == "return") {
            p++
            Ret(if (cur.t == T.NEWLINE || cur.t == T.EOF) null else tupleOrTernary())
        } else if (isKw("pass")) { p++; Pass }
        else if (isKw("break")) { p++; Brk }
        else if (isKw("continue")) { p++; Cont }
        else {
            val first = tupleOrTernary()
            if (isOp("=")) {
                val targets = arrayListOf(first)
                var v: E = first
                while (isOp("=")) { p++; v = tupleOrTernary(); targets.add(v) }
                targets.removeAt(targets.size - 1)
                targets.forEach { checkTarget(it) }
                Assign(targets, v)
            } else if (cur.t == T.OP && cur.s in setOf("+=", "-=", "*=", "/=", "//=", "%=", "**=")) {
                val op = cur.s.dropLast(1); p++
                checkTarget(first)
                Aug(first, op, tupleOrTernary())
            } else ExprS(first)
        }
        if (cur.t == T.NEWLINE) p++ else if (cur.t != T.EOF && cur.t != T.DEDENT) err("invalid syntax")
        s.line = line
        return s
    }

    private fun checkTarget(e: E) {
        when (e) {
            is Nm, is Idx -> Unit
            is TupE -> e.items.forEach { checkTarget(it) }
            else -> err("cannot assign to expression")
        }
    }

    private fun tupleOrTernary(): E {
        val first = ternary()
        if (!isOp(",")) return first
        val items = arrayListOf(first)
        while (isOp(",")) { p++; if (cur.t == T.NEWLINE || isOp("=") || isOp(")")) break; items.add(ternary()) }
        return TupE(items)
    }

    fun expression(): E { val e = tupleOrTernary(); if (cur.t == T.NEWLINE) p++; if (cur.t != T.EOF) err("invalid syntax"); return e }

    private fun ternary(): E {
        val line = cur.line
        val e = orExpr()
        if (isKw("if")) {
            p++
            val c = orExpr(); expectKw("else")
            return Tern(c, e, ternary()).also { it.line = line }
        }
        return e
    }

    private fun orExpr(): E { var l = andExpr(); while (isKw("or")) { val ln = cur.line; p++; l = BoolOp(false, l, andExpr()).also { it.line = ln } }; return l }
    private fun andExpr(): E { var l = notExpr(); while (isKw("and")) { val ln = cur.line; p++; l = BoolOp(true, l, notExpr()).also { it.line = ln } }; return l }
    private fun notExpr(): E { if (isKw("not")) { val ln = cur.line; p++; return Un("not", notExpr()).also { it.line = ln } }; return cmp() }

    private fun cmp(): E {
        val first = add()
        val ops = ArrayList<String>(); val rest = ArrayList<E>()
        while (true) {
            val op = when {
                cur.t == T.OP && cur.s in setOf("==", "!=", "<", ">", "<=", ">=") -> { val o = cur.s; p++; o }
                isKw("in") -> { p++; "in" }
                isKw("not") && toks[p + 1].t == T.NAME && toks[p + 1].s == "in" -> { p += 2; "not in" }
                isKw("is") -> { p++; if (isKw("not")) { p++; "is not" } else "is" }
                else -> break
            }
            ops.add(op); rest.add(add())
        }
        return if (ops.isEmpty()) first else Cmp(first, ops, rest).also { it.line = first.line }
    }

    private fun add(): E {
        var l = mul()
        while (cur.t == T.OP && (cur.s == "+" || cur.s == "-")) { val op = cur.s; val ln = cur.line; p++; l = Bin(op, l, mul()).also { it.line = ln } }
        return l
    }
    private fun mul(): E {
        var l = unary()
        while (cur.t == T.OP && cur.s in setOf("*", "/", "//", "%")) { val op = cur.s; val ln = cur.line; p++; l = Bin(op, l, unary()).also { it.line = ln } }
        return l
    }
    private fun unary(): E {
        if (cur.t == T.OP && (cur.s == "-" || cur.s == "+")) { val op = cur.s; val ln = cur.line; p++; return Un(op, unary()).also { it.line = ln } }
        return power()
    }
    private fun power(): E {
        val base = postfix()
        if (isOp("**")) { val ln = cur.line; p++; return Bin("**", base, unary()).also { it.line = ln } }
        return base
    }

    fun postfix(): E {
        var e = atom()
        while (true) {
            val ln = cur.line
            if (isOp("(")) {
                p++
                val args = ArrayList<E>(); val kw = ArrayList<Pair<String, E>>()
                while (!isOp(")")) {
                    if (cur.t == T.NAME && toks[p + 1].t == T.OP && toks[p + 1].s == "=") { val k = cur.s; p += 2; kw.add(k to ternary()) }
                    else args.add(ternary())
                    if (isOp(",")) p++ else if (!isOp(")")) err("expected ',' or ')'")
                }
                p++
                e = Call(e, args, kw).also { it.line = ln }
            } else if (isOp("[")) {
                p++
                var lo: E? = null
                if (!isOp(":")) lo = ternary()
                if (isOp(":")) {
                    p++
                    val hi: E? = if (isOp("]")) null else ternary()
                    expectOp("]"); e = Sl(e, lo, hi).also { it.line = ln }
                } else { expectOp("]"); e = Idx(e, lo!!).also { it.line = ln } }
            } else if (isOp(".")) {
                p++
                if (cur.t != T.NAME) err("expected attribute name")
                e = Attr(e, cur.s).also { it.line = ln }; p++
            } else break
        }
        return e
    }

    private fun atom(): E {
        val t = cur; val ln = t.line
        val e: E = when {
            t.t == T.NUM -> { p++; Lit(t.v) }
            t.t == T.STR -> {
                p++
                var s = t.s
                while (cur.t == T.STR) { s += cur.s; p++ }
                Lit(s)
            }
            t.t == T.FSTR -> { p++; fstring(t.s, ln) }
            t.t == T.NAME -> {
                p++
                when (t.s) {
                    "True" -> Lit(true); "False" -> Lit(false); "None" -> Lit(null)
                    "lambda", "yield", "global", "nonlocal", "with", "try", "raise", "del", "assert" -> throw PySyntaxError("'${t.s}' is not supported in the sandbox", ln)
                    else -> Nm(t.s)
                }
            }
            isOp("(") -> {
                p++
                if (isOp(")")) { p++; TupE(emptyList()) }
                else {
                    val first = ternary()
                    if (isOp(",")) {
                        val items = arrayListOf(first)
                        while (isOp(",")) { p++; if (isOp(")")) break; items.add(ternary()) }
                        expectOp(")"); TupE(items)
                    } else { expectOp(")"); first }
                }
            }
            isOp("[") -> {
                p++
                if (isOp("]")) { p++; ListE(emptyList()) }
                else {
                    val first = ternary()
                    if (isKw("for")) {
                        p++
                        val targets = arrayListOf(postfix())
                        while (isOp(",")) { p++; targets.add(postfix()) }
                        expectKw("in")
                        val iter = orExpr()
                        var cond: E? = null
                        if (isKw("if")) { p++; cond = orExpr() }
                        expectOp("]"); Comp(first, targets, iter, cond)
                    } else {
                        val items = arrayListOf(first)
                        while (isOp(",")) { p++; if (isOp("]")) break; items.add(ternary()) }
                        expectOp("]"); ListE(items)
                    }
                }
            }
            isOp("{") -> {
                p++
                val ks = ArrayList<E>(); val vs = ArrayList<E>()
                while (!isOp("}")) {
                    ks.add(ternary()); expectOp(":"); vs.add(ternary())
                    if (isOp(",")) p++ else if (!isOp("}")) err("expected ',' or '}'")
                }
                p++; DictE(ks, vs)
            }
            else -> err("invalid syntax")
        }
        e.line = ln
        return e
    }

    private fun fstring(raw: String, line: Int): E {
        val parts = ArrayList<Any>(); val sb = StringBuilder(); var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '{' && i + 1 < raw.length && raw[i + 1] == '{') { sb.append('{'); i += 2 }
            else if (c == '}' && i + 1 < raw.length && raw[i + 1] == '}') { sb.append('}'); i += 2 }
            else if (c == '{') {
                var depth = 1; var j = i + 1
                while (j < raw.length && depth > 0) { if (raw[j] == '{') depth++ else if (raw[j] == '}') depth--; j++ }
                if (depth != 0) throw PySyntaxError("f-string: expecting '}'", line)
                val inner = raw.substring(i + 1, j - 1)
                var exprText = inner; var spec = ""
                val colon = inner.lastIndexOf(':')
                if (colon > 0 && !inner.substring(colon).contains(')') && !inner.substring(colon).contains('\'')) { exprText = inner.substring(0, colon); spec = inner.substring(colon + 1) }
                if (sb.isNotEmpty()) { parts.add(sb.toString()); sb.setLength(0) }
                val sub = Parser(Lexer.lex(exprText.trim())).expression()
                parts.add(if (spec.isEmpty()) sub else Pair(sub, spec))
                i = j
            } else { sb.append(c); i++ }
        }
        if (sb.isNotEmpty()) parts.add(sb.toString())
        return FStr(parts)
    }
}

class MiniPython private constructor(private val stepLimit: Int, private val timeLimitMs: Long, private val stdin: List<String>) {

    private val out = StringBuilder()
    private var steps = 0
    private var depth = 0
    private val startNs = System.nanoTime()
    private val globals = Env(null)
    private var stdinPos = 0

    companion object {
        const val MAX_OUTPUT = 10_000
        const val MAX_COLLECTION = 200_000
        const val MAX_DEPTH = 120
        const val MAX_CODE_CHARS = 20_000

        /** Syntax-only check; returns the error or null. Used by live analysis. */
        fun syntaxError(code: String): PySyntaxError? = try {
            if (code.length > MAX_CODE_CHARS) PySyntaxError("code is too long", 1) else { Parser(Lexer.lex(code)).program(); null }
        } catch (e: PySyntaxError) { e }

        fun run(code: String, stdin: List<String> = emptyList(), stepLimit: Int = 400_000, timeLimitMs: Long = 2_500): PyResult =
            MiniPython(stepLimit, timeLimitMs, stdin).execute(code, null)

        /** Runs [code] (definitions), then evaluates [expression] and returns its value. */
        fun evaluate(code: String, expression: String, stepLimit: Int = 400_000, timeLimitMs: Long = 2_500): PyResult =
            MiniPython(stepLimit, timeLimitMs, emptyList()).execute(code, expression)

        fun literal(expression: String): PyResult = MiniPython(20_000, 500, emptyList()).execute("", expression)

        fun repr(v: Any?): String = when (v) {
            null -> "None"
            is Boolean -> if (v) "True" else "False"
            is String -> "'" + v.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n") + "'"
            is Double -> fmtDouble(v)
            is List<*> -> v.joinToString(", ", "[", "]") { repr(it) }
            is PyTuple -> if (v.items.size == 1) "(" + repr(v.items[0]) + ",)" else v.items.joinToString(", ", "(", ")") { repr(it) }
            is Map<*, *> -> v.entries.joinToString(", ", "{", "}") { repr(it.key) + ": " + repr(it.value) }
            is PyFunc -> "<function ${v.def.name}>"
            else -> v.toString()
        }

        fun str(v: Any?): String = if (v is String) v else repr(v)

        fun fmtDouble(d: Double): String = when {
            d.isNaN() -> "nan"
            d.isInfinite() -> if (d > 0) "inf" else "-inf"
            d == Math.floor(d) && Math.abs(d) < 1e16 -> d.toLong().toString() + ".0"
            else -> d.toString()
        }

        fun equal(a: Any?, b: Any?): Boolean = when {
            a is Number && b is Number -> if (a is Double || b is Double) a.toDouble() == b.toDouble() else a.toLong() == b.toLong()
            a is Boolean && b is Number -> equal(if (a) 1L else 0L, b)
            a is Number && b is Boolean -> equal(a, if (b) 1L else 0L)
            a is List<*> && b is List<*> -> a.size == b.size && a.indices.all { equal(a[it], b[it]) }
            a is PyTuple && b is PyTuple -> equal(a.items, b.items)
            a is Map<*, *> && b is Map<*, *> -> a.size == b.size && a.all { (k, v) -> b.containsKey(k) && equal(v, b[k]) }
            else -> a == b
        }
    }

    private fun execute(code: String, expression: String?): PyResult {
        var line = 0
        return try {
            if (code.length > MAX_CODE_CHARS) throw PySyntaxError("code is too long", 1)
            val prog = Parser(Lexer.lex(code)).program()
            installBuiltins()
            runBlock(prog, globals)
            var value: Any? = null
            if (expression != null) {
                val e = Parser(Lexer.lex(expression)).expression()
                value = eval(e, globals)
            }
            PyResult(true, out.toString(), null, 0, steps, value)
        } catch (e: PySyntaxError) {
            PyResult(false, out.toString(), "SyntaxError: ${e.message}", e.line, steps)
        } catch (e: PyRuntimeError) {
            PyResult(false, out.toString(), e.message, if (e.line > 0) e.line else line, steps)
        } catch (e: PyLimitError) {
            PyResult(false, out.toString(), e.message, 0, steps, limit = true)
        } catch (e: ReturnEx) {
            PyResult(false, out.toString(), "SyntaxError: 'return' outside function", 0, steps)
        } catch (e: StackOverflowError) {
            PyResult(false, out.toString(), "RecursionError: maximum recursion depth exceeded", 0, steps)
        } catch (e: OutOfMemoryError) {
            PyResult(false, out.toString(), "MemoryError", 0, steps, limit = true)
        } catch (e: ArithmeticException) {
            PyResult(false, out.toString(), "OverflowError: integer too large for the sandbox", 0, steps)
        }
    }

    private fun tick() {
        if (++steps > stepLimit) throw PyLimitError("Time limit exceeded: your code ran too many steps (possible infinite loop).")
        if (steps and 1023 == 0 && (System.nanoTime() - startNs) / 1_000_000 > timeLimitMs) throw PyLimitError("Time limit exceeded: your code ran too long (possible infinite loop).")
    }

    private fun rt(msg: String, line: Int = 0): Nothing = throw PyRuntimeError(msg, line)

    // ---- statements -------------------------------------------------------------------------------------------
    private fun runBlock(body: List<S>, env: Env) { for (s in body) exec(s, env) }

    private fun exec(s: S, env: Env) {
        tick()
        try {
            when (s) {
                is ExprS -> eval(s.e, env)
                is Assign -> { val v = eval(s.v, env); for (t in s.targets) assign(t, v, env) }
                is Aug -> assign(s.target, binary(s.op, eval(s.target, env), eval(s.v, env), s.line), env)
                is Ret -> throw ReturnEx(s.v?.let { eval(it, env) })
                is If -> if (truthy(eval(s.c, env))) runBlock(s.body, env) else runBlock(s.orelse, env)
                is While -> {
                    while (truthy(eval(s.c, env))) {
                        tick()
                        try { runBlock(s.body, env) } catch (_: ContinueEx) { } catch (_: BreakEx) { break }
                    }
                }
                is For -> {
                    for (item in iterate(eval(s.iter, env), s.line)) {
                        tick()
                        if (s.target.size == 1) assign(s.target[0], item, env) else assign(TupE(s.target), item, env)
                        try { runBlock(s.body, env) } catch (_: ContinueEx) { } catch (_: BreakEx) { break }
                    }
                }
                is Def -> env.vars[s.name] = PyFunc(s, env, s.defaults.mapValues { eval(it.value, env) })
                Pass -> Unit
                Brk -> throw BreakEx
                Cont -> throw ContinueEx
            }
        } catch (e: PyRuntimeError) {
            if (e.line == 0) throw PyRuntimeError(e.message ?: "error", s.line) else throw e
        }
    }

    private fun assign(t: E, v: Any?, env: Env) {
        when (t) {
            is Nm -> env.vars[t.n] = v
            is Idx -> {
                val o = eval(t.o, env); val i = eval(t.i, env)
                when (o) {
                    is MutableList<*> -> {
                        @Suppress("UNCHECKED_CAST") val l = o as MutableList<Any?>
                        val k = (i as? Long ?: rt("list indices must be integers", t.line)).toInt().let { if (it < 0) it + l.size else it }
                        if (k !in l.indices) rt("IndexError: list assignment index out of range", t.line)
                        l[k] = v
                    }
                    is MutableMap<*, *> -> { @Suppress("UNCHECKED_CAST") (o as MutableMap<Any?, Any?>)[hashKey(i)] = v }
                    else -> rt("TypeError: object does not support item assignment", t.line)
                }
            }
            is TupE -> {
                val items = iterate(v, t.line).toList()
                if (items.size != t.items.size) rt("ValueError: cannot unpack ${items.size} values into ${t.items.size} names", t.line)
                t.items.forEachIndexed { k, target -> assign(target, items[k], env) }
            }
            else -> rt("cannot assign here", t.line)
        }
    }

    // ---- expressions --------------------------------------------------------------------------------------------
    private fun eval(e: E, env: Env): Any? {
        tick()
        return when (e) {
            is Lit -> e.v
            is Nm -> { val (found, v) = env.lookup(e.n); if (!found) rt("NameError: name '${e.n}' is not defined", e.line); v }
            is Bin -> binary(e.op, eval(e.l, env), eval(e.r, env), e.line)
            is Un -> {
                val v = eval(e.x, env)
                when (e.op) {
                    "not" -> !truthy(v)
                    "-" -> when (v) { is Long -> Math.negateExact(v); is Double -> -v; is Boolean -> if (v) -1L else 0L; else -> rt("TypeError: bad operand type for unary -", e.line) }
                    else -> if (v is Long || v is Double) v else rt("TypeError: bad operand type for unary +", e.line)
                }
            }
            is BoolOp -> { val l = eval(e.l, env); if (e.isAnd) (if (truthy(l)) eval(e.r, env) else l) else (if (truthy(l)) l else eval(e.r, env)) }
            is Cmp -> {
                var left = eval(e.first, env); var result = true
                for (k in e.ops.indices) {
                    val right = eval(e.rest[k], env)
                    if (!compare(e.ops[k], left, right, e.line)) { result = false; break }
                    left = right
                }
                result
            }
            is Tern -> if (truthy(eval(e.c, env))) eval(e.a, env) else eval(e.b, env)
            is ListE -> ArrayList<Any?>().also { l -> e.items.forEach { l.add(eval(it, env)) } }
            is TupE -> PyTuple(e.items.map { eval(it, env) })
            is DictE -> LinkedHashMap<Any?, Any?>().also { m -> e.keys.indices.forEach { m[hashKey(eval(e.keys[it], env))] = eval(e.vals[it], env) } }
            is Idx -> index(eval(e.o, env), eval(e.i, env), e.line)
            is Sl -> slice(eval(e.o, env), e.lo?.let { eval(it, env) }, e.hi?.let { eval(it, env) }, e.line)
            is Attr -> rt("AttributeError: '${typeName(eval(e.o, env))}' attribute '${e.name}' must be called", e.line)
            is Call -> call(e, env)
            is Comp -> {
                val res = ArrayList<Any?>()
                val inner = Env(env)
                for (item in iterate(eval(e.iter, env), e.line)) {
                    tick()
                    if (e.target.size == 1) assign(e.target[0], item, inner) else assign(TupE(e.target), item, inner)
                    if (e.cond == null || truthy(eval(e.cond, inner))) { res.add(eval(e.e, inner)); if (res.size > MAX_COLLECTION) throw PyLimitError("MemoryError: list too large") }
                }
                res
            }
            is FStr -> {
                val sb = StringBuilder()
                for (part in e.parts) {
                    when (part) {
                        is String -> sb.append(part)
                        is E -> sb.append(str(eval(part, env)))
                        is Pair<*, *> -> sb.append(formatSpec(eval(part.first as E, env), part.second as String))
                    }
                }
                sb.toString()
            }
        }
    }

    private fun formatSpec(v: Any?, spec: String): String {
        val m = Regex("""^(\d*)(?:\.(\d+))?([fd]?)$""").find(spec) ?: return str(v)
        val width = m.groupValues[1].toIntOrNull() ?: 0
        val prec = m.groupValues[2].toIntOrNull()
        val body = when {
            prec != null && v is Number -> String.format(java.util.Locale.ROOT, "%.${prec}f", v.toDouble())
            else -> str(v)
        }
        return if (v is Number) body.padStart(width) else body.padEnd(width)
    }

    private fun truthy(v: Any?): Boolean = when (v) {
        null -> false
        is Boolean -> v
        is Long -> v != 0L
        is Double -> v != 0.0
        is String -> v.isNotEmpty()
        is List<*> -> v.isNotEmpty()
        is PyTuple -> v.items.isNotEmpty()
        is Map<*, *> -> v.isNotEmpty()
        else -> true
    }

    private fun typeName(v: Any?): String = when (v) {
        null -> "NoneType"; is Boolean -> "bool"; is Long -> "int"; is Double -> "float"; is String -> "str"
        is List<*> -> "list"; is PyTuple -> "tuple"; is Map<*, *> -> "dict"; is PyFunc -> "function"; else -> "object"
    }

    private fun hashKey(k: Any?): Any? = if (k is List<*> || k is Map<*, *>) rt("TypeError: unhashable type: '${typeName(k)}'") else if (k is PyTuple) repr(k) else k

    private fun num(v: Any?): Any? = if (v is Boolean) (if (v) 1L else 0L) else v

    private fun binary(op: String, a0: Any?, b0: Any?, line: Int): Any? {
        val a = num(a0); val b = num(b0)
        if (a is Long && b is Long) {
            return when (op) {
                "+" -> Math.addExact(a, b)
                "-" -> Math.subtractExact(a, b)
                "*" -> Math.multiplyExact(a, b)
                "/" -> if (b == 0L) rt("ZeroDivisionError: division by zero", line) else a.toDouble() / b.toDouble()
                "//" -> if (b == 0L) rt("ZeroDivisionError: integer division or modulo by zero", line) else Math.floorDiv(a, b)
                "%" -> if (b == 0L) rt("ZeroDivisionError: integer division or modulo by zero", line) else Math.floorMod(a, b)
                "**" -> if (b < 0) Math.pow(a.toDouble(), b.toDouble()) else { if (b > 4096) throw PyLimitError("exponent too large for the sandbox"); var r = 1L; repeat(b.toInt()) { tick(); r = Math.multiplyExact(r, a) }; r }
                else -> rt("unsupported operator $op", line)
            }
        }
        if ((a is Long || a is Double) && (b is Long || b is Double)) {
            val x = (a as Number).toDouble(); val y = (b as Number).toDouble()
            return when (op) {
                "+" -> x + y; "-" -> x - y; "*" -> x * y
                "/" -> if (y == 0.0) rt("ZeroDivisionError: float division by zero", line) else x / y
                "//" -> if (y == 0.0) rt("ZeroDivisionError: float floor division by zero", line) else Math.floor(x / y)
                "%" -> if (y == 0.0) rt("ZeroDivisionError: float modulo", line) else x - Math.floor(x / y) * y
                "**" -> Math.pow(x, y)
                else -> rt("unsupported operator $op", line)
            }
        }
        if (op == "+" && a is String && b is String) return capStr(a + b)
        if (op == "+" && a is List<*> && b is List<*>) { if (a.size + b.size > MAX_COLLECTION) throw PyLimitError("MemoryError: list too large"); return ArrayList<Any?>(a).also { it.addAll(b) } }
        if (op == "+" && a is PyTuple && b is PyTuple) return PyTuple(a.items + b.items)
        if (op == "*" && a is String && b is Long) return capStr(a.repeat(b.coerceAtLeast(0).toInt().also { if (a.length.toLong() * it > MAX_OUTPUT * 10L) throw PyLimitError("MemoryError: string too large") }))
        if (op == "*" && a is Long && b is String) return binary("*", b, a, line)
        if (op == "*" && a is List<*> && b is Long) { if (a.size.toLong() * b.coerceAtLeast(0) > MAX_COLLECTION) throw PyLimitError("MemoryError: list too large"); val r = ArrayList<Any?>(); repeat(b.coerceAtLeast(0).toInt()) { r.addAll(a) }; return r }
        if (op == "%" && a is String) return rt("TypeError: string formatting with % is not supported; use an f-string", line)
        rt("TypeError: unsupported operand type(s) for $op: '${typeName(a0)}' and '${typeName(b0)}'", line)
    }

    private fun capStr(s: String): String { if (s.length > MAX_OUTPUT * 10) throw PyLimitError("MemoryError: string too large"); return s }

    private fun compare(op: String, a0: Any?, b0: Any?, line: Int): Boolean {
        when (op) {
            "==" -> return equal(a0, b0)
            "!=" -> return !equal(a0, b0)
            "is" -> return a0 === b0 || (a0 == null && b0 == null) || (a0 is Boolean && a0 == b0)
            "is not" -> return !compare("is", a0, b0, line)
            "in", "not in" -> {
                val r = when (b0) {
                    is String -> a0 is String && b0.contains(a0)
                    is List<*> -> b0.any { equal(it, a0) }
                    is PyTuple -> b0.items.any { equal(it, a0) }
                    is Map<*, *> -> b0.containsKey(hashKey(a0))
                    else -> rt("TypeError: argument of type '${typeName(b0)}' is not iterable", line)
                }
                return if (op == "in") r else !r
            }
        }
        val a = num(a0); val b = num(b0)
        val c: Int = when {
            a is Long && b is Long -> a.compareTo(b)
            (a is Long || a is Double) && (b is Long || b is Double) -> (a as Number).toDouble().compareTo((b as Number).toDouble())
            a is String && b is String -> a.compareTo(b)
            else -> rt("TypeError: '$op' not supported between instances of '${typeName(a0)}' and '${typeName(b0)}'", line)
        }
        return when (op) { "<" -> c < 0; ">" -> c > 0; "<=" -> c <= 0; else -> c >= 0 }
    }

    private fun iterate(v: Any?, line: Int): Iterable<Any?> = when (v) {
        is List<*> -> ArrayList(v)
        is PyTuple -> v.items
        is String -> v.map { it.toString() }
        is Map<*, *> -> ArrayList(v.keys)
        else -> rt("TypeError: '${typeName(v)}' object is not iterable", line)
    }

    private fun index(o: Any?, i: Any?, line: Int): Any? {
        when (o) {
            is Map<*, *> -> { val k = hashKey(i); if (!o.containsKey(k)) rt("KeyError: ${repr(i)}", line); return o[k] }
        }
        val idx = (num(i) as? Long) ?: rt("TypeError: indices must be integers", line)
        return when (o) {
            is List<*> -> o.getOrNull(norm(idx, o.size)) ?: if (norm(idx, o.size) in o.indices) null else rt("IndexError: list index out of range", line)
            is PyTuple -> if (norm(idx, o.items.size) in o.items.indices) o.items[norm(idx, o.items.size)] else rt("IndexError: tuple index out of range", line)
            is String -> if (norm(idx, o.length) in o.indices) o[norm(idx, o.length)].toString() else rt("IndexError: string index out of range", line)
            else -> rt("TypeError: '${typeName(o)}' object is not subscriptable", line)
        }
    }

    private fun norm(i: Long, size: Int): Int = (if (i < 0) i + size else i).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

    private fun slice(o: Any?, lo: Any?, hi: Any?, line: Int): Any? {
        val size = when (o) { is List<*> -> o.size; is String -> o.length; is PyTuple -> o.items.size; else -> rt("TypeError: object is not sliceable", line) }
        fun bound(v: Any?, def: Int): Int = if (v == null) def else (num(v) as? Long)?.let { norm(it, size).coerceIn(0, size) } ?: rt("TypeError: slice indices must be integers", line)
        val a = bound(lo, 0); val b = bound(hi, size).coerceAtLeast(a)
        return when (o) { is List<*> -> ArrayList(o.subList(a, b)); is String -> o.substring(a, b); else -> PyTuple((o as PyTuple).items.subList(a, b)) }
    }

    // ---- calls --------------------------------------------------------------------------------------------------
    private fun call(e: Call, env: Env): Any? {
        val args = e.args.map { eval(it, env) }
        val kw = e.kw.associate { it.first to eval(it.second, env) }
        if (e.fn is Attr) return method(eval(e.fn.o, env), e.fn.name, args, e.line)
        val f = eval(e.fn, env)
        if (f is PyFunc) return callFunc(f, args, kw, e.line)
        if (f is Builtin) return f.fn(args, kw, e.line)
        rt("TypeError: '${typeName(f)}' object is not callable", e.line)
    }

    private fun callFunc(f: PyFunc, args: List<Any?>, kw: Map<String, Any?>, line: Int): Any? {
        if (++depth > MAX_DEPTH) { depth--; rt("RecursionError: maximum recursion depth exceeded", line) }
        try {
            if (args.size > f.def.params.size) rt("TypeError: ${f.def.name}() takes ${f.def.params.size} positional arguments but ${args.size} were given", line)
            val local = Env(f.env)
            f.def.params.forEachIndexed { i, p ->
                when {
                    i < args.size -> local.vars[p] = args[i]
                    kw.containsKey(p) -> local.vars[p] = kw[p]
                    f.defaults.containsKey(p) -> local.vars[p] = f.defaults[p]
                    else -> rt("TypeError: ${f.def.name}() missing required argument: '$p'", line)
                }
            }
            for (k in kw.keys) if (k !in f.def.params) rt("TypeError: ${f.def.name}() got an unexpected keyword argument '$k'", line)
            return try { runBlock(f.def.body, local); null } catch (r: ReturnEx) { r.v }
        } finally { depth-- }
    }

    private class Builtin(val fn: (List<Any?>, Map<String, Any?>, Int) -> Any?)

    private fun installBuiltins() {
        fun def(name: String, fn: (List<Any?>, Map<String, Any?>, Int) -> Any?) { globals.vars[name] = Builtin(fn) }
        def("print") { a, kw, _ ->
            val sep = (kw["sep"] as? String) ?: " "; val end = (kw["end"] as? String) ?: "\n"
            if (out.length < MAX_OUTPUT) out.append(a.joinToString(sep) { str(it) }).append(end)
            if (out.length > MAX_OUTPUT) { out.setLength(MAX_OUTPUT); out.append("\n[output truncated]") }
            null
        }
        def("len") { a, _, l -> when (val v = a.getOrNull(0)) { is String -> v.length.toLong(); is List<*> -> v.size.toLong(); is PyTuple -> v.items.size.toLong(); is Map<*, *> -> v.size.toLong(); else -> rt("TypeError: object has no len()", l) } }
        def("range") { a, _, l ->
            val n = a.map { (num(it) as? Long) ?: rt("TypeError: range() arguments must be integers", l) }
            val (s, e, st) = when (n.size) { 1 -> Triple(0L, n[0], 1L); 2 -> Triple(n[0], n[1], 1L); 3 -> Triple(n[0], n[1], n[2]); else -> rt("TypeError: range expects 1 to 3 arguments", l) }
            if (st == 0L) rt("ValueError: range() arg 3 must not be zero", l)
            val r = ArrayList<Any?>(); var x = s
            while (if (st > 0) x < e else x > e) { r.add(x); x += st; if (r.size > MAX_COLLECTION) throw PyLimitError("MemoryError: range too large") }
            r
        }
        def("int") { a, _, l -> when (val v = num(a.getOrNull(0))) { null -> if (a.isEmpty()) 0L else rt("TypeError: int() argument must not be None", l); is Long -> v; is Double -> v.toLong(); is String -> v.trim().toLongOrNull() ?: rt("ValueError: invalid literal for int(): ${repr(v)}", l); else -> rt("TypeError: int() argument is invalid", l) } }
        def("float") { a, _, l -> when (val v = num(a.getOrNull(0))) { null -> if (a.isEmpty()) 0.0 else rt("TypeError: float() argument must not be None", l); is Long -> v.toDouble(); is Double -> v; is String -> v.trim().toDoubleOrNull() ?: rt("ValueError: could not convert string to float: ${repr(v)}", l); else -> rt("TypeError: float() argument is invalid", l) } }
        def("str") { a, _, _ -> if (a.isEmpty()) "" else str(a[0]) }
        def("bool") { a, _, _ -> a.isNotEmpty() && truthy(a[0]) }
        def("abs") { a, _, l -> when (val v = num(a.getOrNull(0))) { is Long -> Math.abs(v); is Double -> Math.abs(v); else -> rt("TypeError: bad operand type for abs()", l) } }
        def("round") { a, _, l ->
            val v = num(a.getOrNull(0)) as? Number ?: rt("TypeError: round() needs a number", l)
            val d = (num(a.getOrNull(1)) as? Long)?.toInt()
            if (d == null) Math.rint(v.toDouble()).toLong() else java.math.BigDecimal(v.toDouble()).setScale(d, java.math.RoundingMode.HALF_EVEN).toDouble()
        }
        def("min") { a, _, l -> extreme(if (a.size == 1) iterate(a[0], l).toList() else a, true, l) }
        def("max") { a, _, l -> extreme(if (a.size == 1) iterate(a[0], l).toList() else a, false, l) }
        def("sum") { a, _, l -> var t: Any? = a.getOrNull(1) ?: 0L; for (x in iterate(a.getOrNull(0), l)) t = binary("+", t, x, l); t }
        def("sorted") { a, kw, l -> val r = ArrayList(iterate(a.getOrNull(0), l).toList()); sortList(r, truthy(kw["reverse"]), l); r }
        def("reversed") { a, _, l -> ArrayList(iterate(a.getOrNull(0), l).toList().asReversed()) }
        def("list") { a, _, l -> if (a.isEmpty()) ArrayList<Any?>() else ArrayList(iterate(a[0], l).toList()) }
        def("tuple") { a, _, l -> if (a.isEmpty()) PyTuple(emptyList()) else PyTuple(iterate(a[0], l).toList()) }
        def("enumerate") { a, _, l -> ArrayList<Any?>(iterate(a.getOrNull(0), l).mapIndexed { i, v -> PyTuple(listOf(i.toLong(), v)) }) }
        def("zip") { a, _, l -> val ls = a.map { iterate(it, l).toList() }; val n = ls.minOfOrNull { it.size } ?: 0; ArrayList<Any?>((0 until n).map { i -> PyTuple(ls.map { it[i] }) }) }
        def("input") { _, _, l -> if (stdinPos < stdin.size) stdin[stdinPos++] else rt("EOFError: no input is available in the sandbox", l) }
        def("isinstance") { _, _, l -> rt("isinstance is not supported in the sandbox", l) }
    }

    private fun extreme(items: List<Any?>, min: Boolean, line: Int): Any? {
        if (items.isEmpty()) rt("ValueError: ${if (min) "min" else "max"}() arg is an empty sequence", line)
        var best = items[0]
        for (x in items.drop(1)) if (compare(if (min) "<" else ">", x, best, line)) best = x
        return best
    }

    private fun sortList(l: MutableList<Any?>, reverse: Boolean, line: Int) {
        try {
            l.sortWith { x, y -> if (compare("<", x, y, line)) -1 else if (compare(">", x, y, line)) 1 else 0 }
        } catch (e: IllegalArgumentException) { rt("TypeError: cannot sort this list", line) }
        if (reverse) l.reverse()
    }

    private fun method(o: Any?, name: String, a: List<Any?>, line: Int): Any? {
        fun s(i: Int): String = a.getOrNull(i) as? String ?: rt("TypeError: $name() expects a string argument", line)
        when (o) {
            is String -> return when (name) {
                "upper" -> o.uppercase(); "lower" -> o.lowercase(); "title" -> o.split(' ').joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.uppercase() } }
                "capitalize" -> o.lowercase().replaceFirstChar { it.uppercase() }
                "strip" -> if (a.isEmpty()) o.trim() else o.trim { it in s(0) }
                "lstrip" -> o.trimStart(); "rstrip" -> o.trimEnd()
                "split" -> ArrayList<Any?>(if (a.isEmpty()) o.trim().split(Regex("\\s+")).filter { it.isNotEmpty() } else o.split(s(0)))
                "join" -> iterate(a.getOrNull(0), line).joinToString(o) { it as? String ?: rt("TypeError: join expects strings", line) }
                "replace" -> o.replace(s(0), s(1))
                "startswith" -> o.startsWith(s(0)); "endswith" -> o.endsWith(s(0))
                "find" -> o.indexOf(s(0)).toLong()
                "count" -> if (s(0).isEmpty()) (o.length + 1).toLong() else o.windowed(s(0).length, 1).count { it == s(0) }.toLong()
                "isdigit" -> o.isNotEmpty() && o.all { it.isDigit() }; "isalpha" -> o.isNotEmpty() && o.all { it.isLetter() }
                else -> rt("AttributeError: 'str' object has no attribute '$name'", line)
            }
            is MutableList<*> -> {
                @Suppress("UNCHECKED_CAST") val l = o as MutableList<Any?>
                return when (name) {
                    "append" -> { if (l.size >= MAX_COLLECTION) throw PyLimitError("MemoryError: list too large"); l.add(a.getOrNull(0)); null }
                    "extend" -> { l.addAll(iterate(a.getOrNull(0), line).toList()); null }
                    "insert" -> { l.add(((num(a.getOrNull(0)) as? Long) ?: 0L).toInt().coerceIn(0, l.size), a.getOrNull(1)); null }
                    "pop" -> { if (l.isEmpty()) rt("IndexError: pop from empty list", line); val i = (num(a.getOrNull(0)) as? Long)?.toInt() ?: (l.size - 1); l.removeAt(if (i < 0) i + l.size else i) }
                    "remove" -> { val i = l.indexOfFirst { equal(it, a.getOrNull(0)) }; if (i < 0) rt("ValueError: list.remove(x): x not in list", line); l.removeAt(i); null }
                    "index" -> { val i = l.indexOfFirst { equal(it, a.getOrNull(0)) }; if (i < 0) rt("ValueError: value is not in list", line); i.toLong() }
                    "count" -> l.count { equal(it, a.getOrNull(0)) }.toLong()
                    "sort" -> { sortList(l, false, line); null }
                    "reverse" -> { l.reverse(); null }
                    else -> rt("AttributeError: 'list' object has no attribute '$name'", line)
                }
            }
            is Map<*, *> -> {
                return when (name) {
                    "get" -> if (o.containsKey(hashKey(a.getOrNull(0)))) o[hashKey(a.getOrNull(0))] else a.getOrNull(1)
                    "keys" -> ArrayList<Any?>(o.keys); "values" -> ArrayList<Any?>(o.values)
                    "items" -> ArrayList<Any?>(o.entries.map { PyTuple(listOf(it.key, it.value)) })
                    else -> rt("AttributeError: 'dict' object has no attribute '$name'", line)
                }
            }
            else -> rt("AttributeError: '${typeName(o)}' object has no attribute '$name'", line)
        }
    }
}
