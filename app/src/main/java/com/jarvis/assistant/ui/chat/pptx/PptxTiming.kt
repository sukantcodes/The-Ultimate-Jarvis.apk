package com.jarvis.assistant.ui.chat.pptx

import org.w3c.dom.Element

/** One animation effect on one shape (or on some paragraphs of it). */
internal class Effect(
    val shape: String, val kind: String, val preset: Int, val subtype: Int, val start: Long, val duration: Long,
    val firstParagraph: Int?, val lastParagraph: Int?, val path: String?, val scale: Double?, val rotate: Double?,
    val loop: Boolean = false, val autoReverse: Boolean = false
) {
    fun json(): String = "{\"s\":\"${safe(shape)}\",\"c\":\"$kind\",\"p\":$preset,\"t\":$subtype,\"d\":$start,\"u\":$duration" +
        (firstParagraph?.let { ",\"a\":$it,\"b\":${lastParagraph ?: it}" } ?: "") +
        (path?.let { ",\"path\":\"${safe(it)}\"" } ?: "") +
        (scale?.let { ",\"scale\":${fmt(it)}" } ?: "") +
        (rotate?.let { ",\"rot\":${fmt(it)}" } ?: "") +
        (if (loop) ",\"loop\":true" else "") +
        (if (autoReverse) ",\"rev\":true" else "") + "}"

    private fun safe(v: String) = v.filter { it.isLetterOrDigit() || it in " .-,_" }
}

/** Effects that play together after one tap; [auto] steps start by themselves when the slide appears. */
internal class Step(val auto: Boolean, val effects: List<Effect>) {
    fun json(): String = "{\"auto\":$auto,\"fx\":[${effects.joinToString(",") { it.json() }}]}"
}

internal class Transition(val type: String, val direction: String, val duration: Long, val advanceAfter: Long?) {
    fun json(): String = "{\"type\":\"${type.filter { it.isLetterOrDigit() || it == '_' }}\",\"dir\":\"${direction.filter { it.isLetterOrDigit() }}\",\"dur\":$duration" +
        (advanceAfter?.let { ",\"adv\":$it" } ?: "") + "}"
}

internal object PptxTiming {
    fun transition(slide: Element): Transition? {
        // Prefer p14/p15/p159 inside mc:Choice when present so modern transitions play instead of flat fallbacks.
        val t = slide.child("transition") ?: slide.first("transition") ?: return null
        val effect = t.kids().firstOrNull { it.tag != "sndAc" && it.tag != "extLst" }
        val duration = t.num("dur") ?: when (t.at("spd")) { "slow" -> 950L; "med" -> 700L; else -> 500L }
        val rawTag = effect?.tag ?: "cut"
        val resolvedType = when (rawTag) {
            "prstTrans" -> effect?.at("prst") ?: "fade"
            "prism" -> if (effect?.at("isInverted") == "1") "box" else "cube"
            "pull" -> "uncover"
            else -> rawTag
        }
        val direction = effect?.at("dir")
            ?: effect?.at("orient")
            ?: when {
                effect?.at("invX") == "1" -> "r"
                effect?.at("invY") == "1" -> "d"
                else -> ""
            }
        return Transition(resolvedType, direction, duration.coerceIn(100, 5000), t.num("advTm"))
    }

    fun steps(slide: Element): List<Step> {
        val timing = slide.child("timing") ?: return emptyList()
        val main = timing.deep("cTn").firstOrNull { it.at("nodeType") == "mainSeq" } ?: return emptyList()
        val groups = main.child("childTnLst")?.children("par").orEmpty()
        return groups.mapNotNull { par ->
            val outer = par.child("cTn") ?: return@mapNotNull null
            val conditions = outer.child("stCondLst")?.children("cond").orEmpty()
            val auto = conditions.none { it.at("delay") == "indefinite" } || conditions.any { it.at("evt") == "onBegin" }
            val effects = ArrayList<Effect>()
            for (cluster in outer.child("childTnLst")?.children("par").orEmpty()) {
                val node = cluster.child("cTn") ?: continue
                val base = delay(node)
                for (inner in node.child("childTnLst")?.children("par").orEmpty()) {
                    inner.child("cTn")?.let { c -> effect(c, base + delay(c))?.let { effects += it } }
                }
            }
            if (effects.isEmpty()) null else Step(auto, effects)
        }
    }

    private fun delay(cTn: Element): Long = cTn.child("stCondLst")?.child("cond")?.num("delay") ?: 0L

    private fun effect(cTn: Element, start: Long): Effect? {
        val target = cTn.first("spTgt") ?: return null
        val kind = cTn.at("presetClass") ?: if (cTn.first("animMotion") != null) "path" else "entr"
        val range = target.first("pRg")
        val childCtns = cTn.deep("cTn")
        val duration = childCtns.mapNotNull { it.num("dur") }.filter { it > 1 }.maxOrNull() ?: 500L
        val loop = childCtns.any { it.at("repeatCount") == "indefinite" } || cTn.at("repeatCount") == "indefinite"
        val autoRev = childCtns.any { it.at("autoRev") == "1" } || cTn.at("autoRev") == "1"
        val scale = cTn.first("animScale")?.let { s -> (s.child("by") ?: s.child("to"))?.num("x")?.let { it / 100000.0 } }
        val rotate = cTn.first("animRot")?.num("by")?.let { it / 60000.0 }
        return Effect(
            target.at("spid").orEmpty(), kind, cTn.num("presetID")?.toInt() ?: 10, cTn.num("presetSubtype")?.toInt() ?: 0,
            start.coerceIn(0, 60_000), duration.coerceIn(1, 20_000),
            range?.num("st")?.toInt(), range?.num("end")?.toInt(),
            cTn.first("animMotion")?.at("path"), scale, rotate, loop, autoRev
        )
    }
}
