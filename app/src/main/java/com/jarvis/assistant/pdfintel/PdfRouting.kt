package com.jarvis.assistant.pdfintel

enum class PdfSelectionMode { AUTO, RECOMMEND, MANUAL }
enum class PdfMedium { DIGITAL, PRINT, HYBRID }

/** Everything the router needs to know about one request. All ids are validated against the catalogue by [PdfStyleRouter]. */
data class PdfRequestProfile(
    val familyId: String,
    val documentTypeId: String? = null,
    val subjectId: String? = null,
    val questionTypeId: String? = null,
    val medium: PdfMedium = PdfMedium.HYBRID,
    val explicitStyleId: String? = null,
    val preferDarkMode: Boolean = false,
    val preserveVerbatim: Boolean = false,
    val language: String = "English",
    val pageSize: String = "A4",
    val landscape: Boolean = false,
    /** Words from the request, audience and topic; matched against each style's best-use cases. */
    val keywords: Set<String> = emptySet(),
    /** Styles used for the user's latest PDFs, newest first. Automatic choices rotate away from them so documents do not all look alike. */
    val recentStyleIds: List<String> = emptyList(),
    /** 0..1 confidence of the classification that produced this profile. */
    val confidence: Double = 1.0,
)

data class PdfStyleRecommendation(
    val styleId: String,
    val styleName: String,
    /** 0..1 compatibility with the request (display value). */
    val score: Double,
    val reason: String,
    val printFriendly: Boolean,
)

data class PdfSelection(
    val styleId: String,
    val mode: PdfSelectionMode,
    /** Top compatible styles, best first. The chosen style is always among them in AUTO and RECOMMEND. */
    val ranked: List<PdfStyleRecommendation>,
    val subjectId: String?,
    val questionTypeId: String?,
    val documentTypeId: String?,
    val disclaimer: String?,
    val questionLocked: Boolean,
    val verbatimLocked: Boolean,
    /** Human readable notes about hard-rule effects, e.g. a print-safe substitution. */
    val notes: List<String>,
    /** One concise question to ask the user when confidence is low, or null. */
    val clarification: String?,
)

/**
 * Chooses a visual style. Every scoring component is normalised to 0..1 and combined with the weights from the compatibility matrix,
 * so the final score is itself 0..1. Hard rules are applied outside the score: they remove or substitute candidates, they are never
 * outvoted by it.
 */
class PdfStyleRouter(private val catalog: PdfCatalog) {

    fun select(profile: PdfRequestProfile, mode: PdfSelectionMode = PdfSelectionMode.AUTO): PdfSelection {
        val notes = mutableListOf<String>()
        val docType = catalog.documentType(profile.documentTypeId)
        val subjectId = profile.subjectId?.takeIf { catalog.subject(it) != null }
        val questionTypeId = profile.questionTypeId?.takeIf { catalog.questionType(it) != null }

        // Hard rule: print-safe. Screen-first styles are removed from the candidates; an explicit request for one is substituted.
        val printOnly = profile.medium == PdfMedium.PRINT
        // Hard rule: question-template lock. Styles that the question type forbids are never candidates.
        val forbidden = catalog.forbiddenStyles(questionTypeId)
        val candidates = catalog.styles.filter { (!printOnly || it.printFriendly) && it.id !in forbidden }

        val raw = candidates.map { style -> style to score(style, profile, subjectId, questionTypeId) }
        // Variety: among styles almost as suitable as the best, prefer the ones used least recently; styles outside that pool never win
        // just because they are new. An explicitly requested style is never rotated away.
        val bestRaw = raw.maxOf { it.second.total }
        val scored = raw.map { (style, sc) ->
            val seen = profile.recentStyleIds.indexOf(style.id)
            val recency = if (seen >= 0) (HISTORY_WINDOW - seen).coerceAtLeast(0).toDouble() / HISTORY_WINDOW else 0.0
            val inPool = sc.total >= bestRaw - POOL_MARGIN
            val adjusted = when {
                profile.recentStyleIds.isEmpty() || profile.explicitStyleId == style.id -> sc.total
                inPool -> sc.total - REPEAT_PENALTY * recency
                else -> sc.total - 1.0
            }
            style to sc.copy(total = adjusted)
        }.sortedWith(compareByDescending<Pair<PdfStyle, Scored>> { it.second.total }.thenBy { it.first.id })
        val ranked = scored.take(3).map { (style, s) ->
            PdfStyleRecommendation(style.id, style.name, s.total.coerceIn(0.0, 1.0), s.reason(), style.printFriendly)
        }

        var chosen = scored.first().first.id
        if (mode == PdfSelectionMode.MANUAL) {
            val wanted = profile.explicitStyleId
            when {
                wanted == null -> notes += "No style was picked in Manual mode, so the best match was used."
                catalog.style(wanted) == null -> notes += "Style \"$wanted\" does not exist, so the best match was used."
                else -> chosen = wanted
            }
        } else if (profile.explicitStyleId != null && catalog.style(profile.explicitStyleId) != null) {
            chosen = profile.explicitStyleId
        }
        if (chosen in forbidden) {
            notes += "${catalog.style(chosen)?.name ?: chosen} does not suit ${questionTypeId?.replace('_', ' ')} questions, so ${scored.first().first.name} is used."
            chosen = scored.first().first.id
        }
        val chosenStyle = catalog.style(chosen)
        if (printOnly && chosenStyle != null && !chosenStyle.printFriendly) {
            val sub = catalog.printSafeSubstitute(chosen) ?: PdfCatalog.DEFAULT_STYLE
            notes += "${chosenStyle.name} is a screen-first style, so ${catalog.style(sub)?.name ?: sub} is used for ink-safe printing."
            chosen = sub
        }

        val confidence = profile.confidence
        val clarification = if (confidence < LOW_CONFIDENCE && mode != PdfSelectionMode.MANUAL && profile.explicitStyleId == null)
            "I couldn't tell what kind of document this is. Is it study notes, an exam paper, a business document, or something else?" else null
        if (confidence < LOW_CONFIDENCE && clarification == null) notes += "Low classification confidence; a general-purpose style was kept."

        val disclaimer = PdfSafety.disclaimer(docType, subjectId)
        val locked = (questionTypeId in QUESTION_LOCKED) || (profile.documentTypeId in QUESTION_LOCKED)
        return PdfSelection(
            styleId = chosen, mode = mode, ranked = ranked, subjectId = subjectId, questionTypeId = questionTypeId,
            documentTypeId = docType?.id, disclaimer = disclaimer, questionLocked = locked,
            verbatimLocked = profile.preserveVerbatim, notes = notes, clarification = clarification,
        )
    }

    private data class Scored(val total: Double, val parts: List<Pair<String, Double>>) {
        fun reason(): String = parts.filter { it.second > 0 }.map { it.first }.ifEmpty { listOf("general-purpose compatibility") }.joinToString(", ")
    }

    private fun score(style: PdfStyle, p: PdfRequestProfile, subjectId: String?, questionTypeId: String?): Scored {
        val reasons = ArrayList<Pair<String, Double>>()

        // 1. Document category (0.30): position in the family's top list, else plain category membership.
        val top = catalog.familyTopStyles[p.familyId].orEmpty()
        val idx = top.indexOf(style.id)
        val category = when {
            idx >= 0 -> 0.7 + 0.3 * (1.0 - idx.toDouble() / top.size.coerceAtLeast(1))
            p.familyId in style.categories -> 0.45
            else -> 0.0
        }
        if (category > 0) reasons += (if (idx >= 0) "top choice for ${pretty(p.familyId)} documents" else "suits ${pretty(p.familyId)} documents") to category

        // 2. Subject affinity (0.25): rank in the subject's list. No subject gives every style the same neutral value.
        val subj = if (subjectId == null) NEUTRAL else catalog.subject(subjectId)!!.recommendedStyles.indexOf(style.id).let { if (it < 0) 0.0 else (1.0 - 0.15 * it).coerceAtLeast(0.4) }
        if (subjectId != null && subj > 0) reasons += "tailored for ${pretty(subjectId)}" to subj

        // 3. Question / document-type fit (0.20): explicit affinity tables, neutral when no rule applies.
        val fit = questionFit(style.id, questionTypeId, p.documentTypeId)
        if (fit > NEUTRAL) reasons += "fits ${pretty(questionTypeId ?: p.documentTypeId ?: "this layout")}" to fit

        // 4. Output medium (0.15).
        val medium = when (p.medium) {
            PdfMedium.PRINT -> 1.0 // only print-safe styles reach this point
            PdfMedium.DIGITAL -> if (p.preferDarkMode && style.darkMode) 1.0 else 0.7
            PdfMedium.HYBRID -> if (style.printFriendly) 0.8 else 0.3
        }
        if (p.medium == PdfMedium.PRINT) reasons += "print-safe contrast" to medium
        else if (p.medium == PdfMedium.HYBRID && style.printFriendly) reasons += "prints cleanly" to medium

        // 5. Audience, density and stated preferences (0.10): overlap of request keywords with the style's best-use cases.
        val useWords = style.bestUseCases.flatMap { words(it) }.toSet()
        val overlap = p.keywords.count { it in useWords }
        val pref = if (p.keywords.isEmpty()) NEUTRAL else (overlap / 2.0).coerceAtMost(1.0)
        if (overlap > 0) reasons += "matches your wording" to pref

        var total = W_CATEGORY * category + W_SUBJECT * subj + W_QUESTION * fit + W_MEDIUM * medium + W_PREF * pref

        // Soft preferences (additive after normalisation, as the matrix defines).
        if (p.preferDarkMode && p.medium != PdfMedium.PRINT && style.darkMode) { total += DARK_BOOST; reasons += "supports dark mode" to DARK_BOOST }
        if (p.explicitStyleId == style.id) { total += EXPLICIT_BOOST; reasons += "you asked for it" to EXPLICIT_BOOST }
        return Scored(total, reasons)
    }

    /** 0..1; [NEUTRAL] when no rule covers the request. Ids are validated by the catalogue tests. */
    private fun questionFit(styleId: String, questionTypeId: String?, docTypeId: String?): Double {
        for (rule in FIT_RULES) {
            if (questionTypeId in rule.questions || docTypeId in rule.docTypes) return if (styleId in rule.styles) 1.0 else rule.otherwise
        }
        return NEUTRAL
    }

    private fun pretty(id: String) = id.replace('_', ' ')
    private fun words(s: String) = s.lowercase().split(Regex("[^a-z]+")).filter { it.length > 3 }

    internal class FitRule(val questions: Set<String>, val docTypes: Set<String>, val styles: Set<String>, val otherwise: Double)

    companion object {
        const val W_CATEGORY = 0.30
        const val W_SUBJECT = 0.25
        const val W_QUESTION = 0.20
        const val W_MEDIUM = 0.15
        const val W_PREF = 0.10
        const val NEUTRAL = 0.5
        const val DARK_BOOST = 0.35
        const val EXPLICIT_BOOST = 0.5
        const val LOW_CONFIDENCE = 0.35
        const val REPEAT_PENALTY = 0.60
        const val POOL_MARGIN = 0.38
        const val HISTORY_WINDOW = 8

        /** Question types whose blueprint must be enforced and whose questions must not be altered. */
        val QUESTION_LOCKED = setOf("numerical_problem", "derivation", "mcq_collection", "five_mark_exam", "differentiate")

        internal val FIT_RULES = listOf(
            FitRule(setOf("mcq_collection"), setOf("mcq_collection"), setOf("exam_paper_official", "jarvis_hud_study", "minimal_monochrome"), 0.2),
            FitRule(emptySet(), setOf("formula_sheet", "last_minute_revision"), setOf("jarvis_hud_study", "dense_cheat_sheet", "bento_grid"), 0.2),
            FitRule(emptySet(), setOf("resume", "academic_cv"), setOf("ats_career_modern"), 0.1),
            FitRule(emptySet(), setOf("invoice", "quotation"), setOf("financial_ledger_corporate"), 0.1),
            FitRule(setOf("five_mark_exam", "short_answer", "numerical_problem", "derivation"), emptySet(), setOf("jarvis_hud_study", "textbook_editorial", "academic_formal"), 0.3),
            FitRule(setOf("essay"), emptySet(), setOf("elegant_serif_editorial", "modern_editorial", "academic_formal"), 0.0),
        )
    }
}
