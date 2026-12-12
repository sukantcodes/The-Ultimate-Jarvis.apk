package com.jarvis.assistant.persona

import android.content.Context
import com.jarvis.assistant.voice.VoiceCatalog
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Kyraa Mode: when it is on, the whole voice conversation is Kyraa (her own personality, her own voice) instead of Jarvis.
 * Nothing about the user's own Jarvis settings is changed; Kyraa is applied on top while the mode is on, and the next
 * session simply goes back to Jarvis when it is turned off.
 */
object KyraaMode {

    enum class Mood(val key: String, val title: String, val blurb: String) {
        SWEET("sweet", "Sweet and caring", "Soft, loving and gentle. Happy giggles, shy moments and a small pout when you ignore her."),
        FLIRTY("flirty", "Flirty and playful", "Teasing, laughing, flirty and full of pet names. Quick fake anger that melts the moment you say sorry."),
        DRAMATIC("dramatic", "Intense and emotional", "The full girlfriend: she laughs out loud, gets properly angry, cries, gets jealous, clings and makes up, all in one call.");

        companion object {
            fun fromKey(key: String?): Mood = values().firstOrNull { it.key == key } ?: DRAMATIC
        }
    }

    const val DEFAULT_VOICE = "Sulafat"

    private const val PREFS = "jarvis_kyraa_mode"
    private const val KEY_ACTIVE = "active"
    private const val KEY_MOOD = "mood"
    private const val KEY_VOICE = "voice"
    private const val KEY_PET = "pet_name"

    /** What she calls the user most. An empty choice means "use my name". */
    val PET_NAMES: List<String> = listOf("Jaan", "Babu", "Sona", "Shona", "Baby", "Cutie", "")

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val activeState = MutableStateFlow(false)
    /** True while Kyraa is the one talking. */
    val active: StateFlow<Boolean> = activeState.asStateFlow()

    private val switchFlow = MutableSharedFlow<Boolean>(extraBufferCapacity = 4)
    /** Emits true when the call moves to Kyraa and false when it moves back to Jarvis (used for the switch animation). */
    val switchEvents: SharedFlow<Boolean> = switchFlow.asSharedFlow()

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    fun addListener(l: () -> Unit) { listeners.addIfAbsent(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    fun isActive(ctx: Context): Boolean {
        val on = PersonaMode.isKyraa(ctx)
        if (activeState.value != on) activeState.value = on
        return on
    }

    /** Turns the mode on or off. [announce] plays the switch animation on screen. */
    fun setActive(ctx: Context, on: Boolean, announce: Boolean = true) {
        val was = isActive(ctx)
        PersonaMode.setPersona(ctx, if (on) PersonaMode.Persona.KYRAA else PersonaMode.Persona.JARVIS, announce = false)
        activeState.value = on
        listeners.forEach { runCatching { it() } }
        if (announce && was != on) switchFlow.tryEmit(on)
    }

    fun mood(ctx: Context): Mood = Mood.fromKey(prefs(ctx).getString(KEY_MOOD, null))

    fun setMood(ctx: Context, mood: Mood) {
        prefs(ctx).edit().putString(KEY_MOOD, mood.key).apply()
    }

    fun petName(ctx: Context): String = prefs(ctx).getString(KEY_PET, "Jaan") ?: "Jaan"

    fun setPetName(ctx: Context, name: String) {
        if (name in PET_NAMES) prefs(ctx).edit().putString(KEY_PET, name).apply()
    }

    /** Kyraa's own Gemini voice. Always a female voice from the catalogue. */
    fun voice(ctx: Context): String {
        val saved = prefs(ctx).getString(KEY_VOICE, null)
        return if (saved != null && VoiceCatalog.female.any { it.name == saved }) saved else DEFAULT_VOICE
    }

    fun setVoice(ctx: Context, name: String) {
        if (VoiceCatalog.female.any { it.name == name }) prefs(ctx).edit().putString(KEY_VOICE, name).apply()
    }

    // ------------------------------------------------------------------------------------------------------------
    // Hearing "I want to talk to Kyraa" in any language
    // ------------------------------------------------------------------------------------------------------------

    /** Kyraa's name as speech recognition tends to write it, in Latin and Devanagari. */
    private val nameRegex = Regex(
        "(?<![\\p{L}\\p{N}])(?:ky+a*r+a+|ki+a*r+a+|ki+y+a+r+a+|ka+i+r+a+|ka+y+r+a+|ke+r+a+|c[iy]+a*r+a+|" +
            "क्यारा|कायरा|कीरा|कियारा|किआरा|कैरा|काइरा|क्यरा|कयरा)(?![\\p{L}\\p{N}])",
        RegexOption.IGNORE_CASE
    )

    /** Words that mean "talk / switch / call" in the languages Jarvis speaks. A bare name said by itself also counts. */
    private val intentWords = listOf(
        "baat", "bat karo", "talk", "speak", "switch", "bula", "call", "karao", "karwa", "kara do", "milao", "mila do", "chat",
        "connect", "change", "aao", "aa jao", "bolo", "saath", "sath", "with", "want", "chahiye", "chahta", "chahti", "karni", "karna",
        "बात", "बुला", "स्विच", "करा", "मिला", "आओ", "बोलो", "साथ", "चाहिए", "करनी", "करना",
        "बोल", "பேச", "మాట్లాడ", "কথা", "ಮಾತ", "സംസാര", "ਗੱਲ", "વાત", "କଥା"
    )

    /** True when [text] (what the user just said) is a request to move the conversation to Kyraa. */
    fun wantsKyraa(text: String): Boolean {
        val t = text.trim().lowercase()
        if (t.length < 4 || t.length > 160) return false
        if (!nameRegex.containsMatchIn(t)) return false
        val words = t.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size <= 4) return true
        return intentWords.any { t.contains(it) }
    }
}

/** Earlier builds had a "Maya" companion that changed the saved personality and voice. This puts those back once. */
object KyraaMigration {
    fun run(ctx: Context) {
        runCatching {
            val old = ctx.applicationContext.getSharedPreferences("jarvis_maya_mode", Context.MODE_PRIVATE)
            if (!old.getBoolean("active", false)) return
            val prefs = com.jarvis.assistant.JarvisApp.instance.preferences
            prefs.personality = old.getString("previous_personality", "assistant") ?: "assistant"
            prefs.voice = old.getString("previous_voice", "Kore") ?: "Kore"
            val store = com.jarvis.assistant.voice.VoiceGenderStore(ctx.applicationContext)
            store.gender = com.jarvis.assistant.voice.VoiceGender.fromKey(old.getString("previous_gender", "unspecified"))
            store.femaleVoice = old.getString("previous_female_voice", "Kore") ?: "Kore"
            com.jarvis.assistant.skills.SkillStore.get(ctx.applicationContext).setEnabled("maya-companion", false)
            old.edit().putBoolean("active", false).apply()
        }
    }
}
