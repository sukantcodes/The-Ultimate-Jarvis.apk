package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

/**
 * Chess with the complete rules: castling, en passant, promotion, check, checkmate, stalemate,
 * fifty-move rule, insufficient material and threefold repetition.
 *
 * Squares are numbered row * 8 + col with row 0 = rank 8 (a8 = 0, h1 = 63). Pieces are signed ints:
 * white +1..+6 and black -1..-6 for pawn, knight, bishop, rook, queen, king. Player 0 is White.
 */
object ChessPiece {
    const val PAWN = 1
    const val KNIGHT = 2
    const val BISHOP = 3
    const val ROOK = 4
    const val QUEEN = 5
    const val KING = 6
}

data class ChessMove(val from: Int, val to: Int, val promotion: Int = 0) {
    init {
        require(from in 0..63 && to in 0..63) { "Squares must be between 0 and 63." }
        require(promotion == 0 || promotion in ChessPiece.KNIGHT..ChessPiece.QUEEN) { "Invalid promotion piece." }
    }
}

data class ChessState(
    val players: List<GamePlayer>,
    val cells: List<Int>,
    val nextPlayerIndex: Int = 0,
    /** Castling rights bit set: 1 = white king side, 2 = white queen side, 4 = black king side, 8 = black queen side. */
    val castlingRights: Int = 15,
    val enPassantSquare: Int = -1,
    val halfmoveClock: Int = 0,
    val fullmoveNumber: Int = 1,
    val status: GameStatus = GameStatus.InProgress,
    val inCheck: Boolean = false,
    val lastMove: ChessMove? = null,
    val positionCounts: Map<String, Int> = emptyMap(),
    /** Why a game ended in a draw, or null. */
    val drawReason: String? = null
) {
    init {
        require(players.size == 2) { "Chess requires exactly two players." }
        require(cells.size == 64) { "Chess board must contain 64 squares." }
    }
}

internal class ChessPos(
    val b: IntArray,
    val white: Boolean,
    val castle: Int,
    val ep: Int,
    val half: Int,
    val full: Int
) {
    private val side get() = if (white) 1 else -1

    fun kingSquare(forWhite: Boolean): Int {
        val k = if (forWhite) ChessPiece.KING else -ChessPiece.KING
        for (i in 0..63) if (b[i] == k) return i
        return -1
    }

    fun isAttacked(sq: Int, byWhite: Boolean): Boolean {
        val s = if (byWhite) 1 else -1
        val r = sq / 8
        val c = sq % 8
        // Pawns attack toward decreasing rows for white, increasing for black.
        val pr = r + if (byWhite) 1 else -1
        if (pr in 0..7) {
            if (c > 0 && b[pr * 8 + c - 1] == s * ChessPiece.PAWN) return true
            if (c < 7 && b[pr * 8 + c + 1] == s * ChessPiece.PAWN) return true
        }
        for ((dr, dc) in KNIGHT_STEPS) {
            val rr = r + dr; val cc = c + dc
            if (rr in 0..7 && cc in 0..7 && b[rr * 8 + cc] == s * ChessPiece.KNIGHT) return true
        }
        for ((dr, dc) in KING_STEPS) {
            val rr = r + dr; val cc = c + dc
            if (rr in 0..7 && cc in 0..7 && b[rr * 8 + cc] == s * ChessPiece.KING) return true
        }
        for ((dr, dc) in DIAGONALS) {
            var rr = r + dr; var cc = c + dc
            while (rr in 0..7 && cc in 0..7) {
                val p = b[rr * 8 + cc]
                if (p != 0) { if (p == s * ChessPiece.BISHOP || p == s * ChessPiece.QUEEN) return true; break }
                rr += dr; cc += dc
            }
        }
        for ((dr, dc) in ORTHOGONALS) {
            var rr = r + dr; var cc = c + dc
            while (rr in 0..7 && cc in 0..7) {
                val p = b[rr * 8 + cc]
                if (p != 0) { if (p == s * ChessPiece.ROOK || p == s * ChessPiece.QUEEN) return true; break }
                rr += dr; cc += dc
            }
        }
        return false
    }

    fun inCheck(forWhite: Boolean = white): Boolean {
        val k = kingSquare(forWhite)
        return k >= 0 && isAttacked(k, !forWhite)
    }

    fun pseudoMoves(): List<ChessMove> {
        val out = ArrayList<ChessMove>(48)
        for (sq in 0..63) {
            val p = b[sq]
            if (p == 0 || (p > 0) != white) continue
            val r = sq / 8
            val c = sq % 8
            when (kotlin.math.abs(p)) {
                ChessPiece.PAWN -> pawnMoves(sq, r, c, out)
                ChessPiece.KNIGHT -> stepMoves(sq, r, c, KNIGHT_STEPS, out)
                ChessPiece.BISHOP -> slideMoves(sq, r, c, DIAGONALS, out)
                ChessPiece.ROOK -> slideMoves(sq, r, c, ORTHOGONALS, out)
                ChessPiece.QUEEN -> { slideMoves(sq, r, c, DIAGONALS, out); slideMoves(sq, r, c, ORTHOGONALS, out) }
                ChessPiece.KING -> { stepMoves(sq, r, c, KING_STEPS, out); castlingMoves(sq, out) }
            }
        }
        return out
    }

    private fun pawnMoves(sq: Int, r: Int, c: Int, out: MutableList<ChessMove>) {
        val dir = if (white) -1 else 1
        val startRow = if (white) 6 else 1
        val lastRow = if (white) 0 else 7
        fun add(to: Int) {
            if (to / 8 == lastRow) for (promo in intArrayOf(ChessPiece.QUEEN, ChessPiece.ROOK, ChessPiece.BISHOP, ChessPiece.KNIGHT)) out += ChessMove(sq, to, promo)
            else out += ChessMove(sq, to)
        }
        val one = (r + dir) * 8 + c
        if (r + dir in 0..7 && b[one] == 0) {
            add(one)
            val two = (r + 2 * dir) * 8 + c
            if (r == startRow && b[two] == 0) out += ChessMove(sq, two)
        }
        for (dc in intArrayOf(-1, 1)) {
            val cc = c + dc
            val rr = r + dir
            if (cc !in 0..7 || rr !in 0..7) continue
            val target = rr * 8 + cc
            if (b[target] != 0 && (b[target] > 0) != white) add(target)
            else if (target == ep && b[target] == 0) out += ChessMove(sq, target)
        }
    }

    private fun stepMoves(sq: Int, r: Int, c: Int, steps: List<Pair<Int, Int>>, out: MutableList<ChessMove>) {
        for ((dr, dc) in steps) {
            val rr = r + dr; val cc = c + dc
            if (rr !in 0..7 || cc !in 0..7) continue
            val t = b[rr * 8 + cc]
            if (t == 0 || (t > 0) != white) out += ChessMove(sq, rr * 8 + cc)
        }
    }

    private fun slideMoves(sq: Int, r: Int, c: Int, dirs: List<Pair<Int, Int>>, out: MutableList<ChessMove>) {
        for ((dr, dc) in dirs) {
            var rr = r + dr; var cc = c + dc
            while (rr in 0..7 && cc in 0..7) {
                val t = b[rr * 8 + cc]
                if (t == 0) out += ChessMove(sq, rr * 8 + cc)
                else { if ((t > 0) != white) out += ChessMove(sq, rr * 8 + cc); break }
                rr += dr; cc += dc
            }
        }
    }

    private fun castlingMoves(sq: Int, out: MutableList<ChessMove>) {
        val home = if (white) 60 else 4
        if (sq != home || b[home] != side * ChessPiece.KING) return
        val kingSide = if (white) 1 else 4
        val queenSide = if (white) 2 else 8
        val rook = side * ChessPiece.ROOK
        if (castle and (kingSide or queenSide) == 0 || isAttacked(home, !white)) return
        if (castle and kingSide != 0 && b[home + 3] == rook && b[home + 1] == 0 && b[home + 2] == 0 &&
            !isAttacked(home + 1, !white) && !isAttacked(home + 2, !white)) out += ChessMove(home, home + 2)
        if (castle and queenSide != 0 && b[home - 4] == rook && b[home - 1] == 0 && b[home - 2] == 0 && b[home - 3] == 0 &&
            !isAttacked(home - 1, !white) && !isAttacked(home - 2, !white)) out += ChessMove(home, home - 2)
    }

    fun legalMoves(): List<ChessMove> = pseudoMoves().filter { !make(it).inCheck(white) }

    fun make(m: ChessMove): ChessPos {
        val nb = b.copyOf()
        val piece = nb[m.from]
        val type = kotlin.math.abs(piece)
        val captured = nb[m.to]
        var newEp = -1
        var newCastle = castle
        nb[m.from] = 0
        nb[m.to] = piece
        if (type == ChessPiece.PAWN) {
            if (m.to == ep && captured == 0 && m.from % 8 != m.to % 8) nb[m.from / 8 * 8 + m.to % 8] = 0
            if (kotlin.math.abs(m.to - m.from) == 16) newEp = (m.from + m.to) / 2
            if (m.promotion != 0) nb[m.to] = side * m.promotion
        }
        if (type == ChessPiece.KING) {
            newCastle = newCastle and (if (white) 12 else 3)
            if (m.to - m.from == 2) { nb[m.from + 1] = nb[m.from + 3]; nb[m.from + 3] = 0 }
            if (m.to - m.from == -2) { nb[m.from - 1] = nb[m.from - 4]; nb[m.from - 4] = 0 }
        }
        for (sq in intArrayOf(m.from, m.to)) newCastle = newCastle and when (sq) {
            63 -> 1.inv(); 56 -> 2.inv(); 7 -> 4.inv(); 0 -> 8.inv(); else -> -1
        }
        val reset = type == ChessPiece.PAWN || captured != 0
        return ChessPos(nb, !white, newCastle, newEp, if (reset) 0 else half + 1, if (white) full else full + 1)
    }

    fun key(): String {
        val sb = StringBuilder(80)
        for (v in b) sb.append('a' + (v + 6))
        sb.append(if (white) 'w' else 'b').append(castle).append(',').append(if (epCapturePossible()) ep else -1)
        return sb.toString()
    }

    /** En passant only matters for repetition when a capture is actually possible. */
    private fun epCapturePossible(): Boolean = ep >= 0 && pseudoMoves().any { it.to == ep && kotlin.math.abs(b[it.from]) == ChessPiece.PAWN }

    fun insufficientMaterial(): Boolean {
        val minors = ArrayList<Int>()
        for (sq in 0..63) {
            val t = kotlin.math.abs(b[sq])
            when (t) {
                0, ChessPiece.KING -> {}
                ChessPiece.KNIGHT, ChessPiece.BISHOP -> minors += sq * 10 + t
                else -> return false
            }
        }
        if (minors.size <= 1) return true
        if (minors.all { it % 10 == ChessPiece.BISHOP }) {
            val colours = minors.map { val sq = it / 10; (sq / 8 + sq % 8) % 2 }.toSet()
            return colours.size == 1
        }
        return false
    }

    companion object {
        val KNIGHT_STEPS = listOf(-2 to -1, -2 to 1, -1 to -2, -1 to 2, 1 to -2, 1 to 2, 2 to -1, 2 to 1)
        val KING_STEPS = listOf(-1 to -1, -1 to 0, -1 to 1, 0 to -1, 0 to 1, 1 to -1, 1 to 0, 1 to 1)
        val DIAGONALS = listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
        val ORTHOGONALS = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)

        fun from(s: ChessState) = ChessPos(IntArray(64) { s.cells[it] }, s.nextPlayerIndex == 0, s.castlingRights, s.enPassantSquare, s.halfmoveClock, s.fullmoveNumber)
    }
}

object ChessEngine : MindFreshGameEngine<ChessState, ChessMove> {
    override val gameId = "chess"
    override val minimumPlayers = 2
    override val maximumPlayers = 2
    const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

    override fun newGame(players: List<GamePlayer>): ChessState = fromFen(players, START_FEN)

    fun squareName(sq: Int): String = "${'a' + sq % 8}${8 - sq / 8}"

    fun squareOf(name: String): Int {
        require(name.length == 2 && name[0] in 'a'..'h' && name[1] in '1'..'8') { "Bad square: $name" }
        return (8 - (name[1] - '0')) * 8 + (name[0] - 'a')
    }

    /** Loads a position from Forsyth–Edwards Notation. Throws [IllegalArgumentException] on malformed input. */
    fun fromFen(players: List<GamePlayer>, fen: String): ChessState {
        require(players.size == 2) { "Chess supports two players." }
        require(players.map { it.id }.distinct().size == 2) { "Player ids must be unique." }
        val parts = fen.trim().split(Regex("\\s+"))
        require(parts.size >= 4) { "FEN needs at least four fields." }
        val cells = MutableList(64) { 0 }
        val rows = parts[0].split('/')
        require(rows.size == 8) { "FEN needs eight ranks." }
        rows.forEachIndexed { r, text ->
            var c = 0
            for (ch in text) {
                if (ch.isDigit()) c += ch - '0'
                else {
                    val type = when (ch.lowercaseChar()) {
                        'p' -> 1; 'n' -> 2; 'b' -> 3; 'r' -> 4; 'q' -> 5; 'k' -> 6
                        else -> throw IllegalArgumentException("Bad piece: $ch")
                    }
                    require(c in 0..7) { "Rank too long." }
                    cells[r * 8 + c++] = if (ch.isUpperCase()) type else -type
                }
            }
            require(c == 8) { "Rank must describe eight files." }
        }
        require(cells.count { it == ChessPiece.KING } == 1 && cells.count { it == -ChessPiece.KING } == 1) { "Each side needs exactly one king." }
        var rights = 0
        if ('K' in parts[2]) rights = rights or 1
        if ('Q' in parts[2]) rights = rights or 2
        if ('k' in parts[2]) rights = rights or 4
        if ('q' in parts[2]) rights = rights or 8
        val whiteMove = when (parts[1]) { "w" -> true; "b" -> false; else -> throw IllegalArgumentException("Bad side to move.") }
        val ep = if (parts[3] == "-") -1 else squareOf(parts[3])
        val state = ChessState(
            players = players, cells = cells, nextPlayerIndex = if (whiteMove) 0 else 1, castlingRights = rights,
            enPassantSquare = ep, halfmoveClock = parts.getOrNull(4)?.toIntOrNull() ?: 0, fullmoveNumber = parts.getOrNull(5)?.toIntOrNull() ?: 1
        )
        return finalize(state, ChessPos.from(state), emptyMap(), null)
    }

    override fun currentPlayerId(state: ChessState): String? =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null

    override fun legalMoves(state: ChessState): List<ChessMove> =
        if (state.status != GameStatus.InProgress) emptyList() else ChessPos.from(state).legalMoves()

    fun legalMovesFrom(state: ChessState, square: Int): List<ChessMove> = legalMoves(state).filter { it.from == square }

    override fun applyMove(state: ChessState, playerId: String, move: ChessMove): GameMoveResult<ChessState> {
        if (state.status != GameStatus.InProgress) return GameMoveResult(state, false, "The game has already finished.")
        if (playerId != currentPlayerId(state)) return GameMoveResult(state, false, "It is not this player's turn.")
        val pos = ChessPos.from(state)
        val legal = pos.legalMoves()
        if (move !in legal) {
            val needsPromotion = legal.any { it.from == move.from && it.to == move.to && it.promotion != 0 }
            val msg = when {
                needsPromotion -> "Choose a piece to promote to."
                pos.inCheck() -> "Your king is in check; that move does not resolve it."
                else -> "That move is not legal."
            }
            return GameMoveResult(state, false, msg)
        }
        val next = pos.make(move)
        val counts = state.positionCounts.toMutableMap()
        val startKey = pos.key()
        if (counts.isEmpty()) counts[startKey] = 1
        val newKey = next.key()
        counts[newKey] = (counts[newKey] ?: 0) + 1
        val updated = state.copy(
            cells = next.b.toList(), nextPlayerIndex = if (next.white) 0 else 1, castlingRights = next.castle,
            enPassantSquare = next.ep, halfmoveClock = next.half, fullmoveNumber = next.full, lastMove = move
        )
        return GameMoveResult(finalize(updated, next, counts, move), true)
    }

    private fun finalize(base: ChessState, pos: ChessPos, counts: Map<String, Int>, move: ChessMove?): ChessState {
        val check = pos.inCheck()
        val hasMoves = pos.legalMoves().isNotEmpty()
        val moverIndex = 1 - base.nextPlayerIndex
        val key = pos.key()
        val seen = if (counts.isEmpty()) mapOf(key to 1) else counts
        var reason: String? = null
        val status: GameStatus = when {
            !hasMoves && check -> GameStatus.Won(base.players[moverIndex].id)
            !hasMoves -> { reason = "stalemate"; GameStatus.Draw }
            pos.insufficientMaterial() -> { reason = "insufficient material"; GameStatus.Draw }
            pos.half >= 100 -> { reason = "fifty-move rule"; GameStatus.Draw }
            (seen[key] ?: 0) >= 3 -> { reason = "threefold repetition"; GameStatus.Draw }
            else -> GameStatus.InProgress
        }
        return base.copy(inCheck = check, status = status, positionCounts = seen, drawReason = reason, lastMove = move ?: base.lastMove)
    }

    override fun status(state: ChessState): GameStatus = state.status

    /** Counts leaf nodes at [depth]; used to verify move generation against published values. */
    fun perft(state: ChessState, depth: Int): Long = perft(ChessPos.from(state), depth)

    private fun perft(pos: ChessPos, depth: Int): Long {
        if (depth == 0) return 1
        val moves = pos.legalMoves()
        if (depth == 1) return moves.size.toLong()
        return moves.sumOf { perft(pos.make(it), depth - 1) }
    }

    /** Forsyth–Edwards Notation of [state], for describing the position to JARVIS and for debugging. */
    fun toFen(state: ChessState): String {
        val letters = " pnbrqk"
        val rows = (0..7).joinToString("/") { r ->
            val sb = StringBuilder()
            var empty = 0
            for (c in 0..7) {
                val p = state.cells[r * 8 + c]
                if (p == 0) { empty++; continue }
                if (empty > 0) { sb.append(empty); empty = 0 }
                val ch = letters[kotlin.math.abs(p)]
                sb.append(if (p > 0) ch.uppercaseChar() else ch)
            }
            if (empty > 0) sb.append(empty)
            sb.toString()
        }
        val rights = buildString {
            if (state.castlingRights and 1 != 0) append('K')
            if (state.castlingRights and 2 != 0) append('Q')
            if (state.castlingRights and 4 != 0) append('k')
            if (state.castlingRights and 8 != 0) append('q')
        }.ifEmpty { "-" }
        val ep = if (state.enPassantSquare >= 0) squareName(state.enPassantSquare) else "-"
        return "$rows ${if (state.nextPlayerIndex == 0) "w" else "b"} $rights $ep ${state.halfmoveClock} ${state.fullmoveNumber}"
    }

    /** Coordinate notation such as "e2e4" or "e7e8q". */
    fun describe(move: ChessMove): String =
        squareName(move.from) + squareName(move.to) + when (move.promotion) { 2 -> "n"; 3 -> "b"; 4 -> "r"; 5 -> "q"; else -> "" }
}

/** Alpha-beta search with material, piece-square and mobility terms plus a capture-only quiescence search. */
object ChessAi : MindFreshAi<ChessState, ChessMove> {
    private val values = intArrayOf(0, 100, 320, 330, 500, 900, 0)
    private const val MATE = 100_000

    private fun depthFor(d: Difficulty) = when (d) { Difficulty.EASY -> 1; Difficulty.MEDIUM -> 2; Difficulty.HARD -> 3 }

    override fun chooseMove(state: ChessState, playerId: String, difficulty: Difficulty, seed: Long): ChessMove? {
        if (ChessEngine.currentPlayerId(state) != playerId) return null
        val pos = ChessPos.from(state)
        val legal = pos.legalMoves()
        if (legal.isEmpty()) return null
        val choice = SeededChoice(seed)
        if (choice.percent() < difficulty.blunderPercent) {
            // Even a "blunder" never hangs mate in one: prefer a move that checkmates if there is one.
            legal.firstOrNull { pos.make(it).let { n -> n.inCheck() && n.legalMoves().isEmpty() } }?.let { return it }
            return choice.pick(legal)
        }
        val depth = depthFor(difficulty)
        var best = legal.first()
        var bestScore = Int.MIN_VALUE + 1
        var alpha = -MATE * 2
        for (m in ordered(pos, legal)) {
            val score = -negamax(pos.make(m), depth - 1, -MATE * 2, -alpha, 1)
            if (score > bestScore) { bestScore = score; best = m }
            if (score > alpha) alpha = score
        }
        return best
    }

    private fun ordered(pos: ChessPos, moves: List<ChessMove>): List<ChessMove> =
        moves.sortedByDescending { m ->
            val victim = kotlin.math.abs(pos.b[m.to])
            val attacker = kotlin.math.abs(pos.b[m.from])
            (if (victim != 0) 10 * values[victim] - values[attacker] else 0) + if (m.promotion != 0) 800 else 0
        }

    private fun negamax(pos: ChessPos, depth: Int, alphaIn: Int, beta: Int, ply: Int): Int {
        val moves = pos.legalMoves()
        if (moves.isEmpty()) return if (pos.inCheck()) -MATE + ply else 0
        if (pos.half >= 100 || pos.insufficientMaterial()) return 0
        if (depth <= 0) return quiesce(pos, alphaIn, beta, 0)
        var alpha = alphaIn
        var best = -MATE * 2
        for (m in ordered(pos, moves)) {
            val score = -negamax(pos.make(m), depth - 1, -beta, -alpha, ply + 1)
            if (score > best) best = score
            if (best > alpha) alpha = best
            if (alpha >= beta) break
        }
        return best
    }

    private fun quiesce(pos: ChessPos, alphaIn: Int, beta: Int, qd: Int): Int {
        val stand = evaluate(pos)
        if (qd >= 4 || stand >= beta) return stand
        var alpha = maxOf(alphaIn, stand)
        val captures = pos.legalMoves().filter { pos.b[it.to] != 0 || it.promotion != 0 }
        for (m in ordered(pos, captures)) {
            val score = -quiesce(pos.make(m), -beta, -alpha, qd + 1)
            if (score >= beta) return score
            if (score > alpha) alpha = score
        }
        return alpha
    }

    /** Static evaluation from the side to move's point of view. */
    private fun evaluate(pos: ChessPos): Int {
        var score = 0
        for (sq in 0..63) {
            val p = pos.b[sq]
            if (p == 0) continue
            val type = kotlin.math.abs(p)
            val white = p > 0
            val row = if (white) sq / 8 else 7 - sq / 8
            val col = sq % 8
            val centre = 3 - maxOf(kotlin.math.abs(col - 3.5).toInt(), kotlin.math.abs(row - 3.5).toInt())
            val positional = when (type) {
                ChessPiece.PAWN -> (6 - row) * 6 + if (col in 3..4) 6 else 0
                ChessPiece.KNIGHT, ChessPiece.BISHOP -> centre * 6
                ChessPiece.QUEEN -> centre * 2
                ChessPiece.KING -> if (row == 7) (if (col in intArrayOf(1, 2, 6)) 20 else 0) else -25
                else -> 0
            }
            val v = values[type] + positional
            score += if (white) v else -v
        }
        return if (pos.white) score else -score
    }
}
