package com.jarvis.assistant.mindfresh.play.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTest {
    private val eps = 0.001f

    @Test fun easeStartsAndEndsAtRestAndIsMonotonic() {
        assertEquals(0f, Motion.ease(0f), eps)
        assertEquals(1f, Motion.ease(1f), eps)
        assertEquals(0.5f, Motion.ease(0.5f), eps)
        var last = -1f
        for (i in 0..20) { val v = Motion.ease(i / 20f); assertTrue(v >= last); last = v }
    }

    @Test fun liftIsZeroAtBothEndsAndPeaksInTheMiddle() {
        assertEquals(0f, Motion.lift(0f), eps)
        assertEquals(0f, Motion.lift(1f), eps)
        assertEquals(1f, Motion.lift(0.5f), eps)
    }

    @Test fun alongWalksAPolylineAtConstantSpeed() {
        val pts = listOf(BoardPoint(0f, 0f), BoardPoint(0f, 2f), BoardPoint(2f, 2f))
        assertEquals(0f, Motion.along(pts, 0f).col, eps)
        val mid = Motion.along(pts, 0.5f)
        assertEquals(0f, mid.row, eps); assertEquals(2f, mid.col, eps)
        val end = Motion.along(pts, 1f)
        assertEquals(2f, end.row, eps); assertEquals(2f, end.col, eps)
        val quarter = Motion.along(pts, 0.25f)
        assertEquals(1f, quarter.col, eps)
    }

    @Test fun alongHandlesDegenerateInput() {
        assertEquals(BoardPoint(0f, 0f), Motion.along(emptyList(), 0.5f))
        assertEquals(BoardPoint(3f, 4f), Motion.along(listOf(BoardPoint(3f, 4f)), 0.7f))
        val same = Motion.along(listOf(BoardPoint(1f, 1f), BoardPoint(1f, 1f)), 0.5f)
        assertEquals(1f, same.row, eps)
    }

    @Test fun squarePointIsTheCentreOfTheSquare() {
        val p = Motion.squarePoint(8 * 6 + 4)
        assertEquals(6.5f, p.row, eps); assertEquals(4.5f, p.col, eps)
    }

    @Test fun ludoPathStopsOnEverySquareOfAForwardMove() {
        val path = Motion.ludoPath(4, 0, 0, 10, 14)
        assertEquals(5, path.size)
        assertEquals(LudoGeometry.tokenPoint(4, 0, 0, 10), path.first())
        assertEquals(LudoGeometry.tokenPoint(4, 0, 0, 14), path.last())
        assertEquals(4, Motion.ludoSteps(10, 14))
    }

    @Test fun ludoTokenLeavingTheYardGoesToItsStartSquare() {
        val path = Motion.ludoPath(4, 1, 2, -1, 0)
        assertEquals(2, path.size)
        assertEquals(LudoGeometry.tokenPoint(4, 1, 2, -1), path.first())
        assertEquals(LudoGeometry.tokenPoint(4, 1, 2, 0), path.last())
    }

    @Test fun aCapturedLudoTokenFliesStraightBackToItsYard() {
        val path = Motion.ludoPath(4, 2, 1, 23, -1)
        assertEquals(2, path.size)
        assertEquals(LudoGeometry.tokenPoint(4, 2, 1, -1), path.last())
        assertEquals(1, Motion.ludoSteps(23, -1))
    }

    @Test fun dieTumblesThroughFacesAndSettlesOnTheRealValue() {
        for (value in 1..6) {
            assertEquals(value, Motion.dieFace(700, value, 650))
            for (ms in 0L until 650L step 35L) {
                val f = Motion.dieFace(ms, value, 650)
                assertTrue(f in 1..6)
                assertTrue("tumble must never show the final value early", f != value)
            }
        }
        val seen = (0L until 650L step 70L).map { Motion.dieFace(it, 3, 650) }.toSet()
        assertTrue(seen.size > 2)
    }
}
