package com.jarvis.assistant.tools.files

import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Lays markdown out as a designed A4 PDF: a title band, accent headings, wrapped paragraphs, bullets, callouts,
 * code panels, shaded tables and page numbers. Pure Kotlin with the built-in Helvetica fonts (Latin-1).
 */
internal object PdfDesigner {
    private const val W = 595.0
    private const val H = 842.0
    private const val M = 54.0
    private const val TEXT_W = W - 2 * M
    private const val BOTTOM = 64.0

    private const val INK = "0.13 0.15 0.20"
    private const val MUTED = "0.42 0.45 0.52"
    private const val WHITE = "1 1 1"

    private fun rgb(hex: String) = (0..2).joinToString(" ") { String.format(Locale.US, "%.3f", hex.substring(it * 2, it * 2 + 2).toInt(16) / 255.0) }

    private class Palette(t: DocTheme) {
        val night = rgb(t.night); val accent = rgb(t.accent); val accent2 = rgb(t.accent2)
        val tint = rgb(t.tint); val line = rgb(t.line); val soft = rgb(t.soft); val cover = t.cover
    }

    private const val REGULAR = "F1"
    private const val BOLD = "F2"
    private const val MONO = "F3"

    /** Helvetica advance widths (per 1000) for characters 32..126. */
    private val widths = intArrayOf(
        278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
        1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778,
        667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
        333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556,
        556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584
    )

    private val replacements = mapOf(
        '‘' to "'", '’' to "'", '“' to "\"", '”' to "\"", '–' to "-", '—' to "-",
        '•' to "-", '…' to "...", '₹' to "Rs ", '€' to "EUR ", '→' to "->", '✓' to "-", ' ' to " "
    )

    /** Text the built-in fonts can draw, and whether anything had to be dropped. */
    fun latin(s: String): Pair<String, Boolean> {
        var lost = false
        val out = StringBuilder()
        for (c in s) {
            val r = replacements[c]
            when {
                r != null -> out.append(r)
                c.code <= 255 -> out.append(c)
                else -> { out.append('?'); lost = true }
            }
        }
        return out.toString() to lost
    }

    private fun width(s: String, font: String, size: Double): Double {
        if (font == MONO) return s.length * 0.6 * size
        var total = 0
        for (c in s) total += if (c.code in 32..126) widths[c.code - 32] else 556
        return total * size / 1000.0 * (if (font == BOLD) 1.07 else 1.0)
    }

    private fun wrap(text: String, font: String, size: Double, max: Double): List<String> {
        val lines = ArrayList<String>()
        var line = ""
        for (word in text.split(' ').filter { it.isNotEmpty() }) {
            var w = word
            val candidate = if (line.isEmpty()) w else "$line $w"
            if (width(candidate, font, size) <= max) { line = candidate; continue }
            if (line.isNotEmpty()) lines += line
            while (width(w, font, size) > max && w.length > 1) {
                var cut = w.length - 1
                while (cut > 1 && width(w.substring(0, cut), font, size) > max) cut--
                lines += w.substring(0, cut)
                w = w.substring(cut)
            }
            line = w
        }
        if (line.isNotEmpty()) lines += line
        return lines.ifEmpty { listOf("") }
    }

    private class Canvas(val c: Palette, val images: Map<String, DocImage>) {
        val used = LinkedHashMap<String, Int>()
        val pages = ArrayList<StringBuilder>()
        var y = 0.0
        init { newPage() }
        fun newPage() { pages += StringBuilder(); y = H - M }
        fun room(h: Double) { if (y - h < BOTTOM) newPage() }
        private fun f(v: Double) = String.format(Locale.US, "%.2f", v)
        fun rect(x: Double, yy: Double, w: Double, h: Double, color: String) {
            pages.last().append("$color rg ${f(x)} ${f(yy)} ${f(w)} ${f(h)} re f\n")
        }
        fun text(s: String, x: Double, yy: Double, font: String, size: Double, color: String) {
            val safe = s.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
            pages.last().append("BT /$font ${f(size)} Tf $color rg 1 0 0 1 ${f(x)} ${f(yy)} Tm ($safe) Tj ET\n")
        }
    }

    fun render(content: String, images: Map<String, DocImage> = emptyMap()): Pair<ByteArray, Boolean> {
        val (theme, body) = DocTheme.of(content)
        // Picture sources are looked up exactly as written, so they are not converted with the words.
        val sources = DocImages.references(body)
        val (safe, lost) = latin(body)
        var blocks = RichText.parse(safe)
        val keyed = HashMap<String, DocImage>()
        sources.forEach { ref -> images[ref]?.let { keyed[latin(ref).first] = it } }
        val c = Canvas(Palette(theme), keyed)
        val first = blocks.firstOrNull()
        if (first is Block.Heading && first.level == 1) {
            cover(c, first.text, (blocks.getOrNull(1) as? Block.Quote)?.text)
            blocks = blocks.drop(if (blocks.getOrNull(1) is Block.Quote) 2 else 1)
        }
        for (b in blocks) draw(c, b)
        c.pages.forEachIndexed { i, _ -> footer(c.c, c.pages[i], i + 1, c.pages.size) }
        return assemble(c) to lost
    }

    private fun cover(c: Canvas, title: String, subtitle: String?) {
        val p = c.c
        val indent = if (p.cover == 1) 26.0 else 0.0
        val titleLines = wrap(title, BOLD, 27.0, TEXT_W - indent)
        val subLines = subtitle?.let { wrap(it, REGULAR, 12.0, TEXT_W - indent) }.orEmpty()
        val h = 96.0 + titleLines.size * 33.0 + subLines.size * 17.0
        when (p.cover) {
            // A full colour band with a double rule.
            0 -> {
                c.rect(0.0, H - h, W, h, p.night)
                c.rect(0.0, H - h - 4.0, W, 4.0, p.accent)
                c.rect(W - 150.0, H - 58.0, 96.0, 7.0, p.accent2)
                c.rect(W - 110.0, H - 76.0, 56.0, 7.0, p.accent)
            }
            // A tinted page head with a tall side bar.
            1 -> {
                c.rect(0.0, H - h, W, h, p.tint)
                c.rect(0.0, H - h, 18.0, h, p.accent)
                c.rect(18.0, H - h, 6.0, h, p.accent2)
            }
            // Stacked colour blocks.
            else -> {
                c.rect(0.0, H - h, W, h, p.night)
                c.rect(0.0, H - h - 10.0, W * 0.62, 10.0, p.accent)
                c.rect(W * 0.62, H - h - 10.0, W * 0.38, 10.0, p.accent2)
                c.rect(W - 104.0, H - 104.0, 104.0, 104.0, p.accent)
                c.rect(W - 156.0, H - 52.0, 52.0, 52.0, p.accent2)
            }
        }
        val x = M + indent
        c.rect(x, H - 48.0, 42.0, 4.0, if (p.cover == 1) p.accent else p.accent2)
        var y = H - 94.0
        titleLines.forEach { c.text(it, x, y, BOLD, 27.0, if (p.cover == 1) p.night else WHITE); y -= 33.0 }
        subLines.forEach { c.text(it, x, y + 6.0, REGULAR, 12.0, if (p.cover == 1) MUTED else p.soft); y -= 17.0 }
        c.y = H - h - 38.0
    }

    private fun picture(c: Canvas, b: Block.Image) {
        val image = c.images[b.source] ?: return
        var w = TEXT_W
        var h = w * image.height / image.width
        if (h > 300.0) { h = 300.0; w = h * image.width / image.height }
        val captionH = if (b.caption.isBlank()) 0.0 else 18.0
        c.room(h + captionH + 16.0)
        c.y -= 6.0
        val x = M + (TEXT_W - w) / 2
        c.rect(x - 1.0, c.y - h - 1.0, w + 2.0, h + 2.0, c.c.line)
        val index = c.used.getOrPut(b.source) { c.used.size + 1 }
        c.pages.last().append(String.format(Locale.US, "q %.2f 0 0 %.2f %.2f %.2f cm /Im%d Do Q\n", w, h, x, c.y - h, index))
        c.y -= h + 4.0
        if (captionH > 0) { c.y -= 10.0; c.text(wrap(b.caption, REGULAR, 8.5, TEXT_W).first(), x, c.y, REGULAR, 8.5, MUTED); c.y -= 4.0 }
        c.y -= 12.0
    }

    private fun draw(c: Canvas, b: Block) {
        when (b) {
            is Block.Heading -> {
                val size = when (b.level) { 1 -> 20.0; 2 -> 15.5; else -> 12.5 }
                val lines = wrap(b.text, BOLD, size, TEXT_W)
                // Keep a heading with at least the first lines that follow it.
                c.room(lines.size * size * 1.3 + 70.0)
                c.y -= if (b.level <= 2) 14.0 else 8.0
                lines.forEach { c.y -= size; c.text(it, M, c.y, BOLD, size, if (b.level <= 2) c.c.night else c.c.accent); c.y -= size * 0.3 }
                if (b.level <= 2) { c.rect(M, c.y - 4.0, 34.0, 2.5, c.c.accent); c.rect(M + 37.0, c.y - 4.0, 9.0, 2.5, c.c.accent2); c.y -= 8.0 }
                c.y -= 6.0
            }
            is Block.Paragraph -> {
                wrap(b.text, REGULAR, 10.5, TEXT_W).forEach { c.room(16.0); c.y -= 12.0; c.text(it, M, c.y, REGULAR, 10.5, INK); c.y -= 4.0 }
                c.y -= 7.0
            }
            is Block.Bullet -> {
                val indent = 20.0
                wrap(b.text, REGULAR, 10.5, TEXT_W - indent).forEachIndexed { i, line ->
                    c.room(16.0); c.y -= 12.0
                    if (i == 0) {
                        if (b.marker == null) c.rect(M + 5.0, c.y + 2.0, 4.5, 4.5, c.c.accent) else c.text(b.marker, M + 1.0, c.y, BOLD, 10.0, c.c.accent)
                    }
                    c.text(line, M + indent, c.y, REGULAR, 10.5, INK); c.y -= 4.0
                }
                c.y -= 3.0
            }
            is Block.Quote -> panel(c, wrap(b.text, REGULAR, 11.0, TEXT_W - 34.0), REGULAR, 11.0, true)
            is Block.Code -> panel(c, b.lines.flatMap { l -> l.chunked(((TEXT_W - 34.0) / 5.1).toInt()).ifEmpty { listOf("") } }, MONO, 8.5, false)
            is Block.Table -> table(c, b.rows)
            is Block.Chart -> chart(c, b.title, b.series)
            Block.Rule -> { c.room(20.0); c.y -= 8.0; c.rect(M, c.y, TEXT_W, 0.8, c.c.line); c.y -= 10.0 }
            is Block.Image -> picture(c, b)
        }
    }

    private fun chart(c: Canvas, title: String, series: List<Pair<String, Double>>) {
        val needed = 34.0 + series.size * 22.0
        c.room(needed.coerceAtMost(240.0))
        c.y -= 12.0
        c.text(title, M, c.y, BOLD, 11.5, c.c.night)
        c.y -= 18.0
        val maxVal = series.maxOf { kotlin.math.abs(it.second) }.coerceAtLeast(1.0)
        for ((label, v) in series) {
            c.room(22.0)
            val barW = ((kotlin.math.abs(v) / maxVal) * (TEXT_W - 190.0)).coerceAtLeast(4.0)
            c.text(label.take(22), M, c.y, REGULAR, 9.5, INK)
            c.rect(M + 135.0, c.y - 2.0, barW, 11.0, c.c.accent)
            c.text(v.toString(), M + 142.0 + barW, c.y, REGULAR, 9.0, MUTED)
            c.y -= 20.0
        }
        c.y -= 8.0
    }

    private fun panel(c: Canvas, lines: List<String>, font: String, size: Double, bar: Boolean) {
        var rest = lines
        val step = size + 4.5
        while (rest.isNotEmpty()) {
            c.room(step + 22.0)
            val fit = ((c.y - BOTTOM - 20.0) / step).toInt().coerceAtLeast(1)
            val part = rest.take(fit)
            rest = rest.drop(part.size)
            val h = part.size * step + 14.0
            c.rect(M, c.y - h, TEXT_W, h, c.c.tint)
            if (bar) c.rect(M, c.y - h, 4.0, h, c.c.accent)
            var y = c.y - 7.0
            part.forEach { y -= size; c.text(it, M + 17.0, y, font, size, INK); y -= 4.5 }
            c.y -= h + 12.0
        }
    }

    private fun table(c: Canvas, rows: List<List<String>>) {
        val cols = rows.maxOfOrNull { it.size } ?: return
        // Column widths follow the longest text in each column, within sensible limits.
        val weight = (0 until cols).map { i -> rows.maxOf { it.getOrNull(i)?.length ?: 0 }.coerceIn(6, 40).toDouble() }
        val colW = weight.map { it / weight.sum() * TEXT_W }
        c.y -= 4.0
        fun lay(r: Int): Pair<List<List<String>>, Double> {
            val font = if (r == 0) BOLD else REGULAR
            val cells = (0 until cols).map { wrap(rows[r].getOrNull(it).orEmpty(), font, 9.5, colW[it] - 14.0) }
            return cells to cells.maxOf { it.size } * 13.0 + 10.0
        }
        fun paint(r: Int) {
            val (cells, h) = lay(r)
            if (r == 0) c.rect(M, c.y - h, TEXT_W, h, c.c.night) else if (r % 2 == 0) c.rect(M, c.y - h, TEXT_W, h, c.c.tint)
            var x = M
            cells.forEachIndexed { i, ls ->
                var y = c.y - 15.0
                ls.forEach { c.text(it, x + 7.0, y, if (r == 0) BOLD else REGULAR, 9.5, if (r == 0) WHITE else INK); y -= 13.0 }
                x += colW[i]
            }
            c.y -= h
            c.rect(M, c.y, TEXT_W, 0.6, c.c.line)
        }
        for (r in rows.indices) {
            if (c.y - lay(r).second < BOTTOM) { c.newPage(); if (r > 0) paint(0) }
            paint(r)
        }
        c.y -= 14.0
    }

    private fun footer(p: Palette, page: StringBuilder, n: Int, total: Int) {
        page.append("${p.line} rg $M 42 $TEXT_W 0.6 re f\n")
        page.append("${p.accent} rg $M 42 34 2 re f\n")
        page.append("BT /$REGULAR 8 Tf $MUTED rg 1 0 0 1 ${(W - M - 52).toInt()} 28 Tm (Page $n of $total) Tj ET\n")
    }

    private fun assemble(c: Canvas): ByteArray {
        val pages = c.pages
        val pictures = c.used.keys.map { c.images.getValue(it) }
        val out = ByteArrayOutputStream()
        val offs = ArrayList<Int>()
        fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun obj(n: Int, body: String) { offs.add(out.size()); w("$n 0 obj\n$body\nendobj\n") }
        fun stream(n: Int, dict: String, data: ByteArray) { offs.add(out.size()); w("$n 0 obj\n<< $dict /Length ${data.size} >>\nstream\n"); out.write(data); w("\nendstream\nendobj\n") }
        w("%PDF-1.4\n")
        val firstImage = 6
        val firstPage = firstImage + pictures.size
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
        obj(2, "<< /Type /Pages /Kids [${pages.indices.joinToString(" ") { "${firstPage + it * 2} 0 R" }}] /Count ${pages.size} >>")
        listOf("Helvetica", "Helvetica-Bold", "Courier").forEachIndexed { i, name ->
            obj(3 + i, "<< /Type /Font /Subtype /Type1 /BaseFont /$name /Encoding /WinAnsiEncoding >>")
        }
        pictures.forEachIndexed { i, p ->
            stream(firstImage + i, "/Type /XObject /Subtype /Image /Width ${p.width} /Height ${p.height} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode", p.jpeg)
        }
        val xobjects = if (pictures.isEmpty()) "" else " /XObject << " + pictures.indices.joinToString(" ") { "/Im${it + 1} ${firstImage + it} 0 R" } + " >>"
        pages.forEachIndexed { i, content ->
            val pn = firstPage + i * 2
            obj(pn, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R /F2 4 0 R /F3 5 0 R >>$xobjects >> /Contents ${pn + 1} 0 R >>")
            stream(pn + 1, "", content.toString().toByteArray(Charsets.ISO_8859_1))
        }
        val xref = out.size()
        val total = offs.size + 1
        w("xref\n0 $total\n0000000000 65535 f \n")
        offs.forEach { w(String.format(Locale.US, "%010d 00000 n \n", it)) }
        w("trailer\n<< /Size $total /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }
}
