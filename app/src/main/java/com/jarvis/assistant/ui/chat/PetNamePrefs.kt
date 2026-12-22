package com.jarvis.assistant.ui.chat

import android.content.Context
import com.jarvis.assistant.persona.PersonaMode

/**
 * The name the person gives their companion. Muse asks for it once and then shows it under the pet;
 * Jarvis does the same. It is also told to the model, so the assistant answers to the chosen name.
 */
object PetNamePrefs {
    private const val PREFS = "jolly_pet"
    private const val KEY_NAME = "pet_name"
    private const val KEY_ASKED = "pet_name_asked"
    const val MAX_LENGTH = 20

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The chosen name, or null while the person has not chosen one. */
    fun saved(context: Context): String? =
        prefs(context).getString(KEY_NAME, null)?.trim()?.takeIf { it.isNotEmpty() }

    /** What the name tag shows: the chosen name, else the persona's own name. */
    fun displayName(context: Context): String =
        saved(context) ?: PersonaMode.current(context).display

    /** Cleans what was typed: one line, no brackets or quotes (it is also placed in the model's prompt). */
    fun clean(input: String): String =
        input.replace(Regex("[\\r\\n\\t\\[\\]\"{}<>]"), " ").replace(Regex("\\s+"), " ").trim().take(MAX_LENGTH).trim()

    fun save(context: Context, name: String) {
        val cleaned = clean(name)
        if (cleaned.isEmpty()) return
        prefs(context).edit().putString(KEY_NAME, cleaned).putBoolean(KEY_ASKED, true).apply()
    }

    fun wasAsked(context: Context): Boolean = prefs(context).getBoolean(KEY_ASKED, false)

    fun markAsked(context: Context) {
        prefs(context).edit().putBoolean(KEY_ASKED, true).apply()
    }

    /** One line for the system prompt, empty until a name was chosen. */
    fun promptLine(context: Context): String =
        saved(context)?.let { "\n\n[IDENTITY] The user named you \"$it\". That is your name: answer to it, and use it if you introduce yourself." }
            ?: ""
}
