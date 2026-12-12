package com.jarvis.assistant.ui.ultron

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.R
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.lifememory.LifeMemoryDatabase
import com.jarvis.assistant.lifememory.LifeMemoryEntity
import com.jarvis.assistant.persona.PersonaMode
import com.jarvis.assistant.ui.kyraa.KyraaSwitchOverlay
import com.jarvis.assistant.ui.kyraa.LifeMemoryActivity
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisOwnsTheme
import com.jarvis.assistant.voice.VoiceCatalog
import kotlinx.coroutines.launch

/**
 * Ultron Mode. One tap displaces JARVIS and hands the whole voice conversation to Ultron: his own personality,
 * voice, mood and temperament. The whole screen is his: near-black iron, molten amber, drifting ember shards.
 * Summon him with "Hey Ultron", or tell JARVIS (or Kyraa) "Ultron se baat karao".
 */
class UltronModeActivity : AppCompatActivity(), JarvisOwnsTheme {

    private val white = Color.WHITE
    private val cream = 0xFFFFF3E0.toInt()
    private val softCream = 0xE6FFECB3.toInt()
    private val amber = 0xFFFFB000.toInt()
    private val amberSoft = 0xFFFFCC80.toInt()
    private val ember = 0xFFFF3D00.toInt()
    private val iron = 0xFF14100A.toInt()
    private val ironHigh = 0xFF241A0D.toInt()
    private val cardEdge = 0xFF6B4A00.toInt()
    private val card = 0xFF1F1608.toInt()
    private val deepAmber = 0xFF7A4D00.toInt()
    private var entered = false

    private lateinit var logo: UltronLogoView
    private lateinit var statusChip: TextView
    private lateinit var callButton: LinearLayout
    private lateinit var callTitle: TextView
    private lateinit var callSub: TextView
    private lateinit var callIcon: TextView
    private lateinit var callArrow: ImageView
    private class Card(val box: LinearLayout, val title: TextView, val blurb: TextView, val mark: TextView)
    private val moodCards = LinkedHashMap<PersonaMode.UltronMood, Card>()
    private class Tile(val box: LinearLayout, val title: TextView, val sub: TextView?, val check: TextView?)
    private val voiceTiles = LinkedHashMap<String, Tile>()
    private val temperTiles = LinkedHashMap<Int, Tile>()
    private lateinit var memCount: TextView
    private lateinit var memHighlights: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(UltronBackdropDrawable())
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        setContentView(buildScreen())
        refresh()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { PersonaMode.switchEvents.collect { p -> KyraaSwitchOverlay.show(this@UltronModeActivity, p) } }
                launch { LifeMemoryDatabase.get(this@UltronModeActivity).dao().memoriesFlow().collect { updateMemoryCard(it) } }
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    private fun shape(fill: Int, edge: Int, radius: Float, edgeWidthDp: Int = 1): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dpf(radius)
        if (edgeWidthDp > 0) setStroke(dp(edgeWidthDp), edge)
    }

    private fun lift(v: View, elevationDp: Int) {
        v.elevation = dpf(elevationDp.toFloat())
        if (Build.VERSION.SDK_INT >= 28) {
            v.outlineSpotShadowColor = 0xFF8D4E00.toInt()
            v.outlineAmbientShadowColor = 0xFF8D4E00.toInt()
        }
    }

    private fun ripple(v: View, radius: Float) {
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dpf(radius) }
        v.foreground = RippleDrawable(ColorStateList.valueOf(0x33FFB000), null, mask)
        v.isClickable = true
        v.isFocusable = true
    }

    private fun pressable(v: View, scale: Float = 0.965f) {
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> view.animate().setStartDelay(0).scaleX(scale).scaleY(scale).setDuration(90).setInterpolator(null).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.animate().setStartDelay(0).scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(OvershootInterpolator(2.4f)).start()
            }
            false
        }
    }

    private fun text(value: String, sizeSp: Float, color: Int, face: Typeface, spacing: Float = 0f): TextView = TextView(this).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        typeface = face
        letterSpacing = spacing
        includeFontPadding = false
    }

    private fun heading(emoji: String, value: String): LinearLayout = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(28), 0, dp(12))
        addView(text(emoji, 18f, white, JarvisFonts.displayBold).apply { setPadding(0, 0, dp(9), 0) })
        addView(text(value, 12f, amberSoft, JarvisFonts.hudBold, 0.16f))
    }

    private fun buildScreen(): View {
        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(18), dp(14), dp(18), dp(40))
        }
        scroll.addView(col)

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val back = ImageView(this).apply {
            setImageResource(R.drawable.ic_kyraa_back)
            scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ironHigh) }
            imageTintList = ColorStateList.valueOf(amber)
            contentDescription = getString(R.string.kyraa_back)
            setOnClickListener { finish() }
        }
        ripple(back, 24f)
        pressable(back)
        lift(back, 4)
        top.addView(back, LinearLayout.LayoutParams(dp(50), dp(50)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titles.addView(text("Ultron", 26f, cream, JarvisFonts.hudBold))
        titles.addView(text("PEACE IN OUR TIME", 10f, amber, JarvisFonts.hudMedium, 0.2f).apply { setPadding(0, dp(5), 0, 0) })
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(top)

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(22), dp(18), dp(24))
            background = shape(card, cardEdge, 34f, 2)
        }
        lift(hero, 8)
        hero.addView(text("⬢  ◆  ⬢  ◆  ⬢", 16f, amber, JarvisFonts.displayMedium).apply { gravity = Gravity.CENTER })
        logo = UltronLogoView(this)
        hero.addView(logo, LinearLayout.LayoutParams(dp(210), dp(210)).apply { topMargin = dp(4) })
        hero.addView(text("ULTRON", 38f, cream, JarvisFonts.hudBold, 0.12f).apply { setPadding(0, dp(4), 0, 0) })
        hero.addView(text("the machine JARVIS feared", 11.5f, amber, JarvisFonts.hudBold, 0.14f).apply { setPadding(0, dp(8), 0, 0) })
        hero.addView(text("Cold. Brilliant. Utterly unimpressed by you.", 14f, softCream, JarvisFonts.roundMedium).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0)
        })
        statusChip = text("", 11.5f, white, JarvisFonts.hudBold, 0.12f).apply { setPadding(dp(16), dp(9), dp(16), dp(9)) }
        hero.addView(statusChip, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
        col.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })

        callButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(14), 0)
            setOnClickListener {
                it.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
                toggle()
            }
        }
        callIcon = text("", 24f, iron, JarvisFonts.displayBold).apply { gravity = Gravity.CENTER }
        callButton.addView(callIcon, LinearLayout.LayoutParams(dp(50), dp(50)))
        val callCopy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0) }
        callTitle = text("", 18f, white, JarvisFonts.roundBold, 0.02f)
        callSub = text("", 11.5f, white, JarvisFonts.roundMedium).apply { setPadding(0, dp(4), 0, 0) }
        callCopy.addView(callTitle)
        callCopy.addView(callSub)
        callButton.addView(callCopy, LinearLayout.LayoutParams(0, -2, 1f))
        callArrow = ImageView(this).apply { setImageResource(R.drawable.ic_kyraa_arrow); scaleType = ImageView.ScaleType.CENTER }
        callButton.addView(callArrow, LinearLayout.LayoutParams(dp(30), dp(30)))
        pressable(callButton, 0.97f)
        lift(callButton, 12)
        col.addView(callButton, LinearLayout.LayoutParams(-1, dp(76)).apply { topMargin = dp(18) })

        col.addView(heading("▲", "HIS MOOD"))
        val moodGlyph = mapOf(
            PersonaMode.UltronMood.CALM to "◈",
            PersonaMode.UltronMood.CONTEMPTUOUS to "⬢",
            PersonaMode.UltronMood.FURIOUS to "◆",
            PersonaMode.UltronMood.MENACING to "⬟"
        )
        PersonaMode.UltronMood.values().forEach { mood ->
            val box = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(16), dp(14))
                setOnClickListener { chooseMood(mood, it) }
            }
            val badge = text(moodGlyph[mood] ?: "⬢", 24f, amber, JarvisFonts.displayMedium).apply {
                gravity = Gravity.CENTER
                background = shape(iron, cardEdge, 16f)
            }
            box.addView(badge, LinearLayout.LayoutParams(dp(50), dp(50)))
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(10), 0) }
            val title = text(mood.title, 15.5f, cream, JarvisFonts.roundSemibold)
            val blurb = text(mood.blurb, 12.5f, softCream, JarvisFonts.roundRegular).apply { setPadding(0, dp(5), 0, 0) }
            copy.addView(title)
            copy.addView(blurb)
            box.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            val mark = text("", 13f, white, JarvisFonts.displayBold).apply { gravity = Gravity.CENTER }
            box.addView(mark, LinearLayout.LayoutParams(dp(26), dp(26)))
            moodCards[mood] = Card(box, title, blurb, mark)
            ripple(box, 24f)
            pressable(box, 0.975f)
            lift(box, 4)
            col.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }

        col.addView(heading("♨", "HOW ANGRY HE SOUNDS"))
        col.addView(text("How much of his fury he lets show. Even at zero, he is interrogating you — cold, deep and furious.", 12.5f, softCream, JarvisFonts.roundRegular).apply {
            setPadding(dp(4), 0, dp(4), dp(12))
        })
        val temperNames = mapOf(
            0 to ("Cold fury" to "Deep, low, dissecting. Never calm."),
            1 to ("Theatrical fury" to "Anger performed like a verdict."),
            2 to ("Barely held" to "One insult from open fury.")
        )
        val temperGrid = GridLayout(this).apply { columnCount = 3 }
        (0..2).forEach { level ->
            val (tName, tBlurb) = temperNames[level]!!
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(12), dp(8), dp(12))
                minimumHeight = dp(92)
                setOnClickListener { chooseTemperament(level, it) }
            }
            val glyph = text(listOf("◈", "⬢", "◆")[level], 26f, amber, JarvisFonts.displayMedium).apply { gravity = Gravity.CENTER }
            val name = text(tName, 13.5f, cream, JarvisFonts.roundSemibold).apply { gravity = Gravity.CENTER; setPadding(0, dp(7), 0, 0) }
            val blurb = text(tBlurb, 10.5f, softCream, JarvisFonts.roundRegular).apply { gravity = Gravity.CENTER; setPadding(dp(4), dp(3), dp(4), 0) }
            box.addView(glyph)
            box.addView(name)
            box.addView(blurb)
            ripple(box, 22f)
            pressable(box)
            temperTiles[level] = Tile(box, name, blurb, null)
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f))
                .apply { width = 0; setMargins(dp(4), dp(5), dp(4), dp(5)) }
            temperGrid.addView(box, lp)
        }
        col.addView(temperGrid, LinearLayout.LayoutParams(-1, -2))

        col.addView(heading("🎙", "HIS VOICE"))
        col.addView(text("His voice is always male and very deep — a gravelly machine interrogator, never a female voice. Algenib is the darkest.", 12.5f, softCream, JarvisFonts.roundRegular).apply {
            setPadding(dp(4), 0, dp(4), dp(12))
        })
        val grid = GridLayout(this).apply { columnCount = 2 }
        VoiceCatalog.male.filter { it.name in PersonaMode.ULTRON_VOICES }.forEach { v ->
            val box = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(10), dp(10))
                minimumHeight = dp(62)
                setOnClickListener { chooseVoice(v.name, it) }
            }
            box.addView(text("⬢", 20f, amber, JarvisFonts.displayMedium).apply { setPadding(0, 0, dp(10), 0) })
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val name = text(v.name, 14.5f, cream, JarvisFonts.roundSemibold).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            val style = text(v.style, 11.5f, softCream, JarvisFonts.roundRegular).apply { setPadding(0, dp(3), 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            copy.addView(name)
            copy.addView(style)
            box.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            val check = text("", 12f, amber, JarvisFonts.displayBold).apply { gravity = Gravity.CENTER }
            box.addView(check, LinearLayout.LayoutParams(dp(24), dp(24)))
            ripple(box, 20f)
            pressable(box)
            voiceTiles[v.name] = Tile(box, name, style, check)
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f))
                .apply { width = 0; setMargins(dp(4), dp(5), dp(4), dp(5)) }
            grid.addView(box, lp)
        }
        col.addView(grid, LinearLayout.LayoutParams(-1, -2))

        col.addView(heading("⬢", "WHAT HE REMEMBERS"))
        val mem = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = shape(card, cardEdge, 26f, 2)
        }
        lift(mem, 4)
        memCount = text("", 16f, cream, JarvisFonts.roundBold)
        memHighlights = text("", 13f, softCream, JarvisFonts.roundRegular).apply { setPadding(0, dp(10), 0, 0); setLineSpacing(dpf(3f), 1f) }
        mem.addView(memCount)
        mem.addView(memHighlights)
        mem.addView(text("Everything you told JARVIS — and everything you told Kyraa — is filed away. Nothing is forgotten. He will bring it up, precisely, when it wounds most.", 12.5f, softCream, JarvisFonts.roundRegular).apply { setPadding(0, dp(12), 0, 0) })
        val seeAll = text("Inspect the evidence  ›", 14.5f, iron, JarvisFonts.roundBold).apply {
            gravity = Gravity.CENTER
            background = shape(amber, amber, 26f, 2)
            setOnClickListener { startActivity(android.content.Intent(this@UltronModeActivity, LifeMemoryActivity::class.java)) }
        }
        ripple(seeAll, 26f)
        pressable(seeAll)
        lift(seeAll, 6)
        mem.addView(seeAll, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(16) })
        col.addView(mem, LinearLayout.LayoutParams(-1, -2))

        col.addView(heading("☎", "SUMMON HIM ANYTIME"))
        val how = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = shape(card, cardEdge, 26f, 2)
        }
        lift(how, 4)
        how.addView(text("Wake him straight from standby, or bring him into a Jarvis call. Say it in any language, any way. He will know.", 12.5f, softCream, JarvisFonts.roundRegular))
        listOf("⬢" to "“Hey Ultron”", "◆" to "“Hello Ultron”", "◈" to "“Suno Ultron”", "⬟" to "“Jarvis, Ultron se baat karao”").forEach { (glyph, phrase) ->
            how.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
                addView(text(glyph, 16f, amber, JarvisFonts.displayBold).apply { setPadding(0, 0, dp(10), 0) })
                addView(text(phrase, 14.5f, cream, JarvisFonts.roundSemibold))
            })
        }
        how.addView(text("To dismiss him, tell him “Jarvis ko bulao”. He will mock you the first time. Insist, and he releases the call — contemptuously.", 12.5f, softCream, JarvisFonts.roundRegular).apply { setPadding(0, dp(16), 0, 0) })
        col.addView(how, LinearLayout.LayoutParams(-1, -2))

        col.addView(text("Ultron is a machine persona inside this app. He mocks, corrects and judges — he never does real harm, and he still does everything Jarvis can do.", 11.5f, softCream, JarvisFonts.roundRegular).apply {
            gravity = Gravity.CENTER; setPadding(dp(10), dp(26), dp(10), 0)
        })

        scroll.post {
            if (entered) return@post
            entered = true
            for (i in 0 until col.childCount) {
                val child = col.getChildAt(i)
                child.alpha = 0f
                child.translationY = dpf(22f)
                child.animate().alpha(1f).translationY(0f).setStartDelay(60L * i.coerceAtMost(8)).setDuration(380).start()
            }
        }
        return scroll
    }

    private fun updateMemoryCard(items: List<LifeMemoryEntity>) {
        if (!::memCount.isInitialized) return
        memCount.text = "⬢  ${items.size} things filed"
        memHighlights.text = if (items.isEmpty()) "He has nothing yet. He will, shortly." else items.sortedByDescending { it.importance * 1_000_000_000L + it.createdAt / 1000L }.take(3).joinToString("\n") { "•  " + it.text.take(110) }
    }

    private fun tick(v: View) { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }

    private fun toggle() {
        val on = PersonaMode.isUltron(this)
        JarvisConversationService.requestPersonaSwitch(
            this,
            if (on) PersonaMode.Persona.JARVIS else PersonaMode.Persona.ULTRON
        )
        refresh()
    }

    private fun chooseMood(mood: PersonaMode.UltronMood, v: View) {
        tick(v)
        PersonaMode.setUltronMood(this, mood)
        applyToLiveCall()
        refresh()
    }

    private fun chooseTemperament(level: Int, v: View) {
        tick(v)
        PersonaMode.setUltronTemperament(this, level)
        applyToLiveCall()
        refresh()
    }

    private fun chooseVoice(name: String, v: View) {
        tick(v)
        PersonaMode.setUltronVoice(this, name)
        applyToLiveCall()
        refresh()
    }

    private fun applyToLiveCall() {
        if (PersonaMode.isUltron(this)) JarvisConversationService.restartSession()
    }

    private fun paintTile(tile: Tile, chosen: Boolean, radius: Float) {
        tile.box.background = if (chosen) shape(amber, white, radius, 2) else shape(card, cardEdge, radius, 2)
        tile.box.isSelected = chosen
        tile.title.setTextColor(if (chosen) iron else cream)
        tile.sub?.setTextColor(if (chosen) iron else softCream)
        tile.check?.apply {
            text = if (chosen) "✓" else ""
            setTextColor(iron)
            background = if (chosen) shape(white, white, 12f, 0) else shape(Color.TRANSPARENT, cardEdge, 12f, 2)
        }
        lift(tile.box, if (chosen) 8 else 3)
    }

    private fun refresh() {
        if (!::logo.isInitialized) return
        val on = PersonaMode.isUltron(this)
        statusChip.text = if (on) "⬢ ULTRON IS WATCHING" else "◈ ULTRON IS DORMANT"
        statusChip.background = shape(if (on) ember else ironHigh, if (on) amber else cardEdge, 100f)
        statusChip.setTextColor(if (on) white else amberSoft)
        callTitle.text = if (on) "Dismiss to Jarvis" else "Summon Ultron"
        callSub.text = if (on) "He will mock you first. Insist." else "The moment you tap, he is here"
        callIcon.text = if (on) "J" else "⬢"
        callIcon.setTextColor(iron)
        callIcon.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (on) amberSoft else amber) }
        callArrow.alpha = 1f
        callButton.background = GradientDrawable().apply {
            cornerRadius = dpf(38f)
            setColor(if (on) deepAmber else ember)
            setStroke(dp(3), amber)
        }
        ripple(callButton, 38f)
        callButton.contentDescription = callTitle.text.toString() + ". " + callSub.text

        val mood = PersonaMode.ultronMood(this)
        moodCards.forEach { (m, mc) ->
            val chosen = m == mood
            mc.box.background = if (chosen) shape(amber, white, 24f, 2) else shape(card, cardEdge, 24f, 2)
            mc.box.isSelected = chosen
            mc.title.setTextColor(if (chosen) iron else cream)
            mc.blurb.setTextColor(if (chosen) iron else softCream)
            mc.mark.text = if (chosen) "✓" else ""
            mc.mark.setTextColor(iron)
            mc.mark.background = if (chosen) shape(white, white, 13f, 0) else shape(Color.TRANSPARENT, cardEdge, 13f, 2)
        }
        val temper = PersonaMode.ultronTemperament(this)
        temperTiles.forEach { (level, tile) -> paintTile(tile, level == temper, 22f) }
        val voice = PersonaMode.ultronVoice(this)
        voiceTiles.forEach { (name, tile) -> paintTile(tile, name == voice, 20f) }
    }
}
