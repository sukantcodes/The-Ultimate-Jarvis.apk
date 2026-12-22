package com.jarvis.assistant.identity

import android.content.Context
import com.jarvis.assistant.study.voice.StudyVoiceCodec
import com.jarvis.assistant.tts.engine.CloudVoiceEngine
import com.jarvis.assistant.tts.engine.JarvisVoiceDispatcher
import com.jarvis.assistant.tts.model.VoiceEngineType
import com.jarvis.assistant.voice.VoiceGenderStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AIVoiceIsolationRoboTest {

    private lateinit var ctx: Context

    @Before
    fun setup() {
        ctx = RuntimeEnvironment.getApplication()
        AIIdentityManager.switchIdentity(ctx, AIIdentityId.JARVIS, announce = false)
        AIIdentityId.ALL.forEach { AIIdentityManager.resetVoiceSettings(ctx, it) }
    }

    @Test
    fun ultronVoiceIsNeverOverwrittenByJarvisCharon() {
        AIIdentityManager.switchIdentity(ctx, AIIdentityId.ULTRON, announce = false)
        val speaker = AIVoiceManager.resolveSpeakerProfile(ctx, AIIdentityId.ULTRON, VoiceEngineType.CLOUD_GEMINI)
        assertEquals("Algenib", speaker.cloudVoiceIdentifier)
        assertNotEquals("Charon", speaker.cloudVoiceIdentifier)

        val dispatcherSpeaker = JarvisVoiceDispatcher.getInstance(ctx).getActiveSpeaker()
        // Whether key is configured (GEMINI) or absent (NONE), ULTRON never maps to JARVIS Charon
        if (dispatcherSpeaker.engineType == VoiceEngineType.CLOUD_GEMINI) {
            assertEquals("Algenib", dispatcherSpeaker.cloudVoiceIdentifier)
        }

        // Switching through every other identity and back preserves ULTRON = Algenib and VENOM = Orus
        for (id in AIIdentityId.ALL) {
            AIIdentityManager.switchIdentity(ctx, id, announce = false)
            val resolved = AIVoiceManager.resolveSpeakerProfile(ctx, id, VoiceEngineType.CLOUD_GEMINI)
            assertEquals(AIIdentityRegistry.voiceProfile(id).defaultGeminiVoice, resolved.cloudVoiceIdentifier)
        }
        AIIdentityManager.switchIdentity(ctx, AIIdentityId.ULTRON, announce = false)
        assertEquals("Algenib", AIVoiceManager.resolveGeminiVoiceName(ctx, AIIdentityId.ULTRON))
        AIIdentityManager.switchIdentity(ctx, AIIdentityId.VENOM, announce = false)
        assertEquals("Orus", AIVoiceManager.resolveGeminiVoiceName(ctx, AIIdentityId.VENOM))
        assertEquals("venom_ai", com.jarvis.assistant.persona.PersonaMode.effectiveThemeKey(ctx))
        // Existing monochrome "venom" Settings theme remains preserved when JARVIS is active
        assertEquals("venom", com.jarvis.assistant.persona.PersonaMode.chooseThemeKey(false, "venom", "clean_dark"))
    }

    @Test
    fun perIdentityVoiceSettingsRemainStrictlyIsolated() {
        AIIdentityManager.updateVoiceSettings(
            ctx,
            AIIdentityId.EDITH,
            IdentityVoiceSettings(enabled = true, selectedGeminiVoice = "Despina", speed = 1.22f, volume = 0.75f, language = "Hindi")
        )
        AIIdentityManager.updateVoiceSettings(
            ctx,
            AIIdentityId.ARES,
            IdentityVoiceSettings(enabled = false, selectedGeminiVoice = "Fenrir", speed = 0.85f, volume = 0.90f, language = "English")
        )

        val edith = AIIdentityManager.voiceSettings(ctx, AIIdentityId.EDITH)
        val ares = AIIdentityManager.voiceSettings(ctx, AIIdentityId.ARES)
        val vision = AIIdentityManager.voiceSettings(ctx, AIIdentityId.VISION)

        assertEquals("Despina", edith.selectedGeminiVoice)
        assertEquals(1.22f, edith.speed, 0.001f)
        assertEquals("Hindi", edith.language)
        assertTrue(edith.enabled)

        assertEquals("Fenrir", ares.selectedGeminiVoice)
        assertEquals(0.85f, ares.speed, 0.001f)
        assertFalse(ares.enabled)

        // Unmodified VISION retains its exact defaults
        assertEquals("Sadaltager", vision.selectedGeminiVoice)
        assertEquals(AIIdentityRegistry.voiceProfile(AIIdentityId.VISION).defaultSpeed, vision.speed, 0.001f)
        assertTrue(vision.enabled)

        // Resetting EDITH must NOT touch ARES
        AIIdentityManager.resetVoiceSettings(ctx, AIIdentityId.EDITH)
        assertEquals("Gacrux", AIIdentityManager.voiceSettings(ctx, AIIdentityId.EDITH).selectedGeminiVoice)
        assertEquals("Fenrir", AIIdentityManager.voiceSettings(ctx, AIIdentityId.ARES).selectedGeminiVoice)
    }

    @Test
    fun voiceGenderStoreNoLongerCrossContaminatesUltronIntoFemaleVoice() {
        val store = VoiceGenderStore(ctx)
        AIIdentityManager.switchIdentity(ctx, AIIdentityId.JARVIS, announce = false)
        store.femaleVoice = "Aoede"

        AIIdentityManager.switchIdentity(ctx, AIIdentityId.ULTRON, announce = false)
        assertEquals("Algenib", store.maleVoice)
        assertEquals("Aoede", store.femaleVoice)
    }

    @Test
    fun availabilityReportsActionableErrorsWhenUnconfigured() {
        val availGemini = AIVoiceManager.checkAvailability(ctx, AIIdentityId.VISION)
        assertFalse(availGemini.isAvailable)
        assertTrue(availGemini.statusLabel.contains("Missing", ignoreCase = true) || availGemini.statusLabel.contains("Disabled", ignoreCase = true))

        AIIdentityManager.updateVoiceSettings(
            ctx,
            AIIdentityId.FRIDAY,
            IdentityVoiceSettings(enabled = true, preferredEngine = VoiceEngineType.CLOUD_ELEVENLABS.id, customElevenLabsVoiceId = "")
        )
        val availEleven = AIVoiceManager.checkAvailability(ctx, AIIdentityId.FRIDAY)
        assertFalse(availEleven.isAvailable)
        assertFalse(availEleven.hasUniqueVoiceConfigured)
    }

    @Test
    fun cloudVoiceEngineParsesWavHeadersAndStripsRiffCleanly() {
        val pcm = ByteArray(480) { (it % 127).toByte() }
        val wav = StudyVoiceCodec.pcm16ToWav(pcm, 24000)
        val engine = CloudVoiceEngine(ctx)
        val parsed = engine.parseWavOrPcm(wav, "audio/wav")
        assertEquals(24000, parsed.sampleRate)
        assertEquals(pcm.size, parsed.pcm16Mono.size)
        engine.release()
    }

    @Test
    fun modeTraitPreferencesPersistIndependentlyPerIdentity() {
        val visionOpts = ModeTraitCatalog.optionsFor(AIIdentityId.VISION)
        val aresOpts = ModeTraitCatalog.optionsFor(AIIdentityId.ARES)
        val jarvisOpts = ModeTraitCatalog.optionsFor(AIIdentityId.JARVIS)

        AIIdentityManager.setModeTraitKey(ctx, AIIdentityId.VISION, visionOpts.last().key)
        AIIdentityManager.setModeTraitKey(ctx, AIIdentityId.ARES, aresOpts[1].key)
        AIIdentityManager.setModeTraitKey(ctx, AIIdentityId.JARVIS, jarvisOpts.last().key)

        assertEquals(visionOpts.last().key, AIIdentityManager.modeTraitKey(ctx, AIIdentityId.VISION))
        assertEquals(visionOpts.last().promptDirective, AIIdentityManager.modeTraitDirective(ctx, AIIdentityId.VISION))
        assertEquals(aresOpts[1].key, AIIdentityManager.modeTraitKey(ctx, AIIdentityId.ARES))
        assertEquals(jarvisOpts.last().key, AIIdentityManager.modeTraitKey(ctx, AIIdentityId.JARVIS))
        // Unmodified HAL resolves safely to its default trait
        assertEquals(ModeTraitCatalog.defaultOption(AIIdentityId.HAL)?.key, AIIdentityManager.modeTraitKey(ctx, AIIdentityId.HAL))
    }
}
