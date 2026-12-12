package com.jarvis.assistant.ui.kyraa

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.R
import com.jarvis.assistant.lifememory.LifeMemory
import com.jarvis.assistant.lifememory.LifeMemoryDatabase
import com.jarvis.assistant.lifememory.LifeMemoryEntity
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisOwnsTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * Everything Jarvis and Kyraa remember about the user, for life. Grouped by what it is, newest first, with a delete button on
 * each, a switch to stop remembering, and a way to forget it all. It lives in the same solid blush-and-rose look as Kyraa's screen.
 */
class LifeMemoryActivity : AppCompatActivity(), JarvisOwnsTheme {

    private val white = Color.WHITE
    private val plum = 0xFF4A1235.toInt()
    private val plumSoft = 0xFF8B3E6A.toInt()
    private val pink = 0xFFFF2E7E.toInt()
    private val pinkSoft = 0xFFFFE3EF.toInt()
    private val cardEdge = 0xFFFFC2DD.toInt()

    private lateinit var list: LinearLayout
    private lateinit var countText: TextView
    private lateinit var switchRow: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(KyraaBackdropDrawable())
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) { window.isNavigationBarContrastEnforced = false; window.isStatusBarContrastEnforced = false }
        WindowCompat.getInsetsController(window, window.decorView).apply { isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = false }
        setContentView(build())
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                LifeMemoryDatabase.get(this@LifeMemoryActivity).dao().memoriesFlow().collect { render(it) }
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    private fun shape(fill: Int, edge: Int, radius: Float): GradientDrawable = GradientDrawable().apply {
        setColor(fill); cornerRadius = dpf(radius); setStroke(dp(2), edge)
    }

    private fun text(value: String, sizeSp: Float, color: Int, face: Typeface, spacing: Float = 0f): TextView = TextView(this).apply {
        text = value; textSize = sizeSp; setTextColor(color); typeface = face; letterSpacing = spacing; includeFontPadding = false
    }

    private fun lift(v: View, e: Int) {
        v.elevation = dpf(e.toFloat())
        if (Build.VERSION.SDK_INT >= 28) { v.outlineSpotShadowColor = 0xFF7A0F55.toInt(); v.outlineAmbientShadowColor = 0xFF7A0F55.toInt() }
    }

    private fun ripple(v: View, radius: Float) {
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dpf(radius) }
        v.foreground = RippleDrawable(ColorStateList.valueOf(0x33FF2E7E), null, mask)
        v.isClickable = true; v.isFocusable = true
    }

    private fun build(): View {
        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(14), dp(18), dp(40)); clipChildren = false }
        scroll.addView(col)

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val back = ImageView(this).apply {
            setImageResource(R.drawable.ic_kyraa_back)
            scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(white) }
            imageTintList = ColorStateList.valueOf(pink)
            contentDescription = getString(R.string.kyraa_back)
            setOnClickListener { finish() }
        }
        ripple(back, 24f); lift(back, 4)
        top.addView(back, LinearLayout.LayoutParams(dp(50), dp(50)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titles.addView(text("Memories 💭", 26f, white, JarvisFonts.serifSemibold))
        countText = text("", 10f, 0xFFFFE08A.toInt(), JarvisFonts.hudMedium, 0.16f).apply { setPadding(0, dp(5), 0, 0) }
        titles.addView(countText)
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(top)

        col.addView(text("Everything Jarvis and Kyraa remember about you, for life. It stays on your phone, and only you can change it.", 13f, 0xE6FFFFFF.toInt(), JarvisFonts.roundRegular)
            .apply { setPadding(dp(4), dp(18), dp(4), dp(14)) })

        switchRow = text("", 14.5f, plum, JarvisFonts.roundSemibold).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            setOnClickListener { LifeMemory.setEnabled(this@LifeMemoryActivity, !LifeMemory.isEnabled(this@LifeMemoryActivity)); refreshSwitch() }
        }
        ripple(switchRow, 22f); lift(switchRow, 4)
        col.addView(switchRow, LinearLayout.LayoutParams(-1, -2))
        refreshSwitch()

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        val forget = text("🗑️  Forget everything", 14.5f, white, JarvisFonts.roundBold).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { cornerRadius = dpf(28f); setColor(0xFFB3123F.toInt()); setStroke(dp(2), white) }
            setOnClickListener {
                AlertDialog.Builder(this@LifeMemoryActivity)
                    .setTitle("Forget everything?")
                    .setMessage("This deletes every memory and every saved conversation from this phone, for both Jarvis and Kyraa. It cannot be undone.")
                    .setPositiveButton("Forget everything") { _, _ -> lifecycleScope.launch { LifeMemory.clearAll(this@LifeMemoryActivity) } }
                    .setNegativeButton("Keep", null)
                    .show()
            }
        }
        ripple(forget, 28f); lift(forget, 6)
        col.addView(forget, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(22) })
        return scroll
    }

    private fun refreshSwitch() {
        val on = LifeMemory.isEnabled(this)
        switchRow.text = if (on) "🧠  Remembering everything for life  ·  ON" else "😶  Memory is OFF  ·  tap to turn on"
        switchRow.background = shape(if (on) white else pinkSoft, if (on) pink else cardEdge, 22f)
    }

    private fun render(items: List<LifeMemoryEntity>) {
        countText.text = "${items.size} THINGS REMEMBERED"
        list.removeAllViews()
        if (items.isEmpty()) {
            list.addView(text("Nothing yet. Just talk to Kyraa or Jarvis: the important things you share are remembered here automatically. 💕", 13.5f, 0xF2FFFFFF.toInt(), JarvisFonts.roundRegular)
                .apply { gravity = Gravity.CENTER; setPadding(dp(10), dp(24), dp(10), dp(24)) })
            return
        }
        val fmt = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
        val groups = linkedMapOf(
            "👪  PEOPLE AND FACTS" to setOf("person", "fact", "routine"),
            "💚  LIKES" to setOf("like"),
            "🙅  DISLIKES" to setOf("dislike"),
            "💭  FEELINGS AND VOICE" to setOf("feeling", "voice"),
            "🎯  GOALS, PLANS AND PROMISES" to setOf("goal", "plan", "promise", "milestone")
        )
        val shown = HashSet<Long>()
        groups.forEach { (title, kinds) ->
            val rows = items.filter { it.kind in kinds }
            if (rows.isEmpty()) return@forEach
            rows.forEach { shown.add(it.id) }
            addGroup(title, rows, fmt)
        }
        val rest = items.filter { it.id !in shown }
        if (rest.isNotEmpty()) addGroup("📝  OTHER", rest, fmt)
    }

    private fun addGroup(title: String, rows: List<LifeMemoryEntity>, fmt: SimpleDateFormat) {
        list.addView(text(title, 11.5f, white, JarvisFonts.hudBold, 0.14f).apply { setPadding(dp(4), dp(20), 0, dp(10)) })
        rows.forEach { m ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(13), dp(8), dp(13))
                background = shape(white, cardEdge, 20f)
            }
            lift(row, 3)
            row.addView(text(LifeMemory.emojiFor(m.kind), 20f, plum, JarvisFonts.displayMedium).apply { setPadding(0, 0, dp(12), 0) })
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            copy.addView(text(m.text, 14f, plum, JarvisFonts.roundMedium))
            val meta = (when (m.persona) { "kyraa" -> "💖 Kyraa"; "ultron" -> "⬢ Ultron"; else -> "🤖 Jarvis" }) + "  ·  " + fmt.format(Date(m.createdAt)) + (if (m.remindAt != null && !m.reminded) "  ·  ⏰ reminder set" else "")
            copy.addView(text(meta, 11f, plumSoft, JarvisFonts.roundRegular).apply { setPadding(0, dp(5), 0, 0) })
            row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            val del = text("✕", 15f, pink, JarvisFonts.displayBold).apply {
                gravity = Gravity.CENTER
                contentDescription = "Forget this"
                setOnClickListener { lifecycleScope.launch { LifeMemoryDatabase.get(this@LifeMemoryActivity).dao().deleteMemory(m.id) } }
            }
            ripple(del, 20f)
            row.addView(del, LinearLayout.LayoutParams(dp(44), dp(44)))
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }
}
