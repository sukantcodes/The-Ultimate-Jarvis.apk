package com.jarvis.assistant.mindfresh.core

data class MindFreshCoachAdvice(
    val moveLabel: String,
    val explanation: String,
    val from: Int,
    val to: Int
)

/** Offline coaching suggestions. Recommendations are always checked by the game rules engine. */
object MindFreshCoach {
    fun chess(state: ChessState): MindFreshCoachAdvice? {
        val playerId = ChessEngine.currentPlayerId(state) ?: return null
        val moves = ChessEngine.legalMoves(state)
        if (moves.isEmpty()) return null
        val side = if (state.nextPlayerIndex == 0) ChessColor.WHITE else ChessColor.BLACK
        val opponent = if (side == ChessColor.WHITE) ChessColor.BLACK else ChessColor.WHITE
        val before = material(state.board, side)
        val evaluated = moves.mapNotNull { move ->
            val result = ChessEngine.applyMove(state, playerId, move)
            if (!result.accepted) return@mapNotNull null
            val after = material(result.newState.board, side)
            val checkBonus = if (result.newState.status == GameStatus.Won(playerId)) 10000
                else if (ChessEngine.isInCheck(result.newState, opponent)) 45 else 0
            val capture = state.board[move.to]?.let { value(it.type) } ?: 0
            val centerBonus = if (move.to / 8 in 2..5 && move.to % 8 in 2..5) 3 else 0
            Triple(move, after - before + checkBonus + capture + centerBonus, result.newState)
        }
        val best = evaluated.maxByOrNull { it.second } ?: return null
        val move = best.first
        val target = state.board[move.to]
        val explanation = when {
            best.third.status == GameStatus.Won(playerId) -> "This move checkmates. Play it to win."
            target != null -> "This move captures the ${target.type.name.lowercase()}. You gain material."
            ChessEngine.isInCheck(state) -> "Your king is in check. This is a legal response that gets you out of danger."
            ChessEngine.isInCheck(best.third, opponent) -> "This move gives check and puts pressure on the opposing king."
            else -> "This is a strong legal move that improves your position and helps control the centre."
        }
        return MindFreshCoachAdvice(square(move.from) + " → " + square(move.to), explanation, move.from, move.to)
    }

    private fun material(board: List<ChessPiece?>, side: ChessColor): Int =
        board.sumOf { piece ->
            if (piece == null) 0 else value(piece.type) * if (piece.color == side) 1 else -1
        }

    private fun value(type: ChessPieceType) = when (type) {
        ChessPieceType.PAWN -> 1
        ChessPieceType.KNIGHT, ChessPieceType.BISHOP -> 3
        ChessPieceType.ROOK -> 5
        ChessPieceType.QUEEN -> 9
        ChessPieceType.KING -> 0
    }

    private fun square(index: Int): String =
        "${'a' + index % 8}${8 - index / 8}"
}
