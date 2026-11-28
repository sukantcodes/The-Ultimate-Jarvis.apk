package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Color
import android.view.ContextThemeWrapper
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import com.jarvis.assistant.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatThemeColorsTest {

    @Test
    fun onColor_always_meets_wcag_contrast_across_light_and_dark_accents() {
        val samples = listOf(
            Color.rgb(255, 255, 255),
            Color.rgb(15, 23, 42),
            Color.rgb(47, 107, 255),
            Color.rgb(127, 212, 255),
            Color.rgb(255, 106, 61),
            Color.rgb(255, 77, 94),
            Color.rgb(250, 204, 21),
            Color.rgb(74, 222, 128)
        )
        for (bg in samples) {
            val fg = ChatThemeColors.onColor(bg)
            val contrast = ColorUtils.calculateContrast(fg, bg)
            assertTrue("Expected >= 4.5 contrast for bg=$bg, got $contrast", contrast >= 4.5)
        }
    }

    @Test
    fun readableInkOverTint_maintains_high_contrast_on_translucent_user_bubbles() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val themes = listOf(
            R.style.Theme_JarvisAssistant_Light,
            R.style.Theme_JarvisAssistant_Dark,
            R.style.Theme_JarvisAssistant_Sunset,
            R.style.Theme_JarvisAssistant_Red,
            R.style.Theme_JarvisAssistant_Crystal
        )
        val backdrops = listOf(Color.rgb(238, 242, 249), Color.rgb(7, 9, 20))
        val tints = listOf(Color.rgb(47, 107, 255), Color.rgb(127, 212, 255), Color.rgb(255, 106, 61))
        for (style in themes) {
            val themed = ContextThemeWrapper(app, style)
            for (backdrop in backdrops) {
                for (tint in tints) {
                    val ink = ChatThemeColors.readableInkOverTint(themed, tint, 0.52f, backdrop)
                    val composited = ColorUtils.blendARGB(backdrop, tint, 0.52f)
                    val contrast = ColorUtils.calculateContrast(ColorUtils.setAlphaComponent(ink, 255), composited)
                    assertTrue("Expected >= 4.5 contrast on style=$style, got $contrast", contrast >= 4.5)
                }
            }
        }
    }

    @Test
    fun all_builtin_themes_resolve_semantic_chat_tokens() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val themes = listOf(
            R.style.Theme_JarvisAssistant_Light,
            R.style.Theme_JarvisAssistant_Dark,
            R.style.Theme_JarvisAssistant_Sunset,
            R.style.Theme_JarvisAssistant_Red,
            R.style.Theme_JarvisAssistant_Crystal
        )
        for (style in themes) {
            val themed = ContextThemeWrapper(app, style)
            val sentinel = 0x12345678
            assertTrue(ChatThemeColors.attr(themed, R.attr.themeTextPrimary, sentinel) != sentinel)
            assertTrue(ChatThemeColors.attr(themed, R.attr.themeTextSecondary, sentinel) != sentinel)
            assertTrue(ChatThemeColors.attr(themed, R.attr.themeTextMuted, sentinel) != sentinel)
            assertTrue(ChatThemeColors.attr(themed, R.attr.themeSuccess, sentinel) != sentinel)
            assertTrue(ChatThemeColors.attr(themed, R.attr.themeWarning, sentinel) != sentinel)
            assertTrue(ChatThemeColors.attr(themed, R.attr.themeError, sentinel) != sentinel)
            assertTrue(ChatThemeColors.attr(themed, R.attr.themeCardBorder, sentinel) != sentinel)
        }
    }

    @Test
    fun syntax_highlighter_themed_palette_preserves_code_text() {
        val app = ContextThemeWrapper(ApplicationProvider.getApplicationContext(), R.style.Theme_JarvisAssistant_Dark)
        val palette = CodeSyntaxHighlighter.themePalette(app)
        val snippet = "fun greet(name: String) {\n    println(\"Hello \$name\")\n}"
        val highlighted = CodeSyntaxHighlighter.highlight(snippet, "kotlin", palette)
        assertEquals(snippet, highlighted.toString())
    }
}
