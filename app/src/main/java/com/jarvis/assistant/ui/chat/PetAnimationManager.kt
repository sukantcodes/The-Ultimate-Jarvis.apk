package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.util.JarvisFonts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Single source of truth for pet colours, animations, priority/fallback resolution,
 * celebration grief-safety, and instant chat/voice colour commands.
 *
 * Pack integration note (zero duplicates):
 * - Already in repo & left untouched: all 12 Beige clips (+ notes/music dark), all 6 Dance 9:16 clips,
 *   Flip (light/dark), and Pair Two Pets (light/dark).
 * - Added from pack: 10 Red clips (new default), 10 Powder Blue clips, and 2 Call Idle clips.
 */
object PetAnimationManager {

    enum class PetColour(
        val id: String,
        val displayName: String,
        /** Representative ARGB swatch for the pet preview circle in the picker (data, not UI chrome). */
        val swatchColor: Int
    ) {
        RED("red", "Red", 0xFFD64844.toInt()),
        POWDER_BLUE("blue", "Powder Blue", 0xFF7AB2D6.toInt()),
        BEIGE("beige", "Beige", 0xFFDCC6A8.toInt());

        companion object {
            val DEFAULT: PetColour = RED
            fun fromId(raw: String?): PetColour =
                values().firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: DEFAULT
        }
    }

    sealed class ColourCommand {
        data class Matched(val colour: PetColour, val replyText: String) : ColourCommand()
        data class Unsupported(val requested: String, val replyText: String) : ColourCommand()
    }

    private const val PREFS = "jolly_pet"
    private const val KEY_COLOUR = "pet_colour"
    private const val AVAILABLE_COLOURS_TEXT = "Red, Powder Blue, aur Beige"

    private val _colourFlow = MutableStateFlow(PetColour.DEFAULT)
    val colourFlow: StateFlow<PetColour> = _colourFlow.asStateFlow()

    @Volatile private var loaded = false
    private val listeners = CopyOnWriteArraySet<(PetColour) -> Unit>()

    fun current(context: Context): PetColour {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    val saved = context.applicationContext
                        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .getString(KEY_COLOUR, null)
                    _colourFlow.value = PetColour.fromId(saved)
                    loaded = true
                }
            }
        }
        return _colourFlow.value
    }

    fun save(context: Context, colour: PetColour) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_COLOUR, colour.id)
            .commit()
        loaded = true
        _colourFlow.value = colour
        listeners.forEach { runCatching { it(colour) } }
    }

    fun addListener(listener: (PetColour) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (PetColour) -> Unit) {
        listeners.remove(listener)
    }

    /**
     * Resolves the exact `res/raw` clip for [state], light/dark [dark], and [colour].
     * Guide fallback rules:
     * - Taking Notes on Blue/Red falls back to Working.
     * - Playing Music on Blue/Red falls back to Idle.
     * - Call Idle, Flip, and Pair are shared special clips (light/dark).
     */
    fun resFor(state: JollyPetView.State, dark: Boolean, colour: PetColour): Int = when (state) {
        JollyPetView.State.CALL_IDLE -> if (dark) R.raw.pet_call_idle_dark else R.raw.pet_call_idle_light
        JollyPetView.State.FLIP -> if (dark) R.raw.pet_flip_dark else R.raw.pet_flip_light
        JollyPetView.State.PAIR -> if (dark) R.raw.pet_pair_dark else R.raw.pet_pair_light
        JollyPetView.State.IDLE -> when (colour) {
            PetColour.RED -> if (dark) R.raw.jolly_idle_red_dark else R.raw.jolly_idle_red
            PetColour.POWDER_BLUE -> if (dark) R.raw.jolly_idle_blue_dark else R.raw.jolly_idle_blue
            PetColour.BEIGE -> if (dark) R.raw.jolly_idle_dark else R.raw.jolly_idle
        }
        JollyPetView.State.WAKING -> when (colour) {
            PetColour.RED -> if (dark) R.raw.jolly_waking_red_dark else R.raw.jolly_waking_red
            PetColour.POWDER_BLUE -> if (dark) R.raw.jolly_waking_blue_dark else R.raw.jolly_waking_blue
            PetColour.BEIGE -> if (dark) R.raw.jolly_waking_dark else R.raw.jolly_waking
        }
        JollyPetView.State.WORKING -> when (colour) {
            PetColour.RED -> if (dark) R.raw.jolly_working_red_dark else R.raw.jolly_working_red
            PetColour.POWDER_BLUE -> if (dark) R.raw.jolly_working_blue_dark else R.raw.jolly_working_blue
            PetColour.BEIGE -> if (dark) R.raw.jolly_working_dark else R.raw.jolly_working
        }
        JollyPetView.State.MAKING -> when (colour) {
            PetColour.RED -> if (dark) R.raw.jolly_making_red_dark else R.raw.jolly_making_red
            PetColour.POWDER_BLUE -> if (dark) R.raw.jolly_making_blue_dark else R.raw.jolly_making_blue
            PetColour.BEIGE -> if (dark) R.raw.jolly_making_dark else R.raw.jolly_making
        }
        JollyPetView.State.MILESTONE -> when (colour) {
            PetColour.RED -> if (dark) R.raw.jolly_milestone_red_dark else R.raw.jolly_milestone_red
            PetColour.POWDER_BLUE -> if (dark) R.raw.jolly_milestone_blue_dark else R.raw.jolly_milestone_blue
            PetColour.BEIGE -> if (dark) R.raw.jolly_milestone_dark else R.raw.jolly_milestone
        }
        JollyPetView.State.TAKING_NOTES -> when (colour) {
            PetColour.BEIGE -> if (dark) R.raw.jolly_taking_notes_dark else R.raw.jolly_taking_notes
            PetColour.RED -> if (dark) R.raw.jolly_working_red_dark else R.raw.jolly_working_red
            PetColour.POWDER_BLUE -> if (dark) R.raw.jolly_working_blue_dark else R.raw.jolly_working_blue
        }
        JollyPetView.State.PLAYING_MUSIC -> when (colour) {
            PetColour.BEIGE -> if (dark) R.raw.jolly_playing_music_dark else R.raw.jolly_playing_music
            PetColour.RED -> if (dark) R.raw.jolly_idle_red_dark else R.raw.jolly_idle_red
            PetColour.POWDER_BLUE -> if (dark) R.raw.jolly_idle_blue_dark else R.raw.jolly_idle_blue
        }
    }

    /** Guide rule: NEVER play Dance or Milestone on grief/death/loss messages. */
    fun shouldBlockCelebration(text: String): Boolean = MessageReactions.isGriefOrLoss(text)

    private val PET_WORD = Regex("""(\bpet\b|\bjolly\b|\bcompanion\b|पेट|जॉली)""", RegexOption.IGNORE_CASE)
    private val CHANGE_VERB = Regex(
        """(\b(kar|karo|kardo|kar\s+do|lagao|laga\s+do|badlo|badal\s+do|change|set|make|switch|colour|color|rang)\b|कर|करो|लगाओ|बदलो|रंग)""",
        RegexOption.IGNORE_CASE
    )
    private val UNSUPPORTED_COLOUR = Regex(
        """\b(green|yellow|purple|pink|orange|black|white|grey|gray|brown|gold|silver|violet|indigo|cyan|hara|peela|pila|gulabi|narangi|kala|safed|bhura|baingani)\b|हरा|पीला|गुलाबी|नारंगी|काला|सफेद|भूरा|बैंगनी""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Parses direct local pet-colour commands for chat & background voice (no LLM wait).
     * Returns null when [text] is not asking to change the pet's colour.
     */
    fun parseColourCommand(text: String): ColourCommand? {
        val raw = text.trim()
        if (raw.isEmpty() || raw.length > 120) return null
        if (!PET_WORD.containsMatchIn(raw) || !CHANGE_VERB.containsMatchIn(raw)) return null
        val t = raw.lowercase(Locale.ROOT)

        val matched = when {
            Regex("""\b(powder\s*blue|blue|neela|nila|sky\s*blue)\b|नीला|पाउडर\s*ब्लू|ब्लू""").containsMatchIn(t) ->
                PetColour.POWDER_BLUE
            Regex("""\b(red|laal|lal)\b|लाल|रेड""").containsMatchIn(t) ->
                PetColour.RED
            Regex("""\b(beige|cream|skin|biscuit|off\s*white)\b|बेज|क्रीम""").containsMatchIn(t) ->
                PetColour.BEIGE
            else -> null
        }
        if (matched != null) {
            return ColourCommand.Matched(
                colour = matched,
                replyText = "Ho gaya, pet ${matched.displayName} kar diya."
            )
        }
        val bad = UNSUPPORTED_COLOUR.find(t)?.value ?: return null
        return ColourCommand.Unsupported(
            requested = bad,
            replyText = "\"$bad\" colour abhi available nahi hai. Sirf 3 pet colours hain: $AVAILABLE_COLOURS_TEXT."
        )
    }

    /** Applies a parsed [ColourCommand.Matched] immediately and returns the honest reply string. */
    fun tryHandleCommand(context: Context, text: String): String? = when (val cmd = parseColourCommand(text)) {
        is ColourCommand.Matched -> {
            save(context, cmd.colour)
            cmd.replyText
        }
        is ColourCommand.Unsupported -> cmd.replyText
        null -> null
    }

    /**
     * Settings picker dialog with a small pet colour preview badge per option and a tick on the active choice.
     * Applies immediately without restarting the app.
     */
    fun showColourPickerDialog(context: Context, onChanged: ((PetColour) -> Unit)? = null) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val active = current(context)
        val accent = ChatThemeColors.accent(context)
        val primary = ChatThemeColors.textPrimary(context)
        val muted = ChatThemeColors.textMuted(context)
        val border = ChatThemeColors.cardBorder(context)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(12))
        }
        root.addView(TextView(context).apply {
            text = "Apne pet ka colour chuno (turant lagu hoga, bina restart)."
            textSize = 13f
            setTextColor(muted)
            setPadding(dp(4), 0, dp(4), dp(12))
        })

        lateinit var dialog: androidx.appcompat.app.AlertDialog
        for (colour in PetColour.values()) {
            val selected = colour == active
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(60)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = 16f * d
                    setColor(if (selected) ColorUtils.setAlphaComponent(accent, 24) else Color.TRANSPARENT)
                    setStroke(dp(1), if (selected) accent else border)
                }
                isClickable = true
                isFocusable = true
                contentDescription = "${colour.displayName}${if (selected) ", selected" else ""}"
            }
            // Small circular pet preview swatch
            val preview = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colour.swatchColor)
                    setStroke(dp(2), ColorUtils.setAlphaComponent(primary, 60))
                }
            }
            row.addView(preview, LinearLayout.LayoutParams(dp(34), dp(34)))
            val labelCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), 0, dp(8), 0)
            }
            labelCol.addView(TextView(context).apply {
                text = colour.displayName + if (colour == PetColour.DEFAULT) " (Default)" else ""
                textSize = 15.5f
                typeface = JarvisFonts.semibold
                setTextColor(primary)
            })
            labelCol.addView(TextView(context).apply {
                text = when (colour) {
                    PetColour.RED -> "Light & dark animations included"
                    PetColour.POWDER_BLUE -> "Light & dark animations included"
                    PetColour.BEIGE -> "Includes Notes & Music clips"
                }
                textSize = 12f
                setTextColor(muted)
            })
            row.addView(labelCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (selected) {
                row.addView(TextView(context).apply {
                    text = "✓"
                    textSize = 18f
                    typeface = JarvisFonts.bold
                    setTextColor(accent)
                })
            }
            row.setOnClickListener {
                save(context, colour)
                onChanged?.invoke(colour)
                dialog.dismiss()
            }
            root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }

        dialog = MaterialAlertDialogBuilder(context, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Pet Colour")
            .setView(root)
            .setNegativeButton("Band karo", null)
            .show()
    }
}
