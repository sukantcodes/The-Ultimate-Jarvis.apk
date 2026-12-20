package com.jarvis.assistant.ui.chat.dynamic

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.google.gson.JsonObject
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.chat.AnswerPalette
import com.jarvis.assistant.ui.chat.DrawerAwareHorizontalScrollView
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.GlassMotion
import com.jarvis.assistant.ui.chat.StreamFade
import com.jarvis.assistant.ui.chat.CodeSyntaxHighlighter
import com.jarvis.assistant.ui.chat.MarkdownRenderer
import com.jarvis.assistant.ui.chat.dynamic.DynamicResponseParser.arrObjs
import com.jarvis.assistant.ui.chat.dynamic.DynamicResponseParser.asText
import com.jarvis.assistant.ui.chat.dynamic.DynamicResponseParser.bool
import com.jarvis.assistant.ui.chat.dynamic.DynamicResponseParser.num
import com.jarvis.assistant.ui.chat.dynamic.DynamicResponseParser.obj
import com.jarvis.assistant.ui.chat.dynamic.DynamicResponseParser.str
import com.jarvis.assistant.ui.chat.dynamic.DynamicResponseParser.strArr
import com.jarvis.assistant.ui.chat.dynamic.DynamicResponseParser.strings
import com.jarvis.assistant.ui.chat.dynamic.DynamicResponseParser.text
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.Executors

/**
 * Native View renderer for the Dynamic Response UI Engine. No WebView, no HTML/JS execution:
 * every block is built from validated data into JARVIS glass cards. Unknown/unsafe content falls
 * back to selectable markdown text. Interactive state is keyed by response+block id and survives rebind.
 */
object DynamicResponseBinder {
    private val imgLoader = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "dyn-img").apply { isDaemon = true }
    }
    private val md = object {
        fun render(src: String, ctx: Context, pal: AnswerPalette.Palette): CharSequence =
            try { MarkdownRenderer.render(src, ctx.resources.displayMetrics.density, pal) } catch (_: Throwable) { src }
    }

    // ------------------------------------------------------------------
    // Premium type system — the app's own bundled families, cached once
    // per process. Each role is a distinct voice: display (Space Grotesk)
    // for titles/numbers, sans (Inter) for UI/body, serif (Newsreader) for
    // editorial reading text, mono (JetBrains Mono) for code/data, round
    // (Sora) for friendly conversational copy, hud (Orbitron) for labels.
    // ------------------------------------------------------------------
    private class Fonts(private val ctx: Context) {
        private fun f(res: Int, fb: Typeface?): Typeface = try { ResourcesCompat.getFont(ctx, res) ?: fb ?: Typeface.DEFAULT } catch (_: Throwable) { fb ?: Typeface.DEFAULT }
        private val d = Typeface.DEFAULT
        val display = f(R.font.jarvis_display, d)
        val displayMed = f(R.font.jarvis_display_medium, d)
        val displaySemi = f(R.font.jarvis_display_semibold, d)
        val displayBold = f(R.font.jarvis_display_bold, d)
        val sans = f(R.font.jarvis_sans, d)
        val sansMed = f(R.font.jarvis_sans_medium, d)
        val sansSemi = f(R.font.jarvis_sans_semibold, d)
        val sansBold = f(R.font.jarvis_sans_bold, Typeface.create(d, Typeface.BOLD))
        val serif = f(R.font.jarvis_serif, d)
        val serifMed = f(R.font.jarvis_serif_medium, d)
        val serifSemi = f(R.font.jarvis_serif_semibold, d)
        val mono = f(R.font.jarvis_mono, Typeface.MONOSPACE)
        val monoMed = f(R.font.jarvis_mono_medium, Typeface.MONOSPACE)
        val round = f(R.font.jarvis_round, d)
        val roundMed = f(R.font.jarvis_round_medium, d)
        val roundSemi = f(R.font.jarvis_round_semibold, d)
        val hud = f(R.font.jarvis_hud, d)
        val hudBold = f(R.font.jarvis_hud_bold, Typeface.create(d, Typeface.BOLD))
    }
    @Volatile private var fontsCache: Fonts? = null
    private fun fonts(ctx: Context): Fonts = fontsCache ?: synchronized(this) {
        fontsCache ?: Fonts(ctx.applicationContext).also { fontsCache = it }
    }

    /**
     * Streaming is re-bound on every token batch. Rebuilding every card from
     * scratch each time caused the visible glitch: full-height jumps, lost
     * scroll/radios, image reloads. Instead, when the block set is unchanged
     * and the new data is a prefix-extension of what is on screen, keep the
     * existing views. Interactive state (quiz/flashcards/checklist) lives in
     * these views, so preserving them also preserves the user's place.
     * A finished (non-streaming) bind always rebuilds once, cleanly.
     */
    private class LiveState {
        var responseId: String = ""
        var fingerprint: String = ""
        var streaming: Boolean = false
    }
    private val liveStates = Collections.synchronizedMap(WeakHashMap<View, LiveState>())

    private fun fingerprintOf(response: DynamicResponse): String {
        val sb = StringBuilder()
        for (b in response.blocks) {
            sb.append(b.id).append(':').append(b.type).append(':')
            sb.append(b.data.toString().length).append(':')
            sb.append(b.data.toString().takeLast(24)).append('|')
        }
        sb.append('#').append(response.citations.size)
        return sb.toString()
    }

    fun bind(container: LinearLayout, response: DynamicResponse?, streaming: Boolean, palette: AnswerPalette.Palette, onAction: ((String, JsonObject) -> Unit)? = null) {
        if (response == null) {
            container.removeAllViews(); container.visibility = View.GONE
            liveStates.remove(container); return
        }
        val fp = fingerprintOf(response)
        val prev = liveStates[container]
        if (streaming && prev != null && prev.responseId == response.responseId && prev.streaming) {
            // Same live turn: only rebuild when a block identity/type appears
            // or an earlier block actually changed content (not just grew).
            val grewOnly = fp.startsWith(prev.fingerprint) || prev.fingerprint.startsWith(fp)
            if (grewOnly && response.blocks.size >= container.childCount - 1) {
                // Cheap path: append any genuinely new blocks, refresh nothing else.
                // Count the blocks that are really on screen by their tag: the container can also hold
                // a citation strip (and other chrome), so the child index is not the block index.
                val rendered = ArrayList<String>(container.childCount)
                for (i in 0 until container.childCount) {
                    val t = container.getChildAt(i).tag as? String
                    if (t != null && t.startsWith("dyn:")) rendered.add(t)
                }
                var added = false
                for ((idx, block) in response.blocks.withIndex()) {
                    val blockTag = "dyn:${response.responseId}:${block.id}"
                    if (blockTag in rendered) continue
                    val ctx = container.context
                    val chrome = Chrome(ctx, palette, streaming)
                    val card = safeBlock(ctx, block, chrome, palette, response, onAction)
                    card?.let {
                        it.tag = blockTag
                        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        lp.topMargin = if (idx == 0) 0 else chrome.dp(12)
                        lp.bottomMargin = chrome.dp(2)
                        container.addView(it, lp); added = true
                        if (GlassMotion.animationsOn(it)) {
                            it.alpha = 0f
                            it.translationY = chrome.dp(10).toFloat()
                            it.animate().alpha(1f).translationY(0f)
                                .setDuration(380L)
                                .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f))
                                .start()
                        }
                    }
                }
                container.visibility = View.VISIBLE
                if (added || prev.fingerprint != fp) {
                    liveStates[container] = LiveState().apply { responseId = response.responseId; fingerprint = fp; this.streaming = true }
                }
                return
            }
        }
        container.removeAllViews()
        container.visibility = View.VISIBLE
        val ctx = container.context
        val chrome = Chrome(ctx, palette, streaming)
        // Live state shown by Gemini star + volumetric fog + composer rim.
        for ((idx, block) in response.blocks.withIndex()) {
            val card = safeBlock(ctx, block, chrome, palette, response, onAction)
            card?.let {
                it.tag = "dyn:${response.responseId}:${block.id}"
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.topMargin = chrome.dp(12)
                lp.bottomMargin = chrome.dp(2)
                container.addView(it, lp)
            }
        }
        if (response.citations.isNotEmpty() && response.blocks.none { it.type == "citation_source" }) {
            container.addView(sourceStrip(ctx, chrome, response.citations.take(8)))
        }
        liveStates[container] = LiveState().apply {
            responseId = response.responseId; fingerprint = fp; this.streaming = streaming
        }
    }

    private fun safeBlock(ctx: Context, b: DynamicBlock, c: Chrome, pal: AnswerPalette.Palette, resp: DynamicResponse, onAction: ((String, JsonObject) -> Unit)?): View? = try {
        renderBlock(ctx, b, c, pal, resp, onAction)
    } catch (_: Throwable) {
        // Never let one malformed block crash the row: readable fallback only.
        b.fallbackText?.let { t -> bodyText(ctx, c, t) } ?: run {
            val d = b.data
            val t = d.text("fallback","content","text","body","summary") ?: d.str("title")
            if (t != null) bodyText(ctx, c, t) else null
        }
    }

    // ---------- chrome ----------
    private class Chrome(val ctx: Context, val pal: AnswerPalette.Palette, val streaming: Boolean = false) {
        val f: Fonts = fonts(ctx)
        val primary = ChatThemeColors.textPrimary(ctx)
        val secondary = ChatThemeColors.textSecondary(ctx)
        val muted = ChatThemeColors.textMuted(ctx)
        val accent = pal.accent
        val accent2 = pal.accent2
        val success = pal.success
        val warning = ChatThemeColors.warning(ctx)
        val error = ChatThemeColors.error(ctx)
        val light = ChatThemeColors.isLight(ctx)
        fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
        fun cardBg(): Drawable = try { ContextCompat.getDrawable(ctx, R.drawable.bg_dyn_card) ?: roundedPanel(accent) } catch (_: Throwable) { roundedPanel(accent) }
        fun panelBg(): Drawable = try { ContextCompat.getDrawable(ctx, R.drawable.bg_dyn_panel) ?: roundedPanel(accent, dp(16).toFloat()) } catch (_: Throwable) { roundedPanel(accent, dp(16).toFloat()) }
        fun roundedPanel(color: Int, radiusPx: Float = dp(20).toFloat()): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE; cornerRadius = radiusPx
            setColor(if (light) ColorUtils.setAlphaComponent(Color.WHITE, 236) else ColorUtils.setAlphaComponent(0xFF1E2436.toInt(), 238))
            setStroke(dp(1), ColorUtils.setAlphaComponent(color, 92))
        }
        fun chipBg(color: Int): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE; cornerRadius = dp(999).toFloat()
            setColor(ColorUtils.setAlphaComponent(color, 24)); setStroke(dp(1), ColorUtils.setAlphaComponent(color, 110))
        }
        fun tileBg(color: Int): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE; cornerRadius = dp(12).toFloat()
            setColor(ColorUtils.setAlphaComponent(color, 30))
            setStroke(dp(1), ColorUtils.setAlphaComponent(color, 125))
        }
        /**
         * Text that ALWAYS stays inside its card: wraps at word boundaries, breaks
         * only truly unbreakable runs (URLs, long tokens), never overflows the
         * card edge. This is the single containment contract for every label.
         */
        fun contained(sizeSp: Float, color: Int, face: Typeface, selectable: Boolean = false, maxLines: Int = Int.MAX_VALUE, ellipsize: Boolean = false): TextView =
            TextView(ctx).apply {
                textSize = sizeSp; typeface = face; setTextColor(color)
                includeFontPadding = false
                breakStrategy = android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY
                hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
                if (maxLines != Int.MAX_VALUE) {
                    setSingleLine(false); this.maxLines = maxLines
                    if (ellipsize) setEllipsize(TextUtils.TruncateAt.END)
                }
                setTextIsSelectable(selectable)
                setPadding(0, 0, 0, 0)
            }
    }
    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    /** Per-family accent so each component type reads as its own product surface. */
    private fun familyColor(c: Chrome, type: String): Int = when (type) {
        "definition_card", "formula_card", "equation_reaction", "worked_example", "conversion_card", "statistics_card" -> c.accent2
        "code_block", "terminal_output", "code_diff", "architecture_diagram", "flowchart", "mind_map", "labeled_diagram" -> c.accent
        "callout", "key_takeaway", "uncertainty_note", "safety_boundary", "offline_notice", "privacy_control", "permission_explanation", "empty_state", "unsupported_fallback" -> c.warning
        "error_retry" -> c.error
        "faq", "clarification", "explanation_level", "poll", "approval_confirmation" -> c.accent2
        "pros_cons" -> c.success
        "fact_check" -> c.warning
        "flashcards", "quiz", "checklist", "study_guide", "glossary" -> c.accent2
        "weather_card", "sports_card", "map_card", "place_map_detail", "route_directions", "travel_itinerary", "business_card", "event_schedule", "reminder_calendar" -> c.accent
        "product_card", "product_comparison", "price_breakdown", "budget_breakdown", "recommendation_shortlist", "reservation_summary", "delivery_status" -> c.success
        "audio_card", "voice_session", "video_card", "image_gallery", "image_generation_result", "creative_moodboard", "image_analysis", "multimodal_input" -> c.accent2
        "agent_activity", "tool_status", "loading_state" -> c.accent
        "citation_source", "search_results", "news_update", "article_summary", "document_summary", "research_brief", "source_comparison" -> c.accent
        else -> c.accent
    }

    private fun shell(ctx: Context, c: Chrome, icon: String, title: String?): LinearLayout =
        shellTyped(ctx, c, icon, title, c.accent)

    private fun shellTyped(ctx: Context, c: Chrome, icon: String, title: String?, tint: Int): LinearLayout {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = c.cardBg()
            clipChildren = true
            clipToPadding = true
            setPadding(c.dp(18), c.dp(16), c.dp(18), c.dp(16))
        }
        if (!title.isNullOrBlank()) {
            val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val tile = FrameLayout(ctx).apply { background = c.tileBg(tint) }
            val glyph = ImageView(ctx).apply {
                setImageResource(iconRes(icon))
                val s = c.dp(20); layoutParams = FrameLayout.LayoutParams(s, s, Gravity.CENTER)
                imageTintList = ColorStateList.valueOf(tint)
                contentDescription = null
            }
            tile.addView(glyph)
            tile.layoutParams = LinearLayout.LayoutParams(c.dp(36), c.dp(36)).apply { rightMargin = c.dp(12) }
            val tt = c.contained(17f, c.primary, c.f.displaySemi).apply { setText(title) }
            head.addView(tile)
            head.addView(tt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            col.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = c.dp(10) })
            val rule = View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE; cornerRadius = c.dp(1).toFloat()
                    setColor(ColorUtils.setAlphaComponent(tint, 90))
                }
            }
            col.addView(rule, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(2)).apply { bottomMargin = c.dp(10) })
        } else {
            val tile = FrameLayout(ctx).apply { background = c.tileBg(tint) }
            val glyph = ImageView(ctx).apply {
                setImageResource(iconRes(icon))
                val s = c.dp(20); layoutParams = FrameLayout.LayoutParams(s, s, Gravity.CENTER)
                imageTintList = ColorStateList.valueOf(tint)
                contentDescription = null
            }
            tile.addView(glyph)
            tile.layoutParams = LinearLayout.LayoutParams(c.dp(36), c.dp(36)).apply { bottomMargin = c.dp(10) }
            col.addView(tile)
        }
        return col
    }
    private fun bodyText(ctx: Context, c: Chrome, body: String, selectable: Boolean = true): TextView =
        c.contained(15.5f, c.primary, c.f.sans, selectable = selectable).apply { setText(body); setLineSpacing(0f, 1.22f) }
    private fun mdText(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, src: String?): TextView? {
        if (src.isNullOrBlank()) return null
        return c.contained(15.5f, c.primary, c.f.sans, selectable = true).apply { setText(md.render(src, ctx, pal)); setLineSpacing(0f, 1.22f) }
    }
    private fun caption(ctx: Context, c: Chrome, t: String?): TextView? = if (t.isNullOrBlank()) null else c.contained(13f, c.secondary, c.f.sans).apply {
        setText(t); setPadding(0, c.dp(4), 0, 0); setLineSpacing(0f, 1.15f)
    }
    private fun labelCaps(ctx: Context, c: Chrome, t: String, color: Int): TextView =
        c.contained(11f, color, c.f.hudBold).apply { setText(t.uppercase(Locale.ROOT)); letterSpacing = 0.12f }
    private fun row(ctx: Context, c: Chrome, label: String, value: String): View {
        val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, c.dp(5), 0, c.dp(5)) }
        val l = c.contained(13f, c.muted, c.f.sansMed).apply { setText(label) }
        val v = c.contained(14f, c.primary, c.f.sansSemi, selectable = true).apply { setText(value); gravity = Gravity.END }
        r.addView(l, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f))
        return r
    }
    private fun bullet(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, text: String, glyph: String = "•"): View {
        val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, c.dp(3), 0, c.dp(3)) }
        val g: View = if (glyph.length > 1) {
            c.contained(13f, c.accent, c.f.sansBold).apply { setText(glyph); gravity = Gravity.CENTER; setPadding(0, 0, c.dp(8), 0) }
        } else {
            val dot = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c.accent) } }
            FrameLayout(ctx).apply { addView(dot, FrameLayout.LayoutParams(c.dp(7), c.dp(7), Gravity.TOP)) }
                .apply { layoutParams = LinearLayout.LayoutParams(c.dp(7), c.dp(7)).apply { topMargin = c.dp(8); rightMargin = c.dp(11) } }
        }
        val t = mdText(ctx, c, pal, text) ?: bodyText(ctx, c, text)
        r.addView(g); r.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); return r
    }
    private fun copyBtn(ctx: Context, c: Chrome, label: String, text: String): Button = Button(ctx).apply {
        setText(label); typeface = c.f.sansSemi; textSize = 13f; isAllCaps = false
        minHeight = dp(ctx, 44); minWidth = dp(ctx, 88)
        setTextColor(c.accent)
        background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(c.accent, 45)), c.chipBg(c.accent), null)
        letterSpacing = 0.02f
        setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10))
        setOnClickListener { copy(ctx, text) }
    }
    private fun actionBtn(ctx: Context, c: Chrome, label: String, color: Int = c.accent, fn: () -> Unit = {}): Button = Button(ctx).apply {
        setText(label); typeface = c.f.sansSemi; textSize = 13.5f; isAllCaps = false
        minHeight = dp(ctx, 48); minWidth = dp(ctx, 96)
        setTextColor(color)
        background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(color, 55)), c.chipBg(color), null)
        letterSpacing = 0.02f
        setPadding(dp(ctx, 18), dp(ctx, 10), dp(ctx, 18), dp(ctx, 10))
        setOnClickListener { fn() }
    }
    private fun copy(ctx: Context, text: String) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("JARVIS", text))
            Toast.makeText(ctx.applicationContext, "Copied", Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) { Toast.makeText(ctx.applicationContext, "Copy failed", Toast.LENGTH_SHORT).show() }
    }
    private fun openUrl(ctx: Context, url: String?): Boolean {
        val u = url ?: return false
        if (!u.startsWith("https://") && !u.startsWith("http://")) return false
        return try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (_: Throwable) { false }
    }
    private fun openFile(ctx: Context, path: String?): Boolean {
        val p = path ?: return false; val f = File(p); if (!f.isFile) return false
        val uri = try { com.jarvis.assistant.artifacts.JarvisFileProvider.uriForFile(ctx, f) } catch (_: Throwable) { Uri.fromFile(f) }
        val mime = ctx.contentResolver.getType(uri) ?: "application/octet-stream"
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { ctx.startActivity(i); true } catch (_: Throwable) { false }
    }
    private fun toast(ctx: Context, msg: String) = Toast.makeText(ctx.applicationContext, msg, Toast.LENGTH_SHORT).show()

    private fun src(v: JsonObject) = v.text("src","url","uri","path","image","image_url","href")
    private fun loadImage(ctx: Context, iv: ImageView, pathOrUrl: String?) {
        val s = pathOrUrl ?: return
        val f = File(s)
        if (f.isFile) {
            imgLoader.execute {
                val bmp = try {
                    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(s, b)
                    val sample = if (b.outWidth <= 0 || b.outHeight <= 0) 1 else maxOf(1, minOf(b.outWidth / 1080, b.outHeight / 1080))
                    BitmapFactory.decodeFile(s, BitmapFactory.Options().apply { inSampleSize = if (sample < 1) 1 else sample })
                } catch (_: Throwable) { null }
                iv.post { if (bmp != null) iv.setImageBitmap(bmp) else iv.visibility = View.GONE }
            }
        } else if (s.startsWith("http") && !s.contains(" ")) {
            // No image library is bundled; remote images are not fetched. Show an open affordance instead.
            iv.visibility = View.GONE
        } else iv.visibility = View.GONE
    }

    // ---------- shared data helpers ----------
    private fun itemsOf(d: JsonObject): List<JsonObject> = when {
        d.has("items") && d.get("items").isJsonArray -> d.arrObjs("items")
        d.has("steps") && d.get("steps").isJsonArray -> d.arrObjs("steps")
        d.has("questions") && d.get("questions").isJsonArray -> d.arrObjs("questions")
        d.has("cards") && d.get("cards").isJsonArray -> d.arrObjs("cards")
        d.has("options") && d.get("options").isJsonArray -> d.arrObjs("options")
        else -> emptyList()
    }
    private fun stringsOf(d: JsonObject, vararg keys: String): List<String> {
        for (k in keys) { val l = d.getAsJsonArray(k)?.strings().orEmpty(); if (l.isNotEmpty()) return l }
        return emptyList()
    }
    private fun itemTitle(o: JsonObject) = o.text("title","question","term","name","label","heading") ?: ""
    private fun itemBody(o: JsonObject) = o.text("body","text","content","description","explanation","answer","definition","front","back","detail") ?: ""

    // ---------- main dispatch: all 89 types ----------
    private fun renderBlock(ctx: Context, b: DynamicBlock, c: Chrome, pal: AnswerPalette.Palette, resp: DynamicResponse, onAction: ((String, JsonObject) -> Unit)?): View {
        val d = b.data
        val title = d.text("title","heading","term","name")
        val icon = iconFor(b.type)
        val tint = familyColor(c, b.type)
        fun shellWith(t: String? = title) = shellTyped(ctx, c, icon, t, tint)
        fun addBody(col: LinearLayout) {
            mdText(ctx, c, pal, d.text("body","text","content","description","summary","message"))?.let { col.addView(it) }
        }
        fun addActions(col: LinearLayout) {
            for (a in b.actions) {
                val kind = a.text("kind","type","action") ?: continue
                val label = a.text("label","title") ?: kind.replace('_',' ').replaceFirstChar { it.uppercase() }
                val payload = a.obj("payload") ?: a
                val btn = actionBtn(ctx, c, label) {
                    when (kind) {
                        "copy" -> copy(ctx, payload.text("text","content") ?: d.text("content","text","body") ?: "")
                        "open_url" -> if (!openUrl(ctx, payload.text("url","href"))) toast(ctx, "Link unavailable")
                        "open_file" -> if (!openFile(ctx, payload.text("path","file","uri"))) toast(ctx, "File not found on this device")
                        "open_map" -> { val q = payload.text("query","q","location") ?: d.text("query","place","name") ?: ""; openUrl(ctx, "https://www.google.com/maps/search/?api=1&query=" + Uri.encode(q)) }
                        "share" -> share(ctx, payload.text("text","content") ?: d.text("text","content") ?: "")
                        "download" -> { val p = payload.text("path","file"); if (p == null) toast(ctx, "Nothing to download") else toast(ctx, if (File(p).isFile) "File is already on this device" else "File not found on this device") }
                        "retry" -> onAction?.invoke("retry", JsonObject().apply { addProperty("block_id", b.id) })
                        else -> onAction?.invoke(kind, payload)
                    }
                }
                col.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(8) })
            }
        }
        fun citationsInto(col: LinearLayout) {
            val all = (b.citations + resp.citations).take(8)
            if (all.isNotEmpty()) { col.addView(sourceStrip(ctx, c, all)); }
        }

        return when (b.type) {
            // --- text core ---
            "rich_text", "conversational_reply" -> shellWith(if (b.type == "rich_text") title else null).also { col ->
                val editorial = b.type == "rich_text"
                val face = if (editorial) c.f.serif else c.f.round
                val src = d.text("content","text","body") ?: b.fallbackText ?: ""
                c.contained(if (editorial) 16.5f else 15.5f, c.primary, face, selectable = true).apply {
                    val rendered = md.render(src, ctx, pal)
                    setText(StreamFade.apply(this, rendered, resp.blocks.lastOrNull()?.id == b.id && c.streaming))
                    setLineSpacing(0f, if (editorial) 1.32f else 1.25f)
                }.let { col.addView(it) }
                copyRow(ctx, c, col, src)
            }
            "direct_answer" -> shellTyped(ctx, c, "ic_dyn_bolt", null, c.accent).also { col ->
                c.contained(18f, c.primary, c.f.displaySemi, selectable = true).apply {
                    val rendered = md.render(d.text("answer","text","content") ?: "", ctx, pal)
                    setText(StreamFade.apply(this, rendered, resp.blocks.lastOrNull()?.id == b.id && c.streaming))
                    setLineSpacing(0f, 1.28f)
                }.let { col.addView(it) }
            }
            "key_takeaway" -> calloutView(ctx, c, pal, d, "key_takeaway")
            "callout" -> calloutView(ctx, c, pal, d, d.text("variant","kind") ?: "info")
            "definition_card" -> shellWith().also { col ->
                d.text("definition","simple","short")?.let { col.addView(c.contained(17f, c.primary, c.f.serifSemi, selectable = true).apply { setText(it); setLineSpacing(0f, 1.3f) }) }
                addBody(col)
                d.text("example")?.let { col.addView(caption(ctx, c, "Example: $it")) }
                d.text("pronunciation")?.let { col.addView(caption(ctx, c, "Pronunciation: $it")) }
                val rel = stringsOf(d, "related","related_terms","see_also"); if (rel.isNotEmpty()) col.addView(caption(ctx, c, "Related: " + rel.joinToString(" · ")))
                d.str("translation")?.let { col.addView(caption(ctx, c, it)) }
            }
            "step_by_step" -> shellWith().also { col ->
                val steps = itemsOf(d).ifEmpty { stringsOf(d,"steps","items").map { JsonObject().apply { addProperty("text", it) } } }
                steps.forEachIndexed { i, s ->
                    val head = itemTitle(s).ifBlank { itemBody(s).take(80) }
                    val rowV = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, c.dp(6), 0, c.dp(6)) }
                    val medallion = TextView(ctx).apply {
                        setText("${i+1}"); textSize = 14f; typeface = c.f.displayBold; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(tint) }
                    }
                    rowV.addView(medallion, LinearLayout.LayoutParams(c.dp(30), c.dp(30)).apply { rightMargin = c.dp(12); topMargin = c.dp(2) })
                    val txtCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    txtCol.addView(c.contained(15.5f, c.primary, c.f.sansSemi).apply { setText(head); setLineSpacing(0f, 1.2f) })
                    val body = itemBody(s).ifBlank { s.text("detail","note") ?: "" }
                    if (body.isNotBlank() && body != head) mdText(ctx, c, pal, body)?.let { txtCol.addView(it) }
                    s.text("formula","equation")?.let { txtCol.addView(c.contained(15f, tint, c.f.monoMed).apply { setText(it); setPadding(0,c.dp(4),0,c.dp(4)) }) }
                    rowV.addView(txtCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    col.addView(rowV)
                }
                d.text("progress")?.let { col.addView(caption(ctx, c, it)) }
            }
            "faq" -> shellWith().also { col ->
                itemsOf(d).forEachIndexed { i, q ->
                    col.addView(expandable(ctx, c, pal, "${i+1}. ${itemTitle(q)}", itemBody(q)))
                }
                if (itemsOf(d).isEmpty()) mdText(ctx, c, pal, d.text("content","text","body") ?: "")?.let { col.addView(it) }
            }
            "pros_cons" -> shellWith().also { col ->
                val pros = d.getAsJsonArray("pros")?.strings().orEmpty().ifEmpty { stringsOf(d,"advantages","pros_list") }
                val cons = d.getAsJsonArray("cons")?.strings().orEmpty().ifEmpty { stringsOf(d,"disadvantages","cons_list") }
                col.addView(labelCaps(ctx, c, "Advantages", c.success))
                pros.forEach { col.addView(bullet(ctx, c, pal, it, "✓")) }
                col.addView(labelCaps(ctx, c, "Disadvantages", c.error).apply { setPadding(0,c.dp(10),0,c.dp(2)) })
                cons.forEach { col.addView(bullet(ctx, c, pal, it, "✗")) }
            }
            "comparison_table", "product_comparison" -> shellWith().also { col -> col.addView(tableView(ctx, c, pal, d)) }
            "timeline" -> shellWith().also { col ->
                itemsOf(d).forEach { e ->
                    val whenTxt = e.text("date","time","when","year") ?: ""
                    val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, c.dp(4), 0, c.dp(4)) }
                    val dot = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c.accent) } }.let { dv ->
                        FrameLayout(ctx).apply { addView(dv, FrameLayout.LayoutParams(c.dp(9), c.dp(9))) }
                            .apply { layoutParams = LinearLayout.LayoutParams(c.dp(9), c.dp(9)).apply { topMargin = c.dp(7); rightMargin = c.dp(12) } }
                    }
                    val txt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    if (whenTxt.isNotBlank()) txt.addView(labelCaps(ctx, c, whenTxt, c.accent2))
                    txt.addView(c.contained(15.5f, c.primary, c.f.sansSemi).apply { setText(itemTitle(e)); setLineSpacing(0f, 1.2f) })
                    val bd = itemBody(e); if (bd.isNotBlank()) mdText(ctx, c, pal, bd)?.let { txt.addView(it) }
                    r.addView(dot); r.addView(txt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); col.addView(r)
                }
            }
            "formula_card", "equation_reaction" -> shellWith().also { col ->
                val f = d.text("formula","equation","reaction","expression") ?: ""
                if (f.isNotBlank()) {
                    val hero = c.contained(19f, c.primary, c.f.serifSemi, selectable = true).apply {
                        setText(f); gravity = Gravity.CENTER; setPadding(c.dp(16), c.dp(14), c.dp(16), c.dp(14)); setLineSpacing(0f, 1.3f)
                    }
                    val wrap = FrameLayout(ctx).apply { background = c.panelBg() }
                    wrap.addView(hero, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    col.addView(wrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = c.dp(8) })
                }
                d.arrObjs("variables").forEach { v -> col.addView(row(ctx, c, v.text("symbol","name") ?: "", listOfNotNull(v.text("meaning","description"), v.text("unit")).joinToString(" — "))) }
                d.text("condition","note","assumption")?.let { col.addView(caption(ctx, c, it)) }
                d.text("example")?.let { col.addView(caption(ctx, c, "Example: $it")) }
                addBody(col)
                copyRow(ctx, c, col, f)
            }
            "worked_example" -> shellWith().also { col ->
                listOf("given" to "Given", "required" to "Required", "formula" to "Formula", "substitution" to "Substitution", "calculation" to "Calculation", "units" to "Units", "answer" to "Final answer", "result" to "Final answer").forEach { (k, label) ->
                    d.text(k)?.let { v ->
                        col.addView(labelCaps(ctx, c, label, tint).apply { setPadding(0,c.dp(10),0,c.dp(3)) })
                        col.addView(bodyText(ctx, c, v))
                    }
                }
                stringsOf(d, "steps").forEachIndexed { i, s -> col.addView(bullet(ctx, c, pal, s, "${i+1}.")) }
                addBody(col)
            }
            "conversion_card" -> shellWith().also { col ->
                val from = d.text("from","input","value") ?: ""; val to = d.text("to","output","result") ?: ""
                listOfNotNull(d.text("from_label"), d.text("from_unit")).forEach { }
                if (from.isNotBlank() || to.isNotBlank()) {
                    val hero = c.contained(18f, c.primary, c.f.displaySemi, selectable = true).apply {
                        setText(listOf(from, to).filter { it.isNotBlank() }.joinToString("  →  ")); gravity = Gravity.CENTER; setPadding(c.dp(16), c.dp(12), c.dp(16), c.dp(12))
                    }
                    val wrap = FrameLayout(ctx).apply { background = c.panelBg() }
                    wrap.addView(hero, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    col.addView(wrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = c.dp(8) })
                }
                d.text("rate","formula","note")?.let { col.addView(caption(ctx, c, it)) }
                addBody(col); copyRow(ctx, c, col, listOf(from,to).joinToString(" -> "))
            }
            "glossary" -> shellWith().also { col ->
                itemsOf(d).forEach { e -> col.addView(row(ctx, c, itemTitle(e), itemBody(e))) }
                stringsOf(d,"terms").forEach { col.addView(bullet(ctx, c, pal, it)) }
            }
            "study_guide" -> shellWith().also { col ->
                addBody(col)
                itemsOf(d).forEach { e -> col.addView(expandable(ctx, c, pal, itemTitle(e), itemBody(e))) }
                stringsOf(d,"points","outline").forEach { col.addView(bullet(ctx, c, pal, it)) }
            }
            "translation_view" -> shellWith().also { col ->
                d.text("source_text","source","original")?.let { col.addView(c.contained(15f, c.secondary, c.f.serif, selectable = true).apply { setText(it); setLineSpacing(0f, 1.25f) }) }
                d.text("translated_text","translation","target","result")?.let { col.addView(c.contained(17f, c.primary, c.f.displaySemi, selectable = true).apply { setText(it); setPadding(0,c.dp(8),0,c.dp(8)); setLineSpacing(0f, 1.25f) }) }
                d.text("source_language","from")?.let { col.addView(caption(ctx, c, "From: $it")) }
                d.text("target_language","to")?.let { col.addView(caption(ctx, c, "To: $it")) }
                copyRow(ctx, c, col, d.text("translated_text","translation") ?: "")
            }
            "clarification" -> shellWith().also { col ->
                addBody(col)
                val opts = stringsOf(d,"options","choices")
                if (opts.isNotEmpty()) {
                    val rg = RadioGroup(ctx)
                    opts.forEach { o -> rg.addView(RadioButton(ctx).apply { setText(o); setTextColor(c.primary); typeface = c.f.sans; textSize = 15f; minHeight = dp(ctx,52); setLineSpacing(0f, 1.2f) }) }
                    col.addView(rg)
                    col.addView(actionBtn(ctx, c, "Select") {
                        val sel = rg.checkedRadioButtonId.takeIf { it != -1 }?.let { rg.findViewById<RadioButton>(it)?.text?.toString() }
                        if (sel == null) toast(ctx, "Choose an option first") else onAction?.invoke("clarification_answer", JsonObject().apply { addProperty("answer", sel); addProperty("block_id", b.id) })
                    })
                }
            }
            "uncertainty_note", "safety_boundary", "privacy_control", "permission_explanation", "offline_notice", "empty_state", "unsupported_fallback", "loading_state" ->
                calloutView(ctx, c, pal, d, when (b.type) { "safety_boundary" -> "warning"; "offline_notice" -> "warning"; else -> "info" }).also { col ->
                    if (b.type == "loading_state") col.addView(ProgressBar(ctx).apply { isIndeterminate = true })
                }
            "error_retry" -> calloutView(ctx, c, pal, d, "error").also { col ->
                col.addView(actionBtn(ctx, c, "Retry", c.error) { onAction?.invoke("retry", JsonObject().apply { addProperty("block_id", b.id) }) })
            }
            "explanation_level" -> shellWith().also { col ->
                addBody(col)
                val levels = stringsOf(d,"levels","options").ifEmpty { listOf("Simple","Detailed","Expert") }
                val rg = RadioGroup(ctx).apply { orientation = RadioGroup.HORIZONTAL }
                levels.forEach { l -> rg.addView(RadioButton(ctx).apply { setText(l); setTextColor(c.primary); typeface = c.f.sans; textSize = 14.5f; minHeight = dp(ctx,48) }) }
                col.addView(rg)
                col.addView(actionBtn(ctx, c, "Use this level") {
                    val sel = rg.checkedRadioButtonId.takeIf { it != -1 }?.let { rg.findViewById<RadioButton>(it)?.text?.toString() }
                    if (sel == null) toast(ctx, "Pick a level first") else onAction?.invoke("explanation_level", JsonObject().apply { addProperty("level", sel) })
                })
            }
            "poll" -> shellWith().also { col ->
                addBody(col)
                val opts = stringsOf(d,"options","choices")
                val rg = RadioGroup(ctx); opts.forEach { o -> rg.addView(RadioButton(ctx).apply { setText(o); setTextColor(c.primary); typeface = c.f.sans; textSize = 15f; minHeight = dp(ctx,52); setLineSpacing(0f, 1.2f) }) }
                col.addView(rg)
                col.addView(actionBtn(ctx, c, "Vote") {
                    val sel = rg.checkedRadioButtonId.takeIf { it != -1 }?.let { rg.findViewById<RadioButton>(it)?.text?.toString() }
                    if (sel == null) toast(ctx, "Choose an option first") else { onAction?.invoke("poll_vote", JsonObject().apply { addProperty("vote", sel); addProperty("block_id", b.id) }); toast(ctx, "Vote recorded locally") }
                })
            }
            "approval_confirmation" -> shellWith().also { col ->
                addBody(col)
                val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                r.addView(actionBtn(ctx, c, d.text("confirm_label") ?: "Confirm", c.success) { onAction?.invoke("confirm", JsonObject().apply { addProperty("block_id", b.id) }) })
                r.addView(actionBtn(ctx, c, d.text("cancel_label") ?: "Cancel", c.error) { onAction?.invoke("cancel", JsonObject().apply { addProperty("block_id", b.id) }) })
                col.addView(r)
            }
            // --- code ---
            "code_block" -> shellWith().also { col ->
                val lang = d.text("language","lang") ?: ""; val code = d.text("code","content","text") ?: ""
                if (lang.isNotBlank()) col.addView(labelCaps(ctx, c, lang, tint))
                val tv = TextView(ctx).apply {
                    setText(try { CodeSyntaxHighlighter.highlight(code, lang.ifBlank { "text" }) } catch (_: Throwable) { code })
                    typeface = c.f.mono; textSize = 13.5f; setTextColor(c.primary)
                    setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12))
                    setLineSpacing(0f, 1.25f)
                    breakStrategy = android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY
                    hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
                    setTextIsSelectable(true); includeFontPadding = false
                }
                val panel = FrameLayout(ctx).apply { background = c.panelBg(); clipToOutline = true }
                val sv = DrawerAwareHorizontalScrollView(ctx); sv.addView(tv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                panel.addView(sv)
                col.addView(panel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(6) })
                d.text("caption","note")?.let { col.addView(caption(ctx, c, it)) }
                copyRow(ctx, c, col, code)
            }
            "terminal_output" -> codeLike(ctx, c, pal, d, "Terminal")
            "code_diff" -> shellWith().also { col ->
                val before = d.text("before","old","removed") ?: ""; val after = d.text("after","new","added") ?: ""
                if (before.isNotBlank()) col.addView(diffText(ctx, c, before, c.error))
                if (after.isNotBlank()) col.addView(diffText(ctx, c, after, c.success))
                if (before.isBlank() && after.isBlank()) addBody(col)
                copyRow(ctx, c, col, listOf(before, after).filter { it.isNotBlank() }.joinToString("\n---\n"))
            }
            // --- diagrams / charts ---
            "flowchart", "architecture_diagram" -> shellWith().also { col -> col.addView(flowchartView(ctx, c, pal, d, b.type == "architecture_diagram")) }
            "mind_map" -> shellWith().also { col ->
                val center = d.text("center","central","topic","root") ?: title ?: "Mind map"
                col.addView(c.contained(17f, c.accent, c.f.displaySemi).apply { setText(center); gravity = Gravity.CENTER; setPadding(0,c.dp(8),0,c.dp(8)) })
                fun branch(o: JsonObject, depth: Int) {
                    val label = itemTitle(o).ifBlank { itemBody(o) }
                    if (label.isNotBlank()) col.addView(bullet(ctx, c, pal, label, "  ".repeat(depth) + "•"))
                    o.getAsJsonArray("children")?.forEach { ch -> if (ch.isJsonObject) branch(ch.asJsonObject, depth + 1) }
                }
                itemsOf(d).forEach { branch(it, 0) }
                stringsOf(d,"branches").forEach { col.addView(bullet(ctx, c, pal, it)) }
                addBody(col)
            }
            "labeled_diagram" -> shellWith().also { col ->
                val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true }
                loadImage(ctx, iv, src(d)); col.addView(iv)
                d.arrObjs("labels").forEach { l -> col.addView(bullet(ctx, c, pal, listOfNotNull(l.text("label","name"), l.text("description","text")).joinToString(" — "))) }
                d.text("description","alt","caption")?.let { col.addView(caption(ctx, c, it)) }
                addBody(col)
                col.addView(actionBtn(ctx, c, "Open full size") { val p = src(d); val f = p?.let { File(it) }; if (f != null && f.isFile) onAction?.invoke("zoom", JsonObject().apply { addProperty("path", p) }) else toast(ctx, "Full-size image unavailable") })
            }
            "bar_chart", "line_chart", "pie_donut_chart" -> shellWith().also { col -> col.addView(chartView(ctx, c, pal, d, b.type)) }
            "statistics_card" -> shellWith().also { col ->
                val stats = d.arrObjs("stats").ifEmpty { d.arrObjs("metrics") }.ifEmpty { d.arrObjs("values") }
                if (stats.isNotEmpty()) stats.forEach { s ->
                    val label = s.text("label","name","title") ?: ""
                    val value = s.text("value","amount") ?: s.num("value")?.toString() ?: ""
                    val delta = s.text("change","delta","trend") ?: ""
                    col.addView(row(ctx, c, label, listOf(value, delta).filter { it.isNotBlank() }.joinToString("  ")))
                } else { d.text("value","text")?.let { col.addView(c.contained(24f, c.accent, c.f.displayBold).apply { setText(it) }) }; addBody(col) }
            }
            "spreadsheet_preview" -> shellWith().also { col -> col.addView(tableView(ctx, c, pal, d)) }
            // --- interactive learning ---
            "flashcards" -> shellWith().also { col -> col.addView(flashcardsView(ctx, c, pal, d, b)) }
            "quiz" -> shellWith().also { col -> col.addView(quizView(ctx, c, pal, d, b, resp.responseId)) }
            "checklist" -> shellWith().also { col ->
                val items = itemsOf(d).ifEmpty { stringsOf(d,"items","checklist").map { JsonObject().apply { addProperty("label", it) } } }
                var done = 0
                items.forEach { item ->
                    val label = itemTitle(item).ifBlank { itemBody(item) }
                    val cb = CheckBox(ctx).apply { setText(label); setTextColor(c.primary); typeface = c.f.sans; textSize = 14.5f; minHeight = dp(ctx,48); isChecked = item.bool("done") ?: item.bool("checked") ?: false; setLineSpacing(0f, 1.2f) }
                    cb.setOnCheckedChangeListener { _, checked -> done += if (checked) 1 else -1; onAction?.invoke("toggle_check", JsonObject().apply { addProperty("block_id", b.id); addProperty("label", label); addProperty("checked", checked) }) }
                    col.addView(cb)
                }
                addBody(col)
            }
            // --- research / documents ---
            "citation_source" -> shellWith().also { col ->
                val cites = d.arrObjs("citations").ifEmpty { itemsOf(d) }
                if (cites.isNotEmpty()) col.addView(sourceStrip(ctx, c, cites)) else addBody(col)
            }
            "search_results", "news_update" -> shellWith().also { col ->
                itemsOf(d).forEach { r ->
                    val t = itemTitle(r); val bd = itemBody(r).ifBlank { r.text("snippet","summary","date") ?: "" }
                    val block = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0,c.dp(6),0,c.dp(6)) }
                    block.addView(c.contained(15f, c.accent, c.f.sansSemi, selectable = true).apply { setText(t); setLineSpacing(0f, 1.2f) })
                    if (bd.isNotBlank()) block.addView(caption(ctx, c, bd))
                    r.text("url","href","link")?.let { u -> block.addView(actionBtn(ctx, c, "Open source") { if (!openUrl(ctx, u)) toast(ctx, "Couldn't open link") }) }
                    col.addView(block)
                }
                if (itemsOf(d).isEmpty()) addBody(col)
            }
            "article_summary", "document_summary", "research_brief" -> shellWith().also { col ->
                addBody(col)
                stringsOf(d,"key_points","points","highlights").forEach { col.addView(bullet(ctx, c, pal, it)) }
                d.arrObjs("sections").forEach { s -> col.addView(expandable(ctx, c, pal, itemTitle(s), itemBody(s))) }
                copyRow(ctx, c, col, d.text("content","text","summary") ?: "")
            }
            "fact_check" -> shellWith().also { col ->
                d.text("claim")?.let { col.addView(c.contained(16.5f, c.primary, c.f.serifSemi, selectable = true).apply { setText("“$it”"); setLineSpacing(0f, 1.3f); setPadding(0,0,0,c.dp(4)) }) }
                d.text("verdict","rating")?.let { v -> col.addView(labelCaps(ctx, c, v, if (v.contains("true", true)) c.success else c.warning).apply { setPadding(0,c.dp(6),0,c.dp(6)) }) }
                addBody(col); citationsInto(col)
            }
            "source_comparison" -> shellWith().also { col -> col.addView(tableView(ctx, c, pal, d)) }
            "document_card", "file_card" -> shellWith().also { col ->
                val path = d.text("path","file","location") ?: src(d)
                val name = d.text("name","file_name") ?: path?.substringAfterLast('/') ?: "File"
                col.addView(c.contained(15.5f, c.primary, c.f.sansSemi, selectable = true, maxLines = 2, ellipsize = true).apply { setText(name) })
                listOfNotNull(d.text("mime","type"), d.text("size") ?: d.num("size_bytes")?.toString()) .forEach { col.addView(caption(ctx, c, it)) }
                if (d.text("content","text") != null) addBody(col)
                col.addView(actionBtn(ctx, c, "Open") { if (!openFile(ctx, path)) toast(ctx, "File not on this device") })
                d.text("url","href")?.let { u -> col.addView(actionBtn(ctx, c, "Open link") { if (!openUrl(ctx, u)) toast(ctx, "Couldn't open link") }) }
            }
            "slide_preview" -> shellWith().also { col ->
                col.addView(c.contained(19f, c.primary, c.f.displaySemi).apply { setText(d.text("slide_title","title") ?: "Slide"); gravity = Gravity.CENTER; setPadding(0,c.dp(20),0,c.dp(10)); setLineSpacing(0f, 1.25f) })
                addBody(col)
                stringsOf(d,"bullets","points").forEach { col.addView(bullet(ctx, c, pal, it)) }
                val path = src(d); col.addView(actionBtn(ctx, c, "Open presentation") { if (!openFile(ctx, path)) toast(ctx, "File not on this device") })
            }
            "artifact_workspace" -> shellWith().also { col ->
                addBody(col)
                val path = d.text("path","file") ?: src(d)
                col.addView(row(ctx, c, "Artifact", d.text("name","title") ?: path?.substringAfterLast('/') ?: ""))
                col.addView(actionBtn(ctx, c, "Open artifact") { if (!openFile(ctx, path)) toast(ctx, "Artifact not on this device") })
            }
            "ocr_text", "transcript", "message_draft" -> shellWith().also { col ->
                val lines = d.arrObjs("lines").ifEmpty { d.arrObjs("segments") }.ifEmpty { d.arrObjs("turns") }
                if (lines.isNotEmpty()) lines.forEach { seg ->
                    val who = seg.text("speaker","name","timestamp") ?: ""
                    val txt = seg.text("text","content") ?: itemBody(seg)
                    if (who.isNotBlank()) col.addView(labelCaps(ctx, c, who, tint).apply { setPadding(0,c.dp(6),0,0) })
                    if (txt.isNotBlank()) col.addView(bodyText(ctx, c, txt))
                } else addBody(col)
                val draft = d.text("draft","message","body","text","content") ?: ""
                if (draft.isNotBlank()) { val et = EditText(ctx).apply { setText(draft); setTextColor(c.primary); typeface = c.f.serif; textSize = 15f; minLines = 3; background = c.panelBg(); setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12)); setLineSpacing(0f, 1.3f) }; col.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(8) }); col.addView(copyBtn(ctx, c, "Copy draft", draft)) }
            }
            // --- media ---
            "image_gallery", "image_generation_result", "creative_moodboard", "image_analysis" -> shellWith().also { col ->
                val imgs = d.arrObjs("images").ifEmpty { d.arrObjs("items") }
                val hsv = DrawerAwareHorizontalScrollView(ctx); val inner = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                if (imgs.isNotEmpty()) imgs.forEach { im ->
                    val iv = ImageView(ctx).apply { layoutParams = LinearLayout.LayoutParams(c.dp(180), c.dp(180)); scaleType = ImageView.ScaleType.CENTER_CROP; setPadding(0,0,c.dp(8),0) }
                    loadImage(ctx, iv, src(im)); inner.addView(iv)
                    im.text("caption","title")?.let { }
                } else {
                    val iv = ImageView(ctx).apply { layoutParams = LinearLayout.LayoutParams(c.dp(180), c.dp(180)); scaleType = ImageView.ScaleType.CENTER_CROP }
                    loadImage(ctx, iv, src(d)); inner.addView(iv)
                }
                hsv.addView(inner); col.addView(hsv)
                addBody(col)
                d.text("prompt")?.let { col.addView(caption(ctx, c, "Prompt: $it")) }
                d.arrObjs("findings").forEach { f -> col.addView(bullet(ctx, c, pal, listOfNotNull(itemTitle(f), itemBody(f)).joinToString(" — "))) }
                val p = src(d); col.addView(actionBtn(ctx, c, "Open image") { if (!openFile(ctx, p)) openUrl(ctx, p) })
            }
            "audio_card", "voice_session" -> shellWith().also { col ->
                col.addView(c.contained(16.5f, c.primary, c.f.displaySemi, selectable = true).apply { setText(d.text("title") ?: "Audio") })
                addBody(col)
                val p = src(d); val f = p?.let { File(it) }
                if (f != null && f.isFile) {
                    val mv = android.media.MediaPlayer()
                    var playing = false
                    var prepared = false
                    lateinit var btn: Button
                    btn = actionBtn(ctx, c, "Play") {
                        try {
                            if (playing) { mv.pause(); btn.setText("Play"); playing = false }
                            else {
                                if (!prepared) {
                                    mv.setDataSource(f.absolutePath)
                                    mv.setOnCompletionListener { btn.setText("Play"); playing = false; prepared = false }
                                    mv.prepare()
                                    prepared = true
                                }
                                mv.start(); btn.setText("Pause"); playing = true
                            }
                        } catch (_: Throwable) { toast(ctx, "Couldn't play audio") }
                    }
                    col.addView(btn)
                } else col.addView(actionBtn(ctx, c, "Open audio") { if (!openFile(ctx, p)) toast(ctx, "Audio not on this device") })
                d.arrObjs("segments").forEach { s -> col.addView(bullet(ctx, c, pal, listOfNotNull(s.text("speaker"), s.text("text")).joinToString(": "))) }
            }
            "video_card" -> shellWith().also { col ->
                val p = src(d); val f = p?.let { File(it) }
                if (f != null && f.isFile) {
                    val vv = VideoView(ctx); vv.setVideoPath(f.absolutePath)
                    val mc = MediaController(ctx); mc.setAnchorView(vv); vv.setMediaController(mc)
                    vv.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(200))
                    col.addView(vv)
                    vv.setOnClickListener { if (vv.isPlaying) vv.pause() else vv.start() }
                } else {
                    val iv = ImageView(ctx).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(160)); scaleType = ImageView.ScaleType.CENTER_CROP }
                    loadImage(ctx, iv, d.text("thumbnail","poster")); col.addView(iv)
                    col.addView(actionBtn(ctx, c, "Open video") { if (!openFile(ctx, p)) toast(ctx, "Video not on this device") })
                }
                addBody(col)
            }
            "multimodal_input" -> shellWith().also { col ->
                d.arrObjs("inputs").forEach { inp -> col.addView(bullet(ctx, c, pal, listOfNotNull(inp.text("kind","type"), inp.text("label","name","summary")).joinToString(" — "))) }
                addBody(col)
            }
            // --- location / commerce / productivity ---
            "map_card", "place_map_detail" -> shellWith().also { col ->
                val place = d.text("name","place","title","query") ?: "Location"
                col.addView(c.contained(17f, c.primary, c.f.displaySemi, selectable = true).apply { setText(place) })
                d.text("address","formatted_address")?.let { col.addView(caption(ctx, c, it)) }
                d.text("rating")?.let { col.addView(row(ctx, c, "Rating", it)) }
                d.text("phone")?.let { col.addView(row(ctx, c, "Phone", it)) }
                addBody(col)
                col.addView(actionBtn(ctx, c, "Open in Maps") {
                    val lat = d.num("lat") ?: d.num("latitude"); val lng = d.num("lng") ?: d.num("longitude") ?: d.num("lon")
                    val q = if (lat != null && lng != null) "$lat,$lng" else Uri.encode(place)
                    if (!openUrl(ctx, "https://www.google.com/maps/search/?api=1&query=$q")) toast(ctx, "Maps unavailable")
                })
            }
            "route_directions" -> shellWith().also { col ->
                d.text("from","origin")?.let { col.addView(row(ctx, c, "From", it)) }
                d.text("to","destination")?.let { col.addView(row(ctx, c, "To", it)) }
                d.text("distance")?.let { col.addView(row(ctx, c, "Distance", it)) }
                d.text("duration")?.let { col.addView(row(ctx, c, "Time", it)) }
                stringsOf(d,"steps","instructions").forEachIndexed { i, s -> col.addView(bullet(ctx, c, pal, s, "${i+1}.")) }
                itemsOf(d).forEach { s -> col.addView(bullet(ctx, c, pal, listOfNotNull(s.text("instruction","text"), s.text("distance")).joinToString(" · "))) }
                val q = Uri.encode(listOfNotNull(d.text("from","origin"), d.text("to","destination")).joinToString(" to "))
                col.addView(actionBtn(ctx, c, "Open directions") { if (!openUrl(ctx, "https://www.google.com/maps/dir/?api=1&destination=$q")) toast(ctx, "Maps unavailable") })
            }
            "travel_itinerary" -> shellWith().also { col ->
                itemsOf(d).forEach { day ->
                    col.addView(labelCaps(ctx, c, itemTitle(day).ifBlank { day.text("day","date") ?: "" }, tint).apply { setPadding(0,c.dp(12),0,c.dp(4)) })
                    val acts = day.getAsJsonArray("activities")?.strings().orEmpty()
                    acts.forEach { col.addView(bullet(ctx, c, pal, it)) }
                    val bd = itemBody(day); if (bd.isNotBlank()) mdText(ctx, c, pal, bd)?.let { col.addView(it) }
                }
                addBody(col)
            }
            "business_card" -> shellWith().also { col ->
                col.addView(c.contained(18f, c.primary, c.f.displaySemi, selectable = true).apply { setText(d.text("name","title") ?: "Business") })
                listOf("category" to "Type", "address" to "Address", "phone" to "Phone", "hours" to "Hours", "rating" to "Rating", "price" to "Price").forEach { (k, l) -> d.text(k)?.let { col.addView(row(ctx, c, l, it)) } }
                addBody(col)
                d.text("name","title")?.let { n -> col.addView(actionBtn(ctx, c, "Open in Maps") { openUrl(ctx, "https://www.google.com/maps/search/?api=1&query=" + Uri.encode(n)) }) }
            }
            "weather_card" -> shellWith().also { col ->
                col.addView(c.contained(16.5f, c.primary, c.f.displaySemi, selectable = true).apply { setText(listOfNotNull(d.text("city","location","place"), d.text("condition","summary")).joinToString(" · ")) })
                val cur = d.obj("current")
                val temp = cur?.text("temp","temperature") ?: d.text("temperature","temp")
                if (temp != null) col.addView(c.contained(34f, c.accent, c.f.displayBold).apply { setText(temp); setPadding(0,c.dp(6),0,c.dp(4)) })
                listOfNotNull(
                    cur?.text("humidity")?.let { "Humidity: $it" }, cur?.text("wind")?.let { "Wind: $it" },
                    d.text("humidity")?.let { "Humidity: $it" }, d.text("wind")?.let { "Wind: $it" }
                ).forEach { col.addView(caption(ctx, c, it)) }
                d.arrObjs("forecast").forEach { f -> col.addView(row(ctx, c, f.text("day","date") ?: "", listOfNotNull(f.text("condition"), f.text("temp"), f.text("high"), f.text("low")).joinToString(" · "))) }
                addBody(col)
            }
            "sports_card" -> shellWith().also { col ->
                col.addView(c.contained(16.5f, c.primary, c.f.displaySemi, selectable = true).apply { setText(d.text("title") ?: listOfNotNull(d.text("team1","home"), d.text("team2","away")).joinToString(" vs ")) })
                d.text("score","result")?.let { col.addView(c.contained(22f, c.accent, c.f.displayBold).apply { setText(it); gravity = Gravity.CENTER; setPadding(0,c.dp(8),0,c.dp(8)) }) }
                d.text("status","time","venue")?.let { col.addView(caption(ctx, c, it)) }
                addBody(col)
            }
            "product_card" -> shellWith().also { col ->
                val iv = ImageView(ctx).apply { layoutParams = LinearLayout.LayoutParams(c.dp(140), c.dp(140)); scaleType = ImageView.ScaleType.CENTER_CROP }
                loadImage(ctx, iv, src(d)); col.addView(iv)
                col.addView(c.contained(16.5f, c.primary, c.f.displaySemi, selectable = true, maxLines = 2, ellipsize = true).apply { setText(d.text("name","title") ?: "Product") })
                d.text("price")?.let { col.addView(c.contained(17f, c.success, c.f.displayBold).apply { setText(it); setPadding(0,c.dp(2),0,c.dp(2)) }) }
                d.text("rating")?.let { col.addView(caption(ctx, c, "★ $it")) }
                addBody(col)
                d.text("url","href")?.let { u -> col.addView(actionBtn(ctx, c, "View product") { if (!openUrl(ctx, u)) toast(ctx, "Couldn't open link") }) }
            }
            "price_breakdown", "budget_breakdown" -> shellWith().also { col -> col.addView(tableView(ctx, c, pal, d)) }
            "recommendation_shortlist" -> shellWith().also { col ->
                addBody(col)
                itemsOf(d).forEachIndexed { i, r -> col.addView(bullet(ctx, c, pal, listOfNotNull("${i+1}. ${itemTitle(r)}", itemBody(r)).joinToString(" — "), "★")) }
            }
            "reservation_summary", "event_schedule", "reminder_calendar" -> shellWith().also { col ->
                listOf("title" to "Title", "date" to "Date", "time" to "Time", "location" to "Where", "venue" to "Where", "attendees" to "Attendees", "reference" to "Ref", "status" to "Status", "price" to "Price").forEach { (k, l) -> d.text(k)?.let { col.addView(row(ctx, c, l, it)) } }
                addBody(col)
                itemsOf(d).forEach { e -> col.addView(bullet(ctx, c, pal, listOfNotNull(itemTitle(e), e.text("date"), e.text("time")).filter { it.isNotBlank() }.joinToString(" · "))) }
                if (b.type == "reminder_calendar") col.addView(actionBtn(ctx, c, "Add to calendar") {
                    val t = d.text("title") ?: "Reminder"; val date = d.text("date") ?: ""
                    val intent = Intent(Intent.ACTION_INSERT).setData(Uri.parse("content://com.android.calendar/events"))
                        .putExtra("title", t).putExtra("eventLocation", d.text("location") ?: "")
                    try { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Throwable) { toast(ctx, "No calendar app found") }
                })
            }
            "delivery_status" -> shellWith().also { col ->
                d.text("status")?.let { col.addView(c.contained(17f, c.accent, c.f.displaySemi, selectable = true).apply { setText(it) }) }
                listOf("order_id" to "Order", "eta" to "ETA", "carrier" to "Carrier", "tracking" to "Tracking").forEach { (k, l) -> d.text(k)?.let { col.addView(row(ctx, c, l, it)) } }
                itemsOf(d).forEach { e -> col.addView(bullet(ctx, c, pal, listOfNotNull(e.text("status","label"), e.text("time","date")).joinToString(" · "))) }
                addBody(col)
            }
            "task_plan" -> shellWith().also { col ->
                itemsOf(d).forEach { t ->
                    val status = t.text("status") ?: if (t.bool("done") == true) "done" else "todo"
                    col.addView(bullet(ctx, c, pal, "[${status.uppercase(Locale.ROOT)}] " + listOfNotNull(itemTitle(t), itemBody(t)).joinToString(" — "), if (status == "done") "✓" else "○"))
                }
                stringsOf(d,"tasks").forEach { col.addView(bullet(ctx, c, pal, it, "○")) }
                addBody(col)
            }
            "agent_activity" -> shellWith().also { col ->
                addBody(col)
                itemsOf(d).forEach { e -> col.addView(bullet(ctx, c, pal, listOfNotNull(e.text("status"), itemTitle(e).ifBlank { e.text("label") ?: "" }, itemBody(e)).filter { it.isNotBlank() }.joinToString(" — "))) }
                d.text("progress")?.let { col.addView(caption(ctx, c, it)) }
            }
            "meeting_minutes" -> shellWith().also { col ->
                listOf("title" to "Meeting", "date" to "Date", "attendees" to "Attendees").forEach { (k, l) -> d.text(k)?.let { col.addView(row(ctx, c, l, it)) } }
                stringsOf(d,"decisions").forEach { col.addView(bullet(ctx, c, pal, it, "✓")) }
                stringsOf(d,"action_items","actions").forEach { col.addView(bullet(ctx, c, pal, it, "→")) }
                stringsOf(d,"agenda").forEach { col.addView(bullet(ctx, c, pal, it)) }
                addBody(col)
            }
            "tool_status" -> shellWith().also { col ->
                d.str("status")?.let { st -> col.addView(c.contained(15.5f, c.accent2, c.f.sansSemi).apply { setText(st) }) }
                addBody(col)
                val prog = d.num("progress")?.toInt()
                if (prog != null) col.addView(ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; setProgress(prog.coerceIn(0, 100)) })
                else col.addView(ProgressBar(ctx).apply { isIndeterminate = true })
            }
            else -> shellWith().also { col ->
                addBody(col)
                itemsOf(d).forEach { e -> col.addView(bullet(ctx, c, pal, listOfNotNull(itemTitle(e), itemBody(e)).joinToString(" — "))) }
                stringsOf(d,"items","points").forEach { col.addView(bullet(ctx, c, pal, it)) }
                b.fallbackText?.let { col.addView(bodyText(ctx, c, it)) }
            }
        }.also { addActions(it as LinearLayout); citationsInto(it); b.accessibilityLabel?.takeIf { it.isNotBlank() }?.let { it2 -> it.contentDescription = it2 } }
    }

    // ---------- sub-renderers ----------
    private fun calloutView(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, d: JsonObject, variantRaw: String): LinearLayout {
        val v = variantRaw.lowercase(Locale.ROOT)
        val color = when (v) { "warning","warn","caution" -> c.warning; "error","danger" -> c.error; "success","tip" -> c.success; "key_takeaway","important" -> c.accent2; else -> c.accent }
        val icon = when (v) { "warning","warn","caution" -> "ic_dyn_warn"; "error","danger" -> "ic_dyn_error"; "success" -> "ic_dyn_quiz"; "tip" -> "ic_dyn_bolt"; "key_takeaway" -> "ic_dyn_star"; "important" -> "ic_dyn_info"; else -> "ic_dyn_info" }
        val col = shellTyped(ctx, c, icon, d.text("title")?.takeIf { it.isNotBlank() }, color)
        col.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE; cornerRadius = c.dp(20).toFloat()
            setColor(ColorUtils.setAlphaComponent(color, if (c.light) 28 else 38))
            setStroke(c.dp(1), ColorUtils.setAlphaComponent(color, 150))
        }
        val body = d.text("body","text","content","message","note","summary") ?: ""
        if (body.isNotBlank()) {
            val rowL = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            val bar = View(ctx).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = c.dp(2).toFloat(); setColor(color) }
            }
            rowL.addView(bar, LinearLayout.LayoutParams(c.dp(4), ViewGroup.LayoutParams.MATCH_PARENT).apply { rightMargin = c.dp(12) })
            val tv = c.contained(15.5f, c.primary, c.f.sans, selectable = true).apply { setText(md.render(body, ctx, pal)); setLineSpacing(0f, 1.25f) }
            rowL.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            col.addView(rowL)
        }
        return col
    }

    private fun expandable(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, head: String, body: String): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, c.dp(6), 0, c.dp(6)) }
        val bodyTv = mdText(ctx, c, pal, body) ?: bodyText(ctx, c, body)
        bodyTv.visibility = View.GONE
        val headBtn = c.contained(15f, c.primary, c.f.sansSemi).apply {
            setText(head)
            setPadding(0, c.dp(10), 0, c.dp(10)); minHeight = dp(ctx, 48); gravity = Gravity.CENTER_VERTICAL
            isClickable = true; isFocusable = true
            setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.ic_dyn_chevron, 0)
            compoundDrawableTintList = ColorStateList.valueOf(c.secondary)
            compoundDrawablePadding = dp(ctx, 8)
            setOnClickListener {
                val open = bodyTv.visibility != View.VISIBLE
                bodyTv.visibility = if (open) View.VISIBLE else View.GONE
                // Swap chevron direction instead of rotating the whole row.
                setCompoundDrawablesWithIntrinsicBounds(0, 0, if (open) R.drawable.ic_chevron_up else R.drawable.ic_dyn_chevron, 0)
            }
        }
        col.addView(headBtn); col.addView(bodyTv); return col
    }

    private fun copyRow(ctx: Context, c: Chrome, col: LinearLayout, text: String) {
        if (text.isBlank()) return
        col.addView(copyBtn(ctx, c, "Copy", text), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(8) })
    }

    private fun codeLike(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, d: JsonObject, label: String): LinearLayout {
        val col = shellTyped(ctx, c, "ic_dyn_terminal", d.text("title") ?: label, c.accent)
        val out = d.text("output","text","content","code") ?: ""
        val tv = TextView(ctx).apply {
            setText(out); typeface = c.f.mono; textSize = 13.5f; setTextColor(c.primary)
            setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12)); setLineSpacing(0f, 1.25f)
            setTextIsSelectable(true); includeFontPadding = false
            breakStrategy = android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY
            hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
        }
        val panel = FrameLayout(ctx).apply { background = c.panelBg(); clipToOutline = true }
        val sv = DrawerAwareHorizontalScrollView(ctx); sv.addView(tv)
        panel.addView(sv); col.addView(panel)
        copyRow(ctx, c, col, out); return col
    }

    private fun diffText(ctx: Context, c: Chrome, src: String, color: Int): TextView = TextView(ctx).apply {
        setText(src); typeface = c.f.mono; textSize = 13.5f; setTextColor(color)
        setPadding(c.dp(14), c.dp(10), c.dp(14), c.dp(10)); setTextIsSelectable(true)
        setLineSpacing(0f, 1.25f); includeFontPadding = false
        breakStrategy = android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY
        hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
        background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = c.dp(16).toFloat(); setColor(ColorUtils.setAlphaComponent(color, 26)); setStroke(c.dp(1), ColorUtils.setAlphaComponent(color, 90)) }
    }

    private fun flowchartView(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, d: JsonObject, architecture: Boolean): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val nodes = d.arrObjs("nodes").ifEmpty { itemsOf(d) }
        if (nodes.isEmpty()) {
            stringsOf(d,"steps","nodes").forEachIndexed { i, s -> col.addView(bullet(ctx, c, pal, s, "${i+1}.")) }
            if (col.childCount == 0) d.text("content","text")?.let { mdText(ctx, c, pal, it)?.let { t -> col.addView(t) } }
            return col
        }
        val edges = d.arrObjs("edges").associateBy { it.text("from","source") ?: "" }
        nodes.forEachIndexed { i, n ->
            val kind = (n.text("kind","type") ?: "").lowercase(Locale.ROOT)
            val label = itemTitle(n).ifBlank { itemBody(n) }
            val chipColor = when (kind) { "start","end" -> c.success; "decision" -> c.warning; else -> c.accent }
            val chip = c.contained(14.5f, c.primary, c.f.sansSemi, selectable = true).apply {
                setText(label); gravity = Gravity.CENTER
                setPadding(c.dp(16), c.dp(10), c.dp(16), c.dp(10)); background = c.chipBg(chipColor)
            }
            val wrap = FrameLayout(ctx); wrap.addView(chip, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
            col.addView(wrap)
            if (i < nodes.lastIndex) {
                val edge = edges[n.text("id") ?: ""]
                val arrowLabel = edge?.text("label") ?: ""
                col.addView(c.contained(13f, c.secondary, c.f.sansMed).apply { setText("↓" + if (arrowLabel.isNotBlank()) " $arrowLabel" else ""); gravity = Gravity.CENTER; setPadding(0,c.dp(2),0,c.dp(2)) })
            }
        }
        d.text("caption","note")?.let { col.addView(caption(ctx, c, it)) }
        // Zoom affordance: horizontal pan for wide flows is handled by scroll; offer copy fallback.
        copyRow(ctx, c, col, nodes.joinToString(" → ") { it.text("label","title","text") ?: "" })
        return col
    }

    private fun tableView(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, d: JsonObject): View {
        fun optArr(vararg keys: String): List<String> {
            for (k in keys) {
                val arr = d.getAsJsonArray(k) ?: continue
                val vals = arr.mapNotNull { el -> when { el.isJsonPrimitive -> el.asText().takeIf { it.isNotBlank() }; el.isJsonObject -> el.asJsonObject.text("label","title","name","text","header")?.takeIf { it.isNotBlank() }; else -> null } }
                if (vals.isNotEmpty()) return vals
            }
            return emptyList()
        }
        var headers = optArr("columns", "headers", "header", "fields", "column_names")
        val rowObjs = d.arrObjs("rows").ifEmpty { d.arrObjs("data").ifEmpty { d.arrObjs("records") } }
        val rowArrs: List<List<String>> = listOf("rows", "data", "records", "values").firstNotNullOfOrNull { k ->
            val a = d.getAsJsonArray(k) ?: return@firstNotNullOfOrNull null
            if (a.any { it.isJsonArray }) a.filter { it.isJsonArray }.map { row -> row.asJsonArray.map { it.asText() } }.takeIf { it.isNotEmpty() } else null
        } ?: emptyList()
        val items = itemsOf(d)
        if (headers.isEmpty()) {
            val firstObj = rowObjs.firstOrNull() ?: items.firstOrNull()
            if (firstObj != null) {
                headers = firstObj.entrySet().map { it.key }.filter { it !in setOf("cells") }
            }
        }
        if (headers.isEmpty() && rowArrs.isNotEmpty()) headers = (0 until (rowArrs.maxOfOrNull { it.size } ?: 0)).map { "Column ${it + 1}" }
        val allRows: List<List<String>> = when {
            rowArrs.isNotEmpty() -> rowArrs
            rowObjs.isNotEmpty() -> rowObjs.map { r ->
                val cells = r.getAsJsonArray("cells")?.map { it.asText() }.orEmpty()
                if (cells.isNotEmpty()) cells else {
                    val keys = if (headers.isNotEmpty()) headers.map { h -> headersKeyMatch(r, h) } else r.entrySet().map { it.key }
                    keys.map { k -> r.get(k)?.asText()?.takeIf { it.isNotBlank() } ?: "—" }
                }
            }
            items.isNotEmpty() -> items.map { r ->
                val cells = r.getAsJsonArray("cells")?.map { it.asText() }.orEmpty()
                if (cells.isNotEmpty()) cells else listOf(itemTitle(r), itemBody(r)).filter { it.isNotBlank() }
            }
            else -> emptyList()
        }
        val colCount = maxOf(headers.size, allRows.maxOfOrNull { it.size } ?: 0)
        val gridPanel = FrameLayout(ctx).apply { background = c.panelBg(); clipToOutline = true }
        val hsv = DrawerAwareHorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = true }
        val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun cell(text: String, header: Boolean, firstCol: Boolean, zebra: Boolean): TextView = c.contained(
            if (header) 11.5f else 14f,
            if (header) c.accent else if (firstCol) c.accent2 else c.primary,
            if (header) c.f.hudBold else if (firstCol) c.f.sansSemi else c.f.sans,
            selectable = true
        ).apply {
            setText(text.ifBlank { "—" })
            if (header) letterSpacing = 0.07f
            setPadding(c.dp(13), c.dp(10), c.dp(16), c.dp(10)); minWidth = c.dp(112); setLineSpacing(0f, 1.22f)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(ColorUtils.setAlphaComponent(if (header) c.accent else c.muted, if (header) 40 else if (zebra) 22 else 8))
            }
        }
        fun dividerRow(color: Int) = View(ctx).apply { setBackgroundColor(ColorUtils.setAlphaComponent(color, 90)) }
        if (headers.isNotEmpty()) {
            val hr = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            (0 until colCount).forEach { i -> hr.addView(cell(headers.getOrElse(i) { "Column ${i + 1}" }, true, i == 0, false)) }
            grid.addView(hr)
            grid.addView(dividerRow(c.accent), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(1)))
        }
        allRows.forEachIndexed { ri, values ->
            val rr = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            (0 until colCount).forEach { i -> rr.addView(cell(values.getOrElse(i) { "—" }, false, i == 0, zebra = ri % 2 == 1)) }
            grid.addView(rr)
            grid.addView(dividerRow(c.muted), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(1)))
        }
        if (grid.childCount == 0) {
            d.text("content", "text", "body")?.let { mdText(ctx, c, pal, it)?.let { t -> grid.addView(t) } }
        }
        hsv.addView(grid); gridPanel.addView(hsv)
        return gridPanel
    }

    private fun headersKeyMatch(row: JsonObject, header: String): String {
        if (row.has(header)) return header
        val norm = Regex("[^a-z0-9]").replace(header.lowercase(Locale.ROOT), "_").trim('_')
        if (row.has(norm)) return norm
        return row.entrySet().firstOrNull { it.key.equals(header, ignoreCase = true) }?.key ?: norm
    }

    private fun chartView(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, d: JsonObject, type: String): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val series = d.arrObjs("series")
        fun points(obj: JsonObject): List<Pair<String, Double>> {
            val arr = obj.getAsJsonArray("data")?.let { a ->
                a.filter { el -> el.isJsonObject }.map { el ->
                    val o = el.asJsonObject
                    Triple(o.text("label", "name", "x") ?: "", o.num("value") ?: o.num("y") ?: 0.0, o.text("unit") ?: "")
                }
            }.orEmpty()
            if (arr.isNotEmpty()) return arr.map { it.first to it.second }
            val pts = obj.arrObjs("points")
            if (pts.isNotEmpty()) return pts.map { (it.text("label","name","x") ?: "") to (it.num("value") ?: it.num("y") ?: 0.0) }
            return emptyList()
        }
        val allPoints = mutableListOf<Pair<String, Double>>()
        if (series.isNotEmpty()) series.forEach { allPoints += points(it) }
        if (allPoints.isEmpty()) allPoints += points(d)
        if (allPoints.isEmpty()) itemsOf(d).forEach { allPoints += (itemTitle(it) to (it.num("value") ?: 0.0)) }
        if (allPoints.isEmpty()) {
            d.text("content","text")?.let { mdText(ctx, c, pal, it)?.let { t -> col.addView(t) } }
            return col
        }
        val maxV = (allPoints.maxOfOrNull { it.second } ?: 1.0).takeIf { it > 0 } ?: 1.0
        val total = allPoints.sumOf { it.second }.takeIf { it > 0 } ?: 1.0
        val unit = d.text("unit") ?: ""
        when (type) {
            "pie_donut_chart", "budget_breakdown" -> {
                allPoints.forEach { (label, v) ->
                    val pct = (v / total * 100).toInt()
                    col.addView(row(ctx, c, label, "$v$unit · $pct%"))
                    val bar = View(ctx).apply {
                        background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = c.dp(4).toFloat(); setColor(c.accent) }
                    }
                    val lp = LinearLayout.LayoutParams((c.dp(220) * (v / maxV)).toInt().coerceAtLeast(c.dp(6)), c.dp(8)); lp.bottomMargin = c.dp(6)
                    col.addView(bar, lp)
                }
            }
            "line_chart" -> {
                col.addView(c.contained(14f, c.primary, c.f.sansMed, selectable = true).apply { setText(allPoints.joinToString("  →  ") { "${it.first}: ${it.second}" }); setPadding(0,c.dp(6),0,c.dp(6)); setLineSpacing(0f, 1.2f) })
                pointsSpark(ctx, c, col, allPoints, maxV)
            }
            else -> { // bar
                allPoints.take(24).forEach { (label, v) ->
                    col.addView(row(ctx, c, label, "$v$unit"))
                    val bar = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = c.dp(5).toFloat(); setColor(c.accent) } }
                    val lp = LinearLayout.LayoutParams((c.dp(260) * (v / maxV)).toInt().coerceAtLeast(c.dp(4)), c.dp(12)); lp.bottomMargin = c.dp(8)
                    col.addView(bar, lp)
                }
            }
        }
        d.text("caption","note","summary")?.let { col.addView(caption(ctx, c, it)) }
        copyRow(ctx, c, col, allPoints.joinToString("\n") { "${it.first}: ${it.second}$unit" })
        return col
    }

    private fun pointsSpark(ctx: Context, c: Chrome, col: LinearLayout, pts: List<Pair<String, Double>>, maxV: Double) {
        val hsv = DrawerAwareHorizontalScrollView(ctx); val inner = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        pts.forEach { (label, v) ->
            val cellCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(c.dp(6),0,c.dp(6),0) }
            val bar = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = c.dp(4).toFloat(); setColor(c.accent2) } }
            cellCol.addView(bar, LinearLayout.LayoutParams(c.dp(14), (c.dp(90) * (v/maxV)).toInt().coerceAtLeast(c.dp(4))))
            cellCol.addView(c.contained(11f, c.secondary, c.f.sansMed, maxLines = 1, ellipsize = true).apply { setText(label) })
            inner.addView(cellCol)
        }
        hsv.addView(inner); col.addView(hsv)
    }

    private fun flashcardsView(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, d: JsonObject, b: DynamicBlock): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val cards = itemsOf(d)
        if (cards.isEmpty()) { mdText(ctx, c, pal, d.text("content","text") ?: "")?.let { col.addView(it) }; return col }
        var idx = 0; var flipped = false
        val progress = labelCaps(ctx, c, "", c.secondary)
        val cardTv = c.contained(18f, c.primary, c.f.serifSemi, selectable = true).apply {
            gravity = Gravity.CENTER; minHeight = c.dp(130)
            setPadding(c.dp(20), c.dp(20), c.dp(20), c.dp(20))
            setLineSpacing(0f, 1.3f)
            background = c.panelBg()
            contentDescription = "Flashcard. Tap to flip."
        }
        fun show() {
            val item = cards[idx]
            progress.setText("Card ${idx+1} of ${cards.size}")
            cardTv.setText(if (flipped) (item.text("back","answer") ?: itemBody(item)) else (item.text("front","question","term") ?: itemTitle(item)))
            cardTv.contentDescription = if (flipped) "Back of card" else "Front of card. Tap to flip."
        }
        cardTv.setOnClickListener { flipped = !flipped; show() }
        show()
        col.addView(progress); col.addView(cardTv)
        val nav = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        nav.addView(actionBtn(ctx, c, "← Prev") { idx = (idx - 1 + cards.size) % cards.size; flipped = false; show() })
        nav.addView(actionBtn(ctx, c, "Flip") { flipped = !flipped; show() })
        nav.addView(actionBtn(ctx, c, "Next →") { idx = (idx + 1) % cards.size; flipped = false; show() })
        col.addView(nav); return col
    }

    private fun quizView(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, d: JsonObject, b: DynamicBlock, respId: String): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val qs = itemsOf(d)
        if (qs.isEmpty()) { mdText(ctx, c, pal, d.text("content","text") ?: "")?.let { col.addView(it) }; return col }
        var idx = 0; var score = 0; var answered = false
        val scoreTv = labelCaps(ctx, c, "", c.secondary)
        val qTv = c.contained(17f, c.primary, c.f.displaySemi, selectable = true).apply { setPadding(0,c.dp(6),0,c.dp(6)); setLineSpacing(0f, 1.25f) }
        val checkBtn = actionBtn(ctx, c, "Check answer").apply { isEnabled = false }
        val rg = RadioGroup(ctx).apply { setOnCheckedChangeListener { _, checkedId -> checkBtn.isEnabled = checkedId != -1 } }
        val fb = c.contained(14.5f, c.primary, c.f.sans).apply { setPadding(0,c.dp(6),0,c.dp(6)); setLineSpacing(0f, 1.25f) }
        val nextBtn = actionBtn(ctx, c, "Next question →")
        fun load() {
            answered = false; fb.setText(""); rg.removeAllViews(); nextBtn.visibility = View.GONE; checkBtn.visibility = View.VISIBLE; checkBtn.isEnabled = false
            val q = qs[idx]
            scoreTv.setText("Question ${idx+1} of ${qs.size} · Score $score")
            qTv.setText(q.text("question","title","prompt") ?: itemBody(q))
            val opts = q.getAsJsonArray("options")?.strings().orEmpty().ifEmpty { stringsOf(q,"options","choices") }
            opts.forEach { o -> rg.addView(RadioButton(ctx).apply { setText(o); setTextColor(c.primary); typeface = c.f.sans; textSize = 15f; minHeight = dp(ctx,52); setLineSpacing(0f, 1.2f) }) }
        }
        checkBtn.setOnClickListener {
            if (answered) return@setOnClickListener
            val q = qs[idx]
            val selId = rg.checkedRadioButtonId
            if (selId == -1) { toast(ctx, "Select an answer first"); return@setOnClickListener }
            val sel = rg.findViewById<RadioButton>(selId)?.text?.toString() ?: ""
            val opts = q.getAsJsonArray("options")?.strings().orEmpty().ifEmpty { stringsOf(q, "options", "choices") }
            val correctText = q.text("correct","answer","correct_answer","correct_option") ?: ""
            fun resolveIdx(raw: String): Int? {
                val t = raw.trim().uppercase(Locale.ROOT)
                if (t.length == 1 && t[0] in 'A'..'Z') return t[0] - 'A'
                val n = t.toIntOrNull() ?: return null
                // 0-based when it lands inside the list, otherwise treat as 1-based display number.
                return if (n in opts.indices) n else if ((n - 1) in opts.indices) n - 1 else null
            }
            val correctIdx = (q.num("correct_index") ?: q.num("answer_index") ?: q.num("correct_option_index"))?.toInt()
                ?: q.text("correct_index","answer_index")?.let { resolveIdx(it) }
                ?: resolveIdx(correctText)
            val correctAnswer = when {
                correctIdx != null && correctIdx in opts.indices -> opts[correctIdx]
                correctText.isNotBlank() && opts.any { it.equals(correctText, ignoreCase = true) } -> correctText
                correctText.isNotBlank() -> correctText
                else -> opts.getOrNull(0) ?: ""
            }
            val isRight = when {
                correctIdx != null && correctIdx in opts.indices -> sel.equals(opts[correctIdx], ignoreCase = true)
                correctAnswer.isNotBlank() -> sel.equals(correctAnswer, ignoreCase = true)
                else -> false
            }
            answered = true
            if (isRight) score++
            val expl = q.text("explanation","feedback") ?: ""
            fb.setText((if (isRight) "✓ Correct!" else "✗ Not quite. Correct answer: $correctAnswer") + if (expl.isNotBlank()) "\n$expl" else "")
            fb.setTextColor(if (isRight) c.success else c.error)
            scoreTv.setText("Question ${idx+1} of ${qs.size} · Score $score")
            checkBtn.visibility = View.GONE; nextBtn.visibility = View.VISIBLE
            if (idx == qs.lastIndex) nextBtn.setText("Finished — Score: $score/${qs.size}")
        }
        nextBtn.setOnClickListener {
            if (idx < qs.lastIndex) { idx++; load() } else toast(ctx, "Quiz complete: $score/${qs.size}")
        }
        load()
        col.addView(scoreTv); col.addView(qTv); col.addView(rg); col.addView(fb); col.addView(checkBtn); col.addView(nextBtn)
        return col
    }

    private fun sourceStrip(ctx: Context, c: Chrome, cites: List<JsonObject>): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, c.dp(6), 0, c.dp(2)) }
        col.addView(labelCaps(ctx, c, "Sources", c.secondary).apply { setPadding(0,0,0,c.dp(4)) })
        cites.take(8).forEach { s ->
            val title = s.text("title","name") ?: s.text("url","href") ?: "Source"
            val rowBtn = c.contained(14f, c.accent, c.f.sansSemi, selectable = true).apply {
                setText(title); setPadding(0, c.dp(8), 0, c.dp(8)); minHeight = dp(ctx,44); gravity = Gravity.CENTER_VERTICAL
                setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.ic_dyn_arrow, 0)
                compoundDrawableTintList = ColorStateList.valueOf(c.accent)
                compoundDrawablePadding = dp(ctx, 6)
                isClickable = true; isFocusable = true
                setOnClickListener { val u = s.text("url","href"); if (!openUrl(ctx, u)) toast(ctx, "Couldn't open source") }
            }
            col.addView(rowBtn)
            s.text("snippet","date")?.let { col.addView(caption(ctx, c, it)) }
        }
        return col
    }

    private fun share(ctx: Context, text: String) {
        try {
            val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            ctx.startActivity(Intent.createChooser(i, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) { toast(ctx, "Sharing unavailable") }
    }

    private fun iconFor(type: String): String = when (type) {
        "rich_text" -> "ic_dyn_text"; "definition_card" -> "ic_dyn_book"; "callout", "key_takeaway" -> "ic_dyn_star"
        "step_by_step" -> "ic_dyn_steps"; "faq" -> "ic_dyn_help"; "pros_cons" -> "ic_dyn_scale"
        "comparison_table", "product_comparison", "spreadsheet_preview", "source_comparison" -> "ic_dyn_compare"
        "timeline" -> "ic_dyn_clock"; "formula_card" -> "ic_dyn_formula"; "equation_reaction" -> "ic_dyn_science"
        "flowchart", "architecture_diagram" -> "ic_dyn_flow"; "mind_map" -> "ic_dyn_mind"; "flashcards" -> "ic_dyn_cards"
        "quiz" -> "ic_dyn_quiz"; "worked_example" -> "ic_dyn_pen"; "labeled_diagram" -> "ic_dyn_eye"
        "code_block" -> "ic_dyn_code"; "terminal_output" -> "ic_dyn_terminal"; "code_diff" -> "ic_dyn_diff"
        "bar_chart" -> "ic_dyn_chart"; "line_chart" -> "ic_dyn_line"; "pie_donut_chart", "budget_breakdown" -> "ic_dyn_pie"
        "statistics_card" -> "ic_dyn_stats"; "map_card", "place_map_detail" -> "ic_dyn_pin"
        "image_gallery", "image_generation_result", "creative_moodboard", "image_analysis" -> "ic_dyn_image"
        "file_card", "document_card", "slide_preview" -> "ic_dyn_file"
        "audio_card" -> "ic_dyn_audio"; "voice_session" -> "ic_dyn_wave"; "video_card" -> "ic_dyn_video"
        "checklist" -> "ic_dyn_check"; "direct_answer" -> "ic_dyn_bolt"; "conversational_reply" -> "ic_dyn_mic"
        "clarification" -> "ic_dyn_help"; "uncertainty_note" -> "ic_dyn_info"; "citation_source" -> "ic_dyn_quote"
        "search_results" -> "ic_dyn_search"; "news_update" -> "ic_dyn_news"; "explanation_level" -> "ic_dyn_steps"
        "article_summary", "document_summary" -> "ic_dyn_doc"; "research_brief" -> "ic_dyn_search"
        "fact_check" -> "ic_dyn_scale"; "glossary" -> "ic_dyn_book"; "translation_view" -> "ic_dyn_globe"
        "transcript", "ocr_text" -> "ic_dyn_text"; "study_guide" -> "ic_dyn_book"
        "product_card" -> "ic_dyn_cart"; "business_card" -> "ic_dyn_pin"; "price_breakdown" -> "ic_dyn_tag"
        "recommendation_shortlist" -> "ic_dyn_star"; "reservation_summary" -> "ic_dyn_ticket"
        "delivery_status" -> "ic_dyn_truck"; "weather_card" -> "ic_dyn_sun"; "sports_card" -> "ic_dyn_trophy"
        "conversion_card" -> "ic_dyn_swap"; "travel_itinerary" -> "ic_dyn_plane"; "route_directions" -> "ic_dyn_route"
        "event_schedule" -> "ic_dyn_calendar"; "task_plan" -> "ic_dyn_tasks"; "agent_activity" -> "ic_dyn_refresh"
        "approval_confirmation" -> "ic_dyn_quiz"; "reminder_calendar" -> "ic_dyn_clock"; "message_draft" -> "ic_dyn_mail"
        "meeting_minutes" -> "ic_dyn_doc"; "poll" -> "ic_dyn_check"; "multimodal_input" -> "ic_dyn_grid"
        "loading_state" -> "ic_dyn_refresh"; "tool_status" -> "ic_dyn_terminal"; "error_retry" -> "ic_dyn_error"
        "offline_notice" -> "ic_dyn_warn"; "permission_explanation" -> "ic_dyn_lock"; "safety_boundary" -> "ic_dyn_lock"
        "privacy_control" -> "ic_dyn_lock"; "empty_state" -> "ic_dyn_info"; "unsupported_fallback" -> "ic_dyn_info"
        "artifact_workspace" -> "ic_dyn_grid"
        else -> "ic_dyn_info"
    }

    private fun iconRes(key: String): Int = when (key) {
        "ic_dyn_bolt" -> R.drawable.ic_dyn_bolt; "ic_dyn_book" -> R.drawable.ic_dyn_book
        "ic_dyn_steps" -> R.drawable.ic_dyn_steps; "ic_dyn_help" -> R.drawable.ic_dyn_help
        "ic_dyn_compare" -> R.drawable.ic_dyn_compare; "ic_dyn_clock" -> R.drawable.ic_dyn_clock
        "ic_dyn_formula" -> R.drawable.ic_dyn_formula; "ic_dyn_science" -> R.drawable.ic_dyn_science
        "ic_dyn_flow" -> R.drawable.ic_dyn_flow; "ic_dyn_mind" -> R.drawable.ic_dyn_mind
        "ic_dyn_cards" -> R.drawable.ic_dyn_cards; "ic_dyn_quiz" -> R.drawable.ic_dyn_quiz
        "ic_dyn_pen" -> R.drawable.ic_dyn_pen; "ic_dyn_image" -> R.drawable.ic_dyn_image
        "ic_dyn_code" -> R.drawable.ic_dyn_code; "ic_dyn_terminal" -> R.drawable.ic_dyn_terminal
        "ic_dyn_diff" -> R.drawable.ic_dyn_diff; "ic_dyn_chart" -> R.drawable.ic_dyn_chart
        "ic_dyn_line" -> R.drawable.ic_dyn_line; "ic_dyn_pie" -> R.drawable.ic_dyn_pie
        "ic_dyn_stats" -> R.drawable.ic_dyn_stats; "ic_dyn_pin" -> R.drawable.ic_dyn_pin
        "ic_dyn_file" -> R.drawable.ic_dyn_file; "ic_dyn_audio" -> R.drawable.ic_dyn_audio
        "ic_dyn_video" -> R.drawable.ic_dyn_video; "ic_dyn_check" -> R.drawable.ic_dyn_check
        "ic_dyn_doc" -> R.drawable.ic_dyn_doc; "ic_dyn_quote" -> R.drawable.ic_dyn_quote
        "ic_dyn_search" -> R.drawable.ic_dyn_search; "ic_dyn_news" -> R.drawable.ic_dyn_news
        "ic_dyn_globe" -> R.drawable.ic_dyn_globe; "ic_dyn_sun" -> R.drawable.ic_dyn_sun
        "ic_dyn_cart" -> R.drawable.ic_dyn_cart; "ic_dyn_tag" -> R.drawable.ic_dyn_tag
        "ic_dyn_star" -> R.drawable.ic_dyn_star; "ic_dyn_calendar" -> R.drawable.ic_dyn_calendar
        "ic_dyn_ticket" -> R.drawable.ic_dyn_ticket; "ic_dyn_truck" -> R.drawable.ic_dyn_truck
        "ic_dyn_plane" -> R.drawable.ic_dyn_plane; "ic_dyn_route" -> R.drawable.ic_dyn_route
        "ic_dyn_trophy" -> R.drawable.ic_dyn_trophy; "ic_dyn_swap" -> R.drawable.ic_dyn_swap
        "ic_dyn_tasks" -> R.drawable.ic_dyn_tasks; "ic_dyn_warn" -> R.drawable.ic_dyn_warn
        "ic_dyn_info" -> R.drawable.ic_dyn_info; "ic_dyn_error" -> R.drawable.ic_dyn_error
        "ic_dyn_lock" -> R.drawable.ic_dyn_lock; "ic_dyn_refresh" -> R.drawable.ic_dyn_refresh
        "ic_dyn_play" -> R.drawable.ic_dyn_play; "ic_dyn_pause" -> R.drawable.ic_dyn_pause
        "ic_dyn_copy" -> R.drawable.ic_dyn_copy; "ic_dyn_chevron" -> R.drawable.ic_dyn_chevron
        "ic_dyn_mic" -> R.drawable.ic_dyn_mic; "ic_dyn_wave" -> R.drawable.ic_dyn_wave
        "ic_dyn_mail" -> R.drawable.ic_dyn_mail; "ic_dyn_grid" -> R.drawable.ic_dyn_grid
        "ic_dyn_eye" -> R.drawable.ic_dyn_eye; "ic_dyn_text" -> R.drawable.ic_dyn_text
        "ic_dyn_scale" -> R.drawable.ic_dyn_scale
        else -> R.drawable.ic_dyn_info
    }
}
