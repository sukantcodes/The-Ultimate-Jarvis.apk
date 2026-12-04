package com.jarvis.assistant.tools.files

/** The colour looks a generated file can have. Colours are RRGGBB. [cover] is the PDF cover arrangement. */
internal class DocTheme(val name: String, val night: String, val accent: String, val accent2: String, val tint: String, val line: String, val soft: String, val cover: Int) {
    companion object {
        val all = listOf(
            DocTheme("midnight", "12172E", "454FDB", "8C93FF", "F1F2FC", "D9DCEB", "C3C9EB", 0),
            DocTheme("emerald", "0B2B24", "0F8A66", "46D6A4", "EDF8F3", "CFE6DC", "B9E3D2", 1),
            DocTheme("sunset", "3A1608", "D9541E", "FFA94D", "FFF4EC", "F2DACB", "FFD9BD", 2),
            DocTheme("ocean", "06283D", "0B7CB5", "4CC9F0", "ECF7FC", "CDE4EF", "B8E2F2", 1),
            DocTheme("plum", "2A0E37", "8E3FB5", "E08CFF", "F8EFFC", "E6D3EE", "E4C7F0", 2),
            DocTheme("graphite", "17181B", "A8791A", "E9B949", "F7F5EF", "E3DFD2", "D8D4C6", 0),
            DocTheme("crimson", "33070F", "C0243F", "FF7A8A", "FDEFF1", "F0D2D7", "F6C6CD", 1)
        )
        private val line = Regex("(?im)\\A\\s*theme\\s*:\\s*([a-z]+)[^\\n]*(\\n|\\z)")

        /** Reads an optional first line "theme: name"; otherwise the content itself picks a look, so files differ. */
        fun of(content: String): Pair<DocTheme, String> {
            val m = line.find(content)
            val body = if (m != null) content.substring(m.range.last + 1) else content
            val named = m?.let { hit -> all.firstOrNull { it.name == hit.groupValues[1].lowercase() } }
            val title = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
            return (named ?: all[Math.floorMod(title.lowercase().hashCode(), all.size)]) to body
        }
    }
}
