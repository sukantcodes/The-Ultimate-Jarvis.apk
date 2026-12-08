package com.jarvis.assistant.ui.chat.pptx

import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/** CSS pixels per point; one slide inch is 96 pixels. */
internal const val PT = 96.0 / 72.0

internal fun px(emu: Long): Double = Math.round(emu / 9525.0 * 100) / 100.0

internal fun fmt(v: Double): String =
    if (v == Math.rint(v)) v.toLong().toString() else String.format(Locale.US, "%.2f", v)

internal fun escape(text: String): String = buildString(text.length) {
    for (c in text) when (c) {
        '&' -> append("&amp;")
        '<' -> append("&lt;")
        '>' -> append("&gt;")
        '"' -> append("&quot;")
        '\t' -> append("&emsp;")
        else -> append(c)
    }
}

/** Theme colours of the viewer around the slides, as CSS values. */
class PptxViewerColors(val background: String, val text: String, val accent: String, val onAccent: String)

/**
 * Turns a .pptx into one HTML page that draws every slide as designed (master and layout art, backgrounds, shapes,
 * pictures, tables, charts and text) and replays its transitions and animations.
 *
 * [mediaUrl] maps a part inside the package, such as ppt/media/image1.png, to an address the page can load.
 */
object PptxHtmlRenderer {
    private const val MAX_SLIDES = 150

    class Deck(val html: String, val slideCount: Int)

    fun render(file: File, colors: PptxViewerColors, script: String, style: String, mediaUrl: (String) -> String): Deck =
        ZipFile(file).use { zip -> Renderer(PptxPackage(zip), mediaUrl).deck(colors, script, style) }

    private class Frame(val x: Long, val y: Long, val w: Long, val h: Long, val rotation: Double, val flipH: Boolean, val flipV: Boolean)

    /** A slide, layout or master together with its relationships. */
    private class Part(val root: Element, val rels: Map<String, Relationship>) {
        val tree: Element? = root.path("cSld", "spTree")
        val placeholders: List<Element> = tree?.deep("sp").orEmpty().filter { placeholder(it) != null }
    }

    private class Scene(val theme: PptxTheme, val slide: Part, val layout: Part?, val master: Part?, val number: Int, val textStyles: Element?, val defaults: Element?)

    private fun placeholder(shape: Element): Element? = shape.kids().firstOrNull { it.tag.startsWith("nv") }?.path("nvPr", "ph")

    private class Renderer(private val pkg: PptxPackage, private val mediaUrl: (String) -> String) {
        private var width = 12192000L
        private var height = 6858000L
        private var gradientId = 0

        fun deck(colors: PptxViewerColors, script: String, style: String): Deck {
            val main = "ppt/presentation.xml"
            val presentation = pkg.xml(main) ?: error("This presentation has no readable slides.")
            presentation.child("sldSz")?.let {
                width = it.num("cx")?.takeIf { v -> v > 0 } ?: width
                height = it.num("cy")?.takeIf { v -> v > 0 } ?: height
            }
            val rels = pkg.rels(main)
            val paths = presentation.child("sldIdLst")?.children("sldId").orEmpty().mapNotNull { rels[it.rel("id")]?.target }.take(MAX_SLIDES)
            val slides = StringBuilder()
            val data = ArrayList<String>()
            var count = 0
            for (path in paths) {
                val root = pkg.xml(path) ?: continue
                if (root.at("show") == "0") continue
                count++
                slides.append(slide(Part(root, pkg.rels(path)), count, presentation.child("defaultTextStyle")))
                data += "{\"tr\":${PptxTiming.transition(root)?.json() ?: "null"},\"steps\":[${PptxTiming.steps(root).joinToString(",") { it.json() }}]}"
            }
            require(count > 0) { "This presentation has no readable slides." }
            val w = fmt(px(width))
            val h = fmt(px(height))
            val threeTag = if (script.isNotBlank()) "<script src=\"https://appassets.jarvis.local/assets/three.min.js\"></script>" else ""
            val html = "<!doctype html><html><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no\">" +
                "<style>:root{--bg:${colors.background};--fg:${colors.text};--accent:${colors.accent};--on:${colors.onAccent};--w:${w}px;--h:${h}px}\n$style</style></head>" +
                "<body><main id=\"viewport\"><div id=\"stage\">$slides</div></main><section id=\"grid\" hidden></section>" +
                "<nav><div id=\"progress\"><i></i></div><div class=\"row\">" +
                "<button id=\"prev\" aria-label=\"Previous\">&#9664;</button><button id=\"play\">Play</button><span id=\"label\"></span>" +
                "<button id=\"motion\" aria-label=\"Toggle reduced motion\">3D Motion</button>" +
                "<button id=\"all\">All slides</button><button id=\"rotate\" aria-label=\"Rotate screen\">&#10530;</button><button id=\"next\" aria-label=\"Next\">&#9654;</button></div></nav>" +
                "<script>var DECK={w:$w,h:$h,slides:[${data.joinToString(",")}]};</script>$threeTag<script>$script</script></body></html>"
            return Deck(html, count)
        }

        private fun related(part: Part, type: String): Pair<String, Part>? {
            val target = part.rels.values.firstOrNull { it.type == type }?.target ?: return null
            val root = pkg.xml(target) ?: return null
            return target to Part(root, pkg.rels(target))
        }

        private fun slide(slide: Part, number: Int, defaults: Element?): String {
            val layout = related(slide, "slideLayout")?.second
            val master = layout?.let { related(it, "slideMaster")?.second }
            val themeRoot = master?.let { m -> m.rels.values.firstOrNull { it.type == "theme" }?.let { pkg.xml(it.target) } }
                ?: pkg.xml("ppt/theme/theme1.xml")
            val override = slide.root.path("clrMapOvr", "overrideClrMapping")
            val theme = PptxTheme(themeRoot, override ?: master?.root?.child("clrMap"))
            val scene = Scene(theme, slide, layout, master, number, master?.root?.child("txStyles"), defaults)

            var background = "background:#fff;"
            for (part in listOfNotNull(slide, layout, master)) {
                val bg = part.root.path("cSld", "bg") ?: continue
                val css = bg.child("bgPr")?.let { backgroundCss(it, theme, part) }
                    ?: bg.child("bgRef")?.let { ref -> theme.color(ref)?.let { "background:${it.css()};" } }
                if (css != null) {
                    background = css
                    break
                }
            }
            val accentHex = theme.schemeHex("accent2")
            val primaryHex = theme.schemeHex("accent1")
            val out = StringBuilder("<div class=\"slide\" data-i=\"${number - 1}\" data-accent=\"#$accentHex\" data-primary=\"#$primaryHex\" style=\"$background\">")
            val showMaster = slide.root.at("showMasterSp") != "0"
            if (showMaster && layout?.root?.at("showMasterSp") != "0") master?.let { tree(out, it, scene, inherited = true) }
            if (showMaster) layout?.let { tree(out, it, scene, inherited = true) }
            tree(out, slide, scene, inherited = false)
            return out.append("</div>").toString()
        }

        private fun backgroundCss(props: Element, theme: PptxTheme, part: Part): String? {
            props.child("blipFill")?.let { fill ->
                val url = media(fill.child("blip"), part) ?: return null
                return "background:url('$url') center/100% 100% no-repeat;"
            }
            return fillCss(props, theme)?.let { "background:$it;" }
        }

        private fun media(blip: Element?, part: Part): String? {
            val target = part.rels[blip?.rel("embed") ?: return null]?.target ?: return null
            if (!pkg.has(target)) return null
            if (target.substringAfterLast('.').lowercase() in listOf("emf", "wmf", "wdp", "tif", "tiff")) return null
            return mediaUrl(target)
        }

        /** A CSS background for the fill declared directly in [props]; null when it declares none or no fill. */
        private fun fillCss(props: Element, theme: PptxTheme, placeholder: Rgba? = null): String? {
            props.child("solidFill")?.let { return theme.color(it, placeholder)?.css() }
            val gradient = props.child("gradFill") ?: return props.child("pattFill")?.let { theme.color(it.child("fgClr"))?.css() }
            val stops = gradient.child("gsLst")?.children("gs").orEmpty()
                .sortedBy { it.num("pos") ?: 0L }
                .mapNotNull { gs -> theme.color(gs, placeholder)?.let { "${it.css()} ${fmt((gs.num("pos") ?: 0L) / 1000.0)}%" } }
            if (stops.isEmpty()) return null
            if (stops.size == 1) return stops[0].substringBefore(' ')
            if (gradient.child("path") != null) return "radial-gradient(circle,${stops.joinToString(",")})"
            val angle = (gradient.child("lin")?.num("ang") ?: 5400000L) / 60000.0 + 90
            return "linear-gradient(${fmt(angle)}deg,${stops.joinToString(",")})"
        }

        private fun tree(out: StringBuilder, part: Part, scene: Scene, inherited: Boolean) {
            val tree = part.tree ?: return
            for (node in tree.kids()) element(out, node, part, scene, inherited)
        }

        private fun element(out: StringBuilder, node: Element, part: Part, scene: Scene, inherited: Boolean) {
            when (node.tag) {
                "sp", "cxnSp" -> if (!(inherited && placeholder(node) != null)) shape(out, node, part, scene, inherited)
                "pic" -> if (!(inherited && placeholder(node) != null)) picture(out, node, part, scene, inherited)
                "grpSp" -> group(out, node, part, scene, inherited)
                "graphicFrame" -> graphic(out, node, part, scene, inherited)
                "AlternateContent" -> (node.child("Fallback") ?: node.child("Choice"))?.kids()?.forEach { element(out, it, part, scene, inherited) }
            }
        }

        private fun identity(node: Element): Element? = node.kids().firstOrNull { it.tag.startsWith("nv") }?.child("cNvPr")

        private fun frame(xfrm: Element?): Frame? {
            val off = xfrm?.child("off") ?: return null
            val ext = xfrm.child("ext") ?: return null
            return Frame(
                off.num("x") ?: 0, off.num("y") ?: 0, ext.num("cx") ?: 0, ext.num("cy") ?: 0,
                (xfrm.num("rot") ?: 0L) / 60000.0, xfrm.flag("flipH") == true, xfrm.flag("flipV") == true
            )
        }

        private fun open(out: StringBuilder, node: Element, f: Frame, inherited: Boolean, extra: String = "") {
            val cNvPr = identity(node)
            val id = if (inherited) "" else " data-id=\"${escape(cNvPr?.at("id").orEmpty())}\""
            val rawName = cNvPr?.at("name").orEmpty()
            val j3dTag = when {
                rawName.startsWith("JarvisGLB:") -> " data-j3d=\"${escape(rawName.removePrefix("JarvisGLB:"))}\""
                rawName.startsWith("Jarvis3D:") && rawName.endsWith(":0") -> " data-j3d=\"${escape(rawName.removePrefix("Jarvis3D:").substringBefore(':'))}\""
                else -> ""
            }
            val rotate = if (f.rotation != 0.0) "transform:rotate(${fmt(f.rotation)}deg);" else ""
            out.append("<div class=\"el\"$id$j3dTag style=\"left:${fmt(px(f.x))}px;top:${fmt(px(f.y))}px;width:${fmt(px(f.w))}px;height:${fmt(px(f.h))}px;$rotate$extra\"><div class=\"fx\">")
        }

        private fun close(out: StringBuilder) {
            out.append("</div></div>")
        }

        private fun matching(candidates: List<Element>, ph: Element): Element? {
            val index = ph.at("idx")
            val type = ph.at("type") ?: "body"
            fun family(t: String) = when (t) { "ctrTitle" -> "title"; "subTitle", "obj" -> "body"; else -> t }
            return candidates.firstOrNull { index != null && placeholder(it)?.at("idx") == index }
                ?: candidates.firstOrNull { family(placeholder(it)?.at("type") ?: "body") == family(type) }
        }

        private fun shape(out: StringBuilder, node: Element, part: Part, scene: Scene, inherited: Boolean) {
            if (identity(node)?.flag("hidden") == true) return
            val ph = placeholder(node)
            val fromLayout = ph?.let { p -> scene.layout?.let { matching(it.placeholders, p) } }
            val fromMaster = ph?.let { p ->
                val effective = fromLayout?.let { placeholder(it) } ?: p
                scene.master?.let { matching(it.placeholders, effective) }
            }
            val chain = listOfNotNull(node, fromLayout, fromMaster)
            val props = chain.mapNotNull { it.child("spPr") }
            val f = props.firstNotNullOfOrNull { frame(it.child("xfrm")) } ?: return
            val styleRef = node.child("style")
            val body = node.child("txBody")
            val geometry = props.firstNotNullOfOrNull { p -> p.kids().firstOrNull { it.tag == "prstGeom" || it.tag == "custGeom" } }

            val fillOwner = props.firstOrNull { p -> p.kids().any { it.tag.endsWith("Fill") } }
            val reference = styleRef?.child("fillRef")?.takeIf { (it.num("idx") ?: 0L) > 0 }
            val fill = when {
                node.tag == "cxnSp" || fillOwner?.child("noFill") != null -> null
                fillOwner != null -> fillCss(fillOwner, scene.theme)
                else -> reference?.let { scene.theme.color(it)?.css() }
            }
            val image = fillOwner?.child("blipFill")?.let { media(it.child("blip"), part) }
            val lineOwner = props.firstNotNullOfOrNull { it.child("ln") }
            val lineRef = styleRef?.child("lnRef")?.takeIf { (it.num("idx") ?: 0L) > 0 }
            val stroke = when {
                lineOwner?.child("noFill") != null -> null
                else -> scene.theme.color(lineOwner?.child("solidFill")) ?: scene.theme.color(lineOwner?.first("gs")) ?: lineRef?.let { scene.theme.color(it) }
            }
            val strokeWidth = if (stroke == null) 0.0 else maxOf(px(lineOwner?.num("w") ?: 9525L), 1.0)
            val shadow = props.firstNotNullOfOrNull { it.child("effectLst") }?.child("outerShdw")?.let { s ->
                val color = scene.theme.color(s) ?: return@let null
                val distance = px(s.num("dist") ?: 0L)
                val direction = Math.toRadians((s.num("dir") ?: 0L) / 60000.0)
                "filter:drop-shadow(${fmt(distance * Math.cos(direction))}px ${fmt(distance * Math.sin(direction))}px ${fmt(px(s.num("blurRad") ?: 0L) / 2)}px ${color.css()});"
            }.orEmpty()

            open(out, node, f, inherited)
            val hasText = PptxText.hasText(body)
            val hasPaint = fill != null || stroke != null || image != null
            // An empty placeholder is only an editing prompt in PowerPoint; a slide show leaves it blank.
            if (hasPaint) {
                val flip = if (f.flipH || f.flipV) "transform:scale(${if (f.flipH) -1 else 1},${if (f.flipV) -1 else 1});" else ""
                out.append("<div class=\"paint\" style=\"$shadow$flip\">")
                out.append(paint(geometry, if (node.tag == "cxnSp" && geometry == null) "line" else null, f, fill, image, stroke, strokeWidth, lineOwner))
                out.append("</div>")
            }
            if (hasText && body != null) {
                val type = ph?.at("type") ?: fromLayout?.let { placeholder(it)?.at("type") } ?: if (ph != null) "body" else null
                val title = type == "title" || type == "ctrTitle"
                val styles = ArrayList<Element>()
                chain.forEach { s -> s.path("txBody", "lstStyle")?.let { styles += it } }
                if (ph != null) {
                    val name = if (title) "titleStyle" else if (type == "body" || type == "subTitle" || type == "obj") "bodyStyle" else "otherStyle"
                    scene.textStyles?.child(name)?.let { styles += it }
                } else {
                    scene.defaults?.let { styles += it }
                    scene.textStyles?.child("otherStyle")?.let { styles += it }
                }
                val styleColor = scene.theme.color(styleRef?.child("fontRef"))
                val fallback = Rgba.of(scene.theme.schemeHex("tx1"))
                val bodyProps = chain.mapNotNull { it.path("txBody", "bodyPr") }
                out.append(PptxText.render(body, bodyProps, TextContext(scene.theme, styles, fallback, title, scene.number, styleColor)))
            }
            close(out)
        }

        private fun paint(
            geometry: Element?, forced: String?, f: Frame, fill: String?, image: String?,
            stroke: Rgba?, strokeWidth: Double, line: Element?
        ): String {
            val w = maxOf(px(f.w), 0.01)
            val h = maxOf(px(f.h), 0.01)
            val name = forced ?: geometry?.at("prst") ?: if (geometry?.tag == "custGeom") "custom" else "rect"
            val dash = when (line?.child("prstDash")?.at("val")) { "dash", "lgDash", "sysDash" -> "dashed"; "dot", "sysDot" -> "dotted"; else -> "solid" }
            val adjust = geometry?.first("gd")?.at("fmla")?.removePrefix("val ")?.toLongOrNull()
            val radius = when (name) {
                "rect", "flowChartProcess" -> "0"
                "ellipse", "flowChartConnector" -> "50%"
                "roundRect", "flowChartAlternateProcess" -> fmt(minOf(w, h) * (adjust ?: 16667L) / 100000.0) + "px"
                "flowChartTerminator" -> fmt(h / 2) + "px"
                else -> null
            }
            if (radius != null) {
                val background = if (image != null) "url('$image') center/cover no-repeat" else fill ?: "transparent"
                val border = if (stroke != null) "border:${fmt(strokeWidth)}px $dash ${stroke.css()};" else ""
                return "<div style=\"width:100%;height:100%;border-radius:$radius;background:$background;$border\"></div>"
            }
            val paths = if (name == "custom") PptxShapes.custom(geometry!!, w, h) else PptxShapes.preset(name, w, h, adjust)
            var definition = ""
            val paint = when {
                name == "line" || name.endsWith("Connector1") || name.startsWith("straightConnector") || name.startsWith("bentConnector") || name.startsWith("curvedConnector") -> "none"
                fill == null -> "none"
                fill.startsWith("linear-gradient") || fill.startsWith("radial-gradient") -> {
                    val id = "g${gradientId++}"
                    definition = PptxShapes.gradient(id, fill)
                    "url(#$id)"
                }
                else -> fill
            }
            val outline = if (stroke != null) " stroke=\"${stroke.css()}\" stroke-width=\"${fmt(strokeWidth)}\"" + (if (dash != "solid") " stroke-dasharray=\"${if (dash == "dashed") "8 5" else "2 4"}\"" else "") else ""
            var markers = ""
            if (stroke != null) {
                val head = line?.child("headEnd")?.at("type")?.takeIf { it != "none" }
                val tail = line?.child("tailEnd")?.at("type")?.takeIf { it != "none" }
                if (head != null || tail != null) {
                    val id = "m${gradientId++}"
                    definition += "<marker id=\"$id\" viewBox=\"0 0 10 10\" refX=\"8\" refY=\"5\" markerWidth=\"5\" markerHeight=\"5\" orient=\"auto-start-reverse\"><path d=\"M0 0L10 5L0 10Z\" fill=\"${stroke.css()}\"/></marker>"
                    if (head != null) markers += " marker-start=\"url(#$id)\""
                    if (tail != null) markers += " marker-end=\"url(#$id)\""
                }
            }
            return "<svg viewBox=\"0 0 ${fmt(w)} ${fmt(h)}\" preserveAspectRatio=\"none\" width=\"${fmt(w)}\" height=\"${fmt(h)}\" overflow=\"visible\"><defs>$definition</defs>" +
                "<path d=\"$paths\" fill=\"$paint\" fill-rule=\"evenodd\"$outline$markers/></svg>"
        }

        private fun picture(out: StringBuilder, node: Element, part: Part, scene: Scene, inherited: Boolean) {
            if (identity(node)?.flag("hidden") == true) return
            val ph = placeholder(node)
            val props = listOfNotNull(
                node.child("spPr"),
                ph?.let { p -> scene.layout?.let { matching(it.placeholders, p) } }?.child("spPr")
            )
            val f = props.firstNotNullOfOrNull { frame(it.child("xfrm")) } ?: return
            val fill = node.child("blipFill") ?: return
            val url = media(fill.child("blip"), part)
            val shapeName = props.firstOrNull()?.child("prstGeom")?.at("prst")
            val radius = when (shapeName) { "ellipse" -> "50%"; "roundRect" -> fmt(minOf(px(f.w), px(f.h)) * .1667) + "px"; else -> "0" }
            val border = props.firstOrNull()?.child("ln")?.let { ln -> scene.theme.color(ln.child("solidFill"))?.let { "border:${fmt(maxOf(px(ln.num("w") ?: 9525L), 1.0))}px solid ${it.css()};" } }.orEmpty()
            val shadow = props.firstOrNull()?.path("effectLst", "outerShdw")?.let { s -> scene.theme.color(s)?.let { "box-shadow:0 ${fmt(px(s.num("dist") ?: 0L))}px ${fmt(px(s.num("blurRad") ?: 0L))}px ${it.css()};" } }.orEmpty()
            open(out, node, f, inherited)
            val flip = if (f.flipH || f.flipV) "transform:scale(${if (f.flipH) -1 else 1},${if (f.flipV) -1 else 1});" else ""
            out.append("<div class=\"crop\" style=\"border-radius:$radius;$border$shadow$flip\">")
            if (url == null) {
                out.append("<div class=\"missing\">Picture format not supported on this device</div>")
            } else {
                val rect = fill.child("srcRect")
                fun side(n: String) = (rect?.num(n) ?: 0L) / 100000.0
                val visibleW = (1 - side("l") - side("r")).coerceAtLeast(0.01)
                val visibleH = (1 - side("t") - side("b")).coerceAtLeast(0.01)
                val opacity = fill.child("blip")?.child("alphaModFix")?.num("amt")?.let { "opacity:${fmt(it / 100000.0)};" }.orEmpty()
                out.append("<img src=\"$url\" alt=\"${escape(identity(node)?.at("descr").orEmpty())}\" style=\"width:${fmt(100 / visibleW)}%;height:${fmt(100 / visibleH)}%;")
                    .append("left:${fmt(-side("l") / visibleW * 100)}%;top:${fmt(-side("t") / visibleH * 100)}%;$opacity\">")
            }
            out.append("</div>")
            close(out)
        }

        private fun group(out: StringBuilder, node: Element, part: Part, scene: Scene, inherited: Boolean) {
            val xfrm = node.path("grpSpPr", "xfrm")
            val f = frame(xfrm)
            if (f == null) {
                node.kids().forEach { element(out, it, part, scene, inherited) }
                return
            }
            val childOff = xfrm?.child("chOff")
            val childExt = xfrm?.child("chExt")
            val cx = childExt?.num("cx")?.takeIf { it > 0 } ?: f.w.coerceAtLeast(1)
            val cy = childExt?.num("cy")?.takeIf { it > 0 } ?: f.h.coerceAtLeast(1)
            open(out, node, f, inherited)
            val sx = f.w.toDouble() / cx
            val sy = f.h.toDouble() / cy
            out.append("<div class=\"group\" style=\"transform:scale(${String.format(Locale.US, "%.6f", sx)},${String.format(Locale.US, "%.6f", sy)}) ")
                .append("translate(${fmt(-px(childOff?.num("x") ?: 0L))}px,${fmt(-px(childOff?.num("y") ?: 0L))}px)\">")
            node.kids().forEach { element(out, it, part, scene, inherited) }
            out.append("</div>")
            close(out)
        }

        private fun graphic(out: StringBuilder, node: Element, part: Part, scene: Scene, inherited: Boolean) {
            val f = frame(node.child("xfrm")) ?: return
            val data = node.path("graphic", "graphicData") ?: return
            val table = data.child("tbl")
            val chartRef = data.child("chart")?.rel("id")
            val diagram = data.child("relIds") != null
            when {
                table != null -> {
                    open(out, node, f, inherited, "height:auto;min-height:${fmt(px(f.h))}px;")
                    out.append(table(table, scene))
                    close(out)
                }
                chartRef != null -> {
                    val chart = part.rels[chartRef]?.target?.let { pkg.xml(it) }
                    val text = "#" + scene.theme.schemeHex("tx1")
                    open(out, node, f, inherited)
                    out.append(chart?.let { PptxChart.svg(it, scene.theme, px(f.w), px(f.h), text) } ?: "<div class=\"missing\">Chart</div>")
                    close(out)
                }
                diagram -> {
                    // SmartArt keeps a ready-drawn copy of itself in a drawing part.
                    val number = data.child("relIds")?.rel("dm")?.let { part.rels[it]?.target }?.substringAfterLast("/data")?.substringBefore('.')
                    val drawing = part.rels.values.filter { it.type == "diagramDrawing" }
                        .let { all -> all.firstOrNull { it.target.endsWith("drawing$number.xml") } ?: all.firstOrNull() }
                    val root = drawing?.let { pkg.xml(it.target) }
                    val shapes = root?.child("spTree") ?: return
                    open(out, node, f, inherited)
                    val drawingPart = Part(root, pkg.rels(drawing.target))
                    shapes.children("sp").forEach { shape(out, it, drawingPart, scene, inherited = true) }
                    close(out)
                }
            }
        }

        private fun table(table: Element, scene: Scene): String {
            val columns = table.child("tblGrid")?.children("gridCol").orEmpty()
            val props = table.child("tblPr")
            val styled = props?.child("tableStyleId") != null
            val header = props?.flag("firstRow") == true
            val banded = props?.flag("bandRow") == true
            val accent = Rgba.of(scene.theme.schemeHex("accent1"))
            val out = StringBuilder("<table><colgroup>")
            columns.forEach { out.append("<col style=\"width:${fmt(px(it.num("w") ?: 0L))}px\">") }
            out.append("</colgroup>")
            table.children("tr").forEachIndexed { r, row ->
                out.append("<tr style=\"height:${fmt(px(row.num("h") ?: 0L))}px\">")
                for (cell in row.children("tc")) {
                    if (cell.flag("hMerge") == true || cell.flag("vMerge") == true) continue
                    val tcPr = cell.child("tcPr")
                    var fill = tcPr?.let { fillCss(it, scene.theme) }
                    var text = Rgba.of(scene.theme.schemeHex("tx1"))
                    var weight = ""
                    if (fill == null && tcPr?.child("noFill") == null && styled) {
                        if (header && r == 0) {
                            fill = accent.css()
                            text = Rgba(255, 255, 255)
                            weight = "font-weight:700;"
                        } else {
                            val strong = banded && (r - if (header) 1 else 0) % 2 == 0
                            fill = Rgba(accent.r, accent.g, accent.b, if (strong) .22 else .09).css()
                        }
                    }
                    val borders = StringBuilder()
                    for ((tag, side) in listOf("lnL" to "left", "lnR" to "right", "lnT" to "top", "lnB" to "bottom")) {
                        val ln = tcPr?.child(tag)
                        val color = scene.theme.color(ln?.child("solidFill"))
                        if (color != null) borders.append("border-$side:${fmt(maxOf(px(ln?.num("w") ?: 9525L), 1.0))}px solid ${color.css()};")
                        else if (styled && ln == null) borders.append("border-$side:1px solid #fff;")
                    }
                    val span = (cell.num("gridSpan")?.let { " colspan=\"$it\"" } ?: "") + (cell.num("rowSpan")?.let { " rowspan=\"$it\"" } ?: "")
                    val anchor = when (tcPr?.at("anchor")) { "ctr" -> "middle"; "b" -> "bottom"; else -> "top" }
                    out.append("<td$span style=\"background:${fill ?: "transparent"};vertical-align:$anchor;$weight$borders\">")
                    cell.child("txBody")?.let { body ->
                        val styles = listOfNotNull(body.child("lstStyle"), scene.defaults)
                        out.append(PptxText.render(body, listOfNotNull(body.child("bodyPr")), TextContext(scene.theme, styles, text, false, scene.number), cell = true))
                    }
                    out.append("</td>")
                }
                out.append("</tr>")
            }
            return out.append("</table>").toString()
        }
    }
}
