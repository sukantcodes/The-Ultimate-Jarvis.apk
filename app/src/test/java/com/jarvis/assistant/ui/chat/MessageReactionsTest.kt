package com.jarvis.assistant.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for owner-reported #64A + #63:
 * - Death/loss/grief messages NEVER get celebration/joy/laugh emojis (exact real-world examples!).
 * - Situation-wise English, Roman Hinglish, and Devanagari Hindi reactions.
 * - Negation guards prevent thumbs-up/celebration on negated sentences.
 * - Long messages (> 220 chars) still react appropriately.
 * - Uncertainty returns null (silence > wrong emoji).
 * - Selective Muse-style haptic fires ONLY for special warm/victory emojis.
 */
class MessageReactionsTest {

    @Test
    fun `owner real bug - death and loss messages NEVER get celebration or laugh emojis`() {
        val griefMessages = listOf(
            "mera death ho gaya",
            "mere papa ka death ho gaya",
            "मेरा देहांत हो गया",
            "mere dost ke dada guzar gaye",
            "aaj bahut bada loss ho gaya, uncle passed away",
            "उनका निधन हो गया आज सुबह",
            "meri dadi nahi rahi",
            "RIP legend, we lost him today"
        )
        for (msg in griefMessages) {
            val emoji = MessageReactions.pick(msg, seed = msg)
            assertNotNull("Expected gentle care reaction for '$msg'", emoji)
            assertFalse(
                "FORBIDDEN celebration/laugh emoji '$emoji' on grief message '$msg'",
                emoji in MessageReactions.CELEBRATION_OR_LAUGH_EMOJIS
            )
            assertTrue(
                "Expected care/grief emoji for '$msg', got '$emoji'",
                emoji in setOf("🫂", "😢", "💙", "🥺")
            )
            assertFalse("Must NOT vibrate on grief emoji '$emoji'", MessageReactions.shouldVibrateFor(emoji))
        }
    }

    @Test
    fun `situation-wise English Hinglish and Devanagari reactions match emotion`() {
        assertTrue(MessageReactions.pick("I won the hackathon! congrats!", "t1") in setOf("🎉", "🏆", "🥳", "👏"))
        assertTrue(MessageReactions.pick("जीत गया भाई!", "t2") in setOf("🎉", "🏆", "🥳", "👏"))
        assertTrue(MessageReactions.pick("I love you Jarvis", "t3") in setOf("❤️", "🥰", "💖", "🫶"))
        assertTrue(MessageReactions.pick("मुझे तुमसे प्यार है", "t4") in setOf("❤️", "🥰", "💖", "🫶"))
        assertTrue(MessageReactions.pick("bahut dukhi hu yaar", "t5") in setOf("🫂", "😢", "💙", "🥺"))
        assertTrue(MessageReactions.pick("बहुत दुख हो रहा है", "t6") in setOf("🫂", "😢", "💙", "🥺"))
        assertTrue(MessageReactions.pick("wah kya baat hai!", "t7") in setOf("😲", "🤩", "👀"))
        assertTrue(MessageReactions.pick("hahaha ye bahut funny tha", "t8") in setOf("😂", "🤣", "😄"))
        assertTrue(MessageReactions.pick("शुक्रिया भाई बहुत मदद हुई", "t9") in setOf("🙏", "❤️", "💛"))
        assertTrue(MessageReactions.pick("kaam ho gaya finally", "t10") in setOf("✅", "👍"))
        assertEquals("🤔", MessageReactions.pick("ye kaise kaam karta hai?", "t11"))
    }

    @Test
    fun `negation and uncertainty never produce wrong celebration or thumbs up`() {
        assertFalse(MessageReactions.pick("aaj match nahi jeeta", "n1") in MessageReactions.CELEBRATION_OR_LAUGH_EMOJIS)
        assertFalse(MessageReactions.pick("kaam poora nahi hua", "n2") in setOf("✅", "👍", "🎉", "🏆"))
        assertNull("Plain 'nahi' should stay silent instead of thumbs-up", MessageReactions.pick("nahi", "n3"))
        assertNull("Plain 'no' should stay silent instead of thumbs-up", MessageReactions.pick("no", "n4"))
        assertNull("Ambiguous message should stay silent", MessageReactions.pick("ok hmm dekhte hain kal", "n5"))
    }

    @Test
    fun `long message over 220 chars still reacts accurately`() {
        val longMsg = "Aaj poora din bahut kaam kiya aur bahut tension thi lekin sham ko jab result aaya " +
            "toh sab kuch badal gaya. Ghar walon se baat ki, sab log bahut zyada khush hue aur main " +
            "dil se shukriya kehna chahta hu tumhara kyunki tumne har step pe saath diya mere dost " +
            "aur ye sab mera dream tha jo finally pura hua."
        assertTrue(longMsg.length > 220)
        val emoji = MessageReactions.pick(longMsg, seed = "long1")
        assertNotNull(emoji)
    }

    @Test
    fun `muse-style haptic fires only on special warm and victory emojis`() {
        assertTrue(MessageReactions.shouldVibrateFor("❤️"))
        assertTrue(MessageReactions.shouldVibrateFor("🎉"))
        assertTrue(MessageReactions.shouldVibrateFor("🏆"))
        assertTrue(MessageReactions.shouldVibrateFor("💖"))
        assertTrue(MessageReactions.shouldVibrateFor("🥰"))
        assertFalse(MessageReactions.shouldVibrateFor("😢"))
        assertFalse(MessageReactions.shouldVibrateFor("🫂"))
        assertFalse(MessageReactions.shouldVibrateFor("🤔"))
        assertFalse(MessageReactions.shouldVibrateFor("✅"))
        assertFalse(MessageReactions.shouldVibrateFor("👍"))
        assertFalse(MessageReactions.shouldVibrateFor(null))
    }
}
