package com.jarvis.assistant.persona

import android.content.Context
import com.jarvis.assistant.audio.VoiceIntentGate
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityManager

/**
 * Whoever is called wakes up: "Hey Vision", "Hey Edith", "Hey Ares", "Hey Friday", "Hey K2",
 * "Hey HAL", "Hey Venom", "Hey Kyraa", "Hey Ultron", or "Hey Jarvis" activates that identity cleanly before
 * the voice session begins.
 */
object WakePersona {
    fun applyFor(ctx: Context, heard: String): VoiceIntentGate.WakeTarget? {
        val target = VoiceIntentGate.wakeTarget(heard) ?: return null
        val id = when (target) {
            VoiceIntentGate.WakeTarget.JARVIS -> AIIdentityId.JARVIS
            VoiceIntentGate.WakeTarget.KYRAA -> AIIdentityId.KYRAA
            VoiceIntentGate.WakeTarget.ULTRON -> AIIdentityId.ULTRON
            VoiceIntentGate.WakeTarget.VISION -> AIIdentityId.VISION
            VoiceIntentGate.WakeTarget.EDITH -> AIIdentityId.EDITH
            VoiceIntentGate.WakeTarget.ARES -> AIIdentityId.ARES
            VoiceIntentGate.WakeTarget.FRIDAY -> AIIdentityId.FRIDAY
            VoiceIntentGate.WakeTarget.K2 -> AIIdentityId.K2
            VoiceIntentGate.WakeTarget.HAL -> AIIdentityId.HAL
            VoiceIntentGate.WakeTarget.VENOM -> AIIdentityId.VENOM
        }
        if (AIIdentityManager.currentId(ctx) != id) {
            AIIdentityManager.switchIdentity(ctx, id, announce = true)
            PersonaSync.applyThemeFor(ctx)
        }
        return target
    }
}
