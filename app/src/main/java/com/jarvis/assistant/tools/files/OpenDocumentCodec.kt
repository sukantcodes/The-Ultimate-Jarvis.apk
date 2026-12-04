package com.jarvis.assistant.tools.files

import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Full OASIS OpenDocument codec supporting generation AND extraction of `.odt`, `.ods`, `.odp`, `.odg`.
 * Follows OASIS ODF packaging specification strictly (`mimetype` stored uncompressed as entry #1).
 */
object OpenDocumentCodec {

    const val MIME_ODT = "application/vnd.oasis.opendocument.text"
    const val MIME_ODS = "application/vnd.oasis.opendocument.spreadsheet"
    const val MIME_ODP = "application/vnd.oasis.opendocument.presentation"
    const val MIME_ODG = "application/vnd.oasis.opendocument.graphics"

    private const val XML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"

    fun mimeFor(ext: String): String? = when (ext.lowercase(Locale.ROOT)) {
        "odt" -> MIME_ODT
        "ods" -> MIME_ODS
        "odp" -> MIME_ODP
        "odg" -> MIME_ODG
        else -> null
    }

    fun buildOdt(markdown: String): ByteArray {
        val body = StringBuilder()
        val lines = markdown.lines()
        var i = 0
        var inList = false

        fun closeList() {
            if (inList) {
                body.append("</text:list>")
                inList = false
            }
        }

        while (i < lines.size) {
            val line = lines[i]
            val heading = Regex("^(#{1,6})\\s+(.*)").find(line)
            val bullet = Regex("^\\s*[-*]\\s+(.*)").find(line)
            val isPipeTableRow = line.trim().startsWith("|") && line.trim().contains("|")

            when {
                line.isBlank() -> {
                    closeList()
                    i++
                }
                isPipeTableRow -> {
                    closeList()
                    val tableLines = mutableListOf<List<String>>()
                    while (i < lines.size && lines[i].trim().contains("|")) {
                        val rawRow = lines[i].trim()
                        if (!Regex("""^\|?\s*[-:| ]+\s*\|?$""").matches(rawRow)) {
                            tableLines += rawRow.trim('|').split('|').map { it.trim() }
                        }
                        i++
                    }
                    if (tableLines.isNotEmpty()) {
                        val cols = tableLines.maxOf { it.size }.coerceAtLeast(1)
                        body.append("<table:table table:name=\"Table1\">")
                        repeat(cols) { body.append("<table:table-column/>") }
                        tableLines.forEachIndexed { rIdx, row ->
                            val style = if (rIdx == 0) "HeaderCell" else "BodyCell"
                            body.append("<table:table-row>")
                            for (c in 0 until cols) {
                                val cell = row.getOrElse(c) { "" }
                                body.append("<table:table-cell table:style-name=\"$style\" office:value-type=\"string\"><text:p>${XmlScan.escape(cell)}</text:p></table:table-cell>")
                            }
                            body.append("</table:table-row>")
                        }
                        body.append("</table:table>")
                    }
                }
                heading != null -> {
                    closeList()
                    val level = heading.groupValues[1].length.coerceIn(1, 6)
                    val title = XmlScan.escape(heading.groupValues[2].trim())
                    body.append("<text:h text:style-name=\"Heading_$level\" text:outline-level=\"$level\">$title</text:h>")
                    i++
                }
                bullet != null -> {
                    if (!inList) {
                        body.append("<text:list>")
                        inList = true
                    }
                    body.append("<text:list-item><text:p>${XmlScan.escape(bullet.groupValues[1].trim())}</text:p></text:list-item>")
                    i++
                }
                else -> {
                    closeList()
                    body.append("<text:p text:style-name=\"Standard\">${XmlScan.escape(line)}</text:p>")
                    i++
                }
            }
        }
        closeList()

        val contentXml = XML + """<office:document-content
  xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
  xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
  xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
  xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0"
  xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0"
  office:version="1.3">
  <office:automatic-styles>
    <style:style style:name="HeaderCell" style:family="table-cell"><style:table-cell-properties fo:background-color="#E2E8F0" fo:padding="0.12cm" fo:border="0.5pt solid #94A3B8"/></style:style>
    <style:style style:name="BodyCell" style:family="table-cell"><style:table-cell-properties fo:padding="0.12cm" fo:border="0.5pt solid #CBD5E1"/></style:style>
  </office:automatic-styles>
  <office:body><office:text>$body</office:text></office:body>
</office:document-content>"""
        return packageOdf(MIME_ODT, contentXml, defaultStylesXml("text"))
    }

    fun buildOds(csvOrTsv: String): ByteArray {
        val delim = if (csvOrTsv.lineSequence().firstOrNull()?.contains('\t') == true) '\t' else ','
        val (rawRows, _) = Text.parseCsv(csvOrTsv, delim, 200_000)
        val evaluated = SpreadsheetFormulaEvaluator.evaluateAll(rawRows)
        val maxCols = rawRows.maxOfOrNull { it.size } ?: 1

        val tableBody = StringBuilder("<table:table table:name=\"Sheet1\">")
        repeat(maxCols) { tableBody.append("<table:table-column table:style-name=\"co1\"/>") }

        rawRows.forEachIndexed { rIdx, row ->
            tableBody.append("<table:table-row>")
            row.forEachIndexed { cIdx, rawCell ->
                val trimmed = rawCell.trim()
                val ev = evaluated.getOrNull(rIdx)?.getOrNull(cIdx)
                val style = if (rIdx == 0) "ceHeader" else "ceCell"
                if (trimmed.startsWith("=") && trimmed.length > 1) {
                    val odfFormula = toOpenFormula(trimmed)
                    val valAttr = if (ev?.isNumeric == true && ev.value != null) {
                        "office:value-type=\"float\" office:value=\"${ev.value}\""
                    } else {
                        "office:value-type=\"string\""
                    }
                    val shown = ev?.textValue?.ifBlank { trimmed } ?: trimmed
                    tableBody.append("<table:table-cell table:style-name=\"$style\" table:formula=\"${XmlScan.escape(odfFormula)}\" $valAttr><text:p>${XmlScan.escape(shown)}</text:p></table:table-cell>")
                } else if (ev?.isNumeric == true && ev.value != null) {
                    tableBody.append("<table:table-cell table:style-name=\"$style\" office:value-type=\"float\" office:value=\"${ev.value}\"><text:p>${XmlScan.escape(trimmed)}</text:p></table:table-cell>")
                } else {
                    tableBody.append("<table:table-cell table:style-name=\"$style\" office:value-type=\"string\"><text:p>${XmlScan.escape(trimmed)}</text:p></table:table-cell>")
                }
            }
            tableBody.append("</table:table-row>")
        }
        tableBody.append("</table:table>")

        val contentXml = XML + """<office:document-content
  xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
  xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
  xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
  xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0"
  xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0"
  office:version="1.3">
  <office:automatic-styles>
    <style:style style:name="co1" style:family="table-column"><style:table-column-properties style:column-width="3.2cm"/></style:style>
    <style:style style:name="ceHeader" style:family="table-cell"><style:table-cell-properties fo:background-color="#1E293B" fo:padding="0.1cm"/><style:text-properties fo:font-weight="bold" fo:color="#FFFFFF"/></style:style>
    <style:style style:name="ceCell" style:family="table-cell"><style:table-cell-properties fo:padding="0.08cm"/></style:style>
  </office:automatic-styles>
  <office:body><office:spreadsheet>$tableBody</office:spreadsheet></office:body>
</office:document-content>"""
        return packageOdf(MIME_ODS, contentXml, defaultStylesXml("spreadsheet"))
    }

    fun buildOdp(content: String): ByteArray {
        val slides = content.split(Regex("(?m)^---\\s*$")).map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(content.trim()) }
        val pages = StringBuilder()
        slides.forEachIndexed { idx, slide ->
            val lines = slide.lines().filter { it.isNotBlank() }.map { it.removePrefix("# ").removePrefix("- ").trim() }
            val title = lines.firstOrNull().orEmpty()
            val bodyLines = lines.drop(1)
            val bodyParagraphs = bodyLines.joinToString("") { "<text:p>${XmlScan.escape(it)}</text:p>" }.ifBlank { "<text:p/>" }
            pages.append(
                """<draw:page draw:name="Slide${idx + 1}" draw:master-page-name="Default">
                  <draw:frame presentation:class="title" svg:x="1.5cm" svg:y="1.2cm" svg:width="25cm" svg:height="2.6cm">
                    <draw:text-box><text:p text:style-name="SlideTitle">${XmlScan.escape(title)}</text:p></draw:text-box>
                  </draw:frame>
                  <draw:frame presentation:class="outline" svg:x="1.5cm" svg:y="4.4cm" svg:width="25cm" svg:height="14cm">
                    <draw:text-box>$bodyParagraphs</draw:text-box>
                  </draw:frame>
                </draw:page>"""
            )
        }
        val contentXml = XML + """<office:document-content
  xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
  xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
  xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
  xmlns:presentation="urn:oasis:names:tc:opendocument:xmlns:presentation:1.0"
  xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0"
  office:version="1.3">
  <office:body><office:presentation>$pages</office:presentation></office:body>
</office:document-content>"""
        return packageOdf(MIME_ODP, contentXml, defaultStylesXml("presentation"))
    }

    /**
     * Generates an ODG vector drawing from structured shape commands (`rect`, `ellipse`, `line`, `text`),
     * simple SVG tags (`<rect`, `<circle`, `<ellipse`, `<line`, `<text`), or labeled box lines.
     */
    fun buildOdg(spec: String): ByteArray {
        val shapes = StringBuilder()
        var yCursor = 2.0
        for (rawLine in spec.lines()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            val lower = line.lowercase(Locale.ROOT)
            when {
                lower.startsWith("rect ") -> {
                    val label = line.substringAfter("rect ").trim()
                    shapes.append("<draw:rect draw:style-name=\"grCard\" svg:x=\"2cm\" svg:y=\"${yCursor}cm\" svg:width=\"12cm\" svg:height=\"2.4cm\"><text:p>${XmlScan.escape(label)}</text:p></draw:rect>")
                    yCursor += 3.0
                }
                lower.startsWith("ellipse ") || lower.startsWith("circle ") -> {
                    val label = line.substringAfter(' ').trim()
                    shapes.append("<draw:ellipse draw:style-name=\"grAccent\" svg:x=\"3cm\" svg:y=\"${yCursor}cm\" svg:width=\"8cm\" svg:height=\"3cm\"><text:p>${XmlScan.escape(label)}</text:p></draw:ellipse>")
                    yCursor += 3.6
                }
                lower.startsWith("line ") -> {
                    shapes.append("<draw:line draw:style-name=\"grLine\" svg:x1=\"2cm\" svg:y1=\"${yCursor}cm\" svg:x2=\"16cm\" svg:y2=\"${yCursor}cm\"/>")
                    yCursor += 1.2
                }
                else -> {
                    val cleanText = line.replace(Regex("<[^>]+>"), " ").trim().ifEmpty { line }
                    shapes.append("<draw:frame draw:style-name=\"grCard\" svg:x=\"2cm\" svg:y=\"${yCursor}cm\" svg:width=\"14cm\" svg:height=\"1.8cm\"><draw:text-box><text:p>${XmlScan.escape(cleanText)}</text:p></draw:text-box></draw:frame>")
                    yCursor += 2.2
                }
            }
        }
        val contentXml = XML + """<office:document-content
  xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
  xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
  xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
  xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0"
  xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0"
  xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0"
  office:version="1.3">
  <office:automatic-styles>
    <style:style style:name="grCard" style:family="graphic"><style:graphic-properties draw:fill="solid" draw:fill-color="#1E293B" draw:stroke="solid" svg:stroke-color="#38BDF8" svg:stroke-width="0.06cm"/><style:text-properties fo:color="#F8FAFC"/></style:style>
    <style:style style:name="grAccent" style:family="graphic"><style:graphic-properties draw:fill="solid" draw:fill-color="#0F172A" draw:stroke="solid" svg:stroke-color="#22D3EE" svg:stroke-width="0.08cm"/><style:text-properties fo:color="#E0F2FE"/></style:style>
    <style:style style:name="grLine" style:family="graphic"><style:graphic-properties draw:stroke="solid" svg:stroke-color="#64748B" svg:stroke-width="0.05cm"/></style:style>
  </office:automatic-styles>
  <office:body><office:drawing><draw:page draw:name="Drawing1" draw:master-page-name="Default">$shapes</draw:page></office:drawing></office:body>
</office:document-content>"""
        return packageOdf(MIME_ODG, contentXml, defaultStylesXml("drawing"))
    }

    private fun toOpenFormula(excelFormula: String): String {
        val body = excelFormula.trim().removePrefix("=")
        // Convert A1:B5 -> [.A1:.B5] when unbracketed
        val converted = Regex("""([A-Za-z]{1,3}\d+):([A-Za-z]{1,3}\d+)""").replace(body) {
            "[.${it.groupValues[1].uppercase(Locale.ROOT)}:.${it.groupValues[2].uppercase(Locale.ROOT)}]"
        }
        return "of:=$converted"
    }

    private fun packageOdf(mime: String, contentXml: String, stylesXml: String): ByteArray {
        val manifest = XML + """<manifest:manifest xmlns:manifest="urn:oasis:names:tc:opendocument:xmlns:manifest:1.0" manifest:version="1.3">
  <manifest:file-entry manifest:full-path="/" manifest:version="1.3" manifest:media-type="$mime"/>
  <manifest:file-entry manifest:full-path="content.xml" manifest:media-type="text/xml"/>
  <manifest:file-entry manifest:full-path="styles.xml" manifest:media-type="text/xml"/>
  <manifest:file-entry manifest:full-path="meta.xml" manifest:media-type="text/xml"/>
</manifest:manifest>"""

        val metaXml = XML + """<office:document-meta xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" xmlns:dc="http://purl.org/dc/elements/1.1/" office:version="1.3">
  <office:meta><dc:creator>JARVIS Creation Environment</dc:creator></office:meta>
</office:document-meta>"""

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            val mimeBytes = mime.toByteArray(Charsets.US_ASCII)
            val mimeEntry = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mimeBytes.size.toLong()
                compressedSize = mimeBytes.size.toLong()
                crc = CRC32().apply { update(mimeBytes) }.value
            }
            z.putNextEntry(mimeEntry)
            z.write(mimeBytes)
            z.closeEntry()

            val entries = listOf(
                "META-INF/manifest.xml" to manifest,
                "styles.xml" to stylesXml,
                "meta.xml" to metaXml,
                "content.xml" to contentXml
            )
            for ((name, xml) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(xml.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun defaultStylesXml(kind: String) = XML + """<office:document-styles
  xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
  xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
  xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0"
  office:version="1.3">
  <office:styles>
    <style:default-style style:family="$kind"><style:text-properties fo:font-size="11pt"/></style:default-style>
  </office:styles>
  <office:master-styles>
    <style:master-page style:name="Default" style:page-layout-name="pm1"/>
  </office:master-styles>
  <office:automatic-styles>
    <style:page-layout style:name="pm1"><style:page-layout-properties fo:page-width="${if (kind == "presentation") "28cm" else "21cm"}" fo:page-height="${if (kind == "presentation") "19cm" else "29.7cm"}" fo:margin="1.5cm"/></style:page-layout>
  </office:automatic-styles>
</office:document-styles>"""
}

/**
 * Extractor FileHandler for OpenDocument formats (`.odt`, `.ods`, `.odp`, `.odg`).
 */
class OpenDocumentHandler : FileHandler {
    override val id = "opendocument"
    private val supported = setOf("odt", "ods", "odp", "odg")

    override fun canHandle(name: String, mime: String?, head: ByteArray) =
        Mimes.ext(name) in supported && SafeZip.looksLikeZip(head)

    override fun extract(src: FileSource, ctx: ExtractionContext): ExtractedDocument {
        val ext = Mimes.ext(src.name)
        val warnings = mutableListOf<String>()

        // Verify OASIS packaging rule: mimetype must be entry #1 and uncompressed
        ZipInputStream(src.bytes.inputStream()).use { zis ->
            val first = zis.nextEntry
            if (first?.name != "mimetype") {
                warnings += "ODF compliance notice: 'mimetype' was not the first ZIP entry."
            }
        }

        val parts = SafeZip.read(src.bytes, ctx.limits) {
            it == "mimetype" || it == "content.xml" || it == "styles.xml" || it == "META-INF/manifest.xml"
        }
        val contentXml = parts["content.xml"]?.toString(Charsets.UTF_8)
            ?: throw ExtractionFailedException("Invalid OpenDocument archive (missing content.xml).")

        return when (ext) {
            "ods" -> extractSpreadsheet(src, contentXml, warnings)
            "odp" -> extractPresentation(src, contentXml, warnings)
            "odg" -> extractGraphics(src, contentXml, warnings)
            else -> extractTextDocument(src, contentXml, warnings)
        }
    }

    private fun extractTextDocument(src: FileSource, xml: String, warnings: MutableList<String>): ExtractedDocument {
        val sections = mutableListOf<DocSection>()
        val tables = mutableListOf<TableData>()
        val paraBuf = StringBuilder()
        var inTable = false
        var tableRows = mutableListOf<List<String>>()
        var curRow = mutableListOf<String>()
        var inCell = false
        val cellBuf = StringBuilder()
        var inParaOrHead = false
        var headingLevel = 0

        XmlScan.scan(xml, object : XmlEvents {
            override fun start(name: String, attrs: String, selfClosing: Boolean) {
                when (XmlScan.local(name)) {
                    "table" -> { inTable = true; tableRows = mutableListOf() }
                    "table-row" -> if (inTable) curRow = mutableListOf()
                    "table-cell" -> if (inTable) { inCell = true; cellBuf.setLength(0) }
                    "h" -> { inParaOrHead = true; headingLevel = XmlScan.attr(attrs, "text:outline-level")?.toIntOrNull() ?: 1; paraBuf.setLength(0) }
                    "p" -> if (!inTable) { inParaOrHead = true; headingLevel = 0; paraBuf.setLength(0) }
                }
            }
            override fun text(text: String) {
                val decoded = XmlScan.decode(text)
                if (inCell) cellBuf.append(decoded)
                else if (inParaOrHead) paraBuf.append(decoded)
            }
            override fun end(name: String) {
                when (XmlScan.local(name)) {
                    "table-cell" -> if (inTable && inCell) { inCell = false; curRow += cellBuf.toString().trim() }
                    "table-row" -> if (inTable) tableRows += curRow
                    "table" -> if (inTable) {
                        inTable = false
                        tables += TableData("Table ${tables.size + 1}", tableRows)
                        sections += DocSection("Table ${tables.size}", Text.tableText(tableRows))
                    }
                    "h" -> {
                        inParaOrHead = false
                        val t = paraBuf.toString().trim()
                        if (t.isNotEmpty()) sections += DocSection("", "#".repeat(headingLevel.coerceIn(1, 6)) + " $t")
                    }
                    "p" -> if (!inTable && inParaOrHead) {
                        inParaOrHead = false
                        val t = paraBuf.toString().trim()
                        if (t.isNotEmpty()) sections += DocSection("", t)
                    }
                }
            }
        })
        return ExtractedDocument(src.name, OpenDocumentCodec.MIME_ODT, DocKind.DOCUMENT, sections, warnings, tables = tables, sizeBytes = src.bytes.size.toLong())
    }

    private fun extractSpreadsheet(src: FileSource, xml: String, warnings: MutableList<String>): ExtractedDocument {
        val tables = mutableListOf<TableData>()
        val sections = mutableListOf<DocSection>()
        var sheetName = "Sheet1"
        var rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        var inCell = false
        val cellBuf = StringBuilder()

        XmlScan.scan(xml, object : XmlEvents {
            override fun start(name: String, attrs: String, selfClosing: Boolean) {
                when (XmlScan.local(name)) {
                    "table" -> { sheetName = XmlScan.attr(attrs, "table:name") ?: "Sheet${tables.size + 1}"; rows = mutableListOf() }
                    "table-row" -> row = mutableListOf()
                    "table-cell" -> {
                        inCell = !selfClosing
                        cellBuf.setLength(0)
                        if (selfClosing) {
                            val repeat = (XmlScan.attr(attrs, "table:number-columns-repeated")?.toIntOrNull() ?: 1).coerceAtMost(32)
                            val v = XmlScan.attr(attrs, "office:value").orEmpty()
                            repeat(repeat) { row += v }
                        }
                    }
                }
            }
            override fun text(text: String) { if (inCell) cellBuf.append(XmlScan.decode(text)) }
            override fun end(name: String) {
                when (XmlScan.local(name)) {
                    "table-cell" -> if (inCell) { inCell = false; row += cellBuf.toString().trim() }
                    "table-row" -> if (row.any { it.isNotEmpty() }) rows += row
                    "table" -> {
                        tables += TableData(sheetName, rows)
                        sections += DocSection("Sheet: $sheetName", Text.tableText(rows))
                    }
                }
            }
        })
        return ExtractedDocument(src.name, OpenDocumentCodec.MIME_ODS, DocKind.TABLE, sections, warnings, tables = tables, meta = mapOf("sheets" to tables.size.toString()), sizeBytes = src.bytes.size.toLong())
    }

    private fun extractPresentation(src: FileSource, xml: String, warnings: MutableList<String>): ExtractedDocument {
        val sections = mutableListOf<DocSection>()
        var slideNum = 0
        val slideText = StringBuilder()
        var inP = false

        XmlScan.scan(xml, object : XmlEvents {
            override fun start(name: String, attrs: String, selfClosing: Boolean) {
                when (XmlScan.local(name)) {
                    "page" -> { slideNum++; slideText.setLength(0) }
                    "p" -> inP = !selfClosing
                }
            }
            override fun text(text: String) { if (inP) slideText.append(XmlScan.decode(text)) }
            override fun end(name: String) {
                when (XmlScan.local(name)) {
                    "p" -> { inP = false; if (slideText.isNotEmpty() && !slideText.endsWith("\n")) slideText.append('\n') }
                    "page" -> sections += DocSection("Slide $slideNum", slideText.toString().trim())
                }
            }
        })
        return ExtractedDocument(src.name, OpenDocumentCodec.MIME_ODP, DocKind.PRESENTATION, sections, warnings, pageCount = slideNum, sizeBytes = src.bytes.size.toLong())
    }

    private fun extractGraphics(src: FileSource, xml: String, warnings: MutableList<String>): ExtractedDocument {
        val items = mutableListOf<String>()
        var shapeCount = 0
        var inP = false
        val buf = StringBuilder()

        XmlScan.scan(xml, object : XmlEvents {
            override fun start(name: String, attrs: String, selfClosing: Boolean) {
                when (XmlScan.local(name)) {
                    "rect", "ellipse", "line", "custom-shape", "frame" -> shapeCount++
                    "p" -> { inP = !selfClosing; buf.setLength(0) }
                }
            }
            override fun text(text: String) { if (inP) buf.append(XmlScan.decode(text)) }
            override fun end(name: String) {
                if (XmlScan.local(name) == "p" && inP) {
                    inP = false
                    val t = buf.toString().trim()
                    if (t.isNotEmpty()) items += t
                }
            }
        })
        return ExtractedDocument(
            src.name,
            OpenDocumentCodec.MIME_ODG,
            DocKind.DOCUMENT,
            listOf(DocSection("Vector Drawing ($shapeCount shapes)", items.joinToString("\n"))),
            warnings,
            meta = mapOf("shapes" to shapeCount.toString()),
            sizeBytes = src.bytes.size.toLong()
        )
    }
}
