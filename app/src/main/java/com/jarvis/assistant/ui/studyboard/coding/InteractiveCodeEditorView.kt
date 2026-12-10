package com.jarvis.assistant.ui.studyboard.coding

import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jarvis.assistant.study.coding.CodeIndenter
import com.jarvis.assistant.ui.chat.CodeSyntaxHighlighter

/**
 * The editor the STUDENT types in during a challenge.
 *
 * Deliberately a separate view from [LiveCodeEditorView]: that one is a read-only surface JARVIS
 * writes into, this one is editable and must never have the student's text replaced without their
 * action. [setStarterCode] is therefore only applied when the editor is untouched or explicitly reset.
 *
 * Highlighting is debounced (180 ms after typing stops) instead of running on every keystroke, which
 * keeps typing smooth on low-RAM devices. Re-highlighting preserves the caret position so the student
 * never loses their place.
 */
class InteractiveCodeEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val palette = CodeSyntaxHighlighter.themePalette(context)
    private val handler = Handler(Looper.getMainLooper())

    private val verticalScroll = ScrollView(context).apply {
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_NEVER
    }
    private val horizontalScroll = HorizontalScrollView(context).apply {
        overScrollMode = View.OVER_SCROLL_NEVER
    }
    private val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }

    private val gutter = TextView(context).apply {
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, CODE_TEXT_SP)
        setTextColor(palette.commentColor)
        setLineSpacing(0f, LINE_SPACING_MULT)
        includeFontPadding = false
        gravity = Gravity.END
    }

    private val input = EditText(context).apply {
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, CODE_TEXT_SP)
        setTextColor(palette.defaultTextColor)
        setLineSpacing(0f, LINE_SPACING_MULT)
        includeFontPadding = false
        background = null
        gravity = Gravity.TOP or Gravity.START
        setHorizontallyScrolling(true)
        isSingleLine = false
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }

    private var language: String = "Python"
    private var suppress = false
    private var lastLineCount = -1

    /** True once the student has typed anything, so JARVIS never silently overwrites their work. */
    var studentEdited: Boolean = false
        private set

    /** Called after the student stops typing, for live analysis (Phase 7). */
    var onCodeSettled: ((String) -> Unit)? = null

    private val settle = Runnable {
        rehighlight()
        onCodeSettled?.invoke(code)
    }

    val code: String get() = input.text?.toString().orEmpty()

    init {
        setBackgroundColor(palette.bgColor)
        val pad = dp(12)
        gutter.setPadding(pad, pad, dp(10), pad)
        input.setPadding(dp(10), pad, pad, pad)

        row.addView(gutter, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        row.addView(input, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        horizontalScroll.addView(row, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        verticalScroll.addView(horizontalScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(verticalScroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        input.addTextChangedListener(object : TextWatcher {
            private var autoIndentAt = -1
            private var autoIndent = ""

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppress || s == null) return
                // A single newline was just typed. The pure indenter expects the text before that
                // newline/caret, so do not pass the fresh empty line as the "current" line.
                if (count == 1 && before == 0 && s.getOrNull(start) == '\n') {
                    val indent = CodeIndenter.nextIndent(s.substring(0, start), language)
                    if (indent.isNotEmpty()) {
                        autoIndentAt = start + 1
                        autoIndent = indent
                    }
                }
            }

            override fun afterTextChanged(s: Editable?) {
                if (suppress || s == null) return
                studentEdited = true
                if (autoIndentAt >= 0) {
                    val at = autoIndentAt
                    val indent = autoIndent
                    autoIndentAt = -1
                    autoIndent = ""
                    suppress = true
                    s.insert(at, indent)
                    suppress = false
                }
                updateGutter(s)
                handler.removeCallbacks(settle)
                handler.postDelayed(settle, SETTLE_MS)
            }
        })
    }

    /** Set the challenge language (drives highlighting and indent width). */
    fun setLanguage(lang: String) {
        language = lang
        rehighlight()
    }

    /**
     * Load starter code. Refuses to clobber the student's work unless [force] is true (the Reset
     * button), honouring "the user's code must never be automatically replaced".
     */
    fun setStarterCode(starter: String, force: Boolean = false) {
        if (studentEdited && !force) return
        suppress = true
        input.setText(starter)
        suppress = false
        studentEdited = false
        input.setSelection(input.text?.length ?: 0)
        updateGutter(input.text)
        rehighlight()
    }

    /** Reset to the starter code at the student's request. */
    fun reset(starter: String) = setStarterCode(starter, force = true)

    private fun rehighlight() {
        val text = input.text ?: return
        if (text.isEmpty()) return
        val caret = input.selectionStart
        val highlighted = CodeSyntaxHighlighter.highlight(text.toString(), language, palette)
        suppress = true
        input.setText(withIssueMarks(highlighted, text.toString()))
        suppress = false
        val safe = caret.coerceIn(0, input.text?.length ?: 0)
        input.setSelection(safe)
    }

    private var issueLines: Set<Int> = emptySet()

    /** Highlights the given 1-based lines as problem lines (live error highlighting). */
    fun setIssueLines(lines: Set<Int>) {
        if (lines == issueLines) return
        issueLines = lines
        rehighlight()
    }

    private fun withIssueMarks(highlighted: CharSequence, plain: String): CharSequence {
        if (issueLines.isEmpty()) return highlighted
        val out = android.text.SpannableStringBuilder(highlighted)
        val tint = androidx.core.graphics.ColorUtils.setAlphaComponent(
            com.jarvis.assistant.ui.studyboard.StudyTheme.palette(context).error, 70
        )
        var lineNo = 1
        var start = 0
        while (start <= plain.length) {
            var end = plain.indexOf('\n', start)
            if (end < 0) end = plain.length
            if (lineNo in issueLines && end > start) {
                out.setSpan(android.text.style.BackgroundColorSpan(tint), start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (end >= plain.length) break
            start = end + 1
            lineNo++
        }
        return out
    }

    private fun updateGutter(s: CharSequence?) {
        val text = s ?: ""
        var lines = 1
        for (i in text.indices) if (text[i] == '\n') lines++
        if (lines == lastLineCount) return
        lastLineCount = lines
        val sb = StringBuilder(lines * 3)
        for (n in 1..lines) {
            sb.append(n)
            if (n != lines) sb.append('\n')
        }
        gutter.text = sb
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(settle)
        super.onDetachedFromWindow()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private companion object {
        const val CODE_TEXT_SP = 13.5f
        const val LINE_SPACING_MULT = 1.25f
        const val SETTLE_MS = 180L
    }
}
