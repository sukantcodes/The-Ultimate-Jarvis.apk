package com.jarvis.assistant.ui.call.lipsync

import android.graphics.Bitmap
import android.view.TextureView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Live geometric anchor locating the pet's real mouth, head roll angle, eye scale,
 * and sampled face skin color directly inside the rendered video frame.
 */
data class MouthAnchor(
    val centerXNorm: Float = 0.500f,
    val centerYNorm: Float = 0.368f,
    val eyeDistanceNorm: Float = 0.192f,
    val tiltDeg: Float = 0f,
    val skinColorArgb: Int = 0,
    val confidence: Float = 0f
)

/**
 * Pure-Kotlin face/eye/smile detector tuned for the Jolly pet video loops
 * (works on 448x768 CALL_IDLE and 480x480 WORKING/MAKING clips, light AND dark backgrounds,
 * and zero static hex colors). 100% JVM unit-testable with synthetic pixel buffers.
 */
object PetFaceTrackerMath {

    /** Calibrated fallback for `pet_call_idle_light.mp4` and `pet_call_idle_dark.mp4` (448x768). */
    val CALL_IDLE_DEFAULT = MouthAnchor(
        centerXNorm = 0.500f,
        centerYNorm = 0.368f,
        eyeDistanceNorm = 0.192f,
        tiltDeg = 0f,
        skinColorArgb = 0,
        confidence = 0.5f
    )

    /** Calibrated fallback for bundled 480x480 square clips letterboxed `FIT_CENTER` inside a portrait card. */
    val SQUARE_LETTERBOXED_DEFAULT = MouthAnchor(
        centerXNorm = 0.500f,
        centerYNorm = 0.460f,
        eyeDistanceNorm = 0.205f,
        tiltDeg = 0f,
        skinColorArgb = 0,
        confidence = 0.5f
    )

    fun defaultForAspect(videoAspect: Float): MouthAnchor =
        if (videoAspect in 0.85f..1.20f) SQUARE_LETTERBOXED_DEFAULT else CALL_IDLE_DEFAULT

    fun locateFaceAndMouth(
        pixels: IntArray,
        width: Int,
        height: Int,
        previous: MouthAnchor? = null,
        videoAspectHint: Float = 0f
    ): MouthAnchor {
        val fallback = previous ?: defaultForAspect(videoAspectHint)
        if (width < 24 || height < 24 || pixels.size < width * height) {
            return fallback
        }

        val xMin = (width * 0.16f).toInt().coerceAtLeast(2)
        val xMax = (width * 0.84f).toInt().coerceAtMost(width - 3)
        val yMin = (height * 0.14f).toInt().coerceAtLeast(2)
        val yMax = (height * 0.58f).toInt().coerceAtMost(height - 3)
        val probeR = (width / 26).coerceIn(2, 6)

        // 1. Find warm cream face pixels bounds & average skin color inside the upper-mid ROI.
        var skinSumR = 0L
        var skinSumG = 0L
        var skinSumB = 0L
        var skinCount = 0
        var faceSumX = 0L
        var faceSumY = 0L

        for (y in yMin..yMax step 2) {
            val row = y * width
            for (x in xMin..xMax step 2) {
                val c = pixels[row + x]
                if (isWarmSkinPixel(c)) {
                    skinSumR += (c shr 16) and 0xFF
                    skinSumG += (c shr 8) and 0xFF
                    skinSumB += c and 0xFF
                    faceSumX += x
                    faceSumY += y
                    skinCount++
                }
            }
        }

        if (skinCount < 30) {
            return fallback
        }

        val faceCenterX = faceSumX.toFloat() / skinCount
        val faceCenterY = faceSumY.toFloat() / skinCount
        val skinColor = argb(
            255,
            (skinSumR / skinCount).toInt(),
            (skinSumG / skinCount).toInt(),
            (skinSumB / skinCount).toInt()
        )

        // 2. Locate the two round dark eyes strictly surrounded by warm cream skin (immune to white/black bg).
        val eyeYMin = (faceCenterY - height * 0.14f).toInt().coerceIn(yMin, yMax)
        val eyeYMax = (faceCenterY + height * 0.04f).toInt().coerceIn(eyeYMin, yMax)
        val eyeXMin = (faceCenterX - width * 0.30f).toInt().coerceIn(xMin, xMax)
        val eyeXMax = (faceCenterX + width * 0.30f).toInt().coerceIn(eyeXMin, xMax)

        var lxSum = 0.0; var lySum = 0.0; var lCount = 0
        var rxSum = 0.0; var rySum = 0.0; var rCount = 0
        val centerSplitX = faceCenterX

        for (y in eyeYMin..eyeYMax) {
            val row = y * width
            for (x in eyeXMin..eyeXMax) {
                val c = pixels[row + x]
                if (luminance(c) > 78) continue
                // Skip central smile bridge so dark mouth pixels never pull eye centroids inward.
                if (abs(x - centerSplitX) < probeR * 1.4f) continue
                // Require 3+ cardinal warm cream skin neighbors so dark background edges never trigger.
                var skinNeighbors = 0
                if (isWarmSkinAt(pixels, width, height, x - probeR, y)) skinNeighbors++
                if (isWarmSkinAt(pixels, width, height, x + probeR, y)) skinNeighbors++
                if (isWarmSkinAt(pixels, width, height, x, y - probeR)) skinNeighbors++
                if (isWarmSkinAt(pixels, width, height, x, y + probeR)) skinNeighbors++
                if (skinNeighbors < 3) continue

                if (x < centerSplitX - 1f) {
                    lxSum += x; lySum += y; lCount++
                } else if (x > centerSplitX + 1f) {
                    rxSum += x; rySum += y; rCount++
                }
            }
        }

        if (lCount < 2 || rCount < 2) {
            // Keep smooth previous anchor with updated skin sample if the pet blinked or briefly turned.
            val base = previous ?: CALL_IDLE_DEFAULT
            return base.copy(
                skinColorArgb = if (base.skinColorArgb == 0) skinColor else blendColor(base.skinColorArgb, skinColor, 0.25f),
                confidence = (base.confidence * 0.9f).coerceAtLeast(0.35f)
            )
        }

        val lx = (lxSum / lCount).toFloat()
        val ly = (lySum / lCount).toFloat()
        val rx = (rxSum / rCount).toFloat()
        val ry = (rySum / rCount).toFloat()

        val dx = rx - lx
        val dy = ry - ly
        val eyeDistPx = hypot(dx, dy)
        val eyeDistNorm = eyeDistPx / width.toFloat()
        val tiltRad = atan2(dy.toDouble(), dx.toDouble())
        val tiltDeg = (tiltRad * 180.0 / PI).toFloat()

        if (eyeDistNorm !in 0.09f..0.52f || abs(tiltDeg) > 30f) {
            return previous ?: CALL_IDLE_DEFAULT.copy(skinColorArgb = skinColor)
        }

        val midX = (lx + rx) * 0.5f
        val midY = (ly + ry) * 0.5f
        val downX = -sin(tiltRad).toFloat()
        val downY = cos(tiltRad).toFloat()

        // Geometric mouth anchor directly perpendicular below the eye line (matches 448x768 and 480x480!).
        var mouthX = midX + downX * (eyeDistPx * 0.28f)
        var mouthY = midY + downY * (eyeDistPx * 0.28f)

        // Refine mouth center by finding the actual dark smile arc pixels right underneath the eyes.
        val searchR = (eyeDistPx * 0.22f).toInt().coerceAtLeast(3)
        val mX0 = (mouthX - searchR).toInt().coerceIn(xMin, xMax)
        val mX1 = (mouthX + searchR).toInt().coerceIn(mX0, xMax)
        val mY0 = (midY + eyeDistPx * 0.14f).toInt().coerceIn(yMin, yMax)
        val mY1 = (midY + eyeDistPx * 0.44f).toInt().coerceIn(mY0, yMax)
        var smXSum = 0.0; var smYSum = 0.0; var smCount = 0
        for (y in mY0..mY1) {
            val row = y * width
            for (x in mX0..mX1) {
                val lum = luminance(pixels[row + x])
                if (lum < 125) {
                    smXSum += x
                    smYSum += y
                    smCount++
                }
            }
        }
        if (smCount >= 2) {
            mouthX = (smXSum / smCount).toFloat()
            mouthY = (smYSum / smCount).toFloat()
        }

        // Sample clean local skin color right between the eyes & just above the mouth.
        var localR = 0L; var localG = 0L; var localB = 0L; var localN = 0
        val patchR = (eyeDistPx * 0.18f).toInt().coerceAtLeast(2)
        val pX0 = (midX - patchR).toInt().coerceIn(xMin, xMax)
        val pX1 = (midX + patchR).toInt().coerceIn(pX0, xMax)
        val pY0 = (midY - patchR).toInt().coerceIn(yMin, yMax)
        val pY1 = (mouthY + patchR * 0.9f).toInt().coerceIn(pY0, yMax)
        for (y in pY0..pY1) {
            val row = y * width
            for (x in pX0..pX1) {
                val c = pixels[row + x]
                if (isWarmSkinPixel(c) && luminance(c) > 165) {
                    localR += (c shr 16) and 0xFF
                    localG += (c shr 8) and 0xFF
                    localB += c and 0xFF
                    localN++
                }
            }
        }
        val sampledSkin = if (localN >= 4) {
            argb(255, (localR / localN).toInt(), (localG / localN).toInt(), (localB / localN).toInt())
        } else skinColor

        val raw = MouthAnchor(
            centerXNorm = (mouthX / width.toFloat()).coerceIn(0.25f, 0.75f),
            centerYNorm = (mouthY / height.toFloat()).coerceIn(0.22f, 0.65f),
            eyeDistanceNorm = eyeDistNorm.coerceIn(0.10f, 0.48f),
            tiltDeg = tiltDeg.coerceIn(-25f, 25f),
            skinColorArgb = sampledSkin,
            confidence = 1f
        )

        val prev = previous ?: return raw
        if (prev.confidence <= 0.5f && prev.skinColorArgb == 0) return raw
        // Smooth exponential filter eliminates frame-to-frame micro-jitter.
        val posAlpha = 0.48f
        return MouthAnchor(
            centerXNorm = prev.centerXNorm + (raw.centerXNorm - prev.centerXNorm) * posAlpha,
            centerYNorm = prev.centerYNorm + (raw.centerYNorm - prev.centerYNorm) * posAlpha,
            eyeDistanceNorm = prev.eyeDistanceNorm + (raw.eyeDistanceNorm - prev.eyeDistanceNorm) * 0.35f,
            tiltDeg = prev.tiltDeg + (raw.tiltDeg - prev.tiltDeg) * posAlpha,
            skinColorArgb = if (prev.skinColorArgb == 0) raw.skinColorArgb else blendColor(prev.skinColorArgb, raw.skinColorArgb, 0.30f),
            confidence = 1f
        )
    }

    private fun isWarmSkinAt(pixels: IntArray, w: Int, h: Int, x: Int, y: Int): Boolean {
        if (x !in 0 until w || y !in 0 until h) return false
        return isWarmSkinPixel(pixels[y * w + x])
    }

    private fun isWarmSkinPixel(c: Int): Boolean {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        val lum = (r * 299 + g * 587 + b * 114) / 1000
        // Tolerates H.264 YUV compression and soft dark-mode shading while rejecting pure white, pure black, and bright blue/red fur.
        return lum in 135..252 && (r - b) >= 8 && r >= g - 8
    }

    private fun luminance(c: Int): Int {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    private fun blendColor(a: Int, b: Int, t: Float): Int {
        val ar = (a shr 16) and 0xFF; val ag = (a shr 8) and 0xFF; val ab = a and 0xFF
        val br = (b shr 16) and 0xFF; val bg = (b shr 8) and 0xFF; val bb = b and 0xFF
        return argb(
            255,
            (ar + (br - ar) * t).toInt().coerceIn(0, 255),
            (ag + (bg - ag) * t).toInt().coerceIn(0, 255),
            (ab + (bb - ab) * t).toInt().coerceIn(0, 255)
        )
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}

/**
 * Lightweight zero-allocation Android wrapper that samples a tiny downscaled bitmap from the
 * active [TextureView] (~0.3ms at ~10Hz) so [MouthOverlayView] tracks the pet's real smile,
 * head tilt, scale, and exact skin tone automatically.
 */
class PetFaceTracker {
    private var sampleBitmap: Bitmap? = null
    private var pixelBuf: IntArray = IntArray(0)
    private var lastTrackMs = 0L
    @Volatile var currentAnchor: MouthAnchor = PetFaceTrackerMath.CALL_IDLE_DEFAULT
        private set

    fun track(
        frameGrabber: (Bitmap) -> Boolean,
        nowMs: Long,
        force: Boolean = false,
        videoAspectHint: Float = 0f
    ): MouthAnchor {
        val interval = if (currentAnchor.confidence >= 0.9f) LOCKED_TRACK_INTERVAL_MS else ACQUIRE_TRACK_INTERVAL_MS
        if (!force && nowMs - lastTrackMs < interval) return currentAnchor
        lastTrackMs = nowMs
        val bmp = ensureBitmap()
        val ok = runCatching { frameGrabber(bmp) }.getOrDefault(false)
        if (!ok) {
            if (currentAnchor.confidence < 0.6f && videoAspectHint > 0f) {
                currentAnchor = PetFaceTrackerMath.defaultForAspect(videoAspectHint)
            }
            return currentAnchor
        }
        bmp.getPixels(pixelBuf, 0, SAMPLE_W, 0, 0, SAMPLE_W, SAMPLE_H)
        currentAnchor = PetFaceTrackerMath.locateFaceAndMouth(
            pixels = pixelBuf,
            width = SAMPLE_W,
            height = SAMPLE_H,
            previous = currentAnchor,
            videoAspectHint = videoAspectHint
        )
        return currentAnchor
    }

    fun reset() {
        lastTrackMs = 0L
        currentAnchor = PetFaceTrackerMath.CALL_IDLE_DEFAULT
    }

    fun release() {
        runCatching { sampleBitmap?.recycle() }
        sampleBitmap = null
        pixelBuf = IntArray(0)
    }

    private fun ensureBitmap(): Bitmap {
        val existing = sampleBitmap
        if (existing != null && !existing.isRecycled) return existing
        val created = Bitmap.createBitmap(SAMPLE_W, SAMPLE_H, Bitmap.Config.ARGB_8888)
        sampleBitmap = created
        pixelBuf = IntArray(SAMPLE_W * SAMPLE_H)
        return created
    }

    companion object {
        const val SAMPLE_W = 112
        const val SAMPLE_H = 192
        const val ACQUIRE_TRACK_INTERVAL_MS = 72L // Fast initial lock
        const val LOCKED_TRACK_INTERVAL_MS = 160L // Low-overhead ~6Hz tracking once locked
    }
}
