package com.jarvis.assistant.tools.files

/** How a PDF cover is arranged. */
internal enum class CoverLayout { FRAME, BAND, SIDEBAR, DARK, EDITORIAL, GEOMETRIC, PHOTO, SPLIT }

/** How section headings look inside the document. */
internal enum class HeadingStyle { RULE, BAR, BLOCK, CENTRED }

/** One complete PDF design: colours (RRGGBB), heading font, cover arrangement and section style. */
internal class PdfStyle(
    val name: String,
    val primary: String,
    val secondary: String,
    val accent: String,
    val paper: String,
    val tint: String,
    val line: String,
    val serifHeadings: Boolean,
    val cover: CoverLayout,
    val headings: HeadingStyle = HeadingStyle.RULE
) {
    val ink = "202124"
    val muted = "5F6368"

    companion object {
        val designs = listOf(
            PdfStyle("heritage", "7C2D12", "1F4538", "B45309", "FBF6F0", "F4EADD", "E3D3BF", true, CoverLayout.FRAME),
            PdfStyle("academic", "1E3A5F", "5B1F2A", "A67C2E", "FAF8F3", "EFF1F6", "D5DAE5", true, CoverLayout.FRAME),
            PdfStyle("elegant", "4A1D4F", "7A2E4D", "B8738A", "FCF7F9", "F7ECF1", "E8D3DD", true, CoverLayout.FRAME, HeadingStyle.CENTRED),
            PdfStyle("executive", "14213D", "33415C", "B8862B", "F8F7F4", "F1F0EC", "DEDBD2", true, CoverLayout.BAND),
            PdfStyle("vibrant", "312E81", "9D174D", "E4572E", "F7F7FF", "EEEEFD", "D9D9F5", false, CoverLayout.BAND, HeadingStyle.BLOCK),
            PdfStyle("modern", "0F4C5C", "15803D", "0E9594", "F4FAFA", "E8F5F4", "CBE4E2", false, CoverLayout.SIDEBAR, HeadingStyle.BAR),
            PdfStyle("corporate", "0B3C75", "1D4E89", "1E88E5", "F5F8FC", "EAF2FB", "CFDDEE", false, CoverLayout.SIDEBAR, HeadingStyle.BAR),
            PdfStyle("royal", "101A3A", "6B5320", "C9A227", "FBF9F2", "F5F0E0", "E5DCC0", true, CoverLayout.DARK, HeadingStyle.CENTRED),
            PdfStyle("noir", "161616", "3F3F46", "B8964E", "F7F7F5", "EFEEEA", "DCDAD3", true, CoverLayout.DARK),
            PdfStyle("magazine", "111111", "9F1239", "D62246", "FBFAF8", "F7ECEE", "E4DEDE", true, CoverLayout.EDITORIAL, HeadingStyle.BAR),
            PdfStyle("minimal", "222831", "4B5563", "6B7280", "FAFAFA", "F3F4F6", "E5E7EB", false, CoverLayout.EDITORIAL),
            PdfStyle("aurora", "3B1D72", "0F766E", "7C5CFC", "F8F6FF", "F0ECFD", "DDD6F7", false, CoverLayout.GEOMETRIC, HeadingStyle.BLOCK),
            PdfStyle("blueprint", "0A2E5C", "155E75", "2B8CC4", "F4F9FD", "E7F1FA", "C9DDEF", false, CoverLayout.GEOMETRIC, HeadingStyle.BAR),
            PdfStyle("nature", "1B4332", "2D6A4F", "7A9E3A", "F6F9F2", "ECF3E4", "D5E2C8", true, CoverLayout.PHOTO),
            PdfStyle("voyage", "073B4C", "9A3412", "D97706", "F5FAFB", "E8F3F5", "CCE1E6", true, CoverLayout.PHOTO, HeadingStyle.BAR),
            PdfStyle("coral", "7F1D1D", "1F2937", "EA6A47", "FFF7F4", "FDEDE7", "F4D7CC", false, CoverLayout.SPLIT, HeadingStyle.BLOCK)
        )

        /** Subject words and the designs that suit them; the title picks one, so different topics look different. */
        private val subjects = listOf(
            "heritage" to "history|heritage|culture|tagore|temple|ancient|monument|tradition|freedom|museum|unesco|festival",
            "executive royal noir" to "business|proposal|company|finance|market|strategy|annual|investment|award|certificate",
            "corporate minimal" to "invoice|resume|cv|policy|manual|minutes|agreement|letter|quotation",
            "modern blueprint aurora" to "science|technology|computer|software|data|engineering|robot|ai|physics|math|mathematics|chemistry|space",
            "nature" to "environment|nature|forest|wildlife|agriculture|solar|climate|biology|plant|water",
            "voyage" to "travel|tour|trip|itinerary|city|country|geography|journey",
            "elegant magazine" to "poetry|poem|wedding|art|music|dance|fashion|literature|biography|cinema",
            "vibrant coral aurora" to "event|sports|food|recipe|kids|party|campaign|youth|startup|marketing",
            "academic" to "assignment|research|thesis|study|project|essay|notes|chapter|exam|syllabus|college|school|university"
        ).map { (names, words) -> names.split(' ') to Regex("\\b($words)s?\\b", RegexOption.IGNORE_CASE) }

        private fun named(name: String) = designs.firstOrNull { it.name.equals(name, true) }

        /** [design] by name first, then an older "theme:" colour name, then whatever suits the title. */
        fun of(design: String?, theme: String?, title: String): PdfStyle {
            named(design?.trim().orEmpty())?.let { return it }
            DocTheme.all.firstOrNull { it.name.equals(theme?.trim(), true) }?.let { t ->
                val layout = when (t.cover) { 0 -> CoverLayout.BAND; 1 -> CoverLayout.SIDEBAR; else -> CoverLayout.FRAME }
                return PdfStyle(t.name, t.night, t.night, t.accent, "FAFAFA", t.tint, t.line, true, layout)
            }
            val seed = title.lowercase().hashCode()
            subjects.firstOrNull { it.second.containsMatchIn(title) }?.let { hit -> return named(hit.first[Math.floorMod(seed, hit.first.size)])!! }
            return designs[Math.floorMod(seed, designs.size)]
        }
    }
}
