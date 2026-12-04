package com.jarvis.assistant.tools.files

import java.util.Locale
import kotlin.math.pow
import kotlin.math.round

/**
 * Pure-Kotlin spreadsheet formula evaluator used during XLSX and ODS generation so every formula
 * writes both the live formula expression (`<f>` / `table:formula`) AND an accurately calculated
 * cached value (`<v>` / `office:value`), enabling mobile viewers and downstream parsers to read
 * real calculated numbers cleanly.
 */
object SpreadsheetFormulaEvaluator {

    data class EvalResult(val value: Double?, val textValue: String, val isNumeric: Boolean)

    /**
     * Parses CSV or TSV spreadsheet rows while preserving commas inside `=...(...)` formulas
     * (e.g. `=IF(C2>B2,1,0)`, `=ROUND(3.14159,2)`) even when the caller omits outer CSV quotes.
     */
    fun parseSpreadsheetRows(csvOrTsv: String, maxRows: Int = 25_000): List<List<String>> {
        val text = csvOrTsv.replace("\r\n", "\n").replace('\r', '\n').trimEnd('\n')
        if (text.isBlank()) return emptyList()
        val delim = if (text.lineSequence().firstOrNull()?.contains('\t') == true) '\t' else ','

        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var inCsvQuote = false
        var inFormulaCell = false
        var parenDepth = 0
        var inFormulaQuote = false
        var i = 0

        fun finishCell() {
            row += cell.toString()
            cell.setLength(0)
            inFormulaCell = false
            parenDepth = 0
            inFormulaQuote = false
        }

        while (i < text.length && rows.size < maxRows) {
            val ch = text[i]
            when {
                inCsvQuote -> {
                    if (ch == '"') {
                        if (i + 1 < text.length && text[i + 1] == '"') {
                            cell.append('"')
                            i += 2
                            continue
                        } else {
                            inCsvQuote = false
                        }
                    } else {
                        cell.append(ch)
                    }
                }
                cell.isEmpty() && ch == '"' -> {
                    inCsvQuote = true
                }
                ch == delim && parenDepth == 0 && !inFormulaQuote -> {
                    finishCell()
                }
                ch == '\n' && parenDepth == 0 && !inFormulaQuote -> {
                    finishCell()
                    rows += row
                    row = ArrayList()
                }
                else -> {
                    if (!inFormulaCell && ch == '=' && cell.all { it.isWhitespace() }) {
                        inFormulaCell = true
                    } else if (inFormulaCell) {
                        when (ch) {
                            '"' -> inFormulaQuote = !inFormulaQuote
                            '(' -> if (!inFormulaQuote) parenDepth++
                            ')' -> if (!inFormulaQuote && parenDepth > 0) parenDepth--
                        }
                    }
                    cell.append(ch)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            finishCell()
            rows += row
        }
        return rows
    }

    fun evaluateAll(rawRows: List<List<String>>): Array<Array<EvalResult>> {
        val rowCount = rawRows.size
        val colCount = rawRows.maxOfOrNull { it.size } ?: 0
        val cache = Array(rowCount) { Array<EvalResult?>(colCount) { null } }
        val visiting = HashSet<Pair<Int, Int>>()

        fun evalCell(r: Int, c: Int): EvalResult {
            if (r !in 0 until rowCount || c !in 0 until rawRows[r].size) {
                return EvalResult(null, "", false)
            }
            cache[r][c]?.let { return it }
            val key = r to c
            if (key in visiting) return EvalResult(null, "#REF!", false) // Break circular dependency
            visiting += key

            val raw = rawRows[r][c].trim()
            val computed = if (raw.startsWith("=") && raw.length > 1) {
                evalExpr(raw.substring(1).trim(), ::evalCell)
            } else {
                val num = raw.removePrefix("$").replace(",", "").toDoubleOrNull()
                if (num != null && (!raw.startsWith("0") || raw == "0" || raw.startsWith("0."))) {
                    EvalResult(num, formatNum(num), true)
                } else {
                    EvalResult(num, raw, false)
                }
            }
            visiting -= key
            cache[r][c] = computed
            return computed
        }

        val out = Array(rowCount) { r ->
            Array(colCount) { c ->
                if (c < rawRows[r].size) evalCell(r, c) else EvalResult(null, "", false)
            }
        }
        return out
    }

    private fun evalExpr(expr: String, cellLookup: (Int, Int) -> EvalResult): EvalResult {
        val clean = expr.trim()
        // Support IF(cond, trueVal, falseVal)
        Regex("""(?i)^IF\s*\((.+)\)$""").find(clean)?.let { m ->
            val args = splitTopArgs(m.groupValues[1])
            if (args.size >= 3) {
                val cond = evalCondition(args[0], cellLookup)
                return evalExpr(if (cond) args[1] else args[2], cellLookup)
            }
        }

        // Replace supported aggregate functions with numeric literals
        var rewritten = clean
        val funcRegex = Regex("""(?i)\b(SUM|AVERAGE|AVG|MIN|MAX|COUNT|COUNTA|ABS|ROUND)\s*\(([^()]*)\)""")
        var safety = 0
        while (safety++ < 24) {
            val match = funcRegex.find(rewritten) ?: break
            val fn = match.groupValues[1].uppercase(Locale.ROOT)
            val argBody = match.groupValues[2]
            val args = splitTopArgs(argBody)
            val value: Double = when (fn) {
                "SUM" -> collectNumbers(args, cellLookup).sum()
                "AVERAGE", "AVG" -> collectNumbers(args, cellLookup).let { if (it.isEmpty()) 0.0 else it.average() }
                "MIN" -> collectNumbers(args, cellLookup).minOrNull() ?: 0.0
                "MAX" -> collectNumbers(args, cellLookup).maxOrNull() ?: 0.0
                "COUNT" -> collectNumbers(args, cellLookup).size.toDouble()
                "COUNTA" -> collectNonEmpty(args, cellLookup).size.toDouble()
                "ABS" -> kotlin.math.abs(evalNumeric(args.firstOrNull().orEmpty(), cellLookup))
                "ROUND" -> {
                    val v = evalNumeric(args.getOrNull(0).orEmpty(), cellLookup)
                    val d = evalNumeric(args.getOrNull(1).orEmpty(), cellLookup).toInt().coerceIn(0, 6)
                    val f = 10.0.pow(d)
                    round(v * f) / f
                }
                else -> 0.0
            }
            rewritten = rewritten.replaceRange(match.range, value.toString())
        }

        val num = evalArithmetic(rewritten, cellLookup)
        return if (num != null) {
            EvalResult(num, formatNum(num), true)
        } else {
            val unquoted = rewritten.trim().removeSurrounding("\"")
            EvalResult(null, unquoted, false)
        }
    }

    private fun evalCondition(cond: String, cellLookup: (Int, Int) -> EvalResult): Boolean {
        val ops = listOf(">=", "<=", "!=", "<>", "=", ">", "<")
        for (op in ops) {
            val idx = cond.indexOf(op)
            if (idx > 0) {
                val lhs = evalExpr(cond.substring(0, idx), cellLookup)
                val rhs = evalExpr(cond.substring(idx + op.length), cellLookup)
                val ln = lhs.value
                val rn = rhs.value
                return if (ln != null && rn != null) {
                    when (op) {
                        ">=" -> ln >= rn
                        "<=" -> ln <= rn
                        "!=", "<>" -> ln != rn
                        "=" -> ln == rn
                        ">" -> ln > rn
                        "<" -> ln < rn
                        else -> false
                    }
                } else {
                    val cmp = lhs.textValue.compareTo(rhs.textValue)
                    when (op) {
                        "=" -> cmp == 0
                        "!=", "<>" -> cmp != 0
                        ">" -> cmp > 0
                        "<" -> cmp < 0
                        ">=" -> cmp >= 0
                        "<=" -> cmp <= 0
                        else -> false
                    }
                }
            }
        }
        return (evalExpr(cond, cellLookup).value ?: 0.0) != 0.0
    }

    private fun evalNumeric(expr: String, cellLookup: (Int, Int) -> EvalResult): Double =
        evalArithmetic(expr.trim(), cellLookup) ?: 0.0

    private fun evalArithmetic(rawExpr: String, cellLookup: (Int, Int) -> EvalResult): Double? {
        val resolved = Regex("""\$?([A-Za-z]{1,3})\$?(\d+)""").replace(rawExpr) { m ->
            val (r, c) = parseCellRef(m.groupValues[1], m.groupValues[2])
            val v = cellLookup(r, c).value ?: 0.0
            v.toString()
        }.replace("\\s+".toRegex(), "")
        if (resolved.isEmpty() || !resolved.matches(Regex("[0-9.+\\-*/()E]+"))) return null
        return runCatching { ArithmeticParser(resolved).parse() }.getOrNull()
    }

    private fun collectNumbers(args: List<String>, cellLookup: (Int, Int) -> EvalResult): List<Double> {
        val out = mutableListOf<Double>()
        for (arg in args) {
            val trimmed = arg.trim()
            val rangeMatch = Regex("""^\$?([A-Za-z]{1,3})\$?(\d+):\$?([A-Za-z]{1,3})\$?(\d+)$""").find(trimmed)
            if (rangeMatch != null) {
                val (r1, c1) = parseCellRef(rangeMatch.groupValues[1], rangeMatch.groupValues[2])
                val (r2, c2) = parseCellRef(rangeMatch.groupValues[3], rangeMatch.groupValues[4])
                for (r in minOf(r1, r2)..maxOf(r1, r2)) {
                    for (c in minOf(c1, c2)..maxOf(c1, c2)) {
                        cellLookup(r, c).value?.let { out += it }
                    }
                }
            } else {
                evalArithmetic(trimmed, cellLookup)?.let { out += it }
            }
        }
        return out
    }

    private fun collectNonEmpty(args: List<String>, cellLookup: (Int, Int) -> EvalResult): List<String> {
        val out = mutableListOf<String>()
        for (arg in args) {
            val trimmed = arg.trim()
            val rangeMatch = Regex("""^\$?([A-Za-z]{1,3})\$?(\d+):\$?([A-Za-z]{1,3})\$?(\d+)$""").find(trimmed)
            if (rangeMatch != null) {
                val (r1, c1) = parseCellRef(rangeMatch.groupValues[1], rangeMatch.groupValues[2])
                val (r2, c2) = parseCellRef(rangeMatch.groupValues[3], rangeMatch.groupValues[4])
                for (r in minOf(r1, r2)..maxOf(r1, r2)) {
                    for (c in minOf(c1, c2)..maxOf(c1, c2)) {
                        val t = cellLookup(r, c).textValue
                        if (t.isNotBlank()) out += t
                    }
                }
            } else if (trimmed.isNotBlank()) {
                out += trimmed
            }
        }
        return out
    }

    fun parseCellRef(colLetters: String, rowDigits: String): Pair<Int, Int> {
        var col = 0
        for (ch in colLetters.uppercase(Locale.ROOT)) {
            col = col * 26 + (ch - 'A' + 1)
        }
        return (rowDigits.toInt() - 1) to (col - 1)
    }

    private fun splitTopArgs(text: String): List<String> {
        val res = mutableListOf<String>()
        val cur = StringBuilder()
        var depth = 0
        var inQuote = false
        for (ch in text) {
            when {
                ch == '"' -> { inQuote = !inQuote; cur.append(ch) }
                !inQuote && ch == '(' -> { depth++; cur.append(ch) }
                !inQuote && ch == ')' -> { depth--; cur.append(ch) }
                !inQuote && depth == 0 && ch == ',' -> { res += cur.toString().trim(); cur.setLength(0) }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) res += cur.toString().trim()
        return res
    }

    private fun formatNum(v: Double): String {
        val longVal = v.toLong()
        return if (v == longVal.toDouble()) longVal.toString() else String.format(Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')
    }

    private class ArithmeticParser(private val s: String) {
        private var pos = 0
        fun parse(): Double {
            val v = expr()
            require(pos == s.length) { "Unexpected char at $pos" }
            return v
        }
        private fun expr(): Double {
            var x = term()
            while (pos < s.length) {
                when (s[pos]) {
                    '+' -> { pos++; x += term() }
                    '-' -> { pos++; x -= term() }
                    else -> return x
                }
            }
            return x
        }
        private fun term(): Double {
            var x = factor()
            while (pos < s.length) {
                when (s[pos]) {
                    '*' -> { pos++; x *= factor() }
                    '/' -> { pos++; val d = factor(); x = if (d == 0.0) Double.NaN else x / d }
                    else -> return x
                }
            }
            return x
        }
        private fun factor(): Double {
            if (pos < s.length && s[pos] == '-') { pos++; return -factor() }
            if (pos < s.length && s[pos] == '+') { pos++; return factor() }
            if (pos < s.length && s[pos] == '(') {
                pos++
                val v = expr()
                require(pos < s.length && s[pos] == ')')
                pos++
                return v
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.' || s[pos] == 'E' || s[pos] == 'e')) pos++
            return s.substring(start, pos).toDouble()
        }
    }
}
