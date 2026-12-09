package com.jarvis.assistant.ui.studyboard.coding

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jarvis.assistant.ui.chat.CodeSyntaxHighlighter

/**
 * The native read-only editor JARVIS writes into while it teaches.
 *
 * Performance note (this app targets low-RAM devices): the lesson's code is syntax-highlighted
 * exactly ONCE in [setLesson], and progressive typing is then rendered by showing a prefix of that
 * cached spannable in [revealTo]. Nothing is re-highlighted per character, so revealing is O(1) span
 * reuse instead of a full regex pass per frame. Highlighting the complete program up front is also
 * more correct than highlighting half-typed code, which would flicker on unterminated strings.
 *
 * Colours come from [CodeSyntaxHighlighter.themePalette], which derives from the active JARVIS theme,
 * so the editor stays synchronized with the user's palette (no hardcoded hex values).
 */
class LiveCodeEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val palette = CodeSyntaxHighlighter.themePalette(context)

    private val verticalScroll = ScrollView(context).apply {
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_NEVER
        isVerticalScrollBarEnabled = false
    }
    private val horizontalScroll = HorizontalScrollView(context).apply {
        overScrollMode = View.OVER_SCROLL_NEVER
        isHorizontalScrollBarEnabled = false
    }
    private val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    private val gutter = TextView(context).apply {
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, CODE_TEXT_SP)
        setTextColor(palette.commentColor)
        setLineSpacing(0f, LINE_SPACING_MULT)
        includeFontPadding = false
        textAlignment = TEXT_ALIGNMENT_VIEW_END
    }

    private val codeText = TextView(context).apply {
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, CODE_TEXT_SP)
        setTextColor(palette.defaultTextColor)
        setLineSpacing(0f, LINE_SPACING_MULT)
        includeFontPadding = false
        setHorizontallyScrolling(true)
    }

    /** The whole lesson program, highlighted once. */
    private var highlighted: CharSequence = ""
    private var revealed = 0
    private var lastLineCount = -1

    /** When true the view keeps the newest line in sight as code is written. */
    var followCaret: Boolean = true

    // ---- caret blink (no leaks: posted on this view, removed on detach) ----
    private var caretOn = true
    private val caretBlink = object : Runnable {
        override fun run() {
            caretOn = !caretOn
            renderCurrent()
            postDelayed(this, CARET_BLINK_MS)
        }
    }

    init {
        setBackgroundColor(palette.bgColor)
        val pad = dp(12)
        gutter.setPadding(pad, pad, dp(10), pad)
        codeText.setPadding(dp(10), pad, pad, pad)

        row.addView(gutter, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        row.addView(codeText, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        horizontalScroll.addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        verticalScroll.addView(horizontalScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(verticalScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /**
     * Load the complete program for the lesson and reset the reveal to zero.
     * [language] is passed straight to the existing highlighter (python, java, kotlin, js, html...).
     */
    fun setLesson(language: String, fullCode: String) {
        highlighted = CodeSyntaxHighlighter.highlight(fullCode, language, palette)
        revealed = 0
        lastLineCount = -1
        renderCurrent()
    }

    /** Show the first [charCount] characters of the lesson. Safe to call every frame. */
    fun revealTo(charCount: Int) {
        val clamped = charCount.coerceIn(0, highlighted.length)
        if (clamped == revealed) return
        revealed = clamped
        renderCurrent()
        if (followCaret) scrollToCaret()
    }

    /** Reveal the whole program at once (used when the student skips the typing animation). */
    fun revealAll() = revealTo(highlighted.length)

    fun startCaret() {
        removeCallbacks(caretBlink)
        caretOn = true
        postDelayed(caretBlink, CARET_BLINK_MS)
    }

    fun stopCaret() {
        removeCallbacks(caretBlink)
        caretOn = false
        renderCurrent()
    }

    private fun renderCurrent() {
        val prefix = if (highlighted.isEmpty()) "" else highlighted.subSequence(0, revealed)
        val out = SpannableStringBuilder(prefix)
        if (caretOn) out.append(CARET)
        codeText.text = out
        updateGutter(prefix)
    }

    private fun updateGutter(prefix: CharSequence) {
        var lines = 1
        for (i in prefix.indices) if (prefix[i] == '\n') lines++
        if (lines == lastLineCount) return
        lastLineCount = lines
        val sb = StringBuilder(lines * 3)
        for (n in 1..lines) {
            sb.append(n)
            if (n != lines) sb.append('\n')
        }
        gutter.text = sb
    }

    private fun scrollToCaret() {
        post {
            val layout = codeText.layout ?: return@post
            val line = (lastLineCount - 1).coerceAtLeast(0)
            if (line >= layout.lineCount) return@post
            val y = layout.getLineBottom(line) + codeText.paddingTop
            val target = (y - verticalScroll.height + dp(24)).coerceAtLeast(0)
            if (target > verticalScroll.scrollY) verticalScroll.smoothScrollTo(0, target)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(caretBlink)
        super.onDetachedFromWindow()
    }

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val CODE_TEXT_SP = 13.5f
        const val LINE_SPACING_MULT = 1.25f
        const val CARET_BLINK_MS = 520L
        const val CARET = "\u258F"
    }
}
