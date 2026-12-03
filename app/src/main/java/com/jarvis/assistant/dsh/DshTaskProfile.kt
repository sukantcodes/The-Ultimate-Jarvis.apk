package com.jarvis.assistant.dsh

import com.jarvis.assistant.provider.ChatWorkMode
import java.util.Locale

enum class DshTier { SIMPLE, STANDARD, COMPLEX }

/**
 * How much time, how many tool calls and which working rules a ChatBox turn gets.
 * Simple pages and games finish in a few minutes with very few tool calls; complex projects get real time,
 * but never an open-ended run. The directive is appended to the system prompt so the model builds fast and premium.
 */
data class DshTaskProfile(
    val tier: DshTier,
    val timeoutMs: Long,
    val maxToolCalls: Int,
    val stallMs: Long,
    val directive: String
) {
    companion object {
        private val COMPLEX = listOf(
            "full stack", "fullstack", "full-stack", "backend", "database", "authentication", "login system",
            "e-commerce", "ecommerce", "multiplayer", "three.js", "3d game", "dashboard", "admin panel", "react",
            "next.js", "nextjs", "vue", "node", "typescript", "multi-page", "multi page", "complex", "advanced",
            "payment", "mobile app", "android app", "microservice", "api server", "large"
        )
        private val SIMPLE = listOf(
            "landing page", "simple", "portfolio", "single page", "one page", "calculator", "to-do", "todo",
            "tic tac toe", "tic-tac-toe", "snake", "quiz", "clock", "timer", "counter", "memory game", "flappy",
            "pong", "2048", "weather page", "business card", "profile page", "basic", "small", "quick", "game", "website", "web page", "webpage"
        )

        const val COMMON = "\n\n[JARVIS PREMIUM EXECUTION PROTOCOL]\n" +
            "- Quality is always premium: polished modern design, cohesive colour palette, good typography, responsive layout, smooth animations, real content (never lorem ipsum, never placeholder TODOs), accessible and error-free.\n" +
            "- Never stop silently. Your LAST output must be a short plain-text final message that says what was built, where it is, and how to use it.\n" +
            "- Do not repeat work: never re-read a file you just wrote, never rewrite a file unless you found a real bug, never run the same command twice.\n"

        fun classify(userText: String, mode: ChatWorkMode): DshTaskProfile {
            val t = userText.lowercase(Locale.ROOT)
            val complexHits = COMPLEX.count { t.contains(it) }
            val simpleHit = SIMPLE.any { t.contains(it) }
            val tier = when {
                mode == ChatWorkMode.ASK || mode == ChatWorkMode.CODE -> DshTier.SIMPLE
                complexHits >= 2 || t.length > 1200 || (complexHits >= 1 && !simpleHit) -> DshTier.COMPLEX
                simpleHit && complexHits == 0 -> DshTier.SIMPLE
                else -> DshTier.STANDARD
            }
            return forTier(tier, mode)
        }

        fun forTier(tier: DshTier, mode: ChatWorkMode): DshTaskProfile = when (tier) {
            DshTier.SIMPLE -> {
                val answerOnly = mode == ChatWorkMode.ASK || mode == ChatWorkMode.CODE
                DshTaskProfile(
                    tier, if (answerOnly) 3 * 60_000L else 4 * 60_000L, 14, if (answerOnly) 90_000L else 100_000L,
                    if (answerOnly) COMMON + "- Answer directly and finish. No tools.\n" else COMMON +
                        "[SIMPLE BUILD - FAST PATH]\n" +
                        "- Build ONE self-contained index.html (inline CSS and JavaScript, no npm/pip installs, no frameworks, no build step; Google Fonts link is allowed) inside a new folder named after the project in the workspace.\n" +
                        "- Create the whole file in ONE write call, complete and working. Games need complete rules, scoring, restart, game-over state, keyboard and touch controls.\n" +
                        "- At most ONE quick check afterwards (confirm the file exists). Do not run test suites, do not install anything, do not start servers: Jarvis opens the preview itself.\n" +
                        "- Use at most 8 tool calls in total.\n"
                )
            }
            DshTier.STANDARD -> DshTaskProfile(
                tier, 12 * 60_000L, 45, 150_000L,
                COMMON + "[STANDARD BUILD]\n" +
                    "- Keep the stack minimal (plain HTML/CSS/JS unless the user asked for a framework). Write complete files in single write calls.\n" +
                    "- Install at most what is truly needed, run one meaningful check of the main path, fix real problems only, then finish.\n" +
                    "- Do not start servers: Jarvis opens the preview itself. Use at most 30 tool calls.\n"
            )
            DshTier.COMPLEX -> DshTaskProfile(
                tier, 35 * 60_000L, 130, 240_000L,
                COMMON + "[COMPLEX BUILD]\n" +
                    "- Plan briefly, then build in phases, writing complete files each time. Test the critical paths once each and fix only real failures.\n" +
                    "- Never loop on the same failing command more than twice: change approach instead.\n" +
                    "- Do not start servers for the preview: Jarvis opens it itself. Finish within 100 tool calls.\n"
            )
        }
    }
}
