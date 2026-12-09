package com.jarvis.assistant.agent

/** Typed shortcuts like Claude Code's slash commands. The command text stays in the message; this adds the rules. */
object SlashCommands {
    data class Command(val name: String, val help: String, val directive: String)

    val ALL: List<Command> = listOf(
        Command("plan", "Plan only, change nothing",
            "PLAN MODE. Do not create, edit, delete or run anything that changes state. Explore with read-only tools, then reply with a short numbered plan " +
                "(files to touch, steps, risks) and end by asking the user to approve. Start work only after they approve."),
        Command("review", "Review code without changing it",
            "REVIEW MODE. Read the relevant files and report real problems only, most serious first, each with the file, the line or snippet, and the fix. Change nothing."),
        Command("fix", "Find the root cause, then fix",
            "FIX MODE. Reproduce or locate the failure first. State the root cause in one sentence before changing code. Make the smallest change that fixes it, then verify it."),
        Command("test", "Run the build or tests and report",
            "TEST MODE. Run the project's build or tests with the terminal, read the output, and report exactly what passed and failed. Fix nothing unless asked."),
        Command("init", "Write JARVIS.md for this project",
            "INIT MODE. Explore the project, then write JARVIS.md at the workspace root: what the project is, how to build and test it, folder map, conventions, and things to avoid. Keep it under 80 lines."),
        Command("explain", "Explain how something works",
            "EXPLAIN MODE. Read the real code first, then explain it clearly and briefly with file names. Change nothing."),
        Command("simple", "Short answer, no tools unless needed",
            "SIMPLE MODE. Answer in 1 to 3 sentences. Use a tool only if the answer cannot be given without it.")
    )

    fun find(userText: String): Command? {
        val t = userText.trimStart()
        // Spoken form for voice and typing without a slash: "plan mode, build a game".
        if (!t.startsWith("/")) {
            val lower = t.lowercase()
            return ALL.firstOrNull { lower.startsWith(it.name + " mode") }
        }
        if (t.length < 2) return null
        val word = t.drop(1).takeWhile { !it.isWhitespace() }.lowercase()
        return ALL.firstOrNull { it.name == word }
    }

    fun directiveFor(userText: String): String =
        find(userText)?.let { "\n\n[COMMAND /${it.name}]\n${it.directive}" } ?: ""
}
