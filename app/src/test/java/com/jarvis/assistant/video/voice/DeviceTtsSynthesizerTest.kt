package com.jarvis.assistant.video.voice

import com.jarvis.assistant.study.voice.StudyVoiceCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DeviceTtsSynthesizerTest {

    @Test
    fun languageTagDetection_handlesHindiEnglishAndHinglish() {
        assertEquals("hi-IN", StudyVoiceCodec.languageTag("auto", "नमस्ते जार्विस, वीडियो बनाओ।"))
        assertEquals("en-IN", StudyVoiceCodec.languageTag("auto", "Build your focus every day."))
        assertEquals("en-IN", StudyVoiceCodec.languageTag("auto", "Aaj ka video awesome hona chahiye!"))
    }

    @Test
    fun emptyScript_returnsCleanFailureWithoutCrashing() {
        val synth = DeviceTtsSynthesizer(RuntimeEnvironment.getApplication())
        val res = synth.synthesize("   ")
        assertTrue(res is DeviceTtsSynthesizer.Result.Failure)
    }
}
