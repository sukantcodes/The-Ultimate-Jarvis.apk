package com.jarvis.assistant.video.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Pure geometry and overlay helpers for background media preparation (JVM testable). */
object BackgroundGeometryMath {

    data class CropScale(
        val scale: Float,
        val dx: Float,
        val dy: Float,
        val scaledWidth: Float,
        val scaledHeight: Float
    )

    /** Computes center-crop scale and offsets to fill [dstWidth]x[dstHeight] with no letterboxing. */
    fun computeCenterCrop(
        srcWidth: Int,
        srcHeight: Int,
        dstWidth: Int,
        dstHeight: Int
    ): CropScale {
        require(srcWidth > 0 && srcHeight > 0 && dstWidth > 0 && dstHeight > 0) {
            "Dimensions must be positive ($srcWidth x $srcHeight -> $dstWidth x $dstHeight)."
        }
        val scale = max(dstWidth.toFloat() / srcWidth.toFloat(), dstHeight.toFloat() / srcHeight.toFloat())
        val scaledW = srcWidth * scale
        val scaledH = srcHeight * scale
        val dx = (dstWidth - scaledW) * 0.5f
        val dy = (dstHeight - scaledH) * 0.5f
        return CropScale(scale, dx, dy, scaledW, scaledH)
    }

    /** Computes 0..255 alpha for a dark scrim overlay (e.g., 0.35f -> 89). */
    fun darkenOverlayAlpha(darkenFraction: Float): Int =
        (darkenFraction.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)

    fun computeSampleSize(srcWidth: Int, srcHeight: Int, targetWidth: Int, targetHeight: Int): Int {
        var sample = 1
        while ((srcWidth / (sample * 2)) >= targetWidth && (srcHeight / (sample * 2)) >= targetHeight) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }
}

/**
 * Prepares and draws [VideoBackground] frames onto the 1080x1920 render canvas.
 * Call [prepare] before rendering frames and always call [release] in a `finally` block.
 */
internal class BackgroundMediaSource(
    private val background: VideoBackground
) {
    private var preparedImageBitmap: Bitmap? = null
    private var videoDecoder: VideoFrameDecoder? = null
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint()

    fun prepare(width: Int, height: Int) {
        release()
        when (val bg = background) {
            is VideoBackground.SolidColor -> Unit
            is VideoBackground.ImageFile -> {
                preparedImageBitmap = prepareImageBitmap(bg.filePath, width, height, bg.darkenFraction)
            }
            is VideoBackground.VideoFile -> {
                val file = File(bg.filePath)
                require(file.isFile && file.canRead() && file.length() > 0L) {
                    "Background video file is missing or unreadable (${file.name})."
                }
                scrimPaint.color = Color.argb(BackgroundGeometryMath.darkenOverlayAlpha(bg.darkenFraction), 0, 0, 0)
                videoDecoder = VideoFrameDecoder(file, width, height, bg.loop)
            }
        }
    }

    fun drawBackground(canvas: Canvas, width: Int, height: Int, timeMs: Long) {
        when (val bg = background) {
            is VideoBackground.SolidColor -> {
                canvas.drawColor(bg.argb)
            }
            is VideoBackground.ImageFile -> {
                val bmp = preparedImageBitmap
                if (bmp != null && !bmp.isRecycled) {
                    canvas.drawBitmap(bmp, 0f, 0f, null)
                } else {
                    canvas.drawColor(Color.BLACK)
                }
            }
            is VideoBackground.VideoFile -> {
                val frameBmp = videoDecoder?.frameAt(timeMs)
                if (frameBmp != null && !frameBmp.isRecycled) {
                    drawCenterCroppedRotated(canvas, frameBmp, width, height, videoDecoder?.rotationDegrees ?: 0)
                } else {
                    canvas.drawColor(Color.BLACK)
                }
                val alpha = BackgroundGeometryMath.darkenOverlayAlpha(bg.darkenFraction)
                if (alpha > 0) {
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
                }
            }
        }
    }

    fun release() {
        preparedImageBitmap?.let { if (!it.isRecycled) it.recycle() }
        preparedImageBitmap = null
        videoDecoder?.release()
        videoDecoder = null
    }

    private fun prepareImageBitmap(
        filePath: String,
        targetWidth: Int,
        targetHeight: Int,
        darkenFraction: Float
    ): Bitmap {
        val file = File(filePath)
        require(file.isFile && file.canRead() && file.length() > 0L) {
            "Background image file is missing or unreadable (${file.name})."
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) {
            "Could not decode image dimensions for ${file.name}."
        }

        val orientation = readExifOrientation(file.absolutePath)
        val swapDimensions = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        val effectiveW = if (swapDimensions) bounds.outHeight else bounds.outWidth
        val effectiveH = if (swapDimensions) bounds.outWidth else bounds.outHeight

        val sample = BackgroundGeometryMath.computeSampleSize(effectiveW, effectiveH, targetWidth, targetHeight)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
            ?: error("Failed to decode background image ${file.name}.")

        val oriented = applyExifOrientation(decoded, orientation)
        val out = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val crop = BackgroundGeometryMath.computeCenterCrop(oriented.width, oriented.height, targetWidth, targetHeight)
        val dst = RectF(crop.dx, crop.dy, crop.dx + crop.scaledWidth, crop.dy + crop.scaledHeight)
        canvas.drawBitmap(oriented, null, dst, bitmapPaint)
        if (oriented !== decoded && !oriented.isRecycled) oriented.recycle()
        if (!decoded.isRecycled) decoded.recycle()

        val alpha = BackgroundGeometryMath.darkenOverlayAlpha(darkenFraction)
        if (alpha > 0) {
            canvas.drawColor(Color.argb(alpha, 0, 0, 0))
        }
        return out
    }

    private fun readExifOrientation(path: String): Int =
        runCatching {
            ExifInterface(path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun applyExifOrientation(src: Bitmap, orientation: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postRotate(90f); m.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postRotate(270f); m.preScale(-1f, 1f)
            }
            else -> return src
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    private fun drawCenterCroppedRotated(
        canvas: Canvas,
        bmp: Bitmap,
        dstW: Int,
        dstH: Int,
        rotationDeg: Int
    ) {
        val normalizedRot = ((rotationDeg % 360) + 360) % 360
        if (normalizedRot == 0) {
            val crop = BackgroundGeometryMath.computeCenterCrop(bmp.width, bmp.height, dstW, dstH)
            val dst = RectF(crop.dx, crop.dy, crop.dx + crop.scaledWidth, crop.dy + crop.scaledHeight)
            canvas.drawBitmap(bmp, null, dst, bitmapPaint)
            return
        }
        val rotatedW = if (normalizedRot == 90 || normalizedRot == 270) bmp.height else bmp.width
        val rotatedH = if (normalizedRot == 90 || normalizedRot == 270) bmp.width else bmp.height
        val crop = BackgroundGeometryMath.computeCenterCrop(rotatedW, rotatedH, dstW, dstH)
        val matrix = Matrix().apply {
            postTranslate(-bmp.width * 0.5f, -bmp.height * 0.5f)
            postRotate(normalizedRot.toFloat())
            postScale(crop.scale, crop.scale)
            postTranslate(dstW * 0.5f, dstH * 0.5f)
        }
        canvas.drawBitmap(bmp, matrix, bitmapPaint)
    }

    /**
     * Sequential video frame decoder using [MediaExtractor] + [MediaCodec] (`YUV_420_888`)
     * with automatic fallback to [MediaMetadataRetriever] if a device codec lacks CPU YUV image output.
     */
    private class VideoFrameDecoder(
        private val file: File,
        private val targetWidth: Int,
        private val targetHeight: Int,
        private val loop: Boolean
    ) {
        val rotationDegrees: Int
        private val durationMs: Long
        private var extractor: MediaExtractor? = null
        private var codec: MediaCodec? = null
        private var retriever: MediaMetadataRetriever? = null
        private var useRetrieverOnly = false

        private var cachedBitmap: Bitmap? = null
        private var argbScratch: IntArray = IntArray(0)
        private var currentFramePtsUs: Long = -1L
        private var nextBitmap: Bitmap? = null
        private var nextFramePtsUs: Long = -1L
        private var inputDone = false
        private var outputDone = false
        private var trackIndex = -1
        private var trackFormat: MediaFormat? = null

        init {
            val meta = MediaMetadataRetriever()
            var rot = 0
            var dur = 0L
            try {
                meta.setDataSource(file.absolutePath)
                rot = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                dur = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            } finally {
                runCatching { meta.release() }
            }
            rotationDegrees = rot
            durationMs = dur.coerceAtLeast(1L)

            val initOk = runCatching { initSequentialCodec() }.getOrDefault(false)
            if (!initOk) {
                useRetrieverOnly = true
                retriever = MediaMetadataRetriever().apply { setDataSource(file.absolutePath) }
            }
        }

        private fun initSequentialCodec(): Boolean {
            var ext: MediaExtractor? = null
            var dec: MediaCodec? = null
            return try {
                ext = MediaExtractor()
                ext.setDataSource(file.absolutePath)
                var foundIdx = -1
                var fmt: MediaFormat? = null
                for (i in 0 until ext.trackCount) {
                    val f = ext.getTrackFormat(i)
                    val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/")) {
                        foundIdx = i
                        fmt = f
                        break
                    }
                }
                if (foundIdx < 0 || fmt == null) {
                    ext.release()
                    return false
                }
                ext.selectTrack(foundIdx)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                fmt.setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                )
                dec = MediaCodec.createDecoderByType(mime)
                dec.configure(fmt, null, null, 0)
                dec.start()
                extractor = ext
                codec = dec
                trackIndex = foundIdx
                trackFormat = fmt
                true
            } catch (_: Throwable) {
                runCatching { dec?.release() }
                runCatching { ext?.release() }
                false
            }
        }

        fun frameAt(requestedMs: Long): Bitmap? {
            val effectiveMs = if (durationMs > 0L) {
                if (loop) requestedMs % durationMs else requestedMs.coerceAtMost(durationMs)
            } else {
                requestedMs
            }

            if (useRetrieverOnly) {
                return retrieveFallbackFrame(effectiveMs * 1000L)
            }

            val targetUs = effectiveMs * 1000L
            if (currentFramePtsUs >= 0L && targetUs < currentFramePtsUs - 50_000L) {
                // Looped back to beginning -> reset sequential decoder.
                resetCodecToStart()
            }

            return runCatching {
                decodeUntil(targetUs)
            }.getOrElse {
                // Switch seamlessly to MediaMetadataRetriever if hardware decoder fails mid-stream.
                releaseCodecOnly()
                useRetrieverOnly = true
                if (retriever == null) {
                    retriever = MediaMetadataRetriever().apply { setDataSource(file.absolutePath) }
                }
                retrieveFallbackFrame(targetUs)
            }
        }

        private fun resetCodecToStart() {
            extractor?.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec?.flush()
            inputDone = false
            outputDone = false
            currentFramePtsUs = -1L
            nextFramePtsUs = -1L
        }

        private fun decodeUntil(targetUs: Long): Bitmap? {
            val dec = codec ?: return null
            val ext = extractor ?: return null
            val info = MediaCodec.BufferInfo()
            var spins = 0

            while ((nextFramePtsUs < targetUs || cachedBitmap == null) && !outputDone && spins < 240) {
                spins++
                if (!inputDone) {
                    val inIdx = dec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = dec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = ext.readSampleData(inBuf, 0)
                            if (size < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                dec.queueInputBuffer(inIdx, 0, size, ext.sampleTime, 0)
                                ext.advance()
                            }
                        }
                    }
                }

                val outIdx = dec.dequeueOutputBuffer(info, 5_000L)
                if (outIdx >= 0) {
                    val pts = info.presentationTimeUs
                    val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    val image = dec.getOutputImage(outIdx)
                    if (image != null) {
                        try {
                            if (cachedBitmap == null || pts <= targetUs + 16_000L) {
                                val bmp = yuvImageToBitmap(image, cachedBitmap)
                                cachedBitmap = bmp
                                currentFramePtsUs = pts
                                nextFramePtsUs = pts
                            } else {
                                val bmp = yuvImageToBitmap(image, nextBitmap)
                                nextBitmap = bmp
                                nextFramePtsUs = pts
                            }
                        } finally {
                            image.close()
                        }
                    } else if (cachedBitmap == null && !isEos) {
                        dec.releaseOutputBuffer(outIdx, false)
                        error("Codec did not expose YUV output Image.")
                    }
                    dec.releaseOutputBuffer(outIdx, false)
                    if (isEos) {
                        outputDone = true
                    }
                    if (nextFramePtsUs >= targetUs && cachedBitmap != null) break
                }
            }
            return cachedBitmap
        }

        private fun yuvImageToBitmap(image: Image, reuse: Bitmap?): Bitmap {
            val w = image.width
            val h = image.height
            val outBmp = if (reuse != null && reuse.width == w && reuse.height == h && !reuse.isRecycled) {
                reuse
            } else {
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            }
            val needed = w * h
            if (argbScratch.size < needed) argbScratch = IntArray(needed)

            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]

            val yBuf = yPlane.buffer
            val uBuf = uPlane.buffer
            val vBuf = vPlane.buffer

            val yRowStride = yPlane.rowStride
            val yPixStride = yPlane.pixelStride
            val uvRowStride = uPlane.rowStride
            val uvPixStride = uPlane.pixelStride
            val vRowStride = vPlane.rowStride
            val vPixStride = vPlane.pixelStride

            val yLimit = (yBuf.limit() - 1).coerceAtLeast(0)
            val uLimit = (uBuf.limit() - 1).coerceAtLeast(0)
            val vLimit = (vBuf.limit() - 1).coerceAtLeast(0)

            var idx = 0
            for (row in 0 until h) {
                val yRowBase = row * yRowStride
                val uvRow = row shr 1
                val uRowBase = uvRow * uvRowStride
                val vRowBase = uvRow * vRowStride
                for (col in 0 until w) {
                    val y = (yBuf.get((yRowBase + col * yPixStride).coerceAtMost(yLimit)).toInt() and 0xFF) - 16
                    val uvCol = col shr 1
                    val u = (uBuf.get((uRowBase + uvCol * uvPixStride).coerceAtMost(uLimit)).toInt() and 0xFF) - 128
                    val v = (vBuf.get((vRowBase + uvCol * vPixStride).coerceAtMost(vLimit)).toInt() and 0xFF) - 128

                    val y1192 = 1192 * max(0, y)
                    var r = (y1192 + 1634 * v) shr 10
                    var g = (y1192 - 833 * v - 400 * u) shr 10
                    var b = (y1192 + 2066 * u) shr 10

                    if (r < 0) r = 0 else if (r > 255) r = 255
                    if (g < 0) g = 0 else if (g > 255) g = 255
                    if (b < 0) b = 0 else if (b > 255) b = 255

                    argbScratch[idx++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            outBmp.setPixels(argbScratch, 0, w, 0, 0, w, h)
            return outBmp
        }

        private fun retrieveFallbackFrame(timeUs: Long): Bitmap? {
            val r = retriever ?: return null
            if (cachedBitmap != null && kotlin.math.abs(timeUs - currentFramePtsUs) < 16_000L) {
                return cachedBitmap
            }
            val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                r.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                    targetWidth,
                    targetHeight
                ) ?: r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } else {
                r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
            }
            if (raw != null) {
                if (cachedBitmap != null && cachedBitmap !== raw && !cachedBitmap!!.isRecycled) {
                    cachedBitmap!!.recycle()
                }
                cachedBitmap = raw
                currentFramePtsUs = timeUs
            }
            return cachedBitmap
        }

        private fun releaseCodecOnly() {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor?.release() }
            codec = null
            extractor = null
        }

        fun release() {
            releaseCodecOnly()
            runCatching { retriever?.release() }
            retriever = null
            cachedBitmap?.let { if (!it.isRecycled) it.recycle() }
            cachedBitmap = null
            nextBitmap?.let { if (!it.isRecycled) it.recycle() }
            nextBitmap = null
        }
    }
}
