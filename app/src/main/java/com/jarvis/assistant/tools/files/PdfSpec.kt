package com.jarvis.assistant.tools.files

/** A picture named in the document. "![Title | one line](source)" gives a card its title and description. */
internal class PdfPicture(val title: String, val text: String, val source: String)

internal sealed class PdfPart {
    class Flow(val block: Block) : PdfPart()
    class Photos(val heading: String, val pictures: List<PdfPicture>, val cutOut: Boolean) : PdfPart()
    class Finale(val heading: String, val picture: PdfPicture, val lines: List<String>) : PdfPart()
    class Details(val heading: String, val rows: List<Pair<String, String>>) : PdfPart()
    object PageBreak : PdfPart()
}

/** What the writer of a document asked for. Everything is optional, so plain markdown works too. */
internal class PdfSpec(
    val style: PdfStyle,
    val title: String,
    val subtitle: String,
    val badge: String,
    val strip: String,
    val motto: String,
    val hero: PdfPicture?,
    val details: PdfPart.Details?,
    val parts: List<PdfPart>,
    val contents: Boolean?,
    val coverPage: Boolean?,
    val watermark: String?
) {
    companion object {
        private val setting = Regex("^(design|theme|badge|strip|motto|contents|cover)\\s*:\\s*(.*)$", RegexOption.IGNORE_CASE)
        private val marker = Regex("^\\[(PHOTOS|CUTOUTS|FINALE|DETAILS|PAGEBREAK)\\b\\s*:?\\s*([^\\]]*)]$", RegexOption.IGNORE_CASE)

        fun picture(line: String): PdfPicture? = RichText.picture.find(line.trim())?.let { m ->
            val label = m.groupValues[1]
            PdfPicture(label.substringBefore('|').trim(), if ('|' in label) label.substringAfter('|').trim() else "", m.groupValues[2].trim())
        }

        /** Removes a code fence around the whole document and the HTML line breaks some models add. */
        private fun tidy(content: String): List<String> {
            var lines = content.replace("\r", "").replace(Regex("(?i)<br\\s*/?>"), "\n").trim().lines()
            val opening = lines.firstOrNull()?.trim()?.lowercase()
            if (opening in setOf("```", "```markdown", "```md") && lines.size > 2 && lines.last().trim() == "```") lines = lines.subList(1, lines.size - 1)
            return lines
        }

        fun parse(content: String): PdfSpec {
            val (unmarked, marked) = JarvisMark.split(content)
            val lines = tidy(unmarked)
            val settings = HashMap<String, String>()
            val parts = ArrayList<PdfPart>()
            val buffer = StringBuilder()
            var title = ""
            var subtitle = ""
            var hero: PdfPicture? = null
            var details: PdfPart.Details? = null
            var bodyStarted = false
            var fenced = false

            fun flush() {
                if (buffer.isNotBlank()) RichText.parse(buffer.toString(), keepMarks = true).forEach { parts += PdfPart.Flow(it) }
                buffer.setLength(0)
            }

            var i = 0
            while (i < lines.size) {
                val raw = lines[i]
                val t = raw.trim()
                if (t.startsWith("```")) fenced = !fenced
                if (fenced || t.startsWith("```")) { bodyStarted = true; buffer.appendLine(raw); i++; continue }
                // Cover settings are read only before the body starts, so "Design: ..." later stays ordinary text.
                val set = if (!bodyStarted) setting.find(t.replace("**", "")) else null
                if (set != null) { settings[set.groupValues[1].lowercase()] = set.groupValues[2].trim(); i++; continue }
                if (!bodyStarted && title.isEmpty() && t.startsWith("# ")) { title = RichText.plain(t.removePrefix("# ").trim()); i++; continue }
                if (!bodyStarted && title.isNotEmpty() && subtitle.isEmpty() && t.startsWith(">")) { subtitle = RichText.plain(t.removePrefix(">").trim()); i++; continue }
                if (!bodyStarted && title.isNotEmpty() && hero == null) {
                    val found = picture(t)
                    if (found != null) { hero = found; i++; continue }
                }
                val mark = marker.find(t)
                if (mark != null) {
                    flush()
                    val kind = mark.groupValues[1].uppercase()
                    val heading = RichText.plain(mark.groupValues[2].trim())
                    i++
                    when (kind) {
                        "PAGEBREAK" -> parts += PdfPart.PageBreak
                        "DETAILS" -> {
                            val rows = ArrayList<Pair<String, String>>()
                            while (i < lines.size) {
                                val row = lines[i].trim()
                                if (row.isEmpty() && rows.isEmpty()) { i++; continue }
                                if (row.isEmpty() || ':' !in row || row.startsWith("#") || row.startsWith("[") || row.startsWith("!")) break
                                rows += RichText.plain(row.substringBefore(':').trim().removePrefix("- ")) to RichText.plain(row.substringAfter(':').trim())
                                i++
                            }
                            val block = PdfPart.Details(heading.ifBlank { "Details" }, rows)
                            if (rows.isNotEmpty()) { if (!bodyStarted && details == null) details = block else parts += block }
                        }
                        else -> {
                            val pictures = ArrayList<PdfPicture>()
                            val text = ArrayList<String>()
                            while (i < lines.size) {
                                val row = lines[i].trim()
                                if (row.isEmpty()) { i++; continue }
                                val found = picture(row)
                                if (found != null) pictures += found
                                else if (kind == "FINALE" && pictures.isNotEmpty() && !row.startsWith("#") && !row.startsWith("[")) text += row.removePrefix(">").trim()
                                else break
                                i++
                            }
                            if (kind == "FINALE") pictures.firstOrNull()?.let { parts += PdfPart.Finale(heading, it, text) }
                            else if (pictures.isNotEmpty()) parts += PdfPart.Photos(heading, pictures, kind == "CUTOUTS")
                            bodyStarted = true
                        }
                    }
                    continue
                }
                if (t.isNotEmpty()) bodyStarted = true
                buffer.appendLine(raw)
                i++
            }
            flush()
            fun flag(key: String) = settings[key]?.lowercase()?.let { it !in setOf("off", "no", "false", "none") }
            return PdfSpec(
                PdfStyle.of(settings["design"], settings["theme"], "$title $subtitle"),
                title, subtitle,
                RichText.plain(settings["badge"].orEmpty()), RichText.plain(settings["strip"].orEmpty()), settings["motto"].orEmpty(),
                hero, details, parts, flag("contents"), flag("cover"),
                if (marked) JarvisMark.TEXT else null
            )
        }
    }
}
