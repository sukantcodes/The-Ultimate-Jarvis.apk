package com.jarvis.assistant.gallery

import android.content.ContentResolver
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * GPU-friendly memory-bounded thumbnail loader with an adaptive LruCache so RecyclerView
 * scrolling across large libraries remains smooth at 60–120Hz without GC spikes.
 */
class GalleryThumbnailLoader(private val resolver: ContentResolver) {
    private val executor: ExecutorService = Executors.newFixedThreadPool(3)

    private val cacheSizeKb = ((Runtime.getRuntime().maxMemory() / 1024L) / 16L)
        .toInt()
        .coerceIn(4 * 1024, 32 * 1024)

    private val memoryCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun load(item: GalleryMediaItem, target: ImageView) {
        val key = item.uri.toString()
        target.tag = key
        memoryCache.get(key)?.takeIf { !it.isRecycled }?.let { cached ->
            target.setImageBitmap(cached)
            return
        }
        target.setImageDrawable(null)
        executor.execute {
            val bitmap = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    resolver.loadThumbnail(item.uri, Size(360, 360), null)
                } else {
                    @Suppress("DEPRECATION")
                    if (item.type == GalleryMediaType.VIDEO) {
                        MediaStore.Video.Thumbnails.getThumbnail(
                            resolver, item.id, MediaStore.Video.Thumbnails.MINI_KIND, null
                        )
                    } else {
                        MediaStore.Images.Thumbnails.getThumbnail(
                            resolver, item.id, MediaStore.Images.Thumbnails.MINI_KIND, null
                        )
                    }
                }
            }.getOrNull()

            if (bitmap != null && !bitmap.isRecycled) {
                memoryCache.put(key, bitmap)
            }
            target.post {
                if (target.tag == key && bitmap != null && !bitmap.isRecycled) {
                    target.setImageBitmap(bitmap)
                }
            }
        }
    }

    fun clearCache() {
        memoryCache.evictAll()
    }

    fun shutdown() {
        clearCache()
        executor.shutdownNow()
    }
}
