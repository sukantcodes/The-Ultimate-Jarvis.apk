package com.jarvis.assistant.ui.settings

import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.util.LauncherIcons
import com.jarvis.assistant.util.ThemeManager

/**
 * Settings > App Icon. Pick the Jarvis icon shown on the phone's home screen and app drawer, or let it change by itself
 * every day, moving one by one through every look and then starting again.
 */
class LauncherIconActivity : AppCompatActivity() {

    private val rings = HashMap<String, View>()
    private val checks = HashMap<String, TextView>()
    private lateinit var dailySwitch: SwitchCompat
    private lateinit var status: TextView
    private var binding = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(28))
        }

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "‹"
            textSize = 30f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = glass(dp(22).toFloat(), 0x26FFFFFF, 0x55FFFFFF)
            isClickable = true
            isFocusable = true
            contentDescription = "Back"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titles.addView(label("App Icon", 22f, bold = true))
        titles.addView(label("The Jarvis icon on your phone's home screen", 12.5f, muted = true))
        header.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        page.addView(header, LinearLayout.LayoutParams(-1, -2))

        // ---- daily change
        val dailyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = glass(dp(22).toFloat(), 0x22FFFFFF, 0x55FFFFFF)
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label("Change automatically every day", 15f, bold = true))
        texts.addView(label("A new Jarvis icon each day, one by one through all the looks below", 12f, muted = true))
        top.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        dailySwitch = SwitchCompat(this)
        top.addView(dailySwitch)
        dailyBox.addView(top)
        status = label("", 12f, muted = true).apply { setPadding(0, dp(10), 0, 0) }
        dailyBox.addView(status)
        page.addView(dailyBox, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })

        // ---- looks
        page.addView(label("LOOKS", 11.5f, bold = true, muted = true).apply {
            letterSpacing = 0.14f
            setPadding(dp(4), dp(22), 0, 0)
        })
        val gap = dp(12)
        val colW = (resources.displayMetrics.widthPixels - dp(36) - gap) / 2
        var row: LinearLayout? = null
        LauncherIcons.STYLES.forEachIndexed { index, style ->
            if (index % 2 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                page.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (index == 0) dp(8) else gap })
            }
            row?.addView(card(style, colW), LinearLayout.LayoutParams(colW, -2).apply { if (index % 2 == 0) marginEnd = gap })
        }

        page.addView(label(
            "Android swaps the icon by turning one look on and the others off, so your launcher may take a few seconds to refresh, " +
                "and on some phones the icon can jump back to the first free spot on the home screen.",
            11.5f, muted = true
        ).apply { setPadding(dp(4), dp(16), dp(4), 0) })

        setContentView(ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(page)
        })

        dailySwitch.setOnCheckedChangeListener { _, on ->
            if (binding) return@setOnCheckedChangeListener
            LauncherIcons.setDaily(this, on)
            refresh()
        }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun card(style: LauncherIcons.Style, w: Int): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(10), dp(14), dp(10), dp(12))
            background = glass(dp(20).toFloat(), 0x22FFFFFF, 0x44FFFFFF)
            isClickable = true
            isFocusable = true
            contentDescription = style.title
            setOnClickListener { choose(style) }
        }
        val size = (w * 0.56f).toInt()
        val preview = FrameLayout(this).apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, view.width * 0.30f)
                }
            }
            setBackgroundColor(ContextCompat.getColor(context, style.bgColorRes))
        }
        preview.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(style.artRes)
            // Icon artwork sits inside the middle two thirds of its canvas; scale it up so the preview matches the real icon.
            scaleX = 1.5f
            scaleY = 1.5f
        }, FrameLayout.LayoutParams(-1, -1))
        val ring = View(this).apply { visibility = View.GONE }
        ring.background = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = size * 0.30f
            setStroke(dp(3), Color.WHITE)
        }
        val holder = FrameLayout(this)
        holder.addView(preview, FrameLayout.LayoutParams(size, size))
        holder.addView(ring, FrameLayout.LayoutParams(size, size))
        val tick = TextView(this).apply {
            text = "✓"
            textSize = 13f
            setTextColor(Color.rgb(10, 18, 32))
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.WHITE) }
            visibility = View.GONE
        }
        holder.addView(tick, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END))
        box.addView(holder, LinearLayout.LayoutParams(size, size))
        box.addView(label(style.title, 14f, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) })
        box.addView(label(style.mood, 10.5f, muted = true).apply { gravity = Gravity.CENTER; maxLines = 2 })
        rings[style.id] = ring
        checks[style.id] = tick
        return box
    }

    private fun choose(style: LauncherIcons.Style) {
        if (LauncherIcons.isDaily(this)) LauncherIcons.setDaily(this, false)
        if (LauncherIcons.current(this).id == style.id) { refresh(); return }
        runCatching { LauncherIcons.apply(this, style) }
            .onSuccess { Toast.makeText(this, "${style.title} icon set. Your home screen may take a moment to update.", Toast.LENGTH_LONG).show() }
            .onFailure { Toast.makeText(this, "Could not change the icon on this phone.", Toast.LENGTH_LONG).show() }
        refresh()
    }

    private fun refresh() {
        val current = LauncherIcons.current(this).id
        for ((id, ring) in rings) {
            val on = id == current
            ring.visibility = if (on) View.VISIBLE else View.GONE
            checks[id]?.visibility = if (on) View.VISIBLE else View.GONE
        }
        val daily = LauncherIcons.isDaily(this)
        binding = true
        dailySwitch.isChecked = daily
        binding = false
        val styles = LauncherIcons.STYLES
        val next = styles[(styles.indexOfFirst { it.id == current }.coerceAtLeast(0) + 1) % styles.size]
        status.text = if (daily) "Today: ${styles.first { it.id == current }.title}. Tomorrow, just after midnight: ${next.title}." else "Automatic change is off."
    }

    private fun label(text: String, sp: Float, bold: Boolean = false, muted: Boolean = false): TextView = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(if (muted) Color.argb(205, 215, 228, 248) else Color.WHITE)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), Color.argb(110, 0, 0, 0))
    }

    private fun glass(radius: Float, fill: Int, stroke: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radius
        setStroke(dp(1), stroke)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
}
