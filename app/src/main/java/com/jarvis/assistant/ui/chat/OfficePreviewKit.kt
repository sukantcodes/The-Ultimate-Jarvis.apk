package com.jarvis.assistant.ui.chat

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile

/** One sheet of a workbook, ready to draw as a table. */
class PreviewSheet(val name: String, val rows: List<List<String>>)

/** One slide of a presentation: a title, its text lines, and the first pictures on it. */
class PreviewSlide(val title: String, val lines: List<String>, val images: List<ByteArray>)

/** Reads .xlsx, .xls, .pptx and .ppt files into plain structures for the Jarvis file preview. No external libraries. */
object OfficePreviewKit {
    private const val MAX_ROWS = 600
    private const val MAX_COLS = 40

    fun fmt(d: Double): String {
        if (d.isNaN() || d.isInfinite()) return ""
        return if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() else {
            val s = String.format(java.util.Locale.US, "%.10g", d).trimEnd('0').trimEnd('.')
            if (s.contains("e") || s.length > 14) d.toString() else s
        }
    }

    // ---------------------------------------------------------------- XLSX

    fun readXlsx(file: File): List<PreviewSheet> {
        ZipFile(file).use { zip ->
            fun bytes(name: String): ByteArray? = zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
            val shared = bytes("xl/sharedStrings.xml")?.let { parseSharedStrings(it) } ?: emptyList()
            val rels = bytes("xl/_rels/workbook.xml.rels")?.let { parseRels(it) } ?: emptyMap()
            val sheetsMeta = ArrayList<Pair<String, String>>() // name -> path
            bytes("xl/workbook.xml")?.let { data ->
                val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                p.setInput(ByteArrayInputStream(data), null)
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG && p.name == "sheet") {
                        val nm = p.getAttributeValue(null, "name").orEmpty()
                        var rid = ""
                        for (i in 0 until p.attributeCount) if (p.getAttributeName(i) == "id") rid = p.getAttributeValue(i)
                        val target = rels[rid].orEmpty()
                        if (target.isNotEmpty()) {
                            val path = if (target.startsWith("/")) target.trimStart('/') else "xl/" + target
                            sheetsMeta += nm to path
                        }
                    }
                    ev = p.next()
                }
            }
            if (sheetsMeta.isEmpty()) {
                zip.entries().toList().filter { it.name.startsWith("xl/worksheets/sheet") && it.name.endsWith(".xml") }
                    .sortedBy { it.name.length * 1000 + it.name.hashCode().and(0xFFF) }
                    .forEachIndexed { i, e -> sheetsMeta += "Sheet${i + 1}" to e.name }
            }
            return sheetsMeta.mapNotNull { (name, path) ->
                val data = bytes(path) ?: return@mapNotNull null
                PreviewSheet(name, parseSheetXml(data, shared))
            }
        }
    }

    internal fun parseRels(data: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        p.setInput(ByteArrayInputStream(data), null)
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && p.name == "Relationship") {
                val id = p.getAttributeValue(null, "Id")
                val target = p.getAttributeValue(null, "Target")
                if (id != null && target != null) out[id] = target
            }
            ev = p.next()
        }
        return out
    }

    internal fun parseSharedStrings(data: ByteArray): List<String> {
        val out = ArrayList<String>()
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        p.setInput(ByteArrayInputStream(data), null)
        var cur: StringBuilder? = null
        var inT = false
        var phonetic = 0
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "si" -> cur = StringBuilder()
                    "rPh" -> phonetic++
                    "t" -> inT = true
                }
                XmlPullParser.TEXT -> if (inT && phonetic == 0) cur?.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "t" -> inT = false
                    "rPh" -> phonetic--
                    "si" -> { out += cur?.toString().orEmpty(); cur = null }
                }
            }
            ev = p.next()
        }
        return out
    }

    internal fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) { if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1) else if (ch in 'a'..'z') n = n * 26 + (ch - 'a' + 1) else break }
        return (n - 1).coerceAtLeast(0)
    }

    private fun parseSheetXml(data: ByteArray, shared: List<String>): List<List<String>> {
        val rows = ArrayList<MutableList<String>>()
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        p.setInput(ByteArrayInputStream(data), null)
        var rowIdx = -1
        var col = 0
        var type = ""
        var inV = false
        var inIsT = false
        var value = StringBuilder()
        var inCell = false
        fun ensureRow(r: Int): MutableList<String> {
            while (rows.size <= r) rows.add(ArrayList())
            return rows[r]
        }
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> {
                        val rn = p.getAttributeValue(null, "r")?.toIntOrNull()
                        rowIdx = if (rn != null) rn - 1 else rowIdx + 1
                        if (rowIdx >= MAX_ROWS) return rows.map { it.toList() }
                    }
                    "c" -> {
                        inCell = true
                        val ref = p.getAttributeValue(null, "r")
                        col = if (ref != null) colIndex(ref) else col
                        type = p.getAttributeValue(null, "t").orEmpty()
                        value = StringBuilder()
                    }
                    "v" -> inV = true
                    "t" -> if (inCell) inIsT = true
                }
                XmlPullParser.TEXT -> if (inV || inIsT) value.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "v" -> inV = false
                    "t" -> inIsT = false
                    "c" -> {
                        inCell = false
                        if (rowIdx >= 0 && col < MAX_COLS) {
                            val raw = value.toString()
                            val text = when (type) {
                                "s" -> raw.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                                "b" -> if (raw == "1") "TRUE" else "FALSE"
                                "n", "" -> raw.toDoubleOrNull()?.let { fmt(it) } ?: raw
                                else -> raw
                            }
                            val row = ensureRow(rowIdx)
                            while (row.size <= col) row.add("")
                            row[col] = text
                        }
                        col++
                    }
                }
            }
            ev = p.next()
        }
        return rows.map { it.toList() }
    }

    // ---------------------------------------------------------------- PPTX

    fun readPptx(file: File): List<PreviewSlide> {
        ZipFile(file).use { zip ->
            fun bytes(name: String): ByteArray? = zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
            val rels = bytes("ppt/_rels/presentation.xml.rels")?.let { parseRels(it) } ?: emptyMap()
            val order = ArrayList<String>()
            bytes("ppt/presentation.xml")?.let { data ->
                val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                p.setInput(ByteArrayInputStream(data), null)
                var ev = p.eventType
                while (ev != XmlPullParser.END_DOCUMENT) {
                    if (ev == XmlPullParser.START_TAG && p.name == "sldId") {
                        for (i in 0 until p.attributeCount) if (p.getAttributeName(i) == "id" && p.getAttributePrefix(i) == "r") {
                            rels[p.getAttributeValue(i)]?.let { order += "ppt/" + it.removePrefix("/").removePrefix("ppt/") }
                        }
                    }
                    ev = p.next()
                }
            }
            if (order.isEmpty()) {
                zip.entries().toList().map { it.name }.filter { Regex("ppt/slides/slide\\d+\\.xml").matches(it) }
                    .sortedBy { Regex("\\d+").find(it.substringAfterLast('/'))?.value?.toIntOrNull() ?: 0 }.forEach { order += it }
            }
            return order.mapNotNull { path ->
                val data = bytes(path) ?: return@mapNotNull null
                val slideRels = bytes(path.substringBeforeLast('/') + "/_rels/" + path.substringAfterLast('/') + ".rels")?.let { parseRels(it) } ?: emptyMap()
                parseSlide(data, slideRels, path) { bytes(it) }
            }
        }
    }

    private fun parseSlide(data: ByteArray, rels: Map<String, String>, slidePath: String, read: (String) -> ByteArray?): PreviewSlide {
        var title = ""
        val lines = ArrayList<String>()
        val images = ArrayList<ByteArray>()
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        p.setInput(ByteArrayInputStream(data), null)
        var isTitleShape = false
        var para = StringBuilder()
        var inT = false
        var inSp = false
        val shapeParas = ArrayList<String>()
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "sp" -> { inSp = true; isTitleShape = false; shapeParas.clear() }
                    "ph" -> if (inSp) { val t = p.getAttributeValue(null, "type").orEmpty(); if (t == "title" || t == "ctrTitle") isTitleShape = true }
                    "p" -> para = StringBuilder()
                    "t" -> inT = true
                    "br" -> para.append('\n')
                    "blip" -> {
                        if (images.size < 3) {
                            var rid = ""
                            for (i in 0 until p.attributeCount) if (p.getAttributeName(i) == "embed") rid = p.getAttributeValue(i)
                            val target = rels[rid]
                            if (target != null) {
                                val full = java.io.File("/" + slidePath.substringBeforeLast('/') + "/" + target).normalize().path.trimStart('/')
                                read(full)?.takeIf { it.size < 6_000_000 }?.let { images += it }
                            }
                        }
                    }
                }
                XmlPullParser.TEXT -> if (inT) para.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "t" -> inT = false
                    "p" -> if (para.isNotBlank()) { if (inSp) shapeParas += para.toString().trim() else lines += para.toString().trim() }
                    "sp" -> {
                        if (isTitleShape && title.isEmpty()) title = shapeParas.joinToString(" ") else lines += shapeParas
                        inSp = false
                        shapeParas.clear()
                    }
                }
            }
            ev = p.next()
        }
        return PreviewSlide(title, lines, images)
    }

    // ---------------------------------------------------------------- legacy binary Office (CFB container)

    private class Cfb(private val b: ByteArray) {
        private val sectorSize: Int
        private val miniSize: Int
        private val miniCutoff: Int
        private val fat: IntArray
        private val miniFat: IntArray
        private val dir = ArrayList<Entry>()
        private var miniStream = ByteArray(0)

        class Entry(val name: String, val type: Int, val start: Int, val size: Long)

        private fun u16(o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
        private fun u32(o: Int) = u16(o) or (u16(o + 2) shl 16)
        private fun off(sector: Int) = (sector + 1).toLong() * sectorSize

        init {
            require(b.size > 512 && u32(0) == 0xE011CFD0.toInt()) { "Not a legacy Office file." }
            sectorSize = 1 shl u16(0x1E)
            miniSize = 1 shl u16(0x20)
            miniCutoff = u32(0x38)
            val fatSectors = ArrayList<Int>()
            for (i in 0 until 109) { val s = u32(0x4C + i * 4); if (s >= 0) fatSectors += s }
            var difat = u32(0x44)
            var guard = 0
            while (difat >= 0 && guard++ < 1000) {
                val base = off(difat).toInt()
                if (base + sectorSize > b.size) break
                for (i in 0 until sectorSize / 4 - 1) { val s = u32(base + i * 4); if (s >= 0) fatSectors += s }
                difat = u32(base + sectorSize - 4)
            }
            val fatList = ArrayList<Int>()
            for (s in fatSectors) {
                val base = off(s).toInt()
                if (base < 0 || base + sectorSize > b.size) continue
                for (i in 0 until sectorSize / 4) fatList += u32(base + i * 4)
            }
            fat = fatList.toIntArray()
            val dirBytes = chain(u32(0x30))
            var o = 0
            while (o + 128 <= dirBytes.size) {
                val nameLen = ((dirBytes[o + 0x40].toInt() and 0xFF) or ((dirBytes[o + 0x41].toInt() and 0xFF) shl 8)).coerceIn(0, 64)
                val name = if (nameLen >= 2) String(dirBytes, o, nameLen - 2, Charsets.UTF_16LE) else ""
                val type = dirBytes[o + 0x42].toInt()
                val start = (dirBytes[o + 0x74].toInt() and 0xFF) or ((dirBytes[o + 0x75].toInt() and 0xFF) shl 8) or
                    ((dirBytes[o + 0x76].toInt() and 0xFF) shl 16) or ((dirBytes[o + 0x77].toInt() and 0xFF) shl 24)
                val size = ((dirBytes[o + 0x78].toLong() and 0xFF) or ((dirBytes[o + 0x79].toLong() and 0xFF) shl 8) or
                    ((dirBytes[o + 0x7A].toLong() and 0xFF) shl 16) or ((dirBytes[o + 0x7B].toLong() and 0xFF) shl 24))
                dir += Entry(name, type, start, size)
                o += 128
            }
            miniFat = run {
                val mb = chain(u32(0x3C))
                IntArray(mb.size / 4) { i -> (mb[i * 4].toInt() and 0xFF) or ((mb[i * 4 + 1].toInt() and 0xFF) shl 8) or ((mb[i * 4 + 2].toInt() and 0xFF) shl 16) or ((mb[i * 4 + 3].toInt() and 0xFF) shl 24) }
            }
            dir.firstOrNull { it.type == 5 }?.let { miniStream = chain(it.start, it.size) }
        }

        private fun chain(start: Int, limit: Long = Long.MAX_VALUE): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var s = start
            var guard = 0
            while (s >= 0 && s < fat.size && guard++ < 5_000_000 && out.size() < limit) {
                val o = off(s)
                if (o + sectorSize > b.size) break
                out.write(b, o.toInt(), sectorSize)
                s = fat[s]
            }
            val all = out.toByteArray()
            return if (limit < all.size) all.copyOf(limit.toInt()) else all
        }

        fun stream(vararg names: String): ByteArray? {
            val e = dir.firstOrNull { it.type == 2 && names.any { n -> n.equals(it.name, ignoreCase = true) } } ?: return null
            if (e.size >= miniCutoff) return chain(e.start, e.size)
            val out = java.io.ByteArrayOutputStream()
            var s = e.start
            var guard = 0
            while (s >= 0 && s < miniFat.size && guard++ < 1_000_000 && out.size() < e.size) {
                val o = s * miniSize
                if (o + miniSize > miniStream.size) break
                out.write(miniStream, o, miniSize)
                s = miniFat[s]
            }
            val all = out.toByteArray()
            return if (e.size < all.size) all.copyOf(e.size.toInt()) else all
        }
    }

    // ---- .xls (BIFF8)

    fun readXls(file: File): List<PreviewSheet> {
        val cfb = Cfb(file.readBytes())
        val wb = cfb.stream("Workbook", "Book") ?: error("This .xls has no readable workbook.")
        fun u16(o: Int) = (wb[o].toInt() and 0xFF) or ((wb[o + 1].toInt() and 0xFF) shl 8)
        fun u32(o: Int) = u16(o) or (u16(o + 2) shl 16)

        val sheetNames = ArrayList<Pair<String, Int>>()
        val sstChunks = ArrayList<ByteArray>()
        var pos = 0
        var sstOpen = false
        while (pos + 4 <= wb.size) {
            val id = u16(pos); val len = u16(pos + 2)
            if (pos + 4 + len > wb.size) break
            val data = wb.copyOfRange(pos + 4, pos + 4 + len)
            when (id) {
                0x0085 -> if (len >= 8) {
                    val nChars = data[6].toInt() and 0xFF
                    val flags = data[7].toInt() and 0xFF
                    val nameBytes = if (flags and 1 != 0) nChars * 2 else nChars
                    val avail = minOf(nameBytes, len - 8)
                    val name = String(data, 8, avail, if (flags and 1 != 0) Charsets.UTF_16LE else Charsets.ISO_8859_1)
                    val type = data[5].toInt() and 0xFF
                    if (type == 0) sheetNames += name to ((data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8) or ((data[2].toInt() and 0xFF) shl 16) or ((data[3].toInt() and 0xFF) shl 24))
                }
                0x00FC -> { sstChunks.clear(); sstChunks += data; sstOpen = true }
                0x003C -> if (sstOpen) sstChunks += data
                else -> if (id != 0x00FC) sstOpen = false
            }
            pos += 4 + len
        }
        val sst = parseSst(sstChunks)

        return sheetNames.mapNotNull { (name, offset) ->
            if (offset < 0 || offset >= wb.size) return@mapNotNull null
            val grid = HashMap<Long, String>()
            var maxRow = -1
            var maxCol = -1
            var p = offset
            var depth = 0
            var pendingFormula = -1L
            fun put(r: Int, c: Int, v: String) {
                if (r >= MAX_ROWS || c >= MAX_COLS) return
                grid[r.toLong() * 100 + c] = v
                if (r > maxRow) maxRow = r
                if (c > maxCol) maxCol = c
            }
            while (p + 4 <= wb.size) {
                val id = u16(p); val len = u16(p + 2)
                val d = p + 4
                if (d + len > wb.size) break
                when (id) {
                    0x0809 -> depth++
                    0x000A -> { depth--; if (depth <= 0) break }
                    0x00FD -> if (len >= 10) put(u16(d), u16(d + 2), sst.getOrNull(u32(d + 6)).orEmpty())
                    0x0203 -> if (len >= 14) put(u16(d), u16(d + 2), fmt(java.lang.Double.longBitsToDouble(java.nio.ByteBuffer.wrap(wb, d + 6, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long)))
                    0x027E -> if (len >= 10) put(u16(d), u16(d + 2), fmt(rk(u32(d + 6))))
                    0x00BD -> if (len >= 6) {
                        val r = u16(d); val first = u16(d + 2)
                        val n = (len - 6) / 6
                        for (i in 0 until n) put(r, first + i, fmt(rk(u32(d + 4 + i * 6 + 2))))
                    }
                    0x0204 -> if (len >= 9) {
                        val n = u16(d + 6); val fl = wb[d + 8].toInt() and 0xFF
                        val bytes = if (fl and 1 != 0) n * 2 else n
                        val avail = minOf(bytes, len - 9)
                        put(u16(d), u16(d + 2), String(wb, d + 9, avail, if (fl and 1 != 0) Charsets.UTF_16LE else Charsets.ISO_8859_1))
                    }
                    0x0006 -> if (len >= 14) {
                        val r = u16(d); val c = u16(d + 2)
                        if ((wb[d + 12].toInt() and 0xFF) == 0xFF && (wb[d + 13].toInt() and 0xFF) == 0xFF) {
                            if ((wb[d + 6].toInt() and 0xFF) == 0) pendingFormula = r.toLong() * 100000 + c
                            else if ((wb[d + 6].toInt() and 0xFF) == 1) put(r, c, if (wb[d + 8].toInt() != 0) "TRUE" else "FALSE")
                        } else put(r, c, fmt(java.lang.Double.longBitsToDouble(java.nio.ByteBuffer.wrap(wb, d + 6, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).long)))
                    }
                    0x0207 -> if (pendingFormula >= 0 && len >= 3) {
                        val n = u16(d); val fl = wb[d + 2].toInt() and 0xFF
                        val bytes = if (fl and 1 != 0) n * 2 else n
                        val avail = minOf(bytes, len - 3)
                        put((pendingFormula / 100000).toInt(), (pendingFormula % 100000).toInt(), String(wb, d + 3, avail, if (fl and 1 != 0) Charsets.UTF_16LE else Charsets.ISO_8859_1))
                        pendingFormula = -1L
                    }
                }
                p = d + len
            }
            val rows = (0..maxRow).map { r -> (0..maxCol).map { c -> grid[r.toLong() * 100 + c].orEmpty() } }
            PreviewSheet(name, rows)
        }
    }

    private fun rk(v: Int): Double {
        val num = if (v and 2 != 0) (v shr 2).toDouble() else java.lang.Double.longBitsToDouble((v.toLong() and 0xFFFFFFFCL) shl 32)
        return if (v and 1 != 0) num / 100.0 else num
    }

    private fun parseSst(chunks: List<ByteArray>): List<String> {
        if (chunks.isEmpty()) return emptyList()
        var ci = 0
        var pos = 8 // total + unique counts
        val unique = ((chunks[0][4].toInt() and 0xFF) or ((chunks[0][5].toInt() and 0xFF) shl 8) or ((chunks[0][6].toInt() and 0xFF) shl 16) or ((chunks[0][7].toInt() and 0xFF) shl 24)).coerceIn(0, 2_000_000)
        val out = ArrayList<String>(unique.coerceAtMost(100_000))
        fun cur() = chunks[ci]
        fun byte(): Int {
            while (ci < chunks.size && pos >= chunks[ci].size) { ci++; pos = 0 }
            if (ci >= chunks.size) return 0
            return chunks[ci][pos++].toInt() and 0xFF
        }
        fun skip(n: Int) { var left = n; while (left > 0 && ci < chunks.size) { val take = minOf(left, cur().size - pos); if (take <= 0) { ci++; pos = 0; continue }; pos += take; left -= take } }
        for (i in 0 until unique) {
            if (ci >= chunks.size || (ci == chunks.size - 1 && pos >= cur().size)) break
            val count = byte() or (byte() shl 8)
            val flags = byte()
            val runs = if (flags and 8 != 0) byte() or (byte() shl 8) else 0
            val ext = if (flags and 4 != 0) byte() or (byte() shl 8) or (byte() shl 16) or (byte() shl 24) else 0
            var high = flags and 1 != 0
            val sb = StringBuilder()
            var remaining = count
            while (remaining > 0 && ci < chunks.size) {
                if (pos >= cur().size) { ci++; pos = 0; if (ci >= chunks.size) break; high = (cur()[pos++].toInt() and 1) != 0 }
                val avail = (cur().size - pos) / (if (high) 2 else 1)
                if (avail <= 0) { ci++; pos = 0; if (ci >= chunks.size) break; high = (cur()[pos++].toInt() and 1) != 0; continue }
                val take = minOf(remaining, avail)
                if (high) { sb.append(String(cur(), pos, take * 2, Charsets.UTF_16LE)); pos += take * 2 }
                else { sb.append(String(cur(), pos, take, Charsets.ISO_8859_1)); pos += take }
                remaining -= take
            }
            skip(runs * 4 + ext)
            out += sb.toString()
        }
        return out
    }

    // ---- .ppt (PowerPoint 97-2003): the text of every slide

    fun readPpt(file: File): List<PreviewSlide> {
        val cfb = Cfb(file.readBytes())
        val doc = cfb.stream("PowerPoint Document") ?: error("This .ppt has no readable slides.")
        val slides = ArrayList<MutableList<String>>()
        fun u16(o: Int) = (doc[o].toInt() and 0xFF) or ((doc[o + 1].toInt() and 0xFF) shl 8)
        fun u32(o: Int) = u16(o) or (u16(o + 2) shl 16)
        fun walk(start: Int, end: Int, slideList: Boolean) {
            var p = start
            while (p + 8 <= end) {
                val verInst = u16(p); val type = u16(p + 2); val len = u32(p + 4)
                val body = p + 8
                if (len < 0 || body + len > end) return
                val ver = verInst and 0xF
                val inst = verInst shr 4
                if (ver == 0xF) {
                    walk(body, body + len, slideList = (type == 0x0FF0 && inst == 0))
                } else if (slideList) {
                    when (type) {
                        0x03F3 -> slides += ArrayList<String>()
                        0x0FA0 -> if (slides.isNotEmpty()) slides.last() += String(doc, body, len and 1.inv(), Charsets.UTF_16LE)
                        0x0FA8 -> if (slides.isNotEmpty()) slides.last() += String(doc, body, len, Charsets.ISO_8859_1)
                    }
                }
                p = body + len
            }
        }
        walk(0, doc.size, false)
        return slides.map { texts ->
            val parts = texts.flatMap { it.replace('\r', '\n').split('\n') }.map { it.trim() }.filter { it.isNotEmpty() }
            PreviewSlide(parts.firstOrNull().orEmpty(), parts.drop(1), emptyList())
        }
    }
}
