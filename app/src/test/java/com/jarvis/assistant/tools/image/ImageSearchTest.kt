package com.jarvis.assistant.tools.image

import com.jarvis.assistant.artifacts.FileRecall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ImageSearchTest {
    @Test fun understandsPictureRequests() {
        val a = ImageSearchIntent.parse("Find me 8 images of the Taj Mahal")!!
        assertEquals(8, a.count); assertEquals("taj mahal", a.topic)
        val b = ImageSearchIntent.parse("create five photos of red sports cars and download them")!!
        assertEquals(5, b.count); assertTrue(b.download); assertEquals("red sports cars", b.topic)
        assertEquals(6, ImageSearchIntent.parse("show me pictures of snow leopards")!!.count)
        assertEquals("tiger", ImageSearchIntent.parse("tiger ki 4 photos dikhao")!!.topic)
        assertNull(ImageSearchIntent.parse("generate an image of a red dragon over a city"))
        assertNull(ImageSearchIntent.parse("create a PDF with images of tigers"))
        assertNull(ImageSearchIntent.parse("build a website that shows photos of cats"))
        assertNull(ImageSearchIntent.parse("what is the best image format?"))
        assertTrue(ImageSearchIntent.isDownloadPrevious("download them"))
        assertTrue(ImageSearchIntent.isDownloadPrevious("save these images to my phone"))
    }

    @Test fun readsSearchAnswers() {
        val html = """<a class="iusc" m="{&quot;murl&quot;:&quot;https://x.test/a.jpg&quot;,&quot;turl&quot;:&quot;https://t.test/a&quot;,&quot;t&quot;:&quot;Snow leopard&quot;,&quot;purl&quot;:&quot;https://x.test&quot;}">"""
        assertEquals("https://x.test/a.jpg", ImageSearchParsers.bing(html).single().url)
        assertEquals("jpg", ImageSearchParsers.sniff(ByteArray(20).also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() }))
        assertNull(ImageSearchParsers.sniff("<html>not a picture</html>".toByteArray()))
    }

    @Test fun skipsBrokenAndRepeatedPictures() = runBlocking {
        val dir = createTempDir()
        fun jpg(n: Int) = ByteArray(3000) { n.toByte() }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte() }
        val page = listOf("bad", "one", "same", "two").joinToString("") { """<a m="{&quot;murl&quot;:&quot;https://x.test/$it&quot;}">""" }
        val search = WebImageSearch(dir, ByteFetcher { url, _ ->
            when {
                "bing" in url -> page.toByteArray()
                url.endsWith("one") || url.endsWith("same") -> jpg(1)
                url.endsWith("two") -> jpg(2)
                else -> null
            }
        })
        assertEquals(2, search.find("leopard", 3).size)
        dir.deleteRecursively(); Unit
    }

    @Test fun findsAFileThatAlreadyExists() {
        assertNull(FileRecall.parse("create a pdf about space and give it in artifact"))
        val request = FileRecall.parse("give me that solar pdf in artifact")!!
        val dir = createTempDir()
        File(dir, "other.pdf").writeText("x"); File(dir, "solar_plan.pdf").writeText("x"); File(dir, "solar.txt").writeText("x")
        assertEquals("solar_plan.pdf", FileRecall.find(request, listOf(dir))!!.name)
        dir.deleteRecursively()
    }

    /** Runs only where LIVE_NET=1 (a machine with open internet), to prove the real services still answer. */
    @Test fun liveSearchReturnsPictures() = runBlocking {
        assumeTrue(System.getenv("LIVE_NET") == "1")
        val dir = File("build/samples/live").apply { mkdirs() }
        val found = WebImageSearch(dir).find("snow leopard", 6)
        println("LIVE found=${found.size} titles=${found.map { it.title }}")
        assertNotNull(found); assertTrue("found ${found.size}", found.size >= 4)
    }
}
