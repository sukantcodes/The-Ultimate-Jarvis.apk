package com.jarvis.assistant.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Going back used to flash black: the screen underneath was animated (drifting, shrinking, dimmed to 45%) so the black behind the
 * windows showed through. The screen underneath must stay still and fully opaque; only the screen on top moves.
 */
class ScreenTransitionsNoBlackTest {
    private fun anim(name: String): String {
        val f = listOf("src/main/res/anim/$name.xml", "app/src/main/res/anim/$name.xml").map(::File).first { it.exists() }
        return f.readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
    }

    @Test fun theScreenUnderneathNeverMovesShrinksOrDims() {
        for (name in listOf("jarvis_close_enter", "jarvis_open_exit")) {
            val x = anim(name)
            assertFalse("$name must not slide", x.contains("<translate"))
            assertFalse("$name must not shrink", x.contains("<scale"))
            assertTrue("$name stays fully opaque", x.contains("fromAlpha=\"1.0\"") && x.contains("toAlpha=\"1.0\""))
        }
    }
}
