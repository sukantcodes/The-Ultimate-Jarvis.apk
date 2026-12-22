package com.jarvis.assistant.video.engine

import com.jarvis.assistant.study.voice.StudyVoiceCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class VideoEngineLogicTest {

    @Test
    fun frameTimelineMath_computesExact30And60FpsTimings() {
        assertEquals(90, FrameTimelineMath.computeFrameCount(3_000L, VideoSpec.DEFAULT_FPS))
        assertEquals(180, FrameTimelineMath.computeFrameCount(3_000L, VideoSpec.HIGH_FPS))

        // 30 FPS: frame 30 = 1.000s, frame 90 = 3.000s
        assertEquals(1_000_000_000L, FrameTimelineMath.frameTimestampNs(30, 30))
        assertEquals(3_000_000L, FrameTimelineMath.frameTimestampUs(90, 30))
        assertEquals(1_000L, FrameTimelineMath.frameTimeMs(30, 30))

        // 60 FPS: frame 60 = 1.000s, frame 180 = 3.000s
        assertEquals(1_000_000_000L, FrameTimelineMath.frameTimestampNs(60, 60))
        assertEquals(3_000_000L, FrameTimelineMath.frameTimestampUs(180, 60))
        assertEquals(500L, FrameTimelineMath.frameTimeMs(30, 60))
    }

    @Test
    fun safeMarginBounds_matchWrittenVisualSpec() {
        assertEquals(1080, VideoSpec.WIDTH)
        assertEquals(1920, VideoSpec.HEIGHT)
        assertEquals(72, VideoSpec.SAFE_MARGIN_PX)
        assertEquals(936f, FrameTimelineMath.safeMaxWidth(), 0.001f)
        assertEquals(72f, FrameTimelineMath.clampHorizontalToSafeArea(0f), 0.001f)
        assertEquals(1008f, FrameTimelineMath.clampHorizontalToSafeArea(1080f), 0.001f)
        assertEquals(540f, FrameTimelineMath.clampHorizontalToSafeArea(540f), 0.001f)
    }

    @Test
    fun wavParsingAndResampling_handles24kMonoAnd48kStereo() {
        val pcm24k = AudioTrackProcessor.generateTonePcm16Mono(durationMs = 3_000L, sampleRate = 24_000)
        val wavBytes = StudyVoiceCodec.pcm16ToWav(pcm24k, sampleRate = 24_000, channels = 1)

        val parsed = AudioTrackProcessor.parseWavBytes(wavBytes)
        assertEquals(24_000, parsed.sampleRate)
        assertEquals(3_000L, parsed.durationMs)

        val resampled44k = AudioTrackProcessor.resampleAndMixToMono16(
            src = parsed.pcm16Mono,
            srcSampleRate = 24_000,
            srcChannels = 1,
            dstSampleRate = VideoSpec.AUDIO_SAMPLE_RATE
        )
        val resampledDurationMs = AudioTrackProcessor.pcmDurationMs(resampled44k.size, VideoSpec.AUDIO_SAMPLE_RATE)
        assertTrue("Expected ~3000ms after resample, got $resampledDurationMs", kotlin.math.abs(resampledDurationMs - 3_000L) <= 5L)

        // Stereo mixdown: 4 frames of (+2000, -1000) -> average +500 mono
        val stereo = ByteArray(16)
        for (i in 0 until 4) {
            val b = i * 4
            stereo[b] = (2000 and 0xFF).toByte()
            stereo[b + 1] = ((2000 shr 8) and 0xFF).toByte()
            stereo[b + 2] = (-1000 and 0xFF).toByte()
            stereo[b + 3] = ((-1000 shr 8) and 0xFF).toByte()
        }
        val mixed = AudioTrackProcessor.resampleAndMixToMono16(stereo, 44_100, 2, 44_100)
        assertEquals(8, mixed.size)
        val sample0 = ((mixed[1].toInt() shl 8) or (mixed[0].toInt() and 0xFF)).toShort().toInt()
        assertEquals(500, sample0)
    }

    @Test
    fun wavParser_handlesExtraChunksBeforeData() {
        val pcm = AudioTrackProcessor.generateTonePcm16Mono(durationMs = 500L, sampleRate = 16_000)
        val out = ByteArrayOutputStream()
        fun int32(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF); out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF) }
        fun int16(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }
        val junkPayload = "META".toByteArray()
        val totalSize = 4 + 24 + 8 + junkPayload.size + 8 + pcm.size
        out.write("RIFF".toByteArray()); int32(totalSize); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); int32(16); int16(1); int16(1); int32(16_000); int32(32_000); int16(2); int16(16)
        out.write("JUNK".toByteArray()); int32(junkPayload.size); out.write(junkPayload)
        out.write("data".toByteArray()); int32(pcm.size); out.write(pcm)

        val decoded = AudioTrackProcessor.parseWavBytes(out.toByteArray())
        assertEquals(16_000, decoded.sampleRate)
        assertEquals(500L, decoded.durationMs)
    }

    @Test
    fun fitAudioDuration_padsShortAndTrimsLongToExactDuration() {
        val shortPcm = AudioTrackProcessor.generateTonePcm16Mono(1_500L, VideoSpec.AUDIO_SAMPLE_RATE)
        val padded = AudioTrackProcessor.fitAudioDuration(shortPcm, VideoSpec.AUDIO_SAMPLE_RATE, 3_000L)
        assertEquals(3_000L, AudioTrackProcessor.pcmDurationMs(padded.size, VideoSpec.AUDIO_SAMPLE_RATE))

        val longPcm = AudioTrackProcessor.generateTonePcm16Mono(5_000L, VideoSpec.AUDIO_SAMPLE_RATE)
        val trimmed = AudioTrackProcessor.fitAudioDuration(longPcm, VideoSpec.AUDIO_SAMPLE_RATE, 3_000L)
        assertEquals(3_000L, AudioTrackProcessor.pcmDurationMs(trimmed.size, VideoSpec.AUDIO_SAMPLE_RATE))
    }

    @Test(expected = IllegalArgumentException::class)
    fun brokenAudioFile_rejectsCleanly() {
        val temp = Files.createTempFile("broken_voice", ".wav").toFile()
        try {
            temp.writeBytes(byteArrayOf(1, 2, 3, 4))
            AudioTrackProcessor.prepareMono44k(AudioInputSource.AudioFile(temp.absolutePath))
        } finally {
            temp.delete()
        }
    }

    @Test
    fun centerCropAndDarkenMath_fills1080x1920WithoutDistortion() {
        val landscapeCrop = BackgroundGeometryMath.computeCenterCrop(1920, 1080, 1080, 1920)
        assertTrue(landscapeCrop.scaledHeight >= 1920f - 0.1f)
        assertTrue(landscapeCrop.scaledWidth > 1080f)
        assertTrue(landscapeCrop.dx < 0f)

        assertEquals(89, BackgroundGeometryMath.darkenOverlayAlpha(0.35f))
    }

    @Test
    fun stagingCleaner_deletesOrphanedTmpVideosOnly() {
        val dir = Files.createTempDirectory("jarvis_video_clean").toFile()
        try {
            val orphan1 = File(dir, ".staging_abc.tmp.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val orphan2 = File(dir, ".staging_def.tmp.mp4").apply { writeBytes(byteArrayOf(4, 5, 6)) }
            val finished = File(dir, "final_video.mp4").apply { writeBytes(byteArrayOf(7, 8, 9)) }

            val removed = VideoRenderStagingCleaner.purgeOrphanedStagingFiles(dir)
            assertEquals(2, removed)
            assertFalse(orphan1.exists())
            assertFalse(orphan2.exists())
            assertTrue(finished.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
