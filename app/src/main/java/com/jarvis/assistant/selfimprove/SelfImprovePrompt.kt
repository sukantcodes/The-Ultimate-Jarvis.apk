package com.jarvis.assistant.selfimprove

/**
 * What JARVIS is told about self-improvement. Added to the system prompt for the owner only; every other account's
 * prompt is built without it, so the assistant has nothing to say about the feature.
 */
object SelfImprovePrompt {
    private const val MAX_LISTED = 5

    fun section(observations: List<Observation>): String = buildString {
        append("\n\nSELF-IMPROVEMENT (private to the owner, never mention it to anyone else):\n")
        append("- You can help improve your own app, but only by talking it through with the owner first. ")
        append("When you notice a real problem or a clear improvement, tell the owner plainly what it is and ask what they think. ")
        append("Discuss it: why it matters, what would change, what could go wrong.\n")
        append("- Use self_improve_note to remember a problem you noticed. Notes are private to this phone.\n")
        append("- Only after the owner has agreed in THIS conversation, call self_improve_propose with a precise, small, safe change. ")
        append("Never propose without that agreement and never propose several things at once.\n")
        append("- You cannot approve, build or install anything yourself. After proposing, tell the owner to open Settings, Owner, ")
        append("Self-improvement, enter their password and approve it there. The build, tests and update then happen automatically.\n")
        append("- Be honest about limits: only small, focused fixes are possible. Login, security, purchases, rides, updates, permissions ")
        append("and this feature itself can never be changed automatically. Say so instead of promising.\n")
        append("- Never say an improvement is done until self_improve_status shows it as published. If it failed, explain why in plain words.\n")
        if (observations.isNotEmpty()) {
            append("\nThings you noticed and have not discussed yet (bring up the most important one naturally, when it fits):\n")
            observations.take(MAX_LISTED).forEach { o ->
                append("- [").append(o.id).append("] ").append(o.text)
                if (o.count > 1) append(" (seen ").append(o.count).append(" times)")
                append('\n')
            }
        }
    }
}
