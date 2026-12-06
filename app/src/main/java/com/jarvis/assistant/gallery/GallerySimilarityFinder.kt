package com.jarvis.assistant.gallery

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

data class SimilarMediaGroup(
    val anchorHash: Long,
    val items: List<GalleryMediaItem>
) {
    val totalBytes: Long get() = items.sumOf { it.sizeBytes }
    val reclaimableBytes: Long get() = totalBytes - (items.firstOrNull()?.sizeBytes ?: 0L)
}

/**
 * Computes 64-bit perceptual difference hashes (dHash) from small grayscale thumbnails
 * to detect both duplicate and visually similar photographs locally on-device.
 */
object GallerySimilarityFinder {

    /** Computes a 64-bit horizontal gradient dHash from any bitmap by sampling a 9x8 luminance grid. */
    fun computeDHash(bitmap: Bitmap): Long {
        val scaled = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        var hash = 0L
        try {
            var bit = 0
            for (y in 0 until 8) {
                var prevLum = luminance(scaled.getPixel(0, y))
                for (x in 1 until 9) {
                    val curLum = luminance(scaled.getPixel(x, y))
                    if (curLum > prevLum) {
                        hash = hash or (1L shl bit)
                    }
                    prevLum = curLum
                    bit++
                }
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
        return hash
    }

    /** Pure-Kotlin matrix dHash helper for fast deterministic JVM testing without Bitmap dependencies. */
    fun computeDHashFromLuma(luma9x8: IntArray): Long {
        require(luma9x8.size == 72) { "Expected 9x8 = 72 luminance samples" }
        var hash = 0L
        var bit = 0
        for (y in 0 until 8) {
            var prev = luma9x8[y * 9]
            for (x in 1 until 9) {
                val cur = luma9x8[y * 9 + x]
                if (cur > prev) {
                    hash = hash or (1L shl bit)
                }
                prev = cur
                bit++
            }
        }
        return hash
    }

    fun hammingDistance(h1: Long, h2: Long): Int = java.lang.Long.bitCount(h1 xor h2)

    fun clusterSimilar(
        hashedItems: List<Pair<GalleryMediaItem, Long>>,
        maxHammingDistance: Int = 6
    ): List<SimilarMediaGroup> {
        val used = BooleanArray(hashedItems.size)
        val groups = ArrayList<SimilarMediaGroup>()
        for (i in hashedItems.indices) {
            if (used[i]) continue
            val (anchorItem, anchorHash) = hashedItems[i]
            val cluster = mutableListOf(anchorItem)
            used[i] = true
            for (j in i + 1 until hashedItems.size) {
                if (used[j]) continue
                val (candidate, candHash) = hashedItems[j]
                val sameExactSize = anchorItem.sizeBytes > 0 && anchorItem.sizeBytes == candidate.sizeBytes && abs(anchorItem.dateAddedSeconds - candidate.dateAddedSeconds) < 3600
                if (hammingDistance(anchorHash, candHash) <= maxHammingDistance || (sameExactSize && hammingDistance(anchorHash, candHash) <= 10)) {
                    cluster += candidate
                    used[j] = true
                }
            }
            if (cluster.size >= 2) {
                groups += SimilarMediaGroup(anchorHash, cluster.sortedByDescending { it.sizeBytes })
            }
        }
        return groups.sortedByDescending { it.reclaimableBytes }
    }

    private fun luminance(pixel: Int): Int {
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        return (r * 30 + g * 59 + b * 11) / 100
    }
}
