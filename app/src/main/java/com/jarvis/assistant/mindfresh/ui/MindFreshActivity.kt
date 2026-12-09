package com.jarvis.assistant.mindfresh.ui

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.mindfresh.core.*

class MindFreshActivity : AppCompatActivity() {
    private lateinit var root: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private val p1 = GamePlayer("p1", "Player 1")
    private val p2 = GamePlayer("p2", "Player 2")
    private val p3 = GamePlayer("p3", "Player 3")
    private val p4 = GamePlayer("p4", "Player 4")
    private val jarvis = GamePlayer("jarvis", "JARVIS", PlayerKind.JARVIS)
    private var vsJarvis = true
    private var ttt: TicTacToeState? = null
    private var connect: ConnectFourState? = null
    private var reversi: ReversiState? = null
    private var memory: MemoryMatchState? = null
    private var snake: SnakeState? = null
    private var dots: DotsBoxesState? = null
    private var checkers: CheckersState? = null
    private var selected: Int? = null
    private var chess: ChessState? = null
    private var chessSelected: Int? = null
    private var chessCoachTarget: Int? = null
    private var ludo: LudoState? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.jarvis.assistant.util.ThemeManager.applyTheme(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(Color.rgb(7, 9, 15))
        }
        setContentView(root)
        showMenu()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun showMenu() {
        root.removeAllViews()
        text("MINDFRESH", 13, 0xFF72D5FF.toInt(), true, 4)
        text("Play something. Reset your mind.", 24, Color.WHITE, true, 4)
        text("Offline games • Local multiplayer • JARVIS opponent", 13, 0xFF9AA8BA.toInt(), false, 16)
        listOf(
            "Tic-Tac-Toe" to "tic_tac_toe", "Connect Four" to "connect_four",
            "Reversi" to "reversi", "Memory Match" to "memory_match",
            "Snake" to "snake", "Dots and Boxes" to "dots_and_boxes", "Checkers" to "checkers", "Chess" to "chess", "Ludo" to "ludo"
        ).forEach { (name, id) -> card(name) { startGame(id) } }
        text("Ludo will appear when its complete rule engine is ready.", 12, 0xFF8492A4.toInt(), false, 8)
    }

    private fun startGame(id: String) {
        when (id) {
            "tic_tac_toe" -> AlertDialog.Builder(this).setTitle("Tic-Tac-Toe")
                .setItems(arrayOf("Play against JARVIS", "Two players on this device")) { _, choice ->
                    vsJarvis = choice == 0
                    ttt = TicTacToeEngine.newGame(listOf(p1, if (vsJarvis) jarvis else p2))
                    renderTtt()
                }.show()
            "connect_four" -> { connect = ConnectFourEngine.newGame(listOf(p1, p2)); renderConnect() }
            "reversi" -> { reversi = ReversiEngine.newGame(listOf(p1, p2)); renderReversi() }
            "memory_match" -> { memory = MemoryMatchEngine.newGame(listOf(p1, p2)); renderMemory() }
            "snake" -> { snake = SnakeEngine.newGame(listOf(p1)); renderSnake() }
            "dots_and_boxes" -> { dots = DotsBoxesEngine.newGame(listOf(p1, p2)); renderDots() }
            "checkers" -> { checkers = CheckersEngine.newGame(listOf(p1, p2)); selected = null; renderCheckers() }
            "chess" -> { chess = ChessEngine.newGame(listOf(p1, p2)); chessSelected = null; chessCoachTarget = null; renderChess() }
            "ludo" -> androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Ludo players")
                .setItems(arrayOf("2 players", "3 players", "4 players")) { _, choice ->
                    val players = listOf(p1, p2, p3, p4).take(choice + 2)
                    ludo = LudoEngine.newGame(players)
                    renderLudo()
                }.show()
        }
    }

    private fun header(title: String, status: String, reset: () -> Unit) {
        root.removeAllViews()
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(Button(this).apply { text = "‹ Games"; setOnClickListener { showMenu() } },
            LinearLayout.LayoutParams(0, dp(46), 1f))
        bar.addView(Button(this).apply { text = "New game"; setOnClickListener { reset() } },
            LinearLayout.LayoutParams(0, dp(46), 1f))
        root.addView(bar)
        text(title, 23, Color.WHITE, true, 3)
        text(status, 13, 0xFF9AA8BA.toInt(), false, 10)
    }

    private fun status(s: GameStatus, players: List<GamePlayer>) = when (s) {
        GameStatus.InProgress -> "Game in progress"
        GameStatus.Draw -> "It's a draw"
        is GameStatus.Won -> "Winner: " + (players.firstOrNull { it.id == s.playerId }?.displayName ?: s.playerId)
    }

    private fun renderTtt() {
        val s = ttt ?: return
        header("Tic-Tac-Toe", status(s.status, s.players)) {
            ttt = TicTacToeEngine.newGame(s.players); renderTtt()
        }
        val grid = GridLayout(this).apply { columnCount = 3 }
        s.cells.forEachIndexed { index, mark ->
            grid.addView(Button(this).apply {
                text = mark ?: ""; textSize = 30f; isAllCaps = false
                setTextColor(if (mark == "X") 0xFF72D5FF.toInt() else 0xFFFFC66D.toInt())
                background = rounded(0xFF1A293A.toInt(), 14)
                isEnabled = mark == null && s.status == GameStatus.InProgress
                setOnClickListener {
                    val current = ttt ?: return@setOnClickListener
                    val actor = TicTacToeEngine.currentPlayerId(current) ?: return@setOnClickListener
                    val result = TicTacToeEngine.applyMove(current, actor, TicTacToeMove(index))
                    if (result.accepted) {
                        ttt = result.newState
                        if (vsJarvis && result.newState.status == GameStatus.InProgress &&
                            TicTacToeEngine.currentPlayerId(result.newState) == jarvis.id) {
                            TicTacToeAi.chooseMove(result.newState, jarvis.id)?.let {
                                ttt = TicTacToeEngine.applyMove(result.newState, jarvis.id, it).newState
                            }
                        }
                        renderTtt()
                    }
                }
            }, gridParams(94, 94))
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { gravity = Gravity.CENTER })
    }

    private fun renderConnect() {
        val s = connect ?: return
        header("Connect Four", status(s.status, s.players)) { connect = ConnectFourEngine.newGame(s.players); renderConnect() }
        val grid = GridLayout(this).apply { columnCount = 7 }
        (0..6).forEach { col -> grid.addView(Button(this).apply { text = "↓"; setOnClickListener { connectMove(col) } }, gridParams(42, 38)) }
        for (r in 0..5) for (c in 0..6) {
            val mark = s.cells[r * 7 + c]
            grid.addView(Button(this).apply {
                text = if (mark == null) "" else "●"; textSize = 20f
                setTextColor(if (mark == 1) 0xFF72D5FF.toInt() else 0xFFFFC66D.toInt())
                background = rounded(0xFF1A293A.toInt(), 18)
                setOnClickListener { connectMove(c) }
            }, gridParams(42, 42))
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { gravity = Gravity.CENTER })
    }

    private fun connectMove(col: Int) {
        val s = connect ?: return
        val actor = ConnectFourEngine.currentPlayerId(s) ?: return
        val result = ConnectFourEngine.applyMove(s, actor, ConnectFourMove(col))
        if (result.accepted) { connect = result.newState; renderConnect() }
    }

    private fun renderReversi() {
        val s = reversi ?: return
        header("Reversi", status(s.status, s.players)) { reversi = ReversiEngine.newGame(s.players); renderReversi() }
        val legal = ReversiEngine.legalMoves(s).toSet()
        val grid = GridLayout(this).apply { columnCount = 8 }
        for (r in 0..7) for (c in 0..7) {
            val mark = s.cells[r * 8 + c]
            grid.addView(Button(this).apply {
                text = if (mark == 0) if (ReversiMove(r, c) in legal) "·" else "" else "●"
                textSize = 17f
                setTextColor(if (mark == 1) Color.WHITE else if (mark == 2) Color.BLACK else 0xFFB7D8C4.toInt())
                background = rounded(0xFF23543F.toInt(), 4)
                setOnClickListener {
                    val current = reversi ?: return@setOnClickListener
                    val actor = ReversiEngine.currentPlayerId(current) ?: return@setOnClickListener
                    val result = ReversiEngine.applyMove(current, actor, ReversiMove(r, c))
                    if (result.accepted) { reversi = result.newState; renderReversi() }
                }
            }, gridParams(39, 39))
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { gravity = Gravity.CENTER })
    }

    private fun renderMemory() {
        val s = memory ?: return
        header("Memory Match", status(s.status, s.players) + " • P1 ${s.scores[0]} : ${s.scores[1]} P2") {
            memory = MemoryMatchEngine.newGame(s.players); renderMemory()
        }
        val grid = GridLayout(this).apply { columnCount = 4 }
        s.cards.forEachIndexed { i, value ->
            val visible = i in s.matched || i in s.revealed
            grid.addView(Button(this).apply {
                text = if (visible) (value + 1).toString() else "?"
                textSize = 20f; isAllCaps = false
                background = rounded(if (i in s.matched) 0xFF24513D.toInt() else 0xFF1A293A.toInt(), 12)
                isEnabled = !visible && s.revealed.size < 2 && s.status == GameStatus.InProgress
                setOnClickListener {
                    val current = memory ?: return@setOnClickListener
                    val actor = MemoryMatchEngine.currentPlayerId(current) ?: return@setOnClickListener
                    val result = MemoryMatchEngine.applyMove(current, actor, MemoryMatchMove(i))
                    if (result.accepted) {
                        memory = result.newState; renderMemory()
                        if (result.newState.revealed.size == 2) {
                            root.postDelayed({ memory = memory?.let { MemoryMatchEngine.hideResolvedCards(it) }; renderMemory() }, 850L)
                        }
                    }
                }
            }, gridParams(68, 68))
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { gravity = Gravity.CENTER })
    }

    private fun renderSnake() {
        val s = snake ?: return
        header("Snake", "Score ${s.score} • Each direction tap moves one cell") { snake = SnakeEngine.newGame(listOf(p1)); renderSnake() }
        val grid = GridLayout(this).apply { columnCount = s.width }
        for (i in 0 until s.width * s.height) {
            grid.addView(TextView(this).apply {
                text = when { i == s.food -> "◆"; i == s.body.firstOrNull() -> "●"; i in s.body -> "•"; else -> "" }
                gravity = Gravity.CENTER
                background = rounded(if (i == s.food) 0xFF735323.toInt() else if (i in s.body) 0xFF24513D.toInt() else 0xFF142131.toInt(), 2)
            }, gridParams(24, 24))
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { gravity = Gravity.CENTER })
        val directions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        directions.addView(Button(this).apply { text = "↑"; setOnClickListener { snakeMove(SnakeDirection.UP) } })
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        listOf("←" to SnakeDirection.LEFT, "↓" to SnakeDirection.DOWN, "→" to SnakeDirection.RIGHT).forEach { (label, dir) ->
            row.addView(Button(this).apply { text = label; setOnClickListener { snakeMove(dir) } })
        }
        directions.addView(row); root.addView(directions)
    }

    private fun snakeMove(dir: SnakeDirection) {
        val s = snake ?: return
        val actor = SnakeEngine.currentPlayerId(s) ?: return
        val result = SnakeEngine.applyMove(s, actor, SnakeMove(dir))
        if (result.accepted) { snake = result.newState; renderSnake() }
    }

    private fun renderDots() {
        val s = dots ?: return
        header("Dots and Boxes", status(s.status, s.players)) { dots = DotsBoxesEngine.newGame(listOf(p1, p2)); renderDots() }
        val grid = GridLayout(this).apply { columnCount = 9 }
        for (r in 0..8) for (c in 0..8) {
            val cell = Button(this).apply {
                isAllCaps = false; textSize = 11f
                when {
                    r % 2 == 0 && c % 2 == 0 -> { text = "•"; isEnabled = false; background = rounded(0xFFB7C5D5.toInt(), 20) }
                    r % 2 == 0 -> {
                        val move = DotsBoxesMove(true, r / 2, c / 2)
                        val used = r / 2 * 4 + c / 2 in s.horizontalEdges
                        text = if (used) "━━━━" else "—"; background = rounded(if (used) 0xFF55718A.toInt() else 0xFF172537.toInt(), 3)
                        setOnClickListener { dotsMove(move) }
                    }
                    c % 2 == 0 -> {
                        val move = DotsBoxesMove(false, r / 2, c / 2)
                        val used = r / 2 * 5 + c / 2 in s.verticalEdges
                        text = if (used) "┃" else "│"; background = rounded(if (used) 0xFF55718A.toInt() else 0xFF172537.toInt(), 3)
                        setOnClickListener { dotsMove(move) }
                    }
                    else -> {
                        val owner = s.boxOwners[(r / 2) * 4 + c / 2]
                        text = if (owner == null) "" else owner.toString(); isEnabled = false
                        background = rounded(if (owner == 1) 0xFF234F6A.toInt() else if (owner == 2) 0xFF70512B.toInt() else 0xFF0E1722.toInt(), 2)
                    }
                }
            }
            grid.addView(cell, gridParams(34, 34))
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { gravity = Gravity.CENTER })
    }

    private fun dotsMove(move: DotsBoxesMove) {
        val s = dots ?: return
        val actor = DotsBoxesEngine.currentPlayerId(s) ?: return
        val result = DotsBoxesEngine.applyMove(s, actor, move)
        if (result.accepted) { dots = result.newState; renderDots() }
    }

    private fun renderCheckers() {
        val s = checkers ?: return
        header("Checkers", status(s.status, s.players) + if (selected == null) " • Select piece" else " • Select destination") {
            checkers = CheckersEngine.newGame(listOf(p1, p2)); selected = null; renderCheckers()
        }
        val legal = CheckersEngine.legalMoves(s)
        val grid = GridLayout(this).apply { columnCount = 8 }
        for (i in 0..63) {
            val piece = s.cells[i]
            grid.addView(Button(this).apply {
                text = when { piece == null -> if (selected != null && legal.any { it.from == selected && it.to == i }) "·" else ""; piece?.king == true -> "♛"; else -> "●" }
                textSize = 17f
                setTextColor(if (piece?.player == 1) 0xFF72D5FF.toInt() else 0xFFFFC66D.toInt())
                background = rounded(if (selected == i) 0xFF496A8A.toInt() else if ((i / 8 + i % 8) % 2 == 0) 0xFF27384A.toInt() else 0xFF101A27.toInt(), 3)
                setOnClickListener { checkerTap(i) }
            }, gridParams(39, 39))
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { gravity = Gravity.CENTER })
    }

    private fun checkerTap(index: Int) {
        val s = checkers ?: return
        val actor = CheckersEngine.currentPlayerId(s) ?: return
        val moves = CheckersEngine.legalMoves(s)
        val from = selected
        val move = if (from == null) null else moves.firstOrNull { it.from == from && it.to == index }
        if (move != null) {
            val result = CheckersEngine.applyMove(s, actor, move)
            if (result.accepted) { checkers = result.newState; selected = null; renderCheckers(); return }
        }
        selected = if (s.cells[index]?.player == s.nextPlayerIndex + 1) index else null
        renderCheckers()
    }

    private fun renderLudo() {
        val s = ludo ?: return
        val active = s.players[s.nextPlayerIndex].displayName
        val subtitle = if (s.pendingDice == null) "$active • Roll the die" else "$active • Dice: ${s.pendingDice} • Choose a token"
        header("Ludo", subtitle) {
            ludo = LudoEngine.newGame(s.players); renderLudo()
        }
        val board = GridLayout(this).apply { columnCount = 2 }
        s.players.forEachIndexed { playerIndex, player ->
            val tokenSummary = s.tokenProgress[playerIndex].mapIndexed { token, progress ->
                when (progress) {
                    -1 -> "T${token + 1}: Yard"
                    57 -> "T${token + 1}: Home"
                    else -> "T${token + 1}: ${progress}/57"
                }
            }.joinToString("   ")
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = rounded(if (playerIndex == s.nextPlayerIndex) 0xFF243B52.toInt() else 0xFF172333.toInt(), 12)
            }
            panel.addView(TextView(this).apply {
                text = player.displayName
                textSize = 15f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            })
            panel.addView(TextView(this).apply {
                text = tokenSummary; textSize = 11f; setTextColor(0xFFB8C6D8.toInt())
            })
            board.addView(panel, GridLayout.LayoutParams().apply {
                width = 0; height = dp(82); columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(3), dp(3), dp(3), dp(3))
            })
        }
        root.addView(board, LinearLayout.LayoutParams(-1, -2))
        if (s.pendingDice == null && s.status == GameStatus.InProgress) {
            root.addView(Button(this).apply {
                text = "🎲  Roll Dice"
                textSize = 18f
                setOnClickListener {
                    val current = ludo ?: return@setOnClickListener
                    val actor = LudoEngine.currentPlayerId(current) ?: return@setOnClickListener
                    val roll = kotlin.random.Random.nextInt(1, 7)
                    val result = LudoEngine.rollDice(current, actor, roll)
                    if (result.accepted) {
                        ludo = result.newState
                        if (result.newState.pendingDice == null) {
                            android.widget.Toast.makeText(this@MindFreshActivity, "Rolled $roll • No legal move", android.widget.Toast.LENGTH_SHORT).show()
                        }
                        renderLudo()
                    }
                }
            }, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(8) })
        } else if (s.pendingDice != null) {
            text("Select one of the highlighted legal tokens.", 13, 0xFF9AA8BA.toInt(), false, 8)
            val choices = LudoEngine.legalMoves(s).map { it.tokenIndex }.toSet()
            for (token in 0..3) {
                val progress = s.tokenProgress[s.nextPlayerIndex][token]
                val label = when (progress) {
                    -1 -> "Token ${token + 1} • Yard → Start"
                    57 -> "Token ${token + 1} • Finished"
                    else -> "Token ${token + 1} • Track ${progress}"
                }
                root.addView(Button(this).apply {
                    text = label
                    isEnabled = token in choices
                    setOnClickListener {
                        val current = ludo ?: return@setOnClickListener
                        val actor = LudoEngine.currentPlayerId(current) ?: return@setOnClickListener
                        val result = LudoEngine.applyMove(current, actor, LudoMove(token))
                        if (result.accepted) { ludo = result.newState; renderLudo() }
                    }
                }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(5) })
            }
        }
        if (s.status is GameStatus.Won) text(status(s.status, s.players), 18, 0xFF72D5FF.toInt(), true, 8)
    }

    private fun renderChess() {
        val s = chess ?: return
        val turn = if (s.status == GameStatus.InProgress) {
            if (s.nextPlayerIndex == 0) "White to move" else "Black to move"
        } else status(s.status, s.players)
        header("Chess", turn + if (ChessEngine.isInCheck(s)) " • Check" else "") {
            chess = ChessEngine.newGame(listOf(p1, p2)); chessSelected = null; renderChess()
        }
        val legal = ChessEngine.legalMoves(s)
        val grid = GridLayout(this).apply { columnCount = 8 }
        for (displayRow in 0..7) for (displayCol in 0..7) {
            val index = displayRow * 8 + displayCol
            val piece = s.board[index]
            val isTarget = chessSelected != null && legal.any { it.from == chessSelected && it.to == index }
            val glyph = when (piece?.type) {
                ChessPieceType.KING -> if (piece?.color == ChessColor.WHITE) "♔" else "♚"
                ChessPieceType.QUEEN -> if (piece?.color == ChessColor.WHITE) "♕" else "♛"
                ChessPieceType.ROOK -> if (piece?.color == ChessColor.WHITE) "♖" else "♜"
                ChessPieceType.BISHOP -> if (piece?.color == ChessColor.WHITE) "♗" else "♝"
                ChessPieceType.KNIGHT -> if (piece?.color == ChessColor.WHITE) "♘" else "♞"
                ChessPieceType.PAWN -> if (piece?.color == ChessColor.WHITE) "♙" else "♟"
                null -> if (isTarget) "·" else ""
            }
            grid.addView(Button(this).apply {
                text = glyph
                textSize = 23f
                isAllCaps = false
                setTextColor(if (piece?.color == ChessColor.WHITE) Color.WHITE else 0xFF18202B.toInt())
                background = rounded(
                    if (chessCoachTarget == index) 0xFFE0B04E.toInt()
                    else if (chessSelected == index) 0xFF6D8FB3.toInt()
                    else if ((displayRow + displayCol) % 2 == 0) 0xFFCBD5E1.toInt()
                    else 0xFF496176.toInt(), 3
                )
                setOnClickListener { chessTap(index) }
            }, gridParams(39, 43))
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { gravity = Gravity.CENTER })
        text("Tap a piece, then a highlighted destination. Pawns promote to queen.", 12, 0xFF9AA8BA.toInt(), false, 8)
        root.addView(Button(this).apply {
            text = "✦  Game Coach • Suggest a move"
            setOnClickListener {
                val current = chess ?: return@setOnClickListener
                val advice = MindFreshCoach.chess(current)
                if (advice == null) {
                    android.widget.Toast.makeText(this@MindFreshActivity, "No coaching move available.", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    chessSelected = advice.from
                    chessCoachTarget = advice.to
                    renderChess()
                    android.widget.Toast.makeText(
                        this@MindFreshActivity,
                        "${advice.moveLabel} — ${advice.explanation}",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })

    }

    private fun chessTap(index: Int) {
        val s = chess ?: return
        val actor = ChessEngine.currentPlayerId(s) ?: return
        val legal = ChessEngine.legalMoves(s)
        val from = chessSelected
        val move = if (from == null) null else legal.firstOrNull { it.from == from && it.to == index }
        if (move != null) {
            val promotion = if (move.promotion != null) move.copy(promotion = ChessPieceType.QUEEN) else move
            val result = ChessEngine.applyMove(s, actor, promotion)
            if (result.accepted) { chess = result.newState; chessSelected = null; chessCoachTarget = null; renderChess(); return }
        }
        chessSelected = if (s.board[index]?.color == if (s.nextPlayerIndex == 0) ChessColor.WHITE else ChessColor.BLACK) index else null
        chessCoachTarget = null
        renderChess()
    }

    private fun text(value: String, size: Int, color: Int, bold: Boolean, bottom: Int) {
        root.addView(TextView(this).apply {
            text = value; textSize = size.toFloat(); setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(4), 0, dp(bottom))
        })
    }

    private fun card(title: String, action: () -> Unit) {
        root.addView(TextView(this).apply {
            text = title; textSize = 18f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), 0, dp(16), 0)
            background = rounded(0xFF172333.toInt(), 16); isClickable = true; isFocusable = true
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(-1, dp(58)).apply { bottomMargin = dp(9) })
    }

    private fun gridParams(w: Int, h: Int) = GridLayout.LayoutParams().apply {
        width = dp(w); height = dp(h); setMargins(dp(1), dp(1), dp(1), dp(1))
    }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
