package com.jarvis.assistant.voice

import android.content.Context
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityManager
import com.jarvis.assistant.identity.AIIdentityRegistry
import com.jarvis.assistant.identity.AIVoiceManager

/**
 * Remembers which voice gender the user picked for JARVIS (male, female, or prefer not to say).
 *
 * Isolation fix: previously mutated/cross-wired `femaleVoice` to return `ultronVoice` when Ultron
 * was active. Every non-JARVIS identity now resolves strictly from its own isolated
 * [AIIdentityRegistry] voice profile and persisted per-identity voice settings.
 */
class VoiceGenderStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("jarvis_voice_gender", Context.MODE_PRIVATE)
    private val appContext = context.applicationContext

    private val activeIdentity: AIIdentityId
        get() = AIIdentityManager.currentId(appContext)

    var gender: VoiceGender
        get() {
            val id = activeIdentity
            if (id != AIIdentityId.JARVIS) {
                val g = AIIdentityRegistry.voiceProfile(id).gender
                return if (g.equals("Female", ignoreCase = true)) VoiceGender.FEMALE else VoiceGender.MALE
            }
            return VoiceGender.fromKey(prefs.getString("gender", null))
        }
        set(value) {
            prefs.edit().putString("gender", value.key).apply()
        }

    var maleVoice: String
        get() {
            val id = activeIdentity
            if (id != AIIdentityId.JARVIS && AIIdentityRegistry.voiceProfile(id).gender.equals("Male", ignoreCase = true)) {
                return AIVoiceManager.resolveGeminiVoiceName(appContext, id)
            }
            return validOrDefault(prefs.getString("male_voice", null), VoiceCatalog.male, VoiceCatalog.DEFAULT_MALE)
        }
        set(value) {
            prefs.edit().putString("male_voice", value).apply()
        }

    var femaleVoice: String
        get() {
            val id = activeIdentity
            if (id != AIIdentityId.JARVIS && AIIdentityRegistry.voiceProfile(id).gender.equals("Female", ignoreCase = true)) {
                return AIVoiceManager.resolveGeminiVoiceName(appContext, id)
            }
            return validOrDefault(prefs.getString("female_voice", null), VoiceCatalog.female, VoiceCatalog.DEFAULT_FEMALE)
        }
        set(value) {
            prefs.edit().putString("female_voice", value).apply()
        }

    private fun validOrDefault(saved: String?, list: List<VoiceInfo>, fallback: String): String =
        if (saved != null && list.any { it.name == saved }) saved else fallback

    /** Resolves the Gemini voice strictly for the active identity (or [currentVoice] when JARVIS is UNSPECIFIED). */
    fun voiceFor(currentVoice: String): String {
        val id = activeIdentity
        if (id != AIIdentityId.JARVIS) {
            return AIVoiceManager.resolveGeminiVoiceName(appContext, id)
        }
        return when (VoiceGender.fromKey(prefs.getString("gender", null))) {
            VoiceGender.MALE -> validOrDefault(prefs.getString("male_voice", null), VoiceCatalog.male, VoiceCatalog.DEFAULT_MALE)
            VoiceGender.FEMALE -> validOrDefault(prefs.getString("female_voice", null), VoiceCatalog.female, VoiceCatalog.DEFAULT_FEMALE)
            VoiceGender.UNSPECIFIED -> currentVoice
        }
    }

    /** Pitch hint retained only for compatibility; device TTS is disabled across the app. */
    fun pitch(): Float = 1.0f

    /** Added to the system prompt so the active identity uses matching grammatical gender in Hindi/Hinglish. */
    fun promptSection(): String = when (gender) {
        VoiceGender.MALE ->
            "\n\n=== VOICE AND SELF-REFERENCE ===\n" +
                "Speak with a male voice. When talking about yourself in Hindi or Hinglish, always use masculine forms " +
                "('main kar sakta hoon', 'main kar deta hoon', 'main aa gaya'), never feminine ones ('sakti', 'karti', 'gayi').\n"
        VoiceGender.FEMALE ->
            "\n\n=== VOICE AND SELF-REFERENCE ===\n" +
                "Speak with a female voice. When talking about yourself in Hindi or Hinglish, always use feminine forms " +
                "('main kar sakti hoon', 'main kar deti hoon', 'main aa gayi'), never masculine ones ('sakta', 'karta', 'gaya').\n"
        VoiceGender.UNSPECIFIED -> ""
    }

    fun summary(): String {
        val id = activeIdentity
        if (id != AIIdentityId.JARVIS) {
            return "${id.displayName}: ${AIVoiceManager.resolveGeminiVoiceName(appContext, id)}"
        }
        return when (gender) {
            VoiceGender.MALE -> "Male voice: $maleVoice"
            VoiceGender.FEMALE -> "Female voice: $femaleVoice"
            VoiceGender.UNSPECIFIED -> "Prefer not to say (your current voice)"
        }
    }
}
