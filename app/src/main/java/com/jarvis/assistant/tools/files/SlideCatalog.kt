package com.jarvis.assistant.tools.files

import java.util.Locale

internal enum class SlideFamily(val label: String, val defaultMotion: String) {
    LUXURY("Luxury", "luxury"),
    GLASS("Glass", "glass"),
    NEON("Neon", "cyber"),
    EDITORIAL("Editorial", "editorial"),
    ISOMETRIC_3D("3D Isometric", "isometric"),
    AURORA("Aurora", "cinematic"),
    SWISS("Swiss", "crisp"),
    RETRO("Retro", "retro"),
    NATURE("Nature", "calm"),
    TECH("Tech", "tech"),
    ACADEMIC("Academic", "calm"),
    INDIAN_HERITAGE("Indian Heritage", "heritage"),
    EXECUTIVE("Executive", "executive"),
    CREATIVE("Creative", "kinetic")
}

internal enum class CoverComp {
    CENTERED_SEAL,
    ASYMMETRIC_SPLIT,
    EDITORIAL_MASTHEAD,
    SWISS_POSTER_GRID,
    GLASS_HERO_PANEL,
    ISOMETRIC_STAGE,
    DIAGONAL_RIBBON,
    FULL_BLEED_SCRIM,
    DOUBLE_FRAME_CREST,
    SIDEBAR_MONOGRAM,
    MODULAR_MOSAIC,
    ARCH_MEDALLION
}

internal enum class TitleTreatment {
    TOP_HAIRLINE,
    LEFT_ACCENT_PILLAR,
    FULL_HEADER_BAND,
    FLOATING_PILL_BADGE,
    CENTERED_ORNAMENT,
    OVERSIZE_INDEX_TAG,
    SPLIT_KICKER,
    UNDERLINE_BRACKET
}

internal enum class CardShape(val ooxmlShape: String, val rounded: Boolean) {
    SHARP_HAIRLINE("rect", false),
    ROUNDED_SOFT("roundRect", true),
    ROUNDED_ELEVATED("roundRect", true),
    CHAMFERED_OCTAGON("snip1Rect", false),
    TOP_BAR_TAB("roundRect", true),
    LEFT_ACCENT_CARD("rect", false),
    GLASS_TRANSLUCENT("roundRect", true),
    ISOMETRIC_BEVEL("roundRect", true)
}

internal enum class BgArt {
    CLEAN_GRADIENT,
    RADIAL_ORBS,
    SWISS_GRID_LINES,
    DIAGONAL_PLANES,
    BOTANICAL_ARCS,
    TECH_CIRCUIT_NODES,
    HERITAGE_CORNER_MOTIF,
    AURORA_RIBBONS,
    ISOMETRIC_PRISMS,
    EDITORIAL_MARGINS
}

internal enum class DecorationStyle(val bulletChar: String) {
    NONE_MINIMAL("•"),
    DIAMOND_CREST("◆"),
    PILL_CHIPS("▸"),
    ARCHITECTURAL_TICKS("▪"),
    GLOW_ORBS("●"),
    BRACKET_CORNERS("▫"),
    STEP_CONNECTORS("→"),
    LOTUS_DIAMONDS("❖")
}

internal enum class FontPairing(
    val id: String,
    val majorLatin: String,
    val minorLatin: String,
    val serifTitles: Boolean,
    val titleTrackingPt: Double = 0.0
) {
    CLASSIC_SERIF("classic_serif", "Georgia", "Calibri", true, 0.2),
    SWISS_GROTESK("swiss_grotesk", "Helvetica Neue", "Arial", false, -0.3),
    EDITORIAL_DISPLAY("editorial_display", "Playfair Display", "Lato", true, 0.4),
    LUXURY_DIDONE("luxury_didone", "Didot", "Segoe UI", true, 1.2),
    TECH_MONO_SANS("tech_mono_sans", "Consolas", "Segoe UI", false, 0.5),
    MODERN_GEOMETRIC("modern_geometric", "Century Gothic", "Calibri", false, 0.3),
    ACADEMIC_PALATINO("academic_palatino", "Palatino Linotype", "Calibri", true, 0.1),
    HERITAGE_BOOK("heritage_book", "Book Antiqua", "Georgia", true, 0.3),
    BOLD_CONDENSED("bold_condensed", "Trebuchet MS", "Arial", false, 0.0),
    HUMANIST_CLEAN("humanist_clean", "Segoe UI", "Verdana", false, 0.0)
}

internal enum class SlideTableStyle {
    ZEBRA_FILLED,
    MINIMAL_HORIZONTAL,
    BOLD_HEADER_BAND,
    ROUNDED_PILL_ROWS,
    GRID_FRAMED,
    DARK_GLASS_TABLE
}

internal enum class SlideChartStyle {
    CRISP_COLUMNS,
    ROUNDED_CAPSULES,
    HORIZONTAL_BARS,
    GRADIENT_PILLARS,
    LOLLIPOP_MARKERS,
    LOFTED_ISOMETRIC
}

internal class SlideDesign(
    val id: String,
    val family: SlideFamily,
    val palette: SlidePalette,
    val coverComp: CoverComp,
    val titleTreatment: TitleTreatment,
    val cardShape: CardShape,
    val bgArt: BgArt,
    val decoration: DecorationStyle,
    val fontPairing: FontPairing,
    val tableStyle: SlideTableStyle,
    val chartStyle: SlideChartStyle,
    val motionTheme: String = family.defaultMotion,
    val isLegacy: Boolean = false,
    val darkCover: Boolean = palette.darkMode || coverComp in setOf(
        CoverComp.CENTERED_SEAL,
        CoverComp.ISOMETRIC_STAGE,
        CoverComp.DIAGONAL_RIBBON,
        CoverComp.FULL_BLEED_SCRIM,
        CoverComp.ARCH_MEDALLION
    )
) {
    val structuralSignature: String
        get() = "$coverComp|$titleTreatment|$cardShape|$bgArt|$decoration|${fontPairing.id}|$tableStyle|$chartStyle"
}

internal object SlideCatalog {

    private fun fromLegacyPdf(s: PdfStyle): SlideDesign {
        val pal = SlidePalette(
            id = "legacy_${s.name}",
            bgCanvas = "FFFFFF",
            bgCanvas2 = s.tint,
            surface = s.paper,
            surfaceAlt = s.tint,
            primary = s.primary,
            secondary = s.secondary,
            accent = s.accent,
            line = s.line,
            darkMode = false,
            chartBase = listOf(s.primary, s.accent, s.secondary, "12A594", "F2A93B", "8E4EC6")
        )
        val fam = when (s.name) {
            "heritage" -> SlideFamily.INDIAN_HERITAGE
            "academic" -> SlideFamily.ACADEMIC
            "elegant", "royal", "noir" -> SlideFamily.LUXURY
            "executive", "corporate" -> SlideFamily.EXECUTIVE
            "modern", "blueprint" -> SlideFamily.TECH
            "magazine", "minimal" -> SlideFamily.EDITORIAL
            "aurora" -> SlideFamily.AURORA
            "nature", "voyage" -> SlideFamily.NATURE
            else -> SlideFamily.CREATIVE
        }
        val cover = when (s.cover) {
            CoverLayout.FRAME -> CoverComp.DOUBLE_FRAME_CREST
            CoverLayout.DARK -> CoverComp.CENTERED_SEAL
            CoverLayout.PHOTO -> CoverComp.FULL_BLEED_SCRIM
            CoverLayout.BAND, CoverLayout.SPLIT -> CoverComp.DIAGONAL_RIBBON
            CoverLayout.SIDEBAR -> CoverComp.SIDEBAR_MONOGRAM
            CoverLayout.EDITORIAL -> CoverComp.EDITORIAL_MASTHEAD
            CoverLayout.GEOMETRIC -> CoverComp.SWISS_POSTER_GRID
        }
        val title = when (s.headings) {
            HeadingStyle.RULE -> TitleTreatment.TOP_HAIRLINE
            HeadingStyle.BAR -> TitleTreatment.LEFT_ACCENT_PILLAR
            HeadingStyle.BLOCK -> TitleTreatment.FULL_HEADER_BAND
            HeadingStyle.CENTRED -> TitleTreatment.CENTERED_ORNAMENT
        }
        val pairing = if (s.serifHeadings) FontPairing.CLASSIC_SERIF else FontPairing.HUMANIST_CLEAN
        val bg = when (s.cover) {
            CoverLayout.GEOMETRIC -> BgArt.SWISS_GRID_LINES
            CoverLayout.FRAME -> BgArt.HERITAGE_CORNER_MOTIF
            CoverLayout.EDITORIAL -> BgArt.EDITORIAL_MARGINS
            else -> BgArt.RADIAL_ORBS
        }
        val card = if (s.cover == CoverLayout.DARK) CardShape.LEFT_ACCENT_CARD else CardShape.ROUNDED_SOFT
        val dec = if (s.serifHeadings) DecorationStyle.DIAMOND_CREST else DecorationStyle.PILL_CHIPS
        val tbl = if (s.headings == HeadingStyle.BLOCK) SlideTableStyle.BOLD_HEADER_BAND else SlideTableStyle.ZEBRA_FILLED
        val cht = if (s.cover == CoverLayout.GEOMETRIC) SlideChartStyle.GRADIENT_PILLARS else SlideChartStyle.CRISP_COLUMNS
        return SlideDesign(
            id = s.name,
            family = fam,
            palette = pal,
            coverComp = cover,
            titleTreatment = title,
            cardShape = card,
            bgArt = bg,
            decoration = dec,
            fontPairing = pairing,
            tableStyle = tbl,
            chartStyle = cht,
            motionTheme = fam.defaultMotion,
            isLegacy = true,
            darkCover = s.cover != CoverLayout.EDITORIAL && s.cover != CoverLayout.FRAME && s.cover != CoverLayout.SIDEBAR && s.cover != CoverLayout.GEOMETRIC
        )
    }

    private data class FamilyRecipe(
        val family: SlideFamily,
        val prefix: String,
        val names: List<String>,
        val paletteIds: List<String>,
        val covers: List<CoverComp>,
        val titles: List<TitleTreatment>,
        val cards: List<CardShape>,
        val bgArts: List<BgArt>,
        val decorations: List<DecorationStyle>,
        val fonts: List<FontPairing>,
        val tables: List<SlideTableStyle>,
        val charts: List<SlideChartStyle>
    )

    private val recipes = listOf(
        FamilyRecipe(
            SlideFamily.LUXURY, "luxury",
            listOf("obsidian", "champagne", "sovereign", "velvet", "pearl", "artdeco", "atelier", "imperial", "onyx"),
            listOf("obsidian_gold", "champagne_ivory", "sovereign_sapphire", "velvet_burgundy", "pearl_taupe", "imperial_navy", "obsidian_gold", "emerald_noir", "onyx_rose"),
            listOf(CoverComp.CENTERED_SEAL, CoverComp.DOUBLE_FRAME_CREST, CoverComp.ARCH_MEDALLION, CoverComp.EDITORIAL_MASTHEAD, CoverComp.ASYMMETRIC_SPLIT, CoverComp.GLASS_HERO_PANEL, CoverComp.SIDEBAR_MONOGRAM, CoverComp.FULL_BLEED_SCRIM, CoverComp.DIAGONAL_RIBBON),
            listOf(TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.TOP_HAIRLINE, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.SPLIT_KICKER, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.CENTERED_ORNAMENT),
            listOf(CardShape.CHAMFERED_OCTAGON, CardShape.SHARP_HAIRLINE, CardShape.ROUNDED_ELEVATED, CardShape.LEFT_ACCENT_CARD, CardShape.GLASS_TRANSLUCENT, CardShape.TOP_BAR_TAB, CardShape.ROUNDED_SOFT, CardShape.CHAMFERED_OCTAGON, CardShape.SHARP_HAIRLINE),
            listOf(BgArt.RADIAL_ORBS, BgArt.HERITAGE_CORNER_MOTIF, BgArt.CLEAN_GRADIENT, BgArt.EDITORIAL_MARGINS, BgArt.DIAGONAL_PLANES, BgArt.RADIAL_ORBS, BgArt.AURORA_RIBBONS, BgArt.CLEAN_GRADIENT, BgArt.HERITAGE_CORNER_MOTIF),
            listOf(DecorationStyle.DIAMOND_CREST, DecorationStyle.LOTUS_DIAMONDS, DecorationStyle.BRACKET_CORNERS, DecorationStyle.DIAMOND_CREST, DecorationStyle.NONE_MINIMAL, DecorationStyle.GLOW_ORBS, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.DIAMOND_CREST, DecorationStyle.LOTUS_DIAMONDS),
            listOf(FontPairing.LUXURY_DIDONE, FontPairing.CLASSIC_SERIF, FontPairing.EDITORIAL_DISPLAY, FontPairing.LUXURY_DIDONE, FontPairing.HERITAGE_BOOK, FontPairing.ACADEMIC_PALATINO, FontPairing.LUXURY_DIDONE, FontPairing.CLASSIC_SERIF, FontPairing.EDITORIAL_DISPLAY),
            listOf(SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.GRID_FRAMED, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.BOLD_HEADER_BAND),
            listOf(SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.ROUNDED_CAPSULES)
        ),
        FamilyRecipe(
            SlideFamily.GLASS, "glass",
            listOf("glacier", "prism", "smoked", "crystal", "dawn", "cobalt", "sage", "rose", "violet", "slate"),
            listOf("glacier_glass", "prism_frost", "smoked_glass", "crystal_slate", "dawn_glass", "cobalt_mist", "sage_glass", "dawn_glass", "violet_frost", "crystal_slate"),
            listOf(CoverComp.GLASS_HERO_PANEL, CoverComp.MODULAR_MOSAIC, CoverComp.ASYMMETRIC_SPLIT, CoverComp.ARCH_MEDALLION, CoverComp.CENTERED_SEAL, CoverComp.SWISS_POSTER_GRID, CoverComp.FULL_BLEED_SCRIM, CoverComp.DIAGONAL_RIBBON, CoverComp.SIDEBAR_MONOGRAM, CoverComp.ISOMETRIC_STAGE),
            listOf(TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.SPLIT_KICKER, TitleTreatment.TOP_HAIRLINE, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.LEFT_ACCENT_PILLAR),
            listOf(CardShape.GLASS_TRANSLUCENT, CardShape.ROUNDED_SOFT, CardShape.ROUNDED_ELEVATED, CardShape.TOP_BAR_TAB, CardShape.GLASS_TRANSLUCENT, CardShape.CHAMFERED_OCTAGON, CardShape.ROUNDED_SOFT, CardShape.ISOMETRIC_BEVEL, CardShape.GLASS_TRANSLUCENT, CardShape.LEFT_ACCENT_CARD),
            listOf(BgArt.RADIAL_ORBS, BgArt.AURORA_RIBBONS, BgArt.CLEAN_GRADIENT, BgArt.RADIAL_ORBS, BgArt.BOTANICAL_ARCS, BgArt.AURORA_RIBBONS, BgArt.SWISS_GRID_LINES, BgArt.RADIAL_ORBS, BgArt.ISOMETRIC_PRISMS, BgArt.CLEAN_GRADIENT),
            listOf(DecorationStyle.GLOW_ORBS, DecorationStyle.PILL_CHIPS, DecorationStyle.BRACKET_CORNERS, DecorationStyle.GLOW_ORBS, DecorationStyle.STEP_CONNECTORS, DecorationStyle.DIAMOND_CREST, DecorationStyle.PILL_CHIPS, DecorationStyle.NONE_MINIMAL, DecorationStyle.GLOW_ORBS, DecorationStyle.ARCHITECTURAL_TICKS),
            listOf(FontPairing.HUMANIST_CLEAN, FontPairing.MODERN_GEOMETRIC, FontPairing.SWISS_GROTESK, FontPairing.HUMANIST_CLEAN, FontPairing.EDITORIAL_DISPLAY, FontPairing.MODERN_GEOMETRIC, FontPairing.HUMANIST_CLEAN, FontPairing.SWISS_GROTESK, FontPairing.TECH_MONO_SANS, FontPairing.MODERN_GEOMETRIC),
            listOf(SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.GRID_FRAMED, SlideTableStyle.MINIMAL_HORIZONTAL),
            listOf(SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.LOFTED_ISOMETRIC, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.HORIZONTAL_BARS)
        ),
        FamilyRecipe(
            SlideFamily.NEON, "neon",
            listOf("cyber", "laser", "synthwave", "matrix", "plasma", "tokyo", "ultraviolet", "volt", "pulse"),
            listOf("cyber_cyan", "laser_violet", "synthwave_sunset", "matrix_emerald", "plasma_amber", "tokyo_night", "ultraviolet_arc", "volt_graphite", "cyber_cyan"),
            listOf(CoverComp.DIAGONAL_RIBBON, CoverComp.ISOMETRIC_STAGE, CoverComp.SWISS_POSTER_GRID, CoverComp.MODULAR_MOSAIC, CoverComp.GLASS_HERO_PANEL, CoverComp.ASYMMETRIC_SPLIT, CoverComp.CENTERED_SEAL, CoverComp.SIDEBAR_MONOGRAM, CoverComp.FULL_BLEED_SCRIM),
            listOf(TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.SPLIT_KICKER, TitleTreatment.TOP_HAIRLINE, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.OVERSIZE_INDEX_TAG),
            listOf(CardShape.CHAMFERED_OCTAGON, CardShape.GLASS_TRANSLUCENT, CardShape.LEFT_ACCENT_CARD, CardShape.TOP_BAR_TAB, CardShape.ISOMETRIC_BEVEL, CardShape.SHARP_HAIRLINE, CardShape.CHAMFERED_OCTAGON, CardShape.ROUNDED_ELEVATED, CardShape.GLASS_TRANSLUCENT),
            listOf(BgArt.TECH_CIRCUIT_NODES, BgArt.DIAGONAL_PLANES, BgArt.AURORA_RIBBONS, BgArt.SWISS_GRID_LINES, BgArt.RADIAL_ORBS, BgArt.ISOMETRIC_PRISMS, BgArt.TECH_CIRCUIT_NODES, BgArt.DIAGONAL_PLANES, BgArt.AURORA_RIBBONS),
            listOf(DecorationStyle.GLOW_ORBS, DecorationStyle.BRACKET_CORNERS, DecorationStyle.PILL_CHIPS, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.STEP_CONNECTORS, DecorationStyle.GLOW_ORBS, DecorationStyle.DIAMOND_CREST, DecorationStyle.BRACKET_CORNERS, DecorationStyle.PILL_CHIPS),
            listOf(FontPairing.TECH_MONO_SANS, FontPairing.BOLD_CONDENSED, FontPairing.MODERN_GEOMETRIC, FontPairing.TECH_MONO_SANS, FontPairing.SWISS_GROTESK, FontPairing.BOLD_CONDENSED, FontPairing.TECH_MONO_SANS, FontPairing.MODERN_GEOMETRIC, FontPairing.SWISS_GROTESK),
            listOf(SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.GRID_FRAMED, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.GRID_FRAMED, SlideTableStyle.BOLD_HEADER_BAND),
            listOf(SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.LOFTED_ISOMETRIC, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.LOLLIPOP_MARKERS)
        ),
        FamilyRecipe(
            SlideFamily.EDITORIAL, "editorial",
            listOf("broadsheet", "serif", "folio", "vogue", "review", "essay", "monograph", "chronicle", "gazette"),
            listOf("broadsheet_ink", "salon_taupe", "monograph_navy", "vogue_crimson", "pearl_taupe", "essay_charcoal", "chronicle_olive", "broadsheet_ink", "salon_taupe"),
            listOf(CoverComp.EDITORIAL_MASTHEAD, CoverComp.ASYMMETRIC_SPLIT, CoverComp.DOUBLE_FRAME_CREST, CoverComp.ARCH_MEDALLION, CoverComp.SIDEBAR_MONOGRAM, CoverComp.CENTERED_SEAL, CoverComp.FULL_BLEED_SCRIM, CoverComp.SWISS_POSTER_GRID, CoverComp.MODULAR_MOSAIC),
            listOf(TitleTreatment.TOP_HAIRLINE, TitleTreatment.SPLIT_KICKER, TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.TOP_HAIRLINE, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.SPLIT_KICKER),
            listOf(CardShape.SHARP_HAIRLINE, CardShape.LEFT_ACCENT_CARD, CardShape.TOP_BAR_TAB, CardShape.ROUNDED_SOFT, CardShape.SHARP_HAIRLINE, CardShape.GLASS_TRANSLUCENT, CardShape.LEFT_ACCENT_CARD, CardShape.CHAMFERED_OCTAGON, CardShape.SHARP_HAIRLINE),
            listOf(BgArt.EDITORIAL_MARGINS, BgArt.CLEAN_GRADIENT, BgArt.SWISS_GRID_LINES, BgArt.HERITAGE_CORNER_MOTIF, BgArt.EDITORIAL_MARGINS, BgArt.RADIAL_ORBS, BgArt.BOTANICAL_ARCS, BgArt.EDITORIAL_MARGINS, BgArt.CLEAN_GRADIENT),
            listOf(DecorationStyle.NONE_MINIMAL, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.DIAMOND_CREST, DecorationStyle.BRACKET_CORNERS, DecorationStyle.NONE_MINIMAL, DecorationStyle.STEP_CONNECTORS, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.LOTUS_DIAMONDS, DecorationStyle.NONE_MINIMAL),
            listOf(FontPairing.EDITORIAL_DISPLAY, FontPairing.CLASSIC_SERIF, FontPairing.ACADEMIC_PALATINO, FontPairing.LUXURY_DIDONE, FontPairing.EDITORIAL_DISPLAY, FontPairing.CLASSIC_SERIF, FontPairing.HERITAGE_BOOK, FontPairing.EDITORIAL_DISPLAY, FontPairing.ACADEMIC_PALATINO),
            listOf(SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.GRID_FRAMED, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.GRID_FRAMED),
            listOf(SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.HORIZONTAL_BARS)
        ),
        FamilyRecipe(
            SlideFamily.ISOMETRIC_3D, "iso",
            listOf("monolith", "prism", "studio", "blueprint", "voxel", "podium", "terrace", "citadel", "nexus"),
            listOf("iso_monolith", "iso_podium", "iso_studio", "iso_blueprint", "iso_voxel", "iso_terrace", "iso_citadel", "iso_nexus", "iso_studio"),
            listOf(CoverComp.ISOMETRIC_STAGE, CoverComp.MODULAR_MOSAIC, CoverComp.DIAGONAL_RIBBON, CoverComp.SWISS_POSTER_GRID, CoverComp.GLASS_HERO_PANEL, CoverComp.ASYMMETRIC_SPLIT, CoverComp.SIDEBAR_MONOGRAM, CoverComp.CENTERED_SEAL, CoverComp.ARCH_MEDALLION),
            listOf(TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.SPLIT_KICKER, TitleTreatment.TOP_HAIRLINE, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.OVERSIZE_INDEX_TAG),
            listOf(CardShape.ISOMETRIC_BEVEL, CardShape.CHAMFERED_OCTAGON, CardShape.ROUNDED_ELEVATED, CardShape.TOP_BAR_TAB, CardShape.ISOMETRIC_BEVEL, CardShape.GLASS_TRANSLUCENT, CardShape.LEFT_ACCENT_CARD, CardShape.ISOMETRIC_BEVEL, CardShape.ROUNDED_SOFT),
            listOf(BgArt.ISOMETRIC_PRISMS, BgArt.SWISS_GRID_LINES, BgArt.DIAGONAL_PLANES, BgArt.TECH_CIRCUIT_NODES, BgArt.ISOMETRIC_PRISMS, BgArt.RADIAL_ORBS, BgArt.CLEAN_GRADIENT, BgArt.ISOMETRIC_PRISMS, BgArt.DIAGONAL_PLANES),
            listOf(DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.STEP_CONNECTORS, DecorationStyle.BRACKET_CORNERS, DecorationStyle.GLOW_ORBS, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.PILL_CHIPS, DecorationStyle.DIAMOND_CREST, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.STEP_CONNECTORS),
            listOf(FontPairing.MODERN_GEOMETRIC, FontPairing.TECH_MONO_SANS, FontPairing.SWISS_GROTESK, FontPairing.BOLD_CONDENSED, FontPairing.HUMANIST_CLEAN, FontPairing.MODERN_GEOMETRIC, FontPairing.SWISS_GROTESK, FontPairing.TECH_MONO_SANS, FontPairing.BOLD_CONDENSED),
            listOf(SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.GRID_FRAMED, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.GRID_FRAMED, SlideTableStyle.MINIMAL_HORIZONTAL),
            listOf(SlideChartStyle.LOFTED_ISOMETRIC, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.LOFTED_ISOMETRIC, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.LOFTED_ISOMETRIC, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.GRADIENT_PILLARS)
        ),
        FamilyRecipe(
            SlideFamily.AURORA, "aurora",
            listOf("borealis", "solstice", "twilight", "nebula", "polar", "mirage", "zenith", "veridian", "cosmos"),
            listOf("borealis_dusk", "solstice_glow", "nebula_indigo", "ultraviolet_arc", "polar_dawn", "mirage_teal", "zenith_violet", "sage_glass", "borealis_dusk"),
            listOf(CoverComp.FULL_BLEED_SCRIM, CoverComp.GLASS_HERO_PANEL, CoverComp.ARCH_MEDALLION, CoverComp.ASYMMETRIC_SPLIT, CoverComp.CENTERED_SEAL, CoverComp.DIAGONAL_RIBBON, CoverComp.MODULAR_MOSAIC, CoverComp.SIDEBAR_MONOGRAM, CoverComp.ISOMETRIC_STAGE),
            listOf(TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.TOP_HAIRLINE, TitleTreatment.SPLIT_KICKER, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.FLOATING_PILL_BADGE),
            listOf(CardShape.GLASS_TRANSLUCENT, CardShape.ROUNDED_ELEVATED, CardShape.ROUNDED_SOFT, CardShape.TOP_BAR_TAB, CardShape.GLASS_TRANSLUCENT, CardShape.CHAMFERED_OCTAGON, CardShape.ROUNDED_SOFT, CardShape.LEFT_ACCENT_CARD, CardShape.GLASS_TRANSLUCENT),
            listOf(BgArt.AURORA_RIBBONS, BgArt.RADIAL_ORBS, BgArt.CLEAN_GRADIENT, BgArt.AURORA_RIBBONS, BgArt.BOTANICAL_ARCS, BgArt.RADIAL_ORBS, BgArt.AURORA_RIBBONS, BgArt.ISOMETRIC_PRISMS, BgArt.AURORA_RIBBONS),
            listOf(DecorationStyle.GLOW_ORBS, DecorationStyle.PILL_CHIPS, DecorationStyle.DIAMOND_CREST, DecorationStyle.GLOW_ORBS, DecorationStyle.STEP_CONNECTORS, DecorationStyle.NONE_MINIMAL, DecorationStyle.GLOW_ORBS, DecorationStyle.LOTUS_DIAMONDS, DecorationStyle.PILL_CHIPS),
            listOf(FontPairing.MODERN_GEOMETRIC, FontPairing.HUMANIST_CLEAN, FontPairing.EDITORIAL_DISPLAY, FontPairing.BOLD_CONDENSED, FontPairing.SWISS_GROTESK, FontPairing.MODERN_GEOMETRIC, FontPairing.HUMANIST_CLEAN, FontPairing.CLASSIC_SERIF, FontPairing.MODERN_GEOMETRIC),
            listOf(SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.DARK_GLASS_TABLE),
            listOf(SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.LOFTED_ISOMETRIC, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.ROUNDED_CAPSULES)
        ),
        FamilyRecipe(
            SlideFamily.SWISS, "swiss",
            listOf("grid", "helvetica", "zurich", "bauhaus", "modulor", "poster", "typographic", "construct", "vermilion"),
            listOf("zurich_white", "modulor_slate", "swiss_vermilion", "bauhaus_primary", "broadsheet_ink", "crystal_slate", "monograph_navy", "essay_charcoal", "swiss_vermilion"),
            listOf(CoverComp.SWISS_POSTER_GRID, CoverComp.SIDEBAR_MONOGRAM, CoverComp.MODULAR_MOSAIC, CoverComp.DIAGONAL_RIBBON, CoverComp.EDITORIAL_MASTHEAD, CoverComp.ASYMMETRIC_SPLIT, CoverComp.DOUBLE_FRAME_CREST, CoverComp.SWISS_POSTER_GRID, CoverComp.FULL_BLEED_SCRIM),
            listOf(TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.TOP_HAIRLINE, TitleTreatment.SPLIT_KICKER, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.TOP_HAIRLINE),
            listOf(CardShape.SHARP_HAIRLINE, CardShape.LEFT_ACCENT_CARD, CardShape.TOP_BAR_TAB, CardShape.SHARP_HAIRLINE, CardShape.CHAMFERED_OCTAGON, CardShape.SHARP_HAIRLINE, CardShape.LEFT_ACCENT_CARD, CardShape.GLASS_TRANSLUCENT, CardShape.SHARP_HAIRLINE),
            listOf(BgArt.SWISS_GRID_LINES, BgArt.CLEAN_GRADIENT, BgArt.DIAGONAL_PLANES, BgArt.EDITORIAL_MARGINS, BgArt.SWISS_GRID_LINES, BgArt.CLEAN_GRADIENT, BgArt.SWISS_GRID_LINES, BgArt.DIAGONAL_PLANES, BgArt.EDITORIAL_MARGINS),
            listOf(DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.NONE_MINIMAL, DecorationStyle.BRACKET_CORNERS, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.STEP_CONNECTORS, DecorationStyle.NONE_MINIMAL, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.PILL_CHIPS, DecorationStyle.BRACKET_CORNERS),
            listOf(FontPairing.SWISS_GROTESK, FontPairing.BOLD_CONDENSED, FontPairing.SWISS_GROTESK, FontPairing.MODERN_GEOMETRIC, FontPairing.SWISS_GROTESK, FontPairing.HUMANIST_CLEAN, FontPairing.BOLD_CONDENSED, FontPairing.SWISS_GROTESK, FontPairing.TECH_MONO_SANS),
            listOf(SlideTableStyle.GRID_FRAMED, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.GRID_FRAMED, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.GRID_FRAMED),
            listOf(SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.LOFTED_ISOMETRIC, SlideChartStyle.HORIZONTAL_BARS)
        ),
        FamilyRecipe(
            SlideFamily.RETRO, "retro",
            listOf("vinyl", "polaroid", "midcentury", "terrazzo", "cassette", "bauhaus70", "paprika", "diner", "sepia"),
            listOf("vinyl_espresso", "polaroid_cream", "midcentury_ochre", "terrazzo_peach", "cassette_cobalt", "bauhaus_primary", "canyon_ochre", "salon_taupe", "sepia_archive"),
            listOf(CoverComp.ARCH_MEDALLION, CoverComp.DOUBLE_FRAME_CREST, CoverComp.DIAGONAL_RIBBON, CoverComp.MODULAR_MOSAIC, CoverComp.SIDEBAR_MONOGRAM, CoverComp.ASYMMETRIC_SPLIT, CoverComp.CENTERED_SEAL, CoverComp.EDITORIAL_MASTHEAD, CoverComp.ARCH_MEDALLION),
            listOf(TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.SPLIT_KICKER, TitleTreatment.TOP_HAIRLINE, TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.CENTERED_ORNAMENT),
            listOf(CardShape.ROUNDED_ELEVATED, CardShape.TOP_BAR_TAB, CardShape.ROUNDED_SOFT, CardShape.CHAMFERED_OCTAGON, CardShape.LEFT_ACCENT_CARD, CardShape.ROUNDED_ELEVATED, CardShape.SHARP_HAIRLINE, CardShape.ROUNDED_SOFT, CardShape.TOP_BAR_TAB),
            listOf(BgArt.RADIAL_ORBS, BgArt.DIAGONAL_PLANES, BgArt.BOTANICAL_ARCS, BgArt.SWISS_GRID_LINES, BgArt.CLEAN_GRADIENT, BgArt.HERITAGE_CORNER_MOTIF, BgArt.RADIAL_ORBS, BgArt.EDITORIAL_MARGINS, BgArt.HERITAGE_CORNER_MOTIF),
            listOf(DecorationStyle.GLOW_ORBS, DecorationStyle.LOTUS_DIAMONDS, DecorationStyle.PILL_CHIPS, DecorationStyle.DIAMOND_CREST, DecorationStyle.STEP_CONNECTORS, DecorationStyle.BRACKET_CORNERS, DecorationStyle.GLOW_ORBS, DecorationStyle.DIAMOND_CREST, DecorationStyle.NONE_MINIMAL),
            listOf(FontPairing.BOLD_CONDENSED, FontPairing.HERITAGE_BOOK, FontPairing.CLASSIC_SERIF, FontPairing.MODERN_GEOMETRIC, FontPairing.BOLD_CONDENSED, FontPairing.SWISS_GROTESK, FontPairing.EDITORIAL_DISPLAY, FontPairing.CLASSIC_SERIF, FontPairing.ACADEMIC_PALATINO),
            listOf(SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.GRID_FRAMED, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.ZEBRA_FILLED),
            listOf(SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.CRISP_COLUMNS)
        ),
        FamilyRecipe(
            SlideFamily.NATURE, "nature",
            listOf("botanical", "alpine", "canyon", "oceania", "meadow", "rainforest", "nordic", "dune", "solaris"),
            listOf("forest_canopy", "alpine_pine", "canyon_ochre", "oceania_reef", "meadow_sage", "emerald_noir", "sage_glass", "solaris_gold", "champagne_ivory"),
            listOf(CoverComp.FULL_BLEED_SCRIM, CoverComp.ARCH_MEDALLION, CoverComp.ASYMMETRIC_SPLIT, CoverComp.GLASS_HERO_PANEL, CoverComp.DOUBLE_FRAME_CREST, CoverComp.SIDEBAR_MONOGRAM, CoverComp.CENTERED_SEAL, CoverComp.EDITORIAL_MASTHEAD, CoverComp.MODULAR_MOSAIC),
            listOf(TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.TOP_HAIRLINE, TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.SPLIT_KICKER, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.TOP_HAIRLINE),
            listOf(CardShape.ROUNDED_SOFT, CardShape.GLASS_TRANSLUCENT, CardShape.LEFT_ACCENT_CARD, CardShape.ROUNDED_ELEVATED, CardShape.TOP_BAR_TAB, CardShape.ROUNDED_SOFT, CardShape.GLASS_TRANSLUCENT, CardShape.CHAMFERED_OCTAGON, CardShape.ROUNDED_SOFT),
            listOf(BgArt.BOTANICAL_ARCS, BgArt.RADIAL_ORBS, BgArt.CLEAN_GRADIENT, BgArt.BOTANICAL_ARCS, BgArt.AURORA_RIBBONS, BgArt.BOTANICAL_ARCS, BgArt.CLEAN_GRADIENT, BgArt.RADIAL_ORBS, BgArt.BOTANICAL_ARCS),
            listOf(DecorationStyle.LOTUS_DIAMONDS, DecorationStyle.GLOW_ORBS, DecorationStyle.PILL_CHIPS, DecorationStyle.DIAMOND_CREST, DecorationStyle.NONE_MINIMAL, DecorationStyle.GLOW_ORBS, DecorationStyle.STEP_CONNECTORS, DecorationStyle.LOTUS_DIAMONDS, DecorationStyle.PILL_CHIPS),
            listOf(FontPairing.CLASSIC_SERIF, FontPairing.HUMANIST_CLEAN, FontPairing.HERITAGE_BOOK, FontPairing.MODERN_GEOMETRIC, FontPairing.EDITORIAL_DISPLAY, FontPairing.CLASSIC_SERIF, FontPairing.HUMANIST_CLEAN, FontPairing.ACADEMIC_PALATINO, FontPairing.CLASSIC_SERIF),
            listOf(SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.BOLD_HEADER_BAND),
            listOf(SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.LOLLIPOP_MARKERS)
        ),
        FamilyRecipe(
            SlideFamily.TECH, "tech",
            listOf("terminal", "silicon", "quantum", "neural", "circuit", "vector", "cloud", "robotics", "telemetry"),
            listOf("tech_silicon", "cobalt_mist", "smoked_glass", "cyber_cyan", "iso_blueprint", "tech_clean_cloud", "crystal_slate", "iso_monolith", "volt_graphite"),
            listOf(CoverComp.ISOMETRIC_STAGE, CoverComp.SIDEBAR_MONOGRAM, CoverComp.DIAGONAL_RIBBON, CoverComp.SWISS_POSTER_GRID, CoverComp.GLASS_HERO_PANEL, CoverComp.MODULAR_MOSAIC, CoverComp.ASYMMETRIC_SPLIT, CoverComp.CENTERED_SEAL, CoverComp.DIAGONAL_RIBBON),
            listOf(TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.SPLIT_KICKER, TitleTreatment.TOP_HAIRLINE, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.OVERSIZE_INDEX_TAG),
            listOf(CardShape.CHAMFERED_OCTAGON, CardShape.LEFT_ACCENT_CARD, CardShape.GLASS_TRANSLUCENT, CardShape.ISOMETRIC_BEVEL, CardShape.TOP_BAR_TAB, CardShape.ROUNDED_SOFT, CardShape.SHARP_HAIRLINE, CardShape.CHAMFERED_OCTAGON, CardShape.GLASS_TRANSLUCENT),
            listOf(BgArt.TECH_CIRCUIT_NODES, BgArt.SWISS_GRID_LINES, BgArt.ISOMETRIC_PRISMS, BgArt.DIAGONAL_PLANES, BgArt.TECH_CIRCUIT_NODES, BgArt.CLEAN_GRADIENT, BgArt.SWISS_GRID_LINES, BgArt.TECH_CIRCUIT_NODES, BgArt.DIAGONAL_PLANES),
            listOf(DecorationStyle.BRACKET_CORNERS, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.GLOW_ORBS, DecorationStyle.STEP_CONNECTORS, DecorationStyle.PILL_CHIPS, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.NONE_MINIMAL, DecorationStyle.BRACKET_CORNERS, DecorationStyle.STEP_CONNECTORS),
            listOf(FontPairing.TECH_MONO_SANS, FontPairing.HUMANIST_CLEAN, FontPairing.MODERN_GEOMETRIC, FontPairing.SWISS_GROTESK, FontPairing.TECH_MONO_SANS, FontPairing.HUMANIST_CLEAN, FontPairing.SWISS_GROTESK, FontPairing.BOLD_CONDENSED, FontPairing.TECH_MONO_SANS),
            listOf(SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.GRID_FRAMED, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.GRID_FRAMED),
            listOf(SlideChartStyle.LOFTED_ISOMETRIC, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.LOFTED_ISOMETRIC)
        ),
        FamilyRecipe(
            SlideFamily.ACADEMIC, "academic",
            listOf("oxbridge", "ivy", "symposium", "fellow", "thesis", "archive", "seminar", "treatise", "laurel"),
            listOf("academic_oxbridge", "imperial_navy", "academic_fellow", "monograph_navy", "sepia_archive", "broadsheet_ink", "pearl_taupe", "champagne_ivory", "chronicle_olive"),
            listOf(CoverComp.DOUBLE_FRAME_CREST, CoverComp.CENTERED_SEAL, CoverComp.EDITORIAL_MASTHEAD, CoverComp.SIDEBAR_MONOGRAM, CoverComp.ASYMMETRIC_SPLIT, CoverComp.ARCH_MEDALLION, CoverComp.DOUBLE_FRAME_CREST, CoverComp.SWISS_POSTER_GRID, CoverComp.FULL_BLEED_SCRIM),
            listOf(TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.TOP_HAIRLINE, TitleTreatment.SPLIT_KICKER, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.TOP_HAIRLINE, TitleTreatment.OVERSIZE_INDEX_TAG),
            listOf(CardShape.SHARP_HAIRLINE, CardShape.LEFT_ACCENT_CARD, CardShape.ROUNDED_SOFT, CardShape.TOP_BAR_TAB, CardShape.SHARP_HAIRLINE, CardShape.ROUNDED_ELEVATED, CardShape.LEFT_ACCENT_CARD, CardShape.CHAMFERED_OCTAGON, CardShape.SHARP_HAIRLINE),
            listOf(BgArt.HERITAGE_CORNER_MOTIF, BgArt.EDITORIAL_MARGINS, BgArt.CLEAN_GRADIENT, BgArt.SWISS_GRID_LINES, BgArt.EDITORIAL_MARGINS, BgArt.HERITAGE_CORNER_MOTIF, BgArt.CLEAN_GRADIENT, BgArt.RADIAL_ORBS, BgArt.HERITAGE_CORNER_MOTIF),
            listOf(DecorationStyle.DIAMOND_CREST, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.NONE_MINIMAL, DecorationStyle.LOTUS_DIAMONDS, DecorationStyle.BRACKET_CORNERS, DecorationStyle.DIAMOND_CREST, DecorationStyle.STEP_CONNECTORS, DecorationStyle.NONE_MINIMAL, DecorationStyle.DIAMOND_CREST),
            listOf(FontPairing.ACADEMIC_PALATINO, FontPairing.CLASSIC_SERIF, FontPairing.HERITAGE_BOOK, FontPairing.EDITORIAL_DISPLAY, FontPairing.ACADEMIC_PALATINO, FontPairing.CLASSIC_SERIF, FontPairing.LUXURY_DIDONE, FontPairing.ACADEMIC_PALATINO, FontPairing.HERITAGE_BOOK),
            listOf(SlideTableStyle.GRID_FRAMED, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.GRID_FRAMED, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.BOLD_HEADER_BAND),
            listOf(SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.LOLLIPOP_MARKERS)
        ),
        FamilyRecipe(
            SlideFamily.INDIAN_HERITAGE, "heritage",
            listOf("jaipur", "shantiniketan", "banaras", "mughal", "mandala", "terracotta", "ajanta", "mysore", "indus"),
            listOf("jaipur_terracotta", "shantiniketan_ochre", "banaras_saffron", "mughal_emerald", "mandala_indigo", "canyon_ochre", "sepia_archive", "mysore_royal", "velvet_burgundy"),
            listOf(CoverComp.ARCH_MEDALLION, CoverComp.DOUBLE_FRAME_CREST, CoverComp.CENTERED_SEAL, CoverComp.FULL_BLEED_SCRIM, CoverComp.MODULAR_MOSAIC, CoverComp.EDITORIAL_MASTHEAD, CoverComp.SIDEBAR_MONOGRAM, CoverComp.DOUBLE_FRAME_CREST, CoverComp.ASYMMETRIC_SPLIT),
            listOf(TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.TOP_HAIRLINE, TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.SPLIT_KICKER, TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.TOP_HAIRLINE),
            listOf(CardShape.ROUNDED_ELEVATED, CardShape.CHAMFERED_OCTAGON, CardShape.TOP_BAR_TAB, CardShape.GLASS_TRANSLUCENT, CardShape.ROUNDED_SOFT, CardShape.LEFT_ACCENT_CARD, CardShape.SHARP_HAIRLINE, CardShape.ROUNDED_ELEVATED, CardShape.CHAMFERED_OCTAGON),
            listOf(BgArt.HERITAGE_CORNER_MOTIF, BgArt.BOTANICAL_ARCS, BgArt.RADIAL_ORBS, BgArt.HERITAGE_CORNER_MOTIF, BgArt.AURORA_RIBBONS, BgArt.HERITAGE_CORNER_MOTIF, BgArt.EDITORIAL_MARGINS, BgArt.RADIAL_ORBS, BgArt.HERITAGE_CORNER_MOTIF),
            listOf(DecorationStyle.LOTUS_DIAMONDS, DecorationStyle.DIAMOND_CREST, DecorationStyle.GLOW_ORBS, DecorationStyle.LOTUS_DIAMONDS, DecorationStyle.DIAMOND_CREST, DecorationStyle.STEP_CONNECTORS, DecorationStyle.BRACKET_CORNERS, DecorationStyle.LOTUS_DIAMONDS, DecorationStyle.DIAMOND_CREST),
            listOf(FontPairing.HERITAGE_BOOK, FontPairing.CLASSIC_SERIF, FontPairing.ACADEMIC_PALATINO, FontPairing.EDITORIAL_DISPLAY, FontPairing.LUXURY_DIDONE, FontPairing.HERITAGE_BOOK, FontPairing.CLASSIC_SERIF, FontPairing.EDITORIAL_DISPLAY, FontPairing.HERITAGE_BOOK),
            listOf(SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.GRID_FRAMED, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.DARK_GLASS_TABLE),
            listOf(SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.LOFTED_ISOMETRIC, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.ROUNDED_CAPSULES)
        ),
        FamilyRecipe(
            SlideFamily.EXECUTIVE, "exec",
            listOf("boardroom", "venture", "summit", "meridian", "capital", "keystone", "strategist", "pinnacle", "diplomat"),
            listOf("modulor_slate", "imperial_navy", "monograph_navy", "crystal_slate", "champagne_ivory", "essay_charcoal", "sovereign_sapphire", "zurich_white", "iso_citadel"),
            listOf(CoverComp.ASYMMETRIC_SPLIT, CoverComp.SIDEBAR_MONOGRAM, CoverComp.DIAGONAL_RIBBON, CoverComp.SWISS_POSTER_GRID, CoverComp.DOUBLE_FRAME_CREST, CoverComp.CENTERED_SEAL, CoverComp.GLASS_HERO_PANEL, CoverComp.EDITORIAL_MASTHEAD, CoverComp.MODULAR_MOSAIC),
            listOf(TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.TOP_HAIRLINE, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.SPLIT_KICKER, TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.TOP_HAIRLINE),
            listOf(CardShape.LEFT_ACCENT_CARD, CardShape.SHARP_HAIRLINE, CardShape.TOP_BAR_TAB, CardShape.ROUNDED_ELEVATED, CardShape.ROUNDED_SOFT, CardShape.GLASS_TRANSLUCENT, CardShape.CHAMFERED_OCTAGON, CardShape.LEFT_ACCENT_CARD, CardShape.TOP_BAR_TAB),
            listOf(BgArt.CLEAN_GRADIENT, BgArt.SWISS_GRID_LINES, BgArt.DIAGONAL_PLANES, BgArt.EDITORIAL_MARGINS, BgArt.CLEAN_GRADIENT, BgArt.RADIAL_ORBS, BgArt.ISOMETRIC_PRISMS, BgArt.CLEAN_GRADIENT, BgArt.SWISS_GRID_LINES),
            listOf(DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.DIAMOND_CREST, DecorationStyle.NONE_MINIMAL, DecorationStyle.PILL_CHIPS, DecorationStyle.STEP_CONNECTORS, DecorationStyle.BRACKET_CORNERS, DecorationStyle.ARCHITECTURAL_TICKS, DecorationStyle.NONE_MINIMAL, DecorationStyle.DIAMOND_CREST),
            listOf(FontPairing.HUMANIST_CLEAN, FontPairing.CLASSIC_SERIF, FontPairing.SWISS_GROTESK, FontPairing.ACADEMIC_PALATINO, FontPairing.HUMANIST_CLEAN, FontPairing.MODERN_GEOMETRIC, FontPairing.LUXURY_DIDONE, FontPairing.SWISS_GROTESK, FontPairing.CLASSIC_SERIF),
            listOf(SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.GRID_FRAMED, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.MINIMAL_HORIZONTAL, SlideTableStyle.ZEBRA_FILLED),
            listOf(SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.LOFTED_ISOMETRIC, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.GRADIENT_PILLARS)
        ),
        FamilyRecipe(
            SlideFamily.CREATIVE, "creative",
            listOf("kinetic", "origami", "cutout", "studio", "stage", "mosaic", "pop", "zest", "prism"),
            listOf("tokyo_night", "bauhaus_primary", "terrazzo_peach", "vogue_crimson", "synthwave_sunset", "prism_frost", "cassette_cobalt", "solaris_gold", "plasma_amber"),
            listOf(CoverComp.MODULAR_MOSAIC, CoverComp.DIAGONAL_RIBBON, CoverComp.SWISS_POSTER_GRID, CoverComp.ARCH_MEDALLION, CoverComp.GLASS_HERO_PANEL, CoverComp.ISOMETRIC_STAGE, CoverComp.FULL_BLEED_SCRIM, CoverComp.ASYMMETRIC_SPLIT, CoverComp.EDITORIAL_MASTHEAD),
            listOf(TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.OVERSIZE_INDEX_TAG, TitleTreatment.SPLIT_KICKER, TitleTreatment.FULL_HEADER_BAND, TitleTreatment.UNDERLINE_BRACKET, TitleTreatment.LEFT_ACCENT_PILLAR, TitleTreatment.FLOATING_PILL_BADGE, TitleTreatment.CENTERED_ORNAMENT, TitleTreatment.OVERSIZE_INDEX_TAG),
            listOf(CardShape.ROUNDED_ELEVATED, CardShape.CHAMFERED_OCTAGON, CardShape.ROUNDED_SOFT, CardShape.TOP_BAR_TAB, CardShape.GLASS_TRANSLUCENT, CardShape.ISOMETRIC_BEVEL, CardShape.LEFT_ACCENT_CARD, CardShape.ROUNDED_ELEVATED, CardShape.ROUNDED_SOFT),
            listOf(BgArt.DIAGONAL_PLANES, BgArt.AURORA_RIBBONS, BgArt.RADIAL_ORBS, BgArt.SWISS_GRID_LINES, BgArt.ISOMETRIC_PRISMS, BgArt.BOTANICAL_ARCS, BgArt.RADIAL_ORBS, BgArt.DIAGONAL_PLANES, BgArt.AURORA_RIBBONS),
            listOf(DecorationStyle.PILL_CHIPS, DecorationStyle.GLOW_ORBS, DecorationStyle.STEP_CONNECTORS, DecorationStyle.LOTUS_DIAMONDS, DecorationStyle.BRACKET_CORNERS, DecorationStyle.DIAMOND_CREST, DecorationStyle.PILL_CHIPS, DecorationStyle.GLOW_ORBS, DecorationStyle.STEP_CONNECTORS),
            listOf(FontPairing.BOLD_CONDENSED, FontPairing.MODERN_GEOMETRIC, FontPairing.EDITORIAL_DISPLAY, FontPairing.SWISS_GROTESK, FontPairing.TECH_MONO_SANS, FontPairing.HUMANIST_CLEAN, FontPairing.BOLD_CONDENSED, FontPairing.MODERN_GEOMETRIC, FontPairing.EDITORIAL_DISPLAY),
            listOf(SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.ZEBRA_FILLED, SlideTableStyle.DARK_GLASS_TABLE, SlideTableStyle.ROUNDED_PILL_ROWS, SlideTableStyle.GRID_FRAMED, SlideTableStyle.BOLD_HEADER_BAND, SlideTableStyle.DARK_GLASS_TABLE),
            listOf(SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.LOFTED_ISOMETRIC, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.LOLLIPOP_MARKERS, SlideChartStyle.HORIZONTAL_BARS, SlideChartStyle.ROUNDED_CAPSULES, SlideChartStyle.CRISP_COLUMNS, SlideChartStyle.GRADIENT_PILLARS, SlideChartStyle.LOLLIPOP_MARKERS)
        )
    )

    val legacyDesigns: List<SlideDesign> = PdfStyle.designs.map { fromLegacyPdf(it) }

    val newDesigns: List<SlideDesign> = recipes.flatMap { r ->
        r.names.mapIndexed { idx, suffix ->
            val pal = SlidePalettes.byId(r.paletteIds[idx % r.paletteIds.size])
            SlideDesign(
                id = "${r.prefix}_$suffix",
                family = r.family,
                palette = pal,
                coverComp = r.covers[idx % r.covers.size],
                titleTreatment = r.titles[idx % r.titles.size],
                cardShape = r.cards[idx % r.cards.size],
                bgArt = r.bgArts[idx % r.bgArts.size],
                decoration = r.decorations[idx % r.decorations.size],
                fontPairing = r.fonts[idx % r.fonts.size],
                tableStyle = r.tables[idx % r.tables.size],
                chartStyle = r.charts[idx % r.charts.size],
                isLegacy = false
            )
        }
    }

    val allDesigns: List<SlideDesign> = legacyDesigns + newDesigns

    private val byId = allDesigns.associateBy { it.id.lowercase(Locale.ROOT) }
    private val byFamily = allDesigns.groupBy { it.family }

    private val recentLock = Any()
    private val recentAutoIds = ArrayDeque<String>()

    private val familyAliases = mapOf(
        "luxury" to SlideFamily.LUXURY, "gold" to SlideFamily.LUXURY, "premium" to SlideFamily.LUXURY,
        "glass" to SlideFamily.GLASS, "frost" to SlideFamily.GLASS, "frosted" to SlideFamily.GLASS, "liquid" to SlideFamily.GLASS,
        "neon" to SlideFamily.NEON, "cyber" to SlideFamily.NEON, "cyberpunk" to SlideFamily.NEON,
        "editorial" to SlideFamily.EDITORIAL, "magazine" to SlideFamily.EDITORIAL, "newspaper" to SlideFamily.EDITORIAL,
        "3d" to SlideFamily.ISOMETRIC_3D, "isometric" to SlideFamily.ISOMETRIC_3D, "iso" to SlideFamily.ISOMETRIC_3D,
        "aurora" to SlideFamily.AURORA, "space" to SlideFamily.AURORA, "cosmic" to SlideFamily.AURORA,
        "swiss" to SlideFamily.SWISS, "bauhaus" to SlideFamily.SWISS, "grid" to SlideFamily.SWISS,
        "retro" to SlideFamily.RETRO, "vintage" to SlideFamily.RETRO, "midcentury" to SlideFamily.RETRO,
        "nature" to SlideFamily.NATURE, "botanical" to SlideFamily.NATURE, "eco" to SlideFamily.NATURE,
        "tech" to SlideFamily.TECH, "software" to SlideFamily.TECH, "ai" to SlideFamily.TECH,
        "academic" to SlideFamily.ACADEMIC, "thesis" to SlideFamily.ACADEMIC, "research" to SlideFamily.ACADEMIC,
        "indian" to SlideFamily.INDIAN_HERITAGE, "indian_heritage" to SlideFamily.INDIAN_HERITAGE, "india" to SlideFamily.INDIAN_HERITAGE, "heritage" to SlideFamily.INDIAN_HERITAGE,
        "executive" to SlideFamily.EXECUTIVE, "business" to SlideFamily.EXECUTIVE, "corporate" to SlideFamily.EXECUTIVE,
        "creative" to SlideFamily.CREATIVE, "playful" to SlideFamily.CREATIVE, "bold" to SlideFamily.CREATIVE
    )

    private val subjectFamilies = listOf(
        Regex("\\b(indian|india|tagore|shantiniketan|jaipur|temple|heritage|history|mughal|sanskrit|bengali|hindi|festival|ancient|culture)\\b", RegexOption.IGNORE_CASE) to SlideFamily.INDIAN_HERITAGE,
        Regex("\\b(ai|artificial intelligence|robot|software|code|cloud|quantum|cyber|neural|data|engineering|compute|silicon|app|system|tech)\\b", RegexOption.IGNORE_CASE) to SlideFamily.TECH,
        Regex("\\b(luxury|watch|hotel|jewel|vip|wealth|private|bespoke|estate|fashion|Couture|gold|diamond|royal)\\b", RegexOption.IGNORE_CASE) to SlideFamily.LUXURY,
        Regex("\\b(finance|strategy|annual|board|investor|pitch|q[1-4]|revenue|enterprise|market|startup|company|roadmap|executive)\\b", RegexOption.IGNORE_CASE) to SlideFamily.EXECUTIVE,
        Regex("\\b(nature|climate|solar|forest|earth|plant|ocean|wildlife|water|biology|sustainability|green|energy|environment)\\b", RegexOption.IGNORE_CASE) to SlideFamily.NATURE,
        Regex("\\b(research|thesis|university|college|paper|physics|chemistry|mathematics|lecture|course|exam|study|school)\\b", RegexOption.IGNORE_CASE) to SlideFamily.ACADEMIC,
        Regex("\\b(design|architecture|3d|spatial|product|hardware|industrial|model|cad|interior|structure)\\b", RegexOption.IGNORE_CASE) to SlideFamily.ISOMETRIC_3D,
        Regex("\\b(gaming|esports|neon|music|synth|concert|nightlife|stream|arcade)\\b", RegexOption.IGNORE_CASE) to SlideFamily.NEON,
        Regex("\\b(magazine|book|literature|poetry|cinema|film|journal|essay|reportage|story)\\b", RegexOption.IGNORE_CASE) to SlideFamily.EDITORIAL,
        Regex("\\b(cosmos|astronomy|space|galaxy|aurora|future|vision|dream|horizon)\\b", RegexOption.IGNORE_CASE) to SlideFamily.AURORA
    )

    fun byName(name: String?): SlideDesign? {
        val raw = name?.trim()?.lowercase(Locale.ROOT)?.replace('-', '_')?.replace(' ', '_') ?: return null
        if (raw.isEmpty() || raw == "auto") return null
        byId[raw]?.let { return it }
        // Allow suffix match like "obsidian" -> "luxury_obsidian" or "jaipur" -> "heritage_jaipur"
        allDesigns.firstOrNull { it.id.endsWith("_$raw") }?.let { return it }
        // Allow family name match like "design: glass" or "design: swiss" -> rotate within family
        familyAliases[raw]?.let { fam -> return pickNonRepeating(byFamily[fam].orEmpty(), raw.hashCode()) }
        return null
    }

    fun resolve(
        design: String?,
        theme: String?,
        paletteSpec: String?,
        mood: String?,
        title: String
    ): SlideDesign {
        var base: SlideDesign? = byName(design)

        val customPal = SlidePalettes.parseCustom(paletteSpec, preferDark = null)
            ?: if (base == null && !theme.isNullOrBlank() && DocTheme.all.none { it.name.equals(theme.trim(), true) }) {
                SlidePalettes.parseCustom(theme, preferDark = null)
            } else null

        if (base == null && !theme.isNullOrBlank()) {
            DocTheme.all.firstOrNull { it.name.equals(theme.trim(), true) }?.let { dt ->
                val legacyEquivalent = when (dt.name) {
                    "midnight" -> byName("executive")
                    "emerald" -> byName("nature_botanical")
                    "sunset" -> byName("coral")
                    "ocean" -> byName("modern")
                    "plum" -> byName("elegant")
                    "graphite" -> byName("minimal")
                    "crimson" -> byName("magazine")
                    else -> null
                } ?: legacyDesigns[0]
                return applyPaletteOverride(legacyEquivalent, SlidePalettes.fromDocTheme(dt), mood)
            }
        }

        if (base == null) {
            val matchedFamily = subjectFamilies.firstOrNull { it.first.containsMatchIn(title) }?.second
            val candidates = if (matchedFamily != null) {
                (byFamily[matchedFamily].orEmpty().filterNot { it.isLegacy } + byFamily[matchedFamily].orEmpty()).distinct()
            } else {
                newDesigns
            }
            base = pickNonRepeating(candidates, title.lowercase(Locale.ROOT).hashCode())
        }

        val withPalette = if (customPal != null) applyPaletteOverride(base, customPal, mood) else applyMood(base, mood)
        return withPalette
    }

    private fun applyPaletteOverride(base: SlideDesign, pal: SlidePalette, mood: String?): SlideDesign =
        SlideDesign(
            id = "${base.id}_${pal.id}",
            family = base.family,
            palette = pal,
            coverComp = base.coverComp,
            titleTreatment = base.titleTreatment,
            cardShape = base.cardShape,
            bgArt = base.bgArt,
            decoration = base.decoration,
            fontPairing = base.fontPairing,
            tableStyle = base.tableStyle,
            chartStyle = base.chartStyle,
            motionTheme = normalizeMotionMood(mood) ?: base.motionTheme,
            isLegacy = base.isLegacy,
            darkCover = pal.darkMode || (base.darkCover && !base.isLegacy) || base.coverComp in setOf(
                CoverComp.CENTERED_SEAL,
                CoverComp.ISOMETRIC_STAGE,
                CoverComp.DIAGONAL_RIBBON,
                CoverComp.FULL_BLEED_SCRIM,
                CoverComp.ARCH_MEDALLION
            )
        )

    private fun applyMood(base: SlideDesign, mood: String?): SlideDesign {
        val m = normalizeMotionMood(mood) ?: return base
        if (m == base.motionTheme) return base
        return SlideDesign(
            id = base.id,
            family = base.family,
            palette = base.palette,
            coverComp = base.coverComp,
            titleTreatment = base.titleTreatment,
            cardShape = base.cardShape,
            bgArt = base.bgArt,
            decoration = base.decoration,
            fontPairing = base.fontPairing,
            tableStyle = base.tableStyle,
            chartStyle = base.chartStyle,
            motionTheme = m,
            isLegacy = base.isLegacy,
            darkCover = base.darkCover
        )
    }

    fun normalizeMotionMood(raw: String?): String? {
        val s = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
        if (s.isEmpty() || s == "auto") return null
        return when {
            s == "none" || s.contains("no anim") || s == "off" || s == "static" || s.contains("reduced") -> "none"
            s.contains("calm") || s.contains("gentle") || s.contains("subtle") -> "calm"
            s.contains("cinematic") || s.contains("drama") || s.contains("3d") || s.contains("epic") -> "cinematic"
            s.contains("kinetic") || s.contains("dynamic") || s.contains("fast") || s.contains("energetic") -> "kinetic"
            s.contains("editorial") || s.contains("minimal") || s.contains("crisp") -> "editorial"
            s.contains("tech") || s.contains("cyber") || s.contains("neon") -> "tech"
            s.contains("luxury") || s.contains("gold") || s.contains("elegant") -> "luxury"
            s.contains("glass") -> "glass"
            s.contains("heritage") || s.contains("indian") -> "heritage"
            s.contains("retro") -> "retro"
            s.contains("executive") || s.contains("corporate") -> "executive"
            s.contains("isometric") -> "isometric"
            else -> s
        }
    }

    private fun pickNonRepeating(pool: List<SlideDesign>, seed: Int): SlideDesign {
        if (pool.isEmpty()) return newDesigns[0]
        synchronized(recentLock) {
            val fresh = pool.filterNot { it.id in recentAutoIds }
            val usable = fresh.ifEmpty {
                pool.filterNot { it.id == recentAutoIds.lastOrNull() }.ifEmpty { pool }
            }
            val startIdx = Math.floorMod(seed, usable.size)
            val chosen = usable[startIdx]
            recentAutoIds.addLast(chosen.id)
            while (recentAutoIds.size > 8) recentAutoIds.removeFirst()
            return chosen
        }
    }
}
