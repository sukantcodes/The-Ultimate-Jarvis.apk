package com.jarvis.assistant.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerSwipeTest {
    @Test fun opensOnlyFromTheLeftStripAndAwayFromOtherControls() {
        assertTrue(DrawerSwipe.mayStart(60f, 1f, onDock = false, childScrolls = false))
        assertFalse(DrawerSwipe.mayStart(200f, 1f, onDock = false, childScrolls = false))
        assertFalse(DrawerSwipe.mayStart(20f, 1f, onDock = true, childScrolls = false))
        assertFalse(DrawerSwipe.mayStart(20f, 1f, onDock = false, childScrolls = true))
    }

    @Test fun ignoresShortOrDiagonalMovement() {
        assertTrue(DrawerSwipe.isHorizontal(100f, 10f, 1f))
        assertFalse(DrawerSwipe.isHorizontal(30f, 0f, 1f))
        assertFalse(DrawerSwipe.isHorizontal(100f, 90f, 1f))
    }
}
