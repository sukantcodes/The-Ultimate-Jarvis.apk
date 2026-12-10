package com.jarvis.assistant.mindfresh.play

import com.jarvis.assistant.mindfresh.core.*

/** Difficulty levels shared by every JARVIS opponent. Depth limits keep CPU use bounded. */
enum class Difficulty(val searchDepth: Int, val blunderPercent: Int) {
    EASY(1, 35),
    MEDIUM(3, 10),
    HARD(5, 0);
}

/**
 * Offline opponent contract. Implementations only *recommend* a legal move;
 * [MindFreshGameEngine.applyMove] stays the sole authority on legality.
 * [seed] makes any randomness (blunders, tie-breaks) reproducible for tests.
 */
interface MindFreshAi<S, M> {
    fun chooseMove(state: S, playerId: String, difficulty: Difficulty = Difficulty.MEDIUM, seed: Long = 0L): M?
}

/** Small deterministic helper used by the AIs for tie-breaking and deliberate easy-mode mistakes. */
internal class SeededChoice(seed: Long) {
    private val random = java.util.Random(seed)
    fun percent(): Int = random.nextInt(100)
    fun <T> pick(items: List<T>): T = items[random.nextInt(items.size)]
}

/**
 * Generic two-player alpha-beta search used by the board games (Connect Four, Reversi, Checkers, Chess).
 * The caller supplies move generation, application and a static evaluation from the root player's view.
 */
internal object AlphaBeta {
    private const val WIN = 1_000_000

    fun <S, M> best(
        state: S,
        depth: Int,
        moves: (S) -> List<M>,
        apply: (S, M) -> S,
        terminalScore: (S, Int) -> Int?,
        evaluate: (S) -> Int,
        maximizing: (S) -> Boolean
    ): Pair<M?, Int> {
        val rootMoves = moves(state)
        if (rootMoves.isEmpty()) return null to evaluate(state)
        var bestMove: M? = null
        var bestScore = if (maximizing(state)) Int.MIN_VALUE else Int.MAX_VALUE
        var alpha = Int.MIN_VALUE
        var beta = Int.MAX_VALUE
        for (move in rootMoves) {
            val score = search(apply(state, move), depth - 1, alpha, beta, moves, apply, terminalScore, evaluate, maximizing)
            if (maximizing(state)) {
                if (score > bestScore) { bestScore = score; bestMove = move }
                alpha = maxOf(alpha, score)
            } else {
                if (score < bestScore) { bestScore = score; bestMove = move }
                beta = minOf(beta, score)
            }
        }
        return bestMove to bestScore
    }

    private fun <S, M> search(
        state: S, depth: Int, alphaIn: Int, betaIn: Int,
        moves: (S) -> List<M>, apply: (S, M) -> S,
        terminalScore: (S, Int) -> Int?, evaluate: (S) -> Int, maximizing: (S) -> Boolean
    ): Int {
        terminalScore(state, depth)?.let { return it }
        if (depth <= 0) return evaluate(state)
        val legal = moves(state)
        if (legal.isEmpty()) return evaluate(state)
        var alpha = alphaIn
        var beta = betaIn
        if (maximizing(state)) {
            var value = Int.MIN_VALUE
            for (m in legal) {
                value = maxOf(value, search(apply(state, m), depth - 1, alpha, beta, moves, apply, terminalScore, evaluate, maximizing))
                alpha = maxOf(alpha, value)
                if (alpha >= beta) break
            }
            return value
        }
        var value = Int.MAX_VALUE
        for (m in legal) {
            value = minOf(value, search(apply(state, m), depth - 1, alpha, beta, moves, apply, terminalScore, evaluate, maximizing))
            beta = minOf(beta, value)
            if (alpha >= beta) break
        }
        return value
    }

    fun winScore(depth: Int): Int = WIN + depth
}
