package com.jarvis.assistant.tools.files

/**
 * Designed 16:9 PowerPoint decks in the same sixteen designs as the PDFs. The writer only supplies text; the layout of
 * each slide (cover, agenda, section, number cards, timeline, comparison, table, chart, quote, gallery, picture split,
 * cards, steps, list, closing) is chosen from what is on it. Text is sized to fit, and everything stays editable.
 */
internal object SlideDesigner {
    private const val P = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
    private const val TREE = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>"
    // Positions below are in points on a 960 x 540 slide.
    private const val W = 960.0
    private const val H = 540.0
    private const val INK = "23262F"
    private const val MUTED = "6B7080"

    private fun emu(v: Double) = Math.round(v * 12700)

    // ---------- What the writer asked for ----------

    internal class Slide(
        val title: String,
        val tags: Map<String, String>,
        val points: List<String>,
        val quotes: List<String>,
        val rows: List<List<String>>,
        val pictures: List<Block.Image>,
        val notes: String
    )

    internal class Deck(val style: PdfStyle, val slides: List<Slide>, val marked: Boolean)

    private val tag = Regex("^\\[(AGENDA|SECTION|TIMELINE|COMPARE|CHART|QUOTE|FULL|STEPS|CLOSING)\\b\\s*:?\\s*([^\\]]*)]$", RegexOption.IGNORE_CASE)
    private val setting = Regex("(?i)^(design|theme)\\s*:\\s*([a-z]+)\\s*$")
    private val divider = Regex("(?m)^\\s*---+\\s*$")
    private val closingTitle = Regex("(?i)thank|question|next step|contact|conclusion|धन्यवाद|ধন্যবাদ")

    internal fun deck(content: String): Deck {
        val (unmarked, marked) = JarvisMark.split(content)
        var lines = unmarked.replace("\r", "").trim().lines()
        // Smaller models sometimes wrap the whole deck in a code fence.
        if (lines.size > 2 && lines.first().trim().startsWith("```") && lines.last().trim() == "```") lines = lines.subList(1, lines.size - 1)
        val settings = HashMap<String, String>()
        var start = 0
        while (start < lines.size) {
            val t = lines[start].trim().replace("**", "")
            val m = setting.find(t)
            if (m != null) settings[m.groupValues[1].lowercase()] = m.groupValues[2]
            else if (t.isNotEmpty() && !divider.matches(t)) break
            start++
        }
        var body = lines.drop(start).joinToString("\n")
        // A deck written with "## " headings and no "---" lines still becomes separate slides.
        if (!divider.containsMatchIn(body) && Regex("(?m)^##\\s").findAll(body).count() >= 2) body = body.replace(Regex("(?m)^(?=##\\s)"), "---\n")
        val slides = body.split(divider).map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(body.trim()) }.map { slide(it) }
        val style = PdfStyle.of(settings["design"], settings["theme"], slides.firstOrNull()?.title.orEmpty())
        return Deck(style, slides, marked)
    }

    private fun slide(text: String): Slide {
        val split = Regex("(?im)^Notes?:\\s*").split(text, limit = 2)
        val tags = LinkedHashMap<String, String>()
        val points = ArrayList<String>()
        val quotes = ArrayList<String>()
        val rows = ArrayList<List<String>>()
        val pictures = ArrayList<Block.Image>()
        var title: String? = null
        for (raw in split[0].lines()) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            val mark = tag.find(t)
            if (mark != null) { tags[mark.groupValues[1].uppercase()] = RichText.plain(mark.groupValues[2].trim()); continue }
            val picture = RichText.picture.find(t)
            if (picture != null) { pictures += Block.Image(picture.groupValues[1].trim(), picture.groupValues[2].trim()); continue }
            if (title == null) {
                title = RichText.plain(t.replace(Regex("^#{1,6}\\s+"), "").replace(Regex("(?i)^\\**(slide\\s*\\d+|title)\\**\\s*[:\\-–—]\\s*"), ""))
                continue
            }
            if (t.length > 1 && t.startsWith("|") && t.endsWith("|")) {
                if (!Regex("^[\\s:|-]+$").matches(t)) rows += t.removePrefix("|").removeSuffix("|").split('|').map { RichText.plain(it.trim()) }
                continue
            }
            if (t.startsWith(">")) { quotes += t.removePrefix(">").trim(); continue }
            if (t.startsWith("##")) { points += "## " + RichText.plain(t.trimStart('#').trim()); continue }
            points += t.replace(Regex("^([-*+•]|\\d{1,2}[.)])\\s+"), "")
        }
        return Slide(title.orEmpty(), tags, points, quotes, rows, pictures, split.getOrNull(1)?.trim().orEmpty())
    }

    // ---------- Drawing ----------

    private class Span(val text: String, val bold: Boolean)

    private fun spans(text: String): List<Span> {
        val out = ArrayList<Span>()
        var last = 0
        for (m in Regex("\\*\\*(.+?)\\*\\*").findAll(text)) {
            if (m.range.first > last) out += Span(RichText.plain("x" + text.substring(last, m.range.first) + "x").drop(1).dropLast(1), false)
            out += Span(RichText.plain(m.groupValues[1]), true)
            last = m.range.last + 1
        }
        if (last < text.length) out += Span(if (last == 0) RichText.plain(text) else RichText.plain("x" + text.substring(last)).drop(1), false)
        return out
    }

    /** One paragraph. [bullet] is the bullet colour; [gap] is the space above in points. */
    private fun para(text: String, size: Double, color: String, bold: Boolean = false, align: String = "l", bullet: String? = null,
                     gap: Double = 0.0, serif: Boolean = false, italic: Boolean = false, spacing: Double = 0.0): String {
        val pPr = StringBuilder("<a:pPr algn=\"$align\"")
        if (bullet != null) pPr.append(" marL=\"${emu(size)}\" indent=\"-${emu(size)}\"")
        pPr.append(">")
        if (gap > 0) pPr.append("<a:spcBef><a:spcPts val=\"${(gap * 100).toInt()}\"/></a:spcBef>")
        if (bullet != null) pPr.append("<a:buClr><a:srgbClr val=\"$bullet\"/></a:buClr><a:buChar char=\"◆\"/>") else pPr.append("<a:buNone/>")
        pPr.append("</a:pPr>")
        val font = if (serif) "+mj-lt" else "+mn-lt"
        val runs = spans(text).joinToString("") {
            "<a:r><a:rPr lang=\"en-US\" sz=\"${(size * 100).toInt()}\" b=\"${if (bold || it.bold) 1 else 0}\" i=\"${if (italic) 1 else 0}\"" +
                (if (spacing != 0.0) " spc=\"${(spacing * 100).toInt()}\"" else "") +
                "><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill><a:latin typeface=\"$font\"/></a:rPr><a:t>${OfficeDesigner.esc(it.text)}</a:t></a:r>"
        }
        return "<a:p>$pPr$runs</a:p>"
    }

    /** The largest size from [max] down at which all [texts] fit a box of [width] x [height] points. */
    private fun fit(texts: List<String>, width: Double, height: Double, max: Double, min: Double = 10.0, gap: Double = 0.0): Double {
        var size = max
        while (size > min) {
            val perLine = ((width - 16.0) / (size * 0.52)).coerceAtLeast(1.0)
            val used = texts.sumOf { Math.ceil(it.length.coerceAtLeast(1) / perLine) * size * 1.22 + gap }
            val longest = texts.maxOfOrNull { t -> t.split(' ').maxOf { it.length } } ?: 0
            if (used <= height - 8.0 && longest <= perLine) break
            size -= 1.0
        }
        return size
    }

    /** Collects shapes; shapes marked as animated enter one after another. */
    private class Shapes {
        val xml = StringBuilder()
        val animated = ArrayList<Int>()
        val pictures = ArrayList<DocImage>()
        private var next = 2

        fun box(x: Double, y: Double, w: Double, h: Double, fill: String? = null, text: String = "<a:p/>", anchor: String = "t",
                shape: String = "rect", animate: Boolean = false, alpha: Int = 100, shadow: Boolean = false, outline: String? = null,
                inset: Double = 7.0, dashed: Boolean = false) {
            val id = next++
            if (animate) animated += id
            val paint = fill?.let { "<a:solidFill><a:srgbClr val=\"$it\">" + (if (alpha < 100) "<a:alpha val=\"${alpha * 1000}\"/>" else "") + "</a:srgbClr></a:solidFill>" } ?: "<a:noFill/>"
            val line = outline?.let { "<a:ln w=\"15875\"><a:solidFill><a:srgbClr val=\"$it\"/></a:solidFill>" + (if (dashed) "<a:prstDash val=\"dash\"/>" else "") + "</a:ln>" } ?: "<a:ln><a:noFill/></a:ln>"
            val effect = if (shadow) "<a:effectLst><a:outerShdw blurRad=\"228600\" dist=\"76200\" dir=\"5400000\" rotWithShape=\"0\"><a:srgbClr val=\"000000\"><a:alpha val=\"13000\"/></a:srgbClr></a:outerShdw></a:effectLst>" else ""
            xml.append("<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"Shape $id\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"${emu(x)}\" y=\"${emu(y)}\"/><a:ext cx=\"${emu(w)}\" cy=\"${emu(h)}\"/></a:xfrm>")
                .append("<a:prstGeom prst=\"$shape\"><a:avLst/></a:prstGeom>$paint$line$effect</p:spPr>")
                .append("<p:txBody><a:bodyPr wrap=\"square\" lIns=\"${emu(inset)}\" rIns=\"${emu(inset)}\" tIns=\"45720\" bIns=\"45720\" anchor=\"$anchor\"><a:normAutofit/></a:bodyPr><a:lstStyle/>$text</p:txBody></p:sp>")
        }

        /** A picture that fills the frame; the overflow is cropped evenly. */
        fun picture(image: DocImage, x: Double, y: Double, w: Double, h: Double, animate: Boolean = true) {
            val id = next++
            if (animate) animated += id
            pictures += image
            val frame = w / h
            val actual = image.width.toDouble() / image.height
            val crop = if (actual > frame) { val c = ((1 - frame / actual) * 50000).toInt(); "l=\"$c\" r=\"$c\"" }
            else { val c = ((1 - actual / frame) * 50000).toInt(); "t=\"$c\" b=\"$c\"" }
            xml.append("<p:pic><p:nvPicPr><p:cNvPr id=\"$id\" name=\"Picture $id\"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"rId${pictures.size + 1}\"/><a:srcRect $crop/><a:stretch><a:fillRect/></a:stretch></p:blipFill>")
                .append("<p:spPr><a:xfrm><a:off x=\"${emu(x)}\" y=\"${emu(y)}\"/><a:ext cx=\"${emu(w)}\" cy=\"${emu(h)}\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>")
        }

        /** A real, editable PowerPoint table. */
        fun table(rows: List<List<String>>, x: Double, y: Double, w: Double, h: Double, style: PdfStyle) {
            val id = next++
            animated += id
            val cols = rows.maxOf { it.size }
            val weight = (0 until cols).map { c -> rows.maxOf { it.getOrNull(c)?.length ?: 0 }.coerceIn(6, 40).toDouble() }
            val widths = weight.map { it / weight.sum() * w }
            val rowHeight = minOf(h / rows.size, 44.0)
            var size = 18.0
            while (size > 9.0 && rows.sumOf { row -> row.indices.maxOf { c -> Math.ceil(row[c].length.coerceAtLeast(1) / ((widths[c] - 14.0) / (size * 0.52)).coerceAtLeast(1.0)) } * size * 1.25 + 8.0 } > h) size -= 1.0
            fun edge(name: String, color: String) = "<a:$name w=\"9525\"><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill></a:$name>"
            xml.append("<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"$id\" name=\"Table $id\"/><p:cNvGraphicFramePr><a:graphicFrameLocks noGrp=\"1\"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr>")
                .append("<p:xfrm><a:off x=\"${emu(x)}\" y=\"${emu(y)}\"/><a:ext cx=\"${emu(w)}\" cy=\"${emu(rowHeight * rows.size)}\"/></p:xfrm>")
                .append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/table\"><a:tbl><a:tblPr firstRow=\"1\"/><a:tblGrid>")
            widths.forEach { xml.append("<a:gridCol w=\"${emu(it)}\"/>") }
            xml.append("</a:tblGrid>")
            rows.forEachIndexed { r, row ->
                xml.append("<a:tr h=\"${emu(rowHeight)}\">")
                for (c in 0 until cols) {
                    val fill = if (r == 0) style.primary else if (r % 2 == 0) style.tint else "FFFFFF"
                    xml.append("<a:tc><a:txBody><a:bodyPr/><a:lstStyle/>${para(row.getOrNull(c).orEmpty(), size, if (r == 0) "FFFFFF" else INK, r == 0)}</a:txBody>")
                        .append("<a:tcPr anchor=\"ctr\">${edge("lnL", style.line)}${edge("lnR", style.line)}${edge("lnT", style.line)}${edge("lnB", style.line)}<a:solidFill><a:srgbClr val=\"$fill\"/></a:solidFill></a:tcPr></a:tc>")
                }
                xml.append("</a:tr>")
            }
            xml.append("</a:tbl></a:graphicData></a:graphic></p:graphicFrame>")
        }
    }

    /** Each animated shape fades in and rises a little, one after another, without a click. */
    private fun timing(ids: List<Int>): String {
        if (ids.isEmpty()) return ""
        var node = 3
        val steps = ids.mapIndexed { i, id ->
            val outer = node++
            fun target() = "<p:tgtEl><p:spTgt spid=\"$id\"/></p:tgtEl>"
            val set = node++; val fade = node++; val move = node++
            "<p:par><p:cTn id=\"$outer\" presetID=\"42\" presetClass=\"entr\" presetSubtype=\"0\" fill=\"hold\" nodeType=\"${if (i == 0) "afterEffect" else "withEffect"}\">" +
                "<p:stCondLst><p:cond delay=\"${i * 180}\"/></p:stCondLst><p:childTnLst>" +
                "<p:set><p:cBhvr><p:cTn id=\"$set\" dur=\"1\" fill=\"hold\"><p:stCondLst><p:cond delay=\"0\"/></p:stCondLst></p:cTn>${target()}<p:attrNameLst><p:attrName>style.visibility</p:attrName></p:attrNameLst></p:cBhvr><p:to><p:strVal val=\"visible\"/></p:to></p:set>" +
                "<p:animEffect transition=\"in\" filter=\"fade\"><p:cBhvr><p:cTn id=\"$fade\" dur=\"600\"/>${target()}</p:cBhvr></p:animEffect>" +
                "<p:anim calcmode=\"lin\" valueType=\"num\"><p:cBhvr><p:cTn id=\"$move\" dur=\"600\" decel=\"100000\" fill=\"hold\"/>${target()}<p:attrNameLst><p:attrName>ppt_y</p:attrName></p:attrNameLst></p:cBhvr>" +
                "<p:tavLst><p:tav tm=\"0\"><p:val><p:strVal val=\"#ppt_y+.08\"/></p:val></p:tav><p:tav tm=\"100000\"><p:val><p:strVal val=\"#ppt_y\"/></p:val></p:tav></p:tavLst></p:anim>" +
                "</p:childTnLst></p:cTn></p:par>"
        }.joinToString("")
        val wrapA = node++; val wrapB = node
        return "<p:timing><p:tnLst><p:par><p:cTn id=\"1\" dur=\"indefinite\" restart=\"never\" nodeType=\"tmRoot\"><p:childTnLst>" +
            "<p:seq concurrent=\"1\" nextAc=\"seek\"><p:cTn id=\"2\" dur=\"indefinite\" nodeType=\"mainSeq\"><p:childTnLst>" +
            "<p:par><p:cTn id=\"$wrapA\" fill=\"hold\"><p:stCondLst><p:cond delay=\"indefinite\"/><p:cond evt=\"onBegin\" delay=\"0\"><p:tn val=\"2\"/></p:cond></p:stCondLst><p:childTnLst>" +
            "<p:par><p:cTn id=\"$wrapB\" fill=\"hold\"><p:stCondLst><p:cond delay=\"0\"/></p:stCondLst><p:childTnLst>$steps</p:childTnLst></p:cTn></p:par>" +
            "</p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn>" +
            "<p:prevCondLst><p:cond evt=\"onPrev\" delay=\"0\"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:prevCondLst><p:nextCondLst><p:cond evt=\"onNext\" delay=\"0\"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:nextCondLst></p:seq>" +
            "</p:childTnLst></p:cTn></p:par></p:tnLst></p:timing>"
    }

    // ---------- Slide layouts ----------

    private class Context(val deck: Deck, val images: Map<String, DocImage>) {
        val st = deck.style
        val serif = st.serifHeadings
        fun found(slide: Slide) = slide.pictures.mapNotNull { p -> images[p.source]?.let { p to it } }
    }

    private fun darkCover(st: PdfStyle) = st.cover != CoverLayout.EDITORIAL && st.cover != CoverLayout.FRAME && st.cover != CoverLayout.SIDEBAR && st.cover != CoverLayout.GEOMETRIC

    private fun cover(c: Context, s: Shapes, slide: Slide) {
        val st = c.st
        val image = c.found(slide).firstOrNull()?.second
        val dark = darkCover(st)
        val titleColor = if (dark) "FFFFFF" else st.primary
        val subColor = if (dark) "EDEBE6" else INK
        var x = 60.0
        var w = if (image != null) 500.0 else 660.0
        var align = "l"
        var top = 110.0
        when (st.cover) {
            CoverLayout.FRAME -> {
                s.box(20.0, 20.0, W - 40.0, H - 40.0, null, outline = st.primary)
                s.box(28.0, 28.0, W - 56.0, H - 56.0, null, outline = st.accent)
                for (cx in listOf(20.0, W - 20.0)) for (cy in listOf(20.0, H - 20.0)) s.box(cx - 9.0, cy - 9.0, 18.0, 18.0, st.accent, shape = "diamond")
                if (image != null) { s.picture(image, 570.0, 60.0, 330.0, 420.0); w = 460.0 }
                else { align = "ctr"; x = 100.0; w = 760.0; s.box(462.0, 56.0, 36.0, 36.0, st.accent, shape = "ellipse", animate = true) }
            }
            CoverLayout.DARK -> {
                s.box(24.0, 24.0, W - 48.0, H - 48.0, null, outline = st.accent)
                if (image != null) { s.picture(image, 580.0, 48.0, 332.0, 444.0); w = 480.0 }
                else { align = "ctr"; x = 100.0; w = 760.0; s.box(456.0, 52.0, 48.0, 48.0, st.accent, shape = "ellipse", animate = true) }
            }
            CoverLayout.PHOTO -> {
                if (image != null) { s.picture(image, 0.0, 0.0, W, H, false); s.box(0.0, 0.0, 600.0, H, st.primary, alpha = 88); w = 500.0 }
                else s.box(660.0, -90.0, 420.0, 420.0, st.accent, shape = "ellipse", alpha = 55, animate = true)
                s.box(0.0, H - 10.0, W, 10.0, st.accent)
            }
            CoverLayout.BAND, CoverLayout.SPLIT -> {
                if (image != null) s.picture(image, 600.0, 0.0, 360.0, H)
                else {
                    s.box(650.0, -95.0, 400.0, 400.0, st.accent, shape = "ellipse", alpha = 75, animate = true)
                    s.box(590.0, 280.0, 250.0, 250.0, st.secondary, shape = "ellipse", alpha = 70, animate = true)
                }
                s.box(0.0, H - 12.0, 380.0, 12.0, st.accent)
            }
            CoverLayout.SIDEBAR -> {
                s.box(0.0, 0.0, 26.0, H, st.primary)
                s.box(26.0, 0.0, 7.0, H, st.accent)
                x = 76.0
                if (image != null) s.picture(image, 600.0, 0.0, 360.0, H)
                else { s.box(700.0, 130.0, 280.0, 280.0, st.tint, shape = "ellipse", animate = true); s.box(660.0, 320.0, 120.0, 120.0, st.accent, shape = "ellipse", alpha = 50, animate = true) }
            }
            CoverLayout.EDITORIAL -> {
                s.box(60.0, 40.0, W - 120.0, 10.0, st.primary)
                s.box(60.0, H - 50.0, W - 120.0, 2.0, st.primary)
                if (image != null) s.picture(image, 590.0, 76.0, 310.0, 388.0)
                else s.box(790.0, 90.0, 100.0, 100.0, st.accent, shape = "ellipse", animate = true)
            }
            CoverLayout.GEOMETRIC -> {
                s.box(0.0, 0.0, 190.0, 150.0, st.primary, shape = "rtTriangle", alpha = 18)
                if (image != null) s.picture(image, 590.0, 0.0, 370.0, H)
                else {
                    w = 540.0
                    s.box(700.0, 40.0, 220.0, 220.0, st.primary, shape = "diamond", animate = true)
                    s.box(600.0, 200.0, 180.0, 180.0, st.accent, shape = "diamond", alpha = 80, animate = true)
                    s.box(760.0, 300.0, 140.0, 140.0, st.secondary, shape = "ellipse", alpha = 60, animate = true)
                }
                s.box(0.0, H - 12.0, W, 12.0, st.primary)
            }
        }
        val size = fit(listOf(slide.title), w, 210.0, 50.0, 24.0)
        s.box(x, top, w, 210.0, null, para(slide.title, size, titleColor, true, align, serif = c.serif), "b", animate = true)
        top += 224.0
        s.box(if (align == "ctr") 430.0 else x + 7.0, top, 100.0, 5.0, st.accent, animate = true)
        val sub = slide.points + slide.quotes
        if (sub.isNotEmpty()) {
            val subSize = fit(sub, w, 130.0, 21.0, 12.0, 6.0)
            s.box(x, top + 20.0, w, 130.0, null, sub.joinToString("") { para(it, subSize, subColor, align = align, gap = 6.0) }, animate = true)
        }
    }

    /** Title, accent mark and page number shared by all content slides. Returns the top of the free area. */
    private fun chrome(c: Context, s: Shapes, title: String, index: Int, width: Double = 860.0, left: Double = 50.0): Double {
        val st = c.st
        val size = fit(listOf(title), width, 62.0, 32.0, 18.0)
        when (st.headings) {
            HeadingStyle.RULE -> {
                s.box(0.0, 0.0, W, 7.0, st.primary)
                s.box(left - 7.0, 30.0, width, 62.0, null, para(title, size, st.primary, true, serif = c.serif), "b", animate = true)
                s.box(left, 98.0, 70.0, 4.0, st.accent)
            }
            HeadingStyle.BAR -> {
                s.box(left - 18.0, 40.0, 7.0, 54.0, st.accent)
                s.box(left - 4.0, 34.0, width, 62.0, null, para(title, size, st.primary, true, serif = c.serif), "ctr", animate = true)
            }
            HeadingStyle.BLOCK -> {
                s.box(0.0, 0.0, W, 104.0, st.primary)
                s.box(0.0, 104.0, W, 5.0, st.accent)
                s.box(left - 7.0, 22.0, width, 62.0, null, para(title, size, "FFFFFF", true, serif = c.serif), "ctr", animate = true)
            }
            HeadingStyle.CENTRED -> {
                val centre = left - 7.0 + width / 2
                s.box(left - 7.0, 24.0, width, 62.0, null, para(title, size, st.primary, true, "ctr", serif = c.serif), "b", animate = true)
                s.box(centre - 50.0, 98.0, 40.0, 2.0, st.accent)
                s.box(centre - 5.0, 94.0, 10.0, 10.0, st.accent, shape = "diamond")
                s.box(centre + 10.0, 98.0, 40.0, 2.0, st.accent)
            }
        }
        s.box(850.0, 508.0, 80.0, 24.0, null, para("${index + 1} / ${c.deck.slides.size}", 10.0, MUTED, align = "r"))
        return 124.0
    }

    private fun takeaway(c: Context, s: Shapes, text: String, x: Double, y: Double, w: Double) {
        s.box(x, y, w, 56.0, c.st.tint, animate = true)
        s.box(x, y, 5.0, 56.0, c.st.accent)
        s.box(x + 14.0, y + 2.0, w - 22.0, 52.0, null, para(text, fit(listOf(text), w - 22.0, 52.0, 16.0), INK), "ctr", animate = true)
    }

    private fun bulletList(c: Context, s: Shapes, items: List<String>, x: Double, y: Double, w: Double, h: Double) {
        val size = fit(items, w - 20.0, h, 22.0, 10.0, 12.0)
        s.box(x, y, w, h, null, items.joinToString("") { para(it, size, INK, bullet = c.st.accent, gap = 12.0) }.ifEmpty { "<a:p/>" }, animate = true)
    }

    private fun stats(c: Context, s: Shapes, items: List<Pair<String, String>>, top: Double, h: Double) {
        val gap = 18.0
        val w = (860.0 - gap * (items.size - 1)) / items.size
        val y = top + (h - 250.0).coerceAtLeast(0.0) / 2
        items.forEachIndexed { i, (value, label) ->
            val x = 50.0 + i * (w + gap)
            s.box(x, y, w, minOf(h, 250.0), c.st.tint, shadow = true, animate = true)
            s.box(x, y, w, 6.0, if (i % 2 == 0) c.st.primary else c.st.accent)
            s.box(x, y + 38.0, w, 90.0, null, para(value, fit(listOf(value), w, 90.0, 54.0, 20.0), c.st.primary, true, "ctr", serif = c.serif), "ctr", animate = true)
            s.box(x + w / 2 - 20.0, y + 138.0, 40.0, 3.0, c.st.accent)
            s.box(x + 6.0, y + 152.0, w - 12.0, 84.0, null, para(label, fit(listOf(label), w - 12.0, 84.0, 17.0), INK, align = "ctr"), animate = true)
        }
    }

    private fun cards(c: Context, s: Shapes, items: List<String>, top: Double, h: Double) {
        val gap = 18.0
        val w = (860.0 - gap * (items.size - 1)) / items.size
        val tall = minOf(h, 230.0)
        val y = top + (h - tall) / 2
        val size = items.minOf { fit(listOf(it), w - 20.0, tall - 120.0, 19.0, 10.0) }
        items.forEachIndexed { i, item ->
            val x = 50.0 + i * (w + gap)
            s.box(x, y, w, tall, c.st.paper, shadow = true, animate = true, outline = c.st.line)
            s.box(x + w / 2 - 26.0, y + 24.0, 52.0, 52.0, if (i % 2 == 0) c.st.primary else c.st.accent,
                para((i + 1).toString(), 20.0, "FFFFFF", true, "ctr"), "ctr", "ellipse", animate = true)
            s.box(x + 8.0, y + 94.0, w - 16.0, tall - 106.0, null, para(item, size, INK, align = "ctr"), "t", animate = true)
        }
    }

    private fun steps(c: Context, s: Shapes, items: List<String>, top: Double, h: Double) {
        val row = minOf(h / items.size, 72.0)
        val size = items.minOf { fit(listOf(it), 760.0, row - 10.0, 20.0) }
        items.forEachIndexed { i, item ->
            val y = top + i * row + (h - row * items.size) / 2
            s.box(50.0, y + 5.0, 66.0, row - 10.0, if (i % 2 == 0) c.st.primary else c.st.secondary,
                para((i + 1).toString().padStart(2, '0'), 20.0, "FFFFFF", true, "ctr", serif = c.serif), "ctr", animate = true)
            s.box(124.0, y + 5.0, 786.0, row - 10.0, c.st.tint, para(item, size, INK), "ctr", animate = true, inset = 16.0)
        }
    }

    private fun timeline(c: Context, s: Shapes, items: List<Pair<String, String>>, top: Double, h: Double) {
        val w = 860.0 / items.size
        val tall = minOf(130.0, h - 120.0)
        val axis = top + 80.0 + (h - 114.0 - tall).coerceAtLeast(0.0) / 2
        s.box(50.0, axis - 2.0, 860.0, 4.0, c.st.line)
        val size = items.minOf { fit(listOf(it.second), w - 16.0, tall, 18.0, 9.0) }
        items.forEachIndexed { i, (whenText, what) ->
            val x = 50.0 + i * w
            val mid = x + w / 2
            s.box(x + 2.0, axis - 74.0, w - 4.0, 52.0, null, para(whenText, fit(listOf(whenText), w - 4.0, 52.0, 24.0), c.st.primary, true, "ctr", serif = c.serif), "b", animate = true)
            s.box(mid - 12.0, axis - 12.0, 24.0, 24.0, c.st.accent, shape = "ellipse", animate = true, outline = "FFFFFF")
            s.box(mid - 1.0, axis + 12.0, 2.0, 22.0, c.st.accent)
            s.box(x + 6.0, axis + 34.0, w - 12.0, tall, c.st.tint, para(what, size, INK, align = "ctr"), "ctr", animate = true)
        }
    }

    private fun compare(c: Context, s: Shapes, points: List<String>, top: Double, h: Double) {
        val groups = ArrayList<Pair<String, MutableList<String>>>()
        for (p in points) {
            if (p.startsWith("## ")) groups += p.removePrefix("## ") to mutableListOf()
            else { if (groups.isEmpty()) groups += "" to mutableListOf(); groups.last().second += p }
        }
        // Without headings, or with more than three, the points are simply shared between two columns.
        val columns: List<Pair<String, List<String>>> = if (groups.size in 2..3) groups else {
            val all = groups.flatMap { listOf(it.first) + it.second }.filter { it.isNotEmpty() }
            listOf("" to all.take((all.size + 1) / 2), "" to all.drop((all.size + 1) / 2))
        }
        val w = (860.0 - 18.0 * (columns.size - 1)) / columns.size
        val size = columns.minOf { fit(it.second, w - 40.0, h - 70.0, 20.0, 10.0, 12.0) }
        val perLine = ((w - 56.0) / (size * 0.52)).coerceAtLeast(1.0)
        val needed = columns.maxOf { (_, list) -> list.sumOf { Math.ceil(it.length.coerceAtLeast(1) / perLine) * size * 1.22 + 12.0 } }
        val tall = (needed + 100.0).coerceIn(minOf(220.0, h), h)
        val y = top + (h - tall) / 2
        columns.forEachIndexed { i, (name, items) ->
            val x = 50.0 + i * (w + 18.0)
            val color = if (i % 2 == 0) c.st.primary else c.st.secondary
            s.box(x, y, w, tall, c.st.paper, outline = c.st.line, shadow = true, animate = true)
            s.box(x, y, w, 48.0, color, para(name.ifEmpty { "Part ${i + 1}" }, fit(listOf(name), w, 48.0, 20.0), "FFFFFF", true, "ctr", serif = c.serif), "ctr", animate = true)
            s.box(x + 6.0, y + 62.0, w - 12.0, tall - 70.0, null, items.joinToString("") { para(it, size, INK, bullet = color, gap = 12.0) }.ifEmpty { "<a:p/>" }, animate = true)
        }
    }

    private fun chart(c: Context, s: Shapes, series: List<Pair<String, String>>, name: String, top: Double, h: Double) {
        val values = series.map { (_, v) -> Regex("-?\\d+(\\.\\d+)?").find(v.replace(",", ""))?.value?.toDouble() ?: 0.0 }
        val most = values.maxOf { Math.abs(it) }.takeIf { it > 0 } ?: 1.0
        var y = top
        if (name.isNotBlank()) { s.box(50.0, y, 860.0, 28.0, null, para(name, 16.0, MUTED, true), animate = true); y += 32.0 }
        val plot = top + h - y - 56.0
        val w = 860.0 / series.size
        val base = y + 30.0 + plot
        series.forEachIndexed { i, (label, shown) ->
            val bar = maxOf(4.0, Math.abs(values[i]) / most * plot)
            val bw = minOf(w * 0.58, 90.0)
            val x = 50.0 + i * w + (w - bw) / 2
            s.box(x, base - bar, bw, bar, if (values[i] == most) c.st.accent else c.st.primary, animate = true)
            s.box(50.0 + i * w, base - bar - 28.0, w, 26.0, null, para(shown, fit(listOf(shown), w, 26.0, 15.0, 8.0), INK, true, "ctr"), "b", animate = true)
            s.box(50.0 + i * w, base + 4.0, w, 40.0, null, para(label, fit(listOf(label), w, 40.0, 13.0, 8.0), MUTED, align = "ctr"))
        }
        s.box(50.0, base, 860.0, 2.0, c.st.line)
    }

    private fun quote(c: Context, s: Shapes, text: String, by: String, top: Double) {
        s.box(90.0, top, 100.0, 90.0, null, para("“", 96.0, c.st.accent, true, serif = true))
        s.box(150.0, top + 50.0, 660.0, 210.0, null, para(text, fit(listOf(text), 660.0, 210.0, 34.0, 14.0), c.st.primary, align = "ctr", serif = c.serif, italic = true), "ctr", animate = true)
        s.box(440.0, top + 276.0, 80.0, 4.0, c.st.accent, animate = true)
        if (by.isNotBlank()) s.box(150.0, top + 290.0, 660.0, 40.0, null, para(by, 16.0, MUTED, align = "ctr"), animate = true)
    }

    private fun gallery(c: Context, s: Shapes, found: List<Pair<Block.Image, DocImage>>, top: Double, h: Double) {
        val shown = found.take(4)
        val w = (860.0 - 16.0 * (shown.size - 1)) / shown.size
        val picture = minOf(h - 62.0, if (shown.size == 2) 300.0 else 260.0)
        val y = top + (h - picture - 62.0) / 2
        shown.forEachIndexed { i, (block, image) ->
            val x = 50.0 + i * (w + 16.0)
            s.box(x, y, w, picture + 62.0, "FFFFFF", outline = c.st.line, shadow = true, animate = true)
            s.picture(image, x + 6.0, y + 6.0, w - 12.0, picture - 6.0)
            val caption = block.caption.replace("|", " – ")
            if (caption.isNotBlank()) s.box(x + 2.0, y + picture + 4.0, w - 4.0, 54.0, null, para(caption, fit(listOf(caption), w - 4.0, 54.0, 14.0, 8.0), INK, align = "ctr"), "ctr", animate = true)
        }
    }

    private fun pairs(points: List<String>): List<Pair<String, String>>? =
        points.takeIf { list -> list.isNotEmpty() && list.all { '|' in it } }?.map { RichText.plain(it.substringBefore('|').trim()) to it.substringAfter('|').trim() }

    private fun content(c: Context, s: Shapes, slide: Slide, index: Int) {
        val st = c.st
        val found = c.found(slide)
        val points = slide.points
        val takeText = slide.quotes.joinToString(" ")

        if ("FULL" in slide.tags && found.isNotEmpty()) {
            s.picture(found[0].second, 0.0, 0.0, W, H, false)
            s.box(0.0, 370.0, W, 170.0, st.primary, alpha = 86)
            s.box(50.0, 384.0, 860.0, 60.0, null, para(slide.title, fit(listOf(slide.title), 860.0, 60.0, 32.0, 18.0), "FFFFFF", true, serif = c.serif), "b", animate = true)
            val text = points + slide.quotes
            val size = fit(text, 860.0, 66.0, 17.0, 10.0)
            if (text.isNotEmpty()) s.box(50.0, 448.0, 860.0, 66.0, null, text.joinToString("") { para(it, size, "F1EFEA") }, animate = true)
            return
        }
        // A picture beside the words, on alternating sides.
        val beside = found.size == 1 && slide.rows.isEmpty() && "CHART" !in slide.tags && "TIMELINE" !in slide.tags && "COMPARE" !in slide.tags
        if (beside) {
            val right = index % 2 == 1
            val left = if (right) 50.0 else 420.0
            s.picture(found[0].second, if (right) 584.0 else 0.0, 0.0, 376.0, H)
            s.box(if (right) 578.0 else 376.0, 0.0, 6.0, H, st.accent)
            val top = chrome(c, s, slide.title, index, 490.0, left)
            val bottom = if (takeText.isNotEmpty()) 420.0 else 488.0
            val caption = found[0].first.caption
            bulletList(c, s, points.map { it.removePrefix("## ").replace("|", " – ") }.ifEmpty { listOfNotNull(caption.takeIf { it.isNotBlank() }) }, left - 7.0, top + 8.0, 500.0, bottom - top - 8.0)
            if (takeText.isNotEmpty()) takeaway(c, s, takeText, left, 432.0, 486.0)
            return
        }

        if ("QUOTE" in slide.tags || (slide.quotes.isNotEmpty() && points.size <= 1 && slide.rows.isEmpty() && found.isEmpty())) {
            val top = chrome(c, s, slide.title, index)
            val words = slide.quotes.ifEmpty { points.take(1) }.joinToString(" ")
            val by = if (slide.quotes.isEmpty()) points.drop(1).joinToString(" ") else points.joinToString(" ")
            quote(c, s, words.trim('"', '“', '”'), by.removePrefix("— ").removePrefix("- "), top + 6.0)
            return
        }

        val top = chrome(c, s, slide.title, index)
        val bottom = if (takeText.isNotEmpty()) 424.0 else 496.0
        val h = bottom - top
        if (takeText.isNotEmpty()) takeaway(c, s, takeText, 50.0, 438.0, 860.0)

        val both = pairs(points)
        val short = both != null && both.all { it.first.length <= 12 }
        val dated = short && both!!.size in 3..6 && both.all { Regex("(?i).*\\b(1[5-9]\\d\\d|20\\d\\d|Q[1-4]|day|week|month|phase|step)\\b.*").matches(it.first) }
        val series = if ("CHART" in slide.tags) points.mapNotNull { p ->
            val cut = p.lastIndexOfAny(charArrayOf(':', '|'))
            if (cut <= 0 || p.substring(cut + 1).none { it.isDigit() }) null else RichText.plain(p.substring(0, cut).trim()) to p.substring(cut + 1).trim()
        } else emptyList()
        val plain = points.map { it.removePrefix("## ").replace("|", " – ") }

        when {
            slide.rows.size >= 2 -> {
                var space = h
                var y = top
                if (plain.isNotEmpty()) { bulletList(c, s, plain, 43.0, y, 874.0, 60.0); y += 66.0; space -= 66.0 }
                s.table(slide.rows.take(12), 50.0, y + 4.0, 860.0, space - 8.0, st)
            }
            series.size in 2..10 -> chart(c, s, series, slide.tags["CHART"].orEmpty(), top, h)
            "COMPARE" in slide.tags || points.count { it.startsWith("## ") } in 2..3 -> compare(c, s, points, top, h)
            ("TIMELINE" in slide.tags && both != null && both.size in 2..6) || dated -> timeline(c, s, both!!, top, h)
            found.size >= 2 -> {
                var y = top
                if (plain.isNotEmpty()) { bulletList(c, s, plain.take(2), 43.0, y, 874.0, 56.0); y += 58.0 }
                gallery(c, s, found, y, bottom - y)
            }
            short && both!!.size in 2..4 -> stats(c, s, both, top, h)
            "STEPS" in slide.tags && plain.size in 2..6 -> steps(c, s, plain, top, h)
            plain.size in 2..4 && plain.all { it.length <= 90 } -> cards(c, s, plain, top, h)
            plain.size in 3..5 && plain.all { it.length <= 130 } -> steps(c, s, plain, top, h)
            plain.size > 6 -> {
                val half = (plain.size + 1) / 2
                bulletList(c, s, plain.take(half), 43.0, top, 430.0, h)
                bulletList(c, s, plain.drop(half), 487.0, top, 430.0, h)
            }
            else -> bulletList(c, s, plain, 43.0, top + 6.0, 874.0, h - 6.0)
        }
    }

    private fun agenda(c: Context, s: Shapes, slide: Slide, index: Int) {
        val st = c.st
        val listed = slide.points.map { RichText.plain(it) }.ifEmpty {
            c.deck.slides.drop(index + 1).map { it.title }.filterNot { closingTitle.containsMatchIn(it) }
        }.take(10)
        val top = chrome(c, s, slide.title, index)
        val columns = if (listed.size > 5) 2 else 1
        val perColumn = (listed.size + columns - 1) / columns
        val w = if (columns == 2) 422.0 else 860.0
        val row = minOf(66.0, (496.0 - top) / perColumn.coerceAtLeast(1))
        listed.forEachIndexed { i, item ->
            val x = 50.0 + (i / perColumn) * (w + 16.0)
            val y = top + 8.0 + (i % perColumn) * row
            s.box(x, y, 52.0, row - 8.0, null, para((i + 1).toString().padStart(2, '0'), 24.0, st.accent, true, serif = c.serif), "ctr", animate = true)
            s.box(x + 58.0, y, w - 58.0, row - 8.0, null, para(item, fit(listOf(item), w - 58.0, row - 8.0, 20.0), INK), "ctr", animate = true)
            s.box(x, y + row - 5.0, w, 1.0, st.line)
        }
    }

    private fun section(c: Context, s: Shapes, slide: Slide, number: Int) {
        val st = c.st
        val image = c.found(slide).firstOrNull()?.second
        if (image != null) { s.picture(image, 0.0, 0.0, W, H, false); s.box(0.0, 0.0, W, H, st.primary, alpha = 82) }
        else s.box(690.0, 150.0, 400.0, 400.0, st.accent, shape = "ellipse", alpha = 28, animate = true)
        s.box(70.0, 120.0, 300.0, 100.0, null, para(number.toString().padStart(2, '0'), 72.0, st.accent, true, serif = c.serif), "b", animate = true)
        s.box(70.0, 232.0, 760.0, 110.0, null, para(slide.title, fit(listOf(slide.title), 760.0, 110.0, 44.0, 22.0), "FFFFFF", true, serif = c.serif), animate = true)
        s.box(78.0, 352.0, 90.0, 5.0, st.accent, animate = true)
        val text = slide.points + slide.quotes
        if (text.isNotEmpty()) s.box(70.0, 372.0, 700.0, 100.0, null, text.joinToString("") { para(it, fit(text, 700.0, 100.0, 19.0), "EDEBE6", gap = 4.0) }, animate = true)
    }

    private fun closing(c: Context, s: Shapes, slide: Slide) {
        val st = c.st
        val image = c.found(slide).firstOrNull()?.second
        if (image != null) { s.picture(image, 0.0, 0.0, W, H, false); s.box(0.0, 0.0, W, H, st.primary, alpha = 84) }
        else s.box(360.0, -150.0, 240.0, 240.0, st.accent, shape = "ellipse", alpha = 60, animate = true)
        s.box(30.0, 30.0, W - 60.0, H - 60.0, null, outline = st.accent)
        s.box(90.0, 120.0, 780.0, 130.0, null, para(slide.title, fit(listOf(slide.title), 780.0, 130.0, 48.0, 22.0), "FFFFFF", true, "ctr", serif = c.serif), "b", animate = true)
        s.box(435.0, 268.0, 90.0, 5.0, st.accent, animate = true)
        val text = slide.points.map { it.replace("|", " – ") } + slide.quotes
        if (text.isNotEmpty()) {
            val size = fit(text, 740.0, 190.0, 20.0, 10.0, 8.0)
            s.box(110.0, 292.0, 740.0, 190.0, null, text.joinToString("") { para(it, size, "EDEBE6", align = "ctr", gap = 8.0) }, animate = true)
        }
    }

    private class Rendered(val xml: String, val pictures: List<DocImage>)

    private fun render(c: Context, index: Int): Rendered {
        val st = c.st
        val slide = c.deck.slides[index]
        val s = Shapes()
        val last = index == c.deck.slides.size - 1
        val isCover = index == 0
        val isClosing = !isCover && ("CLOSING" in slide.tags || (last && closingTitle.containsMatchIn(slide.title) && slide.rows.isEmpty()))
        val isSection = !isCover && !isClosing && ("SECTION" in slide.tags || (!last && slide.points.isEmpty() && slide.quotes.isEmpty() && slide.rows.isEmpty() && slide.pictures.isEmpty() && "AGENDA" !in slide.tags))
        when {
            isCover -> cover(c, s, slide)
            isClosing -> closing(c, s, slide)
            isSection -> section(c, s, slide, c.deck.slides.take(index + 1).count { "SECTION" in it.tags }.coerceAtLeast(1))
            "AGENDA" in slide.tags -> agenda(c, s, slide, index)
            else -> content(c, s, slide, index)
        }
        val dark = isClosing || isSection || (isCover && darkCover(st))
        if (c.deck.marked) s.box(36.0, if (isCover && st.cover == CoverLayout.EDITORIAL) 502.0 else if (isCover || isClosing) 484.0 else 512.0, 190.0, 22.0, null, para(JarvisMark.TEXT, 9.0, if (dark || "FULL" in slide.tags) "D9D6CF" else MUTED))
        val background = if (isCover || dark) {
            val from = if (dark) st.primary else st.paper
            val to = if (dark) st.secondary else st.tint
            "<a:gradFill rotWithShape=\"1\"><a:gsLst><a:gs pos=\"0\"><a:srgbClr val=\"$from\"/></a:gs><a:gs pos=\"100000\"><a:srgbClr val=\"$to\"/></a:gs></a:gsLst><a:lin ang=\"2700000\" scaled=\"1\"/></a:gradFill>"
        } else "<a:solidFill><a:srgbClr val=\"FFFFFF\"/></a:solidFill>"
        val transition = when { isCover || dark -> "<p:fade/>"; index % 3 == 0 -> "<p:wipe dir=\"l\"/>"; index % 3 == 1 -> "<p:push dir=\"l\"/>"; else -> "<p:cover dir=\"l\"/>" }
        val xml = OfficeDesigner.XML + "<p:sld $P><p:cSld><p:bg><p:bgPr>$background<a:effectLst/></p:bgPr></p:bg><p:spTree>$TREE${s.xml}</p:spTree></p:cSld>" +
            "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr><p:transition spd=\"med\" advTm=\"5000\">$transition</p:transition>${timing(s.animated)}</p:sld>"
        return Rendered(xml, s.pictures)
    }

    private fun theme(t: PdfStyle): String {
        fun c(tag: String, v: String) = "<a:$tag><a:srgbClr val=\"$v\"/></a:$tag>"
        val colors = c("dk1", "000000") + c("lt1", "FFFFFF") + c("dk2", t.primary) + c("lt2", t.tint) + c("accent1", t.primary) + c("accent2", t.accent) +
            c("accent3", "12A594") + c("accent4", "F2A93B") + c("accent5", "E5484D") + c("accent6", "8E4EC6") + c("hlink", t.accent) + c("folHlink", "8E4EC6")
        fun font(face: String) = "<a:latin typeface=\"$face\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/>"
        val fill = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
        return OfficeDesigner.XML + "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Jarvis\"><a:themeElements><a:clrScheme name=\"Jarvis\">$colors</a:clrScheme>" +
            "<a:fontScheme name=\"Jarvis\"><a:majorFont>${font(if (t.serifHeadings) "Georgia" else "Calibri")}</a:majorFont><a:minorFont>${font("Calibri")}</a:minorFont></a:fontScheme><a:fmtScheme name=\"Jarvis\">" +
            "<a:fillStyleLst>${fill.repeat(3)}</a:fillStyleLst><a:lnStyleLst>${"<a:ln w=\"9525\">$fill</a:ln>".repeat(3)}</a:lnStyleLst>" +
            "<a:effectStyleLst>${"<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3)}</a:effectStyleLst><a:bgFillStyleLst>${fill.repeat(3)}</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>"
    }

    fun pptx(content: String, images: Map<String, DocImage> = emptyMap()): OfficeParts {
        val deck = deck(content)
        val context = Context(deck, images)
        val pages = deck.slides
        val parts = ArrayList<Pair<String, String>>()
        val media = LinkedHashMap<String, ByteArray>()
        val stored = HashMap<DocImage, String>()
        val overrides = arrayListOf(
            "ppt/presentation.xml" to "presentationml.presentation.main", "ppt/slideMasters/slideMaster1.xml" to "presentationml.slideMaster",
            "ppt/slideLayouts/slideLayout1.xml" to "presentationml.slideLayout", "ppt/theme/theme1.xml" to "theme"
        )
        val ids = StringBuilder()
        pages.forEachIndexed { i, p ->
            val drawn = render(context, i)
            val rels = arrayListOf("slideLayout" to "../slideLayouts/slideLayout1.xml")
            for (image in drawn.pictures) {
                val file = stored.getOrPut(image) { "image${stored.size + 1}.jpg".also { media["ppt/media/$it"] = image.jpeg } }
                rels += "image" to "../media/$file"
            }
            parts += "ppt/slides/slide${i + 1}.xml" to drawn.xml
            if (p.notes.isNotEmpty()) {
                val notes = Shapes()
                notes.box(36.0, 36.0, 468.0, 648.0, null, p.notes.lines().joinToString("") { para(it, 12.0, "212633") })
                parts += "ppt/notesSlides/notesSlide${i + 1}.xml" to OfficeDesigner.XML + "<p:notes $P><p:cSld><p:spTree>$TREE${notes.xml}</p:spTree></p:cSld></p:notes>"
                overrides += "ppt/notesSlides/notesSlide${i + 1}.xml" to "presentationml.notesSlide"
                rels += "notesSlide" to "../notesSlides/notesSlide${i + 1}.xml"
            }
            parts += "ppt/slides/_rels/slide${i + 1}.xml.rels" to OfficeDesigner.rels(*rels.toTypedArray())
            overrides += "ppt/slides/slide${i + 1}.xml" to "presentationml.slide"
            ids.append("<p:sldId id=\"${256 + i}\" r:id=\"rId${i + 2}\"/>")
        }
        val presentationRels = listOf("slideMaster" to "slideMasters/slideMaster1.xml") + pages.indices.map { "slide" to "slides/slide${it + 1}.xml" }
        val clrMap = "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>"
        val x = OfficeDesigner.XML
        val all = listOf(
            "[Content_Types].xml" to OfficeDesigner.types(overrides, if (media.isEmpty()) emptyList() else listOf("jpg" to "image/jpeg")),
            "_rels/.rels" to OfficeDesigner.rels("officeDocument" to "ppt/presentation.xml"),
            "ppt/presentation.xml" to x + "<p:presentation $P><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst><p:sldIdLst>$ids</p:sldIdLst><p:sldSz cx=\"12192000\" cy=\"6858000\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>",
            "ppt/_rels/presentation.xml.rels" to OfficeDesigner.rels(*presentationRels.toTypedArray()),
            "ppt/slideMasters/slideMaster1.xml" to x + "<p:sldMaster $P><p:cSld><p:spTree>$TREE</p:spTree></p:cSld>$clrMap<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst></p:sldMaster>",
            "ppt/slideMasters/_rels/slideMaster1.xml.rels" to OfficeDesigner.rels("slideLayout" to "../slideLayouts/slideLayout1.xml", "theme" to "../theme/theme1.xml"),
            "ppt/slideLayouts/slideLayout1.xml" to x + "<p:sldLayout $P type=\"blank\"><p:cSld name=\"Blank\"><p:spTree>$TREE</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>",
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to OfficeDesigner.rels("slideMaster" to "../slideMasters/slideMaster1.xml"),
            "ppt/theme/theme1.xml" to theme(deck.style)
        ) + parts
        return OfficeParts(all, media)
    }
}
