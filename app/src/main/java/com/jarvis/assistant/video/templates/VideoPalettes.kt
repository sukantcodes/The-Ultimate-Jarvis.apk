package com.jarvis.assistant.video.templates

import android.graphics.Color

/**
 * Exact approved color palettes and Marco Neon Glow phrase color cycle from the visual specification.
 * No off-palette random colors or generic purple-blue gradients are permitted.
 */
data class VideoPalette(
    val id: String,
    val displayName: String,
    val backgroundColor: Int,
    val textColor: Int,
    val accentColor: Int,
    val isLightBackground: Boolean
) {
    /** High-contrast ink color suitable for drawing text on top of [accentColor]. */
    val onAccentTextColor: Int
        get() {
            val lum = (0.299 * Color.red(accentColor) +
                0.587 * Color.green(accentColor) +
                0.114 * Color.blue(accentColor)) / 255.0
            return if (lum > 0.56) 0xFF101014.toInt() else 0xFFFFFFFF.toInt()
        }

    /** Dark pill fill used for previously spoken inactive pills in Pill Stack. */
    val inactivePillFillColor: Int
        get() = if (isLightBackground) 0xFF1B274A.toInt() else 0xFF1B1C24.toInt()
}

object VideoPalettes {

    val MIDNIGHT_GOLD = VideoPalette(
        id = "midnight_gold",
        displayName = "Midnight Gold",
        backgroundColor = 0xFF101014.toInt(),
        textColor = 0xFFFFFFFF.toInt(),
        accentColor = 0xFFF3BF4C.toInt(),
        isLightBackground = false
    )

    val OCEAN_DEEP = VideoPalette(
        id = "ocean_deep",
        displayName = "Ocean Deep",
        backgroundColor = 0xFF0B1D2A.toInt(),
        textColor = 0xFFFFFFFF.toInt(),
        accentColor = 0xFF4CC3E8.toInt(),
        isLightBackground = false
    )

    val VELVET_ROOM = VideoPalette(
        id = "velvet_room",
        displayName = "Velvet Room",
        backgroundColor = 0xFF2C2830.toInt(),
        textColor = 0xFFF5EFE6.toInt(),
        accentColor = 0xFFF3BF4C.toInt(),
        isLightBackground = false
    )

    val FRESH_PAPER = VideoPalette(
        id = "fresh_paper",
        displayName = "Fresh Paper",
        backgroundColor = 0xFFF3EADB.toInt(),
        textColor = 0xFF1B274A.toInt(),
        accentColor = 0xFFFF7E50.toInt(),
        isLightBackground = true
    )

    val ALL: List<VideoPalette> = listOf(MIDNIGHT_GOLD, OCEAN_DEEP, VELVET_ROOM, FRESH_PAPER)

    /** Exact Template 1 "MARCO NEON GLOW" phrase color cycle: gold -> cyan -> green, red for final impact line. */
    object MarcoNeonColors {
        const val GOLD: Int = 0xFFFFD21F.toInt()
        const val CYAN: Int = 0xFF4CC3E8.toInt()
        const val GREEN: Int = 0xFF6DEE50.toInt()
        const val FINAL_RED: Int = 0xFFFF1E2D.toInt()

        val CYCLE: List<Int> = listOf(GOLD, CYAN, GREEN)

        fun colorForPhrase(phraseIndex: Int, totalPhrases: Int): Int {
            if (totalPhrases <= 1) return GOLD
            if (phraseIndex == totalPhrases - 1) return FINAL_RED
            return CYCLE[phraseIndex % CYCLE.size]
        }
    }

    fun resolve(nameOrId: String?): VideoPalette {
        val norm = nameOrId?.trim()?.lowercase()?.replace(' ', '_').orEmpty()
        return ALL.firstOrNull {
            it.id == norm || it.displayName.lowercase().replace(' ', '_') == norm
        } ?: MIDNIGHT_GOLD
    }
}
