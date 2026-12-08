package com.jarvis.assistant.tools.files

/** The faces a layout may ask for; each output maps them to real fonts. */
internal enum class Face(val serif: Boolean, val bold: Boolean, val italic: Boolean, val mono: Boolean = false) {
    SANS(false, false, false), SANS_B(false, true, false), SANS_I(false, false, true), SANS_BI(false, true, true),
    SERIF(true, false, false), SERIF_B(true, true, false), SERIF_I(true, false, true), SERIF_BI(true, true, true),
    MONO(false, false, false, true);

    fun with(moreBold: Boolean, moreItalic: Boolean): Face =
        if (mono) this else entries.first { !it.mono && it.serif == serif && it.bold == (bold || moreBold) && it.italic == (italic || moreItalic) }
}

internal class Run(val text: String, val face: Face, val color: String, val url: String? = null)

/** One drawing instruction. Coordinates are points measured from the top-left corner of the page. */
internal sealed class Op {
    class Rect(val x: Double, val y: Double, val w: Double, val h: Double, val color: String) : Op()
    class Stroke(val x: Double, val y: Double, val w: Double, val h: Double, val color: String, val width: Double, val dashed: Boolean) : Op()
    class Shape(val points: List<Pair<Double, Double>>, val color: String) : Op()
    /** Runs drawn one after another from [x] on the baseline [y]. */
    class Text(val x: Double, val y: Double, val size: Double, val runs: List<Run>, val spacing: Double = 0.0) : Op()
    /** The picture fills the box; whatever does not fit is cropped equally from both sides. */
    class Picture(val source: String, val x: Double, val y: Double, val w: Double, val h: Double) : Op()
    class Link(val x: Double, val y: Double, val w: Double, val h: Double, val url: String?, val page: Int = -1) : Op()
    class Watermark(val text: String, val color: String) : Op()
}

internal fun interface Measure { fun width(text: String, face: Face, size: Double): Double }
