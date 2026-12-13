package com.jarvis.assistant.ui.chat.dynamic

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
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
import androidx.core.graphics.ColorUtils
import com.google.gson.JsonObject
import com.jarvis.assistant.ui.chat.AnswerPalette
import com.jarvis.assistant.ui.chat.ChatThemeColors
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
import java.util.Locale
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

    fun bind(container: LinearLayout, response: DynamicResponse?, streaming: Boolean, palette: AnswerPalette.Palette, onAction: ((String, JsonObject) -> Unit)? = null) {
        container.removeAllViews()
        if (response == null) { container.visibility = View.GONE; return }
        container.visibility = View.VISIBLE
        val ctx = container.context
        val chrome = Chrome(ctx, palette)
        if (streaming) {
            val live = TextView(ctx).apply {
                setText("● Live response…"); textSize = 11f; setTextColor(chrome.accent); setPadding(0, dp(ctx,4), 0, dp(ctx,6))
            }
            container.addView(live)
        }
        for ((idx, block) in response.blocks.withIndex()) {
            val card = safeBlock(ctx, block, chrome, palette, response, onAction)
            card?.let {
                it.tag = "dyn:${response.responseId}:${block.id}"
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.topMargin = if (idx == 0) 0 else chrome.dp(10)
                container.addView(it, lp)
            }
        }
        if (response.citations.isNotEmpty() && response.blocks.none { it.type == "citation_source" }) {
            container.addView(sourceStrip(ctx, chrome, response.citations.take(8)))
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
    private class Chrome(val ctx: Context, val pal: AnswerPalette.Palette) {
        val primary = ChatThemeColors.textPrimary(ctx)
        val secondary = ChatThemeColors.textSecondary(ctx)
        val accent = pal.accent
        val accent2 = pal.accent2
        val success = pal.success
        val warning = ChatThemeColors.warning(ctx)
        val error = ChatThemeColors.error(ctx)
        val light = ChatThemeColors.isLight(ctx)
        fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
        fun cardBg(stroke: Int = accent): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE; cornerRadius = dp(18).toFloat()
            setColor(if (light) ColorUtils.setAlphaComponent(Color.WHITE, 235) else ColorUtils.setAlphaComponent(0xFF10151D.toInt(), 235))
            setStroke(dp(1), ColorUtils.setAlphaComponent(stroke, 110))
        }
        fun chipBg(color: Int): GradientDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE; cornerRadius = dp(999).toFloat()
            setColor(ColorUtils.setAlphaComponent(color, 34)); setStroke(dp(1), ColorUtils.setAlphaComponent(color, 150))
        }
    }
    private fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    private fun shell(ctx: Context, c: Chrome, icon: String, title: String?): LinearLayout {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = c.cardBg(); setPadding(c.dp(14), c.dp(12), c.dp(14), c.dp(12)) }
        if (!title.isNullOrBlank()) {
            val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val ic = TextView(ctx).apply { setText(icon); textSize = 15f; setTextColor(c.accent); setPadding(0,0,c.dp(8),0) }
            val tt = TextView(ctx).apply { setText(title); textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary); includeFontPadding = false }
            head.addView(ic); head.addView(tt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            col.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = c.dp(6) })
        }
        return col
    }
    private fun bodyText(ctx: Context, c: Chrome, body: String, selectable: Boolean = true): TextView =
        TextView(ctx).apply { setText(body); textSize = 14.5f; setTextColor(c.primary); setLineSpacing(0f, 1.18f); setTextIsSelectable(selectable); includeFontPadding = false }
    private fun mdText(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, src: String?): TextView? {
        if (src.isNullOrBlank()) return null
        return TextView(ctx).apply { setText(md.render(src, ctx, pal)); textSize = 14.5f; setTextColor(c.primary); setLineSpacing(0f, 1.15f); setTextIsSelectable(true); includeFontPadding = false }
    }
    private fun caption(ctx: Context, c: Chrome, t: String?): TextView? = if (t.isNullOrBlank()) null else TextView(ctx).apply {
        setText(t); textSize = 12f; setTextColor(c.secondary); setPadding(0, c.dp(4), 0, 0); includeFontPadding = false
    }
    private fun row(ctx: Context, c: Chrome, label: String, value: String): View {
        val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, c.dp(3), 0, c.dp(3)) }
        val l = TextView(ctx).apply { setText(label); textSize = 13f; setTextColor(c.secondary) }
        val v = TextView(ctx).apply { setText(value); textSize = 13.5f; setTextColor(c.primary); gravity = Gravity.END; setTextIsSelectable(true )}
        r.addView(l, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); r.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return r
    }
    private fun bullet(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, text: String, glyph: String = "•"): View {
        val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, c.dp(2), 0, c.dp(2)) }
        val g = TextView(ctx).apply { setText(glyph); setTextColor(c.accent); textSize = 14f; setPadding(0,0,c.dp(7),0) }
        val t = mdText(ctx, c, pal, text) ?: bodyText(ctx, c, text)
        r.addView(g); r.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); return r
    }
    private fun copyBtn(ctx: Context, c: Chrome, label: String, text: String): Button = Button(ctx).apply {
        setText(label); textSize = 12f; isAllCaps = false; minHeight = dp(ctx, 40)
        setTextColor(c.accent); background = c.chipBg(c.accent)
        setOnClickListener { copy(ctx, text) }
    }
    private fun actionBtn(ctx: Context, c: Chrome, label: String, color: Int = c.accent, fn: () -> Unit = {}): Button = Button(ctx).apply {
        setText(label); textSize = 13f; isAllCaps = false; minHeight = dp(ctx, 44); setTextColor(color); background = c.chipBg(color)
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
        fun shellWith(t: String? = title) = shell(ctx, c, icon, t)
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
            "rich_text", "conversational_reply" -> shell(ctx, c, icon, if (b.type == "rich_text") title else null).also { col ->
                mdText(ctx, c, pal, d.text("content","text","body") ?: b.fallbackText ?: "")?.let { col.addView(it) }
                copyRow(ctx, c, col, d.text("content","text","body") ?: "")
            }
            "direct_answer" -> shell(ctx, c, "⚡", null).also { col ->
                mdText(ctx, c, pal, d.text("answer","text","content") ?: "")?.let { col.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0,0,0,0) }) }
                (col.getChildAt(0) as? TextView)?.apply { textSize = 16f; typeface = Typeface.DEFAULT_BOLD }
            }
            "key_takeaway" -> calloutView(ctx, c, pal, d, "key_takeaway")
            "callout" -> calloutView(ctx, c, pal, d, d.text("variant","kind") ?: "info")
            "definition_card" -> shellWith().also { col ->
                d.text("definition","simple","short")?.let { col.addView(bodyText(ctx, c, it).apply { typeface = Typeface.DEFAULT_BOLD; textSize = 15f }) }
                addBody(col)
                d.text("example")?.let { col.addView(caption(ctx, c, "Example: $it")) }
                d.text("pronunciation")?.let { col.addView(caption(ctx, c, "Pronunciation: $it")) }
                val rel = stringsOf(d, "related","related_terms","see_also"); if (rel.isNotEmpty()) col.addView(caption(ctx, c, "Related: " + rel.joinToString(" · ")))
                d.str("translation")?.let { col.addView(caption(ctx, c, it)) }
            }
            "step_by_step" -> shellWith().also { col ->
                val steps = itemsOf(d).ifEmpty { stringsOf(d,"steps","items").map { JsonObject().apply { addProperty("text", it) } } }
                steps.forEachIndexed { i, s ->
                    val head = "${i+1}. ${itemTitle(s).ifBlank { itemBody(s).take(60) }}"
                    val rowV = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, c.dp(4), 0, c.dp(4)) }
                    val num = TextView(ctx).apply { setText(head); textSize = 14.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary) }
                    rowV.addView(num)
                    val body = itemBody(s).ifBlank { s.text("detail","note") ?: "" }
                    if (body.isNotBlank() && body != head) mdText(ctx, c, pal, body)?.let { rowV.addView(it) }
                    s.text("formula","equation")?.let { rowV.addView(TextView(ctx).apply { setText(it); textSize = 15f; typeface = Typeface.MONOSPACE; setTextColor(c.accent2); setPadding(0,c.dp(4),0,c.dp(4)) }) }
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
                col.addView(TextView(ctx).apply { setText("✓ Advantages"); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.success); textSize = 14f })
                pros.forEach { col.addView(bullet(ctx, c, pal, it, "✓")) }
                col.addView(TextView(ctx).apply { setText("✗ Disadvantages"); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.error); textSize = 14f; setPadding(0,c.dp(8),0,0) })
                cons.forEach { col.addView(bullet(ctx, c, pal, it, "✗")) }
            }
            "comparison_table", "product_comparison" -> shellWith().also { col -> col.addView(tableView(ctx, c, pal, d)) }
            "timeline" -> shellWith().also { col ->
                itemsOf(d).forEach { e ->
                    val whenTxt = e.text("date","time","when","year") ?: ""
                    val r = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, c.dp(4), 0, c.dp(4)) }
                    val dot = TextView(ctx).apply { setText("●"); setTextColor(c.accent); setPadding(0,0,c.dp(8),0) }
                    val txt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                    if (whenTxt.isNotBlank()) txt.addView(TextView(ctx).apply { setText(whenTxt); textSize = 12f; setTextColor(c.accent2); typeface = Typeface.DEFAULT_BOLD })
                    txt.addView(TextView(ctx).apply { setText(itemTitle(e)); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary) })
                    val bd = itemBody(e); if (bd.isNotBlank()) mdText(ctx, c, pal, bd)?.let { txt.addView(it) }
                    r.addView(dot); r.addView(txt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)); col.addView(r)
                }
            }
            "formula_card", "equation_reaction" -> shellWith().also { col ->
                val f = d.text("formula","equation","reaction","expression") ?: ""
                if (f.isNotBlank()) col.addView(TextView(ctx).apply { setText(f); textSize = 17f; typeface = Typeface.MONOSPACE; setTextColor(c.accent); gravity = Gravity.CENTER; setPadding(0,c.dp(8),0,c.dp(8)) })
                d.arrObjs("variables").forEach { v -> col.addView(row(ctx, c, v.text("symbol","name") ?: "", listOfNotNull(v.text("meaning","description"), v.text("unit")).joinToString(" — "))) }
                d.text("condition","note","assumption")?.let { col.addView(caption(ctx, c, it)) }
                d.text("example")?.let { col.addView(caption(ctx, c, "Example: $it")) }
                addBody(col)
                copyRow(ctx, c, col, f)
            }
            "worked_example" -> shellWith().also { col ->
                listOf("given" to "Given", "required" to "Required", "formula" to "Formula", "substitution" to "Substitution", "calculation" to "Calculation", "units" to "Units", "answer" to "Final answer", "result" to "Final answer").forEach { (k, label) ->
                    d.text(k)?.let { v ->
                        col.addView(TextView(ctx).apply { setText(label.uppercase(Locale.ROOT)); textSize = 11f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c.accent2); setPadding(0,c.dp(8),0,c.dp(2)) })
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
                    col.addView(TextView(ctx).apply { setText(listOf(from, to).filter { it.isNotBlank() }.joinToString("  →  ")); textSize = 16f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary); gravity = Gravity.CENTER; setPadding(0,c.dp(6),0,c.dp(6)) })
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
                d.text("source_text","source","original")?.let { col.addView(TextView(ctx).apply { setText(it); setTextColor(c.secondary); textSize = 14f }) }
                d.text("translated_text","translation","target","result")?.let { col.addView(TextView(ctx).apply { setText(it); typeface = Typeface.DEFAULT_BOLD; textSize = 15.5f; setTextColor(c.primary); setPadding(0,c.dp(6),0,c.dp(6)) }) }
                d.text("source_language","from")?.let { col.addView(caption(ctx, c, "From: $it")) }
                d.text("target_language","to")?.let { col.addView(caption(ctx, c, "To: $it")) }
                copyRow(ctx, c, col, d.text("translated_text","translation") ?: "")
            }
            "clarification" -> shellWith().also { col ->
                addBody(col)
                val opts = stringsOf(d,"options","choices")
                if (opts.isNotEmpty()) {
                    val rg = RadioGroup(ctx)
                    opts.forEach { o -> rg.addView(RadioButton(ctx).apply { setText(o); setTextColor(c.primary); minHeight = dp(ctx,48) }) }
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
                levels.forEach { l -> rg.addView(RadioButton(ctx).apply { setText(l); setTextColor(c.primary); minHeight = dp(ctx,48) }) }
                col.addView(rg)
                col.addView(actionBtn(ctx, c, "Use this level") {
                    val sel = rg.checkedRadioButtonId.takeIf { it != -1 }?.let { rg.findViewById<RadioButton>(it)?.text?.toString() }
                    if (sel == null) toast(ctx, "Pick a level first") else onAction?.invoke("explanation_level", JsonObject().apply { addProperty("level", sel) })
                })
            }
            "poll" -> shellWith().also { col ->
                addBody(col)
                val opts = stringsOf(d,"options","choices")
                val rg = RadioGroup(ctx); opts.forEach { o -> rg.addView(RadioButton(ctx).apply { setText(o); setTextColor(c.primary); minHeight = dp(ctx,48) }) }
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
                val tv = TextView(ctx).apply {
                    setText(try { CodeSyntaxHighlighter.highlight(code, lang.ifBlank { "text" }) } catch (_: Throwable) { code })
                    typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(c.primary); setPadding(c.dp(10), c.dp(10), c.dp(10), c.dp(10))
                    background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = c.dp(12).toFloat(); setColor(0xFF0A0C14.toInt()) }
                    setTextIsSelectable(true)
                }
                val sv = HorizontalScrollView(ctx); sv.addView(tv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)); col.addView(sv)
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
                col.addView(TextView(ctx).apply { setText(center); typeface = Typeface.DEFAULT_BOLD; textSize = 16f; setTextColor(c.accent); gravity = Gravity.CENTER; setPadding(0,c.dp(6),0,c.dp(6)) })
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
                } else { d.text("value","text")?.let { col.addView(TextView(ctx).apply { setText(it); textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c.accent) }) }; addBody(col) }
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
                    val cb = CheckBox(ctx).apply { setText(label); setTextColor(c.primary); textSize = 14f; minHeight = dp(ctx,48); isChecked = item.bool("done") ?: item.bool("checked") ?: false }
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
                    block.addView(TextView(ctx).apply { setText(t); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.accent); textSize = 14.5f; setTextIsSelectable(true )})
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
                d.text("claim")?.let { col.addView(TextView(ctx).apply { setText("“$it”"); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary); textSize = 15f }) }
                d.text("verdict","rating")?.let { v -> col.addView(TextView(ctx).apply { setText(v.uppercase(Locale.ROOT)); setTextColor(if (v.contains("true", true)) c.success else c.warning); typeface = Typeface.DEFAULT_BOLD; setPadding(0,c.dp(6),0,c.dp(4)) }) }
                addBody(col); citationsInto(col)
            }
            "source_comparison" -> shellWith().also { col -> col.addView(tableView(ctx, c, pal, d)) }
            "document_card", "file_card" -> shellWith().also { col ->
                val path = d.text("path","file","location") ?: src(d)
                val name = d.text("name","file_name") ?: path?.substringAfterLast('/') ?: "File"
                col.addView(TextView(ctx).apply { setText("▣  $name"); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary); textSize = 14.5f })
                listOfNotNull(d.text("mime","type"), d.text("size") ?: d.num("size_bytes")?.toString()) .forEach { col.addView(caption(ctx, c, it)) }
                if (d.text("content","text") != null) addBody(col)
                col.addView(actionBtn(ctx, c, "Open") { if (!openFile(ctx, path)) toast(ctx, "File not on this device") })
                d.text("url","href")?.let { u -> col.addView(actionBtn(ctx, c, "Open link") { if (!openUrl(ctx, u)) toast(ctx, "Couldn't open link") }) }
            }
            "slide_preview" -> shellWith().also { col ->
                col.addView(TextView(ctx).apply { setText(d.text("slide_title","title") ?: "Slide"); typeface = Typeface.DEFAULT_BOLD; textSize = 16f; setTextColor(c.primary); gravity = Gravity.CENTER; setPadding(0,c.dp(20),0,c.dp(8)) })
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
                    if (who.isNotBlank()) col.addView(TextView(ctx).apply { setText(who); textSize = 12f; setTextColor(c.accent2); typeface = Typeface.DEFAULT_BOLD })
                    if (txt.isNotBlank()) col.addView(bodyText(ctx, c, txt))
                } else addBody(col)
                val draft = d.text("draft","message","body","text","content") ?: ""
                if (draft.isNotBlank()) { val et = EditText(ctx).apply { setText(draft); setTextColor(c.primary); textSize = 14f; minLines = 3 }; col.addView(et); col.addView(copyBtn(ctx, c, "Copy draft", draft)) }
            }
            // --- media ---
            "image_gallery", "image_generation_result", "creative_moodboard", "image_analysis" -> shellWith().also { col ->
                val imgs = d.arrObjs("images").ifEmpty { d.arrObjs("items") }
                val hsv = HorizontalScrollView(ctx); val inner = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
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
                col.addView(TextView(ctx).apply { setText(d.text("title") ?: "Audio"); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary) })
                addBody(col)
                val p = src(d); val f = p?.let { File(it) }
                if (f != null && f.isFile) {
                    val mv = android.media.MediaPlayer()
                    var playing = false
                    var prepared = false
                    lateinit var btn: Button
                    btn = actionBtn(ctx, c, "▶ Play") {
                        try {
                            if (playing) { mv.pause(); btn.setText("▶ Play"); playing = false }
                            else {
                                if (!prepared) {
                                    mv.setDataSource(f.absolutePath)
                                    mv.setOnCompletionListener { btn.setText("▶ Play"); playing = false; prepared = false }
                                    mv.prepare()
                                    prepared = true
                                }
                                mv.start(); btn.setText("⏸ Pause"); playing = true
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
                col.addView(TextView(ctx).apply { setText("⌖  $place"); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary); textSize = 15f })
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
                    col.addView(TextView(ctx).apply { setText(itemTitle(day).ifBlank { day.text("day","date") ?: "" }); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.accent); setPadding(0,c.dp(8),0,c.dp(2)) })
                    val acts = day.getAsJsonArray("activities")?.strings().orEmpty()
                    acts.forEach { col.addView(bullet(ctx, c, pal, it)) }
                    val bd = itemBody(day); if (bd.isNotBlank()) mdText(ctx, c, pal, bd)?.let { col.addView(it) }
                }
                addBody(col)
            }
            "business_card" -> shellWith().also { col ->
                col.addView(TextView(ctx).apply { setText(d.text("name","title") ?: "Business"); typeface = Typeface.DEFAULT_BOLD; textSize = 16f; setTextColor(c.primary) })
                listOf("category" to "Type", "address" to "Address", "phone" to "Phone", "hours" to "Hours", "rating" to "Rating", "price" to "Price").forEach { (k, l) -> d.text(k)?.let { col.addView(row(ctx, c, l, it)) } }
                addBody(col)
                d.text("name","title")?.let { n -> col.addView(actionBtn(ctx, c, "Open in Maps") { openUrl(ctx, "https://www.google.com/maps/search/?api=1&query=" + Uri.encode(n)) }) }
            }
            "weather_card" -> shellWith().also { col ->
                col.addView(TextView(ctx).apply { setText(listOfNotNull(d.text("city","location","place"), d.text("condition","summary")).joinToString(" · ")); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary); textSize = 15f })
                val cur = d.obj("current")
                val temp = cur?.text("temp","temperature") ?: d.text("temperature","temp")
                if (temp != null) col.addView(TextView(ctx).apply { setText(temp); textSize = 26f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c.accent); setPadding(0,c.dp(6),0,c.dp(2)) })
                listOfNotNull(
                    cur?.text("humidity")?.let { "Humidity: $it" }, cur?.text("wind")?.let { "Wind: $it" },
                    d.text("humidity")?.let { "Humidity: $it" }, d.text("wind")?.let { "Wind: $it" }
                ).forEach { col.addView(caption(ctx, c, it)) }
                d.arrObjs("forecast").forEach { f -> col.addView(row(ctx, c, f.text("day","date") ?: "", listOfNotNull(f.text("condition"), f.text("temp"), f.text("high"), f.text("low")).joinToString(" · "))) }
                addBody(col)
            }
            "sports_card" -> shellWith().also { col ->
                listOfNotNull(d.text("title"), listOfNotNull(d.text("team1","home"), d.text("team2","away")).joinToString(" vs ").takeIf { it.isNotBlank() && it != " vs " }, d.text("score"));
                col.addView(TextView(ctx).apply { setText(d.text("title") ?: listOfNotNull(d.text("team1","home"), d.text("team2","away")).joinToString(" vs ")); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary) })
                d.text("score","result")?.let { col.addView(TextView(ctx).apply { setText(it); textSize = 18f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c.accent); gravity = Gravity.CENTER; setPadding(0,c.dp(6),0,c.dp(6)) }) }
                d.text("status","time","venue")?.let { col.addView(caption(ctx, c, it)) }
                addBody(col)
            }
            "product_card" -> shellWith().also { col ->
                val iv = ImageView(ctx).apply { layoutParams = LinearLayout.LayoutParams(c.dp(140), c.dp(140)); scaleType = ImageView.ScaleType.CENTER_CROP }
                loadImage(ctx, iv, src(d)); col.addView(iv)
                col.addView(TextView(ctx).apply { setText(d.text("name","title") ?: "Product"); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary); textSize = 15f })
                d.text("price")?.let { col.addView(TextView(ctx).apply { setText(it); setTextColor(c.success); typeface = Typeface.DEFAULT_BOLD }) }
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
                d.text("status")?.let { col.addView(TextView(ctx).apply { setText(it); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.accent); textSize = 16f }) }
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
                d.str("status")?.let { st -> col.addView(TextView(ctx).apply { setText(st); typeface = Typeface.DEFAULT_BOLD; setTextColor(c.accent2) }) }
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
        val icon = when (v) { "warning","warn","caution" -> "⚠"; "error","danger" -> "✕"; "success" -> "✓"; "tip" -> "💡"; "key_takeaway" -> "★"; "important" -> "!"; else -> "ℹ" }
        val col = shell(ctx, c, icon, d.text("title")?.takeIf { it.isNotBlank() })
        col.background = c.chipBg(color)
        mdText(ctx, c, pal, d.text("body","text","content","message","note","summary") ?: "")?.let { col.addView(it) }
        return col
    }

    private fun expandable(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, head: String, body: String): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, c.dp(6), 0, c.dp(6)) }
        val bodyTv = mdText(ctx, c, pal, body) ?: bodyText(ctx, c, body)
        bodyTv.visibility = View.GONE
        val headBtn = TextView(ctx).apply {
            setText("▸ $head"); textSize = 14.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary)
            setPadding(0, c.dp(8), 0, c.dp(8)); minHeight = dp(ctx, 44); gravity = Gravity.CENTER_VERTICAL
            isClickable = true; isFocusable = true
            setOnClickListener {
                val open = bodyTv.visibility != View.VISIBLE
                bodyTv.visibility = if (open) View.VISIBLE else View.GONE
                setText((if (open) "▾ " else "▸ ") + head)
            }
        }
        col.addView(headBtn); col.addView(bodyTv); return col
    }

    private fun copyRow(ctx: Context, c: Chrome, col: LinearLayout, text: String) {
        if (text.isBlank()) return
        col.addView(copyBtn(ctx, c, "Copy", text), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(8) })
    }

    private fun codeLike(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, d: JsonObject, label: String): LinearLayout {
        val col = shell(ctx, c, "⌨", d.text("title") ?: label)
        val out = d.text("output","text","content","code") ?: ""
        val tv = TextView(ctx).apply { setText(out); typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(c.primary); setPadding(c.dp(10),c.dp(10),c.dp(10),c.dp(10)); background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = c.dp(12).toFloat(); setColor(0xFF0A0C14.toInt()) }; setTextIsSelectable(true )}
        val sv = HorizontalScrollView(ctx); sv.addView(tv); col.addView(sv)
        copyRow(ctx, c, col, out); return col
    }

    private fun diffText(ctx: Context, c: Chrome, src: String, color: Int): TextView = TextView(ctx).apply {
        setText(src); typeface = Typeface.MONOSPACE; textSize = 13f; setTextColor(color)
        setPadding(c.dp(10), c.dp(8), c.dp(10), c.dp(8)); setTextIsSelectable(true)
        background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = c.dp(10).toFloat(); setColor(ColorUtils.setAlphaComponent(color, 28)) }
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
            val chip = TextView(ctx).apply {
                setText(label); textSize = 13.5f; setTextColor(c.primary); gravity = Gravity.CENTER
                setPadding(c.dp(14), c.dp(8), c.dp(14), c.dp(8)); background = c.chipBg(chipColor)
            }
            val wrap = FrameLayout(ctx); wrap.addView(chip, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
            col.addView(wrap)
            if (i < nodes.lastIndex) {
                val edge = edges[n.text("id") ?: ""]
                val arrowLabel = edge?.text("label") ?: ""
                col.addView(TextView(ctx).apply { setText("↓" + if (arrowLabel.isNotBlank()) " $arrowLabel" else ""); gravity = Gravity.CENTER; setTextColor(c.secondary); setPadding(0,c.dp(2),0,c.dp(2)) })
            }
        }
        d.text("caption","note")?.let { col.addView(caption(ctx, c, it)) }
        // Zoom affordance: horizontal pan for wide flows is handled by scroll; offer copy fallback.
        copyRow(ctx, c, col, nodes.joinToString(" → ") { it.text("label","title","text") ?: "" })
        return col
    }

    private fun tableView(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, d: JsonObject): View {
        val headers = d.getAsJsonArray("columns")?.strings().orEmpty().ifEmpty { d.getAsJsonArray("headers")?.strings().orEmpty() }
        val rows = d.arrObjs("rows")
        val hsv = HorizontalScrollView(ctx)
        val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun cell(text: String, header: Boolean, first: Boolean): TextView = TextView(ctx).apply {
            setText(text.ifBlank { "—" }); textSize = if (header) 13f else 13.5f
            if (header || first) typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (header) c.primary else if (first) c.accent else c.primary)
            setPadding(c.dp(10), c.dp(8), c.dp(14), c.dp(8)); minWidth = c.dp(96); includeFontPadding = false
            if (header) background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; setColor(ColorUtils.setAlphaComponent(c.accent, 30)) }
        }
        if (headers.isNotEmpty()) {
            val hr = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            headers.forEachIndexed { i, h -> hr.addView(cell(h, true, i == 0)) }
            grid.addView(hr)
        }
        if (rows.isNotEmpty()) {
            rows.forEach { r ->
                val cells = r.getAsJsonArray("cells")?.strings().orEmpty()
                val values = if (cells.isNotEmpty()) cells else {
                    val keys = if (headers.isNotEmpty()) headers.map { it.lowercase(Locale.ROOT).replace(' ', '_') } else r.entrySet().map { it.key }
                    keys.map { k -> r.get(k)?.asText() ?: "—" }
                }
                val rr = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                values.forEachIndexed { i, v -> rr.addView(cell(v, false, i == 0)) }
                grid.addView(rr)
            }
        } else {
            // Fallback: key/value rows from items[]
            itemsOf(d).forEach { r -> grid.addView(row(ctx, c, itemTitle(r), itemBody(r))) }
            if (grid.childCount == 0) d.text("content","text")?.let { mdText(ctx, c, pal, it)?.let { t -> grid.addView(t) } }
        }
        hsv.addView(grid); return hsv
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
                col.addView(TextView(ctx).apply { setText(allPoints.joinToString("  →  ") { "${it.first}: ${it.second}" }); setTextColor(c.primary); textSize = 13.5f; setPadding(0,c.dp(4),0,c.dp(4)) })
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
        val hsv = HorizontalScrollView(ctx); val inner = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        pts.forEach { (label, v) ->
            val cellCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(c.dp(6),0,c.dp(6),0) }
            val bar = View(ctx).apply { background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = c.dp(4).toFloat(); setColor(c.accent2) } }
            cellCol.addView(bar, LinearLayout.LayoutParams(c.dp(14), (c.dp(90) * (v/maxV)).toInt().coerceAtLeast(c.dp(4))))
            cellCol.addView(TextView(ctx).apply { setText(label.take(8)); textSize = 10f; setTextColor(c.secondary) })
            inner.addView(cellCol)
        }
        hsv.addView(inner); col.addView(hsv)
    }

    private fun flashcardsView(ctx: Context, c: Chrome, pal: AnswerPalette.Palette, d: JsonObject, b: DynamicBlock): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val cards = itemsOf(d)
        if (cards.isEmpty()) { mdText(ctx, c, pal, d.text("content","text") ?: "")?.let { col.addView(it) }; return col }
        var idx = 0; var flipped = false
        val progress = TextView(ctx).apply { textSize = 12f; setTextColor(c.secondary) }
        val cardTv = TextView(ctx).apply {
            textSize = 16f; setTextColor(c.primary); gravity = Gravity.CENTER; minHeight = c.dp(110)
            setPadding(c.dp(16), c.dp(16), c.dp(16), c.dp(16))
            background = c.chipBg(c.accent2)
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
        val scoreTv = TextView(ctx).apply { textSize = 12f; setTextColor(c.secondary) }
        val qTv = TextView(ctx).apply { textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c.primary); setPadding(0,c.dp(6),0,c.dp(6)) }
        val rg = RadioGroup(ctx)
        val fb = TextView(ctx).apply { textSize = 13.5f; setPadding(0,c.dp(6),0,c.dp(6)) }
        val checkBtn = actionBtn(ctx, c, "Check answer")
        val nextBtn = actionBtn(ctx, c, "Next question →")
        fun load() {
            answered = false; fb.setText(""); rg.removeAllViews(); nextBtn.visibility = View.GONE; checkBtn.visibility = View.VISIBLE
            val q = qs[idx]
            scoreTv.setText("Question ${idx+1} of ${qs.size} · Score $score")
            qTv.setText(q.text("question","title","prompt") ?: itemBody(q))
            val opts = q.getAsJsonArray("options")?.strings().orEmpty().ifEmpty { stringsOf(q,"options","choices") }
            opts.forEach { o -> rg.addView(RadioButton(ctx).apply { setText(o); setTextColor(c.primary); minHeight = dp(ctx,48) }) }
        }
        checkBtn.setOnClickListener {
            if (answered) return@setOnClickListener
            val q = qs[idx]
            val selId = rg.checkedRadioButtonId
            if (selId == -1) { toast(ctx, "Select an answer first"); return@setOnClickListener }
            val sel = rg.findViewById<RadioButton>(selId)?.text?.toString() ?: ""
            val correct = q.text("correct","answer","correct_answer") ?: ""
            val correctIdx = q.num("correct_index")?.toInt()
            val opts = q.getAsJsonArray("options")?.strings().orEmpty()
            val isRight = if (correctIdx != null && opts.isNotEmpty() && correctIdx in opts.indices) opts[correctIdx] == sel else sel.equals(correct, ignoreCase = true)
            answered = true
            if (isRight) score++
            val expl = q.text("explanation","feedback") ?: ""
            fb.setText((if (isRight) "✓ Correct!" else "✗ Not quite. Correct answer: ${if (correctIdx != null && opts.isNotEmpty()) opts.getOrNull(correctIdx) ?: correct else correct}") + if (expl.isNotBlank()) "\n$expl" else "")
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
        col.addView(TextView(ctx).apply { setText("SOURCES"); textSize = 11f; typeface = Typeface.DEFAULT_BOLD; setTextColor(c.secondary); letterSpacing = 0.08f })
        cites.take(8).forEach { s ->
            val title = s.text("title","name") ?: s.text("url","href") ?: "Source"
            val rowBtn = TextView(ctx).apply {
                setText("↗ $title"); textSize = 13f; setTextColor(c.accent); setPadding(0, c.dp(6), 0, c.dp(6)); minHeight = dp(ctx,44)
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
        "rich_text" -> "¶"; "definition_card" -> "≡"; "callout","key_takeaway" -> "★"; "step_by_step" -> "➤"
        "faq" -> "?"; "pros_cons" -> "±"; "comparison_table","product_comparison","spreadsheet_preview" -> "⊞"
        "timeline" -> "◷"; "formula_card" -> "ƒ"; "equation_reaction" -> "⚗"; "flowchart","architecture_diagram" -> "⤵"
        "mind_map" -> "✳"; "flashcards" -> "▦"; "quiz" -> "✓"; "worked_example" -> "✎"; "labeled_diagram" -> "◎"
        "code_block" -> "</>"; "terminal_output" -> "⌨"; "code_diff" -> "±"; "bar_chart" -> "▂"; "line_chart" -> "╱"
        "pie_donut_chart","budget_breakdown" -> "◔"; "statistics_card" -> "∑"; "map_card","place_map_detail" -> "⌖"
        "image_gallery","image_generation_result","creative_moodboard" -> "▣"; "file_card","document_card" -> "▤"
        "audio_card","voice_session" -> "♪"; "video_card" -> "▶"; "checklist" -> "☑"; "direct_answer" -> "⚡"
        "conversational_reply" -> "💬"; "clarification" -> "?"; "uncertainty_note" -> "~"; "citation_source" -> "❝"
        "search_results" -> "⌕"; "news_update" -> "🗞"; "explanation_level" -> "≣"; "article_summary","document_summary" -> "▤"
        "research_brief" -> "⌕"; "fact_check" -> "⚖"; "source_comparison" -> "⊞"; "glossary" -> "Aa"
        "translation_view" -> "文A"; "transcript","ocr_text" -> "≣"; "study_guide" -> "✎"
        "product_card" -> "🛒"; "business_card" -> "⌖"; "price_breakdown" -> "₹"
        "recommendation_shortlist" -> "★"; "reservation_summary" -> "▣"; "delivery_status" -> "🚚"
        "weather_card" -> "☀"; "sports_card" -> "🏆"; "conversion_card" -> "⇄"; "travel_itinerary" -> "✈"
        "route_directions" -> "➤"; "event_schedule" -> "▦"; "task_plan" -> "☑"; "agent_activity" -> "⚙"
        "approval_confirmation" -> "?"; "reminder_calendar" -> "◷"; "message_draft" -> "✉"; "meeting_minutes" -> "▤"
        "poll" -> "☑"; "image_analysis" -> "⌕"; "multimodal_input" -> "⊹"; "loading_state" -> "…"
        "tool_status" -> "⚙"; "error_retry" -> "⚠"; "offline_notice" -> "◌"; "permission_explanation" -> "🔒"
        "safety_boundary" -> "🛡"; "privacy_control" -> "🔒"; "empty_state" -> "○"; "unsupported_fallback" -> "▤"
        else -> "•"
    }
}
