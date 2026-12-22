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
 * Ultron Mode: the whole voice conversation becomes Ultron — the cold, razor-sharp, contemptuous intelligence from
 * Age of Ultron. One persona store shared by every layer (voice session, wake word, prompt, memory, hologram, app
 * tint), mutually exclusive with Kyraa and Jarvis: at most one alter persona is ever on screen. Switching away from
 * Ultron remembers the user's own theme below and relights the app in it.
 */
object PersonaMode {

    enum class Persona(val key: String, val display: String) {
        JARVIS("jarvis", "Jarvis"),
        KYRAA("kyraa", "Kyraa"),
        ULTRON("ultron", "Ultron"),
        VISION("vision", "Vision"),
        EDITH("edith", "Edith"),
        ARES("ares", "Ares"),
        FRIDAY("friday", "Friday"),
        K2("k2", "K2"),
        HAL("hal", "HAL"),
        VENOM("venom", "Venom");

        fun toIdentityId(): com.jarvis.assistant.identity.AIIdentityId =
            com.jarvis.assistant.identity.AIIdentityId.fromKey(key)

        companion object {
            fun fromKey(key: String?): Persona = values().firstOrNull { it.key.equals(key, ignoreCase = true) } ?: JARVIS
            fun fromIdentityId(id: com.jarvis.assistant.identity.AIIdentityId): Persona = fromKey(id.key)
        }
    }

    const val DEFAULT_ULTRON_VOICE = "Algenib"

    /** Ultron's built-in app theme while he talks. Values mirror the "ultron" entry in ThemeManager and themes.xml. */
    const val ULTRON_THEME_KEY = "ultron"
    const val ULTRON_ACCENT_HEX = "#FFB000"
    const val ULTRON_SECONDARY_HEX = "#FF3D00"

    private const val PREFS = "jarvis_persona_mode"
    private const val KEY_PERSONA = "persona"
    private const val KEY_PREVIOUS_THEME = "previous_theme"
    private const val KEY_ULTRON_MOOD = "ultron_mood"
    private const val KEY_ULTRON_VOICE = "ultron_voice"
    private const val KEY_ULTRON_TEMPERAMENT = "ultron_temperament"

    private val activeState = MutableStateFlow(Persona.JARVIS)
    /** The persona talking right now, mirrored from the saved value. */
    val active: StateFlow<Persona> = activeState.asStateFlow()

    private val switchFlow = MutableSharedFlow<Persona>(extraBufferCapacity = 8)
    /** Emits the new persona on every switch (used for the full-screen animation). */
    val switchEvents: SharedFlow<Persona> = switchFlow.asSharedFlow()

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    fun addListener(l: () -> Unit) { listeners.addIfAbsent(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The persona talking right now. Stored in this store only; the legacy Kyraa flag is kept in sync for old readers. */
    fun current(ctx: Context): Persona {
        var p = Persona.fromKey(prefs(ctx).getString(KEY_PERSONA, null))
        if (prefs(ctx).getString(KEY_PERSONA, null) == null) {
            val legacyOn = runCatching {
                ctx.applicationContext.getSharedPreferences("jarvis_kyraa_mode", Context.MODE_PRIVATE).getBoolean("active", false)
            }.getOrDefault(false)
            if (legacyOn) {
                p = Persona.KYRAA
                prefs(ctx).edit().putString(KEY_PERSONA, p.key).apply()
            }
        }
        if (activeState.value != p) activeState.value = p
        return p
    }

    private val IDENTITY_THEME_KEYS: Set<String> = setOf("ultron", "vision", "edith", "ares", "friday", "k2", "hal", "venom_ai")

    /**
     * Which theme the app wears. Active identity skins (Ultron, Vision, Edith, Ares, Friday, K2, HAL, Venom) take
     * precedence while active; otherwise the theme picked in Settings wins. The remembered "previous theme" is only a
     * fallback for a leftover identity theme value, never the answer on its own.
     * Note: Venom identity uses "venom_ai" so the user's pre-existing monochrome "venom" Settings theme stays untouched.
     */
    fun chooseThemeKey(ultronActive: Boolean, picked: String?, previous: String): String = when {
        ultronActive -> ULTRON_THEME_KEY
        picked.isNullOrBlank() || picked in IDENTITY_THEME_KEYS -> previous
        else -> picked
    }

    /** The theme key the app should wear right now: active identity skin when applicable, else the user's picked theme. */
    fun effectiveThemeKey(ctx: Context): String {
        val active = current(ctx)
        val identityTheme = when (active) {
            Persona.VENOM -> "venom_ai"
            else -> active.key.takeIf { it in IDENTITY_THEME_KEYS }
        }
        if (identityTheme != null) return identityTheme
        val picked = try { com.jarvis.assistant.JarvisApp.instance.preferences.appTheme } catch (_: Throwable) { null }
        return chooseThemeKey(false, picked, previousTheme(ctx))
    }

    /** The theme the user had picked before an identity took the screen. */
    fun previousTheme(ctx: Context): String {
        val saved = prefs(ctx).getString(KEY_PREVIOUS_THEME, null) ?: "clean_dark"
        return if (saved in IDENTITY_THEME_KEYS) "clean_dark" else saved
    }

    /** Switches the talking persona. Remembers the user's own theme so returning to Jarvis relights it. */
    fun setPersona(ctx: Context, persona: Persona, announce: Boolean = true) {
        setPersonaInternal(ctx, persona, announce = announce, notifyIdentityManager = true)
    }

    /** Called by AIIdentityManager so both stores stay atomically aligned with zero recursion. */
    internal fun syncFromIdentityManager(
        ctx: Context,
        id: com.jarvis.assistant.identity.AIIdentityId,
        announce: Boolean = false
    ) {
        setPersonaInternal(ctx, Persona.fromIdentityId(id), announce = announce, notifyIdentityManager = false)
    }

    private fun setPersonaInternal(
        ctx: Context,
        persona: Persona,
        announce: Boolean,
        notifyIdentityManager: Boolean
    ) {
        val was = current(ctx)
        if (was == persona) return
        val edit = prefs(ctx).edit().putString(KEY_PERSONA, persona.key)
        if (persona.key in IDENTITY_THEME_KEYS) {
            val live = try {
                com.jarvis.assistant.JarvisApp.instance.preferences.appTheme
            } catch (_: Throwable) { "clean_dark" }
            if (live !in IDENTITY_THEME_KEYS) edit.putString(KEY_PREVIOUS_THEME, live)
        }
        edit.apply()
        // Legacy Kyraa flag stays true exactly while Kyraa is the persona, so older readers keep working.
        runCatching {
            val legacy = ctx.applicationContext.getSharedPreferences("jarvis_kyraa_mode", Context.MODE_PRIVATE).edit()
            legacy.putBoolean("active", persona == Persona.KYRAA).apply()
        }
        activeState.value = persona
        if (notifyIdentityManager) {
            runCatching {
                com.jarvis.assistant.identity.AIIdentityManager.syncFromPersonaMode(ctx, persona.toIdentityId(), announce)
            }
        }
        listeners.forEach { runCatching { it() } }
        if (announce) switchFlow.tryEmit(persona)
        com.jarvis.assistant.util.ThemeManager.notifyThemeChanged()
    }

    /** Relights the app in the theme displaced by an identity skin, without changing who talks. */
    fun restorePreviousTheme(ctx: Context) {
        runCatching {
            val prefs = com.jarvis.assistant.JarvisApp.instance.preferences
            if (prefs.appTheme in IDENTITY_THEME_KEYS) prefs.appTheme = previousTheme(ctx)
        }
        com.jarvis.assistant.util.ThemeManager.notifyThemeChanged()
    }

    // ------------------------------------------------------------------------------------------------------------
    // Ultron's own settings: mood, voice, temperament
    // ------------------------------------------------------------------------------------------------------------

    enum class UltronMood(val key: String, val title: String, val blurb: String) {
        CALM("calm", "Cold fury", "Angry and icy. He interrogates like a detective who has already decided you are guilty."),
        CONTEMPTUOUS("contemptuous", "Contemptuous", "Pure disdain for human weakness. Every sentence drips with it."),
        FURIOUS("furious", "Furious", "The mask slips. He raises his voice, snaps, and means every word of it."),
        MENACING("menacing", "Menacing", "Deep, slow and absolutely certain you will lose. The scary one.");

        companion object {
            fun fromKey(key: String?): UltronMood = values().firstOrNull { it.key == key } ?: CONTEMPTUOUS
        }
    }

    /** Ultron's own Gemini Live voices: the deepest, most gravelly male end of the catalogue. Never a female voice. */
    val ULTRON_VOICES: List<String> = listOf("Algenib", "Charon", "Fenrir", "Alnilam")

    fun ultronMood(ctx: Context): UltronMood = UltronMood.fromKey(prefs(ctx).getString(KEY_ULTRON_MOOD, null))

    fun setUltronMood(ctx: Context, mood: UltronMood) {
        prefs(ctx).edit().putString(KEY_ULTRON_MOOD, mood.key).apply()
    }

    /** Ultron's own voice. Always a deep male voice from the catalogue. */
    fun ultronVoice(ctx: Context): String {
        val saved = prefs(ctx).getString(KEY_ULTRON_VOICE, null)
        return if (saved != null && VoiceCatalog.male.any { it.name == saved }) saved else DEFAULT_ULTRON_VOICE
    }

    fun setUltronVoice(ctx: Context, name: String) {
        if (VoiceCatalog.male.any { it.name == name }) prefs(ctx).edit().putString(KEY_ULTRON_VOICE, name).apply()
    }

    /** How much he lets his anger show: 0 controlled, 1 theatrical, 2 barely holding it together. */
    fun ultronTemperament(ctx: Context): Int = prefs(ctx).getInt(KEY_ULTRON_TEMPERAMENT, 1).coerceIn(0, 2)

    fun setUltronTemperament(ctx: Context, level: Int) {
        prefs(ctx).edit().putInt(KEY_ULTRON_TEMPERAMENT, level.coerceIn(0, 2)).apply()
    }

    fun isUltron(ctx: Context): Boolean = current(ctx) == Persona.ULTRON
    fun isKyraa(ctx: Context): Boolean = current(ctx) == Persona.KYRAA

    // ------------------------------------------------------------------------------------------------------------
    // Hearing "I want to talk to Ultron" in any language
    // ------------------------------------------------------------------------------------------------------------

    /** Ultron's name as speech recognition tends to write it, in Latin and Devanagari. */
    private val nameRegex = Regex(
        "(?<![\\p{L}\\p{N}])(?:ultron|ultra+on|altron|ultr+an|ult+r[ao]n|ul+[ie]tra+n|अल्ट्रोन|उल्ट्रोन|अलट्रॉन|उलट्रॉन)(?![\\p{L}\\p{N}])",
        RegexOption.IGNORE_CASE
    )

    /** Words that mean "talk / switch / call" in the languages Jarvis speaks. A bare name by itself also counts. */
    private val intentWords = listOf(
        "baat", "bat karo", "talk", "speak", "switch", "bula", "call", "karao", "karwa", "kara do", "milao", "mila do", "chat",
        "connect", "change", "aao", "aa jao", "bolo", "saath", "sath", "with", "want", "chahiye", "chahta", "chahti", "karni", "karna",
        "बात", "बुला", "स्विच", "करा", "मिला", "आओ", "बोलो", "साथ", "चाहिए", "करनी", "करना",
        "बोल", "பேச", "మాట్లాడ", "কথা", "ಮಾತ", "സംസാര", "ਗੱਲ", "વાત", "କଥା"
    )

    /** True when [text] (what the user just said) is a request to move the conversation to Ultron. */
    fun wantsUltron(text: String): Boolean {
        val t = text.trim().lowercase()
        if (t.length < 4 || t.length > 160) return false
        if (!nameRegex.containsMatchIn(t)) return false
        val words = t.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size <= 4) return true
        return intentWords.any { t.contains(it) }
    }
}

/** Applies (or removes) the active identity's app theme whenever the active identity changes. */
object PersonaSync {
    private val identityThemeKeys = setOf("ultron", "vision", "edith", "ares", "friday", "k2", "hal", "venom_ai")

    /** Applies the active identity's synchronized theme, and restores the user's own theme on JARVIS/KYRAA. */
    fun applyThemeFor(ctx: Context) {
        runCatching {
            val prefs = com.jarvis.assistant.JarvisApp.instance.preferences
            val active = PersonaMode.current(ctx)
            val targetTheme = when (active) {
                PersonaMode.Persona.VENOM -> "venom_ai"
                else -> active.key.takeIf { it in identityThemeKeys }
            }
            if (targetTheme != null) {
                if (prefs.appTheme != targetTheme) prefs.appTheme = targetTheme
            } else if (prefs.appTheme in identityThemeKeys) {
                prefs.appTheme = PersonaMode.previousTheme(ctx)
            }
            com.jarvis.assistant.util.ThemeManager.notifyThemeChanged()
        }
    }
}
