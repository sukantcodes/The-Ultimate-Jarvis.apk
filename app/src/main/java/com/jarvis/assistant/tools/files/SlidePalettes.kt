package com.jarvis.assistant.tools.files

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Harmonious, WCAG-AA verified color palettes for PowerPoint presentations,
 * plus an accessible palette synthesizer for natural-language requests such as "blue and gold".
 */
internal class SlidePalette(
    val id: String,
    val bgCanvas: String,
    val bgCanvas2: String,
    val surface: String,
    val surfaceAlt: String,
    val primary: String,
    val secondary: String,
    val accent: String,
    val line: String,
    val darkMode: Boolean,
    chartBase: List<String> = emptyList()
) {
    val ink: String = SlideColors.bestInk(bgCanvas, 4.7)
    val surfaceInk: String = SlideColors.bestInk(surface, 4.7)
    val muted: String = SlideColors.ensureContrast(
        if (darkMode) SlideColors.blend(ink, bgCanvas, 0.34) else SlideColors.blend(ink, bgCanvas, 0.42),
        bgCanvas,
        4.55
    )
    val onPrimary: String = SlideColors.bestInk(primary, 4.6)
    val onSecondary: String = SlideColors.bestInk(secondary, 4.6)
    val onAccent: String = SlideColors.bestInk(accent, 4.6)
    val coverInk: String = if (darkMode) ink else onPrimary
    val coverSub: String = if (darkMode) muted else SlideColors.ensureContrast(
        SlideColors.blend(onPrimary, primary, 0.22),
        primary,
        4.5
    )
    val chartColors: List<String> = (chartBase.ifEmpty {
        listOf(accent, primary, secondary, SlideColors.shiftHue(accent, 55.0), SlideColors.shiftHue(accent, -55.0), SlideColors.shiftHue(primary, 130.0))
    }).map { SlideColors.ensureContrast(it, bgCanvas, 3.1) }
}

internal object SlideColors {

    fun cleanHex(hex: String, fallback: String = "1E293B"): String {
        val stripped = hex.trim().removePrefix("#").uppercase(Locale.ROOT)
        return if (stripped.length == 6 && stripped.all { it in '0'..'9' || it in 'A'..'F' }) stripped else fallback
    }

    fun rgb(hex: String): Triple<Int, Int, Int> {
        val h = cleanHex(hex)
        return Triple(h.substring(0, 2).toInt(16), h.substring(2, 4).toInt(16), h.substring(4, 6).toInt(16))
    }

    fun hex(r: Int, g: Int, b: Int): String =
        "%02X%02X%02X".format(Locale.ROOT, r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))

    fun luminance(hex: String): Double {
        val (r, g, b) = rgb(hex)
        fun ch(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch(r) + 0.7152 * ch(g) + 0.0722 * ch(b)
    }

    fun contrastRatio(fgHex: String, bgHex: String): Double {
        val l1 = luminance(fgHex)
        val l2 = luminance(bgHex)
        val hi = max(l1, l2)
        val lo = min(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    fun bestInk(bgHex: String, minRatio: Double = 4.55): String {
        val bg = cleanHex(bgHex)
        val darkPreferred = "141821"
        val lightPreferred = "FFFFFF"
        val cd = contrastRatio(darkPreferred, bg)
        val cl = contrastRatio(lightPreferred, bg)
        if (cl >= cd && cl >= minRatio) return lightPreferred
        if (cd >= cl && cd >= minRatio) return darkPreferred
        val blackRatio = contrastRatio("000000", bg)
        return if (cl >= blackRatio) lightPreferred else ensureContrast(darkPreferred, bg, minRatio)
    }

    fun blend(hexA: String, hexB: String, t: Double): String {
        val clamped = t.coerceIn(0.0, 1.0)
        val (r1, g1, b1) = rgb(hexA)
        val (r2, g2, b2) = rgb(hexB)
        return hex(
            (r1 + (r2 - r1) * clamped).roundToInt(),
            (g1 + (g2 - g1) * clamped).roundToInt(),
            (b1 + (b2 - b1) * clamped).roundToInt()
        )
    }

    /** Preserves hue/saturation while nudging lightness until [minRatio] against [bgHex] is satisfied. */
    fun ensureContrast(fgHex: String, bgHex: String, minRatio: Double = 4.55): String {
        val fg = cleanHex(fgHex)
        val bg = cleanHex(bgHex)
        if (contrastRatio(fg, bg) >= minRatio) return fg
        val target = if (contrastRatio("FFFFFF", bg) >= contrastRatio("000000", bg)) "FFFFFF" else "000000"
        var lo = 0.0
        var hi = 1.0
        var best = target
        repeat(16) {
            val mid = (lo + hi) * 0.5
            val cand = blend(fg, target, mid)
            if (contrastRatio(cand, bg) >= minRatio) {
                best = cand
                hi = mid
            } else {
                lo = mid
            }
        }
        return if (contrastRatio(best, bg) >= minRatio) best else target
    }

    fun toHsl(hex: String): Triple<Double, Double, Double> {
        val (ri, gi, bi) = rgb(hex)
        val r = ri / 255.0
        val g = gi / 255.0
        val b = bi / 255.0
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val l = (maxC + minC) * 0.5
        if (maxC == minC) return Triple(0.0, 0.0, l)
        val d = maxC - minC
        val s = if (l > 0.5) d / (2.0 - maxC - minC) else d / (maxC + minC)
        val h = when (maxC) {
            r -> ((g - b) / d + (if (g < b) 6.0 else 0.0))
            g -> ((b - r) / d + 2.0)
            else -> ((r - g) / d + 4.0)
        } * 60.0
        return Triple((h + 360.0) % 360.0, s, l)
    }

    fun fromHsl(hDeg: Double, sIn: Double, lIn: Double): String {
        val h = ((hDeg % 360.0) + 360.0) % 360.0 / 360.0
        val s = sIn.coerceIn(0.0, 1.0)
        val l = lIn.coerceIn(0.0, 1.0)
        if (s == 0.0) {
            val v = (l * 255.0).roundToInt()
            return hex(v, v, v)
        }
        val q = if (l < 0.5) l * (1.0 + s) else l + s - l * s
        val p = 2.0 * l - q
        fun hue2rgb(tIn: Double): Double {
            var t = tIn
            if (t < 0) t += 1.0
            if (t > 1) t -= 1.0
            return when {
                t < 1.0 / 6.0 -> p + (q - p) * 6.0 * t
                t < 0.5 -> q
                t < 2.0 / 3.0 -> p + (q - p) * (2.0 / 3.0 - t) * 6.0
                else -> p
            }
        }
        return hex(
            (hue2rgb(h + 1.0 / 3.0) * 255.0).roundToInt(),
            (hue2rgb(h) * 255.0).roundToInt(),
            (hue2rgb(h - 1.0 / 3.0) * 255.0).roundToInt()
        )
    }

    fun shiftHue(hex: String, deltaDeg: Double): String {
        val (h, s, l) = toHsl(hex)
        return fromHsl(h + deltaDeg, max(s, 0.45), l.coerceIn(0.32, 0.68))
    }
}

internal object SlidePalettes {

    private val colorTokens = linkedMapOf(
        "navy" to "0F2557",
        "midnight" to "0B132B",
        "cobalt" to "1D4ED8",
        "royal blue" to "1E40AF",
        "blue" to "1D4ED8",
        "sky" to "0284C7",
        "cyan" to "06B6D4",
        "aqua" to "0891B2",
        "teal" to "0F766E",
        "emerald" to "047857",
        "forest" to "14532D",
        "sage" to "4D7C5D",
        "olive" to "4D5D28",
        "green" to "15803D",
        "lime" to "65A30D",
        "gold" to "D4AF37",
        "champagne" to "E6C77C",
        "amber" to "D97706",
        "saffron" to "E67E22",
        "orange" to "EA580C",
        "terracotta" to "B45339",
        "coral" to "E85D4A",
        "crimson" to "B91C1C",
        "ruby" to "9F1239",
        "maroon" to "7F1D1D",
        "burgundy" to "6D1B2D",
        "red" to "DC2626",
        "rose" to "E11D48",
        "pink" to "DB2777",
        "magenta" to "C026D3",
        "plum" to "6B21A8",
        "purple" to "7C3AED",
        "violet" to "6D28D9",
        "indigo" to "3730A3",
        "bronze" to "925624",
        "copper" to "B4643E",
        "brown" to "6B3E26",
        "sepia" to "704214",
        "charcoal" to "1F2937",
        "obsidian" to "0D1117",
        "black" to "12141A",
        "slate" to "334155",
        "graphite" to "374151",
        "silver" to "94A3B8",
        "grey" to "4B5563",
        "gray" to "4B5563",
        "ivory" to "FAF6EE",
        "cream" to "FDF8F0",
        "beige" to "F3EADC",
        "sand" to "E7DBC6",
        "white" to "FFFFFF",
        "mint" to "10B981",
        "lavender" to "8B5CF6",
        "turquoise" to "14B8A6",
        "yellow" to "EAB308"
    )

    val all: List<SlidePalette> = listOf(
        // Luxury & Dark Jewel (1..8)
        SlidePalette("obsidian_gold", "0B0E14", "171C28", "141923", "1E2534", "D4AF37", "8C6D1F", "E8C96D", "2C3548", true),
        SlidePalette("imperial_navy", "09132B", "142447", "101D3B", "182B52", "C9A227", "3B5998", "F0CF65", "283E6B", true),
        SlidePalette("velvet_burgundy", "170B12", "2C1220", "24101B", "341828", "D89A6C", "8A3B56", "F2C29B", "4A2438", true),
        SlidePalette("champagne_ivory", "FBF8F1", "F3EBDD", "FFFFFF", "F5EFE2", "1C2541", "6E5528", "C49A3D", "E2D6BE", false),
        SlidePalette("emerald_noir", "081512", "102923", "0E211C", "163029", "D4AF37", "1F6E58", "34D399", "24473E", true),
        SlidePalette("onyx_rose", "121216", "221F28", "1A1920", "26232D", "E08E9E", "7D5A68", "F3B6C2", "373240", true),
        SlidePalette("pearl_taupe", "FAF7F4", "EFE9E2", "FFFFFF", "F4EEE8", "2C2523", "7D6B62", "B5895A", "DED5CC", false),
        SlidePalette("sovereign_sapphire", "0A1633", "162E5C", "11234A", "1A3466", "4EA8DE", "C9A227", "72EFDD", "274478", true),

        // Glass & Frosted Daylight / Dusk (9..16)
        SlidePalette("glacier_glass", "EEF6FB", "DCEEF8", "F9FCFE", "E4F2FA", "0F4C81", "3B82F6", "0EA5E9", "BFDDF0", false),
        SlidePalette("smoked_glass", "0D131F", "1A2438", "162033", "202D45", "60A5FA", "38BDF8", "818CF8", "314261", true),
        SlidePalette("prism_frost", "F4F5FC", "E7EAF8", "FFFFFF", "EDF0FA", "3730A3", "0D9488", "6366F1", "CFD6EE", false),
        SlidePalette("dawn_glass", "FDF4F5", "F7E5EC", "FFFFFF", "FAEEF2", "881337", "BE185D", "FB7185", "EACCD7", false),
        SlidePalette("sage_glass", "EFF6F3", "DFECE6", "FAFDFB", "E7F1EC", "14532D", "0F766E", "10B981", "C6DDD2", false),
        SlidePalette("cobalt_mist", "0C1830", "162B54", "132342", "1D335E", "38BDF8", "2563EB", "22D3EE", "2E4A7D", true),
        SlidePalette("violet_frost", "141026", "251B47", "1D1736", "29214A", "A78BFA", "6D28D9", "F472B6", "3B3066", true),
        SlidePalette("crystal_slate", "F2F4F8", "E4E8F0", "FFFFFF", "ECEFF5", "1E293B", "475569", "2563EB", "CFD6E3", false),

        // Neon & Cybernetic (17..24)
        SlidePalette("cyber_cyan", "070B14", "101A2E", "0E1626", "152138", "00E5FF", "7C3AED", "22D3EE", "1E3A5F", true),
        SlidePalette("synthwave_sunset", "120821", "261042", "1C0E33", "29144A", "FF2E93", "7C3AED", "00F5D4", "432275", true),
        SlidePalette("matrix_emerald", "05100A", "0B2216", "091910", "10291B", "10B981", "047857", "34D399", "1B4D32", true),
        SlidePalette("laser_violet", "090814", "1A1538", "131129", "1D193D", "C084FC", "6D28D9", "38BDF8", "342C66", true),
        SlidePalette("plasma_amber", "0E0B10", "211722", "18121B", "261B29", "F59E0B", "EC4899", "FBBF24", "442B40", true),
        SlidePalette("tokyo_night", "0A0E1C", "181F3B", "12182E", "1A2240", "FF4D6D", "3B82F6", "06D6A0", "2B3763", true),
        SlidePalette("volt_graphite", "0D1014", "181E26", "141920", "1E252E", "84CC16", "0EA5E9", "A3E635", "2E3845", true),
        SlidePalette("ultraviolet_arc", "0C091C", "1F1647", "151030", "21184A", "818CF8", "D946EF", "38BDF8", "382A73", true),

        // Editorial & Swiss (25..34)
        SlidePalette("broadsheet_ink", "FAF9F6", "F1EFEA", "FFFFFF", "F4F2ED", "141414", "525252", "B91C1C", "DCD8CE", false),
        SlidePalette("vogue_crimson", "FCFBF9", "F4F0ED", "FFFFFF", "F7F3F0", "111827", "881337", "DC2626", "E5DED9", false),
        SlidePalette("salon_taupe", "F7F3EE", "EDE6DC", "FFFFFF", "F2ECE4", "3A2E2A", "7C5E4E", "A44A3F", "DDD3C7", false),
        SlidePalette("zurich_white", "FFFFFF", "F3F4F6", "F9FAFB", "F1F3F5", "111827", "374151", "EF4444", "E5E7EB", false),
        SlidePalette("bauhaus_primary", "FAF8F2", "F0ECE0", "FFFFFF", "F5F2E8", "1D3557", "E63946", "E09F3E", "DFD9C8", false),
        SlidePalette("swiss_vermilion", "F8F8F7", "EDEDEB", "FFFFFF", "F1F1EE", "18181B", "3F3F46", "E11D48", "D4D4D8", false),
        SlidePalette("modulor_slate", "F1F5F9", "E2E8F0", "FFFFFF", "E8EEF5", "0F172A", "475569", "0284C7", "CBD5E1", false),
        SlidePalette("monograph_navy", "F8FAFC", "EBF1F7", "FFFFFF", "EFF4FA", "102A43", "486581", "D97706", "D3DCE6", false),
        SlidePalette("chronicle_olive", "F8F8F4", "ECECE2", "FFFFFF", "F2F2EA", "283618", "606C38", "BC6C25", "D8D9CA", false),
        SlidePalette("essay_charcoal", "18191C", "24262B", "202227", "2B2D34", "E5E7EB", "9CA3AF", "F59E0B", "373A42", true),

        // 3D Isometric & Architectural (35..42)
        SlidePalette("iso_studio", "F2F5FA", "E2E9F5", "FFFFFF", "EAF0F9", "1E3A8A", "0F766E", "2563EB", "C7D5EB", false),
        SlidePalette("iso_monolith", "11151E", "1E2636", "181E2B", "232B3D", "38BDF8", "64748B", "F97316", "323E57", true),
        SlidePalette("iso_terrace", "FBF6F0", "F2E8DC", "FFFFFF", "F6EFE6", "7C2D12", "1E40AF", "D97706", "E2D4C3", false),
        SlidePalette("iso_voxel", "0F172A", "1E293B", "162033", "22304A", "2DD4BF", "6366F1", "F59E0B", "334155", true),
        SlidePalette("iso_citadel", "EEF2F6", "DFE6EE", "FFFFFF", "E6ECF3", "0B3C75", "1F6E58", "0284C7", "C4D1E0", false),
        SlidePalette("iso_nexus", "0B1020", "17213F", "111930", "1C2747", "818CF8", "06B6D4", "F472B6", "2C3B69", true),
        SlidePalette("iso_podium", "F5F3FF", "E9E4FF", "FFFFFF", "EFEBFD", "4C1D95", "0F766E", "7C3AED", "D7CEF7", false),
        SlidePalette("iso_blueprint", "071E38", "0F325C", "0B2647", "123763", "38BDF8", "0284C7", "FDE047", "1F4D82", true),

        // Aurora & Cosmic (43..48)
        SlidePalette("borealis_dusk", "0B1328", "172A4D", "121E3D", "1A2C54", "2DD4BF", "8B5CF6", "38BDF8", "294273", true),
        SlidePalette("solstice_glow", "1B102E", "331A47", "24163D", "321E52", "F472B6", "F59E0B", "A78BFA", "4B3073", true),
        SlidePalette("polar_dawn", "F2F7FF", "E2EEFD", "FFFFFF", "EAF2FE", "3B1D72", "0F766E", "6366F1", "C8DAF5", false),
        SlidePalette("nebula_indigo", "0E0B24", "1D174A", "151136", "201A4D", "A78BFA", "22D3EE", "EC4899", "332B70", true),
        SlidePalette("mirage_teal", "071A1D", "0E3338", "0C262B", "12363D", "2DD4BF", "0284C7", "FBBF24", "1E4E57", true),
        SlidePalette("zenith_violet", "F6F4FF", "EAE4FD", "FFFFFF", "EFEBFD", "4338CA", "0E7490", "9333EA", "D5CBF8", false),

        // Retro & Midcentury (49..54)
        SlidePalette("midcentury_ochre", "FAF3E3", "F0E3C7", "FFFDF8", "F5EBDA", "264653", "E76F51", "D97706", "DDD0B8", false),
        SlidePalette("vinyl_espresso", "1A1412", "2C211D", "241B18", "332722", "E07A5F", "81B29A", "F2CC8F", "4A3831", true),
        SlidePalette("polaroid_cream", "FBF8F3", "EFE7DA", "FFFFFF", "F6F0E6", "1D3557", "E63946", "2A9D8F", "DED4C4", false),
        SlidePalette("terrazzo_peach", "FFF6F0", "FBE7DA", "FFFFFF", "FDF0E7", "9A3412", "115E59", "EA580C", "ECCDBD", false),
        SlidePalette("cassette_cobalt", "FAF7F0", "EEE8DA", "FFFFFF", "F4EFE4", "0F4C81", "D62828", "F77F00", "DBD2C0", false),
        SlidePalette("sepia_archive", "F7F1E5", "ECE0CC", "FCF9F2", "F2E8D7", "5C3D2E", "7F4F24", "B85C38", "D8C8B0", false),

        // Nature & Botanical (55..60)
        SlidePalette("forest_canopy", "F3F7F2", "E4EDE2", "FFFFFF", "ECF3EA", "1B4332", "40916C", "84A98C", "C8D9C5", false),
        SlidePalette("alpine_pine", "0C1A16", "163028", "122620", "1A362E", "34D399", "6EE7B7", "FBBF24", "274D41", true),
        SlidePalette("canyon_ochre", "FBF5F0", "F2E5DA", "FFFFFF", "F7EDE4", "7F2F1D", "B45309", "D97706", "E2CBB9", false),
        SlidePalette("oceania_reef", "EFF8FB", "DCF0F7", "FFFFFF", "E5F4F9", "073B4C", "118AB2", "06D6A0", "BFE0EB", false),
        SlidePalette("meadow_sage", "F6F8F2", "E9EFE0", "FFFFFF", "F0F4EA", "2D5A27", "6B8E23", "D97706", "D2DCC4", false),
        SlidePalette("solaris_gold", "FAF7EE", "F2EBDA", "FFFFFF", "F5EFE0", "1F4538", "B45309", "D97706", "DFD5BD", false),

        // Tech & Academic & Indian Heritage (61..70)
        SlidePalette("tech_silicon", "0A0F1A", "131E33", "111827", "192338", "38BDF8", "6366F1", "10B981", "293752", true),
        SlidePalette("tech_clean_cloud", "F4F7FB", "E6EDF7", "FFFFFF", "EDF2FA", "0F172A", "2563EB", "0EA5E9", "CBD7E8", false),
        SlidePalette("academic_oxbridge", "FAF8F3", "EFECE2", "FFFFFF", "F4F1E8", "1E3A5F", "6D1B2D", "A67C2E", "D5D0C3", false),
        SlidePalette("academic_fellow", "F5F7FA", "E7ECF3", "FFFFFF", "EEF2F7", "2C3E50", "8E44AD", "2980B9", "CFD8E4", false),
        SlidePalette("jaipur_terracotta", "FCF5EE", "F4E5D7", "FFFFFF", "F8EEE3", "8C2D19", "1B4D3E", "D97706", "E3C9B3", false),
        SlidePalette("shantiniketan_ochre", "FBF6EC", "F2E8D5", "FFFFFF", "F6EFE0", "7C2D12", "1F4538", "B45309", "E0CFB5", false),
        SlidePalette("banaras_saffron", "FDF7ED", "F8EBD4", "FFFFFF", "FAF1E0", "9A3412", "1E3A8A", "EA580C", "E6D1B0", false),
        SlidePalette("mughal_emerald", "0B1C17", "15362D", "112922", "193B31", "D4AF37", "10B981", "F59E0B", "295749", true),
        SlidePalette("mandala_indigo", "0E1430", "1B2554", "141C40", "1E2A5C", "F59E0B", "EC4899", "FBBF24", "303F80", true),
        SlidePalette("mysore_royal", "FBF5F2", "F3E4DF", "FFFFFF", "F7ECE8", "6D1B2D", "B45309", "D4AF37", "E2CBC4", false)
    )

    private val byId = all.associateBy { it.id }

    fun byId(id: String): SlidePalette = byId[id] ?: all[0]

    fun fromDocTheme(t: DocTheme): SlidePalette {
        val hexPrimary = SlideColors.cleanHex(t.night)
        val hexAccent = SlideColors.cleanHex(t.accent)
        val hexAccent2 = SlideColors.cleanHex(t.accent2)
        val hexTint = SlideColors.cleanHex(t.tint, "F4F6FA")
        val hexLine = SlideColors.cleanHex(t.line, "D5DCE6")
        return SlidePalette(
            id = "theme_${t.name}",
            bgCanvas = "FFFFFF",
            bgCanvas2 = hexTint,
            surface = hexTint,
            surfaceAlt = SlideColors.blend(hexTint, "FFFFFF", 0.5),
            primary = hexPrimary,
            secondary = hexAccent2,
            accent = hexAccent,
            line = hexLine,
            darkMode = false
        )
    }

    /**
     * Builds a WCAG-AA palette from natural language such as "blue and gold", "dark emerald & copper",
     * or hex inputs like "#1D4ED8 #F59E0B". Returns null if no color keywords or hex codes appear.
     */
    fun parseCustom(spec: String?, preferDark: Boolean? = null): SlidePalette? {
        val raw = spec?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lower = raw.lowercase(Locale.ROOT)
        val explicitDark = when {
            lower.contains("dark") || lower.contains("night") || lower.contains("black") || lower.contains("neon") -> true
            lower.contains("light") || lower.contains("white") || lower.contains("cream") || lower.contains("pastel") -> false
            else -> preferDark ?: false
        }
        val hits = ArrayList<String>()
        Regex("#?([0-9a-fA-F]{6})\\b").findAll(raw).forEach { m ->
            hits += m.groupValues[1].uppercase(Locale.ROOT)
        }
        val sortedKeys = colorTokens.keys.sortedByDescending { it.length }
        var remaining = " $lower "
        for (k in sortedKeys) {
            val regex = Regex("(?<![a-z])${Regex.escape(k)}(?![a-z])")
            val match = regex.find(remaining)
            if (match != null) {
                hits += colorTokens.getValue(k)
                remaining = remaining.replaceFirst(regex, " ")
            }
        }
        val unique = hits.distinct()
        if (unique.isEmpty()) return null

        val first = unique[0]
        val second = unique.getOrNull(1) ?: SlideColors.shiftHue(first, 38.0)
        val third = unique.getOrNull(2) ?: SlideColors.shiftHue(first, -45.0)

        return if (explicitDark) {
            val darkBase = if (SlideColors.luminance(first) < 0.08) first else SlideColors.blend(first, "080C16", 0.86)
            val dark2 = SlideColors.blend(darkBase, second, 0.20)
            val surface = SlideColors.blend(darkBase, "1E293B", 0.25)
            val surfaceAlt = SlideColors.blend(darkBase, "28354D", 0.35)
            val accent = SlideColors.ensureContrast(second, darkBase, 3.6)
            val primary = SlideColors.ensureContrast(if (SlideColors.luminance(first) > 0.20) first else second, darkBase, 3.4)
            SlidePalette(
                id = "custom_${first}_${second}_dark",
                bgCanvas = darkBase,
                bgCanvas2 = dark2,
                surface = surface,
                surfaceAlt = surfaceAlt,
                primary = primary,
                secondary = third,
                accent = accent,
                line = SlideColors.blend(accent, darkBase, 0.68),
                darkMode = true
            )
        } else {
            val bg = if (SlideColors.luminance(first) > 0.78) first else SlideColors.blend(first, "FFFFFF", 0.94)
            val bg2 = SlideColors.blend(second, "FFFFFF", 0.90)
            val primary = if (SlideColors.luminance(first) < 0.30) first else SlideColors.ensureContrast(first, bg, 4.6)
            val accent = SlideColors.ensureContrast(second, bg, 3.2)
            val surface = "FFFFFF"
            val surfaceAlt = SlideColors.blend(primary, "FFFFFF", 0.93)
            SlidePalette(
                id = "custom_${first}_${second}_light",
                bgCanvas = bg,
                bgCanvas2 = bg2,
                surface = surface,
                surfaceAlt = surfaceAlt,
                primary = primary,
                secondary = third,
                accent = accent,
                line = SlideColors.blend(primary, "FFFFFF", 0.80),
                darkMode = false
            )
        }
    }
}
