package com.jarvis.assistant.gallery

import android.net.Uri
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class GallerySimilarityTest {

    @Test
    fun perceptualDHashDetectsIdenticalAndNearSimilarImages() {
        val gridA = IntArray(72) { idx -> (idx * 3) % 256 }
        // Near-similar image: slight brightness shift (+2 on half pixels) -> Hamming distance very small
        val gridSimilar = IntArray(72) { idx -> ((idx * 3) + if (idx % 5 == 0) 2 else 0) % 256 }
        // Completely reversed gradient -> Hamming distance large
        val gridDifferent = IntArray(72) { idx -> 255 - ((idx * 3) % 256) }

        val hA = GallerySimilarityFinder.computeDHashFromLuma(gridA)
        val hSim = GallerySimilarityFinder.computeDHashFromLuma(gridSimilar)
        val hDiff = GallerySimilarityFinder.computeDHashFromLuma(gridDifferent)

        assertTrue(GallerySimilarityFinder.hammingDistance(hA, hSim) <= 6)
        assertTrue(GallerySimilarityFinder.hammingDistance(hA, hDiff) > 20)

        val i1 = GalleryMediaItem(1L, Uri.parse("content://media/1"), "IMG_1.jpg", "image/jpeg", 100L, null, 2_000_000L, GalleryMediaType.IMAGE, "Camera")
        val i2 = GalleryMediaItem(2L, Uri.parse("content://media/2"), "IMG_1_burst.jpg", "image/jpeg", 102L, null, 1_900_000L, GalleryMediaType.IMAGE, "Camera")
        val i3 = GalleryMediaItem(3L, Uri.parse("content://media/3"), "Wallpaper.jpg", "image/jpeg", 500L, null, 1_500_000L, GalleryMediaType.IMAGE, "Downloads")

        val clusters = GallerySimilarityFinder.clusterSimilar(listOf(i1 to hA, i2 to hSim, i3 to hDiff))
        assertEquals(1, clusters.size)
        assertEquals(2, clusters.single().items.size)
        assertEquals(1_900_000L, clusters.single().reclaimableBytes)
    }
}
