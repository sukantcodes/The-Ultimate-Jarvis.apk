package com.jarvis.assistant.tools.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserVoiceCommandParserTest {

    @Test
    fun `parses open known sites in english and hinglish`() {
        val yt = BrowserVoiceCommandParser.parse("Jarvis, open YouTube")
        assertTrue(yt is BrowserVoiceCommandParser.Command.OpenUrl)
        assertEquals("https://www.youtube.com", (yt as BrowserVoiceCommandParser.Command.OpenUrl).url)

        val gh = BrowserVoiceCommandParser.parse("github kholo")
        assertTrue(gh is BrowserVoiceCommandParser.Command.OpenUrl)
        assertEquals("https://github.com", (gh as BrowserVoiceCommandParser.Command.OpenUrl).url)

        val dom = BrowserVoiceCommandParser.parse("hey vision open kotlinlang.org")
        assertTrue(dom is BrowserVoiceCommandParser.Command.OpenUrl)
        assertEquals("https://kotlinlang.org", (dom as BrowserVoiceCommandParser.Command.OpenUrl).url)
    }

    @Test
    fun `rejects unsafe schemes and ignores unrelated apps`() {
        assertEquals(BrowserVoiceCommandParser.Command.None, BrowserVoiceCommandParser.parse("open file:///etc/passwd"))
        assertEquals(BrowserVoiceCommandParser.Command.None, BrowserVoiceCommandParser.parse("open javascript:alert(1)"))
        assertEquals(BrowserVoiceCommandParser.Command.None, BrowserVoiceCommandParser.parse("open camera"))
        assertEquals(BrowserVoiceCommandParser.Command.None, BrowserVoiceCommandParser.parse("open settings"))
    }

    @Test
    fun `parses read page navigation and site search`() {
        assertEquals(BrowserVoiceCommandParser.Command.ReadPage, BrowserVoiceCommandParser.parse("Read this page"))
        assertEquals(BrowserVoiceCommandParser.Command.ReadPage, BrowserVoiceCommandParser.parse("What is written on this page?"))
        assertEquals(BrowserVoiceCommandParser.Command.ReadPage, BrowserVoiceCommandParser.parse("is page pe kya likha hai"))
        assertEquals(BrowserVoiceCommandParser.Command.GoBack, BrowserVoiceCommandParser.parse("Go back"))
        assertEquals(BrowserVoiceCommandParser.Command.GoForward, BrowserVoiceCommandParser.parse("aage jao"))
        assertEquals(BrowserVoiceCommandParser.Command.Reload, BrowserVoiceCommandParser.parse("reload page"))

        val search = BrowserVoiceCommandParser.parse("Search for coroutines on this website")
        assertTrue(search is BrowserVoiceCommandParser.Command.SearchCurrentSite)
        assertEquals("coroutines", (search as BrowserVoiceCommandParser.Command.SearchCurrentSite).query)
        val url = BrowserVoiceCommandParser.buildSiteSearchUrl("https://kotlinlang.org/docs/home.html", "coroutines")
        assertTrue(url.contains("site%3Akotlinlang.org"))
        assertTrue(url.contains("coroutines"))
    }
}
