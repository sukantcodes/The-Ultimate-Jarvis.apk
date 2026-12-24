package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Color
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import androidx.core.graphics.ColorUtils
import java.util.regex.Pattern

object CodeSyntaxHighlighter {

    data class Palette(
        val bgColor: Int,
        val defaultTextColor: Int,
        val keywordColor: Int,
        val functionColor: Int,
        val stringColor: Int,
        val numberColor: Int,
        val commentColor: Int,
        val typeColor: Int
    )

    enum class Theme(
        val displayName: String,
        val bgColor: Int,
        val defaultTextColor: Int,
        val keywordColor: Int,
        val functionColor: Int,
        val stringColor: Int,
        val numberColor: Int,
        val commentColor: Int,
        val typeColor: Int
    ) {
        CYBER_DARK(
            displayName = "Cyber Dark+",
            bgColor = Color.parseColor("#0A0C14"),
            defaultTextColor = Color.parseColor("#E0E6ED"),
            keywordColor = Color.parseColor("#00E5FF"),
            functionColor = Color.parseColor("#FFD700"),
            stringColor = Color.parseColor("#00E676"),
            numberColor = Color.parseColor("#FF9100"),
            commentColor = Color.parseColor("#99B0BC"), // D112: >= 4.5:1 contrast on #0A0C14
            typeColor = Color.parseColor("#B388FF")
        ),
        DRACULA(
            displayName = "Dracula",
            bgColor = Color.parseColor("#282A36"),
            defaultTextColor = Color.parseColor("#F8F8F2"),
            keywordColor = Color.parseColor("#FF79C6"),
            functionColor = Color.parseColor("#50FA7B"),
            stringColor = Color.parseColor("#F1FA8C"),
            numberColor = Color.parseColor("#BD93F9"),
            commentColor = Color.parseColor("#8F9FC9"), // D112: >= 4.5:1 contrast on #282A36
            typeColor = Color.parseColor("#8BE9FD")
        ),
        MONOKAI(
            displayName = "Monokai Neon",
            bgColor = Color.parseColor("#272822"),
            defaultTextColor = Color.parseColor("#F8F8F2"),
            keywordColor = Color.parseColor("#F92672"),
            functionColor = Color.parseColor("#A6E22E"),
            stringColor = Color.parseColor("#E6DB74"),
            numberColor = Color.parseColor("#AE81FF"),
            commentColor = Color.parseColor("#A8A38E"), // D112: >= 4.5:1 contrast on #272822
            typeColor = Color.parseColor("#66D9EF")
        );

        fun toPalette(): Palette = Palette(
            bgColor = bgColor,
            defaultTextColor = defaultTextColor,
            keywordColor = keywordColor,
            functionColor = functionColor,
            stringColor = stringColor,
            numberColor = numberColor,
            commentColor = commentColor,
            typeColor = typeColor
        )
    }

    /**
     * Derives a rich dark-glass code palette synchronized with the active JARVIS theme so code cards
     * always harmonize with the user's palette while remaining crisp and high-contrast.
     */
    fun themePalette(context: Context): Palette {
        val base = ChatThemeColors.opaqueThemeBase(context)
        val bg = ColorUtils.blendARGB(base, Color.rgb(10, 14, 24), 0.84f)
        val accent = brightOnDark(ChatThemeColors.accent(context))
        val secondary = brightOnDark(ChatThemeColors.secondary(context))
        val fn = shiftHue(accent, 48f)
        val str = shiftHue(accent, 130f)
        val num = shiftHue(secondary, 65f)
        return Palette(
            bgColor = bg,
            defaultTextColor = Color.rgb(232, 238, 245),
            keywordColor = accent,
            functionColor = fn,
            stringColor = str,
            numberColor = num,
            commentColor = ColorUtils.blendARGB(Color.rgb(148, 163, 184), accent, 0.14f),
            typeColor = secondary
        )
    }

    private fun brightOnDark(color: Int): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[1] = hsl[1].coerceAtLeast(0.55f)
        hsl[2] = hsl[2].coerceIn(0.62f, 0.78f)
        return ColorUtils.setAlphaComponent(ColorUtils.HSLToColor(hsl), 255)
    }

    private fun shiftHue(color: Int, degrees: Float): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)
        hsl[0] = (hsl[0] + degrees) % 360f
        hsl[1] = hsl[1].coerceIn(0.55f, 0.88f)
        hsl[2] = 0.70f
        return ColorUtils.setAlphaComponent(ColorUtils.HSLToColor(hsl), 255)
    }

    // Common syntax patterns
    private val PATTERN_STRING = Pattern.compile("(\"(?:\\\\\"|[^\"])*\"|'(?:\\\\'|[^'])*'|`[^`]*`)")
    private val PATTERN_NUMBER = Pattern.compile("\\b(\\d+\\.\\d+|0x[0-9a-fA-F]+|\\d+L?|\\d+f?)\\b")

    // Keywords
    private val PATTERN_KOTLIN_KEYWORDS = Pattern.compile(
        "\\b(package|import|fun|val|var|class|interface|object|enum|sealed|data|override|private|public|protected|internal|return|if|else|when|for|while|do|try|catch|finally|throw|this|super|is|in|as|null|true|false)\\b"
    )
    private val PATTERN_PYTHON_KEYWORDS = Pattern.compile(
        "\\b(def|class|return|if|elif|else|for|while|try|except|finally|import|from|as|with|yield|lambda|in|not|and|or|is|None|True|False|async|await|pass|break|continue)\\b"
    )
    private val PATTERN_JS_KEYWORDS = Pattern.compile(
        "\\b(function|const|let|var|return|if|else|for|while|do|switch|case|break|continue|try|catch|finally|throw|class|extends|import|export|default|from|new|this|super|async|await|typeof|instanceof|null|undefined|true|false)\\b"
    )
    private val PATTERN_SHELL_KEYWORDS = Pattern.compile(
        "\\b(echo|cd|ls|mkdir|rm|cp|mv|cat|grep|find|sed|awk|chmod|chown|sudo|curl|wget|git|npm|yarn|npx|node|python|python3|pip|docker|exit|source|export|alias)\\b"
    )

    // Comments
    private val PATTERN_SLASH_COMMENT = Pattern.compile("(//.*|/\\*[\\s\\S]*?\\*/)")
    private val PATTERN_HASH_COMMENT = Pattern.compile("(#.*)")
    private val PATTERN_XML_COMMENT = Pattern.compile("(<!--[\\s\\S]*?-->)")

    // Types & Functions
    private val PATTERN_TYPE = Pattern.compile("\\b([A-Z][a-zA-Z0-9_]*)\\b")
    private val PATTERN_FUNCTION = Pattern.compile("\\b([a-zA-Z_][a-zA-Z0-9_]*)(?=\\s*\\()")

    // HTML / XML
    private val PATTERN_XML_TAG = Pattern.compile("(<[a-zA-Z0-9_:-]+|</[a-zA-Z0-9_:-]+|/?>)")
    private val PATTERN_XML_ATTR = Pattern.compile("\\b([a-zA-Z0-9_:-]+)(?=\\s*=)")

    fun highlight(code: String, language: String, theme: Theme = Theme.CYBER_DARK): CharSequence =
        highlight(code, language, theme.toPalette())

    fun highlight(code: String, language: String, palette: Palette): CharSequence {
        if (code.isBlank()) return code

        val lang = language.lowercase().substringBefore(':').trim()
        val ssb = SpannableStringBuilder(code)

        ssb.setSpan(
            ForegroundColorSpan(palette.defaultTextColor),
            0, ssb.length,
            Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        when (lang) {
            "html", "xml", "svg" -> highlightHtml(ssb, palette)
            "python", "py" -> highlightPython(ssb, palette)
            "js", "javascript", "ts", "typescript", "jsx", "tsx" -> highlightJs(ssb, palette)
            "bash", "sh", "terminal", "zsh", "shell" -> highlightShell(ssb, palette)
            "json" -> highlightJson(ssb, palette)
            else -> highlightKotlin(ssb, palette)
        }

        return ssb
    }

    private fun highlightKotlin(ssb: SpannableStringBuilder, theme: Palette) {
        applyRegex(ssb, PATTERN_TYPE, theme.typeColor)
        applyRegex(ssb, PATTERN_FUNCTION, theme.functionColor)
        applyRegex(ssb, PATTERN_KOTLIN_KEYWORDS, theme.keywordColor)
        applyRegex(ssb, PATTERN_NUMBER, theme.numberColor)
        applyRegex(ssb, PATTERN_STRING, theme.stringColor)
        applyRegex(ssb, PATTERN_SLASH_COMMENT, theme.commentColor)
    }

    private fun highlightPython(ssb: SpannableStringBuilder, theme: Palette) {
        applyRegex(ssb, PATTERN_TYPE, theme.typeColor)
        applyRegex(ssb, PATTERN_FUNCTION, theme.functionColor)
        applyRegex(ssb, PATTERN_PYTHON_KEYWORDS, theme.keywordColor)
        applyRegex(ssb, PATTERN_NUMBER, theme.numberColor)
        applyRegex(ssb, PATTERN_STRING, theme.stringColor)
        applyRegex(ssb, PATTERN_HASH_COMMENT, theme.commentColor)
    }

    private fun highlightJs(ssb: SpannableStringBuilder, theme: Palette) {
        applyRegex(ssb, PATTERN_TYPE, theme.typeColor)
        applyRegex(ssb, PATTERN_FUNCTION, theme.functionColor)
        applyRegex(ssb, PATTERN_JS_KEYWORDS, theme.keywordColor)
        applyRegex(ssb, PATTERN_NUMBER, theme.numberColor)
        applyRegex(ssb, PATTERN_STRING, theme.stringColor)
        applyRegex(ssb, PATTERN_SLASH_COMMENT, theme.commentColor)
    }

    private fun highlightShell(ssb: SpannableStringBuilder, theme: Palette) {
        applyRegex(ssb, PATTERN_SHELL_KEYWORDS, theme.keywordColor)
        applyRegex(ssb, PATTERN_NUMBER, theme.numberColor)
        applyRegex(ssb, PATTERN_STRING, theme.stringColor)
        applyRegex(ssb, PATTERN_HASH_COMMENT, theme.commentColor)
    }

    private fun highlightHtml(ssb: SpannableStringBuilder, theme: Palette) {
        applyRegex(ssb, PATTERN_XML_TAG, theme.keywordColor)
        applyRegex(ssb, PATTERN_XML_ATTR, theme.typeColor)
        applyRegex(ssb, PATTERN_STRING, theme.stringColor)
        applyRegex(ssb, PATTERN_XML_COMMENT, theme.commentColor)
    }

    private fun highlightJson(ssb: SpannableStringBuilder, theme: Palette) {
        applyRegex(ssb, PATTERN_NUMBER, theme.numberColor)
        applyRegex(ssb, PATTERN_STRING, theme.stringColor)
    }

    private fun applyRegex(ssb: SpannableStringBuilder, pattern: Pattern, color: Int) {
        val matcher = pattern.matcher(ssb)
        while (matcher.find()) {
            val start = matcher.start()
            val end = matcher.end()
            ssb.setSpan(
                ForegroundColorSpan(color),
                start, end,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }
}
