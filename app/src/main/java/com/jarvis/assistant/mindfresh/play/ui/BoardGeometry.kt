package com.jarvis.assistant.mindfresh.play.ui

import com.jarvis.assistant.mindfresh.play.LudoEngine

/** A point in board space; row/col are in cell units, with cell centres at +0.5. */
data class BoardPoint(val row: Float, val col: Float)

/** Pure geometry for the 15x15 Ludo board, kept free of Android types so it can be unit tested. */
object LudoGeometry {
    const val GRID = 15

    /** The 52 shared-track squares in play order, as (row, col). Square 0 is seat 0's start. */
    val ring: List<Pair<Int, Int>> = buildList {
        for (c in 1..5) add(6 to c)
        for (r in 5 downTo 0) add(r to 6)
        add(0 to 7); add(0 to 8)
        for (r in 1..5) add(r to 8)
        for (c in 9..14) add(6 to c)
        add(7 to 14); add(8 to 14)
        for (c in 13 downTo 9) add(8 to c)
        for (r in 9..14) add(r to 8)
        add(14 to 7); add(14 to 6)
        for (r in 13 downTo 9) add(r to 6)
        for (c in 5 downTo 0) add(8 to c)
        add(7 to 0); add(6 to 0)
    }

    /** Home-column cells (progress 51..55) for each seat, towards the centre. */
    private fun homeColumn(seat: Int): List<Pair<Int, Int>> = when (seat) {
        0 -> (1..5).map { 7 to it }
        1 -> (1..5).map { it to 7 }
        2 -> (13 downTo 9).map { 7 to it }
        else -> (13 downTo 9).map { it to 7 }
    }

    private fun yardSpots(seat: Int): List<BoardPoint> {
        val r0 = if (seat == 0 || seat == 1) 1.5f else 10.5f
        val c0 = if (seat == 0 || seat == 3) 1.5f else 10.5f
        return listOf(BoardPoint(r0, c0), BoardPoint(r0, c0 + 3f), BoardPoint(r0 + 3f, c0), BoardPoint(r0 + 3f, c0 + 3f))
    }

    /** Centre of a token for [progress] (-1 yard, 0..50 ring, 51..55 home column, 56 home). */
    fun tokenPoint(playerCount: Int, playerIndex: Int, tokenIndex: Int, progress: Int): BoardPoint {
        val seat = LudoEngine.seatOf(playerCount, playerIndex)
        return when {
            progress < 0 -> yardSpots(seat)[tokenIndex]
            progress <= 50 -> ring[(seat * 13 + progress) % LudoEngine.RING].let { BoardPoint(it.first + 0.5f, it.second + 0.5f) }
            progress < LudoEngine.HOME -> homeColumn(seat)[progress - 51].let { BoardPoint(it.first + 0.5f, it.second + 0.5f) }
            else -> {
                val dr = listOf(-0.6f, -0.6f, 0.6f, 0.6f)[tokenIndex]
                val dc = listOf(-0.6f, 0.6f, -0.6f, 0.6f)[tokenIndex]
                BoardPoint(7.5f + dr, 7.5f + dc)
            }
        }
    }

    fun seatRingStart(seat: Int): Int = seat * 13

    /** Token under a touch at board-space ([row], [col]) among [candidates] (token index to point), within [radius]. */
    fun tokenAt(row: Float, col: Float, candidates: Map<Int, BoardPoint>, radius: Float = 0.7f): Int? =
        candidates.entries
            .map { (token, p) -> token to (p.row - row) * (p.row - row) + (p.col - col) * (p.col - col) }
            .filter { it.second <= radius * radius }
            .minByOrNull { it.second }?.first
}

/** Square-grid hit testing shared by every cell-based board. */
object GridGeometry {
    /** Cell ([row], [col]) containing pixel (x, y) on an n-by-m grid, or null outside. */
    fun cellAt(x: Float, y: Float, originX: Float, originY: Float, cell: Float, rows: Int, cols: Int): Pair<Int, Int>? {
        if (cell <= 0f) return null
        val c = Math.floor(((x - originX) / cell).toDouble()).toInt()
        val r = Math.floor(((y - originY) / cell).toDouble()).toInt()
        return if (r in 0 until rows && c in 0 until cols) r to c else null
    }
}

/** Dots-and-Boxes edge geometry. Edge numbering matches [com.jarvis.assistant.mindfresh.play.DotsAndBoxesEngine]. */
object DotsGeometry {
    /** Dot coordinates (row, col) of both ends of [edge]. */
    fun endpoints(edge: Int, boxCols: Int, boxRows: Int): Pair<Pair<Int, Int>, Pair<Int, Int>> {
        val horizontalCount = (boxRows + 1) * boxCols
        return if (edge < horizontalCount) {
            val r = edge / boxCols
            val c = edge % boxCols
            (r to c) to (r to c + 1)
        } else {
            val e = edge - horizontalCount
            val r = e / (boxCols + 1)
            val c = e % (boxCols + 1)
            (r to c) to (r + 1 to c)
        }
    }

    /** The nearest edge to pixel (x, y) within [tolerance] pixels, or null. Dots sit [spacing] pixels apart from ([originX], [originY]). */
    fun edgeAt(x: Float, y: Float, originX: Float, originY: Float, spacing: Float, boxCols: Int, boxRows: Int, tolerance: Float): Int? {
        val edgeTotal = (boxRows + 1) * boxCols + boxRows * (boxCols + 1)
        var best: Int? = null
        var bestDistance = tolerance
        for (edge in 0 until edgeTotal) {
            val (a, b) = endpoints(edge, boxCols, boxRows)
            val ax = originX + a.second * spacing; val ay = originY + a.first * spacing
            val bx = originX + b.second * spacing; val by = originY + b.first * spacing
            val d = distanceToSegment(x, y, ax, ay, bx, by)
            if (d < bestDistance) { bestDistance = d; best = edge }
        }
        return best
    }

    private fun distanceToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        val cx = ax + t * dx; val cy = ay + t * dy
        return Math.sqrt(((px - cx) * (px - cx) + (py - cy) * (py - cy)).toDouble()).toFloat()
    }
}

/** Pure motion maths for board animations (no Android types, so it is unit tested on the JVM). */
object Motion {
    /** Smooth start and stop. */
    fun ease(t: Float): Float { val x = t.coerceIn(0f, 1f); return x * x * (3f - 2f * x) }

    /** Height of a hop at fraction [t] (0 at both ends, 1 in the middle). */
    fun lift(t: Float): Float = kotlin.math.sin(Math.PI * t.coerceIn(0f, 1f)).toFloat()

    fun squarePoint(index: Int): BoardPoint = BoardPoint(index / 8 + 0.5f, index % 8 + 0.5f)

    /** The point at fraction [t] along [points], moving at constant speed from the first to the last. */
    fun along(points: List<BoardPoint>, t: Float): BoardPoint {
        if (points.isEmpty()) return BoardPoint(0f, 0f)
        if (points.size == 1) return points[0]
        val x = t.coerceIn(0f, 1f)
        val lengths = (1 until points.size).map { i -> dist(points[i - 1], points[i]) }
        val total = lengths.sum()
        if (total <= 0f) return points.last()
        var walk = x * total
        for (i in lengths.indices) {
            if (walk <= lengths[i] || i == lengths.lastIndex) {
                val f = if (lengths[i] <= 0f) 1f else (walk / lengths[i]).coerceIn(0f, 1f)
                val a = points[i]; val b = points[i + 1]
                return BoardPoint(a.row + (b.row - a.row) * f, a.col + (b.col - a.col) * f)
            }
            walk -= lengths[i]
        }
        return points.last()
    }

    private fun dist(a: BoardPoint, b: BoardPoint): Float {
        val dr = a.row - b.row; val dc = a.col - b.col
        return kotlin.math.sqrt(dr * dr + dc * dc)
    }

    /** The squares a chess or draughts piece glides over: the squares of its move, or just from-to. */
    fun squarePath(squares: List<Int>): List<BoardPoint> = squares.map { squarePoint(it) }

    /** Where a Ludo token passes when it goes from progress [from] to [to]: one stop per square, or a straight flight to or from the yard. */
    fun ludoPath(playerCount: Int, playerIndex: Int, token: Int, from: Int, to: Int): List<BoardPoint> {
        fun at(p: Int) = LudoGeometry.tokenPoint(playerCount, playerIndex, token, p)
        return when {
            to < 0 -> listOf(at(from), at(to))
            from < 0 -> listOf(at(from), at(0))
            to > from -> (from..to).map { at(it) }
            else -> listOf(at(from), at(to))
        }
    }

    /** Number of squares a Ludo hop crosses, used to scale its duration. */
    fun ludoSteps(from: Int, to: Int): Int = if (to < 0 || from < 0 || to <= from) 1 else to - from

    /** The face shown while a die tumbles: changing every 70 ms, and settling on [finalValue] when [elapsedMs] passes [tumbleMs]. */
    fun dieFace(elapsedMs: Long, finalValue: Int, tumbleMs: Long): Int {
        if (elapsedMs >= tumbleMs) return finalValue
        val face = (((elapsedMs / 70L) * 37L + finalValue * 11L) % 6L).toInt() + 1
        return if (face == finalValue) face % 6 + 1 else face
    }
}
