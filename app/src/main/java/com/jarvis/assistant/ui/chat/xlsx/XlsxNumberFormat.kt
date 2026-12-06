package com.jarvis.assistant.ui.chat.xlsx

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Calendar
import java.util.TimeZone

/** Turns a stored number into the text Excel would show for a number format code. */
internal object XlsxNumberFormat {
    private val BUILT_IN = mapOf(
        0 to "General", 1 to "0", 2 to "0.00", 3 to "#,##0", 4 to "#,##0.00", 9 to "0%", 10 to "0.00%",
        11 to "0.00E+00", 14 to "m/d/yyyy", 15 to "d-mmm-yy", 16 to "d-mmm", 17 to "mmm-yy",
        18 to "h:mm AM/PM", 19 to "h:mm:ss AM/PM", 20 to "h:mm", 21 to "h:mm:ss", 22 to "m/d/yyyy h:mm",
        37 to "#,##0 ;(#,##0)", 38 to "#,##0 ;[Red](#,##0)", 39 to "#,##0.00;(#,##0.00)", 40 to "#,##0.00;[Red](#,##0.00)",
        41 to "#,##0;(#,##0)", 42 to "\$#,##0;(\$#,##0)", 43 to "#,##0.00;(#,##0.00)", 44 to "\$#,##0.00;(\$#,##0.00)",
        45 to "mm:ss", 46 to "[h]:mm:ss", 47 to "mm:ss.0", 48 to "##0.0E+0", 49 to "@"
    )
    private val MONTHS = arrayOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
    private val DAYS = arrayOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")

    fun codeFor(id: Int, custom: Map<Int, String>): String = custom[id] ?: BUILT_IN[id] ?: "General"

    fun isDate(code: String): Boolean {
        val stripped = stripLiterals(pickSection(code, 1))
        if (stripped.contains("General", ignoreCase = true) || stripped.isBlank()) return false
        return stripped.any { it in "ymdhsYMDHS" } && !Regex("[0#?]").containsMatchIn(stripped.replace(Regex("[ymdhsYMDHS.AaPp/:\\[\\]\\-, ]"), ""))
    }

    fun format(value: Double, code: String, date1904: Boolean): String {
        if (value.isNaN() || value.isInfinite()) return ""
        if (code.isBlank() || code.equals("General", ignoreCase = true)) return general(value)
        if (code == "@") return general(value)
        val sections = splitSections(code)
        val section = when {
            sections.size >= 3 && value == 0.0 -> sections[2]
            sections.size >= 2 && value < 0 -> sections[1]
            else -> sections[0]
        }
        val useAbs = sections.size >= 2 && value < 0
        if (isDate(section)) return date(if (useAbs) -value else value, section, date1904)
        return number(if (useAbs) -value else value, section, negativeSign = value < 0 && !useAbs)
    }

    private fun general(d: Double): String {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) return d.toLong().toString()
        val s = BigDecimal(d).round(java.math.MathContext(10)).stripTrailingZeros().toPlainString()
        return if (s.length > 14) String.format(java.util.Locale.US, "%.6E", d) else s
    }

    private fun splitSections(code: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        var i = 0
        while (i < code.length) {
            val c = code[i]
            when {
                c == '"' -> { quoted = !quoted; cur.append(c) }
                c == '\\' && i + 1 < code.length -> { cur.append(c).append(code[i + 1]); i++ }
                c == ';' && !quoted -> { out += cur.toString(); cur.setLength(0) }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString()
        return out
    }

    private fun pickSection(code: String, n: Int): String = splitSections(code).let { it[(n - 1).coerceIn(0, it.size - 1)] }

    /** Drops quoted text, escaped characters, colour tags and padding so only format letters remain. */
    private fun stripLiterals(section: String): String {
        val sb = StringBuilder()
        var i = 0
        var quoted = false
        while (i < section.length) {
            val c = section[i]
            when {
                c == '"' -> quoted = !quoted
                quoted -> Unit
                c == '\\' || c == '_' || c == '*' -> i++
                c == '[' -> {
                    val end = section.indexOf(']', i)
                    val tag = if (end > i) section.substring(i + 1, end) else ""
                    if (tag.equals("h", true) || tag.equals("m", true) || tag.equals("s", true)) sb.append(tag)
                    i = if (end > i) end else section.length
                }
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    private fun date(value: Double, section: String, date1904: Boolean): String {
        val epochOffsetDays = if (date1904) 24107.0 else 25569.0
        val millis = Math.round((value - epochOffsetDays) * 86_400_000.0 / 1000.0) * 1000L
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = millis
        val clean = section.replace(Regex("\\[(?!h]|m]|s])[^\\]]*]"), "")
        val twelve = Regex("AM/PM|A/P", RegexOption.IGNORE_CASE).containsMatchIn(clean)
        val out = StringBuilder()
        var i = 0
        // 'm' means minutes right after an hour token or right before a seconds token.
        var lastWasHour = false
        while (i < clean.length) {
            val c = clean[i]
            val low = c.lowercaseChar()
            fun run(): Int { var n = 0; while (i + n < clean.length && clean[i + n].lowercaseChar() == low) n++; return n }
            when {
                c == '"' -> { val end = clean.indexOf('"', i + 1).let { if (it < 0) clean.length else it }; out.append(clean, i + 1, end); i = end + 1 }
                c == '\\' && i + 1 < clean.length -> { out.append(clean[i + 1]); i += 2 }
                c == '_' || c == '*' -> i += 2
                low == 'y' -> { val n = run(); out.append(if (n <= 2) "%02d".format(cal.get(Calendar.YEAR) % 100) else cal.get(Calendar.YEAR).toString()); i += n; lastWasHour = false }
                low == 'd' -> {
                    val n = run()
                    out.append(when (n) { 1 -> cal.get(Calendar.DAY_OF_MONTH).toString(); 2 -> "%02d".format(cal.get(Calendar.DAY_OF_MONTH)); 3 -> DAYS[cal.get(Calendar.DAY_OF_WEEK) - 1].take(3); else -> DAYS[cal.get(Calendar.DAY_OF_WEEK) - 1] })
                    i += n; lastWasHour = false
                }
                low == 'h' -> {
                    val n = run(); val h = cal.get(Calendar.HOUR_OF_DAY)
                    val shown = if (twelve) (if (h % 12 == 0) 12 else h % 12) else h
                    out.append(if (n >= 2) "%02d".format(shown) else shown.toString()); i += n; lastWasHour = true
                }
                low == 's' -> {
                    val n = run(); out.append(if (n >= 2) "%02d".format(cal.get(Calendar.SECOND)) else cal.get(Calendar.SECOND).toString())
                    i += n; lastWasHour = false
                    if (i + 1 < clean.length && clean[i] == '.' && clean[i + 1] == '0') {
                        var z = 0; while (i + 1 + z < clean.length && clean[i + 1 + z] == '0') z++
                        out.append('.').append("0".repeat(z)); i += 1 + z
                    }
                }
                low == 'm' -> {
                    val n = run()
                    val rest = clean.substring(i + n)
                    val minutes = lastWasHour || Regex("^[^a-zA-Z]*[sS]").containsMatchIn(rest)
                    if (minutes) out.append(if (n >= 2) "%02d".format(cal.get(Calendar.MINUTE)) else cal.get(Calendar.MINUTE).toString())
                    else out.append(when (n) { 1 -> (cal.get(Calendar.MONTH) + 1).toString(); 2 -> "%02d".format(cal.get(Calendar.MONTH) + 1); 3 -> MONTHS[cal.get(Calendar.MONTH)].take(3); 4 -> MONTHS[cal.get(Calendar.MONTH)]; else -> MONTHS[cal.get(Calendar.MONTH)].take(1) })
                    i += n; lastWasHour = false
                }
                clean.regionMatches(i, "AM/PM", 0, 5, ignoreCase = true) -> { out.append(if (cal.get(Calendar.HOUR_OF_DAY) < 12) "AM" else "PM"); i += 5 }
                clean.regionMatches(i, "A/P", 0, 3, ignoreCase = true) -> { out.append(if (cal.get(Calendar.HOUR_OF_DAY) < 12) "A" else "P"); i += 3 }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString().trim()
    }

    private fun number(value: Double, section: String, negativeSign: Boolean): String {
        var percent = false
        val prefix = StringBuilder()
        val suffix = StringBuilder()
        val pattern = StringBuilder()
        var i = 0
        var quoted = false
        var seenPattern = false
        var patternEnded = false
        fun literal(ch: Char) { if (!seenPattern) prefix.append(ch) else { patternEnded = true; suffix.append(ch) } }
        while (i < section.length) {
            val c = section[i]
            when {
                c == '"' -> { quoted = !quoted }
                quoted -> literal(c)
                c == '\\' && i + 1 < section.length -> { literal(section[i + 1]); i++ }
                c == '_' -> { literal(' '); i++ }
                c == '*' -> i++
                c == '[' -> {
                    val end = section.indexOf(']', i)
                    val tag = if (end > i) section.substring(i + 1, end) else ""
                    if (tag.startsWith("$")) tag.removePrefix("$").substringBefore('-').forEach { literal(it) }
                    i = if (end > i) end else section.length
                }
                c == '%' -> { percent = true; literal('%') }
                (c == '0' || c == '#' || c == '?' || c == '.' || c == ',') && !patternEnded -> { seenPattern = true; pattern.append(c) }
                (c == 'E' || c == 'e') && i + 1 < section.length && (section[i + 1] == '+' || section[i + 1] == '-') && seenPattern ->
                    return scientific(value, pattern.toString(), negativeSign)
                else -> literal(c)
            }
            i++
        }
        if (!seenPattern) return (if (negativeSign) "-" else "") + prefix + suffix
        var shown = if (percent) value * 100.0 else value
        val p = pattern.toString()
        val intPart = p.substringBefore('.')
        val fracPart = if (p.contains('.')) p.substringAfter('.') else ""
        val thousands = intPart.trimEnd(',').contains(',')
        val scaleCommas = intPart.length - intPart.trimEnd(',').length
        repeat(scaleCommas) { shown /= 1000.0 }
        val decimals = fracPart.count { it == '0' || it == '#' || it == '?' }
        val minInt = intPart.count { it == '0' }
        val rounded = BigDecimal(shown).setScale(decimals, RoundingMode.HALF_UP)
        val text = rounded.abs().toPlainString()
        var whole = text.substringBefore('.')
        var frac = if (text.contains('.')) text.substringAfter('.') else ""
        // Optional decimals (#) lose their trailing zeros.
        var keep = frac.length
        while (keep > 0 && fracPart.getOrNull(keep - 1) == '#' && frac[keep - 1] == '0') keep--
        frac = frac.substring(0, keep)
        if (minInt == 0 && whole == "0" && frac.isNotEmpty()) whole = ""
        while (whole.length < minInt) whole = "0$whole"
        if (thousands && whole.length > 3) whole = whole.reversed().chunked(3).joinToString(",").reversed()
        val body = if (frac.isEmpty()) whole else "$whole.$frac"
        return (if (negativeSign && rounded.signum() != 0) "-" else "") + prefix + body + suffix
    }

    private fun scientific(value: Double, pattern: String, negativeSign: Boolean): String {
        val decimals = if (pattern.contains('.')) pattern.substringAfter('.').count { it == '0' || it == '#' } else 0
        val raw = String.format(java.util.Locale.US, "%.${decimals}E", Math.abs(value))
        val mantissa = raw.substringBefore('E')
        val exp = raw.substringAfter('E').toInt()
        return (if (negativeSign) "-" else "") + mantissa + "E" + (if (exp < 0) "-" else "+") + "%02d".format(Math.abs(exp))
    }
}
