package com.jarvis.assistant.tools.files

import java.util.Locale
import kotlin.math.ceil

internal object SlideTypography {

    fun emu(v: Double): Long = Math.round(v * 12700.0)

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

    fun detectScriptLang(text: String): String = when {
        text.any { it in '\u0980'..'\u09FF' } -> "bn-IN"
        text.any { it in '\u0900'..'\u097F' } -> "hi-IN"
        else -> "en-US"
    }

    private fun complexScriptFont(lang: String): String = when (lang) {
        "bn-IN" -> "Noto Sans Bengali"
        "hi-IN" -> "Noto Sans Devanagari"
        else -> ""
    }

    fun hasIndic(texts: Collection<String>): Boolean =
        texts.any { s -> s.any { it in '\u0900'..'\u09FF' } }

    fun para(
        text: String,
        size: Double,
        color: String,
        bold: Boolean = false,
        align: String = "l",
        bullet: String? = null,
        bulletChar: String = "◆",
        gap: Double = 0.0,
        serif: Boolean = false,
        italic: Boolean = false,
        spacing: Double = 0.0
    ): String {
        val pPr = StringBuilder("<a:pPr algn=\"$align\"")
        if (bullet != null) pPr.append(" marL=\"${emu(size)}\" indent=\"-${emu(size)}\"")
        pPr.append(">")
        if (gap > 0) pPr.append("<a:spcBef><a:spcPts val=\"${(gap * 100).toInt()}\"/></a:spcBef>")
        if (bullet != null) pPr.append("<a:buClr><a:srgbClr val=\"$bullet\"/></a:buClr><a:buChar char=\"${OfficeDesigner.esc(bulletChar)}\"/>")
        else pPr.append("<a:buNone/>")
        pPr.append("</a:pPr>")
        val latin = if (serif) "+mj-lt" else "+mn-lt"
        val cleanColor = SlideColors.cleanHex(color)
        val runs = spans(text).joinToString("") { span ->
            val lang = detectScriptLang(span.text)
            val csFont = complexScriptFont(lang)
            val csTag = if (csFont.isNotEmpty()) "<a:ea typeface=\"$csFont\"/><a:cs typeface=\"$csFont\"/>" else ""
            "<a:r><a:rPr lang=\"$lang\" sz=\"${(size * 100).toInt()}\" b=\"${if (bold || span.bold) 1 else 0}\" i=\"${if (italic) 1 else 0}\"" +
                (if (spacing != 0.0) " spc=\"${(spacing * 100).toInt()}\"" else "") +
                "><a:solidFill><a:srgbClr val=\"$cleanColor\"/></a:solidFill><a:latin typeface=\"$latin\"/>$csTag</a:rPr>" +
                "<a:t>${OfficeDesigner.esc(span.text)}</a:t></a:r>"
        }
        return "<a:p>$pPr$runs</a:p>"
    }

    /** Largest size from [max] down to [min] where all [texts] fit inside [width] x [height] pt without clipping or word split. */
    fun fit(texts: List<String>, width: Double, height: Double, max: Double, min: Double = 10.0, gap: Double = 0.0): Double {
        if (texts.isEmpty()) return max
        val indic = hasIndic(texts)
        val widthFactor = if (indic) 0.62 else 0.53
        val heightFactor = if (indic) 1.42 else 1.24
        var size = max
        while (size > min) {
            val perLine = ((width - 16.0) / (size * widthFactor)).coerceAtLeast(1.0)
            val used = texts.sumOf { ceil(it.length.coerceAtLeast(1) / perLine) * size * heightFactor + gap }
            val longestWord = texts.maxOfOrNull { t -> t.split(Regex("\\s+")).maxOfOrNull { it.length } ?: 0 } ?: 0
            if (used <= height - 8.0 && longestWord <= perLine) break
            size -= 1.0
        }
        return size
    }
}

internal object SlideChartTableBuilder {

    fun drawTable(
        s: SlideDesigner.Shapes,
        rows: List<List<String>>,
        x: Double,
        y: Double,
        w: Double,
        h: Double,
        d: SlideDesign
    ) {
        val pal = d.palette
        val cols = rows.maxOf { it.size }.coerceAtLeast(1)
        val weight = (0 until cols).map { c -> rows.maxOf { it.getOrNull(c)?.length ?: 0 }.coerceIn(6, 40).toDouble() }
        val widths = weight.map { it / weight.sum() * w }
        val rowHeight = minOf(h / rows.size, 44.0)
        val indic = SlideTypography.hasIndic(rows.flatten())
        val wf = if (indic) 0.62 else 0.52
        val hf = if (indic) 1.40 else 1.25
        var size = 18.0
        while (size > 9.0 && rows.sumOf { row ->
                row.indices.maxOf { c -> ceil(row[c].length.coerceAtLeast(1) / ((widths[c] - 14.0) / (size * wf)).coerceAtLeast(1.0)) } * size * hf + 8.0
            } > h) {
            size -= 1.0
        }

        // Optional pill/card frame backing for rounded or dark glass tables
        if (d.tableStyle == SlideTableStyle.ROUNDED_PILL_ROWS || d.tableStyle == SlideTableStyle.DARK_GLASS_TABLE) {
            val cardFill = if (d.tableStyle == SlideTableStyle.DARK_GLASS_TABLE) pal.surface else pal.bgCanvas2
            s.box(x - 6.0, y - 4.0, w + 12.0, rowHeight * rows.size + 8.0, cardFill, shape = "roundRect", outline = pal.line, alpha = 92)
        }

        val id = s.reserveAnimatedId()
        fun edge(name: String, color: String, wEmu: Int = 9525) =
            "<a:$name w=\"$wEmu\"><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill></a:$name>"
        fun noEdge(name: String) = "<a:$name><a:noFill/></a:$name>"

        val sb = StringBuilder()
        sb.append("<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id=\"$id\" name=\"Table $id\"/><p:cNvGraphicFramePr><a:graphicFrameLocks noGrp=\"1\"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr>")
            .append("<p:xfrm><a:off x=\"${SlideTypography.emu(x)}\" y=\"${SlideTypography.emu(y)}\"/><a:ext cx=\"${SlideTypography.emu(w)}\" cy=\"${SlideTypography.emu(rowHeight * rows.size)}\"/></p:xfrm>")
            .append("<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/table\"><a:tbl><a:tblPr firstRow=\"1\"/><a:tblGrid>")
        widths.forEach { sb.append("<a:gridCol w=\"${SlideTypography.emu(it)}\"/>") }
        sb.append("</a:tblGrid>")

        rows.forEachIndexed { r, row ->
            sb.append("<a:tr h=\"${SlideTypography.emu(rowHeight)}\">")
            for (c in 0 until cols) {
                val cellText = row.getOrNull(c).orEmpty()
                val cellFill = when (d.tableStyle) {
                    SlideTableStyle.MINIMAL_HORIZONTAL -> if (r == 0) pal.bgCanvas else if (r % 2 == 1) pal.surfaceAlt else pal.bgCanvas
                    SlideTableStyle.DARK_GLASS_TABLE -> if (r == 0) pal.primary else if (r % 2 == 0) pal.surface else pal.surfaceAlt
                    SlideTableStyle.BOLD_HEADER_BAND -> if (r == 0) pal.primary else if (r % 2 == 0) pal.surfaceAlt else pal.surface
                    SlideTableStyle.ROUNDED_PILL_ROWS -> if (r == 0) pal.secondary else if (r % 2 == 0) pal.surface else pal.surfaceAlt
                    SlideTableStyle.GRID_FRAMED -> if (r == 0) pal.secondary else pal.surface
                    SlideTableStyle.ZEBRA_FILLED -> if (r == 0) pal.primary else if (r % 2 == 0) pal.surfaceAlt else pal.surface
                }
                val fg = if (r == 0 && d.tableStyle == SlideTableStyle.MINIMAL_HORIZONTAL) {
                    SlideColors.ensureContrast(pal.primary, cellFill, 4.7)
                } else {
                    SlideColors.bestInk(cellFill, 4.7)
                }
                val borders = when (d.tableStyle) {
                    SlideTableStyle.MINIMAL_HORIZONTAL -> {
                        val bColor = if (r == 0) pal.accent else pal.line
                        val bw = if (r == 0) 22225 else 9525
                        "${noEdge("lnL")}${noEdge("lnR")}${noEdge("lnT")}${edge("lnB", bColor, bw)}"
                    }
                    SlideTableStyle.GRID_FRAMED -> {
                        val bColor = if (r == 0) pal.primary else pal.line
                        "${edge("lnL", bColor, 12700)}${edge("lnR", bColor, 12700)}${edge("lnT", bColor, 12700)}${edge("lnB", bColor, 12700)}"
                    }
                    else -> {
                        "${edge("lnL", pal.line)}${edge("lnR", pal.line)}${edge("lnT", pal.line)}${edge("lnB", pal.line)}"
                    }
                }
                sb.append("<a:tc><a:txBody><a:bodyPr/><a:lstStyle/>")
                    .append(SlideTypography.para(cellText, size, fg, bold = (r == 0), serif = d.fontPairing.serifTitles && r == 0))
                    .append("</a:txBody><a:tcPr anchor=\"ctr\">$borders<a:solidFill><a:srgbClr val=\"$cellFill\"/></a:solidFill></a:tcPr></a:tc>")
            }
            sb.append("</a:tr>")
        }
        sb.append("</a:tbl></a:graphicData></a:graphic></p:graphicFrame>")
        s.appendRaw(sb.toString())
    }

    fun drawChart(
        s: SlideDesigner.Shapes,
        series: List<Pair<String, String>>,
        name: String,
        top: Double,
        h: Double,
        d: SlideDesign
    ) {
        val pal = d.palette
        val values = series.map { (_, v) -> Regex("-?\\d+(\\.\\d+)?").find(v.replace(",", ""))?.value?.toDoubleOrNull() ?: 0.0 }
        val most = values.maxOfOrNull { kotlin.math.abs(it) }?.takeIf { it > 0 } ?: 1.0
        var y = top
        if (name.isNotBlank()) {
            s.box(50.0, y, 860.0, 28.0, null, SlideTypography.para(name, 15.0, pal.muted, bold = true, serif = d.fontPairing.serifTitles), animate = true)
            y += 32.0
        }
        val availH = (top + h - y).coerceAtLeast(120.0)

        if (d.chartStyle == SlideChartStyle.HORIZONTAL_BARS) {
            drawHorizontalBars(s, series, values, most, y, availH, d)
            return
        }

        val plot = (availH - 64.0).coerceAtLeast(60.0)
        val w = 860.0 / series.size.coerceAtLeast(1)
        val base = y + 26.0 + plot

        // Subtle chart gridlines for depth and readability
        for (frac in listOf(0.33, 0.66)) {
            s.box(50.0, base - plot * frac, 860.0, 1.0, pal.line, alpha = 45)
        }

        series.forEachIndexed { i, (label, shown) ->
            val vAbs = kotlin.math.abs(values[i])
            val bar = maxOf(8.0, vAbs / most * plot)
            val bw = minOf(w * 0.56, 86.0)
            val bx = 50.0 + i * w + (w - bw) / 2
            val isPeak = values[i] == most
            val color = if (isPeak) pal.accent else pal.chartColors[i % pal.chartColors.size]

            when (d.chartStyle) {
                SlideChartStyle.ROUNDED_CAPSULES -> {
                    s.box(bx, base - plot, bw, plot, pal.surfaceAlt, shape = "roundRect", alpha = 60)
                    s.box(bx, base - bar, bw, bar, color, shape = "roundRect", shadow = true, animate = true)
                }
                SlideChartStyle.GRADIENT_PILLARS -> {
                    s.box(bx, base - bar, bw, bar, color, shape = "rect", shadow = true, animate = true)
                    s.box(bx, base - bar, bw, minOf(6.0, bar), pal.onPrimary.takeIf { pal.darkMode } ?: "FFFFFF", alpha = 28)
                    s.box(bx + bw / 2 - 5.0, base - bar - 5.0, 10.0, 10.0, pal.accent, shape = "ellipse", outline = pal.bgCanvas, animate = true)
                }
                SlideChartStyle.LOLLIPOP_MARKERS -> {
                    val stemW = 4.0
                    s.box(bx + bw / 2 - stemW / 2, base - bar, stemW, bar, pal.line, animate = true)
                    val dotD = minOf(26.0, bw * 0.55)
                    s.box(bx + bw / 2 - dotD / 2, base - bar - dotD / 2, dotD, dotD, color, shape = "ellipse", outline = pal.bgCanvas, shadow = true, animate = true)
                }
                SlideChartStyle.LOFTED_ISOMETRIC -> {
                    val sideW = minOf(12.0, bw * 0.20)
                    val sideHex = SlideColors.blend(color, "000000", 0.32)
                    s.box(bx + bw - sideW, base - bar - 5.0, sideW, bar, sideHex, shape = "rect", animate = true)
                    s.box(bx, base - bar, bw - sideW + 2.0, bar, color, shape = "rect", shadow = true, animate = true)
                }
                else -> {
                    s.box(bx, base - bar, bw, bar, color, shadow = true, animate = true)
                }
            }
            val valY = if (d.chartStyle == SlideChartStyle.LOLLIPOP_MARKERS) base - bar - 38.0 else base - bar - 28.0
            s.box(50.0 + i * w, valY.coerceAtLeast(y - 6.0), w, 24.0, null,
                SlideTypography.para(shown, SlideTypography.fit(listOf(shown), w, 24.0, 15.0, 8.0), pal.ink, bold = true, align = "ctr"),
                "b", animate = true)
            s.box(50.0 + i * w, base + 6.0, w, 40.0, null,
                SlideTypography.para(label, SlideTypography.fit(listOf(label), w, 40.0, 13.0, 8.0), pal.muted, align = "ctr"))
        }
        s.box(50.0, base, 860.0, 2.0, pal.line)
    }

    private fun drawHorizontalBars(
        s: SlideDesigner.Shapes,
        series: List<Pair<String, String>>,
        values: List<Double>,
        most: Double,
        top: Double,
        availH: Double,
        d: SlideDesign
    ) {
        val pal = d.palette
        val rowH = minOf(availH / series.size.coerceAtLeast(1), 54.0)
        val labelW = 210.0
        val trackX = 270.0
        val trackW = 540.0
        val valX = 820.0
        val valW = 90.0
        val barH = minOf(rowH * 0.56, 26.0)
        val startY = top + (availH - rowH * series.size).coerceAtLeast(0.0) / 2.0

        series.forEachIndexed { i, (label, shown) ->
            val ry = startY + i * rowH
            val ratio = (kotlin.math.abs(values[i]) / most).coerceIn(0.05, 1.0)
            val color = if (values[i] == most) pal.accent else pal.chartColors[i % pal.chartColors.size]
            s.box(50.0, ry, labelW, rowH, null,
                SlideTypography.para(label, SlideTypography.fit(listOf(label), labelW, rowH, 15.0, 9.0), pal.ink, bold = true, align = "r"),
                "ctr", animate = true)
            val barY = ry + (rowH - barH) / 2.0
            s.box(trackX, barY, trackW, barH, pal.surfaceAlt, shape = "roundRect", alpha = 75)
            s.box(trackX, barY, maxOf(14.0, trackW * ratio), barH, color, shape = "roundRect", shadow = true, animate = true)
            s.box(valX, ry, valW, rowH, null,
                SlideTypography.para(shown, SlideTypography.fit(listOf(shown), valW, rowH, 15.0, 9.0), pal.ink, bold = true, align = "l"),
                "ctr", animate = true)
        }
    }
}
