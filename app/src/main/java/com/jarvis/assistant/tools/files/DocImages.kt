package com.jarvis.assistant.tools.files

import com.jarvis.assistant.tools.Workspace
import com.jarvis.assistant.tools.image.ImageOutcome
import com.jarvis.assistant.tools.image.ImageService
import com.jarvis.assistant.tools.image.WebImageSearch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File

/** A picture ready to be placed in a document: JPEG bytes and their pixel size. */
class DocImage(val jpeg: ByteArray, val width: Int, val height: Int)

/** Turns the source written in a document into a file. */
fun interface DocImageSource { suspend fun fetch(source: String, workspace: Workspace): File? }

object DocImages {
    private const val MAX_PICTURES = 16

    /** The picture sources named in [content], in order, without repeats. */
    fun references(content: String): List<String> = content.lines().mapNotNull { RichText.picture.find(it.trim())?.groupValues?.get(2)?.trim() }.distinct()

    /** Fetches all pictures at the same time. One that fails or is slow is simply left out. */
    suspend fun collect(content: String, source: DocImageSource, workspace: Workspace): Map<String, DocImage> = coroutineScope {
        references(content).take(MAX_PICTURES).map { ref ->
            async {
                val image = withTimeoutOrNull(60_000L) {
                    try { source.fetch(ref, workspace)?.let { prepare(it) } }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { null }
                }
                ref to image
            }
        }.awaitAll().mapNotNull { (ref, image) -> image?.let { ref to it } }.toMap()
    }

    /** JPEG bytes of a sensible size. On a phone any picture format is converted; elsewhere only JPEG is accepted. */
    fun prepare(file: File): DocImage? {
        if (!file.isFile || file.length() <= 0 || file.length() > 20_000_000L) return null
        if (AndroidPdfRenderer.available) return convert(file)
        val bytes = file.readBytes()
        val size = jpegSize(bytes) ?: return null
        return DocImage(bytes, size.first, size.second)
    }

    private fun convert(file: File): DocImage? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
        val bitmap = android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val flat = android.graphics.Bitmap.createBitmap(bitmap.width, bitmap.height, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(flat).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) }
        val out = ByteArrayOutputStream()
        flat.compress(android.graphics.Bitmap.CompressFormat.JPEG, 86, out)
        val result = DocImage(out.toByteArray(), flat.width, flat.height)
        bitmap.recycle(); flat.recycle()
        return result
    }

    /** Width and height from the frame header of a three-colour JPEG. */
    fun jpegSize(b: ByteArray): Pair<Int, Int>? {
        if (b.size < 4 || b[0] != 0xFF.toByte() || b[1] != 0xD8.toByte()) return null
        fun u(i: Int) = b[i].toInt() and 0xFF
        var i = 2
        while (i + 9 < b.size) {
            if (u(i) != 0xFF) { i++; continue }
            val marker = u(i + 1)
            if (marker == 0xFF) { i++; continue }
            if (marker in 0xC0..0xC3) {
                val h = u(i + 5) * 256 + u(i + 6)
                val w = u(i + 7) * 256 + u(i + 8)
                return if (w > 0 && h > 0 && u(i + 9) == 3) w to h else null
            }
            i += if (marker == 0x01 || marker in 0xD0..0xD9) 2 else 2 + u(i + 2) * 256 + u(i + 3)
        }
        return null
    }
}

/** The app's picture source: web search, the Gemini picture maker (falling back to search), or a file. */
class AppDocImageSource(private val search: WebImageSearch, private val maker: ImageService) : DocImageSource {
    override suspend fun fetch(source: String, workspace: Workspace): File? {
        val s = source.trim()
        return when {
            s.startsWith("image:", true) -> search.find(s.substringAfter(':').trim(), 1).firstOrNull()?.file
            s.startsWith("ai:", true) -> {
                val prompt = s.substringAfter(':').trim()
                (maker.run(prompt, emptyList(), "16:9", null) as? ImageOutcome.Done)?.files?.firstOrNull()
                    ?: search.find(prompt.take(120), 1).firstOrNull()?.file
            }
            s.startsWith("http", true) -> null
            else -> workspace.resolve(s).takeIf { it.isFile }
        }
    }
}
