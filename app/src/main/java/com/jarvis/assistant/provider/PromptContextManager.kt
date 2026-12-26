package com.jarvis.assistant.provider

import java.util.Locale
import kotlin.math.max

/**
 * Classifies what the user actually wants from a short OR very long prompt (Feature 10).
 */
enum class TaskIntent {
    EXECUTE,
    EXPLAIN,
    DISCUSS,
    GENERATE_PROMPT,
    MODIFY_PROJECT,
    REVIEW,
    QUESTION,
    CONTINUE;

    val expectsAction: Boolean
        get() = this == EXECUTE || this == MODIFY_PROJECT || this == CONTINUE
}

/**
 * Structured objective & constraint specification extracted from the beginning, middle,
 * and end of a user prompt so multi-part long prompts never lose early requirements
 * or drift into unrelated topics.
 */
data class TaskSpecification(
    val intent: TaskIntent,
    val primaryObjective: String,
    val deliverables: List<String>,
    val requirements: List<String>,
    val constraints: List<String>,
    val exclusions: List<String>,
    val ambiguities: List<String>,
    val totalLengthChars: Int,
    val relevantDomains: Set<ScopedDomain>
) {
    fun formatFocusAnchor(): String = buildString {
        appendLine("\n[LONG-PROMPT & INTENT ANCHOR — STRICT ADHERENCE REQUIRED]")
        appendLine("Detected Intent: ${intent.name}" + if (intent.expectsAction) " (ACTION WORKFLOW REQUIRED — DO NOT RESPOND WITH UNRELATED DISCUSSION)" else "")
        appendLine("Primary Objective: $primaryObjective")
        if (deliverables.isNotEmpty()) {
            appendLine("Expected Deliverables: ${deliverables.joinToString("; ")}")
        }
        if (requirements.isNotEmpty()) {
            appendLine("Key Requirements Captured (${requirements.size} clauses from full prompt):")
            requirements.forEachIndexed { idx, req -> appendLine("  ${idx + 1}. $req") }
        }
        if (constraints.isNotEmpty()) {
            appendLine("Technical & Design Constraints:")
            constraints.forEach { appendLine("  - $it") }
        }
        if (exclusions.isNotEmpty()) {
            appendLine("EXPLICIT EXCLUSIONS (DO NOT DO THESE):")
            exclusions.forEach { appendLine("  - $it") }
        }
        if (ambiguities.isNotEmpty()) {
            appendLine("Detected Potential Conflicts / Missing Info (clarify concisely ONLY if blocking):")
            ambiguities.forEach { appendLine("  - $it") }
        }
        append("Stay 100% anchored to this specification across every tool call and final response. Verify all items above before finishing.")
    }

    /** Short reminder re-injected every 5 rounds or after context compaction so the goal never drifts. */
    fun formatCompactReminder(): String = buildString {
        append("[GOAL REMINDER] Intent: ${intent.name}. Objective: ${primaryObjective.take(200)}")
        if (deliverables.isNotEmpty()) append(" | Deliverables: ${deliverables.take(4).joinToString(", ")}")
        if (constraints.isNotEmpty()) append(" | Constraints: ${constraints.take(4).joinToString("; ") { it.take(90) }}")
        if (exclusions.isNotEmpty()) append(" | DO NOT: ${exclusions.take(4).joinToString("; ") { it.take(90) }}")
    }
}

enum class ScopedDomain {
    STUDY_BOARD,
    GOOGLE_MAPS,
    APP_SETTINGS,
    GMAIL,
    IMAGE_GENERATION,
    PRESENTATION,
    BROWSER_AUTOMATION,
    FILES_ORGANIZER,
    SELF_IMPROVE,
    CODING_WEB
}

data class CompletionAudit(
    val allClear: Boolean,
    val missingDeliverables: List<String>,
    val unresolvedFailures: List<String>,
    val note: String?
)

data class ContextBudgetReport(
    val systemTokens: Int,
    val toolSystemTokens: Int,
    val toolSchemaTokens: Int,
    val attachmentTokens: Int,
    val summaryTokens: Int,
    val historyTokens: Int,
    val userTokens: Int,
    val maxInputTokens: Int,
    val effectiveContextTokens: Long
) {
    val totalInputTokens: Int
        get() = systemTokens + toolSystemTokens + toolSchemaTokens + attachmentTokens + summaryTokens + historyTokens + userTokens

    fun toDebugLine(): String =
        "ctx=$totalInputTokens/$maxInputTokens (win=$effectiveContextTokens) sys=$systemTokens toolSys=$toolSystemTokens schemas=$toolSchemaTokens att=$attachmentTokens sum=$summaryTokens hist=$historyTokens user=$userTokens"
}

sealed class ContextFitResult {
    data class Ready(
        val messages: List<ChatMessage>,
        val summarizedTurnsCount: Int,
        val estimatedInputTokens: Int,
        val droppedTurns: List<StoredTurn> = emptyList(),
        val budgetReport: ContextBudgetReport? = null
    ) : ContextFitResult()

    data class ExceedsModelCapacity(
        val estimatedPromptTokens: Int,
        val availableCapacityTokens: Int,
        val reason: String
    ) : ContextFitResult()
}

/**
 * Solves Feature 10 (Long Prompt Understanding & Task Execution Reliability):
 *  1. Reads and extracts goals, constraints, exclusions & deliverables across the ENTIRE prompt (start, middle, end).
 *  2. Accurately preserves TaskIntent without flipping action requests into chat explanations.
 *  3. Scopes system instructions and history so unrelated domain prompts (Maps/StudyBoard/SelfImprove) don't pollute complex prompts.
 *  4. Explicitly checks token capacity against ModelInfo.contextWindow instead of silently slicing away user instructions.
 */
object PromptContextManager {

    private val CONTINUE_PREFIX = Regex("""^\s*(?:continue|resume|carry on|keep going|aage badho|jari rakho)\b""", RegexOption.IGNORE_CASE)
    private val MODIFY_VERBS = Regex("""\b(fix|modify|update|edit|refactor|debug|patch|change|improve|upgrade|add\s+to|remove\s+from)\b""", RegexOption.IGNORE_CASE)
    private val EXECUTE_VERBS = Regex("""\b(create|build|make|develop|implement|generate|write|design|deploy|organize|search\s+and|automate|convert|export|set\s+up|setup)\b""", RegexOption.IGNORE_CASE)
    private val PROMPT_GEN_HINT = Regex("""\b(generate\s+(?:a|an)\s+prompt|write\s+(?:a|an)\s+prompt|prompt\s+for|enhance\s+(?:my|this)\s+prompt|improve\s+(?:my|this)\s+prompt)\b""", RegexOption.IGNORE_CASE)
    private val REVIEW_HINT = Regex("""\b(review|audit|inspect|critique|check\s+for\s+bugs|evaluate)\b""", RegexOption.IGNORE_CASE)
    private val EXPLAIN_HINT = Regex("""^\s*(explain|what\s+is|what\s+are|how\s+does|how\s+do|why\s+does|why\s+is|describe|tell\s+me\s+about|summarize|compare)\b""", RegexOption.IGNORE_CASE)
    private val DISCUSS_HINT = Regex("""\b(let'?s\s+discuss|what\s+do\s+you\s+think|brainstorm|pros\s+and\s+cons|opinions?\s+on)\b""", RegexOption.IGNORE_CASE)
    private val QUESTION_START = Regex("""^\s*(who|what|when|where|why|which|how|is|are|can|could|does|do)\b""", RegexOption.IGNORE_CASE)

    private val EXCLUSION_LINE = Regex("""(?i)\b(do\s+not|don't|never|avoid|exclude|without|no\s+(?:todo|placeholders?|stubs?|mock|tailwind|framework|frameworks|external\s+libs?)|must\s+not)\b""")
    private val CONSTRAINT_LINE = Regex("""(?i)\b(must|require[sd]?|strictly|only\s+use|compatible\s+with|budget|responsive|320px|min(?:imum)?|max(?:imum)?|preserve|keep\s+existing|target)\b""")
    private val BULLET_OR_STEP = Regex("""^\s*(?:[-*•]|\d{1,2}[.)]|section\s+\d+[:—-])\s+(.+)$""", RegexOption.IGNORE_CASE)

    fun detectScopedDomains(text: String): Set<ScopedDomain> {
        val t = text.lowercase(Locale.ROOT)
        val out = LinkedHashSet<ScopedDomain>()
        if (Regex("""\b(study\s*board|flashcard|checkup\s+quiz|teach\s+me\s+on\s+board)\b""").containsMatchIn(t)) out += ScopedDomain.STUDY_BOARD
        if (Regex("""\b(google\s*maps|on\s+maps|open\s+maps|maps\s+app|directions|navigate\s+to|nearby|nearest|route|traffic|commute)\b""").containsMatchIn(t)) out += ScopedDomain.GOOGLE_MAPS
        if (Regex("""\b(jarvis\s+setting|app_settings|theme\s+in\s+jarvis|change\s+jarvis|app_overview)\b""").containsMatchIn(t)) out += ScopedDomain.APP_SETTINGS
        if (Regex("""\b(gmail|email|inbox|thread|newsletter|mandate)\b""").containsMatchIn(t)) out += ScopedDomain.GMAIL
        if (Regex("""\b(image|picture|photo|logo|wallpaper|illustration|flux|draw|paint)\b""").containsMatchIn(t)) out += ScopedDomain.IMAGE_GENERATION
        if (Regex("""\b(presentation|powerpoint|pptx|pitch\s+deck|slide\s+deck|slides)\b""").containsMatchIn(t)) out += ScopedDomain.PRESENTATION
        if (Regex("""\b(browser|chromium|playwright|dom\s+inspect|screenshot|open_url|web\s+preview|test\s+website|this\s+page|current\s+page|current\s+website|this\s+site|this\s+tab|read\s+(?:this|the)\s+page|what(?:'s|\s+is)\s+written|go\s+back|go\s+forward|reload\s+page|is\s+page|ye\s+page|kya\s+likha|page\s+padho)\b""").containsMatchIn(t)) out += ScopedDomain.BROWSER_AUTOMATION
        if (Regex("""\b(organize\s+files|downloads|duplicate\s+(?:files|images)|usb\s+otg|sdcard|whatsapp.*send|send.*pdf)\b""").containsMatchIn(t)) out += ScopedDomain.FILES_ORGANIZER
        if (Regex("""\b(self[- ]improve|jarvis\s+source|app_blueprint|patch\s+jarvis)\b""").containsMatchIn(t)) out += ScopedDomain.SELF_IMPROVE
        if (Regex("""\b(website|web\s*app|html|css|javascript|kotlin|python|code|script|api|database|app|three\.js|webgl)\b""").containsMatchIn(t)) out += ScopedDomain.CODING_WEB
        return out
    }

    fun classifyIntent(text: String): TaskIntent {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return TaskIntent.QUESTION
        if (CONTINUE_PREFIX.containsMatchIn(trimmed) && trimmed.length < 400) return TaskIntent.CONTINUE
        if (PROMPT_GEN_HINT.containsMatchIn(trimmed)) return TaskIntent.GENERATE_PROMPT

        // Explicit action verbs win even on multi-paragraph prompts.
        val hasModify = MODIFY_VERBS.containsMatchIn(trimmed)
        val hasExecute = EXECUTE_VERBS.containsMatchIn(trimmed)
        val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val firstLine = lines.firstOrNull().orEmpty()

        // Pure short explanation/question?
        if (trimmed.length < 280 && !hasExecute && !hasModify) {
            if (EXPLAIN_HINT.containsMatchIn(firstLine)) return TaskIntent.EXPLAIN
            if (DISCUSS_HINT.containsMatchIn(trimmed)) return TaskIntent.DISCUSS
            if (REVIEW_HINT.containsMatchIn(firstLine)) return TaskIntent.REVIEW
            if (QUESTION_START.containsMatchIn(firstLine) || trimmed.endsWith("?")) return TaskIntent.QUESTION
        }

        return when {
            MODIFY_VERBS.containsMatchIn(firstLine) || (hasModify && !hasExecute) -> TaskIntent.MODIFY_PROJECT
            hasExecute || hasModify -> TaskIntent.EXECUTE
            REVIEW_HINT.containsMatchIn(trimmed) -> TaskIntent.REVIEW
            DISCUSS_HINT.containsMatchIn(trimmed) -> TaskIntent.DISCUSS
            EXPLAIN_HINT.containsMatchIn(firstLine) -> TaskIntent.EXPLAIN
            else -> TaskIntent.QUESTION
        }
    }

    /**
     * Parses start, middle, and end of [text] to extract every requirement, deliverable,
     * constraint, exclusion, and potential conflict/ambiguity.
     */
    fun extractSpecification(text: String): TaskSpecification {
        val trimmed = text.trim()
        val intent = classifyIntent(trimmed)
        val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val domains = detectScopedDomains(trimmed)

        // Primary objective spans first non-trivial summary sentence + explicit objective markers anywhere
        val headSummary = lines.take(4).joinToString(" ").replace(Regex("\\s+"), " ").take(260)
        val tailSummary = if (lines.size > 6) lines.last().take(160) else ""
        val primaryObjective = if (tailSummary.isNotBlank() && !headSummary.contains(tailSummary, ignoreCase = true) && EXECUTE_VERBS.containsMatchIn(tailSummary)) {
            "$headSummary (plus closing requirement: $tailSummary)"
        } else {
            headSummary
        }.ifBlank { trimmed.take(260) }

        val requirements = LinkedHashSet<String>()
        val constraints = LinkedHashSet<String>()
        val exclusions = LinkedHashSet<String>()
        val deliverables = LinkedHashSet<String>()

        // Split long comma/semicolon/" and " run-on instructions as well as multiline bullet lists
        val candidateClauses = ArrayList<String>()
        for (line in lines) {
            val bullet = BULLET_OR_STEP.find(line)
            if (bullet != null) {
                candidateClauses += bullet.groupValues[1].trim()
            } else {
                // Split multi-sentence lines cleanly
                line.split(Regex("""(?<=[.!?;])\s+""")).forEach { s ->
                    if (s.isNotBlank()) candidateClauses += s.trim()
                }
            }
        }

        // Preserve ALL explicit exclusions and constraints first so critical rules in the middle are never lost,
        // then sample remaining clauses uniformly across start, middle, and end (up to 24 items).
        val remainingClauses = ArrayList<String>()
        for (clause in candidateClauses) {
            val clean = clause.take(220)
            when {
                EXCLUSION_LINE.containsMatchIn(clean) -> if (exclusions.size < 16) exclusions += clean
                CONSTRAINT_LINE.containsMatchIn(clean) -> if (constraints.size < 16) constraints += clean
                else -> remainingClauses += clean
            }
        }
        val sampled = if (remainingClauses.size <= 24) remainingClauses else {
            val step = remainingClauses.size / 24.0
            (0 until 24).map { i -> remainingClauses[(i * step).toInt().coerceAtMost(remainingClauses.lastIndex)] }
        }
        for (clean in sampled) {
            if (requirements.size < 24 && (clean.length >= 12 || EXECUTE_VERBS.containsMatchIn(clean))) {
                requirements += clean
            }
        }

        // Deliverable heuristics
        val deliverablePatterns = listOf(
            "\\.html|website|web app|landing page" to "Interactive Web Application / HTML project",
            "\\.pptx|presentation|slide deck|powerpoint" to "PowerPoint (.pptx) Presentation / Studio Deck",
            "\\.pdf\\b|pdf report" to "PDF Document",
            "\\.docx\\b|word document" to "DOCX Document",
            "\\.xlsx\\b|spreadsheet|excel" to "XLSX Spreadsheet",
            "image|picture|logo|poster|illustration|wallpaper" to "Generated Image (FLUX)",
            "unit test|test suite|tests" to "Automated Tests & Verification",
            "kotlin|android|activity|service|module" to "Android Kotlin Source Implementation"
        )
        val lower = trimmed.lowercase(Locale.ROOT)
        for ((pattern, label) in deliverablePatterns) {
            if (Regex(pattern).containsMatchIn(lower) && !EXCLUSION_LINE.containsMatchIn(pattern)) {
                deliverables += label
            }
        }

        // Contradiction / ambiguity detection
        val ambiguities = detectAmbiguities(lower)

        return TaskSpecification(
            intent = intent,
            primaryObjective = primaryObjective,
            deliverables = deliverables.toList(),
            requirements = requirements.toList(),
            constraints = constraints.toList(),
            exclusions = exclusions.toList(),
            ambiguities = ambiguities,
            totalLengthChars = trimmed.length,
            relevantDomains = domains
        )
    }

    internal fun detectAmbiguities(lower: String): List<String> {
        val out = mutableListOf<String>()
        if ((lower.contains("no backend") || lower.contains("static html only") || lower.contains("offline only")) &&
            (lower.contains("live database") || lower.contains("user authentication server") || lower.contains("node.js api"))
        ) {
            out += "Conflicting architecture: both 'static/no backend' and 'server/database' were mentioned."
        }
        if (lower.contains("no external libraries") && (lower.contains("react") || lower.contains("tailwind") || lower.contains("three.js"))) {
            out += "Conflicting dependency constraint: 'no external libraries' vs external framework usage."
        }
        if ((lower.contains("delete") || lower.contains("remove all")) && lower.contains("keep everything") && lower.length < 300) {
            out += "Potential ambiguity between deleting items and preserving everything."
        }
        if (lower.matches(Regex("""^create\s+(?:a|an)\s+(website|app|presentation|document)\s+for\s+my\s+\w+\.?$"""))) {
            out += "Underspecified brief: audience, style, and core features/sections are not specified."
        }
        return out
    }

    /**
     * Scopes JARVIS's base system prompt by pruning unrelated domain sections (e.g. Maps/StudyBoard)
     * when the user prompt has zero overlap with them, saving thousands of noisy tokens on long tasks.
     */
    fun buildScopedSystemPrompt(baseSystemPrompt: String, userText: String): String {
        val domains = detectScopedDomains(userText)
        var scoped = baseSystemPrompt
        if (ScopedDomain.GOOGLE_MAPS !in domains) {
            scoped = scoped.replace(Regex("""\n*\[GOOGLE MAPS\]:[^\n]*"""), "")
        }
        if (ScopedDomain.STUDY_BOARD !in domains) {
            scoped = scoped.replace(Regex("""\n*\[STUDY BOARD\]:[^\n]*"""), "")
        }
        if (ScopedDomain.APP_SETTINGS !in domains && userText.length > 260) {
            scoped = scoped.replace(Regex("""\n*\[YOUR OWN APP\]:[^\n]*"""), "")
        }
        return scoped
    }

    /**
     * Builds model messages while protecting the current user prompt from silent truncation and
     * explicitly checking against the active model's context window (Feature 10 Test 5).
     */
    fun buildContextSafely(
        history: List<StoredTurn>,
        newText: String,
        attachments: List<ChatAttachment>,
        systemText: String,
        tokenMode: TokenMode,
        modelContextTokens: Long,
        toolSchemaTokens: Int = 0,
        toolSystemTokens: Int = 0,
        attachmentTokens: Int = ModelContextWindows.estimateAttachmentTokens(attachments),
        priorSummary: String? = null,
        modelId: String = ""
    ): ContextFitResult {
        val effectiveContextTokens = ModelContextWindows.resolve(modelId, modelContextTokens)
        // Leave headroom for model output generation (~25%, between 1024 and 16384 tokens).
        val outputHeadroom = minOf(max(1024L, effectiveContextTokens / 4L), 16_384L)
        val maxInputTokens = (effectiveContextTokens - outputHeadroom).coerceAtLeast(2_048L)

        val sysTokens = TokenEstimator.estimate(systemText)
        val userTokens = TokenEstimator.estimate(newText)
        val requiredTokens = sysTokens + toolSystemTokens + toolSchemaTokens + attachmentTokens + userTokens

        if (requiredTokens > maxInputTokens) {
            return ContextFitResult.ExceedsModelCapacity(
                estimatedPromptTokens = requiredTokens,
                availableCapacityTokens = maxInputTokens.toInt(),
                reason = "This prompt plus required context (~$requiredTokens tokens: system $sysTokens + tool rules $toolSystemTokens + tool schemas $toolSchemaTokens + attachments $attachmentTokens + prompt $userTokens) exceeds this model's safe input capacity (~$maxInputTokens tokens of $effectiveContextTokens window). Split it into smaller parts or switch to a larger-context model — JARVIS will never silently discard part of your instructions."
            )
        }

        // Convert remaining token budget into char budget cleanly without starving current prompt or tool schemas.
        val remainingTokensForHistory = (maxInputTokens - requiredTokens).toInt().coerceAtLeast(0)
        val historyCharBudget = minOf(tokenMode.budgetChars, (remainingTokensForHistory * 3.6).toInt())

        val cleanHistory = history.filter {
            it.assistant.isNotBlank() &&
                !it.assistant.startsWith(ProviderChatEngine.ERROR_PREFIX) &&
                !it.assistant.contains("\n\n" + ProviderChatEngine.ERROR_PREFIX)
        }

        val totalHistoryChars = cleanHistory.sumOf { it.user.length + it.assistant.length }
        val needsSummary = totalHistoryChars > historyCharBudget
        // Reserve summary budget FIRST so older turns never vanish silently when recent turns fill budget exactly.
        val reservedSummaryChars = if (needsSummary && historyCharBudget >= 800) {
            minOf(2_800, historyCharBudget / 4)
        } else 0
        var budgetLeft = (historyCharBudget - reservedSummaryChars).coerceAtLeast(0)

        val kept = ArrayList<StoredTurn>()
        val dropped = ArrayList<StoredTurn>()
        var hitBoundary = false

        // Strictly contiguous newest-first selection: once a turn does not fit, ALL older turns go into summary.
        for (turn in cleanHistory.asReversed()) {
            if (hitBoundary) {
                dropped += turn
                continue
            }
            val cost = turn.user.length + turn.assistant.length
            if (cost <= budgetLeft) {
                kept += turn
                budgetLeft -= cost
            } else {
                hitBoundary = true
                dropped += turn
            }
        }

        val out = ArrayList<ChatMessage>()
        val droppedOrdered = dropped.asReversed()
        var summaryTokens = 0
        if (droppedOrdered.isNotEmpty()) {
            val summaryBudget = (reservedSummaryChars + budgetLeft).coerceAtLeast(240)
            val summaryText = if (!priorSummary.isNullOrBlank()) {
                priorSummary.trim().take(summaryBudget)
            } else {
                buildHistorySummary(droppedOrdered, maxChars = summaryBudget)
            }
            if (summaryText.isNotBlank()) {
                summaryTokens = TokenEstimator.estimate(summaryText)
                out += ChatMessage(ChatRole.USER, summaryText)
                // Neutral turn boundary marker avoids giving the model false confidence it has verbatim recall.
                out += ChatMessage(ChatRole.ASSISTANT, "[Earlier context noted.]")
            }
        }
        var historyTokens = 0
        for (turn in kept.asReversed()) {
            historyTokens += TokenEstimator.estimate(turn.user) + TokenEstimator.estimate(turn.assistant)
            out += ChatMessage(ChatRole.USER, turn.user)
            out += ChatMessage(ChatRole.ASSISTANT, turn.assistant)
        }
        out += ChatMessage(ChatRole.USER, newText, attachments)
        val report = ContextBudgetReport(
            systemTokens = sysTokens,
            toolSystemTokens = toolSystemTokens,
            toolSchemaTokens = toolSchemaTokens,
            attachmentTokens = attachmentTokens,
            summaryTokens = summaryTokens,
            historyTokens = historyTokens,
            userTokens = userTokens,
            maxInputTokens = maxInputTokens.toInt(),
            effectiveContextTokens = effectiveContextTokens
        )
        return ContextFitResult.Ready(
            messages = out,
            summarizedTurnsCount = droppedOrdered.size,
            estimatedInputTokens = report.totalInputTokens,
            droppedTurns = droppedOrdered,
            budgetReport = report
        )
    }

    private fun buildHistorySummary(turns: List<StoredTurn>, maxChars: Int): String =
        HistoryCompactor.buildDeterministicStructuredSummary(turns, maxChars)

    /** Compares execution ledger & response against [spec] before marking a task finished. */
    fun auditCompletion(spec: TaskSpecification, answerText: String, ledger: ExecutionLedger): CompletionAudit {
        val records = ledger.snapshotRecords()
        val unresolvedFailures = records
            .filter { it.status == OpStatus.FAILED }
            .map { "${it.toolName}(${it.target}): ${it.lastError ?: "failed"}" }

        val missing = mutableListOf<String>()
        if (spec.intent.expectsAction && records.isEmpty() && answerText.isNotBlank()) {
            // Only flag if action deliverables required tools but none executed
            if (spec.deliverables.any { it.contains("Web") || it.contains("PDF") || it.contains("DOCX") || it.contains("Presentation") || it.contains("Kotlin") }) {
                missing += "Requested creation/execution deliverables were discussed in text instead of produced with tools."
            }
        }
        val note = if (unresolvedFailures.isNotEmpty() || missing.isNotEmpty()) {
            buildString {
                if (unresolvedFailures.isNotEmpty()) {
                    append("\n\n**Unresolved Issues (Verified):**\n")
                    unresolvedFailures.forEach { append("- ").append(it).append('\n') }
                }
                if (missing.isNotEmpty()) {
                    append("\n**Incomplete Requirements:**\n")
                    missing.forEach { append("- ").append(it).append('\n') }
                }
            }.trimEnd()
        } else null

        return CompletionAudit(
            allClear = unresolvedFailures.isEmpty() && missing.isEmpty(),
            missingDeliverables = missing,
            unresolvedFailures = unresolvedFailures,
            note = note
        )
    }
}
