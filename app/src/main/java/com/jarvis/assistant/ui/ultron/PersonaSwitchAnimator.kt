package com.jarvis.assistant.ui.ultron

import android.app.Activity
import com.jarvis.assistant.identity.AIIdentityId
import com.jarvis.assistant.identity.hud.IdentitySwitchOverlay
import com.jarvis.assistant.persona.PersonaMode
import com.jarvis.assistant.ui.kyraa.KyraaSwitchOverlay

/**
 * Unified entry point for every AI identity switch transition across all ten identities:
 * - ULTRON arrival -> hostile takeover (System Breach from JARVIS, Corruption from KYRAA).
 * - KYRAA / JARVIS -> warm preserved bounce-in switch overlay.
 * - VISION / EDITH / ARES / FRIDAY / K2 / HAL / VENOM -> distinct identity-specific HUD handoff overlays.
 */
object PersonaSwitchAnimator {

    @Volatile
    private var lastPersona: PersonaMode.Persona = PersonaMode.Persona.JARVIS
    @Volatile
    private var seenFirst = false

    fun show(activity: Activity, target: PersonaMode.Persona) {
        val from = if (seenFirst) lastPersona else PersonaMode.current(activity)
        seenFirst = true
        val previous = lastPersona
        lastPersona = target
        showTransition(activity, if (from == target) previous else from, target)
    }

    fun showTransition(activity: Activity, from: PersonaMode.Persona, target: PersonaMode.Persona) {
        val fromId = from.toIdentityId()
        val toId = target.toIdentityId()
        when {
            target == PersonaMode.Persona.ULTRON && from != PersonaMode.Persona.ULTRON ->
                UltronTakeoverOverlay.show(activity, from)
            target == PersonaMode.Persona.JARVIS || target == PersonaMode.Persona.KYRAA ->
                KyraaSwitchOverlay.show(activity, target, fromOverride = from)
            target == PersonaMode.Persona.ULTRON ->
                KyraaSwitchOverlay.show(activity, target, fromOverride = from)
            else ->
                IdentitySwitchOverlay.show(activity, fromId, toId)
        }
    }

    fun showByIdentity(activity: Activity, from: AIIdentityId, to: AIIdentityId) {
        lastPersona = PersonaMode.Persona.fromIdentityId(to)
        seenFirst = true
        showTransition(activity, PersonaMode.Persona.fromIdentityId(from), PersonaMode.Persona.fromIdentityId(to))
    }
}
