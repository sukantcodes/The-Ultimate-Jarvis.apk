package com.jarvis.assistant.gmail

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets

/** Coordinates in PDF points (origin = bottom-left of page). */
data class PdfUriLink(
    val pageIndex: Int,
    val leftPt: Float,
    val bottomPt: Float,
    val rightPt: Float,
    val topPt: Float,
    val uri: String
)

/**
 * Adds clickable ISO-32000 PDF 1.4 `/Subtype /Link` URI annotations via PDF incremental update,
 * and also offers a pure-Kotlin PDF generator fallback when Android `PdfDocument` is unavailable
 * (e.g., non-Robolectric JVM tests).
 */
object PdfLinkAnnotator {

    /**
     * Appends clickable `/Subtype /Link` annotations to an existing PDF file using standard
     * incremental update syntax so all existing vector/text content rendered by `PdfDocument`
     * remains intact while every Gmail thread link becomes genuinely clickable.
     */
    fun addUriAnnotationsInPlace(pdfFile: File, links: List<PdfUriLink>): Boolean {
        if (!pdfFile.isFile || links.isEmpty()) return false
        val bytes = runCatching { pdfFile.readBytes() }.getOrNull() ?: return false
        val updated = addUriAnnotationsToBytes(bytes, links) ?: return false
        return try {
            RandomAccessFile(pdfFile, "rw").use { raf ->
                raf.setLength(0L)
                raf.write(updated)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    internal fun addUriAnnotationsToBytes(originalBytes: ByteArray, links: List<PdfUriLink>): ByteArray? {
        if (links.isEmpty() || originalBytes.size < 32) return null
        val text = String(originalBytes, StandardCharsets.ISO_8859_1)

        // Find last startxref
        val startXrefIdx = text.lastIndexOf("startxref")
        if (startXrefIdx < 0) return null
        val afterStartXref = text.substring(startXrefIdx + 9).trim()
        val prevXrefOffset = Regex("""(\d+)""").find(afterStartXref)?.groupValues?.get(1)?.toLongOrNull()
            ?: return null

        // Parse existing objects to locate trailer /Size, /Root, /Pages and Page objects in order.
        val objOffsets = parseObjectOffsets(text)
        val rootNum = Regex("""/Root\s+(\d+)\s+\d+\s+R""").find(text, startIndex = maxOf(0, startXrefIdx - 600))
            ?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("""/Root\s+(\d+)\s+\d+\s+R""").find(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: return null
        val prevSize = Regex("""/Size\s+(\d+)""").find(text, startIndex = maxOf(0, startXrefIdx - 600))
            ?.groupValues?.get(1)?.toIntOrNull()
            ?: ((objOffsets.keys.maxOrNull() ?: rootNum) + 1)

        val rootBody = extractObjectBody(text, rootNum, objOffsets) ?: return null
        val pagesNum = Regex("""/Pages\s+(\d+)\s+\d+\s+R""").find(rootBody)?.groupValues?.get(1)?.toIntOrNull()
            ?: return null
        val pageNums = collectPageObjectNumbers(text, pagesNum, objOffsets, depth = 0)
        if (pageNums.isEmpty()) return null

        val linksByPage = links.filter { it.pageIndex in pageNums.indices && it.uri.isNotBlank() }
            .groupBy { it.pageIndex }
        if (linksByPage.isEmpty()) return null

        val out = ByteArrayOutputStream(originalBytes.size + links.size * 256)
        out.write(originalBytes)
        if (originalBytes.last() != '\n'.code.toByte() && originalBytes.last() != '\r'.code.toByte()) {
            out.write('\n'.code)
        }

        val newOffsets = LinkedHashMap<Int, Int>()
        var nextObjId = prevSize.coerceAtLeast((objOffsets.keys.maxOrNull() ?: 0) + 1)

        fun writeObj(objId: Int, body: String) {
            newOffsets[objId] = out.size()
            out.write("$objId 0 obj\n$body\nendobj\n".toByteArray(StandardCharsets.ISO_8859_1))
        }

        for ((pageIdx, pageLinks) in linksByPage) {
            val pageObjNum = pageNums[pageIdx]
            val pageBody = extractObjectBody(text, pageObjNum, objOffsets) ?: continue

            val annotIds = ArrayList<Int>(pageLinks.size)
            for (link in pageLinks) {
                val annotId = nextObjId++
                annotIds.add(annotId)
                val safeUri = escapePdfLiteralString(link.uri)
                val rect = String.format(
                    java.util.Locale.US,
                    "[%.2f %.2f %.2f %.2f]",
                    minOf(link.leftPt, link.rightPt),
                    minOf(link.bottomPt, link.topPt),
                    maxOf(link.leftPt, link.rightPt),
                    maxOf(link.bottomPt, link.topPt)
                )
                val annotDict = "<< /Type /Annot /Subtype /Link /Rect $rect /Border [0 0 0] /F 4 /A << /Type /Action /S /URI /URI ($safeUri) >> >>"
                writeObj(annotId, annotDict)
            }

            val updatedPageBody = injectAnnotsIntoPageDict(pageBody, annotIds)
            writeObj(pageObjNum, updatedPageBody)
        }

        if (newOffsets.isEmpty()) return null

        val newXrefStart = out.size()
        val finalSize = nextObjId
        out.write("xref\n".toByteArray(StandardCharsets.ISO_8859_1))
        for ((objId, offset) in newOffsets.entries.sortedBy { it.key }) {
            out.write("$objId 1\n".toByteArray(StandardCharsets.ISO_8859_1))
            val entry = String.format(java.util.Locale.US, "%010d 00000 n \n", offset)
            out.write(entry.toByteArray(StandardCharsets.ISO_8859_1))
        }
        val trailer = "trailer\n<< /Size $finalSize /Root $rootNum 0 R /Prev $prevXrefOffset >>\nstartxref\n$newXrefStart\n%%EOF\n"
        out.write(trailer.toByteArray(StandardCharsets.ISO_8859_1))
        return out.toByteArray()
    }

    private fun parseObjectOffsets(text: String): Map<Int, Int> {
        val map = HashMap<Int, Int>()
        val matcher = Regex("""(?m)^(\d+)\s+0\s+obj\b""").findAll(text)
        for (m in matcher) {
            val num = m.groupValues[1].toIntOrNull() ?: continue
            map[num] = m.range.first
        }
        return map
    }

    private fun extractObjectBody(text: String, objNum: Int, offsets: Map<Int, Int>): String? {
        val start = offsets[objNum] ?: return null
        val headerEnd = text.indexOf("obj", start)
        if (headerEnd < 0) return null
        val endObj = text.indexOf("endobj", headerEnd + 3)
        if (endObj < 0) return null
        return text.substring(headerEnd + 3, endObj).trim()
    }

    private fun collectPageObjectNumbers(
        text: String,
        nodeObjNum: Int,
        offsets: Map<Int, Int>,
        depth: Int
    ): List<Int> {
        if (depth > 16) return emptyList()
        val body = extractObjectBody(text, nodeObjNum, offsets) ?: return emptyList()
        if (Regex("""/Type\s*/Page\b""").containsMatchIn(body) && !Regex("""/Type\s*/Pages\b""").containsMatchIn(body)) {
            return listOf(nodeObjNum)
        }
        val kidsMatch = Regex("""(?s)/Kids\s*\[(.*?)\]""").find(body) ?: return emptyList()
        val kidsContent = kidsMatch.groupValues[1]
        val kidNums = Regex("""(\d+)\s+\d+\s+R""").findAll(kidsContent)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .toList()
        val pages = ArrayList<Int>()
        for (kid in kidNums) {
            pages.addAll(collectPageObjectNumbers(text, kid, offsets, depth + 1))
        }
        return pages
    }

    private fun injectAnnotsIntoPageDict(pageBody: String, newAnnotIds: List<Int>): String {
        val refs = newAnnotIds.joinToString(" ") { "$it 0 R" }
        val existingAnnotsArray = Regex("""(?s)/Annots\s*\[(.*?)\]""").find(pageBody)
        if (existingAnnotsArray != null) {
            val merged = (existingAnnotsArray.groupValues[1].trim() + " " + refs).trim()
            return pageBody.replaceRange(existingAnnotsArray.range, "/Annots [$merged]")
        }
        val lastDictClose = pageBody.lastIndexOf(">>")
        if (lastDictClose < 0) return pageBody
        return pageBody.substring(0, lastDictClose).trimEnd() + "\n/Annots [$refs]\n>>"
    }

    /**
     * Pure-Kotlin fallback writer creating a valid multi-page ISO-32000 PDF 1.4 with clickable `/URI` links
     * when running inside headless JVM test environments where `android.graphics.pdf.PdfDocument` is a stub.
     */
    fun writePureKotlinPdf(
        outputFile: File,
        pagesLines: List<List<String>>,
        links: List<PdfUriLink>,
        pageWidthPt: Int = 595,
        pageHeightPt: Int = 842
    ): File {
        outputFile.parentFile?.mkdirs()
        val safePages = if (pagesLines.isEmpty()) listOf(listOf("Jarvis Gmail Report")) else pagesLines
        val linksByPage = links.groupBy { it.pageIndex }

        // Object layout:
        // 1: Catalog, 2: Pages, 3: Font (/Helvetica)
        // Then per page: ContentStream, Annot objects..., Page dict
        val objects = ArrayList<Pair<Int, String>>()
        var nextId = 4
        val pageObjIds = ArrayList<Int>()

        for (pageIndex in safePages.indices) {
            val contentId = nextId++
            val streamBuilder = StringBuilder()
            streamBuilder.append("BT\n/F1 10 Tf\n")
            var y = pageHeightPt - 48
            for (line in safePages[pageIndex]) {
                val safeLine = toPdfWinAnsi(line)
                streamBuilder.append("1 0 0 1 40 $y Tm (${escapePdfLiteralString(safeLine)}) Tj\n")
                y -= 14
                if (y < 48) break
            }
            streamBuilder.append("ET\n")
            val streamStr = streamBuilder.toString()
            val streamBytesLen = streamStr.toByteArray(StandardCharsets.ISO_8859_1).size
            objects.add(contentId to "<< /Length $streamBytesLen >>\nstream\n$streamStr\nendstream")

            val pageLinks = linksByPage[pageIndex].orEmpty()
            val annotIds = ArrayList<Int>(pageLinks.size)
            for (lnk in pageLinks) {
                val annotId = nextId++
                annotIds.add(annotId)
                val rect = String.format(
                    java.util.Locale.US,
                    "[%.2f %.2f %.2f %.2f]",
                    lnk.leftPt, lnk.bottomPt, lnk.rightPt, lnk.topPt
                )
                objects.add(
                    annotId to "<< /Type /Annot /Subtype /Link /Rect $rect /Border [0 0 0] /A << /Type /Action /S /URI /URI (${escapePdfLiteralString(lnk.uri)}) >> >>"
                )
            }

            val pageId = nextId++
            pageObjIds.add(pageId)
            val annotsPart = if (annotIds.isNotEmpty()) {
                "/Annots [${annotIds.joinToString(" ") { "$it 0 R" }}]"
            } else ""
            objects.add(
                pageId to "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $pageWidthPt $pageHeightPt] /Resources << /Font << /F1 3 0 R >> >> /Contents $contentId 0 R $annotsPart >>"
            )
        }

        val allObjects = ArrayList<Pair<Int, String>>(objects.size + 3)
        allObjects.add(1 to "<< /Type /Catalog /Pages 2 0 R >>")
        allObjects.add(2 to "<< /Type /Pages /Kids [${pageObjIds.joinToString(" ") { "$it 0 R" }}] /Count ${pageObjIds.size} >>")
        allObjects.add(3 to "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
        allObjects.addAll(objects)
        allObjects.sortBy { it.first }

        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n".toByteArray(StandardCharsets.ISO_8859_1))
        val offsets = LinkedHashMap<Int, Int>(allObjects.size)
        for ((id, body) in allObjects) {
            offsets[id] = out.size()
            out.write("$id 0 obj\n$body\nendobj\n".toByteArray(StandardCharsets.ISO_8859_1))
        }
        val xrefOffset = out.size()
        val total = (allObjects.maxOfOrNull { it.first } ?: 3) + 1
        out.write("xref\n0 $total\n0000000000 65535 f \n".toByteArray(StandardCharsets.ISO_8859_1))
        for (i in 1 until total) {
            val off = offsets[i] ?: 0
            out.write(String.format(java.util.Locale.US, "%010d 00000 n \n", off).toByteArray(StandardCharsets.ISO_8859_1))
        }
        out.write("trailer\n<< /Size $total /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n".toByteArray(StandardCharsets.ISO_8859_1))
        outputFile.writeBytes(out.toByteArray())
        return outputFile
    }

    private fun escapePdfLiteralString(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '(' -> append("\\(")
                ')' -> append("\\)")
                '\r' -> append("\\r")
                '\n' -> append("\\n")
                else -> append(ch)
            }
        }
    }

    private fun toPdfWinAnsi(text: String): String =
        text.replace("₹", "INR ").replace("•", "-").replace("—", "-")
}
