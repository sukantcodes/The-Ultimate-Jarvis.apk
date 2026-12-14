package com.jarvis.assistant.pdfintel

import org.json.JSONObject
import java.util.Locale

/**
 * Turns the plan's figure requests into inline SVG, entirely on the device: a diagram request carries the SVG itself, a chart request
 * carries a small JSON spec that is drawn here. Requests that cannot be drawn are reported, never faked.
 */
object PdfAssetResolver {
    data class Resolved(val svgBySlot: Map<String, String>, val failures: Map<String, String>)

    private val SVG_SCRIPT = Regex("<script\\b.*?</script\\s*>|\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*')|<foreignObject\\b.*?</foreignObject\\s*>|(xlink:)?href\\s*=\\s*([\"'])\\s*(https?:)?//[^\"']*\\3", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    fun resolve(requests: List<PdfAssetRequest>, library: PdfLibrary? = null, styleId: String? = null): Resolved {
        val theme = if (library != null && styleId != null) library.chartTheme(styleId) else PdfChartTheme.DEFAULT
        val ok = LinkedHashMap<String, String>()
        val bad = LinkedHashMap<String, String>()
        for (r in requests) {
            val svg = when (r.kind) {
                PdfAssetKind.SVG_DIAGRAM -> diagram(r.spec)
                PdfAssetKind.DATA_CHART -> chart(r.spec, theme)
                PdfAssetKind.LIBRARY_DIAGRAM -> library?.diagram(r.spec.trim())
            }
            if (svg != null) ok[r.slotId] = svg else bad[r.slotId] = when (r.kind) {
                PdfAssetKind.LIBRARY_DIAGRAM -> "no ready-made diagram named \"${r.spec.take(40)}\" exists"
                PdfAssetKind.SVG_DIAGRAM -> "the diagram did not contain valid SVG"
                PdfAssetKind.DATA_CHART -> "the chart data was invalid"
            }
        }
        return Resolved(ok, bad)
    }

    /** Accepts an `<svg>` element, strips anything active, and forces a responsive size so the aspect ratio is preserved. */
    fun diagram(spec: String): String? = cleanSvg(spec)?.let { responsive(it) }

    /** The `<svg>` element of [raw] with scripts, handlers, foreign objects and remote references removed; null when there is none or it has no viewBox. */
    fun cleanSvg(raw: String): String? {
        val start = raw.indexOf("<svg", ignoreCase = true)
        val end = raw.lastIndexOf("</svg>", ignoreCase = true)
        if (start < 0 || end < start) return null
        val svg = SVG_SCRIPT.replace(raw.substring(start, end + 6), "")
        return if (Regex("viewBox\\s*=", RegexOption.IGNORE_CASE).containsMatchIn(svg.substringBefore('>'))) svg else null
    }

    /** Scales with its container and keeps its aspect ratio. */
    fun responsive(svg: String): String = svg.replaceFirst(Regex("<svg\\b", RegexOption.IGNORE_CASE), "<svg preserveAspectRatio=\"xMidYMid meet\" style=\"max-width:100%;height:auto\"")

    /** `{"type":"bar"|"line","title":"..","labels":[..],"series":[{"name":"..","values":[..]}]}` drawn as accessible SVG. */
    fun chart(spec: String, theme: PdfChartTheme = PdfChartTheme.DEFAULT): String? {
        val o = try { JSONObject(spec.substring(spec.indexOf('{').coerceAtLeast(0), spec.lastIndexOf('}') + 1)) } catch (e: Exception) { return null }
        val labels = o.optJSONArray("labels").strings()
        val seriesArr = o.optJSONArray("series") ?: return null
        val series = (0 until seriesArr.length()).mapNotNull { i ->
            val s = seriesArr.optJSONObject(i) ?: return@mapNotNull null
            val v = s.optJSONArray("values") ?: return@mapNotNull null
            s.optString("name", "Series ${i + 1}") to List(v.length()) { k -> v.optDouble(k, Double.NaN) }
        }
        if (labels.isEmpty() || series.isEmpty() || series.any { (_, v) -> v.size != labels.size || v.any { it.isNaN() || it.isInfinite() } }) return null
        val line = o.optString("type", "bar").equals("line", true)
        val w = 640.0; val h = 360.0; val left = 56.0; val right = 16.0; val top = 36.0; val bottom = 56.0
        val maxV = series.flatMap { it.second }.max().let { if (it <= 0.0) 1.0 else it }
        val minV = minOf(0.0, series.flatMap { it.second }.min())
        val span = maxV - minV
        fun y(v: Double) = top + (h - top - bottom) * (1 - (v - minV) / span)
        fun fmt(d: Double) = String.format(Locale.US, "%.1f", d)
        val plotW = w - left - right
        val step = plotW / labels.size
        val sb = StringBuilder("<svg viewBox=\"0 0 ${w.toInt()} ${h.toInt()}\" preserveAspectRatio=\"xMidYMid meet\" style=\"max-width:100%;height:auto\" role=\"img\" aria-label=\"${PdfHtmlComposer.escape(o.optString("title", "Chart"))}\" xmlns=\"http://www.w3.org/2000/svg\" font-family=\"sans-serif\" font-size=\"11\" fill=\"${theme.text}\">")
        o.optString("title").takeIf { it.isNotBlank() }?.let { sb.append("<text x=\"${fmt(w / 2)}\" y=\"20\" text-anchor=\"middle\" font-size=\"14\" font-weight=\"bold\">${PdfHtmlComposer.escape(it)}</text>") }
        for (t in 0..4) {
            val v = minV + span * t / 4; val yy = y(v)
            sb.append("<line x1=\"$left\" y1=\"${fmt(yy)}\" x2=\"${fmt(w - right)}\" y2=\"${fmt(yy)}\" stroke=\"${theme.grid}\" stroke-width=\"0.7\"/><text x=\"${left - 6}\" y=\"${fmt(yy + 4)}\" text-anchor=\"end\">${fmt(v).removeSuffix(".0")}</text>")
        }
        labels.forEachIndexed { i, l -> sb.append("<text x=\"${fmt(left + step * (i + 0.5))}\" y=\"${fmt(h - bottom + 16)}\" text-anchor=\"middle\">${PdfHtmlComposer.escape(l.take(14))}</text>") }
        series.forEachIndexed { si, (name, vals) ->
            val color = theme.series[si % theme.series.size]
            if (line) {
                val pts = vals.mapIndexed { i, v -> "${fmt(left + step * (i + 0.5))},${fmt(y(v))}" }.joinToString(" ")
                sb.append("<polyline points=\"$pts\" fill=\"none\" stroke=\"$color\" stroke-width=\"2.2\"/>")
                vals.forEachIndexed { i, v -> sb.append("<circle cx=\"${fmt(left + step * (i + 0.5))}\" cy=\"${fmt(y(v))}\" r=\"3.2\" fill=\"$color\"/>") }
            } else {
                val bw = step * 0.7 / series.size
                vals.forEachIndexed { i, v ->
                    val x = left + step * i + step * 0.15 + bw * si
                    val top0 = y(maxOf(v, 0.0)); val base = y(0.0)
                    sb.append("<rect x=\"${fmt(x)}\" y=\"${fmt(minOf(top0, base))}\" width=\"${fmt(bw)}\" height=\"${fmt(kotlin.math.abs(base - top0))}\" fill=\"$color\"><title>${PdfHtmlComposer.escape(name)}: ${fmt(v)}</title></rect>")
                }
            }
        }
        if (series.size > 1) series.forEachIndexed { si, (name, _) ->
            sb.append("<rect x=\"${left + 90 * si}\" y=\"${h - 14}\" width=\"10\" height=\"10\" fill=\"${theme.series[si % theme.series.size]}\"/><text x=\"${left + 90 * si + 14}\" y=\"${h - 5}\">${PdfHtmlComposer.escape(name.take(12))}</text>")
        }
        sb.append("</svg>")
        return sb.toString()
    }
}
