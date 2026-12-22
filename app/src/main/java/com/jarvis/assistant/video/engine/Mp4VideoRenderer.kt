package com.jarvis.assistant.video.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CancellationException

/**
 * Pure on-device MP4 typography video renderer using Android [MediaCodec] + [MediaMuxer].
 *
 * Renders deterministic 1080x1920 Canvas frames at 30 FPS (or 60 FPS) via [EglInputSurface],
 * interleaves AAC audio samples locked to frame timestamps, reports live progress (0..100%),
 * and writes atomically through a `.tmp.mp4` staging file so failed or cancelled renders
 * never leave broken videos behind.
 */
class Mp4VideoRenderer {

    private class EncodedPacket(
        val bytes: ByteArray,
        val presentationTimeUs: Long,
        val flags: Int
    )

    fun render(request: VideoRenderRequest): VideoRenderResult {
        if (request.durationMs <= 0L) {
            return VideoRenderResult.Failure("Video duration must be positive.")
        }

        val fps = FrameTimelineMath.normalizeFps(request.fps)
        val totalFrames = FrameTimelineMath.computeFrameCount(request.durationMs, fps)
        val outFile = request.outputFile
        val parentDir = outFile.absoluteFile.parentFile
        if (parentDir != null && !parentDir.exists() && !parentDir.mkdirs()) {
            return VideoRenderResult.Failure("Could not create output folder: ${parentDir.absolutePath}")
        }

        val stagingFile = File(parentDir ?: File("."), ".staging_${UUID.randomUUID()}.tmp.mp4")

        var bgSource: BackgroundMediaSource? = null
        var videoCodec: MediaCodec? = null
        var audioCodec: MediaCodec? = null
        var eglSurface: EglInputSurface? = null
        var muxer: MediaMuxer? = null
        var frameBitmap: Bitmap? = null
        var muxerStarted = false
        var finalOutputTouched = false

        try {
            request.onProgress(2, "Preparing audio and background")
            if (request.cancelCheck() || Thread.currentThread().isInterrupted) {
                throw CancellationException("Video render cancelled before start.")
            }

            val preparedAudio = AudioTrackProcessor.prepareMono44k(request.audio)
            val fittedPcm = preparedAudio?.let {
                AudioTrackProcessor.fitAudioDuration(it.pcm16Mono, VideoSpec.AUDIO_SAMPLE_RATE, request.durationMs)
            }
            val hasAudio = fittedPcm != null && fittedPcm.size >= 2

            bgSource = BackgroundMediaSource(request.background).apply {
                prepare(VideoSpec.WIDTH, VideoSpec.HEIGHT)
            }
            request.scene.prepare(VideoSpec.WIDTH, VideoSpec.HEIGHT)

            val videoFormat = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                VideoSpec.WIDTH,
                VideoSpec.HEIGHT
            ).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, VideoSpec.bitrateForFps(fps))
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, VideoSpec.I_FRAME_INTERVAL_SEC)
            }

            videoCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            val inputSurface = videoCodec.createInputSurface()
            eglSurface = EglInputSurface(inputSurface, VideoSpec.WIDTH, VideoSpec.HEIGHT)
            videoCodec.start()

            if (hasAudio) {
                audioCodec = AudioTrackProcessor.createAacEncoder()
            }

            muxer = MediaMuxer(stagingFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            frameBitmap = Bitmap.createBitmap(VideoSpec.WIDTH, VideoSpec.HEIGHT, Bitmap.Config.ARGB_8888)
            val frameCanvas = Canvas(frameBitmap)

            var videoTrackIndex = -1
            var audioTrackIndex = -1
            var videoEos = false
            var audioEos = !hasAudio
            var audioInputEos = !hasAudio
            var audioByteOffset = 0
            var audioSamplesFed = 0L
            var lastVideoPtsUs = -1L
            var lastAudioPtsUs = -1L
            val pendingVideo = ArrayDeque<EncodedPacket>()
            val pendingAudio = ArrayDeque<EncodedPacket>()

            fun writeSampleSafely(trackIdx: Int, bytes: ByteArray, ptsUs: Long, flags: Int, isVideo: Boolean) {
                val safePts = if (isVideo) {
                    val monotonic = if (ptsUs <= lastVideoPtsUs) lastVideoPtsUs + 1L else ptsUs
                    lastVideoPtsUs = monotonic
                    monotonic
                } else {
                    val monotonic = if (ptsUs <= lastAudioPtsUs) lastAudioPtsUs + 1L else ptsUs
                    lastAudioPtsUs = monotonic
                    monotonic
                }
                val buf = ByteBuffer.wrap(bytes)
                val info = MediaCodec.BufferInfo().apply {
                    set(0, bytes.size, safePts, flags)
                }
                muxer.writeSampleData(trackIdx, buf, info)
            }

            fun tryStartMuxer() {
                if (muxerStarted) return
                val videoReady = videoTrackIndex >= 0
                val audioReady = !hasAudio || audioTrackIndex >= 0
                if (!videoReady || !audioReady) return

                muxer.start()
                muxerStarted = true

                while (pendingVideo.isNotEmpty() || pendingAudio.isNotEmpty()) {
                    val nextV = pendingVideo.firstOrNull()
                    val nextA = pendingAudio.firstOrNull()
                    if (nextV != null && (nextA == null || nextV.presentationTimeUs <= nextA.presentationTimeUs)) {
                        pendingVideo.removeFirst()
                        writeSampleSafely(videoTrackIndex, nextV.bytes, nextV.presentationTimeUs, nextV.flags, isVideo = true)
                    } else if (nextA != null) {
                        pendingAudio.removeFirst()
                        writeSampleSafely(audioTrackIndex, nextA.bytes, nextA.presentationTimeUs, nextA.flags, isVideo = false)
                    }
                }
            }

            fun drainVideoEncoder(waitUs: Long) {
                val vc = videoCodec ?: return
                val info = MediaCodec.BufferInfo()
                while (!videoEos) {
                    val outIdx = vc.dequeueOutputBuffer(info, waitUs)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (videoTrackIndex < 0) {
                                videoTrackIndex = muxer.addTrack(vc.outputFormat)
                                tryStartMuxer()
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = vc.getOutputBuffer(outIdx)
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (outBuf != null && info.size > 0 && !isConfig) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val data = ByteArray(info.size)
                                outBuf.get(data)
                                val cleanFlags = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                                if (muxerStarted) {
                                    writeSampleSafely(videoTrackIndex, data, info.presentationTimeUs, cleanFlags, isVideo = true)
                                } else {
                                    pendingVideo.addLast(EncodedPacket(data, info.presentationTimeUs, cleanFlags))
                                }
                            }
                            vc.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                videoEos = true
                                break
                            }
                        }
                    }
                }
            }

            fun feedAndDrainAudio(targetSamples: Long, sendEosWhenDone: Boolean, drainWaitUs: Long) {
                val ac = audioCodec ?: return
                val pcm = fittedPcm ?: return

                while (!audioInputEos) {
                    val moreBytesAvailable = audioByteOffset < pcm.size
                    val needMoreSamples = audioSamplesFed < targetSamples || sendEosWhenDone
                    if (!needMoreSamples && moreBytesAvailable) break
                    if (!moreBytesAvailable && !sendEosWhenDone) break

                    val inIdx = ac.dequeueInputBuffer(drainWaitUs)
                    if (inIdx < 0) break
                    val inBuf = ac.getInputBuffer(inIdx) ?: break
                    inBuf.clear()

                    if (!moreBytesAvailable) {
                        val eosPtsUs = (audioSamplesFed * 1_000_000L) / VideoSpec.AUDIO_SAMPLE_RATE.toLong()
                        ac.queueInputBuffer(inIdx, 0, 0, eosPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        audioInputEos = true
                    } else {
                        val remaining = pcm.size - audioByteOffset
                        val maxWritable = inBuf.capacity() and 1.inv()
                        val chunkLen = minOf(remaining, maxWritable)
                        if (chunkLen <= 0) {
                            val eosPtsUs = (audioSamplesFed * 1_000_000L) / VideoSpec.AUDIO_SAMPLE_RATE.toLong()
                            ac.queueInputBuffer(inIdx, 0, 0, eosPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            audioInputEos = true
                        } else {
                            inBuf.put(pcm, audioByteOffset, chunkLen)
                            val ptsUs = (audioSamplesFed * 1_000_000L) / VideoSpec.AUDIO_SAMPLE_RATE.toLong()
                            audioByteOffset += chunkLen
                            audioSamplesFed += (chunkLen / 2).toLong()
                            val flags = if (sendEosWhenDone && audioByteOffset >= pcm.size) {
                                audioInputEos = true
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            } else 0
                            ac.queueInputBuffer(inIdx, 0, chunkLen, ptsUs, flags)
                        }
                    }
                }

                val info = MediaCodec.BufferInfo()
                while (!audioEos) {
                    val outIdx = ac.dequeueOutputBuffer(info, drainWaitUs)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (audioTrackIndex < 0) {
                                audioTrackIndex = muxer.addTrack(ac.outputFormat)
                                tryStartMuxer()
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = ac.getOutputBuffer(outIdx)
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (outBuf != null && info.size > 0 && !isConfig) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                val data = ByteArray(info.size)
                                outBuf.get(data)
                                val cleanFlags = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                                if (muxerStarted) {
                                    writeSampleSafely(audioTrackIndex, data, info.presentationTimeUs, cleanFlags, isVideo = false)
                                } else {
                                    pendingAudio.addLast(EncodedPacket(data, info.presentationTimeUs, cleanFlags))
                                }
                            }
                            ac.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                audioEos = true
                                break
                            }
                        }
                    }
                }
            }

            // Prime first audio packets so AAC output format is ready as early as frame 0.
            if (hasAudio) {
                feedAndDrainAudio(targetSamples = VideoSpec.AUDIO_SAMPLE_RATE.toLong() / 10L, sendEosWhenDone = false, drainWaitUs = 2_000L)
            }

            var lastReportedPct = 5
            request.onProgress(lastReportedPct, "Rendering video frames")

            for (frameIdx in 0 until totalFrames) {
                if (request.cancelCheck() || Thread.currentThread().isInterrupted) {
                    throw CancellationException("Video render cancelled at frame $frameIdx/$totalFrames.")
                }

                val ptsNs = FrameTimelineMath.frameTimestampNs(frameIdx, fps)
                val timeMs = ptsNs / 1_000_000L

                val saveCount = frameCanvas.save()
                try {
                    bgSource.drawBackground(frameCanvas, VideoSpec.WIDTH, VideoSpec.HEIGHT, timeMs)
                    val ctx = VideoFrameContext(
                        width = VideoSpec.WIDTH,
                        height = VideoSpec.HEIGHT,
                        safeLeft = VideoSpec.SAFE_LEFT,
                        safeRight = VideoSpec.SAFE_RIGHT,
                        safeWidth = VideoSpec.SAFE_CONTENT_WIDTH.toFloat(),
                        frameIndex = frameIdx,
                        totalFrames = totalFrames,
                        fps = fps,
                        timeMs = timeMs,
                        durationMs = request.durationMs
                    )
                    request.scene.drawFrame(frameCanvas, ctx)
                } finally {
                    frameCanvas.restoreToCount(saveCount)
                }

                eglSurface.drawBitmapFrame(frameBitmap, ptsNs)
                drainVideoEncoder(waitUs = if (frameIdx == 0) 5_000L else 0L)

                if (hasAudio) {
                    val targetSamples = (((timeMs + 80L) * VideoSpec.AUDIO_SAMPLE_RATE.toLong()) / 1000L)
                    feedAndDrainAudio(targetSamples = targetSamples, sendEosWhenDone = false, drainWaitUs = 0L)
                }

                val pct = 5 + (((frameIdx + 1) * 85) / totalFrames).coerceIn(0, 85)
                if (pct >= lastReportedPct + 2 || frameIdx == totalFrames - 1) {
                    lastReportedPct = pct
                    request.onProgress(pct, "Creating video... $pct%")
                }
            }

            request.onProgress(92, "Finalizing MP4 container")
            videoCodec.signalEndOfInputStream()

            val totalAudioSamples = if (fittedPcm != null) (fittedPcm.size / 2).toLong() else 0L
            var drainSpins = 0
            while ((!videoEos || !audioEos) && drainSpins < 2_000) {
                if (request.cancelCheck() || Thread.currentThread().isInterrupted) {
                    throw CancellationException("Video render cancelled during finalization.")
                }
                drainSpins++
                if (!videoEos) drainVideoEncoder(waitUs = 5_000L)
                if (!audioEos) feedAndDrainAudio(targetSamples = totalAudioSamples, sendEosWhenDone = true, drainWaitUs = 5_000L)
            }

            check(muxerStarted) { "MediaMuxer never started (encoder did not output track format)." }
            muxer.stop()
            muxerStarted = false

            check(stagingFile.isFile && stagingFile.length() > 0L) {
                "Rendered MP4 staging file is empty."
            }

            request.onProgress(97, "Verifying output file")
            if (outFile.exists()) outFile.delete()
            finalOutputTouched = true
            val moved = stagingFile.renameTo(outFile)
            if (!moved) {
                stagingFile.inputStream().use { src ->
                    outFile.outputStream().use { dst -> src.copyTo(dst) }
                }
            }
            check(outFile.isFile && outFile.length() > 0L) { "Final MP4 output verification failed." }

            request.onProgress(100, "Video ready")
            return VideoRenderResult.Success(
                outputFile = outFile,
                durationMs = request.durationMs,
                frameCount = totalFrames,
                fps = fps,
                hasAudio = hasAudio,
                fileSizeBytes = outFile.length()
            )
        } catch (ce: CancellationException) {
            if (finalOutputTouched) runCatching { outFile.delete() }
            return VideoRenderResult.Failure(ce.message ?: "Video render cancelled.", cancelled = true, cause = ce)
        } catch (t: Throwable) {
            if (finalOutputTouched) runCatching { outFile.delete() }
            return VideoRenderResult.Failure(
                reason = t.message ?: t.javaClass.simpleName,
                cancelled = false,
                cause = t
            )
        } finally {
            runCatching { bgSource?.release() }
            runCatching { request.scene.release() }
            runCatching { eglSurface?.release() }
            runCatching { videoCodec?.stop() }
            runCatching { videoCodec?.release() }
            runCatching { audioCodec?.stop() }
            runCatching { audioCodec?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { frameBitmap?.let { if (!it.isRecycled) it.recycle() } }
            runCatching { if (stagingFile.exists()) stagingFile.delete() }
        }
    }
}

/** Purges orphaned `.staging_*.tmp.mp4` files left behind if the process died mid-render. */
object VideoRenderStagingCleaner {
    fun purgeOrphanedStagingFiles(dir: File?): Int {
        if (dir == null || !dir.isDirectory) return 0
        var removed = 0
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith(".staging_") && f.name.endsWith(".tmp.mp4")) {
                if (runCatching { f.delete() }.getOrDefault(false)) removed++
            }
        }
        return removed
    }
}

/**
 * Built-in Phase 1 verification scene: renders clean typography inside the 72px safe margins
 * with a live time/frame indicator so 3-second audio/video sync can be visually confirmed.
 */
class Phase1TestScene(
    private val title: String,
    private val subtitle: String,
    private val textColorArgb: Int = Color.WHITE,
    private val accentColorArgb: Int = Color.rgb(243, 191, 76)
) : VideoSceneRenderer {

    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColorArgb
        textAlign = Paint.Align.CENTER
        textSize = 72f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    private val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColorArgb
        textAlign = Paint.Align.CENTER
        textSize = 40f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColorArgb
    }

    override fun drawFrame(canvas: Canvas, frame: VideoFrameContext) {
        val centerX = frame.width * 0.5f
        val safeW = frame.safeWidth

        // 6px progress bar at top inside safe width
        val barWidth = safeW * frame.progress
        canvas.drawRect(frame.safeLeft, 96f, frame.safeLeft + barWidth, 102f, barPaint)

        // Fit title inside safe margins (72px left/right)
        titlePaint.textSize = fitTextSize(title, titlePaint, 72f, safeW)
        canvas.drawText(title, centerX, frame.height * 0.46f, titlePaint)

        val timeLine = "$subtitle  ${String.format(java.util.Locale.US, "%.2fs", frame.timeMs / 1000.0)}"
        subtitlePaint.textSize = fitTextSize(timeLine, subtitlePaint, 40f, safeW)
        canvas.drawText(timeLine, centerX, frame.height * 0.54f, subtitlePaint)
    }

    private fun fitTextSize(text: String, paint: Paint, initialSize: Float, maxWidth: Float): Float {
        var size = initialSize
        paint.textSize = size
        while (size > 24f && paint.measureText(text) > maxWidth) {
            size -= 2f
            paint.textSize = size
        }
        return size
    }
}
