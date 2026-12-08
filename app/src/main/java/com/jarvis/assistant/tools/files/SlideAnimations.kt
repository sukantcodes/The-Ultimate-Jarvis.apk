package com.jarvis.assistant.tools.files

import java.util.Locale

internal enum class AnimationCategory { ENTRANCE, EMPHASIS, MOTION_PATH, EXIT }

internal data class SlideAnimationCombo(
    val id: String,
    val label: String,
    val category: AnimationCategory,
    val entranceName: String,
    val presetId: Int,
    val presetClass: String,
    val presetSubtype: Int,
    val durMs: Int,
    val staggerMs: Int,
    val emphasisKind: String,
    val pathKind: String,
    val has3dFeel: Boolean,
    val previewEffect: String
) {
    fun buildStepXml(
        spid: Int,
        stepIndex: Int,
        delayMs: Int,
        nextId: () -> Int,
        includeExitOnDemand: Boolean = false
    ): String {
        val outerId = nextId()
        val setId = nextId()
        val mainId = nextId()
        val tgt = "<p:tgtEl><p:spTgt spid=\"$spid\"/></p:tgtEl>"
        val nodeType = if (stepIndex == 0) "afterEffect" else "withEffect"

        val primaryBehavior = when {
            presetClass == "path" -> motionPathXml(mainId, tgt, pathKind, durMs)
            presetClass == "exit" && !includeExitOnDemand -> entranceXml(mainId, nextId, tgt, "fade_rise", durMs)
            presetClass == "exit" -> exitXml(mainId, nextId, tgt, entranceName, durMs)
            else -> entranceXml(mainId, nextId, tgt, entranceName, durMs)
        }

        val secondaryBehavior = buildString {
            if (emphasisKind != "none" && presetClass != "exit") {
                append(emphasisXml(nextId(), tgt, emphasisKind, (durMs * 0.7).toInt().coerceIn(320, 700)))
            }
            if (pathKind != "direct" && presetClass != "path" && presetClass != "exit") {
                append(motionPathXml(nextId(), tgt, pathKind, durMs))
            }
        }

        val visibilityVal = if (presetClass == "exit" && includeExitOnDemand) "hidden" else "visible"
        return "<p:par><p:cTn id=\"$outerId\" presetID=\"$presetId\" presetClass=\"$presetClass\" presetSubtype=\"$presetSubtype\" fill=\"hold\" nodeType=\"$nodeType\">" +
            "<p:stCondLst><p:cond delay=\"$delayMs\"/></p:stCondLst><p:childTnLst>" +
            "<p:set><p:cBhvr><p:cTn id=\"$setId\" dur=\"1\" fill=\"hold\"><p:stCondLst><p:cond delay=\"0\"/></p:stCondLst></p:cTn>$tgt<p:attrNameLst><p:attrName>style.visibility</p:attrName></p:attrNameLst></p:cBhvr><p:to><p:strVal val=\"$visibilityVal\"/></p:to></p:set>" +
            primaryBehavior +
            secondaryBehavior +
            "</p:childTnLst></p:cTn></p:par>"
    }

    private fun entranceXml(mainId: Int, nextId: () -> Int, tgt: String, kind: String, dur: Int): String = when (kind) {
        "zoom_depth" -> {
            val scaleId = nextId()
            "<p:animEffect transition=\"in\" filter=\"fade\"><p:cBhvr><p:cTn id=\"$mainId\" dur=\"$dur\"/>$tgt</p:cBhvr></p:animEffect>" +
                "<p:animScale><p:cBhvr><p:cTn id=\"$scaleId\" dur=\"$dur\" decel=\"100000\" fill=\"hold\"/>$tgt</p:cBhvr><p:from x=\"82000\" y=\"82000\"/><p:to x=\"100000\" y=\"100000\"/></p:animScale>"
        }
        "swivel_3d" -> {
            val scaleId = nextId()
            "<p:animEffect transition=\"in\" filter=\"wipe(right)\"><p:cBhvr><p:cTn id=\"$mainId\" dur=\"$dur\"/>$tgt</p:cBhvr></p:animEffect>" +
                "<p:animScale><p:cBhvr><p:cTn id=\"$scaleId\" dur=\"$dur\" decel=\"80000\" fill=\"hold\"/>$tgt</p:cBhvr><p:from x=\"15000\" y=\"96000\"/><p:to x=\"100000\" y=\"100000\"/></p:animScale>"
        }
        "flip_3d" -> {
            val scaleId = nextId()
            "<p:animEffect transition=\"in\" filter=\"fade\"><p:cBhvr><p:cTn id=\"$mainId\" dur=\"$dur\"/>$tgt</p:cBhvr></p:animEffect>" +
                "<p:animScale><p:cBhvr><p:cTn id=\"$scaleId\" dur=\"$dur\" decel=\"90000\" fill=\"hold\"/>$tgt</p:cBhvr><p:from x=\"100000\" y=\"18000\"/><p:to x=\"100000\" y=\"100000\"/></p:animScale>"
        }
        "spin_enter" -> {
            val rotId = nextId()
            val scaleId = nextId()
            "<p:animEffect transition=\"in\" filter=\"fade\"><p:cBhvr><p:cTn id=\"$mainId\" dur=\"$dur\"/>$tgt</p:cBhvr></p:animEffect>" +
                "<p:animRot by=\"21600000\"><p:cBhvr><p:cTn id=\"$rotId\" dur=\"$dur\" decel=\"100000\" fill=\"hold\"/>$tgt</p:cBhvr></p:animRot>" +
                "<p:animScale><p:cBhvr><p:cTn id=\"$scaleId\" dur=\"$dur\" fill=\"hold\"/>$tgt</p:cBhvr><p:from x=\"72000\" y=\"72000\"/><p:to x=\"100000\" y=\"100000\"/></p:animScale>"
        }
        "grow_turn_3d" -> {
            val rotId = nextId()
            val scaleId = nextId()
            "<p:animEffect transition=\"in\" filter=\"fade\"><p:cBhvr><p:cTn id=\"$mainId\" dur=\"$dur\"/>$tgt</p:cBhvr></p:animEffect>" +
                "<p:animRot by=\"2700000\"><p:cBhvr><p:cTn id=\"$rotId\" dur=\"$dur\" decel=\"100000\" fill=\"hold\"/>$tgt</p:cBhvr></p:animRot>" +
                "<p:animScale><p:cBhvr><p:cTn id=\"$scaleId\" dur=\"$dur\" decel=\"100000\" fill=\"hold\"/>$tgt</p:cBhvr><p:from x=\"68000\" y=\"68000\"/><p:to x=\"100000\" y=\"100000\"/></p:animScale>"
        }
        "wipe_glide" -> {
            val xId = nextId()
            "<p:animEffect transition=\"in\" filter=\"wipe(right)\"><p:cBhvr><p:cTn id=\"$mainId\" dur=\"$dur\"/>$tgt</p:cBhvr></p:animEffect>" +
                "<p:anim calcmode=\"lin\" valueType=\"num\"><p:cBhvr><p:cTn id=\"$xId\" dur=\"$dur\" decel=\"100000\" fill=\"hold\"/>$tgt<p:attrNameLst><p:attrName>ppt_x</p:attrName></p:attrNameLst></p:cBhvr>" +
                "<p:tavLst><p:tav tm=\"0\"><p:val><p:strVal val=\"#ppt_x-.05\"/></p:val></p:tav><p:tav tm=\"100000\"><p:val><p:strVal val=\"#ppt_x\"/></p:val></p:tav></p:tavLst></p:anim>"
        }
        "float_drift" -> {
            val yId = nextId()
            "<p:animEffect transition=\"in\" filter=\"fade\"><p:cBhvr><p:cTn id=\"$mainId\" dur=\"$dur\"/>$tgt</p:cBhvr></p:animEffect>" +
                "<p:anim calcmode=\"lin\" valueType=\"num\"><p:cBhvr><p:cTn id=\"$yId\" dur=\"$dur\" decel=\"100000\" fill=\"hold\"/>$tgt<p:attrNameLst><p:attrName>ppt_y</p:attrName></p:attrNameLst></p:cBhvr>" +
                "<p:tavLst><p:tav tm=\"0\"><p:val><p:strVal val=\"#ppt_y+.05\"/></p:val></p:tav><p:tav tm=\"100000\"><p:val><p:strVal val=\"#ppt_y\"/></p:val></p:tav></p:tavLst></p:anim>"
        }
        else -> { // fade_rise
            val yId = nextId()
            "<p:animEffect transition=\"in\" filter=\"fade\"><p:cBhvr><p:cTn id=\"$mainId\" dur=\"$dur\"/>$tgt</p:cBhvr></p:animEffect>" +
                "<p:anim calcmode=\"lin\" valueType=\"num\"><p:cBhvr><p:cTn id=\"$yId\" dur=\"$dur\" decel=\"100000\" fill=\"hold\"/>$tgt<p:attrNameLst><p:attrName>ppt_y</p:attrName></p:attrNameLst></p:cBhvr>" +
                "<p:tavLst><p:tav tm=\"0\"><p:val><p:strVal val=\"#ppt_y+.08\"/></p:val></p:tav><p:tav tm=\"100000\"><p:val><p:strVal val=\"#ppt_y\"/></p:val></p:tav></p:tavLst></p:anim>"
        }
    }

    private fun emphasisXml(id: Int, tgt: String, kind: String, dur: Int): String = when (kind) {
        "depth_grow" -> "<p:animScale><p:cBhvr><p:cTn id=\"$id\" dur=\"$dur\" autoRev=\"1\" fill=\"hold\"><p:stCondLst><p:cond delay=\"120\"/></p:stCondLst></p:cTn>$tgt</p:cBhvr><p:by x=\"104000\" y=\"104000\"/></p:animScale>"
        "gentle_spin_tilt" -> "<p:animRot by=\"21600000\"><p:cBhvr><p:cTn id=\"$id\" dur=\"$dur\" decel=\"60000\" fill=\"hold\"><p:stCondLst><p:cond delay=\"80\"/></p:stCondLst></p:cTn>$tgt</p:cBhvr></p:animRot>"
        "shimmer_pulse" -> "<p:anim calcmode=\"lin\" valueType=\"num\"><p:cBhvr><p:cTn id=\"$id\" dur=\"$dur\" autoRev=\"1\" fill=\"hold\"><p:stCondLst><p:cond delay=\"100\"/></p:stCondLst></p:cTn>$tgt<p:attrNameLst><p:attrName>style.opacity</p:attrName></p:attrNameLst></p:cBhvr>" +
            "<p:tavLst><p:tav tm=\"0\"><p:val><p:strVal val=\"1\"/></p:val></p:tav><p:tav tm=\"50000\"><p:val><p:strVal val=\"0.78\"/></p:val></p:tav><p:tav tm=\"100000\"><p:val><p:strVal val=\"1\"/></p:val></p:tav></p:tavLst></p:anim>"
        else -> ""
    }

    private fun motionPathXml(id: Int, tgt: String, kind: String, dur: Int): String {
        val path = when (kind) {
            "arc_orbit" -> "M 0 0 C 0.025 -0.018 0.05 0 0 0 E"
            "isometric_slide" -> "M -0.028 0.024 L 0 0 E"
            "vertical_float" -> "M 0 0.035 L 0 -0.008 L 0 0 E"
            "horizon_glide" -> "M -0.04 0 L 0 0 E"
            "diagonal_rise" -> "M 0.03 0.04 L 0 0 E"
            else -> "M 0 0.025 L 0 0 E"
        }
        return "<p:animMotion origin=\"layout\" path=\"$path\" pathEditMode=\"relative\"><p:cBhvr><p:cTn id=\"$id\" dur=\"$dur\" decel=\"100000\" fill=\"hold\"/>$tgt</p:cBhvr></p:animMotion>"
    }

    private fun exitXml(mainId: Int, nextId: () -> Int, tgt: String, kind: String, dur: Int): String = when (kind) {
        "zoom_out" -> {
            val scaleId = nextId()
            "<p:animEffect transition=\"out\" filter=\"fade\"><p:cBhvr><p:cTn id=\"$mainId\" dur=\"$dur\"/>$tgt</p:cBhvr></p:animEffect>" +
                "<p:animScale><p:cBhvr><p:cTn id=\"$scaleId\" dur=\"$dur\" accel=\"80000\"/>$tgt</p:cBhvr><p:from x=\"100000\" y=\"100000\"/><p:to x=\"72000\" y=\"72000\"/></p:animScale>"
        }
        "swivel_out" -> {
            val scaleId = nextId()
            "<p:animEffect transition=\"out\" filter=\"fade\"><p:cBhvr><p:cTn id=\"$mainId\" dur=\"$dur\"/>$tgt</p:cBhvr></p:animEffect>" +
                "<p:animScale><p:cBhvr><p:cTn id=\"$scaleId\" dur=\"$dur\"/>$tgt</p:cBhvr><p:from x=\"100000\" y=\"100000\"/><p:to x=\"10000\" y=\"98000\"/></p:animScale>"
        }
        else -> "<p:animEffect transition=\"out\" filter=\"fade\"><p:cBhvr><p:cTn id=\"$mainId\" dur=\"$dur\"/>$tgt</p:cBhvr></p:animEffect>"
    }
}

/**
 * Over 120 OOXML in-slide animation combinations spanning Entrance, Emphasis, Exit, and Motion Path,
 * including 3D-feeling spin, swivel, flip, zoomDepth, float, and orbit effects staggered in reading order.
 */
internal object SlideAnimations {

    private val entrances = listOf(
        Triple("fade_rise", 42, false),
        Triple("float_drift", 42, false),
        Triple("zoom_depth", 23, true),
        Triple("swivel_3d", 28, true),
        Triple("flip_3d", 56, true),
        Triple("spin_enter", 53, true),
        Triple("grow_turn_3d", 37, true),
        Triple("wipe_glide", 22, false)
    )

    private val emphases = listOf("none", "depth_grow", "shimmer_pulse", "gentle_spin_tilt")
    private val paths = listOf("direct", "vertical_float", "isometric_slide", "arc_orbit")
    private val durations = listOf(480, 560)

    val all: List<SlideAnimationCombo> = buildCatalog()
    private val byId = all.associateBy { it.id.lowercase(Locale.ROOT) }

    private fun buildCatalog(): List<SlideAnimationCombo> {
        val list = ArrayList<SlideAnimationCombo>()
        // Default signature baseline combo (presetID = 42, Rise/Fade)
        list += SlideAnimationCombo(
            id = "default_rise_fade",
            label = "Fade & Rise",
            category = AnimationCategory.ENTRANCE,
            entranceName = "fade_rise",
            presetId = 42,
            presetClass = "entr",
            presetSubtype = 0,
            durMs = 600,
            staggerMs = 180,
            emphasisKind = "none",
            pathKind = "direct",
            has3dFeel = false,
            previewEffect = "fade_rise"
        )
        // 8 * 4 * 4 = 128 rich Entrance + Emphasis + Path combos
        for ((eName, pId, is3d) in entrances) {
            for (emp in emphases) {
                for (pth in paths) {
                    val dur = durations[(eName.length + emp.length) % durations.size]
                    val stagger = if (is3d) 140 else 130
                    val cat = when {
                        pth != "direct" && emp == "none" -> AnimationCategory.MOTION_PATH
                        emp != "none" && eName == "fade_rise" -> AnimationCategory.EMPHASIS
                        else -> AnimationCategory.ENTRANCE
                    }
                    val pClass = if (cat == AnimationCategory.MOTION_PATH) "path" else "entr"
                    val preview = when {
                        eName == "swivel_3d" -> "swivel"
                        eName == "flip_3d" -> "flip"
                        eName == "zoom_depth" -> "zoom_depth"
                        eName == "spin_enter" || emp == "gentle_spin_tilt" -> "spin"
                        eName == "grow_turn_3d" -> "grow_turn"
                        pth == "arc_orbit" -> "orbit"
                        pth == "vertical_float" || eName == "float_drift" -> "float"
                        pth == "isometric_slide" -> "iso_slide"
                        else -> "fade_rise"
                    }
                    list += SlideAnimationCombo(
                        id = "${eName}_${emp}_$pth",
                        label = "$eName / $emp / $pth",
                        category = cat,
                        entranceName = eName,
                        presetId = if (pClass == "path") 0 else pId,
                        presetClass = pClass,
                        presetSubtype = if (eName == "wipe_glide") 2 else 0,
                        durMs = dur,
                        staggerMs = stagger,
                        emphasisKind = emp,
                        pathKind = pth,
                        has3dFeel = is3d || pth == "arc_orbit" || pth == "isometric_slide" || emp == "gentle_spin_tilt",
                        previewEffect = preview
                    )
                }
            }
        }
        // Dedicated Motion Paths & Exits (+16 = 145 total combos)
        val extraPaths = listOf(
            "orbit_loop" to "arc_orbit",
            "iso_approach" to "isometric_slide",
            "gentle_float" to "vertical_float",
            "horizon_sweep" to "horizon_glide",
            "diagonal_arrive" to "diagonal_rise",
            "drop_settle" to "drop_settle"
        )
        for ((id, pk) in extraPaths) {
            list += SlideAnimationCombo(
                id = "path_$id", label = "Path $id", category = AnimationCategory.MOTION_PATH,
                entranceName = "fade_rise", presetId = 0, presetClass = "path", presetSubtype = 0,
                durMs = 550, staggerMs = 140, emphasisKind = "none", pathKind = pk,
                has3dFeel = pk == "arc_orbit" || pk == "isometric_slide", previewEffect = pk
            )
        }
        val exits = listOf("fade_out", "zoom_out", "swivel_out", "sink_out", "wipe_out", "spin_out")
        for (ex in exits) {
            for (emp in listOf("none", "shimmer_pulse")) {
                list += SlideAnimationCombo(
                    id = "exit_${ex}_$emp", label = "Exit $ex", category = AnimationCategory.EXIT,
                    entranceName = ex, presetId = if (ex.contains("zoom")) 23 else 10,
                    presetClass = "exit", presetSubtype = 0, durMs = 480, staggerMs = 120,
                    emphasisKind = emp, pathKind = "direct",
                    has3dFeel = ex.contains("swivel") || ex.contains("spin") || ex.contains("zoom"),
                    previewEffect = ex
                )
            }
        }
        return list
    }

    fun selectForSlide(moodOrName: String?, hasExplicitMood: Boolean, slideIndex: Int): SlideAnimationCombo? {
        val mood = SlideCatalog.normalizeMotionMood(moodOrName)
        if (mood == "none") return null
        if (!hasExplicitMood && slideIndex == 1) {
            // Preserve presetID=42 Fade+Rise on slide 2 by default for baseline consistency
            return byId.getValue("default_rise_fade")
        }
        val matchExplicit = mood?.let { q ->
            when {
                q.contains("spin") -> all.firstOrNull { it.previewEffect == "spin" }
                q.contains("swivel") -> all.firstOrNull { it.previewEffect == "swivel" }
                q.contains("flip") -> all.firstOrNull { it.previewEffect == "flip" }
                q.contains("orbit") -> all.firstOrNull { it.previewEffect == "orbit" }
                q.contains("float") -> all.firstOrNull { it.previewEffect == "float" }
                q.contains("zoom") -> all.firstOrNull { it.previewEffect == "zoom_depth" }
                else -> null
            }
        }
        if (matchExplicit != null) return matchExplicit

        val candidatePool = when (mood) {
            "calm" -> all.filter { it.category == AnimationCategory.ENTRANCE && !it.has3dFeel }
            "cinematic" -> all.filter { it.has3dFeel && it.category != AnimationCategory.EXIT }
            "kinetic" -> all.filter { it.previewEffect in setOf("flip", "swivel", "grow_turn", "orbit") }
            "isometric" -> all.filter { it.previewEffect in setOf("iso_slide", "zoom_depth", "swivel") }
            "cyber", "tech" -> all.filter { it.previewEffect in setOf("swivel", "zoom_depth", "flip", "wipe_glide") }
            "editorial" -> all.filter { it.previewEffect in setOf("fade_rise", "float", "wipe_glide") }
            "luxury" -> all.filter { it.previewEffect in setOf("zoom_depth", "float", "grow_turn") }
            else -> all.filter { it.category != AnimationCategory.EXIT }
        }.ifEmpty { all }

        return candidatePool[Math.floorMod(slideIndex * 7 + (mood?.hashCode() ?: 0), candidatePool.size)]
    }

    /** Generates a complete valid OOXML `<p:timing>` tree staggering shapes in reading order and looping active 3D motion. */
    fun buildTimingXml(ids: List<Int>, combo: SlideAnimationCombo?, continuous3dIds: List<Int> = emptyList()): String {
        if ((ids.isEmpty() && continuous3dIds.isEmpty()) || combo == null) return ""
        var node = 3
        val nextId = { node++ }
        val cappedStepMs = if (ids.isEmpty()) 0 else minOf(combo.staggerMs, maxOf(70, 1400 / ids.size))
        val steps = ids.mapIndexed { i, spid ->
            combo.buildStepXml(spid, i, i * cappedStepMs, nextId, includeExitOnDemand = false)
        }.joinToString("")
        val motion3d = Slide3DLibrary.buildContinuousMotionXml(continuous3dIds, nextId)
        val wrapA = nextId()
        val wrapB = nextId()
        return "<p:timing><p:tnLst><p:par><p:cTn id=\"1\" dur=\"indefinite\" restart=\"never\" nodeType=\"tmRoot\"><p:childTnLst>" +
            "<p:seq concurrent=\"1\" nextAc=\"seek\"><p:cTn id=\"2\" dur=\"indefinite\" nodeType=\"mainSeq\"><p:childTnLst>" +
            "<p:par><p:cTn id=\"$wrapA\" fill=\"hold\"><p:stCondLst><p:cond delay=\"indefinite\"/><p:cond evt=\"onBegin\" delay=\"0\"><p:tn val=\"2\"/></p:cond></p:stCondLst><p:childTnLst>" +
            "<p:par><p:cTn id=\"$wrapB\" fill=\"hold\"><p:stCondLst><p:cond delay=\"0\"/></p:stCondLst><p:childTnLst>$steps$motion3d</p:childTnLst></p:cTn></p:par>" +
            "</p:childTnLst></p:cTn></p:par></p:childTnLst></p:cTn>" +
            "<p:prevCondLst><p:cond evt=\"onPrev\" delay=\"0\"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:prevCondLst>" +
            "<p:nextCondLst><p:cond evt=\"onNext\" delay=\"0\"><p:tgtEl><p:sldTgt/></p:tgtEl></p:cond></p:nextCondLst></p:seq>" +
            "</p:childTnLst></p:cTn></p:par></p:tnLst></p:timing>"
    }
}
