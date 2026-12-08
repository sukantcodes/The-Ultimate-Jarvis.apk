package com.jarvis.assistant.tools.files

import java.util.Locale

internal object SlideCoverAndChrome {
    private const val W = 960.0
    private const val H = 540.0

    /** Ambient vector geometry painted behind slides while preserving high-contrast reading zones. */
    fun drawBgArt(s: SlideDesigner.Shapes, d: SlideDesign, isCover: Boolean) {
        if (isCover) return
        val pal = d.palette
        val softAlpha = if (pal.darkMode) 18 else 14
        val lineAlpha = if (pal.darkMode) 26 else 22

        when (d.bgArt) {
            BgArt.CLEAN_GRADIENT -> Unit
            BgArt.RADIAL_ORBS -> {
                s.box(760.0, -70.0, 290.0, 290.0, pal.accent, shape = "ellipse", alpha = softAlpha)
                s.box(-80.0, 390.0, 220.0, 220.0, pal.secondary, shape = "ellipse", alpha = softAlpha - 3)
            }
            BgArt.SWISS_GRID_LINES -> {
                for (gx in listOf(50.0, 336.0, 622.0, 910.0)) {
                    s.box(gx, 0.0, 1.0, H, pal.line, alpha = lineAlpha)
                }
                s.box(0.0, 502.0, W, 1.0, pal.line, alpha = lineAlpha)
            }
            BgArt.DIAGONAL_PLANES -> {
                s.box(790.0, 0.0, 170.0, 140.0, pal.primary, shape = "rtTriangle", alpha = softAlpha)
                s.box(0.0, 440.0, 140.0, 100.0, pal.accent, shape = "rtTriangle", alpha = softAlpha)
            }
            BgArt.BOTANICAL_ARCS -> {
                s.box(780.0, 360.0, 240.0, 240.0, pal.secondary, shape = "ellipse", alpha = softAlpha)
                s.box(830.0, 410.0, 140.0, 140.0, pal.accent, shape = "ellipse", alpha = softAlpha)
                s.box(-60.0, -60.0, 160.0, 160.0, pal.primary, shape = "ellipse", alpha = softAlpha - 4)
            }
            BgArt.TECH_CIRCUIT_NODES -> {
                s.box(0.0, 506.0, W, 1.0, pal.line, alpha = lineAlpha)
                s.box(780.0, 500.0, 12.0, 12.0, pal.accent, shape = "ellipse", alpha = 55)
                s.box(804.0, 505.0, 106.0, 2.0, pal.accent, alpha = 35)
                s.box(900.0, 110.0, 6.0, 6.0, pal.primary, shape = "ellipse", alpha = 45)
                s.box(902.5, 116.0, 1.0, 390.0, pal.line, alpha = lineAlpha)
            }
            BgArt.HERITAGE_CORNER_MOTIF -> {
                val frameHex = SlideColors.ensureContrast(pal.accent, pal.bgCanvas, 2.0)
                s.box(14.0, 14.0, W - 28.0, H - 28.0, null, outline = frameHex)
                s.box(10.0, 10.0, 10.0, 10.0, pal.accent, shape = "diamond")
                s.box(W - 20.0, 10.0, 10.0, 10.0, pal.accent, shape = "diamond")
                s.box(10.0, H - 20.0, 10.0, 10.0, pal.accent, shape = "diamond")
                s.box(W - 20.0, H - 20.0, 10.0, 10.0, pal.accent, shape = "diamond")
            }
            BgArt.AURORA_RIBBONS -> {
                s.box(640.0, -110.0, 440.0, 220.0, pal.accent, shape = "roundRect", alpha = softAlpha)
                s.box(520.0, 420.0, 520.0, 180.0, pal.secondary, shape = "roundRect", alpha = softAlpha)
            }
            BgArt.ISOMETRIC_PRISMS -> {
                val edge = SlideColors.blend(pal.primary, pal.bgCanvas, 0.72)
                s.box(866.0, 420.0, 58.0, 80.0, pal.surfaceAlt, shape = "rect", outline = pal.line, alpha = 55)
                s.box(880.0, 408.0, 58.0, 80.0, edge, shape = "rect", alpha = softAlpha + 6)
                s.box(795.0, 456.0, 52.0, 46.0, pal.accent, shape = "rect", alpha = softAlpha)
            }
            BgArt.EDITORIAL_MARGINS -> {
                s.box(34.0, 22.0, 1.0, H - 44.0, pal.line, alpha = lineAlpha + 10)
                s.box(W - 35.0, 22.0, 1.0, H - 44.0, pal.line, alpha = lineAlpha + 10)
                s.box(34.0, H - 30.0, W - 68.0, 1.0, pal.line, alpha = lineAlpha + 10)
            }
        }
    }

    /** Renders the cover slide using one of 12 genuinely distinct architectural cover compositions. */
    fun drawCover(
        s: SlideDesigner.Shapes,
        d: SlideDesign,
        title: String,
        sub: List<String>,
        image: DocImage?
    ) {
        val pal = d.palette
        val dark = d.darkCover
        val richCoverBg = when {
            pal.darkMode -> pal.bgCanvas
            dark && SlideColors.luminance(pal.primary) < 0.25 -> SlideColors.blend(pal.primary, "0B0E14", 0.20)
            dark -> SlideColors.blend(pal.primary, "0B0E14", 0.65)
            else -> pal.bgCanvas
        }
        val titleColor = when {
            pal.darkMode -> SlideColors.bestInk(richCoverBg, 4.7)
            dark -> SlideColors.bestInk(richCoverBg, 4.7)
            else -> SlideColors.ensureContrast(pal.primary, richCoverBg, 4.7)
        }
        val subColor = when {
            pal.darkMode -> pal.muted
            dark -> SlideColors.ensureContrast(SlideColors.blend(titleColor, richCoverBg, 0.18), richCoverBg, 4.6)
            else -> pal.ink
        }
        val accentOnCanvas = SlideColors.ensureContrast(if (pal.darkMode) pal.primary else pal.accent, richCoverBg, 3.0)

        var x = 60.0
        var w = if (image != null) 490.0 else 680.0
        var align = "l"
        var top = 112.0
        var drawRule = true

        when (d.coverComp) {
            CoverComp.DOUBLE_FRAME_CREST -> {
                s.box(20.0, 20.0, W - 40.0, H - 40.0, null, outline = pal.primary)
                s.box(28.0, 28.0, W - 56.0, H - 56.0, null, outline = pal.accent)
                for (cx in listOf(20.0, W - 20.0)) for (cy in listOf(20.0, H - 20.0)) {
                    s.box(cx - 8.0, cy - 8.0, 16.0, 16.0, pal.accent, shape = "diamond")
                }
                if (image != null) {
                    s.picture(image, 570.0, 56.0, 332.0, 428.0)
                    w = 460.0
                } else {
                    align = "ctr"; x = 100.0; w = 760.0
                    s.box(462.0, 56.0, 36.0, 36.0, accentOnCanvas, shape = "ellipse", animate = true)
                }
            }

            CoverComp.CENTERED_SEAL -> {
                s.box(24.0, 24.0, W - 48.0, H - 48.0, null, outline = accentOnCanvas)
                if (image != null) {
                    s.picture(image, 580.0, 48.0, 332.0, 444.0)
                    w = 480.0
                } else {
                    align = "ctr"; x = 100.0; w = 760.0
                    s.box(450.0, 46.0, 60.0, 60.0, pal.secondary, shape = "ellipse", outline = accentOnCanvas, animate = true)
                    s.box(466.0, 62.0, 28.0, 28.0, accentOnCanvas, shape = "diamond", animate = true)
                }
            }

            CoverComp.FULL_BLEED_SCRIM -> {
                if (image != null) {
                    s.picture(image, 0.0, 0.0, W, H, false)
                    val scrim = SlideColors.blend(pal.primary, "0B0E14", 0.35)
                    s.box(0.0, 0.0, 610.0, H, scrim, alpha = 88)
                    w = 500.0
                    val scrimInk = SlideColors.bestInk(scrim, 4.7)
                    val scrimSub = SlideColors.ensureContrast(SlideColors.blend(scrimInk, scrim, 0.16), scrim, 4.5)
                    emitTitleAndSub(s, d, title, sub, 60.0, 118.0, w, "l", scrimInk, scrimSub, SlideColors.ensureContrast(pal.accent, scrim, 3.0), true)
                    s.box(0.0, H - 10.0, W, 10.0, pal.accent)
                    return
                } else {
                    s.box(650.0, -90.0, 420.0, 420.0, pal.accent, shape = "ellipse", alpha = 48, animate = true)
                    s.box(710.0, 280.0, 280.0, 280.0, pal.secondary, shape = "ellipse", alpha = 42, animate = true)
                    s.box(0.0, H - 10.0, W, 10.0, pal.accent)
                }
            }

            CoverComp.DIAGONAL_RIBBON -> {
                if (image != null) {
                    s.picture(image, 600.0, 0.0, 360.0, H)
                } else {
                    s.box(640.0, 0.0, 320.0, 290.0, accentOnCanvas, shape = "rtTriangle", alpha = 52, animate = true)
                    s.box(740.0, 240.0, 220.0, 300.0, pal.secondary, shape = "rtTriangle", alpha = 42, animate = true)
                    s.box(690.0, 120.0, 140.0, 140.0, accentOnCanvas, shape = "diamond", alpha = 28, animate = true)
                }
                s.box(0.0, H - 12.0, 420.0, 12.0, accentOnCanvas)
            }

            CoverComp.SIDEBAR_MONOGRAM -> {
                s.box(0.0, 0.0, 34.0, H, pal.primary)
                s.box(34.0, 0.0, 7.0, H, pal.accent)
                x = 82.0
                if (image != null) {
                    s.picture(image, 600.0, 0.0, 360.0, H)
                    w = 480.0
                } else {
                    s.box(700.0, 120.0, 280.0, 280.0, pal.surfaceAlt, shape = "ellipse", animate = true)
                    s.box(660.0, 310.0, 120.0, 120.0, pal.accent, shape = "ellipse", alpha = 48, animate = true)
                    w = 540.0
                }
            }

            CoverComp.EDITORIAL_MASTHEAD -> {
                s.box(60.0, 40.0, W - 120.0, 10.0, pal.primary)
                s.box(60.0, 56.0, W - 120.0, 2.0, pal.accent)
                s.box(60.0, H - 50.0, W - 120.0, 2.0, pal.primary)
                if (image != null) {
                    s.picture(image, 590.0, 78.0, 310.0, 384.0)
                } else {
                    s.box(780.0, 86.0, 110.0, 110.0, pal.accent, shape = "ellipse", animate = true)
                }
            }

            CoverComp.SWISS_POSTER_GRID -> {
                s.box(0.0, 0.0, 190.0, 150.0, pal.primary, shape = "rtTriangle", alpha = 20)
                if (image != null) {
                    s.picture(image, 590.0, 0.0, 370.0, H)
                } else {
                    w = 530.0
                    s.box(700.0, 44.0, 210.0, 210.0, pal.primary, shape = "diamond", animate = true)
                    s.box(602.0, 204.0, 172.0, 172.0, pal.accent, shape = "diamond", alpha = 80, animate = true)
                    s.box(762.0, 304.0, 136.0, 136.0, pal.secondary, shape = "ellipse", alpha = 60, animate = true)
                }
                s.box(0.0, H - 12.0, W, 12.0, pal.primary)
            }

            CoverComp.ASYMMETRIC_SPLIT -> {
                s.box(600.0, 0.0, 360.0, H, pal.secondary)
                s.box(594.0, 0.0, 6.0, H, pal.accent)
                if (image != null) {
                    s.picture(image, 600.0, 0.0, 360.0, H)
                } else {
                    s.box(656.0, 110.0, 248.0, 248.0, pal.accent, shape = "roundRect", alpha = 35, animate = true)
                    s.box(710.0, 164.0, 140.0, 140.0, pal.onSecondary, shape = "ellipse", alpha = 22, animate = true)
                }
                w = 496.0
                top = 120.0
            }

            CoverComp.GLASS_HERO_PANEL -> {
                s.box(620.0, -60.0, 340.0, 340.0, pal.accent, shape = "ellipse", alpha = 30, animate = true)
                s.box(-80.0, 300.0, 320.0, 320.0, pal.secondary, shape = "ellipse", alpha = 26, animate = true)
                val panelW = if (image != null) 530.0 else 780.0
                val panelX = if (image != null) 46.0 else 90.0
                val panelFill = if (pal.darkMode) pal.surface else "FFFFFF"
                s.box(panelX, 74.0, panelW, 392.0, panelFill, shape = "roundRect", outline = pal.line, alpha = 92, shadow = true)
                s.box(panelX + 36.0, 96.0, 96.0, 6.0, pal.accent, shape = "roundRect")
                if (image != null) s.picture(image, 602.0, 74.0, 312.0, 392.0)
                val pTitle = SlideColors.ensureContrast(pal.primary, panelFill, 4.7)
                val pSub = SlideColors.bestInk(panelFill, 4.7)
                val pRule = SlideColors.ensureContrast(pal.accent, panelFill, 3.0)
                emitTitleAndSub(s, d, title, sub, panelX + 36.0, 118.0, panelW - 72.0, "l", pTitle, pSub, pRule, true)
                return
            }

            CoverComp.ISOMETRIC_STAGE -> {
                if (image != null) {
                    s.picture(image, 588.0, 54.0, 320.0, 432.0)
                    w = 480.0
                } else {
                    w = 510.0
                    val faceA = pal.accent
                    val faceB = pal.secondary
                    val faceC = SlideColors.blend(pal.accent, "FFFFFF", 0.35)
                    s.box(628.0, 180.0, 170.0, 170.0, faceB, shape = "roundRect", alpha = 85, shadow = true, animate = true)
                    s.box(682.0, 130.0, 170.0, 170.0, faceA, shape = "roundRect", alpha = 90, shadow = true, animate = true)
                    s.box(736.0, 82.0, 150.0, 150.0, faceC, shape = "roundRect", alpha = 92, outline = "FFFFFF", animate = true)
                    s.box(786.0, 330.0, 96.0, 96.0, pal.accent, shape = "ellipse", alpha = 40, animate = true)
                }
                s.box(60.0, H - 14.0, 840.0, 4.0, accentOnCanvas)
            }

            CoverComp.MODULAR_MOSAIC -> {
                if (image != null) {
                    s.picture(image, 580.0, 48.0, 328.0, 444.0)
                    w = 480.0
                } else {
                    w = 490.0
                    s.box(600.0, 68.0, 144.0, 184.0, pal.primary, shape = "roundRect", animate = true)
                    s.box(758.0, 68.0, 144.0, 120.0, pal.accent, shape = "roundRect", animate = true)
                    s.box(600.0, 268.0, 144.0, 198.0, pal.secondary, shape = "roundRect", animate = true)
                    s.box(758.0, 204.0, 144.0, 262.0, pal.surfaceAlt, shape = "roundRect", outline = pal.line, animate = true)
                    s.box(804.0, 304.0, 52.0, 52.0, pal.accent, shape = "ellipse", alpha = 65, animate = true)
                }
            }

            CoverComp.ARCH_MEDALLION -> {
                if (image != null) {
                    s.picture(image, 606.0, 66.0, 296.0, 408.0)
                    w = 490.0
                } else {
                    w = 500.0
                    val archColor = if (dark) pal.secondary else pal.surfaceAlt
                    s.box(620.0, 74.0, 268.0, 392.0, archColor, shape = "roundRect", outline = accentOnCanvas, animate = true)
                    s.box(690.0, 178.0, 128.0, 128.0, accentOnCanvas, shape = "ellipse", alpha = 70, animate = true)
                    s.box(734.0, 222.0, 40.0, 40.0, if (dark) "FFFFFF" else pal.primary, shape = "diamond", animate = true)
                }
                s.box(60.0, 58.0, 84.0, 5.0, accentOnCanvas)
            }
        }

        emitTitleAndSub(s, d, title, sub, x, top, w, align, titleColor, subColor, accentOnCanvas, drawRule)
    }

    private fun emitTitleAndSub(
        s: SlideDesigner.Shapes,
        d: SlideDesign,
        title: String,
        sub: List<String>,
        x: Double,
        topIn: Double,
        w: Double,
        align: String,
        titleColor: String,
        subColor: String,
        ruleColor: String,
        drawRule: Boolean
    ) {
        val serif = d.fontPairing.serifTitles
        val size = SlideTypography.fit(listOf(title), w, 204.0, 48.0, 22.0)
        s.box(
            x, topIn, w, 204.0, null,
            SlideTypography.para(title, size, titleColor, bold = true, align = align, serif = serif, spacing = d.fontPairing.titleTrackingPt),
            "b", animate = true
        )
        val ruleY = topIn + 216.0
        if (drawRule) {
            val rx = if (align == "ctr") x + w / 2 - 50.0 else x + 7.0
            s.box(rx, ruleY, 100.0, 5.0, ruleColor, animate = true)
        }
        if (sub.isNotEmpty()) {
            val subSize = SlideTypography.fit(sub, w, 134.0, 21.0, 12.0, 6.0)
            s.box(
                x, ruleY + 18.0, w, 134.0, null,
                sub.joinToString("") { SlideTypography.para(it, subSize, subColor, align = align, gap = 6.0) },
                animate = true
            )
        }
    }

    /** Renders the content slide header chrome and page counter across all 8 title treatments. */
    fun drawHeaderChrome(
        s: SlideDesigner.Shapes,
        d: SlideDesign,
        title: String,
        slideIndex: Int,
        slideCount: Int,
        width: Double = 860.0,
        left: Double = 50.0
    ): Double {
        val pal = d.palette
        val serif = d.fontPairing.serifTitles
        val size = SlideTypography.fit(listOf(title), width, 62.0, 31.0, 18.0)
        val titleColor = SlideColors.ensureContrast(pal.primary, pal.bgCanvas, 4.7)
        val accentOnBg = SlideColors.ensureContrast(pal.accent, pal.bgCanvas, 3.0)

        when (d.titleTreatment) {
            TitleTreatment.TOP_HAIRLINE -> {
                s.box(0.0, 0.0, W, 7.0, pal.primary)
                s.box(left - 7.0, 26.0, width, 62.0, null, SlideTypography.para(title, size, titleColor, bold = true, serif = serif), "b", animate = true)
                s.box(left, 94.0, 74.0, 4.0, accentOnBg)
            }
            TitleTreatment.LEFT_ACCENT_PILLAR -> {
                s.box(left - 18.0, 36.0, 7.0, 54.0, accentOnBg)
                s.box(left - 4.0, 30.0, width, 62.0, null, SlideTypography.para(title, size, titleColor, bold = true, serif = serif), "ctr", animate = true)
            }
            TitleTreatment.FULL_HEADER_BAND -> {
                s.box(0.0, 0.0, W, 102.0, pal.primary)
                s.box(0.0, 102.0, W, 5.0, pal.accent)
                s.box(left - 7.0, 20.0, width, 62.0, null, SlideTypography.para(title, size, pal.onPrimary, bold = true, serif = serif), "ctr", animate = true)
            }
            TitleTreatment.CENTERED_ORNAMENT -> {
                val centre = left - 7.0 + width / 2
                s.box(left - 7.0, 22.0, width, 62.0, null, SlideTypography.para(title, size, titleColor, bold = true, align = "ctr", serif = serif), "b", animate = true)
                s.box(centre - 54.0, 94.0, 42.0, 2.0, accentOnBg)
                s.box(centre - 5.0, 90.0, 10.0, 10.0, accentOnBg, shape = "diamond")
                s.box(centre + 12.0, 94.0, 42.0, 2.0, accentOnBg)
            }
            TitleTreatment.FLOATING_PILL_BADGE -> {
                s.box(left - 10.0, 24.0, width + 16.0, 74.0, pal.surface, shape = "roundRect", outline = pal.line, alpha = 94, shadow = true)
                val pillInk = SlideColors.ensureContrast(pal.primary, pal.surface, 4.7)
                s.box(left + 4.0, 30.0, width - 20.0, 62.0, null, SlideTypography.para(title, size, pillInk, bold = true, serif = serif), "ctr", animate = true)
            }
            TitleTreatment.OVERSIZE_INDEX_TAG -> {
                val tagText = String.format(Locale.ROOT, "%02d", slideIndex + 1)
                s.box(left - 8.0, 32.0, 56.0, 44.0, pal.accent, shape = "roundRect", text = SlideTypography.para(tagText, 20.0, pal.onAccent, bold = true, align = "ctr"), anchor = "ctr", animate = true)
                s.box(left + 58.0, 24.0, (width - 66.0).coerceAtLeast(180.0), 62.0, null,
                    SlideTypography.para(title, SlideTypography.fit(listOf(title), (width - 66.0).coerceAtLeast(180.0), 62.0, 30.0, 17.0), titleColor, bold = true, serif = serif),
                    "ctr", animate = true)
            }
            TitleTreatment.SPLIT_KICKER -> {
                s.box(left, 20.0, 110.0, 18.0, null, SlideTypography.para(d.family.label.uppercase(Locale.ROOT), 9.0, accentOnBg, bold = true))
                s.box(left - 7.0, 38.0, width, 56.0, null, SlideTypography.para(title, size, titleColor, bold = true, serif = serif), "ctr", animate = true)
                s.box(left, 98.0, width, 1.0, pal.line)
            }
            TitleTreatment.UNDERLINE_BRACKET -> {
                s.box(left - 7.0, 24.0, width, 62.0, null, SlideTypography.para(title, size, titleColor, bold = true, serif = serif), "b", animate = true)
                s.box(left, 93.0, width, 2.0, pal.line)
                s.box(left, 91.0, 120.0, 6.0, accentOnBg)
            }
        }
        s.box(850.0, 508.0, 80.0, 24.0, null, SlideTypography.para("${slideIndex + 1} / $slideCount", 10.0, pal.muted, align = "r"))
        return 124.0
    }
}
