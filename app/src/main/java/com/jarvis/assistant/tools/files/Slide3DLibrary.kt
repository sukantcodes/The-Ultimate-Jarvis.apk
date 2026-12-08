package com.jarvis.assistant.tools.files

import java.util.Locale

internal data class Slide3DPlacement(
    val shapeIds: List<Int>,
    val kind: Slide3DKind,
    val continuousMotion: Boolean,
    val hasGlbAsset: Boolean = false
)

internal class EmbeddedGlbAsset(
    val kind: Slide3DKind,
    val glbBytes: ByteArray,
    val pngFallbackBytes: ByteArray
)

/**
 * Composable 3D object library (`globe`, `cubes`, `rings`, `spheres`, `ribbons`, `particles`, `podiums`,
 * and topic-specific sculptural emblems) rendered with native ECMA-376 DrawingML 3D (`a:scene3d`, `a:sp3d`,
 * bevels, lighting, materials), continuous OOXML motion loops, and optional glTF 2.0 `.glb` + PNG fallback.
 */
internal object Slide3DLibrary {

    const val NS_AM3D = "xmlns:am3d=\"http://schemas.microsoft.com/office/drawing/2017/model3d\""
    const val REL_MODEL3D = "http://schemas.microsoft.com/office/2017/06/relationships/model3d"

    fun resolveKind(hint: String?, title: String, family: SlideFamily): Slide3DKind? {
        val h = hint?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (h in setOf("none", "off", "false", "0", "static")) return null
        if (h.isNotEmpty()) {
            return when {
                h.contains("globe") || h.contains("earth") || h.contains("world") -> Slide3DKind.GLOBE
                h.contains("cube") || h.contains("box") || h.contains("voxel") || h.contains("block") -> Slide3DKind.CUBES
                h.contains("ring") || h.contains("torus") || h.contains("orbit") || h.contains("halo") -> Slide3DKind.RINGS
                h.contains("sphere") || h.contains("orb") || h.contains("atom") -> Slide3DKind.SPHERES
                h.contains("ribbon") || h.contains("wave") || h.contains("flow") -> Slide3DKind.RIBBONS
                h.contains("particle") || h.contains("star") || h.contains("dot") || h.contains("cloud") -> Slide3DKind.PARTICLES
                h.contains("podium") || h.contains("stage") || h.contains("pedestal") -> Slide3DKind.PODIUMS
                h.contains("finance") || h.contains("chart") || h.contains("growth") -> Slide3DKind.TOPIC_FINANCE
                h.contains("eco") || h.contains("solar") || h.contains("nature") -> Slide3DKind.TOPIC_ECO
                h.contains("heritage") || h.contains("lotus") || h.contains("mandala") -> Slide3DKind.TOPIC_HERITAGE
                else -> Slide3DKind.TOPIC_TECH
            }
        }
        val t = title.lowercase(Locale.ROOT)
        return when {
            Regex("\\b(global|world|earth|planet|international|geo|climate|network)\\b").containsMatchIn(t) -> Slide3DKind.GLOBE
            Regex("\\b(ai|neural|robot|quantum|tech|code|cyber|cloud|data)\\b").containsMatchIn(t) -> Slide3DKind.TOPIC_TECH
            Regex("\\b(revenue|finance|growth|market|roi|capital|profit)\\b").containsMatchIn(t) -> Slide3DKind.TOPIC_FINANCE
            Regex("\\b(solar|green|forest|energy|clean|earth|sustainable)\\b").containsMatchIn(t) -> Slide3DKind.TOPIC_ECO
            Regex("\\b(india|heritage|culture|tagore|temple|art|history)\\b").containsMatchIn(t) -> Slide3DKind.TOPIC_HERITAGE
            family == SlideFamily.ISOMETRIC_3D -> Slide3DKind.CUBES
            family == SlideFamily.AURORA -> Slide3DKind.SPHERES
            family == SlideFamily.GLASS -> Slide3DKind.RINGS
            family == SlideFamily.NEON -> Slide3DKind.PARTICLES
            family == SlideFamily.LUXURY -> Slide3DKind.PODIUMS
            family == SlideFamily.CREATIVE -> Slide3DKind.RIBBONS
            family == SlideFamily.TECH -> Slide3DKind.CUBES
            family == SlideFamily.NATURE -> Slide3DKind.TOPIC_ECO
            family == SlideFamily.INDIAN_HERITAGE -> Slide3DKind.TOPIC_HERITAGE
            else -> Slide3DKind.RINGS
        }
    }

    /** DrawingML `<a:scene3d>` + `<a:sp3d>` block placed cleanly inside `<p:spPr>`. */
    fun dml3dProperties(
        extrudePt: Double = 14.0,
        material: String = "plastic",
        extrudeHex: String = "1E293B",
        camera: String = "perspectiveContrastingLeftFacing",
        latDeg: Int = 25,
        lonDeg: Int = 325
    ): String {
        val extEmu = SlideTypography.emu(extrudePt)
        val hex = SlideColors.cleanHex(extrudeHex)
        val lEmu = latDeg * 60000
        val loEmu = lonDeg * 60000
        return "<a:scene3d>" +
            "<a:camera prst=\"$camera\"><a:rot lat=\"$lEmu\" lon=\"$loEmu\" rev=\"0\"/></a:camera>" +
            "<a:lightRig rig=\"threePt\" dir=\"tl\"><a:rot lat=\"0\" lon=\"0\" rev=\"0\"/></a:lightRig>" +
            "</a:scene3d>" +
            "<a:sp3d extrusionH=\"$extEmu\" contourW=\"12700\" prstMaterial=\"$material\">" +
            "<a:bevelT w=\"63500\" h=\"63500\" prst=\"softRound\"/>" +
            "<a:bevelB w=\"38100\" h=\"38100\" prst=\"circle\"/>" +
            "<a:extrusionClr><a:srgbClr val=\"$hex\"/></a:extrusionClr>" +
            "</a:sp3d>"
    }

    /**
     * Emits a native DrawingML 3D cluster on [x, y, w, h] and optionally embeds a procedural GLB + PNG fallback
     * via `mc:AlternateContent` when requested (zero interference with slide text or user image rIds).
     */
    fun place3DCluster(
        s: SlideDesigner.Shapes,
        d: SlideDesign,
        kind: Slide3DKind,
        x: Double,
        y: Double,
        w: Double,
        h: Double,
        embedGlb: Boolean,
        continuousMotion: Boolean
    ): Slide3DPlacement {
        val pal = d.palette
        val ids = ArrayList<Int>()
        val extDark = SlideColors.blend(pal.primary, "05080F", 0.55)
        val c1 = pal.accent
        val c2 = pal.primary
        val c3 = pal.secondary
        val cx = x + w / 2.0
        val cy = y + h / 2.0

        fun part(px: Double, py: Double, pw: Double, ph: Double, fill: String, shape: String, idx: Int, alpha: Int = 92, extrude: Double = 14.0, mat: String = "plastic") {
            val spid = s.box3d(
                x = px, y = py, w = pw, h = ph,
                fill = fill, shape = shape, alpha = alpha,
                outline = SlideColors.blend(fill, "FFFFFF", 0.25),
                name = "Jarvis3D:${kind.id}:$idx",
                dml3d = dml3dProperties(extrude, mat, extDark)
            )
            ids += spid
        }

        when (kind) {
            Slide3DKind.GLOBE -> {
                val dOuter = minOf(w, h) * 0.72
                val dMid = dOuter * 0.86
                part(cx - dOuter * 0.56, cy - dOuter * 0.24, dOuter * 1.12, dOuter * 0.48, c3, "donut", 0, alpha = 68, extrude = 6.0, mat = "translucentPowder")
                part(cx - dMid / 2, cy - dMid / 2, dMid, dMid, c2, "ellipse", 1, alpha = 94, extrude = 24.0, mat = "metal")
                part(cx - dMid * 0.28, cy - dMid * 0.28, dMid * 0.22, dMid * 0.22, c1, "ellipse", 2, alpha = 82, extrude = 10.0)
            }
            Slide3DKind.CUBES -> {
                val u = minOf(w, h) * 0.36
                part(cx - u * 0.95, cy - u * 0.15, u, u, c3, "roundRect", 0, alpha = 88, extrude = 22.0, mat = "warmMatte")
                part(cx - u * 0.25, cy - u * 0.75, u * 1.05, u * 1.05, c2, "roundRect", 1, alpha = 95, extrude = 28.0, mat = "plastic")
                part(cx + u * 0.12, cy + u * 0.10, u * 0.78, u * 0.78, c1, "roundRect", 2, alpha = 92, extrude = 18.0, mat = "metal")
            }
            Slide3DKind.RINGS -> {
                val u = minOf(w, h) * 0.78
                part(cx - u / 2, cy - u / 2, u, u, c2, "donut", 0, alpha = 75, extrude = 12.0, mat = "metal")
                val u2 = u * 0.68
                part(cx - u2 / 2, cy - u2 / 2, u2, u2, c1, "donut", 1, alpha = 85, extrude = 16.0, mat = "plastic")
                val core = u * 0.26
                part(cx - core / 2, cy - core / 2, core, core, c3, "ellipse", 2, alpha = 95, extrude = 18.0, mat = "metal")
            }
            Slide3DKind.SPHERES -> {
                val u = minOf(w, h) * 0.44
                part(cx - u * 0.75, cy - u * 0.60, u * 1.15, u * 1.15, c2, "ellipse", 0, alpha = 92, extrude = 24.0, mat = "translucentPowder")
                part(cx + u * 0.05, cy - u * 0.15, u * 0.85, u * 0.85, c1, "ellipse", 1, alpha = 90, extrude = 20.0, mat = "metal")
                part(cx - u * 0.25, cy + u * 0.20, u * 0.62, u * 0.62, c3, "ellipse", 2, alpha = 88, extrude = 14.0, mat = "plastic")
            }
            Slide3DKind.RIBBONS -> {
                val rw = w * 0.78
                val rh = h * 0.22
                part(cx - rw * 0.55, cy - rh * 1.4, rw, rh, c2, "wave", 0, alpha = 80, extrude = 10.0, mat = "translucentPowder")
                part(cx - rw * 0.45, cy - rh * 0.2, rw, rh, c1, "wave", 1, alpha = 90, extrude = 14.0, mat = "plastic")
                part(cx - rw * 0.50, cy + rh * 0.9, rw * 0.85, rh * 0.9, c3, "wave", 2, alpha = 82, extrude = 10.0)
            }
            Slide3DKind.PARTICLES -> {
                val coords = listOf(
                    -0.32 to -0.28, 0.22 to -0.34, -0.05 to -0.04, 0.34 to 0.08,
                    -0.28 to 0.26, 0.10 to 0.30, 0.02 to -0.36
                )
                coords.forEachIndexed { idx, (dx, dy) ->
                    val sz = if (idx % 2 == 0) 24.0 else 16.0
                    val col = when (idx % 3) { 0 -> c1; 1 -> c2; else -> c3 }
                    part(cx + dx * w - sz / 2, cy + dy * h - sz / 2, sz, sz, col, if (idx % 2 == 0) "ellipse" else "diamond", idx, alpha = 86, extrude = 10.0, mat = "metal")
                }
            }
            Slide3DKind.PODIUMS -> {
                val bw = w * 0.26
                part(cx - bw * 1.35, cy + h * 0.05, bw, h * 0.35, c3, "roundRect", 0, alpha = 92, extrude = 18.0)
                part(cx - bw * 0.45, cy - h * 0.22, bw, h * 0.62, c1, "roundRect", 1, alpha = 96, extrude = 26.0, mat = "metal")
                part(cx + bw * 0.45, cy - h * 0.05, bw, h * 0.45, c2, "roundRect", 2, alpha = 94, extrude = 20.0)
            }
            Slide3DKind.TOPIC_FINANCE -> {
                val bw = w * 0.20
                for (i in 0..2) {
                    val bh = h * (0.28 + i * 0.18)
                    val bx = cx - bw * 1.7 + i * bw * 1.25
                    val by = cy + h * 0.35 - bh
                    part(bx, by, bw, bh, if (i == 2) c1 else if (i == 1) c2 else c3, "rect", i, alpha = 94, extrude = 22.0, mat = "metal")
                }
            }
            Slide3DKind.TOPIC_ECO -> {
                val u = minOf(w, h) * 0.62
                part(cx - u / 2, cy - u / 2, u, u, c1, "ellipse", 0, alpha = 88, extrude = 20.0, mat = "translucentPowder")
                part(cx - u * 0.35, cy - u * 0.05, u * 0.70, u * 0.45, c2, "teardrop", 1, alpha = 94, extrude = 16.0)
            }
            Slide3DKind.TOPIC_HERITAGE -> {
                val u = minOf(w, h) * 0.66
                part(cx - u / 2, cy - u / 2, u, u, c1, "octagon", 0, alpha = 84, extrude = 14.0, mat = "metal")
                part(cx - u * 0.35, cy - u * 0.35, u * 0.70, u * 0.70, c2, "diamond", 1, alpha = 94, extrude = 20.0)
                part(cx - u * 0.16, cy - u * 0.16, u * 0.32, u * 0.32, c3, "ellipse", 2, alpha = 96, extrude = 12.0, mat = "metal")
            }
            Slide3DKind.TOPIC_TECH -> {
                val u = minOf(w, h) * 0.42
                part(cx - u * 0.85, cy - u * 0.55, u, u, c2, "hexagon", 0, alpha = 88, extrude = 18.0, mat = "metal")
                part(cx - u * 0.15, cy - u * 0.25, u, u, c1, "hexagon", 1, alpha = 94, extrude = 24.0, mat = "plastic")
                part(cx - u * 0.45, cy + u * 0.15, u * 0.75, u * 0.75, c3, "ellipse", 2, alpha = 86, extrude = 14.0)
            }
        }

        if (embedGlb) {
            val glbBytes = SlideGlbBuilder.buildGlb(kind, pal.primary, pal.accent)
            val pngBytes = SlideGlbBuilder.buildFallbackPng(kind, pal.primary, pal.accent)
            val embeddedId = s.embedGlbWithFallback(
                EmbeddedGlbAsset(kind, glbBytes, pngBytes),
                x + w * 0.12, y + h * 0.12, w * 0.76, h * 0.76
            )
            ids += embeddedId
        }

        return Slide3DPlacement(ids, kind, continuousMotion, hasGlbAsset = embedGlb)
    }

    /** Generates continuous indefinite OOXML motion timing nodes for active 3D shape IDs. */
    fun buildContinuousMotionXml(shapeIds: List<Int>, nextId: () -> Int): String {
        if (shapeIds.isEmpty()) return ""
        return shapeIds.mapIndexed { i, spid ->
            val outerId = nextId()
            val animId = nextId()
            val tgt = "<p:tgtEl><p:spTgt spid=\"$spid\"/></p:tgtEl>"
            val motionTag = if (i % 2 == 0) {
                val dy = if (i % 4 == 0) "-0.022" else "0.022"
                "<p:animMotion origin=\"layout\" path=\"M 0 0 L 0 $dy L 0 0 E\" pathEditMode=\"relative\">" +
                    "<p:cBhvr><p:cTn id=\"$animId\" dur=\"3600\" repeatCount=\"indefinite\" fill=\"hold\"/>$tgt</p:cBhvr>" +
                    "</p:animMotion>"
            } else {
                val rotBy = if (i % 3 == 0) 21600000 else 1080000
                "<p:animRot by=\"$rotBy\">" +
                    "<p:cBhvr><p:cTn id=\"$animId\" dur=\"6000\" repeatCount=\"indefinite\" autoRev=\"1\" fill=\"hold\"/>$tgt</p:cBhvr>" +
                    "</p:animRot>"
            }
            "<p:par><p:cTn id=\"$outerId\" presetID=\"6\" presetClass=\"emph\" presetSubtype=\"0\" fill=\"hold\" nodeType=\"withEffect\">" +
                "<p:stCondLst><p:cond delay=\"${i * 120}\"/></p:stCondLst><p:childTnLst>$motionTag</p:childTnLst></p:cTn></p:par>"
        }.joinToString("")
    }
}
