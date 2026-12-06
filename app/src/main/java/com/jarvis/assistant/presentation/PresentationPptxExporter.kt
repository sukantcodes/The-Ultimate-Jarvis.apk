package com.jarvis.assistant.presentation

import com.jarvis.assistant.tools.files.OfficeDesigner
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class PptxExportReport(
    val outputFile: File,
    val slideCount: Int,
    val nativeChartCount: Int,
    val nativeTableCount: Int,
    val speakerNotesCount: Int,
    val embedded3dSnapshotCount: Int,
    val compatibilityNotes: List<String>
)

/**
 * Exports a [PresentationDeck] to a genuine, editable OOXML `.pptx` PowerPoint package
 * containing editable text boxes (`<p:sp>`), native OOXML tables (`<a:tbl>`),
 * editable native charts (`ppt/charts/chartN.xml`), slide transitions (`<p:transition>`),
 * timed element entrance animations (`<p:timing>`), presenter speaker notes (`notesSlideN.xml`),
 * and captured high-res 3D PNG snapshots (`ppt/media/`).
 */
object PresentationPptxExporter {

    private const val NS_P = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
    private const val SLIDE_W = 12192000 // 16:9 EMU
    private const val SLIDE_H = 6858000

    fun exportToFile(deck: PresentationDeck, outputFile: File): PptxExportReport {
        val parts = LinkedHashMap<String, ByteArray>()
        val p = deck.preset

        var chartCounter = 0
        var tableCounter = 0
        var notesCounter = 0
        var snapshotCounter = 0

        val slideRelsInPres = StringBuilder()
        val slideIdList = StringBuilder()
        val contentTypeOverrides = StringBuilder()

        // Base master / layout / theme
        parts["ppt/theme/theme1.xml"] = themeXml(deck).toByteArray(Charsets.UTF_8)
        parts["ppt/slideMasters/slideMaster1.xml"] = masterXml(p.bgHex, p.textPrimaryHex).toByteArray(Charsets.UTF_8)
        parts["ppt/slideMasters/_rels/slideMaster1.xml.rels"] =
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/></Relationships>"""
                .toByteArray(Charsets.UTF_8)
        parts["ppt/slideLayouts/slideLayout1.xml"] =
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><p:sldLayout $NS_P type="blank"><p:cSld name="JARVIS Studio"><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld></p:sldLayout>"""
                .toByteArray(Charsets.UTF_8)
        parts["ppt/slideLayouts/_rels/slideLayout1.xml.rels"] =
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/></Relationships>"""
                .toByteArray(Charsets.UTF_8)

        deck.slides.forEachIndexed { sIdx, slide ->
            val slideNum = sIdx + 1
            val rels = StringBuilder()
            rels.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
            rels.append("""<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/>""")
            var nextRelId = 2

            val shapesXml = StringBuilder()
            val animItems = ArrayList<Pair<Int, AnimationSpec>>()
            var shapeId = 2

            // Embed captured 3D WebGL snapshot OR slide visual if present cleanly
            val snapshotFile = slide.captured3dSnapshotPath?.let(::File)?.takeIf { it.isFile && it.length() > 0 }
            var threeDRelId: String? = null
            if (snapshotFile != null) {
                val mediaName = "three_d_$slideNum.png"
                parts["ppt/media/$mediaName"] = snapshotFile.readBytes()
                val rId = "rId${nextRelId++}"
                threeDRelId = rId
                snapshotCounter++
                rels.append("""<Relationship Id="$rId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/$mediaName"/>""")
            }

            // Speaker Notes
            if (slide.speakerNotes.isNotBlank()) {
                notesCounter++
                val nRId = "rId${nextRelId++}"
                rels.append("""<Relationship Id="$nRId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide" Target="../notesSlides/notesSlide$slideNum.xml"/>""")
                parts["ppt/notesSlides/notesSlide$slideNum.xml"] = notesSlideXml(slide.speakerNotes).toByteArray(Charsets.UTF_8)
                parts["ppt/notesSlides/_rels/notesSlide$slideNum.xml.rels"] =
                    """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="../slides/slide$slideNum.xml"/></Relationships>"""
                        .toByteArray(Charsets.UTF_8)
                contentTypeOverrides.append("""<Override PartName="/ppt/notesSlides/notesSlide$slideNum.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.notesSlide+xml"/>""")
            }

            // Decorative top accent bar
            shapesXml.append(solidBoxXml(shapeId++, 0, 0, SLIDE_W, 85000, p.accentHex, ""))

            slide.elements.forEach { el ->
                val x = (el.xPct / 100f * SLIDE_W).toInt()
                val y = (el.yPct / 100f * SLIDE_H).toInt()
                val cx = (el.wPct / 100f * SLIDE_W).toInt().coerceAtLeast(300_000)
                val cy = (el.hPct / 100f * SLIDE_H).toInt().coerceAtLeast(250_000)

                when (el.kind) {
                    SlideElementKind.HEADING -> {
                        val id = shapeId++
                        if (el.animation.type != ElementAnimationType.NONE) animItems += id to el.animation
                        shapesXml.append(textBoxXml(id, x, y, cx, cy, null, paragraphXml(el.text.ifBlank { slide.title }, 3400, p.textPrimaryHex, bold = true)))
                    }
                    SlideElementKind.SUBTITLE, SlideElementKind.BODY -> {
                        val id = shapeId++
                        if (el.animation.type != ElementAnimationType.NONE) animItems += id to el.animation
                        shapesXml.append(textBoxXml(id, x, y, cx, cy, null, paragraphXml(el.text, 1800, p.textMutedHex)))
                    }
                    SlideElementKind.BULLETS -> {
                        val id = shapeId++
                        if (el.animation.type != ElementAnimationType.NONE) animItems += id to el.animation
                        val paras = el.bullets.joinToString("") { b -> paragraphXml(b, 1650, p.textPrimaryHex, bulletHex = p.accentHex) }
                        shapesXml.append(textBoxXml(id, x, y, cx, cy, p.surfaceHex, paras))
                    }
                    SlideElementKind.METRIC_CARD -> {
                        val id = shapeId++
                        if (el.animation.type != ElementAnimationType.NONE) animItems += id to el.animation
                        val paras = paragraphXml(el.metricValue, 3200, p.accentHex, bold = true) + paragraphXml(el.title, 1500, p.textMutedHex)
                        shapesXml.append(textBoxXml(id, x, y, cx, cy, p.surfaceHex, paras, shape = "roundRect"))
                    }
                    SlideElementKind.CHART -> {
                        val c = el.chart
                        if (c != null) {
                            chartCounter++
                            val cId = "rId${nextRelId++}"
                            rels.append("""<Relationship Id="$cId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart" Target="../charts/chart$chartCounter.xml"/>""")
                            parts["ppt/charts/chart$chartCounter.xml"] = chartXml(c, p.accentHex).toByteArray(Charsets.UTF_8)
                            contentTypeOverrides.append("""<Override PartName="/ppt/charts/chart$chartCounter.xml" ContentType="application/vnd.openxmlformats-officedocument.drawingml.chart+xml"/>""")
                            val gId = shapeId++
                            animItems += gId to el.animation.let {
                                if (it.type == ElementAnimationType.NONE) AnimationSpec(ElementAnimationType.SCALE_SNAP, 260, 620, 4) else it
                            }
                            shapesXml.append(chartFrameXml(gId, cId, x, y, cx, cy))
                        }
                    }
                    SlideElementKind.TABLE -> {
                        val t = el.table
                        if (t != null) {
                            tableCounter++
                            val tId = shapeId++
                            animItems += tId to el.animation.let {
                                if (it.type == ElementAnimationType.NONE) AnimationSpec(ElementAnimationType.FADE_RISE, 240, 580, 4) else it
                            }
                            shapesXml.append(tableFrameXml(tId, t, x, y, cx, cy, p.surfaceHex, p.accentHex, p.textPrimaryHex))
                        }
                    }
                    SlideElementKind.THREE_D_SCENE -> {
                        if (threeDRelId != null) {
                            val pId = shapeId++
                            animItems += pId to el.animation.let {
                                if (it.type == ElementAnimationType.NONE) AnimationSpec(ElementAnimationType.ORBIT_PULSE, 220, 680, 3) else it
                            }
                            shapesXml.append(pictureXml(pId, threeDRelId, x, y, cx, cy))
                        } else {
                            val id = shapeId++
                            animItems += id to el.animation.let {
                                if (it.type == ElementAnimationType.NONE) AnimationSpec(ElementAnimationType.ORBIT_PULSE, 220, 680, 3) else it
                            }
                            val paras = paragraphXml("3D Scene: ${el.threeDType.label}", 1600, p.accentHex, bold = true) +
                                paragraphXml("Open Presentation Studio for real-time interactive WebGL rotation", 1200, p.textMutedHex)
                            shapesXml.append(textBoxXml(id, x, y, cx, cy, p.surfaceHex, paras, shape = "roundRect"))
                        }
                    }
                    SlideElementKind.IMAGE -> {
                        val imgFile = el.imagePath?.let(::File)?.takeIf { it.isFile && it.length() > 0 }
                        if (imgFile != null) {
                            val mName = "slide_${slideNum}_${shapeId}.${imgFile.extension.ifBlank { "png" }}"
                            parts["ppt/media/$mName"] = imgFile.readBytes()
                            val rId = "rId${nextRelId++}"
                            rels.append("""<Relationship Id="$rId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="../media/$mName"/>""")
                            val picId = shapeId++
                            animItems += picId to el.animation
                            shapesXml.append(pictureXml(picId, rId, x, y, cx, cy))
                        }
                    }
                }
            }

            rels.append("</Relationships>")
            parts["ppt/slides/_rels/slide$slideNum.xml.rels"] = rels.toString().toByteArray(Charsets.UTF_8)
            parts["ppt/slides/slide$slideNum.xml"] = slideXml(p.bgHex, shapesXml.toString(), slide.transition, animItems).toByteArray(Charsets.UTF_8)

            val presRelId = "rId${slideNum + 1}"
            slideRelsInPres.append("""<Relationship Id="$presRelId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide$slideNum.xml"/>""")
            slideIdList.append("""<p:sldId id="${255 + slideNum}" r:id="$presRelId"/>""")
            contentTypeOverrides.append("""<Override PartName="/ppt/slides/slide$slideNum.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/>""")
        }

        parts["_rels/.rels"] =
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/></Relationships>"""
                .toByteArray(Charsets.UTF_8)

        parts["ppt/presentation.xml"] =
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><p:presentation $NS_P><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst><p:sldIdLst>$slideIdList</p:sldIdLst><p:sldSz cx="$SLIDE_W" cy="$SLIDE_H"/><p:notesSz cx="6858000" cy="9144000"/></p:presentation>"""
                .toByteArray(Charsets.UTF_8)

        parts["ppt/_rels/presentation.xml.rels"] =
            """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>$slideRelsInPres</Relationships>"""
                .toByteArray(Charsets.UTF_8)

        parts["[Content_Types].xml"] = contentTypesXml(contentTypeOverrides.toString()).toByteArray(Charsets.UTF_8)

        outputFile.parentFile?.mkdirs()
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            parts.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        outputFile.writeBytes(baos.toByteArray())

        val notes = mutableListOf(
            "Text boxes, native OOXML tables ($tableCounter), native OOXML charts ($chartCounter), transitions, and speaker notes ($notesCounter) are 100% editable in PowerPoint & Google Slides."
        )
        notes += if (snapshotCounter > 0) {
            "Embedded $snapshotCounter high-resolution WebGL 3D PNG snapshot(s) from the interactive stage (real-time 3D rotation remains live inside JARVIS Presentation Studio)."
        } else {
            "Standard PPTX does not run arbitrary Three.js shaders; open inside JARVIS Presentation Studio for live interactive 3D rotation or export snapshots from Stage."
        }

        return PptxExportReport(outputFile, deck.slides.size, chartCounter, tableCounter, notesCounter, snapshotCounter, notes)
    }

    private fun slideXml(bgHex: String, shapes: String, tr: SlideTransition, animItems: List<Pair<Int, AnimationSpec>>): String {
        val tag = if (tr == SlideTransition.NONE) "<p:fade/>" else {
            when (tr.pptxTag) {
                "wipe", "cover", "push" -> """<p:${tr.pptxTag} dir="${tr.pptxDirection}"/>"""
                "strips" -> """<p:strips dir="rd"/>"""
                "comb" -> """<p:comb dir="horz"/>"""
                "wheel" -> """<p:wheel spokes="4"/>"""
                "morph", "circle", "dissolve", "fade" -> "<p:${if (tr.pptxTag == "morph") "fade" else tr.pptxTag}/>"
                else -> "<p:fade/>"
            }
        }
        val trXml = """<p:transition spd="med" advTm="5000">$tag</p:transition>"""
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><p:sld $NS_P><p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val="$bgHex"/></a:solidFill><a:effectLst/></p:bgPr></p:bg><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>$shapes</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>$trXml${timingXml(animItems)}</p:sld>"""
    }

    private fun timingXml(items: List<Pair<Int, AnimationSpec>>): String {
        if (items.isEmpty()) return ""
        var node = 3
        val pars = items.mapIndexed { idx, (id, spec) ->
            val pId = node++; val setId = node++; val fxId = node++
            val tgt = """<p:tgtEl><p:spTgt spid="$id"/></p:tgtEl>"""
            val presetId = spec.type.pptxPresetId.takeIf { it > 1 } ?: 42
            val delay = spec.delayMs.coerceIn(0, 4000).takeIf { it > 0 } ?: (idx * 160)
            val dur = spec.durationMs.coerceIn(320, 1200)
            val filter = when (spec.type) {
                ElementAnimationType.TYPEWRITER_MASK -> "wipe(right)"
                ElementAnimationType.KINETIC_SLIDE -> "slide(fromLeft)"
                ElementAnimationType.SCALE_SNAP, ElementAnimationType.ORBIT_PULSE -> "dissolve"
                else -> "fade"
            }
            val extraMotion = if (presetId == 42 || spec.type == ElementAnimationType.FADE_RISE || spec.type == ElementAnimationType.PARALLAX_DRIFT) {
                val moveId = node++
                """<p:anim calcmode="lin" valueType="num"><p:cBhvr><p:cTn id="$moveId" dur="$dur" decel="100000" fill="hold"/>$tgt<p:attrNameLst><p:attrName>ppt_y</p:attrName></p:attrNameLst></p:cBhvr><p:tavLst><p:tav tm="0"><p:val><p:strVal val="#ppt_y+.06"/></p:val></p:tav><p:tav tm="100000"><p:val><p:strVal val="#ppt_y"/></p:val></p:tav></p:tavLst></p:anim>"""
            } else ""
            """<p:par><p:cTn id="$pId" presetID="$presetId" presetClass="entr" presetSubtype="4" fill="hold" nodeType="${if (idx == 0) "afterEffect" else "withEffect"}"><p:stCondLst><p:cond delay="$delay"/></p:stCondLst><p:childTnLst><p:set><p:cBhvr><p:cTn id="$setId" dur="1" fill="hold"><p:stCondLst><p:cond delay="0"/></p:stCondLst></p:cTn>$tgt<p:attrNameLst><p:attrName>style.visibility</p:attrName></p:attrNameLst></p:cBhvr><p:to><p:strVal val="visible"/></p:to></p:set><p:animEffect transition="in" filter="$filter"><p:cBhvr><p:cTn id="$fxId" dur="$dur"/>$tgt</p:cBhvr></p:animEffect>$extraMotion</p:childTnLst></p:cTn></p:par>"""
        }.joinToString("")
        val w1 = node++; val w2 = node
        return """<p:timing><p:tnLst><p:par><p:cTn id="1" dur="indefinite" restart="never" nodeType="tmRoot"><p:childTnLst><p:seq concurrent="1" nextAc="seek"><p:cTn id="2" dur="indefinite" nodeType="mainSeq"><p:childTnLst><p:par><p:cTn id="$w1" fill="hold"><p:stCondLst><p:cond delay="indefinite"/><p:cond evt="onBegin" delay="0"><p:tn val="2"/></p:cond></p:stCondLst><p:childTnLst><p:par><p:cTn id="$w2" fill="hold"><p:stCondLst><p:cond delay="0"/></p:stCondLst><p:childTnLst>$pars</p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn></p:seq></p:childTnLst></p:cTn></p:par></p:tnLst></p:timing>"""
    }

    private fun solidBoxXml(id: Int, x: Int, y: Int, cx: Int, cy: Int, hex: String, paras: String) =
        textBoxXml(id, x, y, cx, cy, hex, paras.ifEmpty { "<a:p/>" })

    private fun textBoxXml(id: Int, x: Int, y: Int, cx: Int, cy: Int, fillHex: String?, paras: String, shape: String = "rect"): String {
        val fill = fillHex?.let { """<a:solidFill><a:srgbClr val="$it"/></a:solidFill>""" } ?: "<a:noFill/>"
        return """<p:sp><p:nvSpPr><p:cNvPr id="$id" name="Shape $id"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x="$x" y="$y"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="$shape"><a:avLst/></a:prstGeom>$fill<a:ln><a:noFill/></a:ln></p:spPr><p:txBody><a:bodyPr wrap="square" lIns="110000" rIns="110000" tIns="70000" bIns="70000"><a:normAutofit/></a:bodyPr><a:lstStyle/>$paras</p:txBody></p:sp>"""
    }

    private fun paragraphXml(text: String, sz: Int, colorHex: String, bold: Boolean = false, bulletHex: String? = null): String {
        val pPr = if (bulletHex != null) """<a:pPr marL="300000" indent="-220000"><a:spcBef><a:spcPts val="1000"/></a:spcBef><a:buClr><a:srgbClr val="$bulletHex"/></a:buClr><a:buChar char="●"/></a:pPr>""" else ""
        return """<a:p>$pPr<a:r><a:rPr lang="en-US" sz="$sz" b="${if (bold) 1 else 0}"><a:solidFill><a:srgbClr val="$colorHex"/></a:solidFill></a:rPr><a:t>${OfficeDesigner.esc(text)}</a:t></a:r></a:p>"""
    }

    private fun pictureXml(id: Int, rId: String, x: Int, y: Int, cx: Int, cy: Int) =
        """<p:pic><p:nvPicPr><p:cNvPr id="$id" name="Picture $id"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed="$rId"/><a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr><a:xfrm><a:off x="$x" y="$y"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr></p:pic>"""

    private fun chartFrameXml(id: Int, relId: String, x: Int, y: Int, cx: Int, cy: Int) =
        """<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="$id" name="Chart $id"/><p:cNvGraphicFramePr/><p:nvPr/></p:nvGraphicFramePr><p:xfrm><a:off x="$x" y="$y"/><a:ext cx="$cx" cy="$cy"/></p:xfrm><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/chart"><c:chart xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" r:id="$relId"/></a:graphicData></a:graphic></p:graphicFrame>"""

    private fun chartXml(chart: SlideChartSpec, accentHex: String): String {
        val cats = chart.categories
        val vals = chart.series.firstOrNull()?.values.orEmpty()
        val sName = chart.series.firstOrNull()?.name ?: "Series"
        val catPts = cats.mapIndexed { i, c -> """<c:pt idx="$i"><c:v>${OfficeDesigner.esc(c)}</c:v></c:pt>""" }.joinToString("")
        val valPts = vals.mapIndexed { i, v -> """<c:pt idx="$i"><c:v>$v</c:v></c:pt>""" }.joinToString("")
        val ser = """<c:ser><c:idx val="0"/><c:order val="0"/><c:tx><c:v>${OfficeDesigner.esc(sName)}</c:v></c:tx><c:spPr><a:solidFill><a:srgbClr val="$accentHex"/></a:solidFill></c:spPr><c:cat><c:strRef><c:strCache><c:ptCount val="${cats.size}"/>$catPts</c:strCache></c:strRef></c:cat><c:val><c:numRef><c:numCache><c:formatCode>General</c:formatCode><c:ptCount val="${vals.size}"/>$valPts</c:numCache></c:numRef></c:val></c:ser>"""
        val plotTag = when (chart.kind) {
            ChartKind.BAR -> """<c:barChart><c:barDir val="col"/><c:grouping val="clustered"/>$ser<c:axId val="1"/><c:axId val="2"/></c:barChart><c:catAx><c:axId val="1"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:axPos val="b"/><c:crossAx val="2"/></c:catAx><c:valAx><c:axId val="2"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:axPos val="l"/><c:crossAx val="1"/></c:valAx>"""
            ChartKind.LINE -> """<c:lineChart><c:grouping val="standard"/>$ser<c:axId val="1"/><c:axId val="2"/></c:lineChart><c:catAx><c:axId val="1"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:axPos val="b"/><c:crossAx val="2"/></c:catAx><c:valAx><c:axId val="2"/><c:scaling><c:orientation val="minMax"/></c:scaling><c:axPos val="l"/><c:crossAx val="1"/></c:valAx>"""
            ChartKind.DONUT -> """<c:doughnutChart><c:varyColors val="1"/>$ser<c:holeSize val="55"/></c:doughnutChart>"""
        }
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><c:chartSpace xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><c:chart><c:title><c:tx><c:rich><a:bodyPr/><a:lstStyle/><a:p><a:r><a:rPr sz="1600" b="1"/><a:t>${OfficeDesigner.esc(chart.title)}</a:t></a:r></a:p></c:rich></c:tx></c:title><c:plotArea><c:layout/>$plotTag</c:plotArea></c:chart></c:chartSpace>"""
    }

    private fun tableFrameXml(id: Int, table: SlideTableSpec, x: Int, y: Int, cx: Int, cy: Int, fillHex: String, accentHex: String, textHex: String): String {
        val cols = table.headers.size.coerceAtLeast(1)
        val colW = cx / cols
        val gridCols = (0 until cols).joinToString("") { """<a:gridCol w="$colW"/>""" }
        val rowH = cy / (table.rows.size + 1).coerceAtLeast(1)

        fun cell(txt: String, isHeader: Boolean): String =
            """<a:tc><a:txBody><a:bodyPr/><a:lstStyle/>${paragraphXml(txt, if (isHeader) 1500 else 1350, if (isHeader) accentHex else textHex, isHeader)}</a:txBody><a:tcPr><a:solidFill><a:srgbClr val="$fillHex"/></a:solidFill></a:tcPr></a:tc>"""

        val hdrRow = """<a:tr h="$rowH">${table.headers.joinToString("") { cell(it, true) }}</a:tr>"""
        val bodyRows = table.rows.joinToString("") { row ->
            val padded = (0 until cols).map { row.getOrElse(it) { "" } }
            """<a:tr h="$rowH">${padded.joinToString("") { cell(it, false) }}</a:tr>"""
        }
        return """<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="$id" name="Table $id"/><p:cNvGraphicFramePr><a:graphicFrameLocks noGrp="1"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr><p:xfrm><a:off x="$x" y="$y"/><a:ext cx="$cx" cy="$cy"/></p:xfrm><a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/table"><a:tbl><a:tblPr/><a:tblGrid>$gridCols</a:tblGrid>$hdrRow$bodyRows</a:tbl></a:graphicData></a:graphic></p:graphicFrame>"""
    }

    private fun notesSlideXml(notes: String) =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><p:notes $NS_P><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/><p:sp><p:nvSpPr><p:cNvPr id="2" name="Notes Placeholder"/><p:cNvSpPr><a:spLocks noGrp="1"/></p:cNvSpPr><p:nvPr><p:ph type="body" idx="1"/></p:nvPr></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:r><a:t>${OfficeDesigner.esc(notes)}</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:notes>"""

    private fun masterXml(bgHex: String, textHex: String) =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><p:sldMaster $NS_P><p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val="$bgHex"/></a:solidFill><a:effectLst/></p:bgPr></p:bg><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld><p:clrMap bg1="dk1" tx1="lt1" bg2="dk2" tx2="lt2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="accent1" folHlink="accent2"/><p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst><p:txStyles><p:titleStyle><a:lvl1pPr><a:defRPr sz="3600" b="1"><a:solidFill><a:srgbClr val="$textHex"/></a:solidFill></a:defRPr></a:lvl1pPr></p:titleStyle><p:bodyStyle><a:lvl1pPr><a:defRPr sz="1800"><a:solidFill><a:srgbClr val="$textHex"/></a:solidFill></a:defRPr></a:lvl1pPr></p:bodyStyle></p:txStyles></p:sldMaster>"""

    private fun themeXml(deck: PresentationDeck): String {
        val p = deck.preset
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="JARVIS ${p.displayName}"><a:themeElements><a:clrScheme name="JARVIS"><a:dk1><a:srgbClr val="${p.bgHex}"/></a:dk1><a:lt1><a:srgbClr val="${p.textPrimaryHex}"/></a:lt1><a:dk2><a:srgbClr val="${p.surfaceHex}"/></a:dk2><a:lt2><a:srgbClr val="${p.textMutedHex}"/></a:lt2><a:accent1><a:srgbClr val="${p.accentHex}"/></a:accent1><a:accent2><a:srgbClr val="${p.secondaryHex}"/></a:accent2><a:accent3><a:srgbClr val="${p.accentHex}"/></a:accent3><a:accent4><a:srgbClr val="${p.secondaryHex}"/></a:accent4><a:accent5><a:srgbClr val="${p.accentHex}"/></a:accent5><a:accent6><a:srgbClr val="${p.secondaryHex}"/></a:accent6><a:hlink><a:srgbClr val="${p.accentHex}"/></a:hlink><a:folHlink><a:srgbClr val="${p.secondaryHex}"/></a:folHlink></a:clrScheme><a:fontScheme name="JARVIS"><a:majorFont><a:latin typeface="Calibri Light"/></a:majorFont><a:minorFont><a:latin typeface="Calibri"/></a:minorFont></a:fontScheme><a:fmtScheme name="JARVIS"><a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst><a:lnStyleLst><a:ln w="9525"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln></a:lnStyleLst><a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst><a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>"""
    }

    private fun contentTypesXml(overrides: String) =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="png" ContentType="image/png"/><Default Extension="jpg" ContentType="image/jpeg"/><Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/><Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/><Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/><Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>$overrides</Types>"""
}
