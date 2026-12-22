package com.jarvis.assistant.video.voice

import com.jarvis.assistant.study.voice.StudyVoiceCodec
import com.jarvis.assistant.video.engine.AudioTrackProcessor
import com.jarvis.assistant.video.engine.VideoSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.file.Files

class WordForcedAlignerTest {

    @Test
    fun acousticAlignment_skipsLongSilentPauseAndPreservesExactSpelling() {
        val sr = VideoSpec.AUDIO_SAMPLE_RATE
        val burst1 = AudioTrackProcessor.generateTonePcm16Mono(700L, sr, 240.0, 0.35)
        val pause = ByteArray(((sr * 600L) / 1000L).toInt() * 2) // 600ms silence
        val burst2 = AudioTrackProcessor.generateTonePcm16Mono(700L, sr, 300.0, 0.35)
        val full = ByteArrayOutputStream().apply {
            write(burst1)
            write(pause)
            write(burst2)
        }.toByteArray()

        val script = "Hello Jarvis! Abhi shuru karo."
        val aligned = WordForcedAligner.align(script, full, sr, 2_000L)

        assertEquals(listOf("Hello", "Jarvis!", "Abhi", "shuru", "karo."), aligned.map { it.text })
        for (i in 1 until aligned.size) {
            assertTrue(aligned[i].startMs >= aligned[i - 1].endMs)
            assertTrue(aligned[i].endMs > aligned[i].startMs)
        }
        assertTrue(aligned.first().startMs < 150L)
        assertTrue(aligned.last().endMs <= 2_000L)
        // Burst 2 starts around 1300ms; final words must align into burst 2 rather than sitting inside the silence
        assertTrue("Expected final word to land in second speech burst, got ${aligned.last()}", aligned.last().startMs >= 1_200L)
    }

    @Test
    fun recognizedAnchors_guideDynamicProgrammingAlignment() {
        val sr = VideoSpec.AUDIO_SAMPLE_RATE
        val pcm = AudioTrackProcessor.generateTonePcm16Mono(2_400L, sr)
        val recognized = listOf(
            RecognizedTimedWord("build", 200L, 620L),
            RecognizedTimedWord("your", 640L, 900L),
            RecognizedTimedWord("future", 1_550L, 2_100L)
        )
        val aligned = WordForcedAligner.align(
            script = "Build your bright future!",
            pcm16Mono = pcm,
            sampleRate = sr,
            durationMs = 2_400L,
            recognizedWords = recognized
        )

        assertEquals(listOf("Build", "your", "bright", "future!"), aligned.map { it.text })
        assertTrue(aligned[0].startMs in 180L..250L)
        assertTrue(aligned[2].startMs >= aligned[1].endMs && aligned[2].endMs <= aligned[3].startMs)
        assertTrue(aligned[3].startMs >= 1_450L)
    }

    @Test
    fun voskJsonParser_extractsMultiWordTimestamps() {
        val json = """
            {"result":[
              {"conf":0.99,"end":0.54,"start":0.12,"word":"jarvis"},
              {"conf":0.95,"end":1.02,"start":0.60,"word":"ready"}
            ],"text":"jarvis ready"}
        """.trimIndent()
        val words = mutableListOf<RecognizedTimedWord>()
        val texts = mutableListOf<String>()
        SpeechToTextExtractor.parseVoskResultJson(json, words, texts)

        assertEquals(listOf("jarvis ready"), texts)
        assertEquals(2, words.size)
        assertEquals(120L, words[0].startMs)
        assertEquals(540L, words[0].endMs)
        assertEquals("ready", words[1].word)
    }

    @Test
    fun voiceAudioValidator_rejectsSilentAndEmptyFiles_acceptsRealWav() {
        val dir = Files.createTempDirectory("voice_val").toFile()
        try {
            val emptyFile = dir.resolve("empty.wav").apply { writeBytes(ByteArray(0)) }
            assertTrue(VoiceAudioValidator.validateAudioFile(emptyFile.absolutePath) is VoiceAudioValidator.ValidationResult.Invalid)

            val silentPcm = ByteArray(44_100 * 2) // 1s of digital zero
            val silentWav = dir.resolve("silent.wav").apply {
                writeBytes(StudyVoiceCodec.pcm16ToWav(silentPcm, 44_100, 1))
            }
            assertTrue(VoiceAudioValidator.validateAudioFile(silentWav.absolutePath) is VoiceAudioValidator.ValidationResult.Invalid)

            val realPcm = AudioTrackProcessor.generateTonePcm16Mono(1_200L, 44_100)
            val realWav = dir.resolve("real.wav").apply {
                writeBytes(StudyVoiceCodec.pcm16ToWav(realPcm, 44_100, 1))
            }
            val valid = VoiceAudioValidator.validateAudioFile(realWav.absolutePath)
            assertTrue(valid is VoiceAudioValidator.ValidationResult.Valid)
        } finally {
            dir.deleteRecursively()
        }
    }
}
