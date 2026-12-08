package com.jarvis.assistant.tools.files

import java.util.Locale

internal enum class TransitionTier { CORE, P14, P15, P159_MORPH }

internal data class SlideTransitionDef(
    val id: String,
    val family: String,
    val displayLabel: String,
    val tier: TransitionTier,
    val choiceInnerXml: String,
    val fallbackInnerXml: String,
    val speed: String = "med",
    val previewEffect: String = family
) {
    fun toXml(advMs: Int = 5000): String = when (tier) {
        TransitionTier.CORE -> "<p:transition spd=\"$speed\" advTm=\"$advMs\">$choiceInnerXml</p:transition>"
        TransitionTier.P14 ->
            "<mc:AlternateContent>" +
                "<mc:Choice Requires=\"p14\"><p:transition spd=\"$speed\" advTm=\"$advMs\">$choiceInnerXml</p:transition></mc:Choice>" +
                "<mc:Fallback><p:transition spd=\"$speed\" advTm=\"$advMs\">$fallbackInnerXml</p:transition></mc:Fallback>" +
            "</mc:AlternateContent>"
        TransitionTier.P15 ->
            "<mc:AlternateContent>" +
                "<mc:Choice Requires=\"p15\"><p:transition spd=\"$speed\" advTm=\"$advMs\">$choiceInnerXml</p:transition></mc:Choice>" +
                "<mc:Fallback><p:transition spd=\"$speed\" advTm=\"$advMs\">$fallbackInnerXml</p:transition></mc:Fallback>" +
            "</mc:AlternateContent>"
        TransitionTier.P159_MORPH ->
            "<mc:AlternateContent>" +
                "<mc:Choice Requires=\"p159\"><p:transition spd=\"$speed\" advTm=\"$advMs\">$choiceInnerXml</p:transition></mc:Choice>" +
                "<mc:Fallback><p:transition spd=\"$speed\" advTm=\"$advMs\">$fallbackInnerXml</p:transition></mc:Fallback>" +
            "</mc:AlternateContent>"
    }
}

/**
 * 144 valid OOXML PowerPoint slide transitions:
 * - 50 ECMA-376 core transitions (PowerPoint 2007+)
 * - 69 native MS-PPTX `p14` transitions (PowerPoint 2010+) in `<mc:AlternateContent>`
 * - 23 native MS-PPTX `p15` 3D preset transitions (PowerPoint 2013+) in `<mc:AlternateContent>`
 * - 2 native `p159` Morph presets (PowerPoint 2019/365) in `<mc:AlternateContent>`
 */
internal object SlideTransitions {

    const val NS_DECLS =
        "xmlns:mc=\"http://schemas.openxmlformats.org/markup-compatibility/2006\" " +
        "xmlns:p14=\"http://schemas.microsoft.com/office/powerpoint/2010/main\" " +
        "xmlns:p15=\"http://schemas.microsoft.com/office/powerpoint/2012/main\" " +
        "xmlns:p159=\"http://schemas.microsoft.com/office/powerpoint/2015/09/main\""

    private val card4 = listOf("l", "r", "u", "d")
    private val card8 = listOf("l", "r", "u", "d", "lu", "ru", "ld", "rd")
    private val diag4 = listOf("lu", "ru", "ld", "rd")
    private val hv = listOf("horz", "vert")
    private val lr = listOf("l", "r")
    private val inout = listOf("in", "out")

    private fun buildCore(): List<SlideTransitionDef> {
        val out = ArrayList<SlideTransitionDef>()
        out += SlideTransitionDef("fade_smooth", "fade", "Fade", TransitionTier.CORE, "<p:fade/>", "<p:fade/>", "med", "fade")
        out += SlideTransitionDef("fade_black", "fade", "Fade Through Black", TransitionTier.CORE, "<p:fade thruBlk=\"1\"/>", "<p:fade thruBlk=\"1\"/>", "slow", "fade_black")
        for (d in card4) {
            out += SlideTransitionDef("push_$d", "push", "Push $d", TransitionTier.CORE, "<p:push dir=\"$d\"/>", "<p:push dir=\"$d\"/>", "med", "push_$d")
            out += SlideTransitionDef("wipe_$d", "wipe", "Wipe $d", TransitionTier.CORE, "<p:wipe dir=\"$d\"/>", "<p:wipe dir=\"$d\"/>", "med", "wipe_$d")
        }
        for (d in card8) {
            out += SlideTransitionDef("cover_$d", "cover", "Cover $d", TransitionTier.CORE, "<p:cover dir=\"$d\"/>", "<p:cover dir=\"$d\"/>", "med", "cover_$d")
            out += SlideTransitionDef("pull_$d", "uncover", "Uncover $d", TransitionTier.CORE, "<p:pull dir=\"$d\"/>", "<p:pull dir=\"$d\"/>", "med", "pull_$d")
        }
        for (o in hv) {
            for (d in inout) {
                out += SlideTransitionDef("split_${o}_$d", "split", "Split $o $d", TransitionTier.CORE, "<p:split orient=\"$o\" dir=\"$d\"/>", "<p:split orient=\"$o\" dir=\"$d\"/>", "med", "split_${o}_$d")
            }
            out += SlideTransitionDef("blinds_$o", "blinds", "Blinds $o", TransitionTier.CORE, "<p:blinds dir=\"$o\"/>", "<p:blinds dir=\"$o\"/>", "med", "blinds_$o")
            out += SlideTransitionDef("checker_$o", "checker", "Checker $o", TransitionTier.CORE, "<p:checker dir=\"$o\"/>", "<p:checker dir=\"$o\"/>", "med", "checker_$o")
            out += SlideTransitionDef("comb_$o", "comb", "Comb $o", TransitionTier.CORE, "<p:comb dir=\"$o\"/>", "<p:comb dir=\"$o\"/>", "med", "comb_$o")
        }
        for (d in diag4) {
            out += SlideTransitionDef("strips_$d", "strips", "Strips $d", TransitionTier.CORE, "<p:strips dir=\"$d\"/>", "<p:strips dir=\"$d\"/>", "med", "strips_$d")
        }
        out += SlideTransitionDef("circle", "shape", "Shape Circle", TransitionTier.CORE, "<p:circle/>", "<p:circle/>", "med", "circle")
        out += SlideTransitionDef("diamond", "shape", "Shape Diamond", TransitionTier.CORE, "<p:diamond/>", "<p:diamond/>", "med", "diamond")
        out += SlideTransitionDef("plus", "shape", "Shape Plus", TransitionTier.CORE, "<p:plus/>", "<p:plus/>", "med", "plus")
        out += SlideTransitionDef("dissolve", "dissolve", "Dissolve", TransitionTier.CORE, "<p:dissolve/>", "<p:dissolve/>", "med", "dissolve")
        out += SlideTransitionDef("wedge", "wedge", "Wedge", TransitionTier.CORE, "<p:wedge/>", "<p:wedge/>", "med", "wedge")
        out += SlideTransitionDef("newsflash", "newsflash", "Newsflash Spin", TransitionTier.CORE, "<p:newsflash/>", "<p:newsflash/>", "fast", "rotate_zoom")
        out += SlideTransitionDef("random", "random", "Random", TransitionTier.CORE, "<p:random/>", "<p:random/>", "med", "fade")
        for (d in inout) {
            out += SlideTransitionDef("zoom_$d", "zoom", "Zoom $d", TransitionTier.CORE, "<p:zoom dir=\"$d\"/>", "<p:zoom dir=\"$d\"/>", "med", "zoom_$d")
        }
        for (sp in listOf(1, 2, 3, 4, 8)) {
            out += SlideTransitionDef("wheel_$sp", "wheel", "Wheel $sp", TransitionTier.CORE, "<p:wheel spokes=\"$sp\"/>", "<p:wheel spokes=\"$sp\"/>", "med", "wheel")
        }
        return out
    }

    private fun buildP14(): List<SlideTransitionDef> {
        val out = ArrayList<SlideTransitionDef>()
        // Cube & Box (MS-PPTX p14:prism: isInverted=0 is Cube, isInverted=1 is Box)
        for (d in card4) {
            for (c in listOf(0, 1)) {
                val tag = if (c == 1) "_content" else ""
                out += SlideTransitionDef("cube_${d}$tag", "cube", "3D Cube $d", TransitionTier.P14,
                    "<p14:prism dir=\"$d\" isContent=\"$c\" isInverted=\"0\"/>", "<p:push dir=\"$d\"/>", "med", "cube_$d")
                out += SlideTransitionDef("box_${d}$tag", "box", "3D Box $d", TransitionTier.P14,
                    "<p14:prism dir=\"$d\" isContent=\"$c\" isInverted=\"1\"/>", "<p:cover dir=\"$d\"/>", "med", "box_$d")
            }
        }
        for (d in card4) {
            out += SlideTransitionDef("vortex_$d", "vortex", "3D Vortex $d", TransitionTier.P14,
                "<p14:vortex dir=\"$d\"/>", "<p:dissolve/>", "med", "vortex_$d")
            out += SlideTransitionDef("pan_$d", "pan", "Pan $d", TransitionTier.P14,
                "<p14:pan dir=\"$d\"/>", "<p:push dir=\"$d\"/>", "med", "pan_$d")
        }
        for (d in lr) {
            out += SlideTransitionDef("flip_$d", "flip", "3D Flip $d", TransitionTier.P14,
                "<p14:flip dir=\"$d\"/>", "<p:push dir=\"$d\"/>", "med", "flip_$d")
            out += SlideTransitionDef("switch_$d", "rotate", "3D Switch Rotate $d", TransitionTier.P14,
                "<p14:switch dir=\"$d\"/>", "<p:push dir=\"$d\"/>", "med", "rotate_$d")
            out += SlideTransitionDef("ferris_$d", "orbit", "3D Ferris Orbit $d", TransitionTier.P14,
                "<p14:ferris dir=\"$d\"/>", "<p:cover dir=\"$d\"/>", "med", "orbit_$d")
            out += SlideTransitionDef("conveyor_$d", "conveyor", "3D Conveyor $d", TransitionTier.P14,
                "<p14:conveyor dir=\"$d\"/>", "<p:push dir=\"$d\"/>", "med", "conveyor_$d")
            out += SlideTransitionDef("gallery_$d", "gallery", "3D Gallery $d", TransitionTier.P14,
                "<p14:gallery dir=\"$d\"/>", "<p:push dir=\"$d\"/>", "slow", "gallery_$d")
            for (tb in listOf(0, 1)) {
                val tbTag = if (tb == 1) "_black" else ""
                out += SlideTransitionDef("reveal_${d}$tbTag", "reveal", "Reveal $d", TransitionTier.P14,
                    "<p14:reveal dir=\"$d\" thruBlk=\"$tb\"/>", "<p:fade/>", "slow", "reveal_$d")
            }
        }
        for (o in hv) {
            out += SlideTransitionDef("doors_$o", "doors", "3D Doors $o", TransitionTier.P14,
                "<p14:doors dir=\"$o\"/>", "<p:split orient=\"$o\" dir=\"out\"/>", "med", "doors_$o")
            out += SlideTransitionDef("window_$o", "window", "3D Window $o", TransitionTier.P14,
                "<p14:window dir=\"$o\"/>", "<p:split orient=\"$o\" dir=\"out\"/>", "med", "window_$o")
        }
        for (d in listOf("center", "lu", "ru", "ld", "rd")) {
            out += SlideTransitionDef("ripple_$d", "ripple", "3D Ripple $d", TransitionTier.P14,
                "<p14:ripple dir=\"$d\"/>", "<p:circle/>", "med", "ripple_$d")
        }
        out += SlideTransitionDef("honeycomb", "honeycomb", "3D Honeycomb", TransitionTier.P14,
            "<p14:honeycomb/>", "<p:dissolve/>", "med", "honeycomb")
        out += SlideTransitionDef("flash", "flash", "Camera Flash", TransitionTier.P14,
            "<p14:flash/>", "<p:fade/>", "fast", "flash")
        for (d in card4) {
            for (pat in listOf("hexagon", "diamond")) {
                out += SlideTransitionDef("glitter_${pat}_$d", "glitter", "3D Glitter $pat $d", TransitionTier.P14,
                    "<p14:glitter dir=\"$d\" pattern=\"$pat\"/>", "<p:dissolve/>", "med", "glitter")
            }
        }
        for (d in inout) {
            out += SlideTransitionDef("warp_$d", "warp", "3D Warp $d", TransitionTier.P14,
                "<p14:warp dir=\"$d\"/>", "<p:zoom dir=\"$d\"/>", "med", "zoom_$d")
            for (b in listOf(0, 1)) {
                val bTag = if (b == 1) "_bounce" else ""
                out += SlideTransitionDef("flythrough_${d}$bTag", "flythrough", "3D Flythrough $d", TransitionTier.P14,
                    "<p14:flythrough dir=\"$d\" hasBounce=\"$b\"/>", "<p:zoom dir=\"$d\"/>", "med", "flythrough_$d")
            }
            for (pat in listOf("strip", "rectangle")) {
                out += SlideTransitionDef("shred_${pat}_$d", "shred", "3D Shred $pat $d", TransitionTier.P14,
                    "<p14:shred pattern=\"$pat\" dir=\"$d\"/>", "<p:strips dir=\"lu\"/>", "fast", "shred")
            }
        }
        for (sp in listOf(1, 2, 3, 4, 8)) {
            out += SlideTransitionDef("wheel_reverse_$sp", "wheel", "Reverse Wheel $sp", TransitionTier.P14,
                "<p14:wheelReverse spokes=\"$sp\"/>", "<p:wheel spokes=\"$sp\"/>", "med", "wheel")
        }
        return out
    }

    private fun buildP15(): List<SlideTransitionDef> {
        val out = ArrayList<SlideTransitionDef>()
        fun addP15(id: String, prst: String, fam: String, label: String, invX: Int = 0, invY: Int = 0, fb: String = "<p:fade/>", spd: String = "slow", preview: String = fam) {
            out += SlideTransitionDef(
                id = id, family = fam, displayLabel = label, tier = TransitionTier.P15,
                choiceInnerXml = "<p15:prstTrans prst=\"$prst\" invX=\"$invX\" invY=\"$invY\"/>",
                fallbackInnerXml = fb, speed = spd, previewEffect = preview
            )
        }
        addP15("origami_l", "origami", "origami", "3D Origami Left", 0, 0, "<p:cover dir=\"l\"/>", "med", "origami")
        addP15("origami_r", "origami", "origami", "3D Origami Right", 1, 0, "<p:cover dir=\"r\"/>", "med", "origami")
        addP15("airplane_l", "airplane", "airplane", "3D Paper Airplane Left", 0, 0, "<p:cover dir=\"lu\"/>", "med", "airplane")
        addP15("airplane_r", "airplane", "airplane", "3D Paper Airplane Right", 1, 0, "<p:cover dir=\"ru\"/>", "med", "airplane")
        addP15("page_curl_single_l", "pageCurlSingle", "page_curl", "Page Curl Single", 0, 0, "<p:wipe dir=\"l\"/>", "med", "page_curl")
        addP15("page_curl_single_r", "pageCurlSingle", "page_curl", "Page Curl Reverse", 1, 0, "<p:wipe dir=\"r\"/>", "med", "page_curl")
        addP15("page_curl_single_up", "pageCurlSingle", "page_curl", "Page Curl Up", 0, 1, "<p:wipe dir=\"u\"/>", "med", "page_curl")
        addP15("page_curl_double_l", "pageCurlDouble", "page_curl", "Book Page Curl", 0, 0, "<p:wipe dir=\"l\"/>", "slow", "page_curl")
        addP15("page_curl_double_r", "pageCurlDouble", "page_curl", "Book Page Curl Reverse", 1, 0, "<p:wipe dir=\"r\"/>", "slow", "page_curl")
        addP15("drape_l", "drape", "drape", "3D Drape Left", 0, 0, "<p:cover dir=\"l\"/>", "slow", "drape")
        addP15("drape_r", "drape", "drape", "3D Drape Right", 1, 0, "<p:cover dir=\"r\"/>", "slow", "drape")
        addP15("curtains", "curtains", "curtains", "3D Theatre Curtains", 0, 0, "<p:split orient=\"vert\" dir=\"out\"/>", "slow", "curtains")
        addP15("prestige", "prestige", "prestige", "3D Prestige", 0, 0, "<p:fade/>", "slow", "prestige")
        addP15("fracture_1", "fracture", "fracture", "3D Glass Fracture", 0, 0, "<p:dissolve/>", "med", "fracture")
        addP15("fracture_2", "fracture", "fracture", "3D Glass Fracture Alt", 1, 0, "<p:dissolve/>", "med", "fracture")
        addP15("crush_1", "crush", "crush", "3D Crumple Crush", 0, 0, "<p:pull dir=\"d\"/>", "med", "crush")
        addP15("crush_2", "crush", "crush", "3D Crumple Crush Alt", 1, 0, "<p:pull dir=\"u\"/>", "med", "crush")
        addP15("fall_over_l", "fallOver", "fall_over", "3D Fall Over Left", 0, 0, "<p:cover dir=\"d\"/>", "med", "flip_d")
        addP15("fall_over_r", "fallOver", "fall_over", "3D Fall Over Right", 1, 0, "<p:cover dir=\"d\"/>", "med", "flip_d")
        addP15("peel_off_l", "peelOff", "peel_off", "3D Peel Off Left", 0, 0, "<p:pull dir=\"lu\"/>", "med", "page_curl")
        addP15("peel_off_r", "peelOff", "peel_off", "3D Peel Off Right", 1, 0, "<p:pull dir=\"ru\"/>", "med", "page_curl")
        addP15("wind_l", "wind", "wind", "3D Wind Sweep", 0, 0, "<p:wipe dir=\"r\"/>", "med", "wind")
        addP15("wind_r", "wind", "wind", "3D Wind Reverse", 1, 0, "<p:wipe dir=\"l\"/>", "med", "wind")
        return out
    }

    private fun buildMorph(): List<SlideTransitionDef> = listOf(
        SlideTransitionDef("morph_object", "morph", "Morph Smooth Object", TransitionTier.P159_MORPH,
            "<p159:morph option=\"byObject\"/>", "<p:fade/>", "slow", "morph"),
        SlideTransitionDef("morph_word", "morph", "Morph Word Flow", TransitionTier.P159_MORPH,
            "<p159:morph option=\"byWord\"/>", "<p:fade/>", "slow", "morph")
    )

    val all: List<SlideTransitionDef> = buildCore() + buildP14() + buildP15() + buildMorph()
    private val byId = all.associateBy { it.id.lowercase(Locale.ROOT) }

    private fun pick(vararg ids: String): List<SlideTransitionDef> = ids.mapNotNull { byId[it] }

    private val pools: Map<String, List<SlideTransitionDef>> = mapOf(
        "calm" to pick("fade_smooth", "reveal_l", "pan_l", "dissolve", "morph_object", "fade_black", "reveal_r", "pan_r", "wipe_l"),
        "cinematic" to pick("curtains", "cube_l", "ferris_r", "gallery_l", "vortex_r", "drape_l", "switch_l", "flythrough_in", "prestige", "doors_vert", "morph_object", "cube_r", "window_horz"),
        "kinetic" to pick("flip_l", "airplane_l", "box_r", "origami_r", "conveyor_l", "shred_strip_out", "fracture_1", "switch_r", "zoom_in", "cube_u", "fall_over_l"),
        "editorial" to pick("page_curl_double_l", "reveal_l", "page_curl_single_l", "peel_off_l", "push_l", "cover_l", "fade_smooth", "pan_r", "page_curl_double_r"),
        "tech" to pick("cube_l_content", "glitter_hexagon_r", "warp_in", "flythrough_in_bounce", "conveyor_r", "honeycomb", "vortex_l", "box_r_content", "switch_l", "shred_rectangle_in"),
        "cyber" to pick("vortex_l", "glitter_diamond_r", "shred_strip_in", "flythrough_out_bounce", "fracture_1", "cube_u", "flash", "box_d", "warp_out"),
        "luxury" to pick("curtains", "prestige", "drape_r", "gallery_r", "fade_black", "doors_vert", "window_vert", "reveal_r_black", "morph_object"),
        "glass" to pick("morph_object", "ripple_center", "reveal_l", "warp_in", "window_horz", "gallery_l", "ripple_lu", "doors_horz", "fade_smooth"),
        "isometric" to pick("cube_l", "box_r", "cube_u", "doors_horz", "window_vert", "conveyor_l", "gallery_r", "switch_r", "flip_l", "box_d"),
        "heritage" to pick("page_curl_double_l", "drape_l", "curtains", "doors_vert", "honeycomb", "ripple_center", "gallery_l", "reveal_r"),
        "retro" to pick("flip_r", "fall_over_l", "peel_off_l", "origami_l", "page_curl_single_r", "wheel_4", "checker_horz", "comb_vert"),
        "executive" to pick("reveal_l", "pan_l", "switch_l", "doors_horz", "cube_l_content", "push_l", "cover_r", "fade_smooth"),
        "crisp" to pick("push_l", "wipe_r", "split_vert_out", "cover_u", "pull_l", "pan_r", "blinds_vert", "cube_r")
    )

    private val recentPoolOrder = ArrayDeque<Int>()

    /** Picks a non-repeating sequence of [count] transitions matching [moodOrName]. */
    fun sequenceForDeck(count: Int, moodOrName: String?, hasExplicitMood: Boolean): List<SlideTransitionDef?> {
        if (count <= 0) return emptyList()
        val normalized = SlideCatalog.normalizeMotionMood(moodOrName)
        if (normalized == "none") return List(count) { null }

        // Check if user requested a specific named transition like "vortex" or "cube"
        val namedMatch = normalized?.let { q ->
            all.filter { it.id.equals(q, true) || it.family.equals(q, true) || it.id.startsWith("${q}_") }
        }?.takeIf { it.isNotEmpty() }

        val pool = namedMatch ?: pools[normalized] ?: pools["cinematic"]!!
        val startOffset = synchronized(recentPoolOrder) {
            val idx = ((recentPoolOrder.lastOrNull() ?: -1) + 1) % pool.size.coerceAtLeast(1)
            recentPoolOrder.addLast(idx)
            while (recentPoolOrder.size > 6) recentPoolOrder.removeFirst()
            idx
        }

        val result = ArrayList<SlideTransitionDef?>(count)
        var prev: SlideTransitionDef? = null
        for (i in 0 until count) {
            if (i == 0 && !hasExplicitMood && namedMatch == null) {
                // Default cover transition stays smooth fade (also keeps PptxHtmlRendererTest deterministic)
                val coverTrans = byId.getValue("fade_smooth")
                result += coverTrans
                prev = coverTrans
                continue
            }
            val ordered = pool.indices.map { pool[(startOffset + i + it) % pool.size] }
            val nonAdjacent = ordered.firstOrNull { candidate ->
                prev == null || (candidate.id != prev.id && (pool.map { it.family }.distinct().size == 1 || candidate.family != prev.family))
            } ?: ordered.first()
            result += nonAdjacent
            prev = nonAdjacent
        }
        return result
    }
}
