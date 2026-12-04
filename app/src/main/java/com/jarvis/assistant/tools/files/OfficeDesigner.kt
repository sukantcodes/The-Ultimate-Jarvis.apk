package com.jarvis.assistant.tools.files

/** Package parts (path to XML) and binary media of an Office file. */
internal class OfficeParts(val parts: List<Pair<String, String>>, val media: Map<String, ByteArray> = emptyMap())

/** Designed Word documents, plus the XML helpers shared with the sheet and slide designers. */
internal object OfficeDesigner {
    const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
    const val PKG = "http://schemas.openxmlformats.org/package/2006"
    const val DOC_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val A = "http://schemas.openxmlformats.org/drawingml/2006/main"
    private const val W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    const val TYPE = "application/vnd.openxmlformats-officedocument"

    fun esc(s: String) = XmlScan.escape(s)

    fun types(overrides: List<Pair<String, String>>, defaults: List<Pair<String, String>> = emptyList()) = XML + "<Types xmlns=\"$PKG/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        defaults.joinToString("") { "<Default Extension=\"${it.first}\" ContentType=\"${it.second}\"/>" } +
        overrides.joinToString("") { "<Override PartName=\"/${it.first}\" ContentType=\"$TYPE.${it.second}+xml\"/>" } + "</Types>"

    /** Relationships as (type, target); ids are rId1, rId2… in order. */
    fun rels(vararg r: Pair<String, String>) = XML + "<Relationships xmlns=\"$PKG/relationships\">" +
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

    fun docx(content: String, images: Map<String, DocImage> = emptyMap()): OfficeParts {
        val (t, text) = DocTheme.of(content)
        val body = StringBuilder()
        val media = LinkedHashMap<String, ByteArray>()
        val imageRels = ArrayList<Pair<String, String>>()
        for (b in RichText.parse(text)) {
            when (b) {
                is Block.Heading -> body.append(para(b.text, "Heading${b.level.coerceAtMost(3)}"))
                is Block.Paragraph -> body.append(para(b.text))
                is Block.Bullet -> body.append(para(b.text, "ListParagraph", "<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"${if (b.marker == null) 1 else 2}\"/></w:numPr>"))
                is Block.Quote -> body.append(para(b.text, "Quote"))
                is Block.Code -> b.lines.forEach { body.append(para(it, "Code")) }
                is Block.Table -> {
                    val cols = b.rows.maxOf { it.size }
                    val edge = listOf("top", "left", "bottom", "right", "insideH", "insideV").joinToString("") { "<w:$it w:val=\"single\" w:sz=\"4\" w:color=\"${t.line}\"/>" }
                    body.append("<w:tbl><w:tblPr><w:tblW w:w=\"5000\" w:type=\"pct\"/><w:tblBorders>$edge</w:tblBorders></w:tblPr><w:tblGrid>")
                    repeat(cols) { body.append("<w:gridCol w:w=\"${9000 / cols}\"/>") }
                    body.append("</w:tblGrid>")
                    b.rows.forEachIndexed { r, row ->
                        body.append("<w:tr>")
                        for (i in 0 until cols) {
                            val fill = if (r == 0) "${t.night}" else if (r % 2 == 0) "${t.tint}" else "FFFFFF"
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
                is Block.Image -> images[b.source]?.let { image ->
                    val n = imageRels.size + 1
                    media["word/media/image$n.jpg"] = image.jpeg
                    imageRels += "image" to "media/image$n.jpg"
                    var cx = 6_000_000L
                    var cy = cx * image.height / image.width
                    if (cy > 4_200_000L) { cy = 4_200_000L; cx = cy * image.width / image.height }
                    body.append("<w:p><w:pPr><w:jc w:val=\"center\"/></w:pPr><w:r><w:drawing><wp:inline xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\"><wp:extent cx=\"$cx\" cy=\"$cy\"/><wp:docPr id=\"$n\" name=\"Picture $n\"/>" +
                        "<a:graphic xmlns:a=\"$A\"><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:nvPicPr><pic:cNvPr id=\"$n\" name=\"image$n.jpg\"/><pic:cNvPicPr/></pic:nvPicPr>" +
                        "<pic:blipFill><a:blip r:embed=\"rId${n + 2}\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"roundRect\"><a:avLst><a:gd name=\"adj\" fmla=\"val 4000\"/></a:avLst></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>")
                    if (b.caption.isNotBlank()) body.append(para(b.caption, extra = "<w:jc w:val=\"center\"/>", runProps = "<w:i/><w:color w:val=\"6B7280\"/><w:sz w:val=\"17\"/>"))
                }
                Block.Rule -> body.append("<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:color=\"${t.line}\"/></w:pBdr></w:pPr></w:p>")
            }
        }
        val styles = XML + "<w:styles xmlns:w=\"$W\"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/><w:color w:val=\"212633\"/><w:sz w:val=\"22\"/></w:rPr></w:rPrDefault>" +
            "<w:pPrDefault><w:pPr><w:spacing w:after=\"140\" w:line=\"276\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>" +
            style("Heading1", "heading 1", 40, "${t.night}", true, 240, 200, "<w:pBdr><w:bottom w:val=\"single\" w:sz=\"18\" w:space=\"6\" w:color=\"${t.accent}\"/></w:pBdr>") +
            style("Heading2", "heading 2", 30, "${t.night}", true, 280, 120) +
            style("Heading3", "heading 3", 25, "${t.accent}", true, 200, 80) +
            style("ListParagraph", "List Paragraph", 22, "212633", false, 0, 60) +
            style("Quote", "Quote", 23, "212633", false, 120, 200, "<w:pBdr><w:left w:val=\"single\" w:sz=\"24\" w:space=\"10\" w:color=\"${t.accent}\"/></w:pBdr><w:shd w:val=\"clear\" w:fill=\"${t.tint}\"/><w:ind w:left=\"240\"/>") +
            style("Code", "Code", 18, "212633", false, 0, 0, "<w:shd w:val=\"clear\" w:fill=\"${t.tint}\"/>") +
            "</w:styles>"
        fun list(id: Int, format: String, text: String) = "<w:abstractNum w:abstractNumId=\"$id\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"$format\"/><w:lvlText w:val=\"$text\"/>" +
            "<w:pPr><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr><w:rPr><w:color w:val=\"${t.accent}\"/></w:rPr></w:lvl></w:abstractNum>"
        val numbering = XML + "<w:numbering xmlns:w=\"$W\">" + list(1, "bullet", "•") + list(2, "decimal", "%1.") +
            "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"1\"/></w:num><w:num w:numId=\"2\"><w:abstractNumId w:val=\"2\"/></w:num></w:numbering>"
        val footerXml = XML + "<w:ftr xmlns:w=\"$W\"><w:p><w:pPr><w:jc w:val=\"right\"/></w:pPr><w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A90A6\"/></w:rPr><w:t xml:space=\"preserve\">Page </w:t></w:r><w:fldSimple w:instr=\"PAGE\"/><w:r><w:rPr><w:sz w:val=\"18\"/><w:color w:val=\"8A90A6\"/></w:rPr><w:t xml:space=\"preserve\"> of </w:t></w:r><w:fldSimple w:instr=\"NUMPAGES\"/></w:p></w:ftr>"
        val parts = listOf(
            "[Content_Types].xml" to types(listOf("word/document.xml" to "wordprocessingml.document.main", "word/styles.xml" to "wordprocessingml.styles", "word/numbering.xml" to "wordprocessingml.numbering", "word/footer1.xml" to "wordprocessingml.footer"), if (media.isEmpty()) emptyList() else listOf("jpg" to "image/jpeg")),
            "_rels/.rels" to rels("officeDocument" to "word/document.xml"),
            "word/_rels/document.xml.rels" to rels(*(listOf("styles" to "styles.xml", "numbering" to "numbering.xml") + imageRels + ("footer" to "footer1.xml")).toTypedArray()),
            "word/styles.xml" to styles,
            "word/numbering.xml" to numbering,
            "word/footer1.xml" to footerXml,
            "word/document.xml" to XML + "<w:document xmlns:w=\"$W\" xmlns:r=\"$DOC_REL\"><w:body>$body<w:sectPr><w:footerReference w:type=\"default\" r:id=\"rId${3 + imageRels.size}\"/><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"567\" w:footer=\"567\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>"
        )
        return OfficeParts(parts, media)
    }
}
