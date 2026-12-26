package com.jarvis.assistant.ui.call

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Production foreground-only CameraX video call controller.
 *
 * - Reuses existing CameraX 1.3.4 dependencies (zero extra libraries).
 * - Strictly bound to [LiveVoiceCallActivity]'s [LifecycleOwner] — zero background recording,
 *   zero saved images on disk, immediate release when stopped/paused/destroyed.
 * - Stride-safe `YUV_420_888` -> NV21 -> upright rotated JPEG (`<= 768px`, quality `75%`)
 *   encoded on a dedicated background thread at Gemini Live's recommended **1 FPS** rate.
 * - Keeps front-camera preview mirrored via `PreviewView` while sending natural unmirrored frames
 *   so text held in front of the camera remains readable to JARVIS.
 */
class LiveCameraController(
    private val context: Context,
    private val onFrameReady: (ByteArray) -> Unit
) {
    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private val _isFrontCamera = MutableStateFlow(true)
    val isFrontCamera: StateFlow<Boolean> = _isFrontCamera.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _framesSent = MutableStateFlow(0)
    val framesSent: StateFlow<Int> = _framesSent.asStateFlow()

    private var cameraProvider: ProcessCameraProvider? = null
    private var boundLifecycle: LifecycleOwner? = null
    private var boundPreview: PreviewView? = null
    private var analysisExecutor: ExecutorService? = null
    private var lastFrameSentAtMs = 0L
    private val sendImmediateNext = AtomicBoolean(false)
    private val activeFlag = AtomicBoolean(false)

    // Reusable buffers on the single analysis thread to keep GC flat at 1 FPS.
    private var nv21Buf = ByteArray(0)
    private val rawJpegOut = ByteArrayOutputStream(48 * 1024)
    private val finalJpegOut = ByteArrayOutputStream(48 * 1024)

    fun start(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        useFrontCamera: Boolean = _isFrontCamera.value
    ) {
        boundLifecycle = lifecycleOwner
        boundPreview = previewView
        _isFrontCamera.value = useFrontCamera
        _lastError.value = null
        sendImmediateNext.set(true)
        lastFrameSentAtMs = 0L

        if (analysisExecutor == null || analysisExecutor?.isShutdown == true) {
            analysisExecutor = Executors.newSingleThreadExecutor { r ->
                Thread(r, "jarvis-live-cam").apply { isDaemon = true }
            }
        }

        val existing = cameraProvider
        if (existing != null) {
            bindUseCases(existing, lifecycleOwner, previewView, useFrontCamera)
            return
        }

        val future = ProcessCameraProvider.getInstance(context.applicationContext)
        future.addListener({
            try {
                val provider = future.get()
                cameraProvider = provider
                val owner = boundLifecycle
                val view = boundPreview
                if (owner != null && view != null) {
                    bindUseCases(provider, owner, view, _isFrontCamera.value)
                }
            } catch (e: Exception) {
                Log.e(TAG, "CameraProvider init failed: ${e.message}", e)
                _lastError.value = "Camera open nahi ho saka: ${e.message ?: e.javaClass.simpleName}"
                activeFlag.set(false)
                _isActive.value = false
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun flipCamera() {
        setFrontCamera(!_isFrontCamera.value)
    }

    fun setFrontCamera(useFront: Boolean) {
        val changed = _isFrontCamera.value != useFront
        _isFrontCamera.value = useFront
        val owner = boundLifecycle ?: return
        val view = boundPreview ?: return
        val provider = cameraProvider ?: return
        if (!activeFlag.get()) return
        if (!changed) return
        sendImmediateNext.set(true)
        lastFrameSentAtMs = 0L
        bindUseCases(provider, owner, view, useFront)
    }

    fun stop() {
        activeFlag.set(false)
        _isActive.value = false
        sendImmediateNext.set(false)
        boundLifecycle = null
        boundPreview = null
        runCatching { cameraProvider?.unbindAll() }
        runCatching { analysisExecutor?.shutdownNow() }
        analysisExecutor = null
    }

    fun release() {
        stop()
        cameraProvider = null
    }

    private fun bindUseCases(
        provider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        useFront: Boolean
    ) {
        try {
            provider.unbindAll()
            val selector = when {
                useFront && provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) ->
                    CameraSelector.DEFAULT_FRONT_CAMERA
                provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) ->
                    CameraSelector.DEFAULT_BACK_CAMERA
                provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) ->
                    CameraSelector.DEFAULT_FRONT_CAMERA
                else -> {
                    _lastError.value = "Is phone par koi camera available nahi mila."
                    activeFlag.set(false)
                    _isActive.value = false
                    return
                }
            }

            _isFrontCamera.value = (selector == CameraSelector.DEFAULT_FRONT_CAMERA)

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            @Suppress("DEPRECATION")
            val analysis = ImageAnalysis.Builder()
                .setTargetResolution(Size(LiveCameraFrameMath.MAX_DIMENSION_PX, LiveCameraFrameMath.MAX_DIMENSION_PX))
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build()

            val exec = analysisExecutor ?: Executors.newSingleThreadExecutor().also { analysisExecutor = it }
            analysis.setAnalyzer(exec) { proxy ->
                processFrame(proxy)
            }

            provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            activeFlag.set(true)
            _isActive.value = true
            _lastError.value = null
            Log.i(TAG, "CameraX Video Call started (front=${_isFrontCamera.value})")
        } catch (e: Exception) {
            Log.e(TAG, "CameraX bind failed: ${e.message}", e)
            _lastError.value = "Camera start nahi ho saka: ${e.message ?: e.javaClass.simpleName}"
            activeFlag.set(false)
            _isActive.value = false
        }
    }

    private fun processFrame(image: ImageProxy) {
        try {
            if (!activeFlag.get()) return
            val now = SystemClock.elapsedRealtime()
            val force = sendImmediateNext.compareAndSet(true, false)
            if (!LiveCameraFrameMath.shouldSendFrame(now, lastFrameSentAtMs, forceImmediate = force)) {
                return
            }
            val jpeg = encodeUprightJpeg(image) ?: return
            lastFrameSentAtMs = now
            _framesSent.value = _framesSent.value + 1
            onFrameReady(jpeg)
        } catch (e: Exception) {
            Log.w(TAG, "Camera frame encode skipped: ${e.message}")
        } finally {
            image.close()
        }
    }

    /** Stride-safe YUV_420_888 -> NV21 -> upright rotated/scaled JPEG (`<= 768px`, quality `75%`). */
    private fun encodeUprightJpeg(image: ImageProxy): ByteArray? {
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0 || image.planes.size < 3) return null

        val nv21 = yuv420ToNv21(image)
        rawJpegOut.reset()
        val ok = YuvImage(nv21, ImageFormat.NV21, width, height, null)
            .compressToJpeg(Rect(0, 0, width, height), LiveCameraFrameMath.JPEG_QUALITY, rawJpegOut)
        if (!ok) return null

        val rawBytes = rawJpegOut.toByteArray()
        val rotation = LiveCameraFrameMath.normalizeRotationDegrees(image.imageInfo.rotationDegrees)
        val rotW = if (rotation == 90 || rotation == 270) height else width
        val rotH = if (rotation == 90 || rotation == 270) width else height
        val scaled = LiveCameraFrameMath.computeScaledDimensions(rotW, rotH, LiveCameraFrameMath.MAX_DIMENSION_PX)
        if (rotation == 0 && scaled.width == width && scaled.height == height) {
            return rawBytes
        }

        val srcBitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return rawBytes
        var outBitmap: Bitmap? = null
        return try {
            val matrix = Matrix().apply {
                if (rotation != 0) postRotate(rotation.toFloat())
                val sx = scaled.width.toFloat() / rotW.toFloat()
                val sy = scaled.height.toFloat() / rotH.toFloat()
                if (kotlin.math.abs(sx - 1f) > 0.02f || kotlin.math.abs(sy - 1f) > 0.02f) {
                    postScale(sx, sy)
                }
            }
            outBitmap = Bitmap.createBitmap(srcBitmap, 0, 0, srcBitmap.width, srcBitmap.height, matrix, true)
            finalJpegOut.reset()
            outBitmap.compress(Bitmap.CompressFormat.JPEG, LiveCameraFrameMath.JPEG_QUALITY, finalJpegOut)
            finalJpegOut.toByteArray()
        } finally {
            if (outBitmap != null && outBitmap !== srcBitmap) outBitmap.recycle()
            srcBitmap.recycle()
        }
    }

    /** Copies Y, U, V planes honoring OEM `rowStride` and `pixelStride` padding (Qualcomm/MediaTek/Exynos). */
    private fun yuv420ToNv21(image: ImageProxy): ByteArray {
        val width = image.width
        val height = image.height
        val ySize = width * height
        val needed = ySize + ySize / 2
        if (nv21Buf.size < needed) {
            nv21Buf = ByteArray(needed)
        }
        val out = nv21Buf

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        var dst = 0
        for (row in 0 until height) {
            val rowStart = row * yRowStride
            if (yPixStride == 1) {
                yBuf.position(rowStart)
                yBuf.get(out, dst, width)
                dst += width
            } else {
                for (col in 0 until width) {
                    out[dst++] = yBuf.get(rowStart + col * yPixStride)
                }
            }
        }

        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val uRowStride = uPlane.rowStride
        val vRowStride = vPlane.rowStride
        val uPixStride = uPlane.pixelStride
        val vPixStride = vPlane.pixelStride
        val chromaH = height / 2
        val chromaW = width / 2
        // NV21 interleaves V then U.
        for (row in 0 until chromaH) {
            val vRowStart = row * vRowStride
            val uRowStart = row * uRowStride
            for (col in 0 until chromaW) {
                out[dst++] = vBuf.get(vRowStart + col * vPixStride)
                out[dst++] = uBuf.get(uRowStart + col * uPixStride)
            }
        }
        return out
    }

    companion object {
        private const val TAG = "LiveCameraController"
    }
}
