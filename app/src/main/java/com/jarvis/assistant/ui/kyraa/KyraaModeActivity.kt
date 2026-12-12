package com.jarvis.assistant.ui.kyraa

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.GridLayout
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
import com.jarvis.assistant.persona.KyraaMode
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.JarvisOwnsTheme
import com.jarvis.assistant.voice.VoiceCatalog
import kotlinx.coroutines.launch

/**
 * Kyraa Mode. One tap hands the whole voice conversation to Kyraa: her own personality, voice and way of talking.
 * The whole screen is hers: its own theme (no app theme is applied), a vivid candy-sunset look that fills the screen edge to
 * edge behind the system bars, and a completely still backdrop of hearts, kisses, flowers and sparkles.
 */
class KyraaModeActivity : AppCompatActivity(), JarvisOwnsTheme {

    private val white = Color.WHITE
    private val softWhite = 0xE6FFFFFF.toInt()
    private val rose = 0xFFE0267A.toInt()
    private val plum = 0xFF4A1235.toInt()
    private val plumSoft = 0xFF8B3E6A.toInt()
    private val gold = 0xFFFFE08A.toInt()
    private val card = 0xFFFFFFFF.toInt()
    private val cardEdge = 0xFFFFC2DD.toInt()
    private val pink = 0xFFFF2E7E.toInt()
    private val pinkSoft = 0xFFFFE3EF.toInt()
    private val violet = 0xFF5B3FD6.toInt()
    private var entered = false

    private lateinit var logo: KyraaLogoView
    private lateinit var statusChip: TextView
    private lateinit var callButton: LinearLayout
    private lateinit var callTitle: TextView
    private lateinit var callSub: TextView
    private class Card(val box: LinearLayout, val title: TextView, val blurb: TextView, val mark: TextView)
    private val moodCards = LinkedHashMap<KyraaMode.Mood, Card>()
    private class Tile(val box: LinearLayout, val title: TextView, val sub: TextView?, val check: TextView?)
    private val petTiles = LinkedHashMap<String, Tile>()
    private val voiceTiles = LinkedHashMap<String, Tile>()
    private lateinit var memCount: TextView
    private lateinit var memHighlights: TextView
    private lateinit var callIcon: TextView
    private lateinit var callArrow: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(KyraaBackdropDrawable())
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
        com.jarvis.assistant.persona.KyraaMigration.run(this)
        setContentView(buildScreen())
        refresh()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { KyraaMode.active.collect { refresh() } }
                launch { LifeMemoryDatabase.get(this@KyraaModeActivity).dao().memoriesFlow().collect { updateMemoryCard(it) } }
                launch { com.jarvis.assistant.persona.PersonaMode.switchEvents.collect { p -> com.jarvis.assistant.ui.ultron.PersonaSwitchAnimator.show(this@KyraaModeActivity, p) } }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // building blocks
    // ------------------------------------------------------------------------------------------------------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpf(v: Float): Float = v * resources.displayMetrics.density

    private fun shape(fill: Int, edge: Int, radius: Float, edgeWidthDp: Int = 1): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dpf(radius)
        if (edgeWidthDp > 0) setStroke(dp(edgeWidthDp), edge)
    }

    private fun gradient(colors: IntArray, radius: Float, edge: Int = Color.TRANSPARENT): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            cornerRadius = dpf(radius)
            if (edge != Color.TRANSPARENT) setStroke(dp(1), edge)
        }

    /** A deep magenta shadow under a card (API 28 and up; older phones get the normal shadow). */
    private fun lift(v: View, elevationDp: Int) {
        v.elevation = dpf(elevationDp.toFloat())
        if (Build.VERSION.SDK_INT >= 28) {
            v.outlineSpotShadowColor = 0xFF7A0F55.toInt()
            v.outlineAmbientShadowColor = 0xFF7A0F55.toInt()
        }
    }

    /** A white ripple that follows the card's rounded corners. */
    private fun ripple(v: View, radius: Float) {
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dpf(radius) }
        v.foreground = RippleDrawable(ColorStateList.valueOf(0x33FF2E7E), null, mask)
        v.isClickable = true
        v.isFocusable = true
    }

    /** Every button dips a little under the finger and springs back, so it feels like something you really pressed. */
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
        addView(text(value, 12f, white, JarvisFonts.hudBold, 0.16f))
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

        // top bar
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val back = ImageView(this).apply {
            setImageResource(R.drawable.ic_kyraa_back)
            scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(card) }
            imageTintList = ColorStateList.valueOf(pink)
            contentDescription = getString(R.string.kyraa_back)
            setOnClickListener { finish() }
        }
        ripple(back, 24f)
        pressable(back)
        lift(back, 4)
        top.addView(back, LinearLayout.LayoutParams(dp(50), dp(50)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titles.addView(text("Kyraa 💖", 26f, white, JarvisFonts.serifSemibold))
        titles.addView(text("YOUR SWEETHEART", 10f, gold, JarvisFonts.hudMedium, 0.2f).apply { setPadding(0, dp(5), 0, 0) })
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(top)

        // hero
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(22), dp(18), dp(24))
            background = shape(card, cardEdge, 34f, 2)
        }
        lift(hero, 8)
        hero.addView(text("🌸  💖  🦋  💖  🌸", 18f, plum, JarvisFonts.displayMedium).apply { gravity = Gravity.CENTER })
        logo = KyraaLogoView(this)
        hero.addView(logo, LinearLayout.LayoutParams(dp(210), dp(210)).apply { topMargin = dp(4) })
        hero.addView(text("Kyraa", 40f, plum, JarvisFonts.serifSemibold).apply { setPadding(0, dp(4), 0, 0) })
        hero.addView(text("said “kai-raa”  🎀", 11.5f, pink, JarvisFonts.hudBold, 0.14f).apply { setPadding(0, dp(8), 0, 0) })
        hero.addView(text("Sweet. Caring. Always on your side. 💕", 14f, plumSoft, JarvisFonts.roundMedium).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0)
        })
        statusChip = text("", 11.5f, white, JarvisFonts.hudBold, 0.12f).apply { setPadding(dp(16), dp(9), dp(16), dp(9)) }
        hero.addView(statusChip, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
        col.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })

        // the call button: a glossy, glowing candy button with a round icon badge and an arrow
        callButton = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(14), 0)
            setOnClickListener {
                it.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
                toggle()
            }
        }
        callIcon = text("", 24f, white, JarvisFonts.displayBold).apply { gravity = Gravity.CENTER }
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

        // mood
        col.addView(heading("💞", "HER MOOD"))
        val moodGlyph = mapOf(KyraaMode.Mood.SWEET to "🥰", KyraaMode.Mood.FLIRTY to "😘", KyraaMode.Mood.DRAMATIC to "🔥")
        KyraaMode.Mood.values().forEach { mood ->
            val box = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(16), dp(14))
                setOnClickListener { chooseMood(mood, it) }
            }
            val badge = text(moodGlyph[mood] ?: "💗", 24f, plum, JarvisFonts.displayMedium).apply {
                gravity = Gravity.CENTER
                background = shape(pinkSoft, cardEdge, 16f)
            }
            box.addView(badge, LinearLayout.LayoutParams(dp(50), dp(50)))
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(10), 0) }
            val title = text(mood.title, 15.5f, plum, JarvisFonts.roundSemibold)
            val blurb = text(mood.blurb, 12.5f, plumSoft, JarvisFonts.roundRegular).apply { setPadding(0, dp(5), 0, 0) }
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

        // what she calls you: tile buttons, emoji on top
        col.addView(heading("💌", "WHAT SHE CALLS YOU"))
        val petEmoji = mapOf("Jaan" to "💗", "Babu" to "😘", "Sona" to "🌟", "Shona" to "🍯", "Baby" to "🧸", "Cutie" to "🍬", "" to "💞")
        val petGrid = GridLayout(this).apply { columnCount = 3 }
        KyraaMode.PET_NAMES.forEach { pet ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(12), dp(6), dp(12))
                minimumHeight = dp(84)
                setOnClickListener { choosePet(pet, it) }
            }
            val emoji = text(petEmoji[pet] ?: "💗", 26f, plum, JarvisFonts.displayMedium).apply { gravity = Gravity.CENTER }
            val name = text(if (pet.isEmpty()) "My name" else pet, 13.5f, plum, JarvisFonts.roundSemibold).apply { gravity = Gravity.CENTER; setPadding(0, dp(7), 0, 0) }
            box.addView(emoji)
            box.addView(name)
            ripple(box, 22f)
            pressable(box)
            petTiles[pet] = Tile(box, name, null, null)
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f))
                .apply { width = 0; setMargins(dp(4), dp(5), dp(4), dp(5)) }
            petGrid.addView(box, lp)
        }
        col.addView(petGrid, LinearLayout.LayoutParams(-1, -2))

        // voice: two-line buttons with a tick
        col.addView(heading("🎙️", "HER VOICE"))
        col.addView(text("A sweet, soft voice that speaks Hindi, Hinglish and every Indian language the way a native does. Pick the one you love most. 🎶", 12.5f, softWhite, JarvisFonts.roundRegular).apply {
            setPadding(dp(4), 0, dp(4), dp(12))
        })
        val grid = GridLayout(this).apply { columnCount = 2 }
        VoiceCatalog.female.forEach { v ->
            val box = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(10), dp(10))
                minimumHeight = dp(62)
                setOnClickListener { chooseVoice(v.name, it) }
            }
            box.addView(text("🎶", 20f, plum, JarvisFonts.displayMedium).apply { setPadding(0, 0, dp(10), 0) })
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val name = text(v.name, 14.5f, plum, JarvisFonts.roundSemibold).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            val style = text(v.style, 11.5f, plumSoft, JarvisFonts.roundRegular).apply { setPadding(0, dp(3), 0, 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            copy.addView(name)
            copy.addView(style)
            box.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            val check = text("", 12f, pink, JarvisFonts.displayBold).apply { gravity = Gravity.CENTER }
            box.addView(check, LinearLayout.LayoutParams(dp(24), dp(24)))
            ripple(box, 20f)
            pressable(box)
            voiceTiles[v.name] = Tile(box, name, style, check)
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f))
                .apply { width = 0; setMargins(dp(4), dp(5), dp(4), dp(5)) }
            grid.addView(box, lp)
        }
        col.addView(grid, LinearLayout.LayoutParams(-1, -2))

        // what she remembers
        col.addView(heading("🧠", "WHAT SHE REMEMBERS"))
        val mem = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = shape(card, cardEdge, 26f, 2)
        }
        lift(mem, 4)
        memCount = text("", 16f, plum, JarvisFonts.roundBold)
        memHighlights = text("", 13f, plumSoft, JarvisFonts.roundRegular).apply { setPadding(0, dp(10), 0, 0); setLineSpacing(dpf(3f), 1f) }
        mem.addView(memCount)
        mem.addView(memHighlights)
        mem.addView(text("Everything you tell her, and everything you tell Jarvis, is remembered for life and shared between them. She brings it up, asks how things went and reminds you of the important things. 💕", 12.5f, plumSoft, JarvisFonts.roundRegular).apply { setPadding(0, dp(12), 0, 0) })
        val seeAll = text("See everything she remembers  ›", 14.5f, white, JarvisFonts.roundBold).apply {
            gravity = Gravity.CENTER
            background = shape(pink, white, 26f, 2)
            setOnClickListener { startActivity(android.content.Intent(this@KyraaModeActivity, LifeMemoryActivity::class.java)) }
        }
        ripple(seeAll, 26f)
        pressable(seeAll)
        lift(seeAll, 6)
        mem.addView(seeAll, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(16) })
        col.addView(mem, LinearLayout.LayoutParams(-1, -2))

        // how to call her
        col.addView(heading("📞", "CALL HER ANYTIME"))
        val how = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = shape(card, cardEdge, 26f, 2)
        }
        lift(how, 4)
        how.addView(text("Wake her straight from standby, or bring her into a Jarvis call. Say it in any language, any way.", 12.5f, plumSoft, JarvisFonts.roundRegular))
        listOf("💋" to "“Hey Kai-raa”", "🌹" to "“Hello Kai-raa”", "🥰" to "“Suno Kai-raa”", "🦋" to "“Jarvis, Kyraa se baat karao”").forEach { (emoji, phrase) ->
            how.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
                addView(text(emoji, 16f, plum, JarvisFonts.displayBold).apply { setPadding(0, 0, dp(10), 0) })
                addView(text(phrase, 14.5f, plum, JarvisFonts.roundSemibold))
            })
        }
        how.addView(text("To go back, tell her “Jarvis ko bulao”. She will sulk a little first, then switch with a kiss. 😘", 12.5f, plumSoft, JarvisFonts.roundRegular).apply { setPadding(0, dp(16), 0, 0) })
        col.addView(how, LinearLayout.LayoutParams(-1, -2))

        col.addView(text("Kyraa is an AI companion made for fun and company 💕 She is flirty and caring, never explicit, and she still does everything Jarvis can do.", 11.5f, softWhite, JarvisFonts.roundRegular).apply {
            gravity = Gravity.CENTER; setPadding(dp(10), dp(26), dp(10), 0)
        })

        // each section settles in once when the screen opens (the background itself never moves)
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

    // ------------------------------------------------------------------------------------------------------------
    // actions
    // ------------------------------------------------------------------------------------------------------------

    private fun updateMemoryCard(items: List<LifeMemoryEntity>) {
        if (!::memCount.isInitialized) return
        memCount.text = "💭  ${items.size} things remembered"
        memHighlights.text = if (items.isEmpty()) "She will start remembering the moment you talk to her." else items.sortedByDescending { it.importance * 1_000_000_000L + it.createdAt / 1000L }.take(3).joinToString("\n") { "•  " + it.text.take(110) }
    }

    private fun tick(v: View) { v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }

    private fun toggle() {
        val toKyraa = !KyraaMode.isActive(this)
        JarvisConversationService.requestPersonaSwitch(this, toKyraa)
        refresh()
    }

    private fun chooseMood(mood: KyraaMode.Mood, v: View) {
        tick(v)
        KyraaMode.setMood(this, mood)
        applyToLiveCall()
        refresh()
    }

    private fun choosePet(pet: String, v: View) {
        tick(v)
        KyraaMode.setPetName(this, pet)
        applyToLiveCall()
        refresh()
    }

    private fun chooseVoice(name: String, v: View) {
        tick(v)
        KyraaMode.setVoice(this, name)
        applyToLiveCall()
        refresh()
    }

    /** A running Kyraa call picks up the new mood, name or voice by restarting its session. */
    private fun applyToLiveCall() {
        if (KyraaMode.isActive(this)) JarvisConversationService.restartSession()
    }

    /** A selected button is solid hot pink with a white ring; the others are solid white with a soft pink edge. */
    private fun paintTile(tile: Tile, chosen: Boolean, radius: Float) {
        tile.box.background = if (chosen) shape(pink, white, radius, 2) else shape(card, cardEdge, radius, 2)
        tile.box.isSelected = chosen
        tile.title.setTextColor(if (chosen) white else plum)
        tile.sub?.setTextColor(if (chosen) white else plumSoft)
        tile.check?.apply {
            text = if (chosen) "✓" else ""
            setTextColor(pink)
            background = if (chosen) shape(white, white, 12f, 0) else shape(Color.TRANSPARENT, cardEdge, 12f, 2)
        }
        lift(tile.box, if (chosen) 8 else 3)
    }

    private fun refresh() {
        if (!::logo.isInitialized) return
        val on = KyraaMode.isActive(this)
        logo.setKyraa(true)
        statusChip.text = if (on) "💖 KYRAA IS WITH YOU" else "😴 KYRAA IS RESTING"
        statusChip.background = shape(if (on) pink else pinkSoft, if (on) pink else cardEdge, 100f)
        statusChip.setTextColor(if (on) white else plumSoft)
        callTitle.text = if (on) "Back to Jarvis" else "Call Kyraa"
        callSub.text = if (on) "She will protest a little first 🥺" else "She says hello the moment you tap 😘"
        callIcon.text = if (on) "J" else "💖"
        callIcon.setTextColor(if (on) violet else pink)
        callIcon.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(card) }
        callArrow.alpha = 1f
        callButton.background = GradientDrawable().apply {
            cornerRadius = dpf(38f)
            setColor(if (on) violet else pink)
            setStroke(dp(3), card)
        }
        ripple(callButton, 38f)
        callButton.contentDescription = callTitle.text.toString() + ". " + callSub.text

        val mood = KyraaMode.mood(this)
        moodCards.forEach { (m, mc) ->
            val chosen = m == mood
            mc.box.background = if (chosen) shape(pink, white, 24f, 2) else shape(card, cardEdge, 24f, 2)
            mc.box.isSelected = chosen
            mc.title.setTextColor(if (chosen) white else plum)
            mc.blurb.setTextColor(if (chosen) white else plumSoft)
            mc.mark.text = if (chosen) "✓" else ""
            mc.mark.setTextColor(pink)
            mc.mark.background = if (chosen) shape(white, white, 13f, 0) else shape(Color.TRANSPARENT, cardEdge, 13f, 2)
        }
        val pet = KyraaMode.petName(this)
        petTiles.forEach { (name, tile) -> paintTile(tile, name == pet, 22f) }
        val voice = KyraaMode.voice(this)
        voiceTiles.forEach { (name, tile) -> paintTile(tile, name == voice, 20f) }
    }
}
