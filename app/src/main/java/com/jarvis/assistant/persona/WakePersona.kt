package com.jarvis.assistant.persona

import android.content.Context
import com.jarvis.assistant.audio.VoiceIntentGate
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.AIIdentityManager

/**
 * Standby wake words wake JARVIS only. Alternate AI modes (Kyraa, Ultron, Vision, Edith, Ares,
 * Friday, K2, HAL, Venom) are activated only when the user explicitly asks JARVIS to call/switch
 * to them or chooses them in the UI.
 */
object WakePersona {
    fun applyFor(ctx: Context, heard: String): VoiceIntentGate.WakeTarget? {
        val target = VoiceIntentGate.wakeTarget(heard) ?: return null
        if (target != VoiceIntentGate.WakeTarget.JARVIS) return null
        if (AIIdentityManager.currentId(ctx) != AIIdentityId.JARVIS) {
            AIIdentityManager.switchIdentity(ctx, AIIdentityId.JARVIS, announce = true)
            PersonaSync.applyThemeFor(ctx)
        }
        return VoiceIntentGate.WakeTarget.JARVIS
    }
}
