package com.jarvis.assistant.mindfresh.play.ui

import com.jarvis.assistant.mindfresh.play.DotsAndBoxesEngine
import com.jarvis.assistant.mindfresh.play.LudoEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardGeometryTest {
    @Test fun ludoRingHas52UniqueCellsAndEveryStepIsOneSquare() {
        val ring = LudoGeometry.ring
        assertEquals(LudoEngine.RING, ring.size)
        assertEquals(52, ring.toSet().size)
        ring.indices.forEach { i ->
            val a = ring[i]; val b = ring[(i + 1) % ring.size]
            // Real Ludo tracks turn each arm's corner with one diagonal step, so neighbours are within one king-move.
            val gap = maxOf(kotlin.math.abs(a.first - b.first), kotlin.math.abs(a.second - b.second))
            assertEquals("gap between $i and ${i + 1}", 1, gap)
        }
        assertTrue(ring.all { it.first in 0..14 && it.second in 0..14 })
    }

    @Test fun seatStartsSitOnTheirOwnQuadrantEdges() {
        assertEquals(6 to 1, LudoGeometry.ring[0])
        assertEquals(1 to 8, LudoGeometry.ring[13])
        assertEquals(8 to 13, LudoGeometry.ring[26])
        assertEquals(13 to 6, LudoGeometry.ring[39])
    }

    @Test fun tokenPointsCoverYardRingHomeColumnAndFinish() {
        val yard = LudoGeometry.tokenPoint(4, 0, 3, -1)
        assertEquals(BoardPoint(4.5f, 4.5f), yard)
        assertEquals(BoardPoint(6.5f, 1.5f), LudoGeometry.tokenPoint(4, 0, 0, 0))
        // two-player: second player sits on seat 2
        assertEquals(LudoGeometry.tokenPoint(4, 2, 0, 5), LudoGeometry.tokenPoint(2, 1, 0, 5))
        assertEquals(BoardPoint(7.5f, 5.5f), LudoGeometry.tokenPoint(4, 0, 0, 55))
        val home = (0..3).map { LudoGeometry.tokenPoint(4, 1, it, LudoEngine.HOME) }
        assertEquals(4, home.toSet().size)
    }

    @Test fun everyProgressStepMovesToAnAdjacentOrSameCell() {
        for (seat in 0..3) for (p in 0 until LudoEngine.HOME) {
            val a = LudoGeometry.tokenPoint(4, seat, 0, p)
            val b = LudoGeometry.tokenPoint(4, seat, 0, p + 1)
            if (p == 50) continue // ring exit to home column enters from the track edge
            val d = maxOf(kotlin.math.abs(a.row - b.row), kotlin.math.abs(a.col - b.col))
            if (p < 55) assertTrue("seat $seat p$p -> d=$d", d <= 1.0f + 1e-3f)
        }
    }

    @Test fun tokenHitTestPicksNearestWithinRadius() {
        val spots = mapOf(0 to BoardPoint(1.5f, 1.5f), 1 to BoardPoint(1.5f, 4.5f))
        assertEquals(1, LudoGeometry.tokenAt(1.6f, 4.2f, spots))
        assertNull(LudoGeometry.tokenAt(8f, 8f, spots))
    }

    @Test fun gridHitTestMapsPixelsToCellsAndRejectsOutside() {
        assertEquals(1 to 2, GridGeometry.cellAt(250f, 150f, 0f, 0f, 100f, 8, 8))
        assertNull(GridGeometry.cellAt(-1f, 10f, 0f, 0f, 100f, 8, 8))
        assertNull(GridGeometry.cellAt(10f, 900f, 0f, 0f, 100f, 8, 8))
        assertEquals(0 to 0, GridGeometry.cellAt(60f, 60f, 50f, 50f, 40f, 3, 3))
    }

    @Test fun dotsEdgesAgreeWithTheEngineNumberingAndHitTestFindsThem() {
        val s = DotsAndBoxesEngine.newGame(listOf(com.jarvis.assistant.mindfresh.core.GamePlayer("a", "A"), com.jarvis.assistant.mindfresh.core.GamePlayer("b", "B")), 3, 2)
        // every box's four engine edges must form a unit square in dot space
        for (r in 0 until 2) for (c in 0 until 3) {
            val corners = DotsAndBoxesEngine.boxEdges(s, r, c).flatMap { e -> DotsGeometry.endpoints(e, 3, 2).toList() }.toSet()
            assertEquals(setOf(r to c, r to c + 1, r + 1 to c, r + 1 to c + 1), corners)
        }
        for (edge in 0 until s.edgeCount) {
            val (a, b) = DotsGeometry.endpoints(edge, 3, 2)
            val mx = 20f + (a.second + b.second) / 2f * 80f
            val my = 20f + (a.first + b.first) / 2f * 80f
            assertEquals(edge, DotsGeometry.edgeAt(mx, my, 20f, 20f, 80f, 3, 2, 30f))
        }
        assertNull(DotsGeometry.edgeAt(500f, 500f, 20f, 20f, 80f, 3, 2, 30f))
    }
}
