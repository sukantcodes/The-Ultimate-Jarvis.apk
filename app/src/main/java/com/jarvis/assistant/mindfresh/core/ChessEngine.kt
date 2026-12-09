package com.jarvis.assistant.mindfresh.core

enum class ChessColor { WHITE, BLACK }
enum class ChessPieceType { KING, QUEEN, ROOK, BISHOP, KNIGHT, PAWN }
data class ChessPiece(val color: ChessColor, val type: ChessPieceType)
data class ChessCastlingRights(
    val whiteKingSide: Boolean = true,
    val whiteQueenSide: Boolean = true,
    val blackKingSide: Boolean = true,
    val blackQueenSide: Boolean = true
)
data class ChessMove(
    val from: Int,
    val to: Int,
    val promotion: ChessPieceType? = null
)
data class ChessState(
    val players: List<GamePlayer>,
    val board: List<ChessPiece?> = initialChessBoard(),
    val nextPlayerIndex: Int = 0,
    val castling: ChessCastlingRights = ChessCastlingRights(),
    val enPassantTarget: Int? = null,
    val status: GameStatus = GameStatus.InProgress
)

object ChessEngine : MindFreshGameEngine<ChessState, ChessMove> {
    override val gameId = "chess"
    override val minimumPlayers = 2
    override val maximumPlayers = 2

    override fun newGame(players: List<GamePlayer>): ChessState {
        require(players.size == 2 && players.map { it.id }.distinct().size == 2)
        return ChessState(players)
    }

    override fun currentPlayerId(state: ChessState): String? =
        if (state.status == GameStatus.InProgress) state.players[state.nextPlayerIndex].id else null

    override fun legalMoves(state: ChessState): List<ChessMove> {
        if (state.status != GameStatus.InProgress) return emptyList()
        val color = colorFor(state.nextPlayerIndex)
        return state.board.indices.flatMap { from ->
            if (state.board[from]?.color != color) emptyList()
            else pseudoMoves(state, from).filter { move ->
                val next = applyUnchecked(state, move, switchTurn = false)
                !isInCheck(next.board, color)
            }
        }
    }

    override fun applyMove(state: ChessState, playerId: String, move: ChessMove): GameMoveResult<ChessState> {
        if (state.status != GameStatus.InProgress || currentPlayerId(state) != playerId) {
            return GameMoveResult(state, false, "It is not this player's turn.")
        }
        if (move !in legalMoves(state)) return GameMoveResult(state, false, "Illegal chess move.")
        val moved = applyUnchecked(state, move, switchTurn = true)
        val nextColor = colorFor(moved.nextPlayerIndex)
        val replies = legalMoves(moved.copy(status = GameStatus.InProgress))
        val finalStatus = when {
            replies.isNotEmpty() -> GameStatus.InProgress
            isInCheck(moved.board, nextColor) -> GameStatus.Won(playerId)
            else -> GameStatus.Draw
        }
        return GameMoveResult(moved.copy(status = finalStatus), true)
    }

    override fun status(state: ChessState) = state.status

    fun isInCheck(state: ChessState, color: ChessColor = colorFor(state.nextPlayerIndex)): Boolean =
        isInCheck(state.board, color)

    private fun colorFor(index: Int) = if (index == 0) ChessColor.WHITE else ChessColor.BLACK

    private fun pseudoMoves(state: ChessState, from: Int): List<ChessMove> {
        val piece = state.board[from] ?: return emptyList()
        val r = from / 8
        val c = from % 8
        val out = mutableListOf<ChessMove>()
        fun add(toRow: Int, toCol: Int) {
            if (toRow !in 0..7 || toCol !in 0..7) return
            val to = toRow * 8 + toCol
            val target = state.board[to]
            if (target?.color == piece.color || target?.type == ChessPieceType.KING) return
            out += ChessMove(from, to)
        }
        when (piece.type) {
            ChessPieceType.PAWN -> {
                val step = if (piece.color == ChessColor.WHITE) -1 else 1
                val start = if (piece.color == ChessColor.WHITE) 6 else 1
                val one = r + step
                if (one in 0..7 && state.board[one * 8 + c] == null) {
                    addPawnMove(out, from, one * 8 + c, piece.color)
                    val two = r + step * 2
                    if (r == start && state.board[two * 8 + c] == null) out += ChessMove(from, two * 8 + c)
                }
                for (dc in listOf(-1, 1)) {
                    val nr = r + step
                    val nc = c + dc
                    if (nr !in 0..7 || nc !in 0..7) continue
                    val to = nr * 8 + nc
                    if (state.board[to]?.color == opposite(piece.color) ||
                        (state.enPassantTarget == to && state.board[to] == null)) {
                        addPawnMove(out, from, to, piece.color)
                    }
                }
            }
            ChessPieceType.KNIGHT -> listOf(
                -2 to -1, -2 to 1, -1 to -2, -1 to 2,
                1 to -2, 1 to 2, 2 to -1, 2 to 1
            ).forEach { (dr, dc) -> add(r + dr, c + dc) }
            ChessPieceType.KING -> {
                for (dr in -1..1) for (dc in -1..1) if (dr != 0 || dc != 0) add(r + dr, c + dc)
                addCastlingMoves(state, from, out)
            }
            ChessPieceType.BISHOP, ChessPieceType.ROOK, ChessPieceType.QUEEN -> {
                val dirs = when (piece.type) {
                    ChessPieceType.BISHOP -> listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1)
                    ChessPieceType.ROOK -> listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)
                    else -> listOf(-1 to -1, -1 to 1, 1 to -1, 1 to 1, -1 to 0, 1 to 0, 0 to -1, 0 to 1)
                }
                dirs.forEach { (dr, dc) ->
                    var nr = r + dr
                    var nc = c + dc
                    while (nr in 0..7 && nc in 0..7) {
                        val target = state.board[nr * 8 + nc]
                        if (target == null) out += ChessMove(from, nr * 8 + nc)
                        else {
                            if (target.color != piece.color && target.type != ChessPieceType.KING) out += ChessMove(from, nr * 8 + nc)
                            break
                        }
                        nr += dr; nc += dc
                    }
                }
            }
        }
        return out
    }

    private fun addPawnMove(out: MutableList<ChessMove>, from: Int, to: Int, color: ChessColor) {
        val lastRow = if (color == ChessColor.WHITE) 0 else 7
        if (to / 8 == lastRow) {
            listOf(ChessPieceType.QUEEN, ChessPieceType.ROOK, ChessPieceType.BISHOP, ChessPieceType.KNIGHT)
                .forEach { out += ChessMove(from, to, it) }
        } else out += ChessMove(from, to)
    }

    private fun addCastlingMoves(state: ChessState, from: Int, out: MutableList<ChessMove>) {
        val piece = state.board[from] ?: return
        val white = piece.color == ChessColor.WHITE
        val home = if (white) 60 else 4
        if (from != home || isInCheck(state.board, piece.color)) return
        val rights = state.castling
        val kingSide = if (white) rights.whiteKingSide else rights.blackKingSide
        val queenSide = if (white) rights.whiteQueenSide else rights.blackQueenSide
        val rookColor = piece.color
        if (kingSide && state.board[home + 1] == null && state.board[home + 2] == null &&
            state.board[home + 3] == ChessPiece(rookColor, ChessPieceType.ROOK) &&
            !isSquareAttacked(state.board, home + 1, opposite(rookColor)) &&
            !isSquareAttacked(state.board, home + 2, opposite(rookColor))) out += ChessMove(home, home + 2)
        if (queenSide && state.board[home - 1] == null && state.board[home - 2] == null &&
            state.board[home - 3] == null &&
            state.board[home - 4] == ChessPiece(rookColor, ChessPieceType.ROOK) &&
            !isSquareAttacked(state.board, home - 1, opposite(rookColor)) &&
            !isSquareAttacked(state.board, home - 2, opposite(rookColor))) out += ChessMove(home, home - 2)
    }

    private fun applyUnchecked(state: ChessState, move: ChessMove, switchTurn: Boolean): ChessState {
        val board = state.board.toMutableList()
        val piece = board[move.from] ?: return state
        val from = move.from
        val to = move.to
        board[from] = null
        if (piece.type == ChessPieceType.PAWN && to == state.enPassantTarget && from % 8 != to % 8 && board[to] == null) {
            val captured = to + if (piece.color == ChessColor.WHITE) 8 else -8
            board[captured] = null
        }
        if (piece.type == ChessPieceType.KING && kotlin.math.abs(to - from) == 2) {
            if (to > from) {
                board[from + 1] = board[from + 3]
                board[from + 3] = null
            } else {
                board[from - 1] = board[from - 4]
                board[from - 4] = null
            }
        }
        board[to] = if (piece.type == ChessPieceType.PAWN && move.promotion != null)
            ChessPiece(piece.color, move.promotion) else piece

        var rights = state.castling
        if (piece.type == ChessPieceType.KING) {
            rights = if (piece.color == ChessColor.WHITE) rights.copy(whiteKingSide = false, whiteQueenSide = false)
            else rights.copy(blackKingSide = false, blackQueenSide = false)
        }
        if (from == 63 || to == 63) rights = rights.copy(whiteKingSide = false)
        if (from == 56 || to == 56) rights = rights.copy(whiteQueenSide = false)
        if (from == 7 || to == 7) rights = rights.copy(blackKingSide = false)
        if (from == 0 || to == 0) rights = rights.copy(blackQueenSide = false)

        val ep = if (piece.type == ChessPieceType.PAWN && kotlin.math.abs(to - from) == 16)
            (to + from) / 2 else null
        val nextIndex = if (switchTurn) 1 - state.nextPlayerIndex else state.nextPlayerIndex
        return state.copy(board = board, nextPlayerIndex = nextIndex, castling = rights, enPassantTarget = ep)
    }

    private fun isInCheck(board: List<ChessPiece?>, color: ChessColor): Boolean {
        val king = board.indexOfFirst { it == ChessPiece(color, ChessPieceType.KING) }
        return king < 0 || isSquareAttacked(board, king, opposite(color))
    }

    private fun isSquareAttacked(board: List<ChessPiece?>, square: Int, by: ChessColor): Boolean {
        val targetRow = square / 8
        val targetCol = square % 8
        for (from in board.indices) {
            val piece = board[from] ?: continue
            if (piece.color != by) continue
            val r = from / 8
            val c = from % 8
            val dr = targetRow - r
            val dc = targetCol - c
            val attacked = when (piece.type) {
                ChessPieceType.PAWN -> dr == (if (by == ChessColor.WHITE) -1 else 1) && kotlin.math.abs(dc) == 1
                ChessPieceType.KNIGHT -> (kotlin.math.abs(dr) == 2 && kotlin.math.abs(dc) == 1) ||
                    (kotlin.math.abs(dr) == 1 && kotlin.math.abs(dc) == 2)
                ChessPieceType.KING -> kotlin.math.abs(dr) <= 1 && kotlin.math.abs(dc) <= 1 && (dr != 0 || dc != 0)
                ChessPieceType.BISHOP -> kotlin.math.abs(dr) == kotlin.math.abs(dc) && dr != 0 && clearRay(board, r, c, targetRow, targetCol)
                ChessPieceType.ROOK -> (dr == 0 || dc == 0) && (dr != 0 || dc != 0) && clearRay(board, r, c, targetRow, targetCol)
                ChessPieceType.QUEEN -> ((kotlin.math.abs(dr) == kotlin.math.abs(dc) && dr != 0) || (dr == 0) != (dc == 0)) &&
                    clearRay(board, r, c, targetRow, targetCol)
            }
            if (attacked) return true
        }
        return false
    }

    private fun clearRay(board: List<ChessPiece?>, r: Int, c: Int, tr: Int, tc: Int): Boolean {
        val dr = (tr - r).compareTo(0)
        val dc = (tc - c).compareTo(0)
        var nr = r + dr
        var nc = c + dc
        while (nr != tr || nc != tc) {
            if (board[nr * 8 + nc] != null) return false
            nr += dr; nc += dc
        }
        return true
    }

    private fun opposite(color: ChessColor) =
        if (color == ChessColor.WHITE) ChessColor.BLACK else ChessColor.WHITE
}

private fun initialChessBoard(): List<ChessPiece?> {
    val board = MutableList<ChessPiece?>(64) { null }
    val back = listOf(
        ChessPieceType.ROOK, ChessPieceType.KNIGHT, ChessPieceType.BISHOP, ChessPieceType.QUEEN,
        ChessPieceType.KING, ChessPieceType.BISHOP, ChessPieceType.KNIGHT, ChessPieceType.ROOK
    )
    for (c in 0..7) {
        board[c] = ChessPiece(ChessColor.BLACK, back[c])
        board[8 + c] = ChessPiece(ChessColor.BLACK, ChessPieceType.PAWN)
        board[48 + c] = ChessPiece(ChessColor.WHITE, ChessPieceType.PAWN)
        board[56 + c] = ChessPiece(ChessColor.WHITE, back[c])
    }
    return board
}
