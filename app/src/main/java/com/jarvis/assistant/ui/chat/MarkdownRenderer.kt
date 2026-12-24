package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.LineBackgroundSpan
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisTypefaceSpan
import com.jarvis.assistant.util.ThemeManager

/**
 * Dependency-free markdown renderer for assistant replies, built to make an answer look typeset rather than printed.
 *
 * Spacing is real leading ([GapSpan], [ReadingRhythmSpan]) instead of inserted blank lines, so what the reader sees is
 * airy while what they copy stays clean. Rules under headings and `---` are drawn hairlines ([DividerSpan]) instead of
 * box-drawing characters that never line up. Inline code sits in a rounded chip that hugs the glyphs ([CodeChipSpan]),
 * and a fenced block is one slab with 16dp rounded corners and an accent edge ([CodeSlabSpan]).
 *
 * Every colour is taken from the active theme through [AnswerPalette] and [ThemeManager]: the semantic `{red:…}` tags
 * keep their hue but take their saturation and lightness from the theme, so nothing is a hardcoded ARGB constant.
 *
 * Supports: headings, bullets and numbered lists (nested), task lists, block quotes, horizontal rules, tables (aligned
 * when they fit, stacked as cards when they do not), links, **bold**, *italic*, ~~strikethrough~~, ==highlight==,
 * `inline code` and fenced code.
 */
object MarkdownRenderer {

    private val inline = Regex(
        """(\*\*[^*\n]+\*\*|(?<!\w)__[^_\n]+__(?!\w)|~~[^~\n]+~~|`[^`\n]+`|\[[^\]\n]+]\([^)\s]+\)|""" +
            """https?://[^\s<>()\]]*[^\s<>()\].,;:!?'"]|(?<![*\w])\*[^*\s][^*\n]*\*(?![*\w])|""" +
            """==[^=\n]+==|\{(?:red|green|blue|orange|purple|yellow|big|small):[^{}\n]+\})"""
    )
    // #55: Support headings h1..h6 (not just h1..h4).
    private val heading = Regex("""^\s{0,3}(#{1,6})\s+(.*)$""")
    private val rule = Regex("""^\s*([-*_])(\s*\1){2,}\s*$""")
    private val quote = Regex("""^\s*>\s?(.*)$""")
    private val task = Regex("""^(\s*)[-*+\u2022]\s+\[( |x|X)]\s+(.*)$""")
    private val bullet = Regex("""^(\s*)[-*+\u2022]\s+(.*)$""")
    private val numbered = Regex("""^(\s*)(\d{1,3})[.)]\s+(.*)$""")
    private val tableSeparator = Regex("""^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$""")

    private const val MAX_ALIGNED_TABLE_CHARS = 44
    private const val MAX_CELL_CHARS = 24

    /** Longer than this and inline code is left to wrap normally; a chip cannot break across lines. */
    private const val MAX_CHIP_CHARS = 48

    // Set for the duration of one render, which always happens on the main thread.
    private var accent2 = 0
    private var emph = 0
    private var variant = 0
    private var mutedColor = Color.GRAY
    private var successColor = Color.GREEN
    private var lightTheme = false

    private fun codeFillColor(): Int = ColorUtils.setAlphaComponent(mutedColor, if (lightTheme) 30 else 38)
    private fun chipFillColor(): Int = ColorUtils.setAlphaComponent(mutedColor, if (lightTheme) 36 else 46)
    private fun ruleLineColor(): Int = ColorUtils.setAlphaComponent(mutedColor, 96)
    private fun tableCellTint(): Int = ColorUtils.setAlphaComponent(mutedColor, 20)

    /**
     * A semantic hue (red for danger, orange and yellow for caution) kept recognisable while its saturation and
     * lightness follow the active theme, so it stays readable on light, dark and custom palettes alike.
     */
    private fun semantic(hueDeg: Float): Int = ColorUtils.HSLToColor(
        floatArrayOf(hueDeg, if (lightTheme) 0.74f else 0.82f, if (lightTheme) 0.36f else 0.66f)
    )

    private fun styledTagColor(tag: String, accent: Int): Int = when (tag) {
        "red" -> semantic(2f)
        "orange" -> semantic(28f)
        "yellow" -> semantic(46f)
        "green" -> successColor
        "blue" -> accent
        "purple" -> accent2
        else -> accent
    }

    fun render(source: String, density: Float): CharSequence =
        render(source, density, AnswerPalette.themed(defaultAccent()))

    fun render(source: String, density: Float, accent: Int): CharSequence =
        render(source, density, AnswerPalette.themed(accent))

    fun render(source: String, density: Float, palette: AnswerPalette.Palette): CharSequence {
        val accent = palette.accent
        accent2 = palette.accent2
        emph = palette.emphasis
        variant = palette.variant
        mutedColor = palette.muted
        successColor = palette.success
        lightTheme = try { ThemeManager.isCurrentThemeLight() } catch (_: Throwable) { false }

        if (isPlainSentence(source)) {
            val plain = SpannableStringBuilder(source.trimEnd())
            plain.setSpan(
                ReadingRhythmSpan(dp(MarkdownTypography.READING_LEADING_DP, density)),
                0, plain.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            return plain
        }

        val out = SpannableStringBuilder()
        val lines = source.replace("\r\n", "\n").split('\n')
        var previous: MarkdownTypography.Block? = null
        var blankLineBetween = false
        var pendingGapPx = 0
        var i = 0

        /** Starts a block, reserving the right amount of air above it. Returns where the block's text begins. */
        fun open(kind: MarkdownTypography.Block, headingLevel: Int = 0): Int {
            pendingGapPx = dp(MarkdownTypography.gapDp(kind, previous, blankLineBetween, headingLevel), density)
            if (out.isNotEmpty()) out.append('\n')
            blankLineBetween = false
            return out.length
        }

        /** Closes a block: the reserved air becomes real leading on its first line. */
        fun close(kind: MarkdownTypography.Block, start: Int) {
            if (pendingGapPx > 0 && out.length > start) {
                out.setSpan(GapSpan(pendingGapPx), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            pendingGapPx = 0
            previous = kind
        }

        while (i < lines.size) {
            val raw = lines[i]
            val trimmed = raw.trim()

            // Fenced code: collected whole so it can be drawn as one slab. An unclosed fence (still streaming) renders
            // what has arrived so far.
            if (trimmed.startsWith("```")) {
                val body = ArrayList<String>()
                var j = i + 1
                while (j < lines.size && !lines[j].trim().startsWith("```")) {
                    body += lines[j]
                    j++
                }
                i = if (j < lines.size) j + 1 else j
                if (body.isNotEmpty()) {
                    val s = open(MarkdownTypography.Block.CODE)
                    out.append(body.joinToString("\n").trimEnd())
                    val e = out.length
                    out.setSpan(JarvisTypefaceSpan(JarvisFonts.mono), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(RelativeSizeSpan(0.9f), s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(
                        LeadingMarginSpan.Standard(dp(16, density)),
                        s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    out.setSpan(
                        CodeSlabSpan(
                            fill = codeFillColor(),
                            rail = ColorUtils.setAlphaComponent(accent, 220),
                            railGlow = ColorUtils.setAlphaComponent(accent, 44),
                            railWidthPx = dp(3, density).toFloat(),
                            padVerticalPx = dp(9, density).toFloat(),
                            cornerRadiusPx = dp(16, density).toFloat(),
                            spanStart = s,
                            spanEnd = e
                        ),
                        s, e, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    close(MarkdownTypography.Block.CODE, s)
                }
                continue
            }

            if (trimmed.isEmpty()) {
                if (out.isNotEmpty()) blankLineBetween = true
                i++
                continue
            }

            // Table: a header row, a separator row, then body rows.
            if (trimmed.startsWith("|") && i + 1 < lines.size &&
                tableSeparator.matches(lines[i + 1]) && lines[i + 1].contains('-')
            ) {
                val rows = ArrayList<List<String>>()
                rows += cells(trimmed)
                var j = i + 2
                while (j < lines.size && lines[j].trim().startsWith("|")) {
                    rows += cells(lines[j].trim())
                    j++
                }
                val s = open(MarkdownTypography.Block.TABLE)
                renderTable(out, rows, density, accent)
                close(MarkdownTypography.Block.TABLE, s)
                i = j
                continue
            }

            val h = heading.find(raw)
            if (h != null) {
                val level = h.groupValues[1].length
                val s = open(MarkdownTypography.Block.HEADING, level)
                appendInline(out, h.groupValues[2], accent)
                val textEnd = out.length
                // D118: Zero letter-spacing when heading contains Devanagari so conjuncts/matras never break.
                val hasDevanagari = h.groupValues[2].any { it.code in 0x0900..0x097F }
                out.setSpan(
                    FaceSpan(JarvisFonts.displaySemibold, if (hasDevanagari) 0f else MarkdownTypography.headingTracking(level)),
                    s, textEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                out.setSpan(StyleSpan(Typeface.BOLD), s, textEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(
                    RelativeSizeSpan(MarkdownTypography.headingScale(level)),
                    s, textEnd, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                close(MarkdownTypography.Block.HEADING, s)
                i++
                continue
            }

            if (rule.matches(raw)) {
                val s = open(MarkdownTypography.Block.RULE)
                appendDivider(
                    out = out,
                    density = density,
                    color = ruleLineColor(),
                    thicknessDp = 1f,
                    widthFraction = 1f,
                    heightScale = 0.6f,
                    onNewLine = false
                )
                close(MarkdownTypography.Block.RULE, s)
                i++
                continue
            }

            val q = quote.find(raw)
            if (q != null) {
                val s = open(MarkdownTypography.Block.QUOTE)
                appendInline(out, q.groupValues[1], accent)
                out.setSpan(StyleSpan(Typeface.ITALIC), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(ForegroundColorSpan(mutedColor), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(
                    BarSpan(ColorUtils.setAlphaComponent(accent2, 210), dp(4, density), dp(13, density)),
                    s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                close(MarkdownTypography.Block.QUOTE, s)
                i++
                continue
            }

            val t = task.find(raw)
            if (t != null) {
                val lv = MarkdownTypography.nestingLevel(t.groupValues[1])
                val s = open(MarkdownTypography.Block.TASK)
                val done = t.groupValues[2].isNotBlank()
                out.append(if (done) "\u2611  " else "\u2610  ")
                out.setSpan(
                    ForegroundColorSpan(if (done) successColor else accent),
                    s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                val textStart = out.length
                appendInline(out, t.groupValues[3], accent)
                if (done) {
                    out.setSpan(ForegroundColorSpan(mutedColor), textStart, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                out.setSpan(
                    LeadingMarginSpan.Standard(
                        dp(MarkdownTypography.listIndentDp(lv), density),
                        dp(MarkdownTypography.taskHangingDp(lv), density)
                    ),
                    s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                close(MarkdownTypography.Block.TASK, s)
                i++
                continue
            }

            val b = bullet.find(raw)
            if (b != null) {
                val lv = MarkdownTypography.nestingLevel(b.groupValues[1])
                val s = open(MarkdownTypography.Block.LIST)
                out.append(when (lv) { 0 -> "\u2022  "; 1 -> "\u25E6  "; else -> "\u25AA  " })
                out.setSpan(
                    ForegroundColorSpan(if (lv % 2 == 0) accent else accent2),
                    s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                out.setSpan(StyleSpan(Typeface.BOLD), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                appendInline(out, b.groupValues[2], accent)
                out.setSpan(
                    LeadingMarginSpan.Standard(
                        dp(MarkdownTypography.listIndentDp(lv), density),
                        dp(MarkdownTypography.listHangingDp(lv), density)
                    ),
                    s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                close(MarkdownTypography.Block.LIST, s)
                i++
                continue
            }

            val n = numbered.find(raw)
            if (n != null) {
                val lv = MarkdownTypography.nestingLevel(n.groupValues[1])
                val s = open(MarkdownTypography.Block.LIST)
                out.append(n.groupValues[2]).append(".  ")
                out.setSpan(ForegroundColorSpan(accent2), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(
                    FaceSpan(JarvisFonts.monoMedium, 0f),
                    s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                appendInline(out, n.groupValues[3], accent)
                out.setSpan(
                    LeadingMarginSpan.Standard(
                        dp(MarkdownTypography.listIndentDp(lv), density),
                        dp(MarkdownTypography.numberHangingDp(lv), density)
                    ),
                    s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                close(MarkdownTypography.Block.LIST, s)
                i++
                continue
            }

            val s = open(MarkdownTypography.Block.PARAGRAPH)
            appendInline(out, raw.trimEnd(), accent)
            close(MarkdownTypography.Block.PARAGRAPH, s)
            i++
        }

        if (out.isNotEmpty()) {
            out.setSpan(
                ReadingRhythmSpan(dp(MarkdownTypography.READING_LEADING_DP, density)),
                0, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return out
    }

    /** Lets the links in a rendered reply be tapped while the text stays selectable and scrolling never triggers taps (#44). */
    fun attachLinkTouch(view: TextView) {
        val touchSlop = android.view.ViewConfiguration.get(view.context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var moved = false
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && (kotlin.math.abs(event.x - downX) > touchSlop || kotlin.math.abs(event.y - downY) > touchSlop)) {
                        moved = true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val tv = v as TextView
                    val text = tv.text as? Spanned
                    val layout = tv.layout
                    if (!moved && text != null && layout != null && tv.selectionStart == tv.selectionEnd) {
                        val x = event.x.toInt() - tv.totalPaddingLeft + tv.scrollX
                        val y = event.y.toInt() - tv.totalPaddingTop + tv.scrollY
                        if (y >= 0 && y < layout.height) {
                            val line = layout.getLineForVertical(y)
                            if (x >= layout.getLineLeft(line) && x <= layout.getLineRight(line)) {
                                val off = layout.getOffsetForHorizontal(line, x.toFloat())
                                text.getSpans(off, off, ClickableSpan::class.java).firstOrNull()?.onClick(tv)
                            }
                        }
                    }
                }
            }
            false
        }
    }

    /** True when the text has no markdown worth parsing, so it can be shown exactly as it arrived. */
    private fun isPlainSentence(source: String): Boolean {
        if (source.contains('\n')) return false
        if (source.contains("http")) return false
        return source.none {
            it == '*' || it == '`' || it == '#' || it == '-' || it == '+' || it == '\u2022' || it == '>' ||
                it == '[' || it == '~' || it == '|' || it == '_' || it == '{' || it == '=' || it.isDigit()
        }
    }

    /**
     * Appends a drawn hairline on its own line. The line holds one invisible space so the layout gives it a row to
     * live in; [DividerSpan] paints across the full width of that row.
     */
    private fun appendDivider(
        out: SpannableStringBuilder,
        density: Float,
        color: Int,
        thicknessDp: Float,
        widthFraction: Float,
        heightScale: Float,
        onNewLine: Boolean = true
    ) {
        if (onNewLine) out.append('\n')
        val s = out.length
        out.append('\u00A0')
        out.setSpan(RelativeSizeSpan(heightScale), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        out.setSpan(ForegroundColorSpan(Color.TRANSPARENT), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        out.setSpan(
            DividerSpan(color, thicknessDp * density, widthFraction),
            s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )
    }

    private fun dp(v: Int, density: Float): Int = (v * density).toInt()

    private fun defaultAccent(): Int = try {
        ThemeManager.getThemeAccentColor()
    } catch (_: Throwable) {
        ColorUtils.HSLToColor(floatArrayOf(192f, 0.9f, 0.55f))
    }

    private fun cells(row: String): List<String> {
        var r = row.trim()
        if (r.startsWith("|")) r = r.substring(1)
        if (r.endsWith("|")) r = r.dropLast(1)
        return r.split('|').map { it.trim() }
    }

    private fun plain(s: String): String = s
        .replace(Regex("""\{(?:red|green|blue|orange|purple|yellow|big|small):([^{}]*)\}"""), "$1")
        .replace(Regex("""\*\*|__|~~|==|`"""), "")
        .replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1")

    private fun renderTable(out: SpannableStringBuilder, rows: List<List<String>>, density: Float, accent: Int) {
        if (rows.isEmpty()) return
        val cols = rows.maxOf { it.size }
        val header = rows.first() + List(cols - rows.first().size) { "" }
        val body = rows.drop(1).map { it + List(cols - it.size) { "" } }
        // #53: Never silently truncate cells over MAX_CELL_CHARS — stack rows instead so every name/URL stays readable.
        val hasWideCell = (listOf(header) + body).any { r -> r.any { plain(it).length > MAX_CELL_CHARS } }
        val widths = IntArray(cols) { c ->
            minOf(MAX_CELL_CHARS, (listOf(header) + body).maxOf { plain(it[c]).length }.coerceAtLeast(1))
        }
        val total = widths.sum() + 3 * (cols - 1)

        fun fit(s: String, w: Int): String = plain(s).padEnd(w)

        if (!hasWideCell && total <= MAX_ALIGNED_TABLE_CHARS) {
            fun line(cells: List<String>, bold: Boolean, first: Boolean) {
                if (!first) out.append('\n')
                val s = out.length
                out.append(cells.indices.joinToString("   ") { fit(cells[it], widths[it]) }.trimEnd())
                out.setSpan(JarvisTypefaceSpan(JarvisFonts.mono), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(RelativeSizeSpan(0.86f), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(BackgroundColorSpan(tableCellTint()), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (bold) {
                    out.setSpan(StyleSpan(Typeface.BOLD), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(ForegroundColorSpan(accent), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            line(header, bold = true, first = true)
            appendDivider(
                out = out,
                density = density,
                color = ColorUtils.setAlphaComponent(accent, 150),
                thicknessDp = 1.5f,
                widthFraction = 1f,
                heightScale = 0.45f
            )
            body.forEach { line(it, bold = false, first = false) }
        } else {
            body.forEachIndexed { idx, row ->
                if (idx > 0) out.append('\n')
                val s = out.length
                // #54: Include the first column header label too, and show "-" instead of hiding blank values.
                val firstLabel = plain(header[0]).trim()
                if (firstLabel.isNotEmpty()) {
                    out.append(firstLabel).append(": ")
                    out.setSpan(StyleSpan(Typeface.BOLD), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(ForegroundColorSpan(mutedColor), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                val vs = out.length
                appendInline(out, row[0].ifBlank { "-" }, accent)
                out.setSpan(StyleSpan(Typeface.BOLD), vs, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(ForegroundColorSpan(accent), vs, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (idx > 0) {
                    out.setSpan(GapSpan(dp(8, density)), s, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                for (c in 1 until cols) {
                    out.append('\n')
                    val ls = out.length
                    out.append(plain(header[c]).ifBlank { "\u2022" }).append(": ")
                    out.setSpan(StyleSpan(Typeface.BOLD), ls, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    out.setSpan(ForegroundColorSpan(mutedColor), ls, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    appendInline(out, row[c].ifBlank { "-" }, accent)
                    out.setSpan(
                        LeadingMarginSpan.Standard(dp(12, density), dp(12, density)),
                        ls, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
            }
        }
    }

    private fun appendInline(out: SpannableStringBuilder, text: String, accent: Int) {
        var last = 0
        for (m in inline.findAll(text)) {
            out.append(text, last, m.range.first)
            val tok = m.value
            val start = out.length
            when {
                tok.startsWith("**") || tok.startsWith("__") -> {
                    out.append(tok.substring(2, tok.length - 2))
                    out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (emph != 0) {
                        out.setSpan(ForegroundColorSpan(emph), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                tok.startsWith("==") -> {
                    out.append(tok.substring(2, tok.length - 2))
                    out.setSpan(
                        BackgroundColorSpan(ColorUtils.setAlphaComponent(accent, 64)),
                        start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                tok.startsWith("{") -> {
                    val colon = tok.indexOf(':')
                    val tag = tok.substring(1, colon)
                    out.append(tok.substring(colon + 1, tok.length - 1))
                    when (tag) {
                        "big" -> {
                            out.setSpan(RelativeSizeSpan(1.3f), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                        "small" -> out.setSpan(RelativeSizeSpan(0.8f), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        else -> {
                            out.setSpan(
                                ForegroundColorSpan(styledTagColor(tag, accent)),
                                start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                            )
                            out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                }
                tok.startsWith("~~") -> {
                    out.append(tok.substring(2, tok.length - 2))
                    out.setSpan(StrikethroughSpan(), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                tok.startsWith("`") -> {
                    val code = tok.substring(1, tok.length - 1)
                    out.append(code)
                    val ink = if (accent2 != 0) accent2 else accent
                    if (code.length <= MAX_CHIP_CHARS) {
                        out.setSpan(
                            CodeChipSpan(chipFillColor(), ink, JarvisFonts.mono),
                            start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                        )
                    } else {
                        out.setSpan(JarvisTypefaceSpan(JarvisFonts.mono), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        out.setSpan(BackgroundColorSpan(codeFillColor()), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        out.setSpan(RelativeSizeSpan(0.92f), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                        out.setSpan(ForegroundColorSpan(ink), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                tok.startsWith("[") -> {
                    val close = tok.indexOf("](")
                    out.append(tok.substring(1, close))
                    out.setSpan(
                        LinkSpan(tok.substring(close + 2, tok.length - 1), accent),
                        start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                tok.startsWith("http") -> {
                    out.append(tok)
                    out.setSpan(LinkSpan(tok, accent), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                else -> {
                    out.append(tok.substring(1, tok.length - 1))
                    out.setSpan(StyleSpan(Typeface.ITALIC), start, out.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            last = m.range.last + 1
        }
        out.append(text, last, text.length)
    }

    /** A typeface plus optional tracking, applied without needing API 28's TypefaceSpan(Typeface). */
    private class FaceSpan(private val face: Typeface, private val trackingEm: Float) : MetricAffectingSpan() {
        private fun apply(tp: TextPaint) {
            tp.typeface = face
            if (trackingEm != 0f) tp.letterSpacing = trackingEm
        }

        override fun updateDrawState(tp: TextPaint) = apply(tp)
        override fun updateMeasureState(tp: TextPaint) = apply(tp)
    }

    /**
     * Air above a block, added as leading on its first line instead of as an empty line of text, so the answer reads
     * open on screen and stays tidy when it is copied.
     */
    private class GapSpan(private val topPx: Int) : LineHeightSpan {
        override fun chooseHeight(
            text: CharSequence,
            start: Int,
            end: Int,
            spanstartv: Int,
            lineHeight: Int,
            fm: Paint.FontMetricsInt
        ) {
            val spanStart = (text as? Spanned)?.getSpanStart(this) ?: start
            if (start <= spanStart) {
                fm.ascent -= topPx
                fm.top -= topPx
            }
        }
    }

    /** A little extra leading on every line, which is what makes a long answer comfortable to read. */
    private class ReadingRhythmSpan(private val extraPx: Int) : LineHeightSpan {
        override fun chooseHeight(
            text: CharSequence,
            start: Int,
            end: Int,
            spanstartv: Int,
            lineHeight: Int,
            fm: Paint.FontMetricsInt
        ) {
            fm.descent += extraPx
            fm.bottom += extraPx
        }
    }

    /** A drawn hairline that fills its own line, used under headings and for horizontal rules. */
    private class DividerSpan(
        private val color: Int,
        private val thicknessPx: Float,
        private val widthFraction: Float
    ) : LineBackgroundSpan {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun drawBackground(
            canvas: Canvas,
            p: Paint,
            left: Int,
            right: Int,
            top: Int,
            baseline: Int,
            bottom: Int,
            text: CharSequence,
            start: Int,
            end: Int,
            lnum: Int
        ) {
            paint.color = color
            paint.style = Paint.Style.FILL
            val cy = (top + bottom) / 2f
            val half = thicknessPx / 2f
            val w = (right - left) * widthFraction.coerceIn(0.05f, 1f)
            canvas.drawRoundRect(
                left.toFloat(), cy - half, left + w, cy + half, half, half, paint
            )
        }
    }

    /**
     * One continuous slab behind a fenced code block: a soft full-bleed tint spanning every line with a bright accent
     * rail down the left edge, fading into a glow so the block reads as an editorial insert, not a box.
     *
     * [LineBackgroundSpan] paints one line at a time, so the 16dp rounding is applied per line segment: the first
     * line rounds only its top corners, the last line only its bottom corners (a one-line block rounds all four),
     * and middle lines stay square so the segments join into one slab with no seams or notches. The fill is drawn
     * as that rounded path, and the glow and rail are clipped to the same path, so neither can poke a square
     * corner past the slab's rounded ends.
     */
    private class CodeSlabSpan(
        private val fill: Int,
        private val rail: Int,
        private val railGlow: Int,
        private val railWidthPx: Float,
        private val padVerticalPx: Float,
        private val cornerRadiusPx: Float,
        private val spanStart: Int,
        private val spanEnd: Int
    ) : LineBackgroundSpan {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val path = Path()

        override fun drawBackground(
            canvas: Canvas,
            p: Paint,
            left: Int,
            right: Int,
            top: Int,
            baseline: Int,
            bottom: Int,
            text: CharSequence,
            start: Int,
            end: Int,
            lnum: Int
        ) {
            val isFirst = start <= spanStart
            val isLast = end >= spanEnd
            val t = if (isFirst) top - padVerticalPx else top.toFloat()
            val b = if (isLast) bottom + padVerticalPx else bottom.toFloat()
            val topRadius = if (isFirst) cornerRadiusPx else 0f
            val bottomRadius = if (isLast) cornerRadiusPx else 0f

            rect.set(left.toFloat(), t, right.toFloat(), b)
            path.reset()
            path.addRoundRect(
                rect,
                floatArrayOf(
                    topRadius, topRadius, topRadius, topRadius,
                    bottomRadius, bottomRadius, bottomRadius, bottomRadius
                ),
                Path.Direction.CW
            )

            paint.style = Paint.Style.FILL
            paint.color = fill
            canvas.drawPath(path, paint)

            // Clip the edge accents to the slab outline so the glow and rail follow
            // the rounded corners instead of overpainting them square.
            canvas.save()
            canvas.clipPath(path)

            paint.color = railGlow
            rect.set(left.toFloat(), t, left + railWidthPx * 4f, b)
            canvas.drawRect(rect, paint)

            paint.color = rail
            rect.set(left.toFloat(), t, left + railWidthPx, b)
            canvas.drawRect(rect, paint)

            canvas.restore()
        }
    }

    /** A full pill around `inline code`, drawn with the glyphs so the shape never runs past the text. */
    private class CodeChipSpan(
        private val fill: Int,
        private val ink: Int,
        private val face: Typeface
    ) : ReplacementSpan() {
        private val chip = Paint(Paint.ANTI_ALIAS_FLAG)
        private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val rect = RectF()
        private var padPx = 0f
        private var radiusPx = 0f

        private fun measurePaint(p: Paint): TextPaint {
            val tp = TextPaint(p)
            tp.typeface = face
            tp.textSize = p.textSize * 0.92f
            padPx = p.textSize * 0.24f
            radiusPx = p.textSize * 0.30f
            return tp
        }

        override fun getSize(
            paint: Paint,
            text: CharSequence,
            start: Int,
            end: Int,
            fm: Paint.FontMetricsInt?
        ): Int {
            val tp = measurePaint(paint)
            if (fm != null) {
                val m = tp.fontMetricsInt
                fm.ascent = m.ascent
                fm.top = m.top
                fm.descent = m.descent
                fm.bottom = m.bottom
            }
            return (tp.measureText(text, start, end) + padPx * 2f).toInt()
        }

        override fun draw(
            canvas: Canvas,
            text: CharSequence,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint
        ) {
            val tp = measurePaint(paint)
            val w = tp.measureText(text, start, end)
            val m = tp.fontMetricsInt
            chip.style = Paint.Style.FILL
            chip.color = fill
            rect.set(
                x,
                y + m.ascent - padPx * 0.30f,
                x + w + padPx * 2f,
                y + m.descent + padPx * 0.30f
            )
            val r = (rect.height()) / 2f
            canvas.drawRoundRect(rect, r, r, chip)
            outline.strokeWidth = Math.max(1f, padPx * 0.16f)
            outline.color = ColorUtils.setAlphaComponent(ink, 70)
            canvas.drawRoundRect(rect, r, r, outline)
            tp.color = ink
            canvas.drawText(text, start, end, x + padPx, y.toFloat(), tp)
        }
    }

    private class LinkSpan(private val url: String, private val color: Int) : ClickableSpan() {
        override fun onClick(widget: View) {
            val uri = try { Uri.parse(url) } catch (_: Exception) { return }
            if (uri.scheme != "http" && uri.scheme != "https") return
            val ctx: Context = widget.context
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
            }
        }

        override fun updateDrawState(ds: TextPaint) {
            ds.color = color
            ds.isUnderlineText = true
        }
    }

    /** The rounded accent bar down the side of a block quote. */
    private class BarSpan(
        private val color: Int,
        private val barPx: Int,
        private val gapPx: Int
    ) : LeadingMarginSpan {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        override fun getLeadingMargin(first: Boolean): Int = barPx + gapPx

        override fun drawLeadingMargin(
            c: Canvas,
            p: Paint,
            x: Int,
            dir: Int,
            top: Int,
            baseline: Int,
            bottom: Int,
            text: CharSequence,
            start: Int,
            end: Int,
            first: Boolean,
            layout: Layout
        ) {
            paint.style = Paint.Style.FILL
            paint.color = color
            val r = barPx / 2f
            val x1 = x.toFloat()
            val x2 = (x + dir * barPx).toFloat()
            rect.set(minOf(x1, x2), top.toFloat(), maxOf(x1, x2), bottom.toFloat())
            c.drawRoundRect(rect, r, r, paint)
        }
    }
}
