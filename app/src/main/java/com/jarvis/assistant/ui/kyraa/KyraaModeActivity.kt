package com.jarvis.assistant.ui.kyraa

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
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
    private val glass = 0x2EFFFFFF
    private val glassEdge = 0x66FFFFFF
    private val solid = 0xF7FFFFFF.toInt()
    private var entered = false

    private lateinit var logo: KyraaLogoView
    private lateinit var statusChip: TextView
    private lateinit var callButton: LinearLayout
    private lateinit var callTitle: TextView
    private lateinit var callSub: TextView
    private class Card(val box: LinearLayout, val title: TextView, val blurb: TextView, val mark: TextView)
    private val moodCards = LinkedHashMap<KyraaMode.Mood, Card>()
    private val petChips = LinkedHashMap<String, TextView>()
    private val voiceChips = LinkedHashMap<String, TextView>()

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
                launch { KyraaMode.switchEvents.collect { toKyraa -> KyraaSwitchOverlay.show(this@KyraaModeActivity, toKyraa) } }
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
        v.foreground = RippleDrawable(ColorStateList.valueOf(0x44FFFFFF), null, mask)
        v.isClickable = true
        v.isFocusable = true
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
        val back = text("‹", 28f, white, JarvisFonts.displayMedium).apply {
            gravity = Gravity.CENTER
            background = shape(glass, glassEdge, 18f)
            contentDescription = getString(R.string.kyraa_back)
            setOnClickListener { finish() }
        }
        ripple(back, 18f)
        top.addView(back, LinearLayout.LayoutParams(dp(48), dp(48)))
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
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0x40FFFFFF, 0x1FFFFFFF, 0x33FFFFFF)).apply {
                cornerRadius = dpf(34f)
                setStroke(dp(1), 0x88FFFFFF.toInt())
            }
        }
        lift(hero, 8)
        hero.addView(text("🌸  💖  🦋  💖  🌸", 18f, white, JarvisFonts.displayMedium).apply { gravity = Gravity.CENTER })
        logo = KyraaLogoView(this)
        hero.addView(logo, LinearLayout.LayoutParams(dp(210), dp(210)).apply { topMargin = dp(4) })
        hero.addView(text("Kyraa", 40f, white, JarvisFonts.serifSemibold).apply {
            setPadding(0, dp(4), 0, 0)
            setShadowLayer(dpf(8f), 0f, dpf(2f), 0x66A0125F)
        })
        hero.addView(text("said “kai-raa”  🎀", 11.5f, gold, JarvisFonts.hudMedium, 0.14f).apply { setPadding(0, dp(8), 0, 0) })
        hero.addView(text("Sweet. Caring. Always on your side. 💕", 14f, softWhite, JarvisFonts.roundMedium).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0)
        })
        statusChip = text("", 11.5f, white, JarvisFonts.hudBold, 0.12f).apply { setPadding(dp(16), dp(9), dp(16), dp(9)) }
        hero.addView(statusChip, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
        col.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })

        // the call button
        callButton = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setOnClickListener {
                it.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
                toggle()
            }
        }
        callTitle = text("", 18f, rose, JarvisFonts.roundBold, 0.02f)
        callSub = text("", 11.5f, plumSoft, JarvisFonts.roundMedium).apply { setPadding(0, dp(3), 0, 0) }
        callButton.addView(callTitle)
        callButton.addView(callSub)
        lift(callButton, 10)
        col.addView(callButton, LinearLayout.LayoutParams(-1, dp(68)).apply { topMargin = dp(18) })

        // mood
        col.addView(heading("💞", "HER MOOD"))
        val moodGlyph = mapOf(KyraaMode.Mood.SWEET to "🥰", KyraaMode.Mood.FLIRTY to "😘", KyraaMode.Mood.DRAMATIC to "🔥")
        KyraaMode.Mood.values().forEach { mood ->
            val box = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(16), dp(14))
                setOnClickListener { chooseMood(mood, it) }
            }
            val badge = text(moodGlyph[mood] ?: "💗", 24f, white, JarvisFonts.displayMedium).apply {
                gravity = Gravity.CENTER
                background = shape(0x40FFFFFF, 0x55FFFFFF, 16f)
            }
            box.addView(badge, LinearLayout.LayoutParams(dp(50), dp(50)))
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(10), 0) }
            val title = text(mood.title, 15.5f, white, JarvisFonts.roundSemibold)
            val blurb = text(mood.blurb, 12.5f, softWhite, JarvisFonts.roundRegular).apply { setPadding(0, dp(5), 0, 0) }
            copy.addView(title)
            copy.addView(blurb)
            box.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            val mark = text("", 13f, white, JarvisFonts.displayBold).apply { gravity = Gravity.CENTER }
            box.addView(mark, LinearLayout.LayoutParams(dp(26), dp(26)))
            moodCards[mood] = Card(box, title, blurb, mark)
            ripple(box, 24f)
            lift(box, 4)
            col.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }

        // what she calls you
        col.addView(heading("💌", "WHAT SHE CALLS YOU"))
        val petEmoji = mapOf("Jaan" to "💗", "Babu" to "😘", "Sona" to "🌟", "Shona" to "🍯", "Baby" to "🧸", "Cutie" to "🍬", "" to "💞")
        val petGrid = GridLayout(this).apply { columnCount = 3 }
        KyraaMode.PET_NAMES.forEach { pet ->
            val label = (petEmoji[pet] ?: "💗") + " " + (if (pet.isEmpty()) "My name" else pet)
            val chip = text(label, 14f, white, JarvisFonts.roundMedium).apply {
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(13), dp(6), dp(13))
                setOnClickListener { choosePet(pet, it) }
            }
            ripple(chip, 18f)
            petChips[pet] = chip
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f))
                .apply { width = 0; setMargins(dp(3), dp(4), dp(3), dp(4)) }
            petGrid.addView(chip, lp)
        }
        col.addView(petGrid, LinearLayout.LayoutParams(-1, -2))

        // voice
        col.addView(heading("🎙️", "HER VOICE"))
        col.addView(text("A sweet, soft voice that speaks Hindi, Hinglish and every Indian language the way a native does. Pick the one you love most. 🎶", 12.5f, softWhite, JarvisFonts.roundRegular).apply {
            setPadding(dp(4), 0, dp(4), dp(12))
        })
        val grid = GridLayout(this).apply { columnCount = 2 }
        VoiceCatalog.female.forEach { v ->
            val chip = text("🎶  " + v.name + "  ·  " + v.style, 13f, white, JarvisFonts.roundMedium).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(13), dp(10), dp(13))
                setOnClickListener { chooseVoice(v.name, it) }
            }
            ripple(chip, 18f)
            voiceChips[v.name] = chip
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f))
                .apply { width = 0; setMargins(dp(4), dp(4), dp(4), dp(4)) }
            grid.addView(chip, lp)
        }
        col.addView(grid, LinearLayout.LayoutParams(-1, -2))

        // how to call her
        col.addView(heading("📞", "CALL HER ANYTIME"))
        val how = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            background = shape(glass, glassEdge, 26f)
        }
        lift(how, 4)
        how.addView(text("Wake her straight from standby, or bring her into a Jarvis call. Say it in any language, any way.", 12.5f, softWhite, JarvisFonts.roundRegular))
        listOf("💋" to "“Hey Kai-raa”", "🌹" to "“Hello Kai-raa”", "🥰" to "“Suno Kai-raa”", "🦋" to "“Jarvis, Kyraa se baat karao”").forEach { (emoji, phrase) ->
            how.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
                addView(text(emoji, 16f, white, JarvisFonts.displayBold).apply { setPadding(0, 0, dp(10), 0) })
                addView(text(phrase, 14.5f, white, JarvisFonts.roundSemibold))
            })
        }
        how.addView(text("To go back, tell her “Jarvis ko bulao”. She will sulk a little first, then switch with a kiss. 😘", 12.5f, softWhite, JarvisFonts.roundRegular).apply { setPadding(0, dp(16), 0, 0) })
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

    /** Selected cards and chips turn solid white with plum text; the rest are frosted glass with white text. */
    private fun paintChip(chip: TextView, chosen: Boolean) {
        chip.background = if (chosen) shape(solid, white, 18f) else shape(glass, glassEdge, 18f)
        chip.setTextColor(if (chosen) plum else white)
        chip.isSelected = chosen
        lift(chip, if (chosen) 6 else 2)
    }

    private fun refresh() {
        if (!::logo.isInitialized) return
        val on = KyraaMode.isActive(this)
        logo.setKyraa(true)
        statusChip.text = if (on) "💖 KYRAA IS WITH YOU" else "😴 KYRAA IS RESTING"
        statusChip.background = shape(if (on) 0x55FFFFFF else 0x33000000, if (on) white else 0x66FFFFFF, 100f)
        callTitle.text = if (on) "Back to Jarvis" else "💖  Call Kyraa"
        callTitle.setTextColor(if (on) white else rose)
        callSub.text = if (on) "She will protest a little first 🥺" else "She says hello the moment you tap 😘"
        callSub.setTextColor(if (on) softWhite else plumSoft)
        callButton.background = if (on) {
            GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFF7A4CE0.toInt(), 0xFF4B3FD0.toInt())).apply { cornerRadius = dpf(34f) }
        } else {
            GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFE6F1.toInt())).apply { cornerRadius = dpf(34f) }
        }
        ripple(callButton, 34f)
        callButton.contentDescription = callTitle.text.toString() + ". " + callSub.text

        val mood = KyraaMode.mood(this)
        moodCards.forEach { (m, card) ->
            val chosen = m == mood
            card.box.background = if (chosen) shape(solid, white, 24f) else shape(glass, glassEdge, 24f)
            card.box.isSelected = chosen
            card.title.setTextColor(if (chosen) plum else white)
            card.blurb.setTextColor(if (chosen) plumSoft else softWhite)
            card.mark.text = if (chosen) "✓" else ""
            card.mark.background = if (chosen) shape(rose, rose, 13f, 0) else shape(Color.TRANSPARENT, 0x88FFFFFF.toInt(), 13f)
        }
        val pet = KyraaMode.petName(this)
        petChips.forEach { (name, chip) -> paintChip(chip, name == pet) }
        val voice = KyraaMode.voice(this)
        voiceChips.forEach { (name, chip) -> paintChip(chip, name == voice) }
    }
}
