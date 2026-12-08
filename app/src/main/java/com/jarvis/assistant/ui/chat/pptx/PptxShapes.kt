package com.jarvis.assistant.ui.chat.pptx

import org.w3c.dom.Element

/** SVG path data for PowerPoint preset and custom geometry. */
internal object PptxShapes {
    fun preset(name: String, w: Double, h: Double, adjust: Long?): String {
        fun poly(vararg points: Pair<Double, Double>) = points.mapIndexed { i, p -> "${if (i == 0) "M" else "L"}${fmt(p.first)} ${fmt(p.second)}" }.joinToString("") + "Z"
        val s = minOf(w, h)
        val a = s * (adjust ?: 25000L) / 100000.0
        val head = minOf(s * .5, w * .5)
        val tall = minOf(s * .5, h * .5)
        fun ellipse(cx: Double, cy: Double, rx: Double, ry: Double) =
            "M${fmt(cx - rx)} ${fmt(cy)}A${fmt(rx)} ${fmt(ry)} 0 1 0 ${fmt(cx + rx)} ${fmt(cy)}A${fmt(rx)} ${fmt(ry)} 0 1 0 ${fmt(cx - rx)} ${fmt(cy)}Z"
        fun regular(points: Int, inner: Double): String {
            val total = if (inner < 1) points * 2 else points
            val list = (0 until total).map { i ->
                val r = if (inner < 1 && i % 2 == 1) inner else 1.0
                val angle = -Math.PI / 2 + i * Math.PI * 2 / total
                (w / 2 + w / 2 * r * Math.cos(angle)) to (h / 2 + h / 2 * r * Math.sin(angle))
            }
            return poly(*list.toTypedArray())
        }
        return when (name) {
            "line", "straightConnector1" -> "M0 0L${fmt(w)} ${fmt(h)}"
            "bentConnector2" -> "M0 0L${fmt(w)} 0L${fmt(w)} ${fmt(h)}"
            "bentConnector3" -> "M0 0L${fmt(w / 2)} 0L${fmt(w / 2)} ${fmt(h)}L${fmt(w)} ${fmt(h)}"
            "curvedConnector2", "curvedConnector3" -> "M0 0C${fmt(w / 2)} 0 ${fmt(w / 2)} ${fmt(h)} ${fmt(w)} ${fmt(h)}"
            "triangle" -> poly(w * (adjust ?: 50000L) / 100000.0 to 0.0, w to h, 0.0 to h)
            "rtTriangle" -> poly(0.0 to 0.0, w to h, 0.0 to h)
            "diamond", "flowChartDecision" -> poly(w / 2 to 0.0, w to h / 2, w / 2 to h, 0.0 to h / 2)
            "parallelogram", "flowChartInputOutput" -> poly(a to 0.0, w to 0.0, w - a to h, 0.0 to h)
            "trapezoid" -> poly(a to 0.0, w - a to 0.0, w to h, 0.0 to h)
            "chevron" -> { val d = s * (adjust ?: 50000L) / 100000.0; poly(0.0 to 0.0, w - d to 0.0, w to h / 2, w - d to h, 0.0 to h, d to h / 2) }
            "homePlate" -> { val d = s * (adjust ?: 50000L) / 100000.0; poly(0.0 to 0.0, w - d to 0.0, w to h / 2, w - d to h, 0.0 to h) }
            "rightArrow" -> poly(0.0 to h * .25, w - head to h * .25, w - head to 0.0, w to h / 2, w - head to h, w - head to h * .75, 0.0 to h * .75)
            "leftArrow" -> poly(w to h * .25, head to h * .25, head to 0.0, 0.0 to h / 2, head to h, head to h * .75, w to h * .75)
            "upArrow" -> poly(w * .25 to h, w * .25 to tall, 0.0 to tall, w / 2 to 0.0, w to tall, w * .75 to tall, w * .75 to h)
            "downArrow" -> poly(w * .25 to 0.0, w * .25 to h - tall, 0.0 to h - tall, w / 2 to h, w to h - tall, w * .75 to h - tall, w * .75 to 0.0)
            "hexagon" -> poly(a to 0.0, w - a to 0.0, w to h / 2, w - a to h, a to h, 0.0 to h / 2)
            "pentagon" -> regular(5, 1.0)
            "octagon" -> { val d = s * .29; poly(d to 0.0, w - d to 0.0, w to d, w to h - d, w - d to h, d to h, 0.0 to h - d, 0.0 to d) }
            "star4" -> regular(4, .38)
            "star5" -> regular(5, .4)
            "star6" -> regular(6, .55)
            "star8" -> regular(8, .7)
            "star10", "star12", "star16", "star24", "star32" -> regular(16, .78)
            "plus", "mathPlus" -> poly(a to 0.0, w - a to 0.0, w - a to a, w to a, w to h - a, w - a to h - a, w - a to h, a to h, a to h - a, 0.0 to h - a, 0.0 to a, a to a)
            "donut" -> ellipse(w / 2, h / 2, w / 2, h / 2) + ellipse(w / 2, h / 2, maxOf(w / 2 - a, 0.0), maxOf(h / 2 - a, 0.0))
            "wave" -> "M0 ${fmt(h * .55)}C${fmt(w * .25)} ${fmt(-h * .1)} ${fmt(w * .45)} ${fmt(h * 1.1)} ${fmt(w * .72)} ${fmt(h * .35)}C${fmt(w * .88)} ${fmt(h * .02)} ${fmt(w * .96)} ${fmt(h * .2)} ${fmt(w)} ${fmt(h * .45)}L${fmt(w)} ${fmt(h * .85)}C${fmt(w * .76)} ${fmt(h * 1.1)} ${fmt(w * .45)} ${fmt(h * .1)} ${fmt(w * .18)} ${fmt(h * .82)}L0 ${fmt(h * .9)}Z"
            "teardrop" -> "M${fmt(w * .5)} 0C${fmt(w * .85)} ${fmt(h * .35)} ${fmt(w)} ${fmt(h * .65)} ${fmt(w * .5)} ${fmt(h)}C0 ${fmt(h * .65)} ${fmt(w * .15)} ${fmt(h * .35)} ${fmt(w * .5)} 0Z"
            "wedgeRectCallout" -> poly(0.0 to 0.0, w to 0.0, w to h, w * .42 to h, w * .29 to h * 1.12, w * .17 to h, 0.0 to h)
            "snip1Rect" -> poly(0.0 to 0.0, w - a to 0.0, w to a, w to h, 0.0 to h)
            "round2SameRect", "round1Rect" -> { val r = s * .167; "M0 ${fmt(h)}L0 ${fmt(r)}Q0 0 ${fmt(r)} 0L${fmt(w - r)} 0Q${fmt(w)} 0 ${fmt(w)} ${fmt(r)}L${fmt(w)} ${fmt(h)}Z" }
            else -> poly(0.0 to 0.0, w to 0.0, w to h, 0.0 to h)
        }
    }

    fun custom(geometry: Element, w: Double, h: Double): String {
        val out = StringBuilder()
        for (path in geometry.child("pathLst")?.children("path").orEmpty()) {
            val pw = path.num("w")?.takeIf { it > 0 }
            val ph = path.num("h")?.takeIf { it > 0 }
            val sx = if (pw != null) w / pw else 1 / 9525.0
            val sy = if (ph != null) h / ph else 1 / 9525.0
            fun point(e: Element) = "${fmt((e.num("x") ?: 0L) * sx)} ${fmt((e.num("y") ?: 0L) * sy)}"
            for (command in path.kids()) {
                val points = command.children("pt").joinToString(" ") { point(it) }
                when (command.tag) {
                    "moveTo" -> out.append('M').append(points)
                    "lnTo" -> out.append('L').append(points)
                    "cubicBezTo" -> out.append('C').append(points)
                    "quadBezTo" -> out.append('Q').append(points)
                    "close" -> out.append('Z')
                }
            }
        }
        return out.toString().ifEmpty { preset("rect", w, h, null) }
    }

    /** The SVG form of a CSS gradient written by the renderer. */
    fun gradient(id: String, css: String): String {
        val radial = css.startsWith("radial")
        val parts = splitTopLevel(css.substringAfter('(').dropLast(1))
        val stops = parts.drop(1).joinToString("") { p ->
            val cut = p.lastIndexOf(' ')
            "<stop offset=\"${p.substring(cut + 1)}\" stop-color=\"${p.substring(0, cut)}\"/>"
        }
        if (radial) return "<radialGradient id=\"$id\">$stops</radialGradient>"
        val angle = Math.toRadians((parts.first().removeSuffix("deg").toDoubleOrNull() ?: 180.0) - 90)
        val x = Math.cos(angle) / 2
        val y = Math.sin(angle) / 2
        return "<linearGradient id=\"$id\" x1=\"${fmt(.5 - x)}\" y1=\"${fmt(.5 - y)}\" x2=\"${fmt(.5 + x)}\" y2=\"${fmt(.5 + y)}\">$stops</linearGradient>"
    }

    private fun splitTopLevel(text: String): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        var start = 0
        text.forEachIndexed { i, c ->
            if (c == '(') depth++
            if (c == ')') depth--
            if (c == ',' && depth == 0) {
                out += text.substring(start, i)
                start = i + 1
            }
        }
        out += text.substring(start)
        return out
    }
}
