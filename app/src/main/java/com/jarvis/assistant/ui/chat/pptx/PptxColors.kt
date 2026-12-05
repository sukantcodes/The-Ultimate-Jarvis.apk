package com.jarvis.assistant.ui.chat.pptx

import org.w3c.dom.Element
import java.util.Locale

internal class Rgba(val r: Int, val g: Int, val b: Int, val a: Double = 1.0) {
    fun css(): String = if (a >= 0.999) String.format(Locale.US, "#%02x%02x%02x", r, g, b)
    else String.format(Locale.US, "rgba(%d,%d,%d,%.3f)", r, g, b, a)

    companion object {
        fun of(hex: String): Rgba {
            val n = hex.takeIf { it.length == 6 }?.toIntOrNull(16) ?: 0
            return Rgba(n shr 16 and 255, n shr 8 and 255, n and 255)
        }
    }
}

/** Theme colour scheme plus the slide master's colour map. */
internal class PptxTheme(theme: Element?, private val colorMap: Element?) {
    private val scheme = HashMap<String, String>()
    val majorFont: String
    val minorFont: String
    val fillStyles: List<Element>

    init {
        theme?.first("clrScheme")?.kids()?.forEach { slot ->
            val c = slot.kids().firstOrNull() ?: return@forEach
            val hex = if (c.tag == "sysClr") c.at("lastClr") else c.at("val")
            if (hex != null) scheme[slot.tag] = hex
        }
        majorFont = theme?.first("majorFont")?.child("latin")?.at("typeface").orEmpty().ifBlank { "Calibri" }
        minorFont = theme?.first("minorFont")?.child("latin")?.at("typeface").orEmpty().ifBlank { "Calibri" }
        fillStyles = theme?.first("fillStyleLst")?.kids().orEmpty()
    }

    fun schemeHex(name: String): String {
        val mapped = colorMap?.at(name) ?: when (name) {
            "bg1" -> "lt1"; "tx1" -> "dk1"; "bg2" -> "lt2"; "tx2" -> "dk2"
            else -> name
        }
        return scheme[mapped] ?: when (mapped) {
            "lt1" -> "FFFFFF"; "dk1" -> "000000"; "lt2" -> "EEECE1"; "dk2" -> "1F497D"
            else -> "4F81BD"
        }
    }

    /** The colour held by [holder] (its first colour child), with modifiers applied. */
    fun color(holder: Element?, placeholder: Rgba? = null): Rgba? {
        val c = holder?.kids()?.firstOrNull { it.tag in COLOR_TAGS } ?: return null
        var base: Rgba = when (c.tag) {
            "srgbClr" -> Rgba.of(c.at("val").orEmpty())
            "sysClr" -> Rgba.of(c.at("lastClr").orEmpty())
            "schemeClr" -> if (c.at("val") == "phClr") placeholder ?: Rgba.of(schemeHex("accent1")) else Rgba.of(schemeHex(c.at("val").orEmpty()))
            "prstClr" -> Rgba.of(PRESET[c.at("val")] ?: "808080")
            "scrgbClr" -> Rgba(percent(c.at("r")), percent(c.at("g")), percent(c.at("b")))
            else -> hslToRgb((c.num("hue") ?: 0) / 60000.0, (c.num("sat") ?: 0) / 100000.0, (c.num("lum") ?: 0) / 100000.0)
        }
        for (m in c.kids()) {
            val v = (m.num("val") ?: continue) / 100000.0
            base = when (m.tag) {
                "alpha" -> Rgba(base.r, base.g, base.b, v.coerceIn(0.0, 1.0))
                "shade" -> Rgba(clamp(base.r * v), clamp(base.g * v), clamp(base.b * v), base.a)
                "tint" -> Rgba(clamp(255 - (255 - base.r) * v), clamp(255 - (255 - base.g) * v), clamp(255 - (255 - base.b) * v), base.a)
                "lumMod" -> luminance(base) { it * v }
                "lumOff" -> luminance(base) { it + v }
                else -> base
            }
        }
        return base
    }

    private fun percent(v: String?): Int = clamp((v?.toDoubleOrNull() ?: 0.0) / 100000.0 * 255)
    private fun clamp(v: Double): Int = v.toInt().coerceIn(0, 255)

    private fun luminance(c: Rgba, change: (Double) -> Double): Rgba {
        val r = c.r / 255.0
        val g = c.g / 255.0
        val b = c.b / 255.0
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val l = (max + min) / 2
        val d = max - min
        val s = if (d == 0.0) 0.0 else d / (1 - Math.abs(2 * l - 1))
        val h = when {
            d == 0.0 -> 0.0
            max == r -> 60 * (((g - b) / d) % 6)
            max == g -> 60 * ((b - r) / d + 2)
            else -> 60 * ((r - g) / d + 4)
        }
        val out = hslToRgb(if (h < 0) h + 360 else h, s, change(l).coerceIn(0.0, 1.0))
        return Rgba(out.r, out.g, out.b, c.a)
    }

    private fun hslToRgb(h: Double, s: Double, l: Double): Rgba {
        val chroma = (1 - Math.abs(2 * l - 1)) * s
        val x = chroma * (1 - Math.abs((h / 60) % 2 - 1))
        val m = l - chroma / 2
        val (r, g, b) = when {
            h < 60 -> Triple(chroma, x, 0.0)
            h < 120 -> Triple(x, chroma, 0.0)
            h < 180 -> Triple(0.0, chroma, x)
            h < 240 -> Triple(0.0, x, chroma)
            h < 300 -> Triple(x, 0.0, chroma)
            else -> Triple(chroma, 0.0, x)
        }
        return Rgba(clamp((r + m) * 255 + 0.5), clamp((g + m) * 255 + 0.5), clamp((b + m) * 255 + 0.5))
    }

    private companion object {
        val COLOR_TAGS = setOf("srgbClr", "schemeClr", "sysClr", "prstClr", "scrgbClr", "hslClr")
        val PRESET = mapOf(
            "black" to "000000", "white" to "FFFFFF", "red" to "FF0000", "green" to "008000", "blue" to "0000FF",
            "yellow" to "FFFF00", "gray" to "808080", "grey" to "808080", "orange" to "FFA500", "purple" to "800080"
        )
    }
}
