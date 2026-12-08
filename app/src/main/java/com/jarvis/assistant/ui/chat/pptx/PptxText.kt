package com.jarvis.assistant.ui.chat.pptx

import org.w3c.dom.Element

/** Inherited text settings, highest priority first. */
internal class TextContext(
    val theme: PptxTheme,
    val listStyles: List<Element>,
    val fallbackColor: Rgba?,
    val major: Boolean,
    val slideNumber: Int,
    /** The colour a shape style asks for; it outranks inherited text colours. */
    val referenceColor: Rgba? = null
)

internal object PptxText {
    fun hasText(body: Element?): Boolean = body != null && body.deep("t").any { it.textContent.isNotEmpty() }

    /** The whole text body of a shape or table cell as positioned HTML. */
    fun render(body: Element, bodyProps: List<Element>, ctx: TextContext, cell: Boolean = false): String {
        fun prop(name: String): String? = bodyProps.firstNotNullOfOrNull { it.at(name) }
        fun inset(name: String, fallback: Long) = px(prop(name)?.toLongOrNull() ?: fallback)
        val autofit = bodyProps.firstNotNullOfOrNull { p -> p.kids().firstOrNull { it.tag == "normAutofit" || it.tag == "noAutofit" || it.tag == "spAutoFit" } }
        val fontScale = if (autofit?.tag == "normAutofit") (autofit.num("fontScale") ?: 100000L) / 100000.0 else 1.0
        val justify = when (prop("anchor")) { "ctr" -> "center"; "b" -> "flex-end"; else -> "flex-start" }
        val html = StringBuilder()
        val counters = IntArray(10)
        body.children("p").forEachIndexed { index, p -> html.append(paragraph(p, index, ctx, fontScale, counters)) }
        val padding = "padding:${inset("tIns", 45720)}px ${inset("rIns", 91440)}px ${inset("bIns", 45720)}px ${inset("lIns", 91440)}px"
        val noWrap = if (prop("wrap") == "none") "white-space:pre;" else ""
        val vertical = when (prop("vert")) { "vert", "eaVert" -> "writing-mode:vertical-rl;"; "vert270" -> "writing-mode:vertical-rl;transform:rotate(180deg);"; else -> "" }
        val fit = if (autofit?.tag == "noAutofit" || cell) "" else " data-fit=\"1\""
        val kind = if (cell) "tc-text" else "text"
        return "<div class=\"$kind\"$fit style=\"justify-content:$justify;$padding;$noWrap$vertical\"><div class=\"flow\">$html</div></div>"
    }

    private fun paragraph(p: Element, index: Int, ctx: TextContext, fontScale: Double, counters: IntArray): String {
        val own = p.child("pPr")
        val level = (own?.num("lvl") ?: 0L).toInt().coerceIn(0, 8)
        val chain = ArrayList<Element>()
        own?.let { chain += it }
        for (style in ctx.listStyles) {
            style.child("lvl${level + 1}pPr")?.let { chain += it }
            style.child("defPPr")?.let { chain += it }
        }
        fun attr(name: String): String? = chain.firstNotNullOfOrNull { it.at(name) }
        val defaults = chain.mapNotNull { it.child("defRPr") }
        val runs = p.kids().filter { it.tag == "r" || it.tag == "br" || it.tag == "fld" }
        val textRuns = runs.filter { it.tag != "br" }
        val firstProps = listOfNotNull(textRuns.firstOrNull()?.child("rPr") ?: p.child("endParaRPr")) + defaults
        val size = fontSize(firstProps, fontScale)

        val style = StringBuilder()
        style.append("text-align:").append(when (attr("algn")) { "ctr" -> "center"; "r" -> "right"; "just", "dist" -> "justify"; else -> "left" }).append(';')
        if (attr("rtl") == "1") style.append("direction:rtl;")
        val margin = px(attr("marL")?.toLongOrNull() ?: 0L)
        val indent = px(attr("indent")?.toLongOrNull() ?: 0L)
        // Padding, not margin: the hanging bullet must stay inside the box so wipe animations do not clip it.
        style.append("padding-left:${margin}px;text-indent:${indent}px;")
        style.append("font-size:${fmt(size)}px;")

        fun spacing(name: String): String? {
            val holder = chain.firstNotNullOfOrNull { it.child(name) } ?: return null
            holder.child("spcPts")?.num("val")?.let { return fmt(it / 100.0 * PT) + "px" }
            holder.child("spcPct")?.num("val")?.let { return fmt(it / 100000.0 * size * 1.2) + "px" }
            return null
        }
        if (index > 0) spacing("spcBef")?.let { style.append("margin-top:$it;") }
        spacing("spcAft")?.let { style.append("margin-bottom:$it;") }
        val line = chain.firstNotNullOfOrNull { it.child("lnSpc") }
        val hasIndic = textRuns.any { tr -> tr.child("t")?.textContent.orEmpty().any { it in '\u0900'..'\u09FF' } }
        val baseLineRatio = if (hasIndic) 1.36 else 1.2
        val lineHeight = line?.child("spcPts")?.num("val")?.let { fmt(it / 100.0 * PT) + "px" }
            ?: fmt(baseLineRatio * ((line?.child("spcPct")?.num("val") ?: 100000L) / 100000.0))
        style.append("line-height:$lineHeight;")

        val content = StringBuilder()
        val hasText = textRuns.any { it.child("t")?.textContent?.isNotEmpty() == true }
        val bullet = chain.firstNotNullOfOrNull { e -> e.kids().firstOrNull { it.tag == "buNone" || it.tag == "buChar" || it.tag == "buAutoNum" || it.tag == "buBlip" } }
        if (hasText && bullet != null && bullet.tag != "buNone") {
            val mark = when (bullet.tag) {
                "buChar" -> symbol(bullet.at("char") ?: "•")
                "buAutoNum" -> {
                    counters[level]++
                    number(bullet.at("type").orEmpty(), counters[level] + ((bullet.num("startAt") ?: 1L).toInt() - 1))
                }
                else -> "•"
            }
            val color = ctx.theme.color(chain.firstNotNullOfOrNull { it.child("buClr") }) ?: runColor(firstProps, ctx)
            val scale = (chain.firstNotNullOfOrNull { it.child("buSzPct") }?.num("val") ?: 100000L) / 100000.0
            val width = if (indent < 0) "display:inline-block;min-width:${-indent}px;" else "margin-right:.45em;"
            content.append("<span class=\"bu\" style=\"$width").append("text-indent:0;font-size:${fmt(size * scale)}px;")
                .append(color?.let { "color:${it.css()};" }.orEmpty()).append("\">").append(escape(mark)).append("</span>")
        }
        if (bullet == null || bullet.tag != "buAutoNum") counters[level] = 0
        for (r in runs) {
            if (r.tag == "br") {
                content.append("<br>")
                continue
            }
            val text = if (r.tag == "fld" && r.at("type") == "slidenum") ctx.slideNumber.toString() else r.child("t")?.textContent.orEmpty()
            content.append(run(text, listOfNotNull(r.child("rPr")) + defaults, ctx, fontScale))
        }
        if (!hasText) content.append("&#8203;")
        return "<div class=\"para\" data-p=\"$index\" style=\"$style\">$content</div>"
    }

    private fun fontSize(props: List<Element>, scale: Double): Double =
        (props.firstNotNullOfOrNull { it.num("sz") } ?: 1800L) / 100.0 * PT * scale

    private fun runColor(props: List<Element>, ctx: TextContext): Rgba? {
        for (p in if (ctx.referenceColor != null) props.take(1).filter { it.tag == "rPr" } else props) {
            ctx.theme.color(p.child("solidFill"))?.let { return it }
            p.child("gradFill")?.first("gs")?.let { gs -> ctx.theme.color(gs)?.let { return it } }
        }
        return ctx.referenceColor ?: ctx.fallbackColor
    }

    private fun run(text: String, props: List<Element>, ctx: TextContext, scale: Double): String {
        fun attr(name: String): String? = props.firstNotNullOfOrNull { it.at(name) }
        val style = StringBuilder("font-size:${fmt(fontSize(props, scale))}px;")
        val own = props.firstOrNull()
        val link = own?.child("hlinkClick") != null
        val color = if (link && own?.child("solidFill") == null) Rgba.of(ctx.theme.schemeHex("hlink")) else runColor(props, ctx)
        color?.let { style.append("color:${it.css()};") }
        if (attr("b").let { it == "1" || it == "true" }) style.append("font-weight:700;")
        if (attr("i").let { it == "1" || it == "true" }) style.append("font-style:italic;")
        val lines = ArrayList<String>()
        if (link || attr("u").let { it != null && it != "none" }) lines += "underline"
        if (attr("strike").let { it == "sngStrike" || it == "dblStrike" }) lines += "line-through"
        if (lines.isNotEmpty()) style.append("text-decoration:${lines.joinToString(" ")};")
        attr("baseline")?.toLongOrNull()?.takeIf { it != 0L }?.let { style.append("vertical-align:${if (it > 0) "super" else "sub"};font-size:.65em;") }
        attr("spc")?.toLongOrNull()?.let { style.append("letter-spacing:${fmt(it / 100.0 * PT)}px;") }
        if (attr("cap") == "all") style.append("text-transform:uppercase;")
        val face = props.firstNotNullOfOrNull { it.child("latin")?.at("typeface") }
        val csFace = props.firstNotNullOfOrNull { it.child("cs")?.at("typeface") }?.takeIf { it.isNotBlank() }
        val hasBengali = text.any { it in '\u0980'..'\u09FF' }
        val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
        val family = when {
            face == null -> if (ctx.major) ctx.theme.majorFont else ctx.theme.minorFont
            face.startsWith("+mj") -> ctx.theme.majorFont
            face.startsWith("+mn") -> ctx.theme.minorFont
            else -> face
        }
        val indicFallback = when {
            hasBengali -> "'Noto Sans Bengali','MiSansBengaliVF',"
            hasDevanagari -> "'Noto Sans Devanagari','MiSansDevanagariVF',"
            csFace != null -> "'${csFace.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }}',"
            else -> ""
        }
        style.append("font-family:").append(indicFallback).append(fontStack(family)).append(';')
        props.firstNotNullOfOrNull { it.child("highlight") }?.let { h -> ctx.theme.color(h)?.let { style.append("background:${it.css()};") } }
        return "<span style=\"$style\">${escape(text)}</span>"
    }

    /** Office fonts are mostly missing on phones, so each one falls back to the closest family Android ships. */
    private fun fontStack(family: String): String {
        val clean = family.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }
        val lower = clean.lowercase()
        val generic = when {
            listOf("times", "georgia", "cambria", "garamond", "book").any { it in lower } -> "'Noto Serif',serif"
            listOf("courier", "consolas", "mono").any { it in lower } -> "'Droid Sans Mono',monospace"
            "calibri" in lower || "aptos" in lower -> "Carlito,Roboto,sans-serif"
            else -> "Roboto,sans-serif"
        }
        return "'$clean',$generic"
    }

    /** Wingdings bullets are private-use glyphs that phones cannot draw. */
    private fun symbol(mark: String): String {
        val c = mark.firstOrNull() ?: return "•"
        return when {
            c.code == 0xF0FC || c.code == 0xFC -> "✓"
            c.code == 0xF0D8 || c.code == 0xD8 -> "➢"
            c.code == 0xF0A7 || c.code == 0xA7 -> "▪"
            c.code >= 0xE000 && c.code <= 0xF8FF -> "•"
            else -> mark
        }
    }

    private fun number(type: String, n: Int): String {
        val body = when {
            type.startsWith("alphaLc") -> ('a' + (n - 1).coerceIn(0, 25)).toString()
            type.startsWith("alphaUc") -> ('A' + (n - 1).coerceIn(0, 25)).toString()
            type.startsWith("romanLc") -> roman(n).lowercase()
            type.startsWith("romanUc") -> roman(n)
            else -> n.toString()
        }
        return when {
            type.endsWith("ParenR") -> "$body)"
            type.endsWith("ParenBoth") -> "($body)"
            else -> "$body."
        }
    }

    private fun roman(n: Int): String {
        var left = n.coerceIn(1, 399)
        val out = StringBuilder()
        for ((value, text) in listOf(100 to "C", 90 to "XC", 50 to "L", 40 to "XL", 10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I")) {
            while (left >= value) {
                out.append(text)
                left -= value
            }
        }
        return out.toString()
    }
}
