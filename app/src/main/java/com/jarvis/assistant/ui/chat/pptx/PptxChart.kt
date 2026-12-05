package com.jarvis.assistant.ui.chat.pptx

import org.w3c.dom.Element

/** Draws the cached values of a chart part as SVG: column, bar, line, area, pie and doughnut. */
internal object PptxChart {
    private class Series(val name: String, val values: List<Double>, val color: String)

    fun svg(chart: Element, theme: PptxTheme, w: Double, h: Double, textColor: String): String? {
        val plot = chart.first("plotArea") ?: return null
        val kind = plot.kids().firstOrNull { it.tag.endsWith("Chart") } ?: return null
        val accents = (1..6).map { "#" + theme.schemeHex("accent$it") }
        var categories = emptyList<String>()
        val series = kind.children("ser").mapIndexed { i, s ->
            if (categories.isEmpty()) categories = points(s.child("cat"))
            val own = theme.color(s.path("spPr", "solidFill") ?: s.path("spPr", "ln", "solidFill"))?.css()
            Series(
                s.child("tx")?.first("v")?.textContent.orEmpty(),
                points(s.child("val") ?: s.child("yVal")).map { it.toDoubleOrNull() ?: 0.0 },
                own ?: accents[i % accents.size]
            )
        }.filter { it.values.isNotEmpty() }
        if (series.isEmpty()) return null
        val count = maxOf(series.maxOf { it.values.size }, 1)
        if (categories.size < count) categories = categories + (categories.size until count).map { (it + 1).toString() }
        val title = chart.first("title")?.deep("t")?.joinToString("") { it.textContent }.orEmpty()
        val font = (h / 24).coerceIn(10.0, 20.0)
        val out = StringBuilder("<svg viewBox=\"0 0 ${fmt(w)} ${fmt(h)}\" width=\"100%\" height=\"100%\" font-family=\"Roboto,sans-serif\" font-size=\"${fmt(font)}\" fill=\"$textColor\">")
        var top = font * .6
        if (title.isNotBlank()) {
            out.append("<text x=\"${fmt(w / 2)}\" y=\"${fmt(font * 1.5)}\" text-anchor=\"middle\" font-weight=\"700\" font-size=\"${fmt(font * 1.25)}\">${escape(title)}</text>")
            top = font * 2.6
        }
        val round = kind.tag.startsWith("pie") || kind.tag.startsWith("doughnut")
        val legend = if (round) categories.take(count) else series.map { it.name }.filter { it.isNotBlank() }
        val bottom = h - if (legend.isEmpty()) font else font * 2.2
        if (round) {
            pie(out, series.first(), accents, kind.tag.startsWith("doughnut"), w / 2, (top + bottom) / 2, minOf(w, bottom - top) / 2 * .92)
        } else {
            axes(out, kind, series, categories.take(count), font * 3.4, top, w - font, bottom - font * 1.6, font, textColor)
        }
        if (legend.isNotEmpty()) {
            val slot = (w - font * 2) / legend.size
            legend.forEachIndexed { i, label ->
                val x = font + slot * i
                val color = if (round) accents[i % accents.size] else series[i % series.size].color
                out.append("<rect x=\"${fmt(x)}\" y=\"${fmt(h - font * 1.3)}\" width=\"${fmt(font * .8)}\" height=\"${fmt(font * .8)}\" fill=\"$color\"/>")
                out.append("<text x=\"${fmt(x + font * 1.2)}\" y=\"${fmt(h - font * .55)}\">${escape(label.take((slot / font * 1.7).toInt().coerceAtLeast(3)))}</text>")
            }
        }
        return out.append("</svg>").toString()
    }

    private fun points(holder: Element?): List<String> {
        if (holder == null) return emptyList()
        val list = holder.deep("pt")
        if (list.isEmpty()) return emptyList()
        val size = (list.maxOf { it.num("idx") ?: 0L } + 1).toInt().coerceAtMost(200)
        val values = MutableList(size) { "" }
        for (pt in list) {
            val i = (pt.num("idx") ?: 0L).toInt()
            if (i in 0 until size) values[i] = pt.child("v")?.textContent.orEmpty()
        }
        return values
    }

    private fun pie(out: StringBuilder, s: Series, accents: List<String>, hole: Boolean, cx: Double, cy: Double, r: Double) {
        val total = s.values.sumOf { maxOf(it, 0.0) }
        if (total <= 0) return
        var angle = -Math.PI / 2
        s.values.forEachIndexed { i, v ->
            val sweep = maxOf(v, 0.0) / total * Math.PI * 2
            if (sweep <= 0) return@forEachIndexed
            val end = angle + minOf(sweep, Math.PI * 2 - 0.0001)
            val large = if (sweep > Math.PI) 1 else 0
            out.append("<path class=\"mark\" d=\"M${fmt(cx)} ${fmt(cy)}L${fmt(cx + r * Math.cos(angle))} ${fmt(cy + r * Math.sin(angle))}")
                .append("A${fmt(r)} ${fmt(r)} 0 $large 1 ${fmt(cx + r * Math.cos(end))} ${fmt(cy + r * Math.sin(end))}Z\" fill=\"${accents[i % accents.size]}\"/>")
            angle += sweep
        }
        if (hole) out.append("<circle cx=\"${fmt(cx)}\" cy=\"${fmt(cy)}\" r=\"${fmt(r * .55)}\" fill=\"white\"/>")
    }

    private fun axes(
        out: StringBuilder, kind: Element, series: List<Series>, categories: List<String>,
        left: Double, top: Double, right: Double, bottom: Double, font: Double, textColor: String
    ) {
        val horizontal = kind.child("barDir")?.at("val") == "bar"
        val bars = kind.tag.startsWith("bar")
        val high = maxOf(series.maxOf { s -> s.values.maxOrNull() ?: 0.0 }, 0.0)
        val low = minOf(series.minOf { s -> s.values.minOrNull() ?: 0.0 }, 0.0)
        val raw = ((high - low).takeIf { it > 0 } ?: 1.0) / 4
        val magnitude = Math.pow(10.0, Math.floor(Math.log10(raw)))
        val unit = listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * magnitude >= raw * 0.999 } * magnitude
        val floor = Math.floor(low / unit) * unit
        val span = unit * Math.ceil((high - floor) / unit).coerceAtLeast(1.0)
        val steps = Math.round(span / unit).toInt()
        val width = right - left
        val height = bottom - top
        for (step in 0..steps) {
            val value = floor + unit * step
            if (horizontal) {
                val x = left + width * step / steps
                out.append("<line x1=\"${fmt(x)}\" y1=\"${fmt(top)}\" x2=\"${fmt(x)}\" y2=\"${fmt(bottom)}\" stroke=\"$textColor\" stroke-opacity=\".15\"/>")
                out.append("<text x=\"${fmt(x)}\" y=\"${fmt(bottom + font * 1.2)}\" text-anchor=\"middle\">${label(value)}</text>")
            } else {
                val y = bottom - height * step / steps
                out.append("<line x1=\"${fmt(left)}\" y1=\"${fmt(y)}\" x2=\"${fmt(right)}\" y2=\"${fmt(y)}\" stroke=\"$textColor\" stroke-opacity=\".15\"/>")
                out.append("<text x=\"${fmt(left - font * .4)}\" y=\"${fmt(y + font * .35)}\" text-anchor=\"end\">${label(value)}</text>")
            }
        }
        val slot = (if (horizontal) height else width) / categories.size
        categories.forEachIndexed { i, c ->
            if (horizontal) out.append("<text x=\"${fmt(left - font * .4)}\" y=\"${fmt(top + slot * (i + .5) + font * .35)}\" text-anchor=\"end\">${escape(c.take(8))}</text>")
            else out.append("<text x=\"${fmt(left + slot * (i + .5))}\" y=\"${fmt(bottom + font * 1.2)}\" text-anchor=\"middle\">${escape(c.take((slot / font * 1.8).toInt().coerceAtLeast(2)))}</text>")
        }
        series.forEachIndexed { s, data ->
            if (bars) {
                val thick = slot * .7 / series.size
                data.values.take(categories.size).forEachIndexed { i, v ->
                    val start = slot * i + slot * .15 + thick * s
                    val size = Math.abs(v) / span * (if (horizontal) width else height)
                    val zero = -floor / span * (if (horizontal) width else height)
                    val offset = if (v >= 0) zero else zero - size
                    if (horizontal) out.append("<rect class=\"mark\" x=\"${fmt(left + offset)}\" y=\"${fmt(top + start)}\" width=\"${fmt(size)}\" height=\"${fmt(thick)}\" fill=\"${data.color}\"/>")
                    else out.append("<rect class=\"mark\" x=\"${fmt(left + start)}\" y=\"${fmt(bottom - offset - size)}\" width=\"${fmt(thick)}\" height=\"${fmt(size)}\" fill=\"${data.color}\"/>")
                }
            } else {
                val coordinates = data.values.take(categories.size).mapIndexed { i, v ->
                    (left + slot * (i + .5)) to (bottom - (v - floor) / span * height)
                }
                val line = coordinates.joinToString(" ") { "${fmt(it.first)},${fmt(it.second)}" }
                if (kind.tag.startsWith("area")) out.append("<polygon class=\"mark\" points=\"${fmt(coordinates.first().first)},${fmt(bottom)} $line ${fmt(coordinates.last().first)},${fmt(bottom)}\" fill=\"${data.color}\" fill-opacity=\".4\"/>")
                out.append("<polyline class=\"mark\" points=\"$line\" fill=\"none\" stroke=\"${data.color}\" stroke-width=\"3\"/>")
                coordinates.forEach { out.append("<circle cx=\"${fmt(it.first)}\" cy=\"${fmt(it.second)}\" r=\"4\" fill=\"${data.color}\"/>") }
            }
        }
    }

    private fun label(v: Double): String = when {
        Math.abs(v) >= 1_000_000 -> fmt(v / 1_000_000) + "M"
        Math.abs(v) >= 10_000 -> fmt(v / 1000) + "k"
        else -> fmt(v)
    }
}
