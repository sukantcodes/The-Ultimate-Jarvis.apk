package com.jarvis.assistant.mindfresh.play.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.jarvis.assistant.mindfresh.core.GameStatus
import com.jarvis.assistant.mindfresh.core.TicTacToeState
import com.jarvis.assistant.mindfresh.play.CheckersState
import com.jarvis.assistant.mindfresh.play.ChessPiece
import com.jarvis.assistant.mindfresh.play.ChessState
import com.jarvis.assistant.mindfresh.play.ConnectFourEngine
import com.jarvis.assistant.mindfresh.play.ConnectFourState
import com.jarvis.assistant.mindfresh.play.DotsAndBoxesState
import com.jarvis.assistant.mindfresh.play.GameSession
import com.jarvis.assistant.mindfresh.play.LudoEngine
import com.jarvis.assistant.mindfresh.play.LudoState
import com.jarvis.assistant.mindfresh.play.MemoryMatchState
import com.jarvis.assistant.mindfresh.play.ReversiState
import com.jarvis.assistant.mindfresh.play.SnakeDirection
import com.jarvis.assistant.mindfresh.play.SnakeState

/**
 * One custom view draws every MindFresh board with bevelled 2D styling. It owns no rules: it renders whatever
 * session state it is given and reports taps/swipes upward. Only the changed cell is animated, so idle boards cost nothing.
 */
class BoardView(context: Context) : View(context) {
    var palette: PlayPalette = PlayPalette(context)
    var onTap: ((BoardTap) -> Unit)? = null
    var onSwipe: ((SnakeDirection) -> Unit)? = null

    private var session: GameSession<*, *>? = null
    private var overlay = BoardOverlay()
    private var popCell = -1
    private var lastCount = -1
    private var pop = 1f
    private var previousTtt: List<String?>? = null
    private val popAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 240L
        interpolator = DecelerateInterpolator()
        addUpdateListener { pop = it.animatedValue as Float; invalidate() }
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private val rect = RectF()
    private val tmp = RectF()
    private var board = RectF()
    private var cell = 0f
    private var downX = 0f
    private var downY = 0f
    private val density = resources.displayMetrics.density

    fun show(newSession: GameSession<*, *>?, newOverlay: BoardOverlay = BoardOverlay()) {
        val changedGame = session?.game?.id != newSession?.game?.id
        session = newSession
        overlay = newOverlay
        if (changedGame) { previousTtt = null; popCell = -1; lastCount = -1 }
        detectChange(newSession)
        invalidate()
    }

    private fun detectChange(s: GameSession<*, *>?) {
        val st = s?.state ?: return
        val changed: Int = when (st) {
            is TicTacToeState -> {
                val prev = previousTtt
                previousTtt = st.cells
                if (prev == null) -1 else st.cells.indices.firstOrNull { prev[it] != st.cells[it] } ?: -1
            }
            is ConnectFourState -> st.lastCell ?: -1
            is ReversiState -> st.lastCell ?: -1
            is ChessState -> st.lastMove?.to ?: -1
            is CheckersState -> st.lastMove?.to ?: -1
            else -> -1
        }
        val count = s.moveCount
        val advanced = count != lastCount
        lastCount = count
        if (changed >= 0 && advanced) {
            popCell = changed
            popAnimator.cancel()
            popAnimator.start()
        }
    }

    override fun onDetachedFromWindow() {
        popAnimator.cancel()
        super.onDetachedFromWindow()
    }

    // ---- sizing -------------------------------------------------------------------------------------------------

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val hSize = MeasureSpec.getSize(heightMeasureSpec)
        val wanted = (w * aspect()).toInt()
        val h = if (hMode == MeasureSpec.UNSPECIFIED) wanted else minOf(wanted, hSize)
        setMeasuredDimension(w, h)
    }

    /** Height / width of the board for the current game. */
    private fun aspect(): Float = when (session?.game?.id) {
        "connect_four" -> 6f / 7f + 0.12f
        "snake" -> 16f / 12f
        "dots_and_boxes" -> {
            val s = session?.state as? DotsAndBoxesState
            if (s == null) 1f else (s.boxRows + 0.8f) / (s.boxCols + 0.8f)
        }
        "memory_match" -> {
            val s = session?.state as? MemoryMatchState
            if (s == null) 1f else memoryRows(s).toFloat() / memoryCols(s)
        }
        else -> 1f
    }

    private fun memoryCols(s: MemoryMatchState) = BoardInput.memoryColumns(s.faces.size)
    private fun memoryRows(s: MemoryMatchState) = (s.faces.size + memoryCols(s) - 1) / memoryCols(s)

    private fun fit(cols: Float, rows: Float, margin: Float = 6f * density): RectF {
        val availW = width - 2 * margin
        val availH = height - 2 * margin
        val unit = minOf(availW / cols, availH / rows)
        val w = unit * cols
        val h = unit * rows
        cell = unit
        board = RectF((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        return board
    }

    // ---- drawing helpers ----------------------------------------------------------------------------------------

    private fun bevel(c: Canvas, r: RectF, radius: Float, base: Int, raised: Boolean = true) {
        val hi = palette.lighten(base, if (raised) 0.22f else 0.05f)
        val lo = palette.darken(base, if (raised) 0.25f else 0.35f)
        fill.shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(hi, base, lo), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, radius, radius, fill)
        fill.shader = null
        line.strokeWidth = 1.2f * density
        line.color = palette.alpha(palette.darken(base, 0.55f), 200)
        c.drawRoundRect(r, radius, radius, line)
        if (raised) {
            line.color = palette.alpha(Color.WHITE, 70)
            val inset = 1.6f * density
            c.drawLine(r.left + radius, r.top + inset, r.right - radius, r.top + inset, line)
            c.drawLine(r.left + inset, r.top + radius, r.left + inset, r.bottom - radius, line)
        }
    }

    private fun disc(c: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        fill.shader = RadialGradient(cx - radius * 0.3f, cy - radius * 0.35f, radius * 1.4f,
            intArrayOf(palette.lighten(color, 0.45f), color, palette.darken(color, 0.35f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, radius, fill)
        fill.shader = null
        line.strokeWidth = 1.1f * density
        line.color = palette.alpha(palette.darken(color, 0.6f), 190)
        c.drawCircle(cx, cy, radius, line)
    }

    private fun centeredText(c: Canvas, text: String, cx: Float, cy: Float, size: Float, color: Int) {
        label.textSize = size
        label.color = color
        c.drawText(text, cx, cy - (label.descent() + label.ascent()) / 2f, label)
    }

    private fun scaleFor(index: Int): Float = if (index == popCell) 0.6f + 0.4f * pop else 1f

    private fun cellRect(row: Int, col: Int, inset: Float = 0f): RectF {
        tmp.set(board.left + col * cell + inset, board.top + row * cell + inset, board.left + (col + 1) * cell - inset, board.top + (row + 1) * cell - inset)
        return tmp
    }

    private fun ring(c: Canvas, cx: Float, cy: Float, radius: Float, color: Int, widthDp: Float = 2.4f) {
        line.strokeWidth = widthDp * density
        line.color = color
        c.drawCircle(cx, cy, radius, line)
    }

    // ---- drawing ------------------------------------------------------------------------------------------------

    override fun onDraw(canvas: Canvas) {
        val s = session ?: return
        when (val st = s.state) {
            is TicTacToeState -> drawTicTacToe(canvas, st)
            is ConnectFourState -> drawConnectFour(canvas, st)
            is ReversiState -> drawReversi(canvas, st)
            is CheckersState -> drawCheckers(canvas, st)
            is ChessState -> drawChess(canvas, st)
            is DotsAndBoxesState -> drawDots(canvas, st)
            is MemoryMatchState -> drawMemory(canvas, st)
            is SnakeState -> drawSnake(canvas, st)
            is LudoState -> drawLudo(canvas, st)
        }
    }

    private fun drawTicTacToe(c: Canvas, st: TicTacToeState) {
        fit(3f, 3f)
        bevel(c, board, 14f * density, palette.frame)
        for (r in 0..2) for (col in 0..2) {
            val i = r * 3 + col
            val cr = cellRect(r, col, 5f * density)
            bevel(c, cr, 10f * density, if (overlay.hintTo == i) palette.blend(palette.boardDark, palette.success, 0.55f) else palette.boardDark, raised = st.cells[i] == null)
            val mark = st.cells[i] ?: continue
            val k = scaleFor(i)
            val cx = cr.centerX(); val cy = cr.centerY(); val half = cr.width() * 0.28f * k
            line.strokeWidth = 8f * density * k
            if (mark == "X") {
                line.color = palette.player(0, 2)
                c.drawLine(cx - half, cy - half, cx + half, cy + half, line)
                c.drawLine(cx + half, cy - half, cx - half, cy + half, line)
            } else {
                line.color = palette.player(1, 2)
                c.drawCircle(cx, cy, half * 1.1f, line)
            }
        }
    }

    private fun drawConnectFour(c: Canvas, st: ConnectFourState) {
        val cols = ConnectFourEngine.COLS; val rows = ConnectFourEngine.ROWS
        fit(cols.toFloat(), rows + 0.6f)
        tmp.set(board.left, board.top + cell * 0.6f, board.right, board.bottom)
        val panel = RectF(tmp)
        bevel(c, panel, 16f * density, palette.blend(palette.accent, palette.bg, 0.45f))
        val hintCol = overlay.hintTo
        for (r in 0 until rows) for (col in 0 until cols) {
            val cx = board.left + (col + 0.5f) * cell
            val cy = board.top + (r + 1.1f) * cell
            val index = r * cols + col
            val slot = st.cells[index]
            fill.color = palette.darken(palette.bg, 0.3f)
            c.drawCircle(cx, cy, cell * 0.40f, fill)
            if (slot != 0) {
                val k = scaleFor(index)
                disc(c, cx, cy, cell * 0.38f * k, palette.player(slot - 1, 2))
                if (index in st.winningCells) ring(c, cx, cy, cell * 0.43f, Color.WHITE)
            }
        }
        if (hintCol != null) {
            val cx = board.left + (hintCol + 0.5f) * cell
            line.strokeWidth = 3f * density
            line.color = palette.success
            c.drawLine(cx, board.top + cell * 0.1f, cx, board.top + cell * 0.45f, line)
            c.drawLine(cx - cell * 0.12f, board.top + cell * 0.33f, cx, board.top + cell * 0.46f, line)
            c.drawLine(cx + cell * 0.12f, board.top + cell * 0.33f, cx, board.top + cell * 0.46f, line)
        }
    }

    private fun drawSquares(c: Canvas, n: Int) {
        fit(n.toFloat(), n.toFloat())
        bevel(c, board, 10f * density, palette.frame)
        for (r in 0 until n) for (col in 0 until n) {
            fill.color = if ((r + col) % 2 == 0) palette.boardLight else palette.boardDark
            c.drawRect(cellRect(r, col), fill)
        }
    }

    private fun marker(c: Canvas, row: Int, col: Int, capture: Boolean) {
        val cx = board.left + (col + 0.5f) * cell
        val cy = board.top + (row + 0.5f) * cell
        if (capture) ring(c, cx, cy, cell * 0.43f, palette.warning, 3f)
        else { fill.color = palette.alpha(palette.success, 190); c.drawCircle(cx, cy, cell * 0.13f, fill) }
    }

    private fun highlightCell(c: Canvas, row: Int, col: Int, color: Int) {
        fill.color = color
        c.drawRect(cellRect(row, col), fill)
    }

    private fun drawReversi(c: Canvas, st: ReversiState) {
        fit(8f, 8f)
        bevel(c, board, 10f * density, palette.frame)
        val felt = palette.blend(palette.card, palette.success, 0.38f)
        for (r in 0..7) for (col in 0..7) {
            fill.color = if ((r + col) % 2 == 0) felt else palette.darken(felt, 0.08f)
            c.drawRect(cellRect(r, col), fill)
        }
        for (r in 0..7) for (col in 0..7) {
            val i = r * 8 + col
            val v = st.cells[i]
            val cx = board.left + (col + 0.5f) * cell
            val cy = board.top + (r + 0.5f) * cell
            if (v != 0) disc(c, cx, cy, cell * 0.40f * scaleFor(i), if (v == 1) Color.rgb(24, 24, 28) else Color.rgb(244, 244, 240))
            else if (i in overlay.targets) { fill.color = palette.alpha(palette.warning, 170); c.drawCircle(cx, cy, cell * 0.11f, fill) }
            if (st.lastCell == i) ring(c, cx, cy, cell * 0.44f, palette.accent)
            if (overlay.hintTo == i) ring(c, cx, cy, cell * 0.44f, palette.success, 3f)
        }
    }

    private fun drawCheckers(c: Canvas, st: CheckersState) {
        drawSquares(c, 8)
        st.lastMove?.let { m ->
            highlightCell(c, m.from / 8, m.from % 8, palette.alpha(palette.accent, 60))
            highlightCell(c, m.to / 8, m.to % 8, palette.alpha(palette.accent, 90))
        }
        overlay.selected?.let { highlightCell(c, it / 8, it % 8, palette.alpha(palette.warning, 120)) }
        overlay.hintFrom?.let { highlightCell(c, it / 8, it % 8, palette.alpha(palette.success, 110)) }
        overlay.hintTo?.let { highlightCell(c, it / 8, it % 8, palette.alpha(palette.success, 110)) }
        for (i in 0..63) {
            val v = st.cells[i]
            val r = i / 8; val col = i % 8
            val cx = board.left + (col + 0.5f) * cell
            val cy = board.top + (r + 0.5f) * cell
            if (v != 0) {
                val owner = if (v <= 2) 0 else 1
                disc(c, cx, cy, cell * 0.38f * scaleFor(i), palette.player(owner, 2))
                ring(c, cx, cy, cell * 0.27f, palette.alpha(Color.WHITE, 90), 1.4f)
                if (v == 2 || v == 4) centeredText(c, "♛︎", cx, cy, cell * 0.38f, Color.WHITE)
            } else if (i in overlay.targets) marker(c, r, col, false)
        }
    }

    private val glyphs = arrayOf("♟", "♞", "♝", "♜", "♛", "♚")

    private fun drawChess(c: Canvas, st: ChessState) {
        drawSquares(c, 8)
        st.lastMove?.let { m ->
            highlightCell(c, m.from / 8, m.from % 8, palette.alpha(palette.accent, 70))
            highlightCell(c, m.to / 8, m.to % 8, palette.alpha(palette.accent, 100))
        }
        overlay.hintFrom?.let { highlightCell(c, it / 8, it % 8, palette.alpha(palette.success, 120)) }
        overlay.hintTo?.let { highlightCell(c, it / 8, it % 8, palette.alpha(palette.success, 120)) }
        overlay.selected?.let { highlightCell(c, it / 8, it % 8, palette.alpha(palette.warning, 130)) }
        if (st.inCheck) {
            val king = (if (st.nextPlayerIndex == 0) ChessPiece.KING else -ChessPiece.KING)
            val at = st.cells.indexOf(king)
            if (at >= 0) highlightCell(c, at / 8, at % 8, palette.alpha(Color.RED, 120))
        }
        for (i in 0..63) {
            val p = st.cells[i]
            val r = i / 8; val col = i % 8
            val cx = board.left + (col + 0.5f) * cell
            val cy = board.top + (r + 0.5f) * cell
            if (p != 0) {
                val size = cell * 0.78f * scaleFor(i)
                val glyph = glyphs[kotlin.math.abs(p) - 1] + "︎"
                label.textSize = size
                label.setMode(Paint.Style.STROKE, 2.2f * density)
                label.color = if (p > 0) Color.rgb(20, 20, 24) else Color.rgb(235, 235, 230)
                c.drawText(glyph, cx, cy - (label.descent() + label.ascent()) / 2f, label)
                label.setMode(Paint.Style.FILL, 0f)
                label.color = if (p > 0) Color.rgb(250, 250, 246) else Color.rgb(30, 30, 36)
                c.drawText(glyph, cx, cy - (label.descent() + label.ascent()) / 2f, label)
            }
            if (i in overlay.targets) marker(c, r, col, p != 0 || i == st.enPassantSquare && overlay.selected != null && kotlin.math.abs(st.cells[overlay.selected ?: 0]) == ChessPiece.PAWN)
        }
    }

    private fun Paint.setMode(mode: Paint.Style, width: Float) {
        this.style = mode
        if (width > 0f) this.strokeWidth = width
    }

    private fun drawDots(c: Canvas, st: DotsAndBoxesState) {
        val g = dotsGeometry(st)
        val sp = g[0]; val ox = g[1]; val oy = g[2]
        // box fills
        for (box in 0 until st.boxCols * st.boxRows) {
            val owner = st.boxOwners[box]
            if (owner < 0) continue
            val r = box / st.boxCols; val col = box % st.boxCols
            rect.set(ox + col * sp + sp * 0.08f, oy + r * sp + sp * 0.08f, ox + (col + 1) * sp - sp * 0.08f, oy + (r + 1) * sp - sp * 0.08f)
            bevel(c, rect, 8f * density, palette.alpha(palette.player(owner, st.players.size), 255), raised = false)
            centeredText(c, st.players[owner].displayName.take(1).uppercase(), rect.centerX(), rect.centerY(), sp * 0.4f, Color.WHITE)
        }
        val total = st.edgeCount
        for (edge in 0 until total) {
            val (a, b) = DotsGeometry.endpoints(edge, st.boxCols, st.boxRows)
            val drawn = edge in st.drawnEdges
            line.strokeWidth = (if (drawn) 6f else 2f) * density
            line.color = when {
                edge == overlay.hintEdge -> palette.success
                edge == st.lastEdge -> palette.accent
                drawn -> palette.text
                else -> palette.alpha(palette.textSecondary, 70)
            }
            c.drawLine(ox + a.second * sp, oy + a.first * sp, ox + b.second * sp, oy + b.first * sp, line)
        }
        fill.color = palette.text
        for (r in 0..st.boxRows) for (col in 0..st.boxCols) c.drawCircle(ox + col * sp, oy + r * sp, 4.5f * density, fill)
    }

    /** [spacing, originX, originY] for the Dots board; shared with touch handling so both agree. */
    private fun dotsGeometry(st: DotsAndBoxesState): FloatArray {
        val margin = 18f * density
        val spacing = minOf((width - 2 * margin) / st.boxCols, (height - 2 * margin) / st.boxRows)
        val ox = (width - spacing * st.boxCols) / 2f
        val oy = (height - spacing * st.boxRows) / 2f
        return floatArrayOf(spacing, ox, oy)
    }

    private val memorySymbols = arrayOf("★", "♥", "♦", "♣", "♠", "☀", "☾", "♫", "✿", "⚓", "✈", "☂", "☘", "⚡", "✪", "☯", "♛", "✦")

    private fun drawMemory(c: Canvas, st: MemoryMatchState) {
        val cols = memoryCols(st); val rows = memoryRows(st)
        fit(cols.toFloat(), rows.toFloat())
        for (i in st.faces.indices) {
            val r = i / cols; val col = i % cols
            val cr = cellRect(r, col, 4f * density)
            val matched = i in st.matched
            val up = matched || i == st.firstPick || i in overlay.reveal
            val face = st.faces[i]
            val faceColor = palette.player(face % 8, 8)
            if (up) {
                bevel(c, cr, 10f * density, if (matched) palette.alpha(palette.darken(faceColor, 0.35f), 255) else palette.lighten(palette.card, 0.25f), raised = false)
                centeredText(c, memorySymbols[face % memorySymbols.size] + "︎", cr.centerX(), cr.centerY(), cr.height() * 0.5f, if (matched) palette.alpha(faceColor, 200) else faceColor)
            } else {
                bevel(c, cr, 10f * density, palette.blend(palette.accent, palette.bg, 0.35f))
                centeredText(c, "?", cr.centerX(), cr.centerY(), cr.height() * 0.4f, palette.alpha(Color.WHITE, 200))
            }
            if (overlay.hintTo == i) ring(c, cr.centerX(), cr.centerY(), cr.width() * 0.45f, palette.success, 3f)
        }
    }

    private fun drawSnake(c: Canvas, st: SnakeState) {
        fit(st.cols.toFloat(), st.rows.toFloat())
        bevel(c, board, 12f * density, palette.frame, raised = false)
        for (r in 0 until st.rows) for (col in 0 until st.cols) {
            fill.color = if ((r + col) % 2 == 0) palette.alpha(palette.boardDark, 120) else palette.alpha(palette.boardLight, 70)
            c.drawRect(cellRect(r, col), fill)
        }
        st.food?.let { f ->
            disc(c, board.left + (f % st.cols + 0.5f) * cell, board.top + (f / st.cols + 0.5f) * cell, cell * 0.34f, palette.warning)
        }
        st.snake.forEachIndexed { n, seg ->
            val r = cellRect(seg / st.cols, seg % st.cols, cell * (if (n == 0) 0.06f else 0.12f))
            val t = n.toFloat() / maxOf(1, st.snake.size - 1)
            bevel(c, RectF(r), cell * 0.28f, palette.blend(palette.accent, palette.secondary, t * 0.7f))
            if (n == 0) {
                fill.color = Color.WHITE
                c.drawCircle(r.centerX() - cell * 0.12f, r.centerY() - cell * 0.08f, cell * 0.07f, fill)
                c.drawCircle(r.centerX() + cell * 0.12f, r.centerY() - cell * 0.08f, cell * 0.07f, fill)
            }
        }
    }

    private fun drawLudo(c: Canvas, st: LudoState) {
        val g = LudoGeometry.GRID
        fit(g.toFloat(), g.toFloat())
        bevel(c, board, 12f * density, palette.frame)
        val seats = st.players.indices.map { LudoEngine.seatOf(st.players.size, it) }
        // yards
        for (seat in 0..3) {
            val color = palette.seat(seat)
            val r0 = if (seat <= 1) 0 else 9
            val c0 = if (seat == 0 || seat == 3) 0 else 9
            tmp.set(board.left + c0 * cell + cell * 0.2f, board.top + r0 * cell + cell * 0.2f, board.left + (c0 + 6) * cell - cell * 0.2f, board.top + (r0 + 6) * cell - cell * 0.2f)
            val active = seat in seats
            bevel(c, RectF(tmp), 12f * density, palette.alpha(palette.blend(palette.card, color, if (active) 0.55f else 0.18f), 255), raised = active)
            for (t in 0..3) {
                val p = LudoGeometry.tokenPoint(4, seat, t, -1)
                fill.color = palette.alpha(Color.BLACK, 80)
                c.drawCircle(board.left + p.col * cell, board.top + p.row * cell, cell * 0.36f, fill)
            }
        }
        // track
        LudoGeometry.ring.forEachIndexed { i, (r, col) ->
            val seatStart = i % 13 == 0
            val seatColor = palette.seat(i / 13)
            val base = if (seatStart) palette.blend(palette.boardLight, seatColor, 0.75f) else palette.boardLight
            bevel(c, RectF(cellRect(r, col, cell * 0.04f)), 5f * density, base)
            if (i in listOf(8, 21, 34, 47)) centeredText(c, "★︎", board.left + (col + 0.5f) * cell, board.top + (r + 0.5f) * cell, cell * 0.55f, palette.alpha(palette.textSecondary, 200))
        }
        // home columns
        for (seat in 0..3) for (p in 51..55) {
            val pt = LudoGeometry.tokenPoint(4, seat, 0, p)
            bevel(c, RectF(cellRect((pt.row - 0.5f).toInt(), (pt.col - 0.5f).toInt(), cell * 0.04f)), 5f * density, palette.blend(palette.boardLight, palette.seat(seat), 0.7f))
        }
        // centre
        val centre = RectF(board.left + 6 * cell, board.top + 6 * cell, board.left + 9 * cell, board.top + 9 * cell)
        bevel(c, centre, 6f * density, palette.blend(palette.card, palette.accent, 0.35f))
        // tokens
        val current = if (st.status == GameStatus.InProgress) st.nextPlayerIndex else -1
        val stacks = HashMap<Pair<Int, Int>, Int>()
        for (pi in st.players.indices) for (t in 0..3) {
            val progress = st.tokens[pi][t]
            val p = LudoGeometry.tokenPoint(st.players.size, pi, t, progress)
            val key = (p.row * 10).toInt() to (p.col * 10).toInt()
            val n = stacks.getOrDefault(key, 0)
            stacks[key] = n + 1
            val cx = board.left + p.col * cell + n * cell * 0.12f
            val cy = board.top + p.row * cell - n * cell * 0.12f
            val seat = seats[pi]
            val movable = pi == current && t in overlay.targets
            disc(c, cx, cy, cell * 0.33f, palette.seat(seat))
            centeredText(c, (t + 1).toString(), cx, cy, cell * 0.3f, Color.WHITE)
            if (movable) ring(c, cx, cy, cell * 0.42f, Color.WHITE, 3f)
            if (pi == current && overlay.hintTo == t) ring(c, cx, cy, cell * 0.48f, palette.success, 3f)
        }
    }

    // ---- touch --------------------------------------------------------------------------------------------------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val s = session ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; return true }
            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX; val dy = event.y - downY
                val swipe = 28f * density
                if (s.state is SnakeState) {
                    if (kotlin.math.abs(dx) > swipe || kotlin.math.abs(dy) > swipe) {
                        onSwipe?.invoke(
                            if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) (if (dx > 0) SnakeDirection.RIGHT else SnakeDirection.LEFT)
                            else (if (dy > 0) SnakeDirection.DOWN else SnakeDirection.UP)
                        )
                    }
                } else if (kotlin.math.abs(dx) < swipe && kotlin.math.abs(dy) < swipe) {
                    tapAt(s, event.x, event.y)
                }
                performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun tapAt(s: GameSession<*, *>, x: Float, y: Float) {
        when (val st = s.state) {
            is TicTacToeState -> GridGeometry.cellAt(x, y, board.left, board.top, cell, 3, 3)?.let { onTap?.invoke(BoardTap.Cell(it.first, it.second)) }
            is ConnectFourState -> {
                val col = ((x - board.left) / cell).toInt()
                if (x >= board.left && col in 0 until ConnectFourEngine.COLS) onTap?.invoke(BoardTap.Cell(0, col))
            }
            is ReversiState, is CheckersState, is ChessState ->
                GridGeometry.cellAt(x, y, board.left, board.top, cell, 8, 8)?.let { onTap?.invoke(BoardTap.Cell(it.first, it.second)) }
            is MemoryMatchState ->
                GridGeometry.cellAt(x, y, board.left, board.top, cell, memoryRows(st), memoryCols(st))?.let { onTap?.invoke(BoardTap.Cell(it.first, it.second)) }
            is DotsAndBoxesState -> {
                val g = dotsGeometry(st)
                DotsGeometry.edgeAt(x, y, g[1], g[2], g[0], st.boxCols, st.boxRows, g[0] * 0.32f)?.let { onTap?.invoke(BoardTap.Edge(it)) }
            }
            is LudoState -> {
                val row = (y - board.top) / cell
                val col = (x - board.left) / cell
                val candidates = overlay.targets.associateWith { t ->
                    LudoGeometry.tokenPoint(st.players.size, st.nextPlayerIndex, t, st.tokens[st.nextPlayerIndex][t])
                }
                LudoGeometry.tokenAt(row, col, candidates, 0.75f)?.let { onTap?.invoke(BoardTap.LudoToken(it)) }
            }
            else -> Unit
        }
    }
}
