package com.jarvis.assistant.tools.files

/** The small markdown subset every document generator understands. */
internal sealed class Block {
    data class Heading(val level: Int, val text: String) : Block()
    data class Paragraph(val text: String) : Block()
    data class Bullet(val text: String, val marker: String?) : Block()
    data class Quote(val text: String) : Block()
    data class Code(val lines: List<String>) : Block()
    data class Table(val rows: List<List<String>>) : Block()
    data class Chart(val title: String, val series: List<Pair<String, Double>>) : Block()
    object Rule : Block()
    /** A picture on its own line. [source] is "image: words", "ai: description" or a file path. */
    data class Image(val caption: String, val source: String) : Block()
}

internal object RichText {
    private val heading = Regex("^(#{1,6})\\s+(.*)")
    private val bullet = Regex("^\\s*[-*+]\\s+(.*)")
    private val numbered = Regex("^\\s*(\\d{1,3})[.)]\\s+(.*)")
    private val separator = Regex("^\\s*\\|?[\\s:|-]*-{2,}[\\s:|-]*\\|?\\s*$")

    val picture = Regex("^!\\[([^\\]]*)\\]\\((.+)\\)\\s*$")

    /** Removes inline markdown marks, keeping the words. */
    fun plain(s: String): String = s
        .replace(Regex("\\[([^\\]]+)]\\(([^)]+)\\)"), "$1 ($2)")
        .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
        .replace(Regex("__(.+?)__"), "$1")
        .replace(Regex("(?<![*\\w])\\*(?!\\s)(.+?)(?<!\\s)\\*(?![*\\w])"), "$1")
        .replace(Regex("`([^`]+)`"), "$1")

    /** With [keepMarks] the inline marks (bold, italic, links) stay in the text for designers that draw them. */
    fun parse(content: String, keepMarks: Boolean = false): List<Block> {
        val clean: (String) -> String = if (keepMarks) { s -> s } else { s -> plain(s) }
        val lines = content.replace("\r", "").replace("\t", "    ").lines()
        val out = ArrayList<Block>()
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            val t = l.trim()
            if (t.startsWith("```")) {
                val code = ArrayList<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) code += lines[i++]
                i++
                out += Block.Code(code)
                continue
            }
            if (t.startsWith("[CHART", ignoreCase = true) && t.endsWith("]")) {
                val title = t.removePrefix("[CHART").removePrefix("[chart").removeSuffix("]").trim().ifBlank { "Chart" }
                i++
                val pairs = ArrayList<Pair<String, Double>>()
                while (i < lines.size && lines[i].contains(':')) {
                    val parts = lines[i].split(':', limit = 2)
                    val num = parts[1].trim().removeSuffix("%").toDoubleOrNull()
                    if (parts[0].isNotBlank() && num != null) {
                        pairs += plain(parts[0].trim()) to num
                        i++
                    } else break
                }
                if (pairs.isNotEmpty()) out += Block.Chart(plain(title), pairs)
                continue
            }
            if (t.startsWith("|") && i + 1 < lines.size && separator.matches(lines[i + 1])) {
                val rows = ArrayList<List<String>>()
                rows += cells(t, clean)
                i += 2
                while (i < lines.size && lines[i].trim().startsWith("|")) rows += cells(lines[i++].trim(), clean)
                out += Block.Table(rows)
                continue
            }
            val h = heading.find(t)
            val b = bullet.find(l)
            val n = numbered.find(l)
            when {
                t.isEmpty() -> Unit
                picture.matches(t) -> picture.find(t)!!.let { out += Block.Image(clean(it.groupValues[1]), it.groupValues[2].trim()) }
                t == "---" || t == "***" -> out += Block.Rule
                h != null -> out += Block.Heading(h.groupValues[1].length, clean(h.groupValues[2]))
                t.startsWith(">") -> out += Block.Quote(clean(t.removePrefix(">").trim()))
                b != null -> out += Block.Bullet(clean(b.groupValues[1]), null)
                n != null -> out += Block.Bullet(clean(n.groupValues[2]), n.groupValues[1] + ".")
                else -> out += Block.Paragraph(clean(t))
            }
            i++
        }
        return out
    }

    private fun cells(row: String, clean: (String) -> String) = row.trim().removePrefix("|").removeSuffix("|").split("|").map { clean(it.trim()) }
}
