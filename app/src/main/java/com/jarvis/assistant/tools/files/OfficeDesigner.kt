package com.jarvis.assistant.tools.files

/** Designed Word, Excel and PowerPoint parts (path to XML). */
internal object OfficeDesigner {
    private const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
    private const val PKG = "http://schemas.openxmlformats.org/package/2006"
    private const val DOC_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private const val S = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val P = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"$DOC_REL\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
    private const val TYPE = "application/vnd.openxmlformats-officedocument"

    private fun esc(s: String) = XmlScan.escape(s)

    private fun types(overrides: List<Pair<String, String>>) = XML + "<Types xmlns=\"$PKG/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        overrides.joinToString("") { "<Override PartName=\"/${it.first}\" ContentType=\"$TYPE.${it.second}+xml\"/>" } + "</Types>"

    /** Relationships as (type, target); ids are rId1, rId2… in order. */
    private fun rels(vararg r: Pair<String, String>) = XML + "<Relationships xmlns=\"$PKG/relationships\">" +
        r.mapIndexed { i, x -> "<Relationship Id=\"rId${i + 1}\" Type=\"$DOC_REL/${x.first}\" Target=\"${x.second}\"/>" }.joinToString("") + "</Relationships>"

    // ---------- Word ----------
    private fun run(text: String, props: String = "") = "<w:r>" + (if (props.isEmpty()) "" else "<w:rPr>$props</w:rPr>") + "<w:t xml:space=\"preserve\">${esc(text)}</w:t></w:r>"
    private fun para(text: String, style: String? = null, extra: String = "", runProps: String = ""): String {
        val pPr = (style?.let { "<w:pStyle w:val=\"$it\"/>" } ?: "") + extra
        return "<w:p>" + (if (pPr.isEmpty()) "" else "<w:pPr>$pPr</w:pPr>") + run(text, runProps) + "</w:p>"
    }

    private fun style(id: String, name: String, size: Int, color: String, bold: Boolean, before: Int, after: Int, extra: String = "") =
        "<w:style w:type=\"paragraph\" w:styleId=\"$id\"><w:name w:val=\"$name\"/><w:qFormat/><w:pPr><w:spacing w:before=\"$before\" w:after=\"$after\"/>$extra</w:pPr>" +
            "<w:rPr>" + (if (bold) "<w:b/>" else "") + "<w:color w:val=\"$color\"/><w:sz w:val=\"$size\"/></w:rPr></w:style>"

    fun docx(content: String): List<Pair<String, String>> {
        val body = StringBuilder()
        for (b in RichText.parse(content)) {
            when (b) {
                is Block.Heading -> body.append(para(b.text, "Heading${b.level.coerceAtMost(3)}"))
                is Block.Paragraph -> body.append(para(b.text))
                is Block.Bullet -> body.append(para(b.text, "ListParagraph", "<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"${if (b.marker == null) 1 else 2}\"/></w:numPr>"))
                is Block.Quote -> body.append(para(b.text, "Quote"))
                is Block.Code -> b.lines.forEach { body.append(para(it, "Code")) }
                is Block.Table -> {
                    val cols = b.rows.maxOf { it.size }
                    val edge = listOf("top", "left", "bottom", "right", "insideH", "insideV").joinToString("") { "<w:$it w:val=\"single\" w:sz=\"4\" w:color=\"D9DCEB\"/>" }
                    body.append("<w:tbl><w:tblPr><w:tblW w:w=\"5000\" w:type=\"pct\"/><w:tblBorders>$edge</w:tblBorders></w:tblPr><w:tblGrid>")
                    repeat(cols) { body.append("<w:gridCol w:w=\"${9000 / cols}\"/>") }
                    body.append("</w:tblGrid>")
                    b.rows.forEachIndexed { r, row ->
                        body.append("<w:tr>")
                        for (i in 0 until cols) {
                            val fill = if (r == 0) "12172E" else if (r % 2 == 0) "F1F2FC" else "FFFFFF"
                            body.append("<w:tc><w:tcPr><w:shd w:val=\"clear\" w:fill=\"$fill\"/></w:tcPr>")
                            body.append(para(row.getOrNull(i).orEmpty(), runProps = if (r == 0) "<w:b/><w:color w:val=\"FFFFFF\"/>" else ""))
                            body.append("</w:tc>")
                        }
                        body.append("</w:tr>")
                    }
                    body.append("</w:tbl><w:p/>")
                }
                is Block.Chart -> {
                    body.append(para(b.title, "Heading3"))
                    b.series.forEach { (lbl, v) ->
                        body.append(para("$lbl: $v", "ListParagraph", "<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr>"))
                    }
                }
                Block.Rule -> body.append("<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:color=\"D9DCEB\"/></w:pBdr></w:pPr></w:p>")
            }
        }
        val styles = XML + "<w:styles xmlns:w=\"$W\"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/><w:color w:val=\"212633\"/><w:sz w:val=\"22\"/></w:rPr></w:rPrDefault>" +
            "<w:pPrDefault><w:pPr><w:spacing w:after=\"140\" w:line=\"276\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>" +
            style("Heading1", "heading 1", 40, "12172E", true, 240, 200, "<w:pBdr><w:bottom w:val=\"single\" w:sz=\"18\" w:space=\"6\" w:color=\"454FDB\"/></w:pBdr>") +
            style("Heading2", "heading 2", 30, "12172E", true, 280, 120) +
            style("Heading3", "heading 3", 25, "454FDB", true, 200, 80) +
            style("ListParagraph", "List Paragraph", 22, "212633", false, 0, 60) +
            style("Quote", "Quote", 23, "212633", false, 120, 200, "<w:pBdr><w:left w:val=\"single\" w:sz=\"24\" w:space=\"10\" w:color=\"454FDB\"/></w:pBdr><w:shd w:val=\"clear\" w:fill=\"F1F2FC\"/><w:ind w:left=\"240\"/>") +
            style("Code", "Code", 18, "212633", false, 0, 0, "<w:shd w:val=\"clear\" w:fill=\"F1F2FC\"/>") +
            "</w:styles>"
        fun list(id: Int, format: String, text: String) = "<w:abstractNum w:abstractNumId=\"$id\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"$format\"/><w:lvlText w:val=\"$text\"/>" +
            "<w:pPr><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr><w:rPr><w:color w:val=\"454FDB\"/></w:rPr></w:lvl></w:abstractNum>"
        val numbering = XML + "<w:numbering xmlns:w=\"$W\">" + list(1, "bullet", "•") + list(2, "decimal", "%1.") +
            "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"1\"/></w:num><w:num w:numId=\"2\"><w:abstractNumId w:val=\"2\"/></w:num></w:numbering>"
        val footerXml = XML + "<w:ftr xmlns:w=\"$W\"><w:p><w:pPr><w:jc w:val=\"right\"/></w:pPr><w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A90A6\"/></w:rPr><w:t xml:space=\"preserve\">Page </w:t></w:r><w:fldSimple w:instr=\"PAGE\"/><w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A90A6\"/></w:rPr><w:t xml:space=\"preserve\"> of </w:t></w:r><w:fldSimple w:instr=\"NUMPAGES\"/></w:p></w:ftr>"
        return listOf(
            "[Content_Types].xml" to types(listOf("word/document.xml" to "wordprocessingml.document.main", "word/styles.xml" to "wordprocessingml.styles", "word/numbering.xml" to "wordprocessingml.numbering", "word/footer1.xml" to "wordprocessingml.footer")),
            "_rels/.rels" to rels("officeDocument" to "word/document.xml"),
            "word/_rels/document.xml.rels" to rels("styles" to "styles.xml", "numbering" to "numbering.xml", "footer" to "footer1.xml"),
            "word/styles.xml" to styles,
            "word/numbering.xml" to numbering,
            "word/footer1.xml" to footerXml,
            "word/document.xml" to XML + "<w:document xmlns:w=\"$W\" xmlns:r=\"$DOC_REL\"><w:body>$body<w:sectPr><w:footerReference w:type=\"default\" r:id=\"rId3\"/><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"567\" w:footer=\"567\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>"
        )
    }

    // ---------- Excel ----------
    private fun colName(i: Int): String { var n = i; val s = StringBuilder(); do { s.insert(0, 'A' + n % 26); n = n / 26 - 1 } while (n >= 0); return s.toString() }

    fun xlsx(rows: List<List<String>>): List<Pair<String, String>> {
        val cols = rows.maxOfOrNull { it.size } ?: 0
        val evaluated = SpreadsheetFormulaEvaluator.evaluateAll(rows)
        val sheet = StringBuilder()
        rows.forEachIndexed { r, row ->
            sheet.append("<row r=\"${r + 1}\">")
            row.forEachIndexed { c, v ->
                val ref = colName(c) + (r + 1)
                val trimmed = v.trim()
                val ev = evaluated.getOrNull(r)?.getOrNull(c)
                val style = when {
                    r == 0 -> 1
                    trimmed.startsWith("=") -> 3
                    else -> 2
                }
                if (trimmed.isNotEmpty()) {
                    if (trimmed.startsWith("=") && trimmed.length > 1) {
                        val fExpr = esc(trimmed.removePrefix("="))
                        if (ev?.isNumeric == true && ev.value != null) {
                            sheet.append("<c r=\"$ref\" s=\"$style\"><f>$fExpr</f><v>${esc(ev.textValue)}</v></c>")
                        } else {
                            sheet.append("<c r=\"$ref\" s=\"$style\" t=\"str\"><f>$fExpr</f><v>${esc(ev?.textValue.orEmpty())}</v></c>")
                        }
                    } else if (v.toDoubleOrNull() != null && (!v.startsWith("0") || v == "0" || v.startsWith("0."))) {
                        sheet.append("<c r=\"$ref\" s=\"$style\"><v>$v</v></c>")
                    } else {
                        sheet.append("<c r=\"$ref\" s=\"$style\" t=\"inlineStr\"><is><t xml:space=\"preserve\">${esc(v)}</t></is></c>")
                    }
                }
            }
            sheet.append("</row>")
        }
        val widths = if (cols == 0) "" else "<cols>" + (0 until cols).joinToString("") { i ->
            val w = (rows.maxOf { it.getOrNull(i)?.length ?: 0 } + 4).coerceIn(10, 60)
            "<col min=\"${i + 1}\" max=\"${i + 1}\" width=\"$w\" customWidth=\"1\"/>"
        } + "</cols>"
        val filter = if (rows.size > 1 && cols > 0) "<autoFilter ref=\"A1:${colName(cols - 1)}${rows.size}\"/>" else ""
        val styles = XML + "<styleSheet xmlns=\"$S\"><fonts count=\"3\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><color rgb=\"FF12172E\"/><name val=\"Calibri\"/></font></fonts>" +
            "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill><fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF12172E\"/></patternFill></fill></fills>" +
            "<borders count=\"3\"><border/><border><bottom style=\"thin\"><color rgb=\"FFD9DCEB\"/></bottom></border><border><top style=\"thin\"><color rgb=\"FF454FDB\"/></top><bottom style=\"double\"><color rgb=\"FF12172E\"/></bottom></border></borders>" +
            "<cellStyleXfs count=\"1\"><xf/></cellStyleXfs><cellXfs count=\"4\"><xf/><xf fontId=\"1\" fillId=\"2\" borderId=\"1\" applyFont=\"1\" applyFill=\"1\" applyBorder=\"1\"/><xf borderId=\"1\" applyBorder=\"1\"/><xf fontId=\"2\" borderId=\"2\" applyFont=\"1\" applyBorder=\"1\"/></cellXfs></styleSheet>"
        return listOf(
            "[Content_Types].xml" to types(listOf("xl/workbook.xml" to "spreadsheetml.sheet.main", "xl/worksheets/sheet1.xml" to "spreadsheetml.worksheet", "xl/styles.xml" to "spreadsheetml.styles")),
            "_rels/.rels" to rels("officeDocument" to "xl/workbook.xml"),
            "xl/workbook.xml" to XML + "<workbook xmlns=\"$S\" xmlns:r=\"$DOC_REL\"><sheets><sheet name=\"Sheet1\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>",
            "xl/_rels/workbook.xml.rels" to rels("worksheet" to "worksheets/sheet1.xml", "styles" to "styles.xml"),
            "xl/styles.xml" to styles,
            "xl/worksheets/sheet1.xml" to XML + "<worksheet xmlns=\"$S\"><sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>$widths<sheetData>$sheet</sheetData>$filter</worksheet>"
        )
    }

    // ---------- PowerPoint ----------
    private const val TREE = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>"

    private fun box(id: Int, x: Int, y: Int, cx: Int, cy: Int, fill: String?, paragraphs: String = "<a:p/>", anchor: String = "t") =
        "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"Shape $id\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>" +
            (fill?.let { "<a:solidFill><a:srgbClr val=\"$it\"/></a:solidFill>" } ?: "<a:noFill/>") +
            "<a:ln><a:noFill/></a:ln></p:spPr><p:txBody><a:bodyPr wrap=\"square\" anchor=\"$anchor\"><a:normAutofit/></a:bodyPr><a:lstStyle/>$paragraphs</p:txBody></p:sp>"

    private fun line(text: String, size: Int, color: String, bold: Boolean = false, bullet: Boolean = false) =
        "<a:p>" + (if (bullet) "<a:pPr marL=\"285750\" indent=\"-285750\"><a:spcBef><a:spcPts val=\"900\"/></a:spcBef><a:buClr><a:srgbClr val=\"6C76FF\"/></a:buClr><a:buChar char=\"■\"/></a:pPr>" else "") +
            "<a:r><a:rPr lang=\"en-US\" sz=\"$size\" b=\"${if (bold) 1 else 0}\"><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill></a:rPr><a:t>${esc(text)}</a:t></a:r></a:p>"

    private fun slide(lines: List<String>, index: Int, total: Int): String {
        val title = lines.firstOrNull().orEmpty()
        val body = lines.drop(1)
        val cover = index == 0
        val background = if (cover) "12172E" else "FFFFFF"
        val shapes = if (cover) {
            box(2, 685800, 1500000, 7772400, 2000000, null, line(title, 4400, "FFFFFF", true), "b") +
                box(3, 777240, 3657600, 1097280, 73152, "6C76FF") +
                box(4, 685800, 3900000, 7772400, 1800000, null, body.joinToString("") { line(it, 2000, "C3C9EB") }.ifEmpty { "<a:p/>" })
        } else {
            // Long slides use a smaller size so the text stays inside the slide.
            val size = when { body.size > 8 || body.sumOf { it.length } > 520 -> 1400; body.size > 5 -> 1700; else -> 2000 }
            box(2, 0, 0, 164592, 6858000, "454FDB") +
                box(3, 548640, 320040, 8138160, 1005840, null, line(title, 3000, "12172E", true), "b") +
                box(4, 640080, 1417320, 822960, 54864, "6C76FF") +
                box(5, 548640, 1691640, 8138160, 4480560, null, body.joinToString("") { line(it, size, "2B3145", bullet = true) }.ifEmpty { "<a:p/>" }) +
                box(6, 7406640, 6309360, 1280160, 365760, null, line("${index + 1} / $total", 1000, "8A90A6"))
        }
        return XML + "<p:sld $P><p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val=\"$background\"/></a:solidFill><a:effectLst/></p:bgPr></p:bg><p:spTree>$TREE$shapes</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"
    }

    private fun theme(): String {
        fun c(tag: String, v: String) = "<a:$tag><a:srgbClr val=\"$v\"/></a:$tag>"
        val colors = c("dk1", "000000") + c("lt1", "FFFFFF") + c("dk2", "12172E") + c("lt2", "F1F2FC") + c("accent1", "454FDB") + c("accent2", "6C76FF") +
            c("accent3", "12A594") + c("accent4", "F2A93B") + c("accent5", "E5484D") + c("accent6", "8E4EC6") + c("hlink", "454FDB") + c("folHlink", "8E4EC6")
        val font = "<a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/>"
        val fill = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
        return XML + "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Jarvis\"><a:themeElements><a:clrScheme name=\"Jarvis\">$colors</a:clrScheme>" +
            "<a:fontScheme name=\"Jarvis\"><a:majorFont>$font</a:majorFont><a:minorFont>$font</a:minorFont></a:fontScheme><a:fmtScheme name=\"Jarvis\">" +
            "<a:fillStyleLst>${fill.repeat(3)}</a:fillStyleLst><a:lnStyleLst>${"<a:ln w=\"9525\">$fill</a:ln>".repeat(3)}</a:lnStyleLst>" +
            "<a:effectStyleLst>${"<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3)}</a:effectStyleLst><a:bgFillStyleLst>${fill.repeat(3)}</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>"
    }

    fun pptx(content: String): List<Pair<String, String>> {
        val slides = content.split(Regex("(?m)^---\\s*$")).map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(content.trim()) }
        val parts = ArrayList<Pair<String, String>>()
        val overrides = arrayListOf(
            "ppt/presentation.xml" to "presentationml.presentation.main", "ppt/slideMasters/slideMaster1.xml" to "presentationml.slideMaster",
            "ppt/slideLayouts/slideLayout1.xml" to "presentationml.slideLayout", "ppt/theme/theme1.xml" to "theme"
        )
        val ids = StringBuilder()
        slides.forEachIndexed { i, rawSlide ->
            val noteSplit = Regex("""(?im)^Notes?:\s*""").split(rawSlide, limit = 2)
            val s = noteSplit[0]
            val notesText = noteSplit.getOrNull(1)?.trim().orEmpty()
            val lines = s.lines().filter { it.isNotBlank() }.map { RichText.plain(it.trim().replace(Regex("^(#{1,6}|[-*+])\\s+"), "")) }
            parts += "ppt/slides/slide${i + 1}.xml" to slide(lines, i, slides.size)
            if (notesText.isNotEmpty()) {
                val notesXml = XML + "<p:notes $P><p:cSld><p:spTree>$TREE" +
                    box(2, 457200, 457200, 8229600, 5000000, null, line(notesText, 1200, "212633")) +
                    "</p:spTree></p:cSld></p:notes>"
                parts += "ppt/notesSlides/notesSlide${i + 1}.xml" to notesXml
                overrides += "ppt/notesSlides/notesSlide${i + 1}.xml" to "presentationml.notesSlide"
                parts += "ppt/slides/_rels/slide${i + 1}.xml.rels" to rels("slideLayout" to "../slideLayouts/slideLayout1.xml", "notesSlide" to "../notesSlides/notesSlide${i + 1}.xml")
            } else {
                parts += "ppt/slides/_rels/slide${i + 1}.xml.rels" to rels("slideLayout" to "../slideLayouts/slideLayout1.xml")
            }
            overrides += "ppt/slides/slide${i + 1}.xml" to "presentationml.slide"
            ids.append("<p:sldId id=\"${256 + i}\" r:id=\"rId${i + 2}\"/>")
        }
        val presentationRels = listOf("slideMaster" to "slideMasters/slideMaster1.xml") + slides.indices.map { "slide" to "slides/slide${it + 1}.xml" }
        val clrMap = "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>"
        return listOf(
            "[Content_Types].xml" to types(overrides),
            "_rels/.rels" to rels("officeDocument" to "ppt/presentation.xml"),
            "ppt/presentation.xml" to XML + "<p:presentation $P><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst><p:sldIdLst>$ids</p:sldIdLst><p:sldSz cx=\"9144000\" cy=\"6858000\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>",
            "ppt/_rels/presentation.xml.rels" to rels(*presentationRels.toTypedArray()),
            "ppt/slideMasters/slideMaster1.xml" to XML + "<p:sldMaster $P><p:cSld><p:spTree>$TREE</p:spTree></p:cSld>$clrMap<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst></p:sldMaster>",
            "ppt/slideMasters/_rels/slideMaster1.xml.rels" to rels("slideLayout" to "../slideLayouts/slideLayout1.xml", "theme" to "../theme/theme1.xml"),
            "ppt/slideLayouts/slideLayout1.xml" to XML + "<p:sldLayout $P type=\"blank\"><p:cSld name=\"Blank\"><p:spTree>$TREE</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>",
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to rels("slideMaster" to "../slideMasters/slideMaster1.xml"),
            "ppt/theme/theme1.xml" to theme()
        ) + parts
    }
}
