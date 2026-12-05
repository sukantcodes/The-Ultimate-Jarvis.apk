package com.jarvis.assistant.tools.files

/** Puts the "Created By Jarvis" heading and watermark into every file Jarvis creates. Data formats (json, csv code files) are left untouched. */
object JarvisMark {
    const val TEXT = "Created By Jarvis"

    private val prose = setOf("docx", "odt", "md", "txt", "pdf")
    private val slides = setOf("pptx", "odp")
    private val sheets = setOf("xlsx", "ods")
    private val html = setOf("html", "htm")

    /** [content] without the mark lines, and whether it carried the mark. Used by designers that draw it themselves. */
    fun split(content: String): Pair<String, Boolean> {
        val lines = content.lines()
        val rest = lines.filterNot { it.trim().equals(TEXT, ignoreCase = true) }
        return rest.joinToString("\n").trim('\n') to (rest.size != lines.size)
    }

    fun apply(ext: String, content: String): String {
        val e = ext.lowercase()
        if (content.contains(TEXT, ignoreCase = true)) return content
        return when (e) {
            in html -> markHtml(content)
            "md", "txt", "odt" -> "$TEXT\n\n$content\n\n$TEXT"
            "docx" -> "$content\n\n$TEXT"
            "pdf" -> "$content\n\n$TEXT"
            in slides -> content.split(Regex("(?m)^---\\s*$")).joinToString("\n---\n") { slide ->
                if (slide.isBlank()) slide else slide.trimEnd() + "\n$TEXT\n"
            }
            in sheets -> "$content\n\n$TEXT"
            else -> content
        }
    }

    /** A heading comment, a generator tag and a small fixed watermark in the corner of the page. */
    fun markHtml(html: String): String {
        if (html.contains(TEXT, ignoreCase = true)) return html
        // Only a finished page is marked: fragments and the first part of a file written in pieces stay untouched.
        if (!html.contains("</body>", ignoreCase = true)) return html
        val badge = "<div style=\"position:fixed;right:10px;bottom:8px;z-index:2147483647;font:600 12px system-ui,sans-serif;" +
            "color:rgba(110,110,110,.8);background:rgba(255,255,255,.65);padding:3px 9px;border-radius:10px;pointer-events:none\">$TEXT</div>"
        val bodyClose = Regex("</body>", RegexOption.IGNORE_CASE).findAll(html).lastOrNull()
        val withBadge = if (bodyClose != null) html.substring(0, bodyClose.range.first) + badge + "\n" + html.substring(bodyClose.range.first) else html
        val headClose = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(withBadge)
        val meta = "<!-- $TEXT --><meta name=\"generator\" content=\"$TEXT\">"
        return if (headClose != null) withBadge.substring(0, headClose.range.last + 1) + meta + withBadge.substring(headClose.range.last + 1) else "<!-- $TEXT -->\n" + withBadge
    }
}
