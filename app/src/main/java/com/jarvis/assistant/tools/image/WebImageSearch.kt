package com.jarvis.assistant.tools.image

import com.google.gson.JsonParser
import com.jarvis.assistant.tools.web.UrlGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** One picture a search engine offered. */
data class ImageHit(val url: String, val thumbnail: String, val title: String, val page: String)

/** Reading the answers of the picture search services. Pure functions. */
object ImageSearchParsers {
    private fun unescape(s: String) = s.replace("&quot;", "\"").replace("&#34;", "\"").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** Bing image results carry a JSON description of every picture in the `m` attribute. */
    fun bing(html: String): List<ImageHit> = Regex("""\sm="(\{[^"]*\})"""").findAll(html).mapNotNull { m ->
        runCatching {
            val o = JsonParser.parseString(unescape(m.groupValues[1])).asJsonObject
            val url = o.get("murl")?.asString.orEmpty()
            if (!url.startsWith("http")) null else ImageHit(url, o.get("turl")?.asString.orEmpty(), o.get("t")?.asString.orEmpty(), o.get("purl")?.asString.orEmpty())
        }.getOrNull()
    }.toList()

    fun openverse(json: String): List<ImageHit> = runCatching {
        JsonParser.parseString(json).asJsonObject.getAsJsonArray("results").mapNotNull { e ->
            val o = e.asJsonObject
            fun s(k: String) = o.get(k)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            if (!s("url").startsWith("http")) null else ImageHit(s("url"), s("thumbnail"), s("title"), s("foreign_landing_url"))
        }
    }.getOrDefault(emptyList())

    fun commons(json: String): List<ImageHit> = runCatching {
        JsonParser.parseString(json).asJsonObject.getAsJsonObject("query").getAsJsonObject("pages").entrySet()
            .map { it.value.asJsonObject }
            .sortedBy { it.get("index")?.asInt ?: 0 }
            .mapNotNull { o ->
                val info = o.getAsJsonArray("imageinfo")?.firstOrNull()?.asJsonObject ?: return@mapNotNull null
                val url = info.get("thumburl")?.asString ?: info.get("url")?.asString ?: return@mapNotNull null
                ImageHit(url, url, o.get("title")?.asString.orEmpty().removePrefix("File:"), info.get("descriptionurl")?.asString.orEmpty())
            }
    }.getOrDefault(emptyList())

    /** Keeps the engine's order, but lifts results whose title or page address names the topic. */
    fun rank(hits: List<ImageHit>, topic: String): List<ImageHit> {
        val words = topic.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.length > 2 }
        val unique = hits.distinctBy { it.url }
        if (words.isEmpty()) return unique
        return unique.sortedByDescending { h ->
            val text = (h.title + " " + h.page + " " + h.url).lowercase()
            words.count { text.contains(it) }
        }
    }

    /** The picture type from the first bytes, or null when this is not a picture. */
    fun sniff(b: ByteArray): String? = when {
        b.size < 12 -> null
        b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "jpg"
        b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() -> "png"
        String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
        else -> null
    }
}

/** What a download produced. */
data class FoundImage(val file: File, val title: String, val page: String)

/** Fetches text or bytes from a public address. */
fun interface ByteFetcher { fun get(url: String, maxBytes: Int): ByteArray? }

/** Plain HTTPS download. Every address, including each redirect, is checked so a result cannot point inside the network. */
class HttpByteFetcher(private val guard: UrlGuard = UrlGuard()) : ByteFetcher {
    override fun get(url: String, maxBytes: Int): ByteArray? = try {
        var current = url
        var out: ByteArray? = null
        for (hop in 0..4) {
            val safe = guard.check(current)
            val c = URL(safe.toString()).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 6_000
            c.readTimeout = 8_000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36 JarvisAssistant/1.0")
            c.setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    current = safe.resolve(c.getHeaderField("Location") ?: break).toString()
                    continue
                }
                if (code !in 200..299) break
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                c.inputStream.use { input ->
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) { out = buffer.toByteArray(); break }
                        buffer.write(chunk, 0, n)
                        if (buffer.size() > maxBytes) break
                    }
                }
                break
            } finally { c.disconnect() }
        }
        out
    } catch (_: Exception) { null }
}

/** Finds pictures on a topic and saves them to [outDir]. No browser and no API key needed. */
class WebImageSearch(private val outDir: File, private val fetcher: ByteFetcher = HttpByteFetcher()) {

    suspend fun hits(topic: String, wanted: Int): List<ImageHit> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(topic.trim(), "UTF-8")
        fun page(url: String) = fetcher.get(url, 4_000_000)?.toString(Charsets.UTF_8).orEmpty()
        val found = ArrayList<ImageHit>()
        found += ImageSearchParsers.rank(ImageSearchParsers.bing(page("https://www.bing.com/images/search?q=$q&adlt=strict&form=HDRSC2&first=1")), topic)
        if (found.size < wanted * 2) {
            found += ImageSearchParsers.rank(ImageSearchParsers.commons(page(
                "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrnamespace=6&gsrlimit=${(wanted * 2).coerceAtMost(50)}" +
                    "&gsrsearch=filetype%3Abitmap%20$q&prop=imageinfo&iiprop=url&iiurlwidth=1280")), topic)
        }
        if (found.size < wanted * 2) {
            found += ImageSearchParsers.rank(ImageSearchParsers.openverse(page("https://api.openverse.org/v1/images/?q=$q&page_size=20&mature=false")), topic)
        }
        found.distinctBy { it.url }
    }

    /** Up to [count] different pictures, in relevance order. Broken links are skipped and replaced by the next result. */
    suspend fun find(topic: String, count: Int): List<FoundImage> {
        val n = count.coerceIn(1, ImageSearchIntent.MAX_COUNT)
        var rest = hits(topic, n)
        val done = ArrayList<FoundImage>()
        val seen = HashSet<String>()
        outDir.mkdirs()
        val slug = topic.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(32).ifBlank { "image" }
        val stamp = System.currentTimeMillis()
        withTimeoutOrNull(45_000L) {
            while (done.size < n && rest.isNotEmpty()) {
                val batch = rest.take((n - done.size + 2).coerceAtMost(8))
                rest = rest.drop(batch.size)
                val got = coroutineScope {
                    batch.map { hit -> async(Dispatchers.IO) { hit to (download(hit.url) ?: hit.thumbnail.takeIf { it.startsWith("http") }?.let { download(it) }) } }.awaitAll()
                }
                for ((hit, bytes) in got) {
                    if (bytes == null || done.size >= n) continue
                    val ext = ImageSearchParsers.sniff(bytes) ?: continue
                    val digest = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }
                    if (!seen.add(digest)) continue
                    val file = File(outDir, "${slug}_${stamp}_${done.size + 1}.$ext")
                    file.writeBytes(bytes)
                    done += FoundImage(file, hit.title, hit.page)
                }
            }
        }
        return done
    }

    private fun download(url: String): ByteArray? =
        fetcher.get(url, 12_000_000)?.takeIf { it.size > 1_500 && ImageSearchParsers.sniff(it) != null }
}
