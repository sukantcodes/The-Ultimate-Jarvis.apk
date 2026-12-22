package com.jarvis.assistant.video.engine

import android.graphics.Canvas
import java.io.File
import kotlin.math.roundToInt

/**
 * Core specifications and immutable models for on-device MP4 typography video rendering.
 *
 * Canvas dimensions, frame rates, and safe horizontal margins match the exact visual specification:
 * 1080x1920 (9:16), 30 FPS default, 60 FPS option, and 72px safe left/right margins.
 */
object VideoSpec {
    const val WIDTH: Int = 1080
    const val HEIGHT: Int = 1920
    const val SAFE_MARGIN_PX: Int = 72
    const val SAFE_LEFT: Float = SAFE_MARGIN_PX.toFloat()
    const val SAFE_RIGHT: Float = (WIDTH - SAFE_MARGIN_PX).toFloat()
    const val SAFE_CONTENT_WIDTH: Int = WIDTH - (SAFE_MARGIN_PX * 2) // 936px

    const val DEFAULT_FPS: Int = 30
    const val HIGH_FPS: Int = 60

    const val DEFAULT_BITRATE_30FPS: Int = 8_000_000
    const val DEFAULT_BITRATE_60FPS: Int = 14_000_000
    const val I_FRAME_INTERVAL_SEC: Int = 1

    const val AUDIO_SAMPLE_RATE: Int = 44_100
    const val AUDIO_CHANNEL_COUNT: Int = 1
    const val AUDIO_BITRATE: Int = 128_000

    fun bitrateForFps(fps: Int): Int = if (fps >= 50) DEFAULT_BITRATE_60FPS else DEFAULT_BITRATE_30FPS
}

/** Deterministic frame timing and safe-margin geometry calculations (pure JVM testable). */
object FrameTimelineMath {

    fun normalizeFps(fps: Int): Int = when {
        fps >= 55 -> VideoSpec.HIGH_FPS
        fps <= 0 -> VideoSpec.DEFAULT_FPS
        else -> fps.coerceIn(1, VideoSpec.HIGH_FPS)
    }

    fun computeFrameCount(durationMs: Long, fps: Int): Int {
        require(durationMs > 0L) { "Video duration must be positive (was $durationMs ms)." }
        val safeFps = normalizeFps(fps)
        return ((durationMs * safeFps.toDouble()) / 1000.0).roundToInt().coerceAtLeast(1)
    }

    fun frameTimestampNs(frameIndex: Int, fps: Int): Long {
        val safeFps = normalizeFps(fps)
        return (frameIndex.toLong() * 1_000_000_000L) / safeFps.toLong()
    }

    fun frameTimestampUs(frameIndex: Int, fps: Int): Long = frameTimestampNs(frameIndex, fps) / 1_000L

    fun frameTimeMs(frameIndex: Int, fps: Int): Long = frameTimestampNs(frameIndex, fps) / 1_000_000L

    fun clampHorizontalToSafeArea(x: Float): Float =
        x.coerceIn(VideoSpec.SAFE_LEFT, VideoSpec.SAFE_RIGHT)

    fun safeMaxWidth(): Float = VideoSpec.SAFE_CONTENT_WIDTH.toFloat()
}

/** Background visual source for a rendered video. */
sealed interface VideoBackground {
    data class SolidColor(val argb: Int) : VideoBackground

    data class ImageFile(
        val filePath: String,
        val darkenFraction: Float = 0.35f
    ) : VideoBackground

    data class VideoFile(
        val filePath: String,
        val darkenFraction: Float = 0.35f,
        val loop: Boolean = true
    ) : VideoBackground
}

/** Audio track source to mux in lockstep with the rendered video frames. */
sealed interface AudioInputSource {
    data object None : AudioInputSource

    data class Pcm16(
        val pcmBytes: ByteArray,
        val sampleRate: Int,
        val channels: Int = 1
    ) : AudioInputSource

    data class AudioFile(
        val filePath: String
    ) : AudioInputSource
}

/** Per-frame render context passed to [VideoSceneRenderer.drawFrame]. */
data class VideoFrameContext(
    val width: Int,
    val height: Int,
    val safeLeft: Float,
    val safeRight: Float,
    val safeWidth: Float,
    val frameIndex: Int,
    val totalFrames: Int,
    val fps: Int,
    val timeMs: Long,
    val durationMs: Long
) {
    val progress: Float
        get() = if (durationMs <= 0L) 0f else (timeMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}

/** Scene drawer contract implemented by motion/component timelines and templates. */
interface VideoSceneRenderer {
    fun prepare(width: Int, height: Int) {}
    fun drawFrame(canvas: Canvas, frame: VideoFrameContext)
    fun release() {}
}

/** Complete specification for rendering an MP4 file on device. */
data class VideoRenderRequest(
    val outputFile: File,
    val durationMs: Long,
    val fps: Int = VideoSpec.DEFAULT_FPS,
    val background: VideoBackground,
    val audio: AudioInputSource = AudioInputSource.None,
    val scene: VideoSceneRenderer,
    val cancelCheck: () -> Boolean = { false },
    val onProgress: (percent: Int, stage: String) -> Unit = { _, _ -> }
)

/** Outcome returned by [Mp4VideoRenderer.render]. Half-made files are never left behind on failure. */
sealed interface VideoRenderResult {
    data class Success(
        val outputFile: File,
        val durationMs: Long,
        val frameCount: Int,
        val fps: Int,
        val hasAudio: Boolean,
        val fileSizeBytes: Long
    ) : VideoRenderResult

    data class Failure(
        val reason: String,
        val cancelled: Boolean = false,
        val cause: Throwable? = null
    ) : VideoRenderResult
}
