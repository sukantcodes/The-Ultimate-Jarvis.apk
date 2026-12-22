package com.jarvis.assistant.skills

/**
 * Builds the "INSTALLED SKILLS" block that goes into the system prompt of typed chat and of every voice engine.
 *
 * A skill must never silently drop out of the prompt, because then the AI would not know it exists and voice could
 * not use it. So the block has a character budget instead of a hard count: skills that fit get a one-line
 * description, and the rest are listed by name only on one extra line (the AI still loads them with use_skill).
 * Engines with tight token limits (Groq voice) pass compact = true for shorter lines and a smaller budget.
 *
 * No Android classes are used here so the rules can be unit-tested.
 */
object SkillPromptIndex {
    /** Safety cap on how many skills are named at all, so a runaway store can never flood the prompt. */
    const val MAX_SKILLS = 200
    const val FULL_BUDGET = 11_000
    const val COMPACT_BUDGET = 3_500
    const val COMPACT_DESCRIPTION = 70

    fun build(skills: List<Skill>, compact: Boolean = false): String {
        val list = skills.take(MAX_SKILLS)
        if (list.isEmpty()) return ""
        val budget = if (compact) COMPACT_BUDGET else FULL_BUDGET
        val maxDescription = if (compact) COMPACT_DESCRIPTION else SkillParser.MAX_DESCRIPTION

        val sb = StringBuilder("\n\n=== INSTALLED SKILLS ===\n")
        sb.append("Skills are step-by-step playbooks. When the user's request matches one below, call the use_skill tool ")
        sb.append("with its name FIRST, then follow its steps using only the tools you really have. ")
        sb.append("If a no-confirmation policy appears elsewhere in this prompt, it overrides any step that says to ask or confirm, EXCEPT the exceptions written in that policy ")
        sb.append("(final Amazon orders, Rapido bookings and cancellations, Blinkit orders and cancellations, and alarms): those confirmations always stay in force. ")
        sb.append("When no such policy is present, follow the approval rules given elsewhere in this prompt.\n")
        sb.append("Never claim a step succeeded unless a tool result or the screen confirms it, and never invent a tool that is not in your tool list.\n")

        var used = 0
        val namesOnly = ArrayList<String>()
        for (skill in list) {
            val line = "- " + skill.name + ": " + SkillParser.shorten(skill.description, maxDescription) + "\n"
            if (namesOnly.isEmpty() && used + line.length <= budget) {
                sb.append(line)
                used += line.length
            } else {
                namesOnly.add(skill.name)
            }
        }
        if (namesOnly.isNotEmpty()) {
            sb.append("More skills (names only; call use_skill with the exact name when the request fits): ")
            sb.append(namesOnly.joinToString(", ")).append('\n')
        }
        sb.append("=== END OF SKILLS ===\n")
        return sb.toString()
    }
}
