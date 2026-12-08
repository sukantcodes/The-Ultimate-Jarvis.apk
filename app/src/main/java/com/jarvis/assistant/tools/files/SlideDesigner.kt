package com.jarvis.assistant.tools.files

import java.util.Locale

/**
 * Designed 16:9 PowerPoint decks across 140+ composable structural designs (14 families + 16 shared PDF designs).
 * The writer supplies text only; cover composition, title chrome, card geometry, background art, tables, charts,
 * font pairing, WCAG AA contrast, and Hindi/Bengali typography adapt automatically.
 */
internal object SlideDesigner {
    private const val P = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
    private const val PSLD = "$P ${SlideTransitions.NS_DECLS} ${Slide3DLibrary.NS_AM3D}"
    private const val TREE = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>"
    private const val W = 960.0
    private const val H = 540.0

    internal fun emu(v: Double) = SlideTypography.emu(v)

    internal class Slide(
        val title: String,
        val tags: Map<String, String>,
        val points: List<String>,
        val quotes: List<String>,
        val rows: List<List<String>>,
        val pictures: List<Block.Image>,
        val notes: String
    )

    internal class Deck(
        val style: PdfStyle,
        val slides: List<Slide>,
        val marked: Boolean,
        val design: SlideDesign = SlideCatalog.byName(style.name) ?: SlideCatalog.allDesigns.first(),
        val motionMood: String? = design.motionTheme,
        val hasExplicitMood: Boolean = false,
        val object3dHint: String? = null
    )

    private val tag = Regex("^\\[(AGENDA|SECTION|TIMELINE|COMPARE|CHART|QUOTE|FULL|STEPS|CLOSING|3D)\\b\\s*:?\\s*([^\\]]*)]$", RegexOption.IGNORE_CASE)
    private val setting = Regex("(?i)^(design|theme|palette|colors?|motion|mood|3d)\\s*:\\s*(.+?)\\s*$")
    private val divider = Regex("(?m)^\\s*---+\\s*$")
    private val closingTitle = Regex("(?i)thank|question|next step|contact|conclusion|धन्यवाद|ধন্যবাদ")

    internal fun deck(content: String): Deck {
        val (unmarked, marked) = JarvisMark.split(content)
        var lines = unmarked.replace("\r", "").trim().lines()
        if (lines.size > 2 && lines.first().trim().startsWith("```") && lines.last().trim() == "```") {
            lines = lines.subList(1, lines.size - 1)
        }
        val settings = HashMap<String, String>()
        var start = 0
        while (start < lines.size) {
            val t = lines[start].trim().replace("**", "")
            val m = setting.find(t)
            if (m != null) {
                val key = m.groupValues[1].lowercase(Locale.ROOT).let { if (it == "color") "colors" else it }
                settings[key] = m.groupValues[2].trim()
            } else if (t.isNotEmpty() && !divider.matches(t)) {
                break
            }
            start++
        }
        var body = lines.drop(start).joinToString("\n")
        if (!divider.containsMatchIn(body) && Regex("(?m)^##\\s").findAll(body).count() >= 2) {
            body = body.replace(Regex("(?m)^(?=##\\s)"), "---\n")
        }
        val slides = body.split(divider).map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(body.trim()) }.map { slide(it) }
        val firstTitle = slides.firstOrNull()?.title.orEmpty()
        val paletteSpec = settings["palette"] ?: settings["colors"]
        val mood = settings["motion"] ?: settings["mood"]
        val resolvedDesign = SlideCatalog.resolve(settings["design"], settings["theme"], paletteSpec, mood, firstTitle)
        val legacyStyle = PdfStyle.of(settings["design"], settings["theme"], firstTitle)
        return Deck(
            style = legacyStyle,
            slides = slides,
            marked = marked,
            design = resolvedDesign,
            motionMood = SlideCatalog.normalizeMotionMood(mood) ?: resolvedDesign.motionTheme,
            hasExplicitMood = !mood.isNullOrBlank(),
            object3dHint = settings["3d"]
        )
    }

    private fun slide(text: String): Slide {
        val split = Regex("(?im)^Notes?:\\s*").split(text, limit = 2)
        val tags = LinkedHashMap<String, String>()
        val points = ArrayList<String>()
        val quotes = ArrayList<String>()
        val rows = ArrayList<List<String>>()
        val pictures = ArrayList<Block.Image>()
        var title: String? = null
        for (raw in split[0].lines()) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            val mark = tag.find(t)
            if (mark != null) { tags[mark.groupValues[1].uppercase(Locale.ROOT)] = RichText.plain(mark.groupValues[2].trim()); continue }
            val picture = RichText.picture.find(t)
            if (picture != null) { pictures += Block.Image(picture.groupValues[1].trim(), picture.groupValues[2].trim()); continue }
            if (title == null) {
                title = RichText.plain(t.replace(Regex("^#{1,6}\\s+"), "").replace(Regex("(?i)^\\**(slide\\s*\\d+|title)\\**\\s*[:\\-–—]\\s*"), ""))
                continue
            }
            if (t.length > 1 && t.startsWith("|") && t.endsWith("|")) {
                if (!Regex("^[\\s:|-]+$").matches(t)) rows += t.removePrefix("|").removeSuffix("|").split('|').map { RichText.plain(it.trim()) }
                continue
            }
            if (t.startsWith(">")) { quotes += t.removePrefix(">").trim(); continue }
            if (t.startsWith("##")) { points += "## " + RichText.plain(t.trimStart('#').trim()); continue }
            points += t.replace(Regex("^([-*+•]|\\d{1,2}[.)])\\s+"), "")
        }
        return Slide(title.orEmpty(), tags, points, quotes, rows, pictures, split.getOrNull(1)?.trim().orEmpty())
    }

    internal class Shapes {
        val xml = StringBuilder()
        val animated = ArrayList<Int>()
        val motion3dIds = ArrayList<Int>()
        val pictures = ArrayList<DocImage>()
        val glbs = ArrayList<EmbeddedGlbAsset>()
        private var next = 2

        fun reserveAnimatedId(animate: Boolean = true): Int {
            val id = next++
            if (animate) animated += id
            return id
        }

        fun appendRaw(fragment: String) {
            xml.append(fragment)
        }

        fun box(
            x: Double, y: Double, w: Double, h: Double, fill: String? = null, text: String = "<a:p/>",
            anchor: String = "t", shape: String = "rect", animate: Boolean = false, alpha: Int = 100,
            shadow: Boolean = false, outline: String? = null, inset: Double = 7.0, dashed: Boolean = false
        ) {
            boxInternal(x, y, w, h, fill, text, anchor, shape, animate, alpha, shadow, outline, inset, dashed, null, null)
        }

        fun box3d(
            x: Double, y: Double, w: Double, h: Double, fill: String, shape: String,
            alpha: Int = 92, outline: String? = null, name: String, dml3d: String
        ): Int = boxInternal(x, y, w, h, fill, "<a:p/>", "ctr", shape, false, alpha, true, outline, 4.0, false, name, dml3d)

        private fun boxInternal(
            x: Double, y: Double, w: Double, h: Double, fill: String?, text: String,
            anchor: String, shape: String, animate: Boolean, alpha: Int,
            shadow: Boolean, outline: String?, inset: Double, dashed: Boolean,
            customName: String?, dml3d: String?
        ): Int {
            val id = reserveAnimatedId(animate)
            val paint = fill?.let {
                val c = SlideColors.cleanHex(it)
                "<a:solidFill><a:srgbClr val=\"$c\">" + (if (alpha < 100) "<a:alpha val=\"${alpha.coerceIn(1, 99) * 1000}\"/>" else "") + "</a:srgbClr></a:solidFill>"
            } ?: "<a:noFill/>"
            val line = outline?.let {
                val c = SlideColors.cleanHex(it)
                "<a:ln w=\"15875\"><a:solidFill><a:srgbClr val=\"$c\"/></a:solidFill>" + (if (dashed) "<a:prstDash val=\"dash\"/>" else "") + "</a:ln>"
            } ?: "<a:ln><a:noFill/></a:ln>"
            val effect = if (shadow) "<a:effectLst><a:outerShdw blurRad=\"228600\" dist=\"76200\" dir=\"5400000\" rotWithShape=\"0\"><a:srgbClr val=\"000000\"><a:alpha val=\"15000\"/></a:srgbClr></a:outerShdw></a:effectLst>" else ""
            val safeName = OfficeDesigner.esc(customName ?: "Shape $id")
            xml.append("<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"$safeName\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"${emu(x)}\" y=\"${emu(y)}\"/><a:ext cx=\"${emu(w)}\" cy=\"${emu(h)}\"/></a:xfrm>")
                .append("<a:prstGeom prst=\"$shape\"><a:avLst/></a:prstGeom>$paint$line$effect${dml3d.orEmpty()}</p:spPr>")
                .append("<p:txBody><a:bodyPr wrap=\"square\" lIns=\"${emu(inset)}\" rIns=\"${emu(inset)}\" tIns=\"45720\" bIns=\"45720\" anchor=\"$anchor\"><a:normAutofit/></a:bodyPr><a:lstStyle/>$text</p:txBody></p:sp>")
            return id
        }

        fun embedGlbWithFallback(asset: EmbeddedGlbAsset, x: Double, y: Double, w: Double, h: Double): Int {
            val id = reserveAnimatedId(animate = false)
            val baseRId = 1 + pictures.size + glbs.size * 2
            val rIdPng = "rId${baseRId + 1}"
            val rIdGlb = "rId${baseRId + 2}"
            glbs += asset
            val nm = OfficeDesigner.esc("JarvisGLB:${asset.kind.id}")
            xml.append("<mc:AlternateContent><mc:Choice Requires=\"am3d\">")
                .append("<am3d:model3d r:embed=\"$rIdGlb\">")
                .append("<am3d:spPr><a:xfrm><a:off x=\"${emu(x)}\" y=\"${emu(y)}\"/><a:ext cx=\"${emu(w)}\" cy=\"${emu(h)}\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></am3d:spPr>")
                .append("<am3d:camera><am3d:pos x=\"0\" y=\"0\" z=\"2600000\"/><am3d:up dx=\"0\" dy=\"1000000\" dz=\"0\"/><am3d:lookAt x=\"0\" y=\"0\" z=\"0\"/><am3d:perspective fov=\"4500000\"/></am3d:camera>")
                .append("<am3d:trans><am3d:meterPerModelUnit n=\"1\" d=\"1\"/><am3d:preTrans x=\"0\" y=\"0\" z=\"0\"/><am3d:scale sx=\"100000\" sy=\"100000\" sz=\"100000\"/><am3d:rot ax=\"0\" ay=\"100000\" az=\"0\" ang=\"0\"/><am3d:postTrans x=\"0\" y=\"0\" z=\"0\"/></am3d:trans>")
                .append("</am3d:model3d></mc:Choice><mc:Fallback>")
                .append("<p:pic><p:nvPicPr><p:cNvPr id=\"$id\" name=\"$nm\"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"$rIdPng\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>")
                .append("<p:spPr><a:xfrm><a:off x=\"${emu(x)}\" y=\"${emu(y)}\"/><a:ext cx=\"${emu(w)}\" cy=\"${emu(h)}\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>")
                .append("</mc:Fallback></mc:AlternateContent>")
            return id
        }

        fun picture(image: DocImage, x: Double, y: Double, w: Double, h: Double, animate: Boolean = true) {
            val id = reserveAnimatedId(animate)
            pictures += image
            val frame = w / h
            val actual = image.width.toDouble() / image.height.coerceAtLeast(1)
            val crop = if (actual > frame) {
                val c = ((1 - frame / actual) * 50000).toInt().coerceIn(0, 45000); "l=\"$c\" r=\"$c\""
            } else {
                val c = ((1 - actual / frame) * 50000).toInt().coerceIn(0, 45000); "t=\"$c\" b=\"$c\""
            }
            xml.append("<p:pic><p:nvPicPr><p:cNvPr id=\"$id\" name=\"Picture $id\"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"rId${pictures.size + 1}\"/><a:srcRect $crop/><a:stretch><a:fillRect/></a:stretch></p:blipFill>")
                .append("<p:spPr><a:xfrm><a:off x=\"${emu(x)}\" y=\"${emu(y)}\"/><a:ext cx=\"${emu(w)}\" cy=\"${emu(h)}\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>")
        }
    }

    private class Context(val deck: Deck, val images: Map<String, DocImage>) {
        val d = deck.design
        val pal = d.palette
        val serif = d.fontPairing.serifTitles
        fun found(slide: Slide) = slide.pictures.mapNotNull { p -> images[p.source]?.let { p to it } }
    }

    /** Renders a styled container card according to the active design's [CardShape]. */
    private fun styledCard(c: Context, s: Shapes, x: Double, y: Double, w: Double, h: Double, fill: String, stripe: String? = null) {
        val cs = c.d.cardShape
        val pal = c.pal
        val shadow = cs != CardShape.SHARP_HAIRLINE
        val alpha = if (cs == CardShape.GLASS_TRANSLUCENT) 90 else 100
        if (cs == CardShape.ISOMETRIC_BEVEL) {
            val depth = SlideColors.blend(pal.primary, pal.bgCanvas, 0.65)
            s.box(x + 5.0, y + 6.0, w, h, depth, shape = cs.ooxmlShape, alpha = 65)
        }
        val outline = when (cs) {
            CardShape.GLASS_TRANSLUCENT -> SlideColors.blend(pal.line, "FFFFFF", 0.35)
            CardShape.SHARP_HAIRLINE, CardShape.LEFT_ACCENT_CARD, CardShape.CHAMFERED_OCTAGON -> pal.line
            else -> pal.line
        }
        s.box(x, y, w, h, fill, shape = cs.ooxmlShape, alpha = alpha, shadow = shadow, outline = outline, animate = true)
        if (stripe != null) {
            when (cs) {
                CardShape.LEFT_ACCENT_CARD -> s.box(x, y, 6.0, h, stripe)
                CardShape.TOP_BAR_TAB -> s.box(x, y, w, 6.0, stripe)
                else -> Unit
            }
        }
    }

    private fun takeaway(c: Context, s: Shapes, text: String, x: Double, y: Double, w: Double) {
        val pal = c.pal
        val fill = pal.surfaceAlt
        val fg = SlideColors.bestInk(fill, 4.7)
        val bar = SlideColors.ensureContrast(pal.accent, pal.bgCanvas, 2.5)
        s.box(x, y, w, 56.0, fill, shape = c.d.cardShape.ooxmlShape, outline = pal.line, animate = true)
        s.box(x, y, 5.0, 56.0, bar)
        s.box(x + 14.0, y + 2.0, w - 22.0, 52.0, null, SlideTypography.para(text, SlideTypography.fit(listOf(text), w - 22.0, 52.0, 16.0), fg), "ctr", animate = true)
    }

    private fun bulletList(c: Context, s: Shapes, items: List<String>, x: Double, y: Double, w: Double, h: Double) {
        val pal = c.pal
        val size = SlideTypography.fit(items, w - 20.0, h, 22.0, 10.0, 12.0)
        val bulletCol = SlideColors.ensureContrast(pal.accent, pal.bgCanvas, 3.0)
        val bc = c.d.decoration.bulletChar
        s.box(x, y, w, h, null, items.joinToString("") { SlideTypography.para(it, size, pal.ink, bullet = bulletCol, bulletChar = bc, gap = 12.0) }.ifEmpty { "<a:p/>" }, animate = true)
    }

    private fun stats(c: Context, s: Shapes, items: List<Pair<String, String>>, top: Double, h: Double) {
        val pal = c.pal
        val gap = 18.0
        val w = (860.0 - gap * (items.size - 1)) / items.size
        val tall = minOf(h, 250.0)
        val y = top + (h - tall).coerceAtLeast(0.0) / 2
        val cardFill = pal.surface
        val valColor = SlideColors.ensureContrast(pal.primary, cardFill, 4.5)
        val labelColor = SlideColors.bestInk(cardFill, 4.7)
        val barA = SlideColors.ensureContrast(pal.primary, cardFill, 2.5)
        val barB = SlideColors.ensureContrast(pal.accent, cardFill, 2.5)
        items.forEachIndexed { i, (value, label) ->
            val x = 50.0 + i * (w + gap)
            val stripe = if (i % 2 == 0) barA else barB
            styledCard(c, s, x, y, w, tall, cardFill, stripe)
            if (c.d.cardShape != CardShape.LEFT_ACCENT_CARD && c.d.cardShape != CardShape.TOP_BAR_TAB) {
                s.box(x, y, w, 6.0, stripe)
            }
            s.box(x, y + 36.0, w, 90.0, null, SlideTypography.para(value, SlideTypography.fit(listOf(value), w - 12.0, 90.0, 52.0, 18.0), valColor, true, "ctr", serif = c.serif), "ctr", animate = true)
            s.box(x + w / 2 - 20.0, y + 136.0, 40.0, 3.0, barB)
            s.box(x + 8.0, y + 150.0, w - 16.0, tall - 160.0, null, SlideTypography.para(label, SlideTypography.fit(listOf(label), w - 16.0, (tall - 160.0).coerceAtLeast(48.0), 17.0), labelColor, align = "ctr"), animate = true)
        }
    }

    private fun cards(c: Context, s: Shapes, items: List<String>, top: Double, h: Double) {
        val pal = c.pal
        val gap = 18.0
        val w = (860.0 - gap * (items.size - 1)) / items.size
        val tall = minOf(h, 232.0)
        val y = top + (h - tall) / 2
        val size = items.minOf { SlideTypography.fit(listOf(it), w - 20.0, tall - 120.0, 19.0, 10.0) }
        val cardFill = pal.surface
        val textCol = SlideColors.bestInk(cardFill, 4.7)
        items.forEachIndexed { i, item ->
            val x = 50.0 + i * (w + gap)
            val badgeBg = if (i % 2 == 0) pal.primary else pal.accent
            val badgeInk = SlideColors.bestInk(badgeBg, 4.6)
            styledCard(c, s, x, y, w, tall, cardFill, badgeBg)
            s.box(x + w / 2 - 26.0, y + 24.0, 52.0, 52.0, badgeBg,
                SlideTypography.para((i + 1).toString(), 20.0, badgeInk, true, "ctr"), "ctr", "ellipse", animate = true)
            s.box(x + 10.0, y + 94.0, w - 20.0, tall - 106.0, null, SlideTypography.para(item, size, textCol, align = "ctr"), "t", animate = true)
        }
    }

    private fun steps(c: Context, s: Shapes, items: List<String>, top: Double, h: Double) {
        val pal = c.pal
        val row = minOf(h / items.size, 72.0)
        val size = items.minOf { SlideTypography.fit(listOf(it), 760.0, row - 10.0, 20.0) }
        val bodyFill = pal.surface
        val bodyInk = SlideColors.bestInk(bodyFill, 4.7)
        items.forEachIndexed { i, item ->
            val y = top + i * row + (h - row * items.size) / 2
            val numBg = if (i % 2 == 0) pal.primary else pal.secondary
            val numInk = SlideColors.bestInk(numBg, 4.6)
            val badgeShape = if (c.d.cardShape.rounded) "roundRect" else "rect"
            s.box(50.0, y + 5.0, 66.0, row - 10.0, numBg,
                SlideTypography.para((i + 1).toString().padStart(2, '0'), 20.0, numInk, true, "ctr", serif = c.serif), "ctr", badgeShape, animate = true)
            s.box(124.0, y + 5.0, 786.0, row - 10.0, bodyFill, SlideTypography.para(item, size, bodyInk), "ctr", badgeShape, outline = pal.line, animate = true, inset = 16.0)
        }
    }

    private fun timeline(c: Context, s: Shapes, items: List<Pair<String, String>>, top: Double, h: Double) {
        val pal = c.pal
        val w = 860.0 / items.size
        val tall = minOf(130.0, h - 120.0)
        val axis = top + 80.0 + (h - 114.0 - tall).coerceAtLeast(0.0) / 2
        s.box(50.0, axis - 2.0, 860.0, 4.0, pal.line)
        val size = items.minOf { SlideTypography.fit(listOf(it.second), w - 16.0, tall, 18.0, 9.0) }
        val cardFill = pal.surface
        val cardInk = SlideColors.bestInk(cardFill, 4.7)
        val whenColor = SlideColors.ensureContrast(pal.primary, pal.bgCanvas, 4.5)
        items.forEachIndexed { i, (whenText, what) ->
            val x = 50.0 + i * w
            val mid = x + w / 2
            s.box(x + 2.0, axis - 74.0, w - 4.0, 52.0, null, SlideTypography.para(whenText, SlideTypography.fit(listOf(whenText), w - 4.0, 52.0, 24.0), whenColor, true, "ctr", serif = c.serif), "b", animate = true)
            s.box(mid - 12.0, axis - 12.0, 24.0, 24.0, pal.accent, shape = "ellipse", animate = true, outline = pal.bgCanvas)
            s.box(mid - 1.0, axis + 12.0, 2.0, 22.0, pal.accent)
            s.box(x + 6.0, axis + 34.0, w - 12.0, tall, cardFill, SlideTypography.para(what, size, cardInk, align = "ctr"), "ctr", c.d.cardShape.ooxmlShape, outline = pal.line, animate = true)
        }
    }

    private fun compare(c: Context, s: Shapes, points: List<String>, top: Double, h: Double) {
        val pal = c.pal
        val groups = ArrayList<Pair<String, MutableList<String>>>()
        for (p in points) {
            if (p.startsWith("## ")) groups += p.removePrefix("## ") to mutableListOf()
            else {
                if (groups.isEmpty()) groups += "" to mutableListOf()
                groups.last().second += p
            }
        }
        val columns: List<Pair<String, List<String>>> = if (groups.size in 2..3) groups else {
            val all = groups.flatMap { listOf(it.first) + it.second }.filter { it.isNotEmpty() }
            listOf("" to all.take((all.size + 1) / 2), "" to all.drop((all.size + 1) / 2))
        }
        val w = (860.0 - 18.0 * (columns.size - 1)) / columns.size
        val size = columns.minOf { SlideTypography.fit(it.second, w - 40.0, h - 70.0, 20.0, 10.0, 12.0) }
        val wf = if (SlideTypography.hasIndic(columns.flatMap { it.second })) 0.62 else 0.53
        val hf = if (SlideTypography.hasIndic(columns.flatMap { it.second })) 1.42 else 1.24
        val perLine = ((w - 56.0) / (size * wf)).coerceAtLeast(1.0)
        val needed = columns.maxOf { (_, list) -> list.sumOf { Math.ceil(it.length.coerceAtLeast(1) / perLine) * size * hf + 12.0 } }
        val tall = (needed + 100.0).coerceIn(minOf(220.0, h), h)
        val y = top + (h - tall) / 2
        val cardFill = pal.surface
        val bodyInk = SlideColors.bestInk(cardFill, 4.7)
        val bc = c.d.decoration.bulletChar
        columns.forEachIndexed { i, (name, items) ->
            val x = 50.0 + i * (w + 18.0)
            val color = if (i % 2 == 0) pal.primary else pal.secondary
            val headerInk = SlideColors.bestInk(color, 4.6)
            val bulletCol = SlideColors.ensureContrast(color, cardFill, 3.0)
            styledCard(c, s, x, y, w, tall, cardFill)
            s.box(x, y, w, 48.0, color, SlideTypography.para(name.ifEmpty { "Part ${i + 1}" }, SlideTypography.fit(listOf(name), w, 48.0, 20.0), headerInk, true, "ctr", serif = c.serif), "ctr", animate = true)
            s.box(x + 8.0, y + 62.0, w - 16.0, tall - 70.0, null, items.joinToString("") { SlideTypography.para(it, size, bodyInk, bullet = bulletCol, bulletChar = bc, gap = 12.0) }.ifEmpty { "<a:p/>" }, animate = true)
        }
    }

    private fun quote(c: Context, s: Shapes, text: String, by: String, top: Double) {
        val pal = c.pal
        val qColor = SlideColors.ensureContrast(pal.primary, pal.bgCanvas, 4.7)
        val markColor = SlideColors.ensureContrast(pal.accent, pal.bgCanvas, 3.0)
        s.box(90.0, top, 100.0, 90.0, null, SlideTypography.para("“", 96.0, markColor, true, serif = true))
        s.box(150.0, top + 50.0, 660.0, 210.0, null, SlideTypography.para(text, SlideTypography.fit(listOf(text), 660.0, 210.0, 34.0, 14.0), qColor, align = "ctr", serif = c.serif, italic = true), "ctr", animate = true)
        s.box(440.0, top + 276.0, 80.0, 4.0, markColor, animate = true)
        if (by.isNotBlank()) s.box(150.0, top + 290.0, 660.0, 40.0, null, SlideTypography.para(by, 16.0, pal.muted, align = "ctr"), animate = true)
    }

    private fun gallery(c: Context, s: Shapes, found: List<Pair<Block.Image, DocImage>>, top: Double, h: Double) {
        val pal = c.pal
        val shown = found.take(4)
        val w = (860.0 - 16.0 * (shown.size - 1)) / shown.size
        val picture = minOf(h - 62.0, if (shown.size == 2) 300.0 else 260.0)
        val y = top + (h - picture - 62.0) / 2
        val cardFill = pal.surface
        val capColor = SlideColors.bestInk(cardFill, 4.7)
        shown.forEachIndexed { i, (block, image) ->
            val x = 50.0 + i * (w + 16.0)
            s.box(x, y, w, picture + 62.0, cardFill, shape = c.d.cardShape.ooxmlShape, outline = pal.line, shadow = true, animate = true)
            s.picture(image, x + 6.0, y + 6.0, w - 12.0, picture - 6.0)
            val caption = block.caption.replace("|", " – ")
            if (caption.isNotBlank()) {
                s.box(x + 4.0, y + picture + 4.0, w - 8.0, 54.0, null, SlideTypography.para(caption, SlideTypography.fit(listOf(caption), w - 8.0, 54.0, 14.0, 8.0), capColor, align = "ctr"), "ctr", animate = true)
            }
        }
    }

    private fun pairs(points: List<String>): List<Pair<String, String>>? =
        points.takeIf { list -> list.isNotEmpty() && list.all { '|' in it } }?.map { RichText.plain(it.substringBefore('|').trim()) to it.substringAfter('|').trim() }

    private fun content(c: Context, s: Shapes, slide: Slide, index: Int) {
        val pal = c.pal
        val found = c.found(slide)
        val points = slide.points
        val takeText = slide.quotes.joinToString(" ")

        if ("FULL" in slide.tags && found.isNotEmpty()) {
            s.picture(found[0].second, 0.0, 0.0, W, H, false)
            val scrim = SlideColors.blend(pal.primary, "0B0E14", 0.40)
            s.box(0.0, 366.0, W, 174.0, scrim, alpha = 88)
            val tInk = SlideColors.bestInk(scrim, 4.7)
            val subInk = SlideColors.ensureContrast(SlideColors.blend(tInk, scrim, 0.14), scrim, 4.5)
            s.box(50.0, 382.0, 860.0, 60.0, null, SlideTypography.para(slide.title, SlideTypography.fit(listOf(slide.title), 860.0, 60.0, 32.0, 18.0), tInk, true, serif = c.serif), "b", animate = true)
            val text = points + slide.quotes
            val size = SlideTypography.fit(text, 860.0, 66.0, 17.0, 10.0)
            if (text.isNotEmpty()) s.box(50.0, 446.0, 860.0, 66.0, null, text.joinToString("") { SlideTypography.para(it, size, subInk) }, animate = true)
            return
        }

        if ("3D" in slide.tags && slide.rows.isEmpty() && found.isEmpty()) {
            val top = SlideCoverAndChrome.drawHeaderChrome(s, c.d, slide.title, index, c.deck.slides.size)
            val bottom = if (takeText.isNotEmpty()) 420.0 else 490.0
            val kind = Slide3DLibrary.resolveKind(slide.tags["3D"] ?: c.deck.object3dHint, slide.title, c.d.family) ?: Slide3DKind.CUBES
            if (points.isNotEmpty()) {
                bulletList(c, s, points.map { it.removePrefix("## ").replace("|", " – ") }, 43.0, top + 12.0, 496.0, bottom - top - 16.0)
            }
            if (takeText.isNotEmpty()) takeaway(c, s, takeText, 50.0, 434.0, 490.0)
            val stageX = if (points.isEmpty()) 300.0 else 574.0
            val stageW = if (points.isEmpty()) 360.0 else 336.0
            val stageH = (bottom - top - 18.0).coerceIn(180.0, 330.0)
            val placed = Slide3DLibrary.place3DCluster(s, c.d, kind, stageX, top + 8.0, stageW, stageH, embedGlb = true, continuousMotion = c.deck.motionMood != "none")
            if (c.deck.motionMood != "none") s.motion3dIds += placed.shapeIds
            return
        }

        val beside = found.size == 1 && slide.rows.isEmpty() && "CHART" !in slide.tags && "TIMELINE" !in slide.tags && "COMPARE" !in slide.tags
        if (beside) {
            val right = index % 2 == 1
            val left = if (right) 50.0 else 420.0
            s.picture(found[0].second, if (right) 584.0 else 0.0, 0.0, 376.0, H)
            s.box(if (right) 578.0 else 376.0, 0.0, 6.0, H, pal.accent)
            val top = SlideCoverAndChrome.drawHeaderChrome(s, c.d, slide.title, index, c.deck.slides.size, 490.0, left)
            val bottom = if (takeText.isNotEmpty()) 420.0 else 488.0
            val caption = found[0].first.caption
            bulletList(c, s, points.map { it.removePrefix("## ").replace("|", " – ") }.ifEmpty { listOfNotNull(caption.takeIf { it.isNotBlank() }) }, left - 7.0, top + 8.0, 500.0, bottom - top - 8.0)
            if (takeText.isNotEmpty()) takeaway(c, s, takeText, left, 432.0, 486.0)
            return
        }

        if ("QUOTE" in slide.tags || (slide.quotes.isNotEmpty() && points.size <= 1 && slide.rows.isEmpty() && found.isEmpty())) {
            val top = SlideCoverAndChrome.drawHeaderChrome(s, c.d, slide.title, index, c.deck.slides.size)
            val words = slide.quotes.ifEmpty { points.take(1) }.joinToString(" ")
            val by = if (slide.quotes.isEmpty()) points.drop(1).joinToString(" ") else points.joinToString(" ")
            quote(c, s, words.trim('"', '“', '”'), by.removePrefix("— ").removePrefix("- "), top + 6.0)
            return
        }

        val top = SlideCoverAndChrome.drawHeaderChrome(s, c.d, slide.title, index, c.deck.slides.size)
        val bottom = if (takeText.isNotEmpty()) 424.0 else 496.0
        val h = bottom - top
        if (takeText.isNotEmpty()) takeaway(c, s, takeText, 50.0, 438.0, 860.0)

        val both = pairs(points)
        val short = both != null && both.all { it.first.length <= 12 }
        val dated = short && both!!.size in 3..6 && both.all { Regex("(?i).*\\b(1[5-9]\\d\\d|20\\d\\d|Q[1-4]|day|week|month|phase|step)\\b.*").matches(it.first) }
        val series = if ("CHART" in slide.tags) points.mapNotNull { p ->
            val cut = p.lastIndexOfAny(charArrayOf(':', '|'))
            if (cut <= 0 || p.substring(cut + 1).none { it.isDigit() }) null else RichText.plain(p.substring(0, cut).trim()) to p.substring(cut + 1).trim()
        } else emptyList()
        val plain = points.map { it.removePrefix("## ").replace("|", " – ") }

        when {
            slide.rows.size >= 2 -> {
                var space = h
                var y = top
                if (plain.isNotEmpty()) { bulletList(c, s, plain, 43.0, y, 874.0, 60.0); y += 66.0; space -= 66.0 }
                SlideChartTableBuilder.drawTable(s, slide.rows.take(12), 50.0, y + 4.0, 860.0, space - 8.0, c.d)
            }
            series.size in 2..10 -> SlideChartTableBuilder.drawChart(s, series, slide.tags["CHART"].orEmpty(), top, h, c.d)
            "COMPARE" in slide.tags || points.count { it.startsWith("## ") } in 2..3 -> compare(c, s, points, top, h)
            ("TIMELINE" in slide.tags && both != null && both.size in 2..6) || dated -> timeline(c, s, both!!, top, h)
            found.size >= 2 -> {
                var y = top
                if (plain.isNotEmpty()) { bulletList(c, s, plain.take(2), 43.0, y, 874.0, 56.0); y += 58.0 }
                gallery(c, s, found, y, bottom - y)
            }
            short && both!!.size in 2..4 -> stats(c, s, both, top, h)
            "STEPS" in slide.tags && plain.size in 2..6 -> steps(c, s, plain, top, h)
            plain.size in 2..4 && plain.all { it.length <= 90 } -> cards(c, s, plain, top, h)
            plain.size in 3..5 && plain.all { it.length <= 130 } -> steps(c, s, plain, top, h)
            plain.size > 6 -> {
                val half = (plain.size + 1) / 2
                bulletList(c, s, plain.take(half), 43.0, top, 430.0, h)
                bulletList(c, s, plain.drop(half), 487.0, top, 430.0, h)
            }
            else -> bulletList(c, s, plain, 43.0, top + 6.0, 874.0, h - 6.0)
        }
    }

    private fun agenda(c: Context, s: Shapes, slide: Slide, index: Int) {
        val pal = c.pal
        val listed = slide.points.map { RichText.plain(it) }.ifEmpty {
            c.deck.slides.drop(index + 1).map { it.title }.filterNot { closingTitle.containsMatchIn(it) }
        }.take(10)
        val top = SlideCoverAndChrome.drawHeaderChrome(s, c.d, slide.title, index, c.deck.slides.size)
        val columns = if (listed.size > 5) 2 else 1
        val perColumn = (listed.size + columns - 1) / columns
        val w = if (columns == 2) 422.0 else 860.0
        val row = minOf(66.0, (496.0 - top) / perColumn.coerceAtLeast(1))
        val accentNum = SlideColors.ensureContrast(pal.accent, pal.bgCanvas, 3.2)
        listed.forEachIndexed { i, item ->
            val x = 50.0 + (i / perColumn) * (w + 16.0)
            val y = top + 8.0 + (i % perColumn) * row
            s.box(x, y, 52.0, row - 8.0, null, SlideTypography.para((i + 1).toString().padStart(2, '0'), 24.0, accentNum, true, serif = c.serif), "ctr", animate = true)
            s.box(x + 58.0, y, w - 58.0, row - 8.0, null, SlideTypography.para(item, SlideTypography.fit(listOf(item), w - 58.0, row - 8.0, 20.0), pal.ink), "ctr", animate = true)
            s.box(x, y + row - 5.0, w, 1.0, pal.line)
        }
    }

    private fun richDarkBg(pal: SlidePalette): String = when {
        pal.darkMode -> pal.bgCanvas
        SlideColors.luminance(pal.primary) < 0.25 -> SlideColors.blend(pal.primary, "0B0E14", 0.20)
        else -> SlideColors.blend(pal.primary, "0B0E14", 0.65)
    }

    private fun section(c: Context, s: Shapes, slide: Slide, number: Int) {
        val pal = c.pal
        val image = c.found(slide).firstOrNull()?.second
        val baseDark = richDarkBg(pal)
        if (image != null) {
            s.picture(image, 0.0, 0.0, W, H, false)
            s.box(0.0, 0.0, W, H, baseDark, alpha = 85)
        } else {
            s.box(690.0, 150.0, 400.0, 400.0, pal.accent, shape = "ellipse", alpha = 28, animate = true)
        }
        val titleCol = SlideColors.bestInk(baseDark, 4.7)
        val subCol = SlideColors.ensureContrast(SlideColors.blend(titleCol, baseDark, 0.14), baseDark, 4.5)
        val accentDark = SlideColors.ensureContrast(if (pal.darkMode) pal.primary else pal.accent, baseDark, 3.2)
        s.box(70.0, 120.0, 300.0, 100.0, null, SlideTypography.para(number.toString().padStart(2, '0'), 72.0, accentDark, true, serif = c.serif), "b", animate = true)
        s.box(70.0, 232.0, 760.0, 110.0, null, SlideTypography.para(slide.title, SlideTypography.fit(listOf(slide.title), 760.0, 110.0, 44.0, 22.0), titleCol, true, serif = c.serif), animate = true)
        s.box(78.0, 352.0, 90.0, 5.0, accentDark, animate = true)
        val text = slide.points + slide.quotes
        if (text.isNotEmpty()) {
            s.box(70.0, 372.0, 700.0, 100.0, null, text.joinToString("") { SlideTypography.para(it, SlideTypography.fit(text, 700.0, 100.0, 19.0), subCol, gap = 4.0) }, animate = true)
        }
    }

    private fun closing(c: Context, s: Shapes, slide: Slide) {
        val pal = c.pal
        val image = c.found(slide).firstOrNull()?.second
        val baseDark = richDarkBg(pal)
        if (image != null) {
            s.picture(image, 0.0, 0.0, W, H, false)
            s.box(0.0, 0.0, W, H, baseDark, alpha = 86)
        } else {
            s.box(360.0, -150.0, 240.0, 240.0, pal.accent, shape = "ellipse", alpha = 52, animate = true)
        }
        val titleCol = SlideColors.bestInk(baseDark, 4.7)
        val subCol = SlideColors.ensureContrast(SlideColors.blend(titleCol, baseDark, 0.14), baseDark, 4.5)
        val accentDark = SlideColors.ensureContrast(if (pal.darkMode) pal.primary else pal.accent, baseDark, 3.2)
        s.box(30.0, 30.0, W - 60.0, H - 60.0, null, outline = accentDark)
        s.box(90.0, 120.0, 780.0, 130.0, null, SlideTypography.para(slide.title, SlideTypography.fit(listOf(slide.title), 780.0, 130.0, 48.0, 22.0), titleCol, true, "ctr", serif = c.serif), "b", animate = true)
        s.box(435.0, 268.0, 90.0, 5.0, accentDark, animate = true)
        val text = slide.points.map { it.replace("|", " – ") } + slide.quotes
        if (text.isNotEmpty()) {
            val size = SlideTypography.fit(text, 740.0, 190.0, 20.0, 10.0, 8.0)
            s.box(110.0, 292.0, 740.0, 190.0, null, text.joinToString("") { SlideTypography.para(it, size, subCol, align = "ctr", gap = 8.0) }, animate = true)
        }
    }

    private class Rendered(val xml: String, val pictures: List<DocImage>, val glbs: List<EmbeddedGlbAsset>)

    private fun slideRels(items: List<Pair<String, String>>): String {
        val body = items.mapIndexed { idx, (type, target) ->
            val fullType = if (type.startsWith("http")) type else "http://schemas.openxmlformats.org/officeDocument/2006/relationships/$type"
            "<Relationship Id=\"rId${idx + 1}\" Type=\"$fullType\" Target=\"$target\"/>"
        }.joinToString("")
        return OfficeDesigner.XML + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">$body</Relationships>"
    }

    private fun render(c: Context, index: Int, transition: SlideTransitionDef?): Rendered {
        val d = c.d
        val pal = c.pal
        val slide = c.deck.slides[index]
        val s = Shapes()
        val last = index == c.deck.slides.size - 1
        val isCover = index == 0
        val isClosing = !isCover && ("CLOSING" in slide.tags || (last && closingTitle.containsMatchIn(slide.title) && slide.rows.isEmpty()))
        val isSection = !isCover && !isClosing && ("SECTION" in slide.tags || (!last && slide.points.isEmpty() && slide.quotes.isEmpty() && slide.rows.isEmpty() && slide.pictures.isEmpty() && "AGENDA" !in slide.tags))
        val darkSlide = isClosing || isSection || (isCover && d.darkCover) || (!isCover && pal.darkMode)

        SlideCoverAndChrome.drawBgArt(s, d, isCover || isClosing || isSection)

        when {
            isCover -> SlideCoverAndChrome.drawCover(s, d, slide.title, slide.points + slide.quotes, c.found(slide).firstOrNull()?.second)
            isClosing -> closing(c, s, slide)
            isSection -> section(c, s, slide, c.deck.slides.take(index + 1).count { "SECTION" in it.tags }.coerceAtLeast(1))
            "AGENDA" in slide.tags -> agenda(c, s, slide, index)
            else -> content(c, s, slide, index)
        }

        // Optional showcase 3D sculpted element on cover / section slides without user photos
        val wantAutoCover3d = isCover && c.found(slide).isEmpty() && (
            !c.deck.object3dHint.isNullOrBlank() ||
                (!d.isLegacy && d.coverComp in setOf(
                    CoverComp.ISOMETRIC_STAGE, CoverComp.ASYMMETRIC_SPLIT,
                    CoverComp.SIDEBAR_MONOGRAM, CoverComp.DIAGONAL_RIBBON,
                    CoverComp.FULL_BLEED_SCRIM, CoverComp.ARCH_MEDALLION
                ))
            )
        val wantSection3d = isSection && c.found(slide).isEmpty() && (!d.isLegacy || !c.deck.object3dHint.isNullOrBlank())
        if (wantAutoCover3d || wantSection3d) {
            Slide3DLibrary.resolveKind(c.deck.object3dHint, slide.title, d.family)?.let { k ->
                val sx = if (isCover) 642.0 else 784.0
                val sy = if (isCover) 140.0 else 348.0
                val sw = if (isCover) 244.0 else 136.0
                val sh = if (isCover) 244.0 else 136.0
                val placed = Slide3DLibrary.place3DCluster(
                    s, d, k, sx, sy, sw, sh,
                    embedGlb = !c.deck.object3dHint.isNullOrBlank() && isCover,
                    continuousMotion = c.deck.motionMood != "none"
                )
                if (c.deck.motionMood != "none") s.motion3dIds += placed.shapeIds
            }
        }

        if (c.deck.marked) {
            val markY = if (isCover && d.coverComp == CoverComp.EDITORIAL_MASTHEAD) 502.0 else if (isCover || isClosing) 484.0 else 512.0
            val markCol = if (darkSlide || "FULL" in slide.tags) "D9D6CF" else pal.muted
            s.box(36.0, markY, 190.0, 22.0, null, SlideTypography.para(JarvisMark.TEXT, 9.0, markCol))
        }

        val richBg1 = when {
            pal.darkMode -> pal.bgCanvas
            SlideColors.luminance(pal.primary) < 0.25 -> SlideColors.blend(pal.primary, "0B0E14", 0.20)
            else -> SlideColors.blend(pal.primary, "0B0E14", 0.65)
        }
        val richBg2 = when {
            pal.darkMode -> pal.bgCanvas2
            SlideColors.luminance(pal.secondary) < 0.25 -> SlideColors.blend(pal.secondary, "0B0E14", 0.20)
            else -> SlideColors.blend(pal.secondary, "0B0E14", 0.65)
        }

        val background = when {
            isClosing || isSection || (isCover && d.darkCover) -> {
                "<a:gradFill rotWithShape=\"1\"><a:gsLst><a:gs pos=\"0\"><a:srgbClr val=\"$richBg1\"/></a:gs><a:gs pos=\"100000\"><a:srgbClr val=\"$richBg2\"/></a:gs></a:gsLst><a:lin ang=\"2700000\" scaled=\"1\"/></a:gradFill>"
            }
            isCover || (!d.isLegacy && (pal.darkMode || pal.bgCanvas != "FFFFFF")) -> {
                "<a:gradFill rotWithShape=\"1\"><a:gsLst><a:gs pos=\"0\"><a:srgbClr val=\"${pal.bgCanvas}\"/></a:gs><a:gs pos=\"100000\"><a:srgbClr val=\"${pal.bgCanvas2}\"/></a:gs></a:gsLst><a:lin ang=\"2700000\" scaled=\"1\"/></a:gradFill>"
            }
            else -> "<a:solidFill><a:srgbClr val=\"${pal.bgCanvas}\"/></a:solidFill>"
        }

        val clrOvr = if (darkSlide && !isCover) {
            "<p:clrMapOvr><a:overrideClrMapping bg1=\"dk1\" tx1=\"lt1\" bg2=\"dk2\" tx2=\"lt2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/></p:clrMapOvr>"
        } else {
            "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>"
        }

        val transitionXml = transition?.toXml(5000) ?: "<p:transition spd=\"fast\" advTm=\"5000\"/>"
        val animCombo = SlideAnimations.selectForSlide(c.deck.motionMood, c.deck.hasExplicitMood, index)
        val timingXml = SlideAnimations.buildTimingXml(s.animated, animCombo, s.motion3dIds)
        val xml = OfficeDesigner.XML + "<p:sld $PSLD><p:cSld><p:bg><p:bgPr>$background<a:effectLst/></p:bgPr></p:bg><p:spTree>$TREE${s.xml}</p:spTree></p:cSld>" +
            "$clrOvr$transitionXml$timingXml</p:sld>"
        return Rendered(xml, s.pictures, s.glbs)
    }

    private fun theme(d: SlideDesign, hasBengali: Boolean): String {
        val pal = d.palette
        fun c(tag: String, v: String) = "<a:$tag><a:srgbClr val=\"${SlideColors.cleanHex(v)}\"/></a:$tag>"
        val dk1 = if (pal.darkMode) pal.bgCanvas else "141821"
        val lt1 = if (pal.darkMode) pal.ink else "FFFFFF"
        val csScript = if (hasBengali) "Noto Sans Bengali" else "Noto Sans Devanagari"
        val ch = pal.chartColors
        val colors = c("dk1", dk1) + c("lt1", lt1) + c("dk2", pal.primary) + c("lt2", pal.surfaceAlt) +
            c("accent1", pal.primary) + c("accent2", pal.accent) +
            c("accent3", ch.getOrElse(2) { pal.secondary }) +
            c("accent4", ch.getOrElse(3) { "F2A93B" }) +
            c("accent5", ch.getOrElse(4) { "E5484D" }) +
            c("accent6", ch.getOrElse(5) { "8E4EC6" }) +
            c("hlink", pal.accent) + c("folHlink", pal.secondary)
        fun font(face: String) = "<a:latin typeface=\"$face\"/><a:ea typeface=\"$csScript\"/><a:cs typeface=\"$csScript\"/>"
        val fill = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
        return OfficeDesigner.XML + "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Jarvis_${d.id}\"><a:themeElements><a:clrScheme name=\"Jarvis_${d.id}\">$colors</a:clrScheme>" +
            "<a:fontScheme name=\"Jarvis\"><a:majorFont>${font(d.fontPairing.majorLatin)}</a:majorFont><a:minorFont>${font(d.fontPairing.minorLatin)}</a:minorFont></a:fontScheme><a:fmtScheme name=\"Jarvis\">" +
            "<a:fillStyleLst>${fill.repeat(3)}</a:fillStyleLst><a:lnStyleLst>${"<a:ln w=\"9525\">$fill</a:ln>".repeat(3)}</a:lnStyleLst>" +
            "<a:effectStyleLst>${"<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3)}</a:effectStyleLst><a:bgFillStyleLst>${fill.repeat(3)}</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>"
    }

    fun pptx(content: String, images: Map<String, DocImage> = emptyMap()): OfficeParts {
        val deck = deck(content)
        val context = Context(deck, images)
        val pages = deck.slides
        val hasBengali = content.any { it in '\u0980'..'\u09FF' }
        val parts = ArrayList<Pair<String, String>>()
        val media = LinkedHashMap<String, ByteArray>()
        val stored = HashMap<DocImage, String>()
        val overrides = arrayListOf(
            "ppt/presentation.xml" to "presentationml.presentation.main", "ppt/slideMasters/slideMaster1.xml" to "presentationml.slideMaster",
            "ppt/slideLayouts/slideLayout1.xml" to "presentationml.slideLayout", "ppt/theme/theme1.xml" to "theme"
        )
        val transitions = SlideTransitions.sequenceForDeck(pages.size, deck.motionMood, deck.hasExplicitMood)
        val ids = StringBuilder()
        var modelCount = 0
        pages.forEachIndexed { i, p ->
            val drawn = render(context, i, transitions[i])
            val rels = arrayListOf("slideLayout" to "../slideLayouts/slideLayout1.xml")
            for (image in drawn.pictures) {
                val file = stored.getOrPut(image) { "image${stored.size + 1}.jpg".also { media["ppt/media/$it"] = image.jpeg } }
                rels += "image" to "../media/$file"
            }
            for (glb in drawn.glbs) {
                modelCount++
                val fbFile = "model_fb_$modelCount.png"
                val glbFile = "model_$modelCount.glb"
                media["ppt/media/$fbFile"] = glb.pngFallbackBytes
                media["ppt/media/$glbFile"] = glb.glbBytes
                rels += "image" to "../media/$fbFile"
                rels += Slide3DLibrary.REL_MODEL3D to "../media/$glbFile"
            }
            parts += "ppt/slides/slide${i + 1}.xml" to drawn.xml
            if (p.notes.isNotEmpty()) {
                val notes = Shapes()
                notes.box(36.0, 36.0, 468.0, 648.0, null, p.notes.lines().joinToString("") { SlideTypography.para(it, 12.0, "212633") })
                parts += "ppt/notesSlides/notesSlide${i + 1}.xml" to OfficeDesigner.XML + "<p:notes $P><p:cSld><p:spTree>$TREE${notes.xml}</p:spTree></p:cSld></p:notes>"
                overrides += "ppt/notesSlides/notesSlide${i + 1}.xml" to "presentationml.notesSlide"
                rels += "notesSlide" to "../notesSlides/notesSlide${i + 1}.xml"
            }
            parts += "ppt/slides/_rels/slide${i + 1}.xml.rels" to slideRels(rels)
            overrides += "ppt/slides/slide${i + 1}.xml" to "presentationml.slide"
            ids.append("<p:sldId id=\"${256 + i}\" r:id=\"rId${i + 2}\"/>")
        }
        val presentationRels = listOf("slideMaster" to "slideMasters/slideMaster1.xml") + pages.indices.map { "slide" to "slides/slide${it + 1}.xml" }
        val clrMap = "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>"
        val mediaDefaults = ArrayList<Pair<String, String>>().apply {
            if (media.keys.any { it.endsWith(".jpg") }) add("jpg" to "image/jpeg")
            if (media.keys.any { it.endsWith(".png") }) add("png" to "image/png")
            if (media.keys.any { it.endsWith(".glb") }) add("glb" to "model/gltf-binary")
        }
        val x = OfficeDesigner.XML
        val all = listOf(
            "[Content_Types].xml" to OfficeDesigner.types(overrides, mediaDefaults),
            "_rels/.rels" to OfficeDesigner.rels("officeDocument" to "ppt/presentation.xml"),
            "ppt/presentation.xml" to x + "<p:presentation $P><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst><p:sldIdLst>$ids</p:sldIdLst><p:sldSz cx=\"12192000\" cy=\"6858000\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>",
            "ppt/_rels/presentation.xml.rels" to OfficeDesigner.rels(*presentationRels.toTypedArray()),
            "ppt/slideMasters/slideMaster1.xml" to x + "<p:sldMaster $P><p:cSld><p:spTree>$TREE</p:spTree></p:cSld>$clrMap<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst></p:sldMaster>",
            "ppt/slideMasters/_rels/slideMaster1.xml.rels" to OfficeDesigner.rels("slideLayout" to "../slideLayouts/slideLayout1.xml", "theme" to "../theme/theme1.xml"),
            "ppt/slideLayouts/slideLayout1.xml" to x + "<p:sldLayout $P type=\"blank\"><p:cSld name=\"Blank\"><p:spTree>$TREE</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>",
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to OfficeDesigner.rels("slideMaster" to "../slideMasters/slideMaster1.xml"),
            "ppt/theme/theme1.xml" to theme(deck.design, hasBengali)
        ) + parts
        return OfficeParts(all, media)
    }
}
