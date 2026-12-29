package com.jarvis.assistant.identity

import com.jarvis.assistant.audio.JarvisWakeWordGrammar
import com.jarvis.assistant.audio.VoiceIntentGate
import com.jarvis.assistant.identity.hud.AIAnimationController
import com.jarvis.assistant.identity.hud.HudMath
import com.jarvis.assistant.identity.hud.HudRenderState
import com.jarvis.assistant.voice.VoiceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AIIdentitySystemTest {

    // -------------------------------------------------------------------------
    // Registry & Voice Profile Uniqueness
    // -------------------------------------------------------------------------

    @Test
    fun allTenIdentitiesAreRegisteredWithUniqueIdsKeysAndVoices() {
        val all = AIIdentityRegistry.allProfiles
        assertEquals(10, all.size)
        assertEquals(AIIdentityId.entries.toSet(), all.map { it.id }.toSet())
        assertEquals(10, all.map { it.id.key }.toSet().size)
        assertEquals(10, all.map { it.hudKey }.toSet().size)
        assertEquals(10, all.map { it.voiceProfile.profileId }.toSet().size)

        // Every default Gemini voice must be 100% unique across all 10 identities
        val defaultVoices = all.map { it.voiceProfile.defaultGeminiVoice }
        assertEquals("Default Gemini voices must not collide: $defaultVoices", 10, defaultVoices.toSet().size)

        // Every default & allowed voice must exist in VoiceCatalog
        val validCatalog = (VoiceCatalog.male + VoiceCatalog.female).map { it.name }.toSet()
        for (p in all) {
            assertTrue("${p.displayName} default voice ${p.voiceProfile.defaultGeminiVoice} missing from VoiceCatalog",
                p.voiceProfile.defaultGeminiVoice in validCatalog)
            assertTrue("${p.displayName} allowedVoices empty", p.voiceProfile.allowedGeminiVoices.isNotEmpty())
            for (v in p.voiceProfile.allowedGeminiVoices) {
                assertTrue("${p.displayName} allowed voice $v missing from VoiceCatalog", v in validCatalog)
            }
        }
        // Specific ULTRON & VENOM distinct voice checks
        assertEquals("Algenib", AIIdentityRegistry.voiceProfile(AIIdentityId.ULTRON).defaultGeminiVoice)
        assertEquals("Orus", AIIdentityRegistry.voiceProfile(AIIdentityId.VENOM).defaultGeminiVoice)
        assertEquals("venom_ai", AIIdentityRegistry.get(AIIdentityId.VENOM).themeKey)
    }

    @Test
    fun everyIdentityHasDistinctPaletteAndDistinctHudKey() {
        val palettes = AIIdentityRegistry.allProfiles.map {
            Triple(it.palette.background, it.palette.primary, it.palette.secondary)
        }
        assertEquals(10, palettes.toSet().size)

        val hudKeys = AIIdentityRegistry.allProfiles.map { it.hudKey }
        assertEquals("Every identity must have its own dedicated HUD renderer key", 10, hudKeys.toSet().size)
    }

    // -------------------------------------------------------------------------
    // State Machine & Lifecycle Safety
    // -------------------------------------------------------------------------

    @Test
    fun stateMachineEnforcesLegalTransitionsAndRejectsStaleGenerations() {
        val sm = AIIdentityStateMachine(AIIdentityId.JARVIS)
        assertEquals(AIIdentityId.JARVIS, sm.current.activeIdentity)

        val s1 = sm.switchTo(AIIdentityId.VISION, playActivation = true)
        assertEquals(AIIdentityId.VISION, s1.activeIdentity)
        assertEquals(AIIdentityState.ACTIVATING, s1.state)
        assertEquals(AIIdentityId.JARVIS, s1.previousIdentity)

        // Transition to LISTENING works with matching generation
        assertTrue(sm.transitionTo(AIIdentityState.LISTENING, AIIdentityId.VISION, s1.switchGeneration))
        assertEquals(AIIdentityState.LISTENING, sm.current.state)

        // Rapid switch invalidates previous generation
        val s2 = sm.switchTo(AIIdentityId.ARES, playActivation = true)
        assertTrue(s2.switchGeneration > s1.switchGeneration)
        assertFalse(sm.transitionTo(AIIdentityState.SPEAKING, AIIdentityId.VISION, s1.switchGeneration))
        assertFalse(sm.transitionTo(AIIdentityState.SPEAKING, AIIdentityId.ARES, s1.switchGeneration))
        assertEquals(AIIdentityId.ARES, sm.current.activeIdentity)
        assertEquals(AIIdentityState.ACTIVATING, sm.current.state)

        // DORMANT -> SPEAKING directly is illegal
        sm.markDormant()
        assertEquals(AIIdentityState.DORMANT, sm.current.state)
        assertFalse(sm.transitionTo(AIIdentityState.SPEAKING))
        assertTrue(sm.transitionTo(AIIdentityState.ACTIVATING))
        assertTrue(sm.transitionTo(AIIdentityState.IDLE))
    }

    @Test
    fun stateMachineDelegationRestoresPreviousIdentity() {
        val sm = AIIdentityStateMachine(AIIdentityId.EDITH)
        val delegated = sm.switchTo(AIIdentityId.FRIDAY, playActivation = true, delegatedFrom = AIIdentityId.EDITH)
        assertTrue(delegated.isDelegatedTurn)
        assertEquals(AIIdentityId.EDITH, delegated.returnIdentityAfterDelegation)
        assertEquals(AIIdentityId.FRIDAY, sm.current.activeIdentity)

        val restored = sm.completeDelegation(playActivation = false)
        assertNotNull(restored)
        assertEquals(AIIdentityId.EDITH, restored!!.activeIdentity)
        assertFalse(restored.isDelegatedTurn)
        assertNull(sm.completeDelegation())
    }

    // -------------------------------------------------------------------------
    // Audio Session Isolation
    // -------------------------------------------------------------------------

    @Test
    fun audioSessionManagerIsolatesIdentitiesAndRejectsStaleTokens() {
        val mgr = AIAudioSessionManager()
        val revoked = mutableListOf<AIAudioSessionManager.AudioSessionToken>()
        mgr.onSessionRevoked = { revoked.add(it) }

        val edithToken = mgr.beginSession(AIIdentityId.EDITH, "Gacrux", "cloud_gemini")
        assertTrue(mgr.isCurrent(edithToken))
        assertFalse(mgr.isCurrent(edithToken.generation, AIIdentityId.ARES))

        val aresToken = mgr.beginSession(AIIdentityId.ARES, "Alnilam", "cloud_gemini")
        assertEquals(1, revoked.size)
        assertEquals(edithToken.sessionId, revoked[0].sessionId)
        assertFalse(mgr.isCurrent(edithToken))
        assertTrue(mgr.isCurrent(aresToken))

        // Stale EDITH completion must NOT end ARES's live session
        assertFalse(mgr.endSession(edithToken))
        assertTrue(mgr.isCurrent(aresToken))

        // Valid ARES completion clears session cleanly
        assertTrue(mgr.endSession(aresToken))
        assertFalse(mgr.isCurrent(aresToken))

        // Rapid revoke prevents reuse
        val ultronToken = mgr.beginSession(AIIdentityId.ULTRON, "Algenib", "cloud_gemini")
        mgr.revokeActive("switch_to_jarvis")
        assertFalse(mgr.isCurrent(ultronToken))
        assertTrue(mgr.currentGeneration() > ultronToken.generation)
    }

    // -------------------------------------------------------------------------
    // Voice Summoning & Command Routing
    // -------------------------------------------------------------------------

    @Test
    fun commandRouterHandlesSwitchCommandsAcrossAllIdentitiesAndLanguages() {
        val cases = listOf(
            "Jarvis, call Vision." to AIIdentityId.VISION,
            "Jarvis, bring Edith online." to AIIdentityId.EDITH,
            "Activate Ares." to AIIdentityId.ARES,
            "Call Friday." to AIIdentityId.FRIDAY,
            "I want to speak with K2." to AIIdentityId.K2,
            "Switch to HAL." to AIIdentityId.HAL,
            "Vision se baat karao" to AIIdentityId.VISION,
            "Jarvis, call Edith." to AIIdentityId.EDITH,
            "Call K2." to AIIdentityId.K2,
            "Ultron ko bulao" to AIIdentityId.ULTRON,
            "Kyraa se baat karna hai" to AIIdentityId.KYRAA,
            "Switch back to Jarvis" to AIIdentityId.JARVIS,
            "Jarvis, call Venom." to AIIdentityId.VENOM,
            "Activate Venom." to AIIdentityId.VENOM,
            "Switch back to Venom." to AIIdentityId.VENOM,
            "Switch to Venom" to AIIdentityId.VENOM,
            "विज़न को बुलाओ" to AIIdentityId.VISION,
            "Bring K2 online" to AIIdentityId.K2
        )
        for ((phrase, expected) in cases) {
            val startId = if (expected == AIIdentityId.JARVIS) AIIdentityId.ARES else AIIdentityId.JARVIS
            val res = AIIdentityCommandRouter.route(phrase, startId)
            assertTrue("Expected SwitchIdentity($expected) for '$phrase' but got $res",
                res is AIIdentityCommandRouter.RouteDecision.SwitchIdentity && res.target == expected)
        }
    }

    @Test
    fun commandRouterHandlesSingleTurnDelegationPreservingQuery() {
        val r1 = AIIdentityCommandRouter.route("Ask Vision to explain this.", AIIdentityId.JARVIS)
        assertTrue(r1 is AIIdentityCommandRouter.RouteDecision.DelegateRequest)
        r1 as AIIdentityCommandRouter.RouteDecision.DelegateRequest
        assertEquals(AIIdentityId.VISION, r1.target)
        assertEquals("explain this", r1.query.lowercase())
        assertTrue(r1.restorePrevious)

        val r2 = AIIdentityCommandRouter.route("Let Friday handle this.", AIIdentityId.JARVIS)
        assertTrue(r2 is AIIdentityCommandRouter.RouteDecision.DelegateRequest)
        assertEquals(AIIdentityId.FRIDAY, (r2 as AIIdentityCommandRouter.RouteDecision.DelegateRequest).target)

        val r3 = AIIdentityCommandRouter.route("Have Edith analyze this.", AIIdentityId.VISION)
        assertTrue(r3 is AIIdentityCommandRouter.RouteDecision.DelegateRequest)
        assertEquals(AIIdentityId.EDITH, (r3 as AIIdentityCommandRouter.RouteDecision.DelegateRequest).target)

        val r4 = AIIdentityCommandRouter.route("Ask Ares to debug this code.", AIIdentityId.FRIDAY)
        assertTrue(r4 is AIIdentityCommandRouter.RouteDecision.DelegateRequest)
        r4 as AIIdentityCommandRouter.RouteDecision.DelegateRequest
        assertEquals(AIIdentityId.ARES, r4.target)
        assertTrue(r4.query.contains("debug this code", ignoreCase = true))

        val r5 = AIIdentityCommandRouter.route("Vision se pucho kal ka weather kya hai", AIIdentityId.JARVIS)
        assertTrue(r5 is AIIdentityCommandRouter.RouteDecision.DelegateRequest)
        assertEquals(AIIdentityId.VISION, (r5 as AIIdentityCommandRouter.RouteDecision.DelegateRequest).target)

        val r6 = AIIdentityCommandRouter.route("Let Venom handle this.", AIIdentityId.JARVIS)
        assertTrue(r6 is AIIdentityCommandRouter.RouteDecision.DelegateRequest)
        assertEquals(AIIdentityId.VENOM, (r6 as AIIdentityCommandRouter.RouteDecision.DelegateRequest).target)

        val r7 = AIIdentityCommandRouter.route("Ask Venom to analyze this.", AIIdentityId.VISION)
        assertTrue(r7 is AIIdentityCommandRouter.RouteDecision.DelegateRequest)
        assertEquals(AIIdentityId.VENOM, (r7 as AIIdentityCommandRouter.RouteDecision.DelegateRequest).target)
    }

    @Test
    fun commandRouterPreventsFalsePositiveSwitchesOnOrdinaryWords() {
        val ordinary = listOf(
            "I had a great vision about my future",
            "My meeting is on Friday morning",
            "Please edit this file right now",
            "Wait half an hour before deploying",
            "These areas need better coverage",
            "My vision is blurry today",
            "Happy Friday everyone",
            "Set the alarm for next Friday",
            "Check the hall lights",
            "How does snake venom work?",
            "Spider venom is used in medicine",
            "vision",
            "friday",
            "hal",
            "edith"
        )
        for (phrase in ordinary) {
            val res = AIIdentityCommandRouter.route(phrase, AIIdentityId.JARVIS)
            assertEquals("False positive switch/delegate for '$phrase': $res",
                AIIdentityCommandRouter.RouteDecision.None, res)
        }
    }

    @Test
    fun commandRouterIgnoresSwitchToAlreadyActiveIdentity() {
        assertEquals(
            AIIdentityCommandRouter.RouteDecision.None,
            AIIdentityCommandRouter.route("Switch to Vision", AIIdentityId.VISION)
        )
    }

    @Test
    fun wakeGrammarAndIntentGateWakeJarvisOnlyWhileExplicitCallsStillRoute() {
        listOf("hey vision", "hello edith", "suno ares", "hey friday", "hey k2", "hey hal", "hello kay two", "hey venom", "hey kyraa", "hey ultron").forEach {
            assertFalse("Alternate mode must not be valid Vosk wake phrase: $it", JarvisWakeWordGrammar.isValidFinalPhrase(it))
            assertFalse("Alternate mode must not pass standby wake prefix: $it", VoiceIntentGate.hasStandbyWakePrefix(it))
            assertEquals("Alternate mode must not return WakeTarget: $it", null, VoiceIntentGate.wakeTarget(it))
            assertEquals("Alternate greeting must not auto-switch: $it", null, AIIdentityCommandRouter.detectWakeIdentity(it))
            assertEquals("Alternate greeting must not switch without call command: $it",
                AIIdentityCommandRouter.RouteDecision.None, AIIdentityCommandRouter.route(it, AIIdentityId.JARVIS))
        }
        // Bare alternate names must never switch either
        listOf("venom", "k2", "ultron", "kyraa").forEach {
            assertEquals("Bare alternate name must not switch: $it",
                AIIdentityCommandRouter.RouteDecision.None, AIIdentityCommandRouter.route(it, AIIdentityId.JARVIS))
        }
        // JARVIS wake word remains active
        assertTrue(JarvisWakeWordGrammar.isValidFinalPhrase("hey jarvis"))
        assertTrue(VoiceIntentGate.hasStandbyWakePrefix("hey jarvis"))
        assertEquals(VoiceIntentGate.WakeTarget.JARVIS, VoiceIntentGate.wakeTarget("Hey Jarvis explain gravity"))
        assertEquals("explain gravity", VoiceIntentGate.stripWakePrefix("Hey Jarvis explain gravity"))
        assertEquals(AIIdentityId.JARVIS, AIIdentityCommandRouter.detectWakeIdentity("Hey Jarvis"))
        // Explicit call commands through JARVIS continue to work
        assertEquals(
            AIIdentityCommandRouter.RouteDecision.SwitchIdentity(AIIdentityId.VENOM, "Jarvis, call Venom", "explicit_switch"),
            AIIdentityCommandRouter.route("Jarvis, call Venom", AIIdentityId.JARVIS)
        )
        assertEquals(
            AIIdentityCommandRouter.RouteDecision.SwitchIdentity(AIIdentityId.K2, "switch to K2", "explicit_switch"),
            AIIdentityCommandRouter.route("switch to K2", AIIdentityId.JARVIS)
        )
        assertEquals(
            AIIdentityCommandRouter.RouteDecision.SwitchIdentity(AIIdentityId.KYRAA, "Kyraa ko bulao", "explicit_switch"),
            AIIdentityCommandRouter.route("Kyraa ko bulao", AIIdentityId.JARVIS)
        )
    }

    @Test
    fun allAlternateIdentityPromptsStrictlyFollowConfiguredAppLanguage() {
        for (id in AIIdentityId.ALL.filter { it != AIIdentityId.JARVIS }) {
            val block = AIPersonalityManager.personalityBlock(id, "Sukant", language = "English")
            assertTrue("${id.name} personalityBlock must enforce English ONLY", block.contains("English ONLY"))
            assertFalse("${id.name} personalityBlock must not force Hinglish", block.contains("use warm Hinglish", ignoreCase = true))

            val compact = AIPersonalityManager.compactInstructions(id, language = "English")
            assertTrue("${id.name} compactInstructions must enforce English ONLY", compact.contains("English ONLY"))

            val reminder = AIPersonalityManager.closingReminder(id, language = "English")
            assertTrue("${id.name} closingReminder must enforce English ONLY", reminder.contains("English ONLY"))

            val event = AIPersonalityManager.activationEvent(id, AIIdentityId.JARVIS, userLanguageHint = "English")
            assertTrue("${id.name} activationEvent must enforce English ONLY", event.contains("English ONLY"))
            assertFalse("${id.name} activationEvent must not fall back to Hinglish", event.contains("or Hinglish", ignoreCase = true))
        }
    }

    // -------------------------------------------------------------------------
    // Personality & Context
    // -------------------------------------------------------------------------

    @Test
    fun everyIdentityHasUniquePersonalityInstructionsAndDynamicEvents() {
        val blocks = AIIdentityId.NEW_IDENTITIES.map { AIPersonalityManager.personalityBlock(it, "Sukant") }
        assertEquals(7, blocks.toSet().size)
        for (b in blocks) assertTrue(b.length > 200)

        val compacts = AIIdentityId.NEW_IDENTITIES.map { AIPersonalityManager.compactInstructions(it) }
        assertEquals(7, compacts.toSet().size)

        // Dynamic activation event explicitly forbids memorized greetings
        val evt = AIPersonalityManager.activationEvent(AIIdentityId.VISION, AIIdentityId.JARVIS, userLanguageHint = "Hinglish")
        assertTrue(evt.contains("VISION"))
        assertTrue(evt.contains("never reuse a memorized greeting", ignoreCase = true))

        // Delegation preserves exact user request
        val deleg = AIPersonalityManager.activationEvent(
            AIIdentityId.ARES, AIIdentityId.VISION, delegatedQuery = "inspect the memory leak in AudioPlayer"
        )
        assertTrue(deleg.contains("inspect the memory leak in AudioPlayer"))
        assertTrue(deleg.contains("ARES"))

        // Handoff context preserves speaker identity tags neutrally
        val handoff = AIPersonalityManager.buildHandoffContext(
            listOf(AIPersonalityManager.ContextTurnSummary(AIIdentityId.EDITH, "Audit permissions", "Camera permission is missing."))
        )
        assertTrue(handoff.contains("EDITH"))
        assertTrue(handoff.contains("Camera permission is missing."))
    }

    @Test
    fun modeTraitCatalogCoversAllEightCustomModeScreensAndInjectsIntoPrompts() {
        val customModeIds = listOf(
            AIIdentityId.JARVIS,
            AIIdentityId.VISION,
            AIIdentityId.EDITH,
            AIIdentityId.ARES,
            AIIdentityId.FRIDAY,
            AIIdentityId.K2,
            AIIdentityId.HAL,
            AIIdentityId.VENOM
        )
        for (id in customModeIds) {
            val opts = ModeTraitCatalog.optionsFor(id)
            assertTrue("${id.displayName} must define at least 3 trait options", opts.size >= 3)
            assertEquals("${id.displayName} trait keys must be unique", opts.size, opts.map { it.key }.toSet().size)
            assertEquals("${id.displayName} trait directives must be unique", opts.size, opts.map { it.promptDirective }.toSet().size)
            assertEquals(opts.first(), ModeTraitCatalog.defaultOption(id))
            assertEquals(opts.first(), ModeTraitCatalog.resolve(id, "non_existent_key"))
            assertEquals(opts.last(), ModeTraitCatalog.resolve(id, opts.last().key.uppercase()))
        }
        // ULTRON and KYRAA preserve their existing dedicated mood stores
        assertTrue(ModeTraitCatalog.optionsFor(AIIdentityId.ULTRON).isEmpty())
        assertTrue(ModeTraitCatalog.optionsFor(AIIdentityId.KYRAA).isEmpty())
        assertNull(ModeTraitCatalog.resolve(AIIdentityId.ULTRON, "anything"))

        val visionTrait = ModeTraitCatalog.optionsFor(AIIdentityId.VISION).last()
        val block = AIPersonalityManager.personalityBlock(
            AIIdentityId.VISION,
            userName = "Sukant",
            modeTraitDirective = visionTrait.promptDirective
        )
        assertTrue(block.contains(visionTrait.promptDirective))

        val compact = AIPersonalityManager.compactInstructions(
            AIIdentityId.ARES,
            modeTraitDirective = ModeTraitCatalog.optionsFor(AIIdentityId.ARES).last().promptDirective
        )
        assertTrue(compact.contains("Mode specialization:"))

        val jarvisChat = AIPersonalityManager.chatBoxDirective(
            AIIdentityId.JARVIS,
            modeTraitDirective = ModeTraitCatalog.optionsFor(AIIdentityId.JARVIS).last().promptDirective
        )
        assertTrue(jarvisChat.contains("Mode specialization:"))
    }

    // -------------------------------------------------------------------------
    // Voice Settings, Language Honesty & Real Audio-Reactive Math
    // -------------------------------------------------------------------------

    @Test
    fun voiceSettingsClampBoundsAndLanguageSupportIsHonest() {
        val clamped = IdentityVoiceSettings(speed = 9.0f, volume = -2.0f, language = " ").clamped()
        assertEquals(1.5f, clamped.speed, 0.0001f)
        assertEquals(0.0f, clamped.volume, 0.0001f)
        assertEquals("Auto", clamped.language)

        val nanSafe = IdentityVoiceSettings(speed = Float.NaN, volume = Float.POSITIVE_INFINITY).clamped()
        assertEquals(1.0f, nanSafe.speed, 0.0001f)
        assertEquals(1.0f, nanSafe.volume, 0.0001f)

        val hinglish = AIVoiceProfile.DEFAULT_LANGUAGES.first { it.code == "Hinglish" }
        assertTrue(hinglish.geminiSupported)
        assertFalse(hinglish.elevenLabsSupported) // honest capability declaration
    }

    @Test
    fun animationControllerDecaysToZeroWithoutRealAudio() {
        val ctrl = AIAnimationController()
        val state = HudRenderState()
        val profile = AIIdentityRegistry.get(AIIdentityId.EDITH)
        ctrl.reset(AIIdentityState.SPEAKING)

        // Feed real audio energy
        repeat(10) {
            ctrl.step(16L, AIIdentityState.SPEAKING, profile, 0.8f, 0.7f, 0.6f, 0.5f, hasRealAudio = true, out = state)
        }
        assertTrue("Amplitude must rise with real audio", state.amplitude > 0.5f)
        assertTrue(state.audioActive)

        // Remove real audio -> MUST decay cleanly to exact zero (no fake waveform)
        repeat(60) {
            ctrl.step(16L, AIIdentityState.IDLE, profile, 0f, 0f, 0f, 0f, hasRealAudio = false, out = state)
        }
        assertEquals(0f, state.amplitude, 0.0001f)
        assertFalse(state.audioActive)
    }

    @Test
    fun hudMathServoDetentAndGlitchPulseBehaveAsDesigned() {
        // K2 servo step holds steady during the dead-stop phase
        val a = HudMath.servoStep(0.05f, 10)
        val b = HudMath.servoStep(0.08f, 10)
        assertEquals(a, b, 0.0001f)

        // ARES glitch pulse is bounded [0,1] and sparse (never permanently active)
        var nonZero = 0
        for (i in 0 until 100) {
            val g = HudMath.glitchPulse(i * 0.25f, 3.7f)
            assertTrue(g in 0f..1f)
            if (g > 0f) nonZero++
        }
        assertTrue("Glitch pulse should be sparse, got $nonZero/100", nonZero in 1..40)

        assertEquals(60, HudQuality.HIGH.targetFps)
        assertEquals(60, HudQuality.BALANCED.targetFps)
        assertEquals(30, HudQuality.PERFORMANCE.targetFps)
        assertNotEquals(HudQuality.HIGH.particleScale, HudQuality.PERFORMANCE.particleScale, 0.01f)

        // Verify staggered progressive layer assembly & reverse dissolution helpers
        assertEquals(0f, HudMath.layerPhase(0.1f, 0.3f, 0.8f), 0.0001f)
        assertEquals(1f, HudMath.layerPhase(0.9f, 0.3f, 0.8f), 0.0001f)
        assertTrue(HudMath.layerPhase(0.55f, 0.3f, 0.8f) in 0.4f..0.98f)
        assertEquals(1f, HudMath.deactLayer(0.0f, 0.2f, 0.7f), 0.0001f)
        assertEquals(0f, HudMath.deactLayer(0.9f, 0.2f, 0.7f), 0.0001f)

        // Verify controller tracks deactivation & interruption recoil envelopes
        val ctrl = AIAnimationController()
        val state = HudRenderState()
        val profile = AIIdentityRegistry.get(AIIdentityId.VENOM)
        ctrl.reset(AIIdentityState.IDLE)
        ctrl.step(16L, AIIdentityState.INTERRUPTED, profile, 0f, 0f, 0f, 0f, false, state)
        assertTrue("Interrupted recoil should activate", state.interrupted > 0.5f)
        repeat(30) {
            ctrl.step(40L, AIIdentityState.DEACTIVATING, profile, 0f, 0f, 0f, 0f, false, state)
        }
        assertTrue("Deactivation envelope should complete near 1f", state.deactivation > 0.9f)
    }
}
