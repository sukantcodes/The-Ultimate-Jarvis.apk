package com.jarvis.assistant.tools.files

/**
 * Designed 16:9 PowerPoint decks: themed layouts chosen from the content (cover, number cards, feature cards, list,
 * picture split, closing), slide transitions and entrance animations that play by themselves.
 */
internal object SlideDesigner {
    private const val P = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
    private const val TREE = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>"
    private const val W = 12192000
    private const val H = 6858000

    private class Page(val title: String, val bullets: List<String>, val picture: Block.Image?, val notes: String)

    /** Collects shapes; shapes marked as animated enter one after another. */
    private class Shapes {
        val xml = StringBuilder()
        val animated = ArrayList<Int>()
        private var next = 2

        fun box(x: Int, y: Int, cx: Int, cy: Int, fill: String? = null, paragraphs: String = "<a:p/>", anchor: String = "t",
                shape: String = "rect", animate: Boolean = false, alpha: Int = 100, shadow: Boolean = false) {
            val id = next++
            if (animate) animated += id
            val paint = fill?.let { "<a:solidFill><a:srgbClr val=\"$it\">" + (if (alpha < 100) "<a:alpha val=\"${alpha * 1000}\"/>" else "") + "</a:srgbClr></a:solidFill>" } ?: "<a:noFill/>"
            val effect = if (shadow) "<a:effectLst><a:outerShdw blurRad=\"254000\" dist=\"88900\" dir=\"5400000\" rotWithShape=\"0\"><a:srgbClr val=\"000000\"><a:alpha val=\"14000\"/></a:srgbClr></a:outerShdw></a:effectLst>" else ""
            xml.append("<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"Shape $id\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm>")
                .append("<a:prstGeom prst=\"$shape\"><a:avLst/></a:prstGeom>$paint<a:ln><a:noFill/></a:ln>$effect</p:spPr>")
                .append("<p:txBody><a:bodyPr wrap=\"square\" lIns=\"91440\" rIns=\"91440\" anchor=\"$anchor\"><a:normAutofit/></a:bodyPr><a:lstStyle/>$paragraphs</p:txBody></p:sp>")
        }

        /** A picture that fills the frame; the overflow is cropped evenly. */
        fun picture(image: DocImage, x: Int, y: Int, cx: Int, cy: Int) {
            val id = next++
            animated += id
            val frame = cx.toDouble() / cy
            val actual = image.width.toDouble() / image.height
            val crop = if (actual > frame) { val c = ((1 - frame / actual) * 50000).toInt(); "l=\"$c\" r=\"$c\"" }
            else { val c = ((1 - actual / frame) * 50000).toInt(); "t=\"$c\" b=\"$c\"" }
            xml.append("<p:pic><p:nvPicPr><p:cNvPr id=\"$id\" name=\"Picture $id\"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"rId2\"/><a:srcRect $crop/><a:stretch><a:fillRect/></a:stretch></p:blipFill>")
                .append("<p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$cx\" cy=\"$cy\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr></p:pic>")
        }
    }

    private fun line(text: String, size: Int, color: String, bold: Boolean = false, bullet: String? = null, center: Boolean = false): String {
        val pPr = when {
            bullet != null -> "<a:pPr marL=\"342900\" indent=\"-342900\"><a:spcBef><a:spcPts val=\"1400\"/></a:spcBef><a:buClr><a:srgbClr val=\"$bullet\"/></a:buClr><a:buChar char=\"●\"/></a:pPr>"
            center -> "<a:pPr algn=\"ctr\"/>"
            else -> ""
        }
        return "<a:p>$pPr<a:r><a:rPr lang=\"en-US\" sz=\"$size\" b=\"${if (bold) 1 else 0}\"><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill></a:rPr><a:t>${OfficeDesigner.esc(text)}</a:t></a:r></a:p>"
    }

    /** Each animated shape fades in and rises a little, one after another, without a click. */
    private fun timing(ids: List<Int>): String {
        if (ids.isEmpty()) return ""
        var node = 3
        val steps = ids.mapIndexed { i, id ->
            val outer = node++
            fun target() = "<p:tgtEl><p:spTgt spid=\"$id\"/></p:tgtEl>"
            val set = node++; val fade = node++; val move = node++
            "<p:par><p:cTn id=\"$outer\" presetID=\"42\" presetClass=\"entr\" presetSubtype=\"0\" fill=\"hold\" nodeType=\"${if (i == 0) "afterEffect" else "withEffect"}\">" +
                "<p:stCondLst><p:cond delay=\"${i * 180}\"/></p:stCondLst><p:childTnLst>" +
                "<p:set><p:cBhvr><p:cTn id=\"$set\" dur=\"1\" fill=\"hold\"><p:stCondLst><p:cond delay=\"0\"/></p:stCondLst></p:cTn>${target()}<p:attrNameLst><p:attrName>style.visibility</p:attrName></p:attrNameLst></p:cBhvr><p:to><p:strVal val=\"visible\"/></p:to></p:set>" +
                "<p:animEffect transition=\"in\" filter=\"fade\"><p:cBhvr><p:cTn id=\"$fade\" dur=\"600\"/>${target()}</p:cBhvr></p:animEffect>" +
                "<p:anim calcmode=\"lin\" valueType=\"num\"><p:cBhvr><p:cTn id=\"$move\" dur=\"600\" decel=\"100000\" fill=\"hold\"/>${target()}<p:attrNameLst><p:attrName>ppt_y</p:attrName></p:attrNameLst></p:cBhvr>" +
                "<p:tavLst><p:tav tm=\"0\"><p:val><p:strVal val=\"#ppt_y+.08\"/></p:val></p:tav><p:tav tm=\"100000\"><p:val><p:strVal val=\"#ppt_y\"/></p:val></p:tav></p:tavLst></p:anim>" +
                "</p:childTnLst></p:cTn></p:par>"
        }.joinToString("")
        val wrapA = node++; val wrapB = node
        return "<p:timing><p:tnLst><p:par><p:cTn id=\"1\" dur=\"indefinite\" restart=\"never\" nodeType=\"tmRoot\"><p:childTnLst>" +
            "<p:seq concurrent=\"1\" nextAc=\"seek\"><p:cTn id=\"2\" dur=\"indefinite\" nodeType=\"mainSeq\"><p:childTnLst>" +
            "<p:par><p:cTn id=\"$wrapA\" fill=\"hold\"><p:stCondLst><p:cond delay=\"indefinite\"/><p:cond evt=\"onBegin\" delay=\"0\"><p:tn val=\"2\"/></p:cond></p:stCondLst><p:childTnLst>" +
            "<p:par><p:cTn id=\"$wrapB\" fill=\"hold\"><p:stCondLst><p:cond delay=\"0\"/></p:stCondLst><p:childTnLst>$steps</p:childTnLst></p:cTn></p:par>" +
            "</p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn>" +
            "<p:prevCondLst><p:cond evt=\"onPrev\" delay=\"0\"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:prevCondLst><p:nextCondLst><p:cond evt=\"onNext\" delay=\"0\"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:nextCondLst></p:seq>" +
            "</p:childTnLst></p:cTn></p:par></p:tnLst></p:timing>"
    }

    private fun slide(t: DocTheme, page: Page, image: DocImage?, index: Int, total: Int, marked: Boolean): String {
        val s = Shapes()
        val cover = index == 0
        val closing = !cover && index == total - 1 && Regex("(?i)thank|question|next step|contact|conclusion|धन्यवाद|ধন্যবাদ").containsMatchIn(page.title)
        val dark = cover || closing
        val ink = "2B3145"
        if (cover) {
            if (image != null) {
                s.picture(image, 6705600, 0, W - 6705600, H)
            } else {
                s.box(8229600, -1188720, 5120640, 5120640, t.accent, shape = "ellipse", alpha = 70, animate = true)
                s.box(7498080, 3474720, 3291840, 3291840, t.accent2, shape = "ellipse", alpha = 35, animate = true)
            }
            s.box(685800, 1280160, 5760720, 2468880, null, line(page.title, 4400, "FFFFFF", true), "b", animate = true)
            s.box(777240, 3886200, 1188720, 82296, t.accent2, animate = true)
            s.box(685800, 4114800, 5760720, 1828800, null, page.bullets.joinToString("") { line(it, 2000, t.soft) }.ifEmpty { "<a:p/>" }, animate = true)
        } else if (closing) {
            s.box(4572000, -1828800, 3048000, 3048000, t.accent, shape = "ellipse", alpha = 60, animate = true)
            s.box(1219200, 1554480, 9753600, 1463040, null, line(page.title, 4400, "FFFFFF", true, center = true), "b", animate = true)
            s.box(5501640, 3154680, 1188720, 82296, t.accent2, animate = true)
            s.box(1524000, 3383280, 9144000, 2377440, null, page.bullets.joinToString("") { line(it, 2000, t.soft, center = true) }.ifEmpty { "<a:p/>" }, animate = true)
        } else {
            s.box(0, 0, W, 118872, t.accent)
            s.box(0, 0, W / 3, 118872, t.accent2)
            val textWidth = if (image != null) 6309360 else 10972800
            s.box(609600, 365760, textWidth, 1005840, null, line(page.title, 3200, t.night, true), "b", animate = true)
            s.box(701040, 1463040, 914400, 68580, t.accent, animate = true)
            val b = page.bullets
            val stats = b.size in 2..4 && b.all { it.contains('|') && it.substringBefore('|').trim().length <= 12 }
            when {
                image != null -> {
                    s.picture(image, 7315200, 0, W - 7315200, H)
                    val size = if (b.size > 5 || b.sumOf { it.length } > 300) 1500 else 1900
                    s.box(609600, 1737360, textWidth, 4572000, null, b.joinToString("") { line(it.replace("|", " – "), size, ink, bullet = t.accent) }.ifEmpty { "<a:p/>" }, animate = true)
                }
                stats || (b.size in 2..4 && b.all { it.length <= 90 }) -> {
                    val gap = 228600
                    val cw = (10972800 - gap * (b.size - 1)) / b.size
                    b.forEachIndexed { i, item ->
                        val x = 609600 + i * (cw + gap)
                        s.box(x, 2103120, cw, 3474720, t.tint, shape = "rect", shadow = true, animate = true,
                            paragraphs = if (stats) line(item.substringBefore('|').trim(), if (b.size > 3) 3600 else 4400, t.accent, true, center = true) +
                                line(item.substringAfter('|').trim(), 1700, ink, center = true)
                            else line(String.format("%02d", i + 1), 3200, t.accent, true, center = true) + line(item, 1800, ink, center = true),
                            anchor = "ctr")
                        s.box(x, 2103120, cw, 91440, if (i % 2 == 0) t.accent else t.accent2, animate = true)
                    }
                }
                else -> {
                    val two = b.size > 6
                    val size = if (b.sumOf { it.length } > 600) 1400 else if (two || b.size > 4) 1700 else 2200
                    val columns = if (two) listOf(b.take((b.size + 1) / 2), b.drop((b.size + 1) / 2)) else listOf(b)
                    columns.forEachIndexed { i, items ->
                        val cw = if (two) 5394960 else 10972800
                        s.box(609600 + i * 5577840, 1737360, cw, 4389120, null, items.joinToString("") { line(it.replace("|", " – "), size, ink, bullet = t.accent) }.ifEmpty { "<a:p/>" }, animate = true)
                    }
                }
            }
            if (image == null) s.box(10241280, 6309360, 1371600, 365760, null, line("${index + 1} / $total", 1100, "8A90A6"))
        }
        if (marked) s.box(228600, H - 365760, 2286000, 274320, null, line(JarvisMark.TEXT, 900, if (dark) t.soft else "8A90A6"))
        val background = if (dark) "<a:gradFill rotWithShape=\"1\"><a:gsLst><a:gs pos=\"0\"><a:srgbClr val=\"${t.night}\"/></a:gs><a:gs pos=\"100000\"><a:srgbClr val=\"${t.night}\"><a:lumMod val=\"75000\"/></a:srgbClr></a:gs></a:gsLst><a:lin ang=\"2700000\" scaled=\"1\"/></a:gradFill>"
        else "<a:solidFill><a:srgbClr val=\"FFFFFF\"/></a:solidFill>"
        val transition = when { dark -> "<p:fade/>"; index % 4 == 0 -> "<p:wipe dir=\"l\"/>"; index % 4 == 1 -> "<p:push dir=\"l\"/>"; index % 4 == 2 -> "<p:cover dir=\"l\"/>"; else -> "<p:circle/>" }
        return OfficeDesigner.XML + "<p:sld $P><p:cSld><p:bg><p:bgPr>$background<a:effectLst/></p:bgPr></p:bg><p:spTree>$TREE${s.xml}</p:spTree></p:cSld>" +
            "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr><p:transition spd=\"med\" advTm=\"5000\">$transition</p:transition>${timing(s.animated)}</p:sld>"
    }

    private fun theme(t: DocTheme): String {
        fun c(tag: String, v: String) = "<a:$tag><a:srgbClr val=\"$v\"/></a:$tag>"
        val colors = c("dk1", "000000") + c("lt1", "FFFFFF") + c("dk2", t.night) + c("lt2", t.tint) + c("accent1", t.accent) + c("accent2", t.accent2) +
            c("accent3", "12A594") + c("accent4", "F2A93B") + c("accent5", "E5484D") + c("accent6", "8E4EC6") + c("hlink", t.accent) + c("folHlink", "8E4EC6")
        val font = "<a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/>"
        val fill = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
        return OfficeDesigner.XML + "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Jarvis\"><a:themeElements><a:clrScheme name=\"Jarvis\">$colors</a:clrScheme>" +
            "<a:fontScheme name=\"Jarvis\"><a:majorFont>$font</a:majorFont><a:minorFont>$font</a:minorFont></a:fontScheme><a:fmtScheme name=\"Jarvis\">" +
            "<a:fillStyleLst>${fill.repeat(3)}</a:fillStyleLst><a:lnStyleLst>${"<a:ln w=\"9525\">$fill</a:ln>".repeat(3)}</a:lnStyleLst>" +
            "<a:effectStyleLst>${"<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3)}</a:effectStyleLst><a:bgFillStyleLst>${fill.repeat(3)}</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>"
    }

    private fun page(text: String): Page {
        var picture: Block.Image? = null
        val lines = ArrayList<String>()
        val noteSplit = Regex("(?im)^Notes?:\\s*").split(text, limit = 2)
        for (raw in noteSplit[0].lines()) {
            val t = raw.trim()
            if (t.isEmpty() || Regex("^\\|?[\\s:|-]+\\|?$").matches(t)) continue
            val m = RichText.picture.find(t)
            if (m != null) { if (picture == null) picture = Block.Image(m.groupValues[1], m.groupValues[2].trim()); continue }
            lines += RichText.plain(t.replace(Regex("^(#{1,6}|[-*+>]|\\d{1,2}[.)])\\s+"), "").trim().removePrefix("|").removeSuffix("|").trim())
        }
        return Page(lines.firstOrNull().orEmpty(), lines.drop(1), picture, noteSplit.getOrNull(1)?.trim().orEmpty())
    }

    fun pptx(content: String, images: Map<String, DocImage> = emptyMap()): OfficeParts {
        val (unmarked, marked) = JarvisMark.split(content)
        val (t, body) = DocTheme.of(unmarked)
        val pages = body.split(Regex("(?m)^---\\s*$")).map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { listOf(body.trim()) }.map { page(it) }
        val parts = ArrayList<Pair<String, String>>()
        val media = LinkedHashMap<String, ByteArray>()
        val overrides = arrayListOf(
            "ppt/presentation.xml" to "presentationml.presentation.main", "ppt/slideMasters/slideMaster1.xml" to "presentationml.slideMaster",
            "ppt/slideLayouts/slideLayout1.xml" to "presentationml.slideLayout", "ppt/theme/theme1.xml" to "theme"
        )
        val ids = StringBuilder()
        pages.forEachIndexed { i, p ->
            val image = p.picture?.let { images[it.source] }
            val rels = arrayListOf("slideLayout" to "../slideLayouts/slideLayout1.xml")
            if (image != null) { media["ppt/media/image${i + 1}.jpg"] = image.jpeg; rels += "image" to "../media/image${i + 1}.jpg" }
            parts += "ppt/slides/slide${i + 1}.xml" to slide(t, p, image, i, pages.size, marked)
            if (p.notes.isNotEmpty()) {
                val notes = Shapes()
                notes.box(457200, 457200, 5943600, 8229600, null, p.notes.lines().joinToString("") { line(it, 1200, "212633") })
                parts += "ppt/notesSlides/notesSlide${i + 1}.xml" to OfficeDesigner.XML + "<p:notes $P><p:cSld><p:spTree>$TREE${notes.xml}</p:spTree></p:cSld></p:notes>"
                overrides += "ppt/notesSlides/notesSlide${i + 1}.xml" to "presentationml.notesSlide"
                rels += "notesSlide" to "../notesSlides/notesSlide${i + 1}.xml"
            }
            parts += "ppt/slides/_rels/slide${i + 1}.xml.rels" to OfficeDesigner.rels(*rels.toTypedArray())
            overrides += "ppt/slides/slide${i + 1}.xml" to "presentationml.slide"
            ids.append("<p:sldId id=\"${256 + i}\" r:id=\"rId${i + 2}\"/>")
        }
        val presentationRels = listOf("slideMaster" to "slideMasters/slideMaster1.xml") + pages.indices.map { "slide" to "slides/slide${it + 1}.xml" }
        val clrMap = "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>"
        val x = OfficeDesigner.XML
        val all = listOf(
            "[Content_Types].xml" to OfficeDesigner.types(overrides, if (media.isEmpty()) emptyList() else listOf("jpg" to "image/jpeg")),
            "_rels/.rels" to OfficeDesigner.rels("officeDocument" to "ppt/presentation.xml"),
            "ppt/presentation.xml" to x + "<p:presentation $P><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst><p:sldIdLst>$ids</p:sldIdLst><p:sldSz cx=\"$W\" cy=\"$H\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>",
            "ppt/_rels/presentation.xml.rels" to OfficeDesigner.rels(*presentationRels.toTypedArray()),
            "ppt/slideMasters/slideMaster1.xml" to x + "<p:sldMaster $P><p:cSld><p:spTree>$TREE</p:spTree></p:cSld>$clrMap<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst></p:sldMaster>",
            "ppt/slideMasters/_rels/slideMaster1.xml.rels" to OfficeDesigner.rels("slideLayout" to "../slideLayouts/slideLayout1.xml", "theme" to "../theme/theme1.xml"),
            "ppt/slideLayouts/slideLayout1.xml" to x + "<p:sldLayout $P type=\"blank\"><p:cSld name=\"Blank\"><p:spTree>$TREE</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>",
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to OfficeDesigner.rels("slideMaster" to "../slideMasters/slideMaster1.xml"),
            "ppt/theme/theme1.xml" to theme(t)
        ) + parts
        return OfficeParts(all, media)
    }
}
