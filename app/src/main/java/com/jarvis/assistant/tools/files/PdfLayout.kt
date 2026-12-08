package com.jarvis.assistant.tools.files

/**
 * Lays a [PdfSpec] out on A4 pages as drawing instructions. The same layout is written by the built-in PDF writer
 * and by the Android renderer, so every script and every model gets the same design.
 */
internal class PdfLayout(private val spec: PdfSpec, private val images: Map<String, DocImage>, private val measure: Measure) {
    private val s = spec.style
    private val head = if (s.serifHeadings) Face.SERIF_B else Face.SANS_B
    private val pages = ArrayList<ArrayList<Op>>()
    private var y = TOP
    private val sections = ArrayList<Triple<String, Int, Int>>()
    private var coverPages = 0

    private fun add(op: Op) { pages.last().add(op) }
    private fun newPage() { pages.add(ArrayList()); y = TOP }
    private fun fresh() = pages.isNotEmpty() && pages.last().isEmpty()
    private fun breakPage() { if (!fresh()) newPage() }
    private fun room(h: Double) { if (y + h > BOTTOM && !fresh()) newPage() }
    private fun rect(x: Double, top: Double, w: Double, h: Double, color: String) = add(Op.Rect(x, top, w, h, color))
    private fun stroke(x: Double, top: Double, w: Double, h: Double, color: String, width: Double = 1.0, dashed: Boolean = false) =
        add(Op.Stroke(x, top, w, h, color, width, dashed))

    // ---------- Text ----------

    private class Word(val runs: List<Run>, val width: Double, val spaceBefore: Boolean)

    private fun runs(text: String, face: Face, color: String): List<Run> {
        val out = ArrayList<Run>()
        var last = 0
        for (m in inline.findAll(text)) {
            if (m.range.first > last) out += Run(text.substring(last, m.range.first), face, color)
            val g = m.groupValues
            when {
                g[1].isNotEmpty() -> out += Run(g[1], face, s.primary, g[2])
                g[3].isNotEmpty() -> out += runs(g[3], face.with(true, false), color)
                g[4].isNotEmpty() -> out += runs(g[4], face.with(true, false), color)
                g[5].isNotEmpty() -> out += runs(g[5], face.with(false, true), color)
                g[6].isNotEmpty() -> out += Run(g[6], Face.MONO, color)
                else -> {
                    val url = g[7].trimEnd('.', ',', ';', ':', ')')
                    out += Run(url, face, s.primary, url)
                    if (url.length < g[7].length) out += Run(g[7].substring(url.length), face, color)
                }
            }
            last = m.range.last + 1
        }
        if (last < text.length) out += Run(text.substring(last), face, color)
        return out
    }

    private fun wrap(parts: List<Run>, size: Double, max: Double): List<List<Run>> {
        val words = ArrayList<Word>()
        var current = ArrayList<Run>()
        var width = 0.0
        var space = false
        fun end() {
            if (current.isNotEmpty()) { words += Word(current, width, space); current = ArrayList(); width = 0.0; space = false }
        }
        for (run in parts) {
            run.text.split(' ').forEachIndexed { i, piece ->
                if (i > 0) { end(); space = true }
                var rest = piece
                // A word wider than the line (a long address) is cut into pieces that fit.
                while (rest.length > 1 && measure.width(rest, run.face, size) > max) {
                    var cut = rest.length - 1
                    while (cut > 1 && measure.width(rest.substring(0, cut), run.face, size) > max) cut--
                    end()
                    words += Word(listOf(Run(rest.substring(0, cut), run.face, run.color, run.url)), measure.width(rest.substring(0, cut), run.face, size), space)
                    space = false
                    rest = rest.substring(cut)
                }
                if (rest.isNotEmpty()) { current.add(Run(rest, run.face, run.color, run.url)); width += measure.width(rest, run.face, size) }
            }
        }
        end()
        val lines = ArrayList<List<Run>>()
        var line = ArrayList<Run>()
        var used = 0.0
        fun push(r: Run) {
            val prev = line.lastOrNull()
            if (prev != null && prev.face == r.face && prev.color == r.color && prev.url == r.url) line[line.size - 1] = Run(prev.text + r.text, r.face, r.color, r.url)
            else line.add(r)
        }
        for (word in words) {
            val gap = if (line.isEmpty() || !word.spaceBefore) 0.0 else measure.width(" ", word.runs[0].face, size)
            if (line.isNotEmpty() && used + gap + word.width > max) { lines += line; line = ArrayList(); used = 0.0 }
            if (line.isNotEmpty() && word.spaceBefore) {
                val prev = line.last()
                val first = word.runs[0]
                // The space belongs to the link only when both sides are the same link.
                push(Run(" ", prev.face, prev.color, if (prev.url == first.url) prev.url else null))
                used += gap
            }
            word.runs.forEach { push(it) }
            used += word.width
        }
        if (line.isNotEmpty()) lines += line
        return lines.ifEmpty { listOf(emptyList()) }
    }

    private fun lines(text: String, face: Face, size: Double, color: String, max: Double) = wrap(runs(text, face, color), size, max)
    private fun widthOf(line: List<Run>, size: Double) = line.sumOf { measure.width(it.text, it.face, size) }

    private fun put(line: List<Run>, x: Double, baseline: Double, size: Double, spacing: Double = 0.0) {
        if (line.isEmpty()) return
        add(Op.Text(x, baseline, size, line, spacing))
        var at = x
        for (run in line) {
            val w = measure.width(run.text, run.face, size)
            if (run.url != null) { rect(at, baseline + 1.8, w, 0.6, run.color); add(Op.Link(at, baseline - size, w, size + 3.0, run.url)) }
            at += w
        }
    }

    private fun centred(line: List<Run>, baseline: Double, size: Double, left: Double = M, width: Double = TEXT_W) =
        put(line, left + (width - widthOf(line, size)) / 2, baseline, size)

    /** Draws wrapped text that may continue on the next page. */
    private fun flow(text: String, face: Face, size: Double, color: String, x: Double, width: Double, leading: Double) {
        for (line in lines(text, face, size, color, width)) {
            room(leading)
            put(line, x, y + size, size)
            y += leading
        }
    }

    // ---------- Cover ----------

    private fun diamond(cx: Double, cy: Double, r: Double, color: String) =
        add(Op.Shape(listOf(cx to cy - r, cx + r to cy, cx to cy + r, cx - r to cy), color))

    private fun ornaments(left: Double, top: Double, right: Double, bottom: Double) {
        for ((cx, dx) in listOf(left to 1.0, right to -1.0)) for ((cy, dy) in listOf(top to 1.0, bottom to -1.0)) {
            fun bar(a: Double, b: Double, w: Double, h: Double, color: String) =
                rect(if (dx > 0) cx + a else cx - a - w, if (dy > 0) cy + b else cy - b - h, w, h, color)
            bar(6.0, 6.0, 24.0, 1.8, s.primary)
            bar(6.0, 6.0, 1.8, 24.0, s.primary)
            bar(10.0, 10.0, 12.0, 0.8, s.accent)
            bar(10.0, 10.0, 0.8, 12.0, s.accent)
            diamond(cx + dx * 15.0, cy + dy * 15.0, 2.6, s.secondary)
        }
    }

    private fun triangle(a: Pair<Double, Double>, b: Pair<Double, Double>, c: Pair<Double, Double>, color: String) =
        add(Op.Shape(listOf(a, b, c), color))

    private fun cover() {
        newPage()
        coverPages = 1
        val image = spec.hero?.let { images[it.source] }
        // A full-bleed photo cover without a photo, or with a long form to fit, uses the split design instead.
        val layout = if (s.cover == CoverLayout.PHOTO && (image == null || (spec.details?.rows?.size ?: 0) > 4)) CoverLayout.SPLIT else s.cover
        val framed = layout == CoverLayout.FRAME || layout == CoverLayout.DARK
        val leftAligned = layout == CoverLayout.SIDEBAR || layout == CoverLayout.EDITORIAL || layout == CoverLayout.SPLIT
        val left = if (layout == CoverLayout.SIDEBAR) 78.0 else if (layout == CoverLayout.EDITORIAL || layout == CoverLayout.SPLIT) 50.0 else 58.0
        val width = if (layout == CoverLayout.SIDEBAR) W - left - 40.0 else W - 2 * left
        val onDark = layout == CoverLayout.BAND || layout == CoverLayout.DARK || layout == CoverLayout.SPLIT
        val titleColor = if (onDark) "FFFFFF" else s.primary
        val subColor = if (onDark) "ECEAE4" else s.ink

        var titleSize = if (layout == CoverLayout.EDITORIAL || layout == CoverLayout.SPLIT) 42.0 else 34.0
        var titleLines = lines(spec.title, head, titleSize, titleColor, width)
        while (titleLines.size > 2 && titleSize > 20.0) { titleSize -= 2.0; titleLines = lines(spec.title, head, titleSize, titleColor, width) }
        val subLines = if (spec.subtitle.isBlank()) emptyList() else lines(spec.subtitle, if (s.serifHeadings) Face.SERIF_I else Face.SANS_I, 13.5, subColor, width)
        val headHeight = titleLines.size * titleSize * 1.15 + subLines.size * 18.0
        var photoTop = false

        when (layout) {
            CoverLayout.FRAME -> {
                rect(30.0, 30.0, W - 60.0, H - 60.0, s.paper)
                stroke(30.0, 30.0, W - 60.0, H - 60.0, s.primary, 2.0)
                stroke(35.0, 35.0, W - 70.0, H - 70.0, s.accent, 0.7)
                ornaments(36.0, 36.0, W - 36.0, H - 36.0)
                y = 54.0
            }
            CoverLayout.DARK -> {
                rect(0.0, 0.0, W, H, s.primary)
                stroke(28.0, 28.0, W - 56.0, H - 56.0, s.accent, 1.4)
                stroke(34.0, 34.0, W - 68.0, H - 68.0, s.accent, 0.4)
                for (cx in listOf(28.0, W - 28.0)) for (cy in listOf(28.0, H - 28.0)) diamond(cx, cy, 7.0, s.accent)
                y = 62.0
            }
            CoverLayout.BAND -> {
                val band = 112.0 + headHeight
                rect(0.0, 0.0, W, band, s.primary)
                rect(0.0, band, W, 5.0, s.accent)
                rect(W - 96.0, 0.0, 44.0, 7.0, s.accent)
                y = 46.0
            }
            CoverLayout.SIDEBAR -> {
                rect(0.0, 0.0, W, H, s.paper)
                rect(0.0, 0.0, 34.0, H, s.primary)
                rect(34.0, 0.0, 8.0, H, s.accent)
                y = 52.0
            }
            CoverLayout.EDITORIAL -> {
                rect(left, 36.0, width, 7.0, s.primary)
                rect(left, 47.0, width, 1.0, s.primary)
                rect(left, H - 40.0, width, 1.0, s.primary)
                rect(left, H - 36.0, 90.0, 5.0, s.accent)
                y = 66.0
            }
            CoverLayout.GEOMETRIC -> {
                triangle(0.0 to 0.0, 190.0 to 0.0, 0.0 to 150.0, s.primary)
                triangle(0.0 to 0.0, 120.0 to 0.0, 0.0 to 230.0, s.accent)
                triangle(0.0 to 0.0, 66.0 to 0.0, 0.0 to 96.0, s.secondary)
                triangle(W to H, W - 210.0 to H, W to H - 120.0, s.primary)
                triangle(W to H, W - 110.0 to H, W to H - 200.0, s.accent)
                diamond(W - 60.0, 62.0, 18.0, s.tint)
                diamond(W - 92.0, 94.0, 9.0, s.accent)
                y = 62.0
            }
            CoverLayout.PHOTO -> {
                val h = if (spec.details == null) 450.0 else 300.0
                add(Op.Picture(spec.hero!!.source, 0.0, 0.0, W, h))
                rect(0.0, h, W, 7.0, s.accent)
                photoTop = true
                y = h + 28.0
            }
            CoverLayout.SPLIT -> {
                val block = 190.0 + headHeight
                rect(0.0, 0.0, W, block, s.primary)
                rect(0.0, block, W * 0.64, 10.0, s.accent)
                rect(W * 0.64, block, W * 0.36, 10.0, s.secondary)
                diamond(W - 70.0, 70.0, 30.0, s.accent)
                diamond(W - 118.0, 116.0, 14.0, s.secondary)
                y = 96.0
            }
        }

        if (spec.badge.isNotBlank()) {
            var size = 10.0
            val label = spec.badge.uppercase()
            // Corner artwork leaves less room at the top of some covers.
            val most = if (layout == CoverLayout.GEOMETRIC) width - 150.0 else if (layout == CoverLayout.SPLIT) width - 140.0 else width
            while (size > 6.5 && measure.width(label, Face.SANS_B, size) > most - 24.0) size -= 0.5
            val line = lines(label, Face.SANS_B, size, if (layout == CoverLayout.DARK) s.primary else "FFFFFF", most - 24.0).first()
            val w = widthOf(line, size) + 28.0
            val x = if (leftAligned) left else (W - w) / 2
            val fill = if (layout == CoverLayout.BAND || layout == CoverLayout.DARK || layout == CoverLayout.SPLIT) s.accent else s.primary
            rect(x, y, w, 24.0, fill)
            rect(x, y + 24.0, w, 1.6, s.accent)
            put(line, x + 14.0, y + 15.5, size)
            y += 38.0
        } else y += 16.0

        if (layout == CoverLayout.FRAME && s.name in setOf("heritage", "academic")) emblem()
        if (layout == CoverLayout.GEOMETRIC) y = maxOf(y, 168.0)
        if (layout in setOf(CoverLayout.FRAME, CoverLayout.DARK, CoverLayout.SIDEBAR, CoverLayout.EDITORIAL, CoverLayout.GEOMETRIC) && image == null && spec.details == null) y = maxOf(y, 220.0)

        for (line in titleLines) {
            if (leftAligned) put(line, left, y + titleSize, titleSize) else centred(line, y + titleSize, titleSize, left, width)
            y += titleSize * 1.15
        }
        y += 4.0
        for (line in subLines) {
            if (leftAligned) put(line, left, y + 14.0, 13.5) else centred(line, y + 14.0, 13.5, left, width)
            y += 18.0
        }
        y += 12.0
        when (layout) {
            CoverLayout.BAND -> y += 20.0
            CoverLayout.SPLIT -> y = 190.0 + headHeight + 32.0
            CoverLayout.EDITORIAL -> { rect(left, y, 60.0, 5.0, s.accent); y += 22.0 }
            else -> {
                val mid = if (leftAligned) left + 70.0 else W / 2
                rect(mid - 70.0, y, 60.0, 1.0, s.accent)
                rect(mid + 10.0, y, 60.0, 1.0, s.accent)
                diamond(mid, y + 0.5, 4.5, s.accent)
                y += 14.0
            }
        }

        // Height of what comes after the picture decides how tall the picture can be.
        val mottoMain = spec.motto.substringBefore('|').trim()
        val mottoSub = if ('|' in spec.motto) spec.motto.substringAfter('|').trim() else ""
        val mottoLines = if (mottoMain.isBlank()) emptyList() else lines(mottoMain, Face.SERIF_BI, 12.0, s.secondary, width - 30.0)
        val mottoNote = if (mottoSub.isBlank()) emptyList() else lines(mottoSub, Face.SANS, 9.5, s.muted, width - 30.0)
        val mottoHeight = if (mottoLines.isEmpty()) 0.0 else mottoLines.size * 16.0 + mottoNote.size * 13.0 + 26.0
        val rows = spec.details?.rows.orEmpty().take(10)
        val rowHeight = 22.0
        val detailsHeight = if (rows.isEmpty()) 0.0 else rows.size * rowHeight + 46.0
        val stripHeight = if (spec.strip.isBlank()) 0.0 else 28.0
        val limit = if (framed) H - 52.0 else H - 50.0

        if (photoTop) {
            if (spec.strip.isNotBlank()) { strip(left, width); y += 14.0 }
        } else if (spec.hero != null && image != null) {
            val space = limit - y - mottoHeight - detailsHeight - stripHeight - 20.0
            val natural = width * image.height / image.width
            val most = if (rows.isEmpty()) 360.0 else 280.0
            val h = minOf(space, maxOf(natural, if (rows.isEmpty()) 280.0 else 160.0), most)
            if (h >= 80.0) {
                stroke(left, y, width, h + stripHeight + 8.0, s.accent, 0.8)
                add(Op.Picture(spec.hero.source, left + 4.0, y + 4.0, width - 8.0, h))
                y += h + 6.0
                strip(left + 4.0, width - 8.0)
                y += if (stripHeight > 0) 12.0 else 14.0
            }
        } else if (spec.strip.isNotBlank()) { strip(left, width); y += 14.0 }

        if (mottoLines.isNotEmpty()) {
            val h = mottoHeight - 10.0
            rect(left, y, width, h, "FFFFFF")
            rect(left, y, 3.5, h, s.accent)
            rect(left + width - 3.5, y, 3.5, h, s.accent)
            var at = y + 6.0
            mottoLines.forEach { centred(it, at + 11.5, 12.0, left, width); at += 16.0 }
            mottoNote.forEach { centred(it, at + 10.0, 9.5, left, width); at += 13.0 }
            y += mottoHeight
        }

        if (rows.isNotEmpty()) details(spec.details!!.heading, rows, left, width, ((limit - y - 46.0) / rows.size).coerceAtMost(30.0))
        else if (image == null || limit - y > 190.0) inside(left, width, limit, layout == CoverLayout.DARK)
    }

    /** The lower part of a cover without a form lists what is inside, so it never looks empty. */
    private fun inside(x: Double, width: Double, limit: Double, dark: Boolean) {
        val titles = spec.parts.mapNotNull { (it as? PdfPart.Flow)?.block as? Block.Heading }.filter { it.level <= 2 }.map { RichText.plain(it.text) }
        // Corner artwork needs the lower right of the page kept clear.
        val bottom = if (s.cover == CoverLayout.GEOMETRIC) limit - 140.0 else limit - 14.0
        val shown = titles.take(minOf(6, ((bottom - y - 70.0) / 30.0).toInt().coerceAtLeast(0)))
        if (shown.size < 2) return
        val inner = minOf(width - 40.0, 390.0)
        val at = x + (width - inner) / 2
        var top = maxOf(y + 16.0, bottom - shown.size * 30.0 - 34.0)
        put(listOf(Run("INSIDE", Face.SANS_B, s.accent)), at, top + 10.0, 9.0, 0.0)
        top += 20.0
        rect(at, top, inner, 1.2, if (dark) s.accent else s.primary)
        shown.forEachIndexed { i, title ->
            put(listOf(Run((i + 1).toString().padStart(2, '0'), head, s.accent)), at + 2.0, top + 20.0, 13.0)
            put(lines(title, Face.SANS, 10.5, if (dark) "FFFFFF" else s.ink, inner - 40.0).first(), at + 36.0, top + 19.5, 10.5)
            top += 30.0
            rect(at, top, inner, 0.5, if (dark) s.secondary else s.line)
        }
    }

    /** An open book under a rising sun, for study and heritage covers. */
    private fun emblem() {
        val cx = W / 2
        add(Op.Shape((0..10).map { cx - kotlin.math.cos(it * Math.PI / 10) * 11.0 to y + 12.0 - kotlin.math.sin(it * Math.PI / 10) * 11.0 }, s.accent))
        for (side in listOf(-1.0, 1.0)) {
            add(Op.Shape(listOf(cx to y + 17.0, cx + side * 28.0 to y + 12.0, cx + side * 28.0 to y + 28.0, cx to y + 34.0), s.primary))
            add(Op.Shape(listOf(cx + side * 2.0 to y + 19.0, cx + side * 25.0 to y + 15.0, cx + side * 25.0 to y + 26.0, cx + side * 2.0 to y + 31.0), "FFFFFF"))
            for (k in 0..1) rect(if (side < 0) cx - 21.0 else cx + 6.0, y + 20.5 + k * 5.0, 15.0, 0.8, s.accent)
        }
        y += 40.0
    }

    private fun strip(x: Double, width: Double) {
        if (spec.strip.isBlank()) return
        var size = 10.0
        val label = spec.strip.uppercase()
        while (size > 6.5 && measure.width(label, Face.SANS_B, size) > width - 16.0) size -= 0.5
        rect(x, y, width, 24.0, s.secondary)
        centred(lines(label, Face.SANS_B, size, "FFFFFF", width - 16.0).first(), y + 15.5, size, x, width)
        y += 24.0
    }

    /** A form: labels on the left, the value (or an empty ruled line to write on) on the right. */
    private fun details(heading: String, rows: List<Pair<String, String>>, x: Double, width: Double, rowHeight: Double) {
        val h = rows.size * rowHeight + 40.0
        rect(x, y, width, h, "FFFFFF")
        stroke(x, y, width, h, s.line, 0.7)
        rect(x, y, width, 2.5, s.primary)
        centred(lines(heading.uppercase(), head, 11.5, s.primary, width - 20.0).first(), y + 22.0, 11.5, x, width)
        var at = y + 32.0
        val labelWidth = (rows.maxOf { measure.width(it.first + ":", Face.SANS_B, 9.5) } + 14.0).coerceAtMost(width * 0.4)
        for ((label, value) in rows) {
            put(lines("$label:", Face.SANS_B, 9.5, s.primary, labelWidth).first(), x + 18.0, at + rowHeight - 8.0, 9.5)
            val valueX = x + 18.0 + labelWidth
            val valueWidth = x + width - 14.0 - valueX
            var size = 9.5
            while (size > 6.5 && measure.width(value, Face.SANS_B, size) > valueWidth) size -= 0.5
            if (value.isNotBlank()) put(lines(value, Face.SANS_B, size, s.ink, valueWidth).first(), valueX, at + rowHeight - 8.0, size)
            rect(valueX, at + rowHeight - 3.0, valueWidth, 0.6, s.muted)
            at += rowHeight
        }
        y += h + 10.0
    }

    /** A short document keeps its title on the first page instead of getting a cover of its own. */
    private fun heading() {
        newPage()
        if (spec.badge.isNotBlank()) { flow(spec.badge.uppercase(), Face.SANS_B, 8.5, s.accent, M, TEXT_W, 13.0); y += 4.0 }
        if (spec.title.isNotBlank()) flow(spec.title, head, 24.0, s.primary, M, TEXT_W, 28.0)
        if (spec.subtitle.isNotBlank()) { y += 2.0; flow(spec.subtitle, if (s.serifHeadings) Face.SERIF_I else Face.SANS_I, 12.0, s.muted, M, TEXT_W, 16.0) }
        if (spec.title.isNotBlank()) {
            y += 8.0
            rect(M, y, TEXT_W, 1.0, s.line)
            rect(M, y - 0.8, 60.0, 2.6, s.primary)
            y += 16.0
        }
        spec.hero?.let { figure(it) }
        spec.details?.let { details(it.heading, it.rows, M, TEXT_W, 22.0) }
    }

    // ---------- Body ----------

    private fun section(text: String, level: Int) {
        if (level <= 2) {
            val size = if (level == 1) 19.0 else 15.5
            val style = s.headings
            val inset = if (style == HeadingStyle.BAR || style == HeadingStyle.BLOCK) 14.0 else 0.0
            val wrapped = lines(text, head, size, if (style == HeadingStyle.BLOCK) "FFFFFF" else s.primary, TEXT_W - inset * 2)
            val block = wrapped.size * size * 1.25
            room(block + 74.0)
            if (!fresh()) y += 14.0
            sections += Triple(RichText.plain(text), pages.size - 1, level)
            if (style == HeadingStyle.BAR) { rect(M, y, 5.0, block + 4.0, s.accent) }
            if (style == HeadingStyle.BLOCK) { rect(M, y - 2.0, TEXT_W, block + 12.0, s.primary); rect(M, y - 2.0, 5.0, block + 12.0, s.accent); y += 3.0 }
            wrapped.forEach { if (style == HeadingStyle.CENTRED) centred(it, y + size, size) else put(it, M + inset, y + size, size); y += size * 1.25 }
            y += 4.0
            when (style) {
                HeadingStyle.RULE -> rect(M, y, TEXT_W, 1.4, s.primary)
                HeadingStyle.CENTRED -> { rect(W / 2 - 74.0, y + 3.0, 62.0, 0.8, s.accent); rect(W / 2 + 12.0, y + 3.0, 62.0, 0.8, s.accent); diamond(W / 2, y + 3.4, 4.0, s.accent) }
                HeadingStyle.BAR -> rect(M, y + 3.0, TEXT_W, 0.6, s.line)
                HeadingStyle.BLOCK -> y += 2.0
            }
            y += 12.0
        } else {
            val wrapped = lines(text, head, 12.0, s.secondary, TEXT_W)
            room(wrapped.size * 16.0 + 44.0)
            if (!fresh()) y += 6.0
            wrapped.forEach { put(it, M, y + 12.0, 12.0); y += 16.0 }
            y += 4.0
        }
    }

    /** "> **Heading** text" becomes a titled box. */
    private fun callout(text: String) {
        val titled = Regex("^\\*\\*(.+?)\\*\\*\\s*[:\\-–—]?\\s*(.*)$").find(text)?.takeIf { it.groupValues[2].isNotBlank() }
        val title = titled?.groupValues?.get(1)?.trimEnd(':').orEmpty()
        var rest = lines(titled?.groupValues?.get(2) ?: text, Face.SANS, 10.2, s.ink, TEXT_W - 34.0)
        var first = true
        while (rest.isNotEmpty()) {
            val extra = if (first && title.isNotEmpty()) 18.0 else 0.0
            room(extra + 16.0 * minOf(rest.size, 3) + 20.0)
            val fit = ((BOTTOM - y - extra - 20.0) / 16.0).toInt().coerceAtLeast(1)
            val part = rest.take(fit)
            rest = rest.drop(part.size)
            val h = part.size * 16.0 + extra + 16.0
            rect(M, y, TEXT_W, h, s.tint)
            rect(M, y, 3.5, h, s.accent)
            var at = y + 8.0
            if (extra > 0) { put(lines(title, head, 11.0, s.primary, TEXT_W - 34.0).first(), M + 17.0, at + 11.0, 11.0); at += 18.0 }
            part.forEach { put(it, M + 17.0, at + 11.0, 10.2); at += 16.0 }
            y += h + 12.0
            first = false
        }
    }

    private fun table(rows: List<List<String>>) {
        val cols = rows.maxOfOrNull { it.size } ?: return
        if (cols == 0) return
        val size = if (cols > 5) 8.0 else 9.2
        val plain = rows.map { row -> row.map { RichText.plain(it) } }
        // Each column first gets room for its longest word, then the rest is shared by how much it holds.
        val need = (0 until cols).map { c ->
            (plain.maxOf { r -> r.getOrNull(c).orEmpty().split(' ').maxOf { measure.width(it, Face.SANS_B, size) } } + 16.0).coerceAtMost(TEXT_W / 2)
        }
        val weight = (0 until cols).map { c -> plain.maxOf { it.getOrNull(c)?.length ?: 0 }.coerceIn(4, 60).toDouble() }
        val spare = TEXT_W - need.sum()
        val widths = if (spare > 0) need.indices.map { need[it] + spare * weight[it] / weight.sum() } else need.map { it / need.sum() * TEXT_W }
        val numeric = (0 until cols).map { c ->
            val cells = plain.drop(1).mapNotNull { it.getOrNull(c)?.trim()?.takeIf { v -> v.isNotEmpty() } }
            cells.isNotEmpty() && cells.all { number.matches(it) } && !cells.all { year.matches(it) }
        }
        fun lay(r: Int) = (0 until cols).map { c ->
            lines(rows[r].getOrNull(c).orEmpty(), if (r == 0) Face.SANS_B else Face.SANS, size, if (r == 0) "FFFFFF" else s.ink, widths[c] - 14.0)
        }
        fun height(cells: List<List<List<Run>>>) = cells.maxOf { it.size } * (size + 4.0) + 12.0
        fun paint(r: Int) {
            val cells = lay(r)
            val h = height(cells)
            if (r == 0) rect(M, y, TEXT_W, h, s.primary) else if (r % 2 == 0) rect(M, y, TEXT_W, h, s.paper)
            var x = M
            cells.forEachIndexed { c, wrapped ->
                var at = y + 6.0 + size
                wrapped.forEach { put(it, if (numeric[c]) x + widths[c] - 7.0 - widthOf(it, size) else x + 7.0, at, size); at += size + 4.0 }
                x += widths[c]
            }
            y += h
            rect(M, y, TEXT_W, 0.6, s.line)
        }
        room(height(lay(0)) + (if (rows.size > 1) height(lay(1)) else 0.0) + 6.0)
        y += 4.0
        for (r in rows.indices) {
            if (y + height(lay(r)) > BOTTOM && !fresh()) { newPage(); if (r > 0) paint(0) }
            paint(r)
        }
        y += 14.0
    }

    private fun chart(title: String, series: List<Pair<String, Double>>) {
        room(minOf(34.0 + series.size * 22.0, 260.0))
        y += 8.0
        put(lines(title, head, 11.5, s.primary, TEXT_W).first(), M, y + 12.0, 11.5)
        y += 24.0
        val most = series.maxOf { kotlin.math.abs(it.second) }.takeIf { it > 0 } ?: 1.0
        for ((label, value) in series) {
            room(22.0)
            val bar = (kotlin.math.abs(value) / most * (TEXT_W - 200.0)).coerceAtLeast(4.0)
            put(lines(label, Face.SANS, 9.2, s.ink, 130.0).first(), M, y + 10.0, 9.2)
            rect(M + 140.0, y + 1.0, bar, 11.0, s.accent)
            val shown = if (value == Math.floor(value) && kotlin.math.abs(value) < 1e15) value.toLong().toString() else value.toString()
            put(listOf(Run(shown, Face.SANS_B, s.muted)), M + 147.0 + bar, y + 10.0, 9.0)
            y += 20.0
        }
        y += 10.0
    }

    private fun figure(p: PdfPicture) {
        val image = images[p.source] ?: return
        var w = TEXT_W
        var h = w * image.height / image.width
        if (h > 300.0) { h = 300.0; w = h * image.width / image.height }
        val caption = listOf(p.title, p.text).filter { it.isNotBlank() }.joinToString(" — ")
        val wrapped = if (caption.isBlank()) emptyList() else lines(caption, Face.SANS_I, 8.8, s.muted, TEXT_W)
        room(h + wrapped.size * 12.0 + 24.0)
        y += 4.0
        val x = M + (TEXT_W - w) / 2
        stroke(x - 3.0, y - 3.0, w + 6.0, h + 6.0, s.accent, 0.8)
        add(Op.Picture(p.source, x, y, w, h))
        y += h + 8.0
        wrapped.forEach { centred(it, y + 9.0, 8.8); y += 12.0 }
        y += 10.0
    }

    private fun draw(block: Block) {
        when (block) {
            is Block.Heading -> section(block.text, block.level)
            is Block.Paragraph -> { flow(block.text, Face.SANS, 10.3, s.ink, M, TEXT_W, 16.4); y += 7.0 }
            is Block.Bullet -> {
                lines(block.text, Face.SANS, 10.3, s.ink, TEXT_W - 22.0).forEachIndexed { i, line ->
                    room(15.8)
                    if (i == 0) {
                        if (block.marker == null) diamond(M + 7.0, y + 6.8, 2.8, s.accent)
                        else put(listOf(Run(block.marker, Face.SANS_B, s.primary)), M + 1.0, y + 10.3, 10.0)
                    }
                    put(line, M + 22.0, y + 10.3, 10.3)
                    y += 15.8
                }
                y += 4.0
            }
            is Block.Quote -> callout(block.text)
            is Block.Code -> {
                val most = ((TEXT_W - 24.0) / (8.4 * 0.6)).toInt()
                for (code in block.lines.flatMap { it.chunked(most).ifEmpty { listOf("") } }) {
                    room(12.5)
                    rect(M, y, TEXT_W, 12.5, s.tint)
                    put(listOf(Run(code, Face.MONO, s.ink)), M + 12.0, y + 9.0, 8.4)
                    y += 12.5
                }
                y += 12.0
            }
            is Block.Table -> table(block.rows)
            is Block.Chart -> chart(block.title, block.series)
            Block.Rule -> { room(20.0); y += 6.0; rect(M, y, TEXT_W, 0.8, s.line); diamond(W / 2, y + 0.4, 3.0, s.accent); y += 14.0 }
            is Block.Image -> figure(PdfPicture(RichText.plain(block.caption.substringBefore('|').trim()),
                if ('|' in block.caption) RichText.plain(block.caption.substringAfter('|').trim()) else "", block.source))
        }
    }

    // ---------- Photo plates ----------

    private fun plateHeading(text: String) {
        if (text.isBlank()) return
        rect(M, y, TEXT_W, 28.0, s.tint)
        rect(M, y, 3.5, 28.0, s.secondary)
        put(lines(text, head, 11.5, s.secondary, TEXT_W - 30.0).first(), M + 15.0, y + 18.0, 11.5)
        y += 38.0
    }

    private fun captionLines(p: PdfPicture, width: Double): Pair<List<List<Run>>, List<List<Run>>> =
        (if (p.title.isBlank()) emptyList() else lines(p.title, head, 10.2, s.primary, width).take(2)) to
            (if (p.text.isBlank()) emptyList() else lines(p.text, Face.SANS, 8.8, s.ink, width).take(3))

    /** A framed picture card of fixed picture height; a dashed edge marks where to cut. */
    private fun card(p: PdfPicture, label: String, x: Double, top: Double, w: Double, pictureHeight: Double, textHeight: Double, cut: Boolean) {
        val h = pictureHeight + textHeight + 38.0
        stroke(x, top, w, h, if (cut) s.primary else s.line, 0.9, cut)
        put(listOf(Run(label, Face.SANS_B, s.primary)), x + 9.0, top + 16.0, 8.2)
        rect(x + 8.0, top + 22.0, w - 16.0, 0.6, s.line)
        stroke(x + 7.0, top + 27.0, w - 14.0, pictureHeight + 4.0, s.accent, 0.7)
        add(Op.Picture(p.source, x + 9.0, top + 29.0, w - 18.0, pictureHeight))
        var at = top + 35.0 + pictureHeight
        val (title, text) = captionLines(p, w - 20.0)
        title.forEach { centred(it, at + 10.0, 10.2, x, w); at += 13.0 }
        text.forEach { centred(it, at + 9.0, 8.8, x, w); at += 12.0 }
    }

    private var photoNumber = 0

    private fun photos(part: PdfPart.Photos) {
        val found = part.pictures.filter { images[it.source] != null }
        if (found.isEmpty()) return
        // Cut-outs are large, two to a page; a gallery is a two-column grid.
        val perRow = if (part.cutOut || found.size == 1) 1 else 2
        val w = if (perRow == 1) (if (part.cutOut) TEXT_W - 36.0 else TEXT_W * 0.78) else (TEXT_W - 14.0) / 2
        val pictureHeight = if (part.cutOut) 250.0 else if (perRow == 1) 220.0 else 138.0
        val rows = found.chunked(perRow).map { row ->
            row to row.maxOf { p -> captionLines(p, w - 20.0).let { it.first.size * 13.0 + it.second.size * 12.0 } }
        }
        if (part.cutOut) breakPage()
        room(38.0 + pictureHeight + rows[0].second + 40.0)
        plateHeading(part.heading)
        for ((row, textHeight) in rows) {
            val h = pictureHeight + textHeight + 38.0
            if (y + h > BOTTOM && !fresh()) { newPage(); plateHeading(part.heading) }
            var x = M + (TEXT_W - (w * row.size + 14.0 * (row.size - 1))) / 2
            for (p in row) {
                photoNumber++
                card(p, "PHOTO $photoNumber", x, y, w, pictureHeight, textHeight, part.cutOut)
                x += w + 14.0
            }
            y += h + 14.0
        }
    }

    /** One large closing picture with its words, on a page of its own. */
    private fun finale(part: PdfPart.Finale) {
        breakPage()
        if (part.heading.isNotBlank()) section(part.heading, 2)
        val p = part.picture
        val width = TEXT_W - 36.0
        val title = if (p.title.isBlank()) emptyList() else lines(p.title, head, 14.0, s.primary, width)
        val body = (listOf(p.text) + part.lines).filter { it.isNotBlank() }.flatMap { lines(it, Face.SANS, 10.0, s.ink, width) }
        val textHeight = title.size * 18.0 + body.size * 15.0 + 24.0
        val image = images[p.source]
        val space = BOTTOM - y - textHeight - 44.0
        val h = if (image == null) 0.0 else minOf(space, (TEXT_W - 28.0) * image.height / image.width * 1.25, 440.0).coerceAtLeast(120.0)
        val top = y
        val total = h + textHeight + 36.0
        rect(M, top, TEXT_W, total, s.paper)
        stroke(M, top, TEXT_W, total, s.primary, 1.8)
        stroke(M + 4.0, top + 4.0, TEXT_W - 8.0, total - 8.0, s.accent, 0.7)
        ornaments(M + 4.0, top + 4.0, M + TEXT_W - 4.0, top + total - 4.0)
        y += 18.0
        if (image != null) { add(Op.Picture(p.source, M + 18.0, y, TEXT_W - 36.0, h)); y += h + 10.0 }
        title.forEach { centred(it, y + 14.0, 14.0); y += 18.0 }
        if (title.isNotEmpty()) { rect(W / 2 - 40.0, y + 3.0, 80.0, 0.8, s.accent); y += 10.0 }
        body.forEach { centred(it, y + 10.0, 10.0); y += 15.0 }
        y = top + total + 12.0
    }

    // ---------- Whole document ----------

    private fun contents(first: Int, listed: List<Triple<String, Int, Int>>, count: Int) {
        var page = first
        var at = TOP
        fun on(op: Op) { pages[page].add(op) }
        on(Op.Text(M, at + 20.0, 20.0, listOf(Run("Contents", head, s.primary))))
        at += 30.0
        on(Op.Rect(M, at, TEXT_W, 1.4, s.primary))
        at += 14.0
        listed.forEachIndexed { i, (text, target, _) ->
            if (i > 0 && i % ROWS == 0 && page < first + count - 1) { page++; at = TOP }
            val line = lines(text, Face.SANS, 10.5, s.ink, TEXT_W - 50.0).first()
            val number = (target + 1).toString()
            on(Op.Text(M + 4.0, at + 14.0, 10.5, line))
            on(Op.Text(M + TEXT_W - 4.0 - measure.width(number, Face.SANS_B, 10.5), at + 14.0, 10.5, listOf(Run(number, Face.SANS_B, s.primary))))
            on(Op.Rect(M, at + 21.0, TEXT_W, 0.5, s.line))
            on(Op.Link(M, at, TEXT_W, 22.0, null, target))
            at += 24.0
        }
    }

    private fun running() {
        val label = if (spec.title.isBlank()) "" else lines(spec.title, Face.SANS, 8.5, s.muted, TEXT_W - 90.0).first().joinToString("") { it.text }
        for (i in pages.indices) {
            val page = pages[i]
            // The mark goes on top of everything so pictures do not hide it.
            spec.watermark?.let { page.add(Op.Watermark(it, s.primary)) }
            if (i < coverPages) continue
            page.add(Op.Rect(M, H - 46.0, TEXT_W, 0.6, s.line))
            page.add(Op.Rect(M, H - 46.0, 34.0, 1.8, s.accent))
            if (label.isNotEmpty()) page.add(Op.Text(M, H - 30.0, 8.5, listOf(Run(label, Face.SANS, s.muted))))
            val number = "Page ${i + 1} of ${pages.size}"
            page.add(Op.Text(M + TEXT_W - measure.width(number, Face.SANS, 8.5), H - 30.0, 8.5, listOf(Run(number, Face.SANS, s.muted))))
        }
    }

    fun pages(): List<List<Op>> {
        val headings = spec.parts.mapNotNull { (it as? PdfPart.Flow)?.block as? Block.Heading }.filter { it.level <= 2 }
        val big = headings.size >= 3 || spec.details != null || spec.badge.isNotBlank() || spec.hero != null && headings.size >= 2
        val withCover = spec.title.isNotBlank() && (spec.coverPage ?: big)
        if (withCover) cover() else heading()
        val withContents = withCover && (spec.contents ?: (headings.size >= 4)) && headings.isNotEmpty()
        val contentsPages = if (withContents) (headings.size + ROWS - 1) / ROWS else 0
        var contentsAt = -1
        if (withContents) {
            contentsAt = pages.size
            repeat(contentsPages) { newPage(); pages.last().add(Op.Rect(0.0, 0.0, 0.0, 0.0, "FFFFFF")) }
        }
        if (withCover) newPage()
        for (part in spec.parts) when (part) {
            is PdfPart.Flow -> draw(part.block)
            is PdfPart.Photos -> photos(part)
            is PdfPart.Finale -> finale(part)
            is PdfPart.Details -> { room(part.rows.size * 22.0 + 52.0); details(part.heading, part.rows, M, TEXT_W, 22.0) }
            PdfPart.PageBreak -> breakPage()
        }
        while (pages.size > 1 && pages.last().isEmpty()) pages.removeAt(pages.size - 1)
        if (withContents) contents(contentsAt, sections, contentsPages)
        running()
        return pages
    }

    companion object {
        const val W = 595.0
        const val H = 842.0
        private const val M = 54.0
        private const val TEXT_W = W - 2 * M
        private const val TOP = 56.0
        private const val BOTTOM = H - 60.0
        private const val ROWS = 28
        private val inline = Regex("\\[([^\\]]+)]\\(([^)\\s]+)\\)|\\*\\*(.+?)\\*\\*|__(.+?)__|(?<![*\\w])\\*(?!\\s)([^*]+?)(?<!\\s)\\*(?![*\\w])|`([^`]+)`|(https?://[^\\s<>\\]]+)")
        private val year = Regex("^(1[5-9]|20)\\d\\d$")
        private val number = Regex("^[-+]?\\s*(Rs\\.?|INR|₹|\\$|€|£)?\\s*[\\d,]+(\\.\\d+)?\\s*%?$")
    }
}
