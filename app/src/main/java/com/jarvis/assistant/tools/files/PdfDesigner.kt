package com.jarvis.assistant.tools.files

import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Writes the [PdfLayout] pages as a real PDF using the standard Times, Helvetica and Courier fonts (WinAnsi).
 * Pure Kotlin, so it runs and can be tested anywhere.
 */
internal object PdfDesigner {
    private val ansi = charset("windows-1252")
    private val replacements = mapOf('₹' to "Rs ", '→' to "->", '←' to "<-", '✓' to "-", '✔' to "-", '◆' to "•", '●' to "•", '−' to "-", '‑' to "-", '\u202F' to " ", '\u2009' to " ")

    /** Text the built-in fonts can draw, and whether anything had to be dropped. */
    fun latin(s: String): Pair<String, Boolean> {
        var lost = false
        val encoder = ansi.newEncoder()
        val out = StringBuilder()
        for (c in s) {
            val r = replacements[c]
            when {
                r != null -> out.append(r)
                c.code < 128 || encoder.canEncode(c) -> out.append(c)
                else -> { out.append('?'); lost = true }
            }
        }
        return out.toString() to lost
    }

    private val measure = Measure { text, face, size ->
        if (face.mono) text.length * 0.6 * size else {
            val table = when {
                !face.serif -> if (face.bold) PdfMetrics.HELV_B else PdfMetrics.HELV
                face.bold -> if (face.italic) PdfMetrics.TIMES_BI else PdfMetrics.TIMES_B
                face.italic -> PdfMetrics.TIMES_I
                else -> PdfMetrics.TIMES
            }
            var total = 0
            for (byte in text.toByteArray(ansi)) {
                val code = byte.toInt() and 0xFF
                total += if (code >= 32) table[code - 32] else 0
            }
            total * size / 1000.0
        }
    }

    private val fonts = mapOf(
        Face.SANS to "Helvetica", Face.SANS_B to "Helvetica-Bold", Face.SANS_I to "Helvetica-Oblique", Face.SANS_BI to "Helvetica-BoldOblique",
        Face.SERIF to "Times-Roman", Face.SERIF_B to "Times-Bold", Face.SERIF_I to "Times-Italic", Face.SERIF_BI to "Times-BoldItalic",
        Face.MONO to "Courier"
    )

    fun render(content: String, images: Map<String, DocImage> = emptyMap()): Pair<ByteArray, Boolean> {
        // Picture sources are looked up exactly as written, so they are not converted with the words.
        val sources = DocImages.references(content)
        val (safe, lost) = latin(content)
        val keyed = HashMap<String, DocImage>()
        sources.forEach { ref -> images[ref]?.let { keyed[latin(ref).first] = it } }
        val pages = PdfLayout(PdfSpec.parse(safe), keyed, measure).pages()
        return assemble(pages, keyed) to lost
    }

    private fun f(v: Double) = String.format(Locale.US, "%.2f", v)
    private fun rgb(hex: String) = (0..2).joinToString(" ") { String.format(Locale.US, "%.3f", hex.substring(it * 2, it * 2 + 2).toInt(16) / 255.0) }
    private fun escape(s: String) = s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)").replace("\r", " ").replace("\n", " ")
    private fun up(y: Double) = PdfLayout.H - y

    private fun stream(ops: List<Op>, images: Map<String, DocImage>, used: Map<String, Int>): String {
        val out = StringBuilder()
        for (op in ops) when (op) {
            is Op.Rect -> if (op.w > 0 && op.h > 0) out.append("${rgb(op.color)} rg ${f(op.x)} ${f(up(op.y + op.h))} ${f(op.w)} ${f(op.h)} re f\n")
            is Op.Stroke -> out.append("q ${rgb(op.color)} RG ${f(op.width)} w ${if (op.dashed) "[4 3] 0 d " else ""}${f(op.x)} ${f(up(op.y + op.h))} ${f(op.w)} ${f(op.h)} re S Q\n")
            is Op.Shape -> {
                out.append("${rgb(op.color)} rg ")
                op.points.forEachIndexed { i, (x, y) -> out.append("${f(x)} ${f(up(y))} ${if (i == 0) "m" else "l"} ") }
                out.append("h f\n")
            }
            is Op.Text -> {
                // One text object per line: the fonts advance naturally from run to run.
                out.append("BT ${f(op.spacing)} Tc 1 0 0 1 ${f(op.x)} ${f(up(op.y))} Tm")
                for (run in op.runs) out.append(" /F${run.face.ordinal + 1} ${f(op.size)} Tf ${rgb(run.color)} rg (${escape(run.text)}) Tj")
                out.append(" ET\n")
            }
            is Op.Picture -> {
                val image = images[op.source] ?: continue
                val index = used[op.source] ?: continue
                val scale = maxOf(op.w / image.width, op.h / image.height)
                val w = image.width * scale
                val h = image.height * scale
                out.append("q ${f(op.x)} ${f(up(op.y + op.h))} ${f(op.w)} ${f(op.h)} re W n ")
                out.append("${f(w)} 0 0 ${f(h)} ${f(op.x - (w - op.w) / 2)} ${f(up(op.y + op.h) - (h - op.h) / 2)} cm /Im$index Do Q\n")
            }
            is Op.Watermark -> {
                val size = 46.0
                val width = measure.width(op.text, Face.SANS_B, size)
                val c = 0.7071
                out.append("q /Faint gs BT /F2 ${f(size)} Tf ${rgb(op.color)} rg ${f(c)} ${f(c)} ${f(-c)} ${f(c)} ")
                out.append("${f(PdfLayout.W / 2 - c * width / 2)} ${f(PdfLayout.H / 2 - c * width / 2)} Tm (${escape(op.text)}) Tj ET Q\n")
            }
            is Op.Link -> Unit
        }
        return out.toString()
    }

    private fun assemble(pages: List<List<Op>>, images: Map<String, DocImage>): ByteArray {
        val used = LinkedHashMap<String, Int>()
        pages.forEach { page -> page.forEach { if (it is Op.Picture && images[it.source] != null) used.getOrPut(it.source) { used.size + 1 } } }
        val out = ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        fun w(s: String) = out.write(s.toByteArray(ansi))
        fun obj(n: Int, body: String) { offsets.add(out.size()); w("$n 0 obj\n$body\nendobj\n") }
        fun data(n: Int, dict: String, bytes: ByteArray) {
            offsets.add(out.size()); w("$n 0 obj\n<< $dict /Length ${bytes.size} >>\nstream\n"); out.write(bytes); w("\nendstream\nendobj\n")
        }
        val faces = Face.entries
        val firstFont = 3
        val faint = firstFont + faces.size
        val firstImage = faint + 1
        val firstPage = firstImage + used.size
        val links = pages.map { page -> page.filterIsInstance<Op.Link>() }
        var annotation = firstPage + pages.size * 2
        val annotations = links.map { list -> list.map { annotation++ } }

        w("%PDF-1.4\n")
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
        obj(2, "<< /Type /Pages /Kids [${pages.indices.joinToString(" ") { "${firstPage + it * 2} 0 R" }}] /Count ${pages.size} >>")
        faces.forEachIndexed { i, face -> obj(firstFont + i, "<< /Type /Font /Subtype /Type1 /BaseFont /${fonts.getValue(face)} /Encoding /WinAnsiEncoding >>") }
        obj(faint, "<< /Type /ExtGState /ca 0.13 /CA 0.13 >>")
        used.keys.forEachIndexed { i, source ->
            val p = images.getValue(source)
            data(firstImage + i, "/Type /XObject /Subtype /Image /Width ${p.width} /Height ${p.height} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode", p.jpeg)
        }
        val fontRefs = faces.indices.joinToString(" ") { "/F${it + 1} ${firstFont + it} 0 R" }
        val imageRefs = if (used.isEmpty()) "" else " /XObject << " + used.values.joinToString(" ") { "/Im$it ${firstImage + it - 1} 0 R" } + " >>"
        pages.forEachIndexed { i, ops ->
            val n = firstPage + i * 2
            val annots = if (annotations[i].isEmpty()) "" else " /Annots [${annotations[i].joinToString(" ") { "$it 0 R" }}]"
            obj(n, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << $fontRefs >> /ExtGState << /Faint $faint 0 R >>$imageRefs >> /Contents ${n + 1} 0 R$annots >>")
            data(n + 1, "", stream(ops, images, used).toByteArray(ansi))
        }
        links.forEachIndexed { i, list ->
            list.forEachIndexed { k, link ->
                val box = "${f(link.x)} ${f(up(link.y + link.h))} ${f(link.x + link.w)} ${f(up(link.y))}"
                val target = if (link.url != null) "/A << /S /URI /URI (${escape(link.url)}) >>" else "/Dest [${firstPage + link.page * 2} 0 R /Fit]"
                obj(annotations[i][k], "<< /Type /Annot /Subtype /Link /Rect [$box] /Border [0 0 0] $target >>")
            }
        }
        val xref = out.size()
        w("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { w(String.format(Locale.US, "%010d 00000 n \n", it)) }
        w("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }
}
