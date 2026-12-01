package com.jarvis.assistant.ui.kyraa

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.persona.KyraaMode
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import com.jarvis.assistant.voice.VoiceCatalog
import kotlinx.coroutines.launch

/**
 * Kyraa Mode. One tap hands the whole voice conversation to Kyraa: her own personality, her own sweet Indian voice and her
 * own way of talking. Here you choose her mood and her voice, and see how to call her by voice from anywhere.
 */
class KyraaModeActivity : AppCompatActivity() {

    private val rose = 0xFFFF5FA2.toInt()
    private val peach = 0xFFFFB48A.toInt()
    private val lilac = 0xFFB38CFF.toInt()
    private val ink = 0xFFFFF3F8.toInt()
    private val muted = 0xFFD2B8DC.toInt()
    private val panel = 0xFF241032.toInt()
    private val panelEdge = 0xFF4A2A5E.toInt()

    private lateinit var logo: KyraaLogoView
    private lateinit var statusChip: TextView
    private lateinit var callButton: TextView
    private lateinit var callHint: TextView
    private val moodCards = LinkedHashMap<KyraaMode.Mood, LinearLayout>()
    private val voiceChips = LinkedHashMap<String, TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        com.jarvis.assistant.persona.KyraaMigration.run(this)
        setContentView(buildScreen())
        refresh()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { KyraaMode.active.collect { refresh() } }
                launch { KyraaMode.switchEvents.collect { toKyraa -> KyraaSwitchOverlay.show(this@KyraaModeActivity, toKyraa) } }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // building blocks
    // ------------------------------------------------------------------------------------------------------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    private fun card(fill: Int, edge: Int, radius: Float = 24f): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dpf(radius)
        setStroke(dp(1), edge)
    }

    private fun text(value: String, sizeSp: Float, color: Int, face: Typeface, spacing: Float = 0f): TextView = TextView(this).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        typeface = face
        letterSpacing = spacing
        includeFontPadding = false
    }

    private fun heading(value: String): TextView =
        text(value, 11f, rose, JarvisFonts.hudMedium, 0.16f).apply { setPadding(dp(4), dp(22), 0, dp(10)) }

    private fun buildScreen(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF12081C.toInt(), 0xFF2A0F33.toInt(), 0xFF1B0B2E.toInt())
            )
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(32))
        }
        scroll.addView(col)
        root.addView(scroll, LinearLayout.LayoutParams(-1, -1))

        // top bar
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val back = text("‹", 28f, ink, JarvisFonts.displayMedium).apply {
            gravity = Gravity.CENTER
            background = card(panel, panelEdge, 18f)
            isClickable = true
            isFocusable = true
            contentDescription = getString(com.jarvis.assistant.R.string.kyraa_back)
            setOnClickListener { finish() }
        }
        top.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titles.addView(text("KYRAA MODE", 20f, ink, JarvisFonts.hudBold, 0.12f))
        titles.addView(text("YOUR SWEET COMPANION", 10f, peach, JarvisFonts.hudMedium, 0.18f).apply { setPadding(0, dp(5), 0, 0) })
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(top)

        // hero
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(22), dp(18), dp(22))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF4A1A55.toInt(), 0xFF2A1238.toInt(), 0xFF3B1646.toInt())).apply {
                cornerRadius = dpf(30f)
                setStroke(dp(1), 0x66FF5FA2)
            }
        }
        logo = KyraaLogoView(this)
        hero.addView(logo, LinearLayout.LayoutParams(dp(190), dp(190)))
        hero.addView(text("Kyraa", 30f, ink, JarvisFonts.displayBold).apply { setPadding(0, dp(8), 0, 0) })
        hero.addView(text("said “kai-raa”", 11f, peach, JarvisFonts.hudMedium, 0.12f).apply { setPadding(0, dp(6), 0, 0) })
        hero.addView(text("Sweet. Caring. Always on your side.", 13f, muted, JarvisFonts.roundMedium).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0)
        })
        statusChip = text("", 11f, ink, JarvisFonts.hudBold, 0.12f).apply {
            setPadding(dp(14), dp(7), dp(14), dp(7))
        }
        hero.addView(statusChip, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) })
        col.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })

        // call button
        callButton = text("", 16f, Color.WHITE, JarvisFonts.roundBold, 0.02f).apply {
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { toggle() }
        }
        col.addView(callButton, LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(16) })
        callHint = text("", 12f, muted, JarvisFonts.roundRegular).apply { gravity = Gravity.CENTER; setPadding(dp(6), dp(10), dp(6), 0) }
        col.addView(callHint)

        // mood
        col.addView(heading("HER MOOD"))
        KyraaMode.Mood.values().forEach { mood ->
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(15), dp(18), dp(15))
                isClickable = true
                isFocusable = true
                setOnClickListener { chooseMood(mood) }
            }
            c.addView(text(mood.title, 15f, ink, JarvisFonts.roundSemibold))
            c.addView(text(mood.blurb, 12.5f, muted, JarvisFonts.roundRegular).apply { setPadding(0, dp(6), 0, 0) })
            moodCards[mood] = c
            col.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        // voice
        col.addView(heading("HER VOICE"))
        col.addView(text("A sweet, soft voice that speaks Hindi, Hinglish and every Indian language the way a native does. Pick the one you like most.", 12.5f, muted, JarvisFonts.roundRegular).apply {
            setPadding(dp(4), 0, dp(4), dp(12))
        })
        val grid = GridLayout(this).apply { columnCount = 2 }
        VoiceCatalog.female.forEach { v ->
            val chip = text(v.name + "  ·  " + v.style, 13f, ink, JarvisFonts.roundMedium).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(10), dp(12))
                isClickable = true
                isFocusable = true
                setOnClickListener { chooseVoice(v.name) }
            }
            voiceChips[v.name] = chip
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply { width = 0; setMargins(dp(4), dp(4), dp(4), dp(4)) }
            grid.addView(chip, lp)
        }
        col.addView(grid, LinearLayout.LayoutParams(-1, -2))

        // how to call her
        col.addView(heading("CALL HER FROM ANYWHERE"))
        val how = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = card(panel, panelEdge)
        }
        how.addView(text("Say it in any language, any way. Jarvis moves to Kyraa at once and she starts the call herself.", 12.5f, muted, JarvisFonts.roundRegular))
        listOf("“Jarvis, Kyraa se baat karao”", "“Mujhe Kyraa se baat karni hai”", "“Switch to Kyraa”").forEach {
            how.addView(text(it, 14f, ink, JarvisFonts.roundSemibold).apply { setPadding(0, dp(10), 0, 0) })
        }
        how.addView(text("To go back, tell Kyraa “Jarvis ko bulao”. She will sulk a little first, then switch with a kiss.", 12.5f, muted, JarvisFonts.roundRegular).apply { setPadding(0, dp(14), 0, 0) })
        col.addView(how, LinearLayout.LayoutParams(-1, -2))

        col.addView(text("Kyraa is an AI companion made for fun and company. She is flirty and caring, never explicit, and she still does everything Jarvis can do.", 11.5f, muted, JarvisFonts.roundRegular).apply {
            gravity = Gravity.CENTER; setPadding(dp(10), dp(22), dp(10), 0); alpha = 0.8f
        })
        return root
    }

    // ------------------------------------------------------------------------------------------------------------
    // actions
    // ------------------------------------------------------------------------------------------------------------

    private fun toggle() {
        val toKyraa = !KyraaMode.isActive(this)
        JarvisConversationService.requestPersonaSwitch(this, toKyraa)
        refresh()
    }

    private fun chooseMood(mood: KyraaMode.Mood) {
        KyraaMode.setMood(this, mood)
        applyToLiveCall()
        refresh()
    }

    private fun chooseVoice(name: String) {
        KyraaMode.setVoice(this, name)
        applyToLiveCall()
        refresh()
    }

    /** A running Kyraa call picks up the new mood or voice by restarting its session. */
    private fun applyToLiveCall() {
        if (KyraaMode.isActive(this)) JarvisConversationService.restartSession()
    }

    private fun refresh() {
        if (!::logo.isInitialized) return
        val on = KyraaMode.isActive(this)
        logo.setKyraa(true)
        statusChip.text = if (on) "● KYRAA IS WITH YOU" else "○ KYRAA IS RESTING"
        statusChip.background = GradientDrawable().apply {
            cornerRadius = dpf(100f)
            setColor(if (on) 0x44FF5FA2 else 0x22FFFFFF)
            setStroke(dp(1), if (on) rose else 0x44FFFFFF)
        }
        callButton.text = if (on) "Back to Jarvis" else "Call Kyraa"
        callButton.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            if (on) intArrayOf(0xFF3A2B5C.toInt(), 0xFF2A3E6E.toInt()) else intArrayOf(rose, 0xFFFF7A8E.toInt(), peach)
        ).apply { cornerRadius = dpf(29f) }
        callHint.text = if (on) {
            "Kyraa is talking with you now. If you ask for Jarvis, she will protest first."
        } else {
            "Tap to hand the call to Kyraa. If Jarvis is listening, she will say hello right away."
        }
        moodCards.forEach { (mood, c) ->
            val chosen = mood == KyraaMode.mood(this)
            c.background = card(if (chosen) 0xFF4A1F57.toInt() else panel, if (chosen) rose else panelEdge)
        }
        val voice = KyraaMode.voice(this)
        voiceChips.forEach { (name, chip) ->
            val chosen = name == voice
            chip.background = card(if (chosen) 0xFF4A1F57.toInt() else panel, if (chosen) rose else panelEdge, 18f)
            chip.setTextColor(if (chosen) ink else muted)
        }
    }
}
