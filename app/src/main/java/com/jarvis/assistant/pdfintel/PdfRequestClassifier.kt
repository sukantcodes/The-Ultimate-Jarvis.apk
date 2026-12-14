package com.jarvis.assistant.pdfintel

/** Result of reading a chat request: what kind of PDF is wanted and which settings were stated rather than assumed. */
data class PdfClassification(
    val profile: PdfRequestProfile,
    val documentTypeName: String?,
    val fidelity: PdfFidelityChoice,
    val orientationStated: Boolean,
    val pageSizeStated: Boolean,
    val mediumStated: Boolean,
    val detectedScript: String,
)

/**
 * Deterministic, offline classification of a chat request. It needs no model call, so style routing works immediately and a
 * provider failure can never stop the PDF from being routed. Signals come from the catalogue (document type names, question
 * intent signals) plus a small subject keyword table.
 */
class PdfRequestClassifier(private val catalog: PdfCatalog) {

    fun classify(request: String, hasSourceDocument: Boolean = false, uiPageSize: String? = null, uiMedium: PdfMedium? = null): PdfClassification {
        val text = request.lowercase().replace('-', ' ').replace('_', ' ')
        val doc = detectDocType(text)
        val subject = detectSubject(text)
        val detectedQuestion = detectQuestionType(text)
        val family = doc?.first?.familyId ?: inferFamily(subject, detectedQuestion, text)
        val question = detectedQuestion ?: defaultQuestionType(doc?.first?.id, family, hasSourceDocument)
        val fidelity = detectFidelity(text, hasSourceDocument)
        val medium = uiMedium ?: detectMedium(text)
        val mediumStated = uiMedium != null || mediumWords.containsMatchIn(text)
        val size = uiPageSize ?: detectPageSize(text)
        val landscape = Regex("\\blandscape\\b").containsMatchIn(text)
        val explicitStyle = catalog.styles.firstOrNull { st -> text.contains(st.name.lowercase()) || text.contains(st.id.replace('_', ' ')) }?.id
        val dark = Regex("\\bdark( mode| theme)?\\b").containsMatchIn(text) && medium != PdfMedium.PRINT
        val script = detectScript(request)
        val keywords = text.split(Regex("[^a-z]+")).filter { it.length > 3 && it !in STOP }.toSet()

        var conf = 0.2
        if (doc != null) conf += 0.4 * doc.second
        if (subject != null) conf += 0.2
        if (detectedQuestion != null) conf += 0.15
        if (explicitStyle != null) conf += 0.3
        val profile = PdfRequestProfile(
            familyId = family, documentTypeId = doc?.first?.id, subjectId = subject, questionTypeId = question, medium = medium,
            explicitStyleId = explicitStyle, preferDarkMode = dark, preserveVerbatim = fidelity.mode == PdfFidelity.VERBATIM,
            language = LANGUAGE_BY_SCRIPT[script] ?: "English", pageSize = size, landscape = landscape, keywords = keywords,
            confidence = conf.coerceIn(0.0, 1.0),
        )
        return PdfClassification(profile, doc?.first?.name, fidelity, landscape, uiPageSize != null || pageSizeWords.containsMatchIn(text), mediumStated, script)
    }

    /** Best document type and its 0..1 match strength, or null when nothing in the catalogue is mentioned. */
    private fun detectDocType(text: String): Pair<PdfDocType, Double>? {
        var best: Triple<PdfDocType, Double, Int>? = null
        val classLevel = Regex("\\bclass (\\d{1,2}|ix|x|xi|xii)\\b").containsMatchIn(text)
        for (d in catalog.documentTypes) {
            // "Class 11 chemistry notes" is a board-syllabus notes request even though no catalogue phrase names it.
            if (d.id == "ncert_notes" && classLevel && containsWord(text, "notes")) {
                val score = 10 + 18
                if (best == null || score > best.third) best = Triple(d, 0.7, score)
            }
            val phrases = buildList {
                add(d.id.replace('_', ' '))
                add(d.name.lowercase().replace('-', ' ').substringBefore('(').trim())
                DOC_SYNONYMS[d.id]?.let { addAll(it.map { p -> p.replace('-', ' ') }) }
            }.filter { it.length >= 3 }
            val hit = phrases.filter { containsWord(text, it) }.maxWithOrNull(compareBy({ it.split(' ').size }, { it.length })) ?: continue
            val words = hit.split(' ').size
            // More words = more specific. A priority bonus resolves overlaps such as "question bank of MCQs".
            var score = words * 10 + hit.length / 4 + (DOC_PRIORITY[d.id] ?: 0)
            if (classLevel && d.id == "ncert_notes") score += 8
            if (best == null || score > best.third) best = Triple(d, (0.6 + 0.4 * (words.coerceAtMost(3) / 3.0)), score)
        }
        return best?.let { it.first to it.second }
    }

    private fun detectSubject(text: String): String? {
        var bestId: String? = null
        var bestScore = 0
        for ((id, words) in SUBJECT_WORDS) {
            if (catalog.subject(id) == null) continue
            // A word that names the subject itself counts three times a topic word, so "chemistry notes on thermodynamics" is chemistry.
            val nameWords = id.split('_').toSet() + words.take(1)
            var score = 0
            for (w in words) if (containsWord(text, w)) score += if (w in nameWords) 3 else 1
            if (score > bestScore) { bestScore = score; bestId = id }
        }
        return bestId
    }

    /** The question blueprint that normally goes with a kind of document when the request names none. */
    private fun defaultQuestionType(docTypeId: String?, family: String, hasSource: Boolean): String? = when {
        docTypeId != null && DEFAULT_QUESTION[docTypeId] != null -> DEFAULT_QUESTION[docTypeId]
        hasSource && family == "academic_research" -> "multi_topic_document"
        family == "academic_research" -> "research_question"
        else -> null
    }?.takeIf { catalog.questionType(it) != null }

    private fun detectQuestionType(text: String): String? {
        var best: Pair<String, Int>? = null
        for (q in catalog.questionTypes) {
            val hit = q.signals.filter { it.isNotBlank() && containsWord(text, it) }.maxByOrNull { it.length } ?: continue
            if (best == null || hit.length > best.second) best = q.id to hit.length
        }
        return best?.first
    }

    private fun inferFamily(subject: String?, question: String?, text: String): String = when {
        Regex("\\b(academic|research|scholarly|journal|thesis|dissertation|literature review)\\b").containsMatchIn(text) -> "academic_research"
        Regex("\\b(magazine|lookbook|editorial|ebook|coffee table|newspaper)\\b").containsMatchIn(text) -> "creative_editorial"
        Regex("\\b(planner|checklist|habit tracker|resume|cover letter|journal template|invitation|certificate)\\b").containsMatchIn(text) -> "personal_organizational"
        Regex("\\b(code|coding|api|developer|software|programming handbook)\\b").containsMatchIn(text) && subject == "programming" -> "technical"
        subject != null || question != null -> "educational"
        Regex("\\b(business|company|client|invoice|proposal|report)\\b").containsMatchIn(text) -> "professional_business"
        Regex("\\b(code|api|developer|software)\\b").containsMatchIn(text) -> "technical"
        else -> "educational"
    }

    private fun detectFidelity(text: String, hasSource: Boolean): PdfFidelityChoice {
        val verbatim = Regex("\\b(verbatim|word for word|exactly as|as it is|as is|do not change|don't change|without changing|keep (it|everything|the content) (same|unchanged))\\b")
        val summarise = Regex("\\b(summari[sz]e|summary|shorten|condense|brief version|tl;?dr)\\b")
        val reformat = Regex("\\b(reformat|re-format|clean ?up|tidy|make it look|beautify|improve (the )?(layout|design|formatting))\\b")
        return when {
            verbatim.containsMatchIn(text) -> PdfFidelityChoice(PdfFidelity.VERBATIM, true)
            summarise.containsMatchIn(text) -> PdfFidelityChoice(PdfFidelity.SUMMARIZED, true)
            reformat.containsMatchIn(text) && hasSource -> PdfFidelityChoice(PdfFidelity.LIGHTLY_REFORMATTED, true)
            // A source with no stated wish defaults to the safest mode: nothing may be dropped. The UI shows that it was defaulted.
            hasSource -> PdfFidelityChoice(PdfFidelity.VERBATIM, false)
            else -> PdfFidelityChoice(PdfFidelity.NEW_DOCUMENT, false)
        }
    }

    private fun detectMedium(text: String): PdfMedium = when {
        printWords.containsMatchIn(text) -> PdfMedium.PRINT
        Regex("\\b(on screen|on-screen|digital|phone|tablet|share online|dark mode)\\b").containsMatchIn(text) -> PdfMedium.DIGITAL
        else -> PdfMedium.HYBRID
    }

    private fun detectPageSize(text: String): String = when {
        Regex("\\ba3\\b").containsMatchIn(text) -> "A3"
        Regex("\\ba5\\b").containsMatchIn(text) -> "A5"
        Regex("\\bletter\\b").containsMatchIn(text) -> "Letter"
        else -> "A4"
    }

    private fun containsWord(text: String, phrase: String): Boolean {
        val p = phrase.lowercase().trim()
        if (p.isEmpty()) return false
        var from = 0
        while (true) {
            val i = text.indexOf(p, from)
            if (i < 0) return false
            val before = if (i == 0) ' ' else text[i - 1]
            val after = if (i + p.length >= text.length) ' ' else text[i + p.length]
            if (!before.isLetterOrDigit() && (!after.isLetterOrDigit() || (after == 's' && (i + p.length + 1 >= text.length || !text[i + p.length + 1].isLetterOrDigit())))) return true
            from = i + 1
        }
    }

    companion object {
        private val printWords = Regex("\\b(print|printing|printed|printout|print-out|printable|hard copy|hardcopy|xerox|photocopy)\\b")
        private val mediumWords = Regex("\\b(print|printing|printed|printout|printable|hard copy|on screen|on-screen|digital|dark mode)\\b")
        private val pageSizeWords = Regex("\\b(a3|a4|a5|letter)\\b")
        private val STOP = setOf("make", "create", "please", "that", "with", "this", "from", "have", "into", "about", "need", "want", "pdf", "file", "document", "give", "generate")

        /** Dominant non-Latin script of the request, or "Latin". */
        fun detectScript(s: String): String {
            val counts = HashMap<String, Int>()
            for (ch in s) {
                val block = Character.UnicodeBlock.of(ch) ?: continue
                val name = when (block) {
                    Character.UnicodeBlock.DEVANAGARI -> "Devanagari"
                    Character.UnicodeBlock.BENGALI -> "Bengali"
                    Character.UnicodeBlock.TAMIL -> "Tamil"
                    Character.UnicodeBlock.TELUGU -> "Telugu"
                    Character.UnicodeBlock.KANNADA -> "Kannada"
                    Character.UnicodeBlock.MALAYALAM -> "Malayalam"
                    Character.UnicodeBlock.GUJARATI -> "Gujarati"
                    Character.UnicodeBlock.GURMUKHI -> "Gurmukhi"
                    Character.UnicodeBlock.ARABIC -> "Arabic"
                    Character.UnicodeBlock.CYRILLIC -> "Cyrillic"
                    Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS -> "CJK"
                    Character.UnicodeBlock.HIRAGANA, Character.UnicodeBlock.KATAKANA -> "Japanese"
                    Character.UnicodeBlock.HANGUL_SYLLABLES -> "Hangul"
                    else -> continue
                }
                counts[name] = (counts[name] ?: 0) + 1
            }
            val top = counts.maxByOrNull { it.value } ?: return "Latin"
            return if (top.value >= 3) top.key else "Latin"
        }

        val LANGUAGE_BY_SCRIPT = mapOf(
            "Devanagari" to "Hindi", "Bengali" to "Bengali", "Tamil" to "Tamil", "Telugu" to "Telugu", "Kannada" to "Kannada",
            "Malayalam" to "Malayalam", "Gujarati" to "Gujarati", "Gurmukhi" to "Punjabi", "Arabic" to "Arabic", "Cyrillic" to "Russian",
            "CJK" to "Chinese", "Japanese" to "Japanese", "Hangul" to "Korean",
        )

        /** Plain-language names people use for catalogue document types. */
        val DOC_SYNONYMS: Map<String, List<String>> = mapOf(
            "resume" to listOf("resume", "résumé", "cv", "curriculum vitae"),
            "invoice" to listOf("invoice", "bill"),
            "mcq_collection" to listOf("mcq", "mcqs", "multiple choice"),
            "formula_sheet" to listOf("formula sheet", "formulas sheet", "formula list"),
            "revision_notes" to listOf("revision notes"),
            "last_minute_revision" to listOf("last minute revision", "quick revision"),
            "college_study_notes" to listOf("study notes", "notes"),
            "ncert_notes" to listOf("ncert notes", "ncert"),
            "question_bank" to listOf("question bank"),
            "flashcard_sheet" to listOf("flashcards", "flash cards"),
            "project_report" to listOf("project report"),
            "research_paper" to listOf("research paper"),
            "assignment_doc" to listOf("assignment"),
            "worksheet" to listOf("worksheet"),
            "formula_sheet" to listOf("formula sheet", "formulas sheet", "formula list", "formula handbook", "formula book", "formulae sheet"),
            "qa_book" to listOf("five mark answer", "5 mark answer", "ten mark answer", "answer pdf", "question answer book", "q&a", "q and a"),
            "research_paper" to listOf("research paper", "research style report", "research report", "research article"),
            "developer_handbook" to listOf("programming handbook", "developer handbook", "coding handbook", "code handbook"),
            "illustrated_edu_guide" to listOf("illustrated guide", "chapter guide", "illustrated chapter guide"),
            "magazine_layout" to listOf("magazine", "magazine style"),
            "healthcare_edu_guide" to listOf("patient educational guide", "patient education", "patient guide", "health guide", "healthcare guide"),
            "medical_info_sheet" to listOf("medical info sheet", "health information sheet", "medical information sheet"),
            "recipe_cookbook" to listOf("cookbook", "recipe book", "recipes"),
            "personal_planner" to listOf("planner", "weekly planner", "daily planner"),
            "cover_letter" to listOf("cover letter"),
            "business_plan" to listOf("business plan"),
            "user_manual" to listOf("user manual", "instruction manual"),
            "ebook" to listOf("ebook", "e book"),
        )

        /** Wins overlaps between types that share words (a question bank of MCQs is an MCQ collection). */
        val DOC_PRIORITY: Map<String, Int> = mapOf("mcq_collection" to 16, "formula_sheet" to 6)

        /** Question blueprint normally used by a kind of document when the request names none. */
        val DEFAULT_QUESTION: Map<String, String> = mapOf(
            "ncert_notes" to "explain", "college_study_notes" to "explain", "university_lecture_notes" to "explain", "revision_notes" to "explain",
            "chapter_summary" to "explain", "illustrated_edu_guide" to "explain", "school_textbook" to "explain", "step_by_step_guide" to "how",
            "formula_sheet" to "state_list", "research_paper" to "research_question", "review_paper" to "research_question",
            "developer_handbook" to "programming_question", "programming_tutorial" to "programming_question", "business_proposal" to "project_question",
            "project_proposal" to "project_question", "magazine_layout" to "explain", "healthcare_edu_guide" to "explain", "medical_info_sheet" to "explain",
            "mcq_collection" to "mcq_collection", "qa_book" to "five_mark_exam",
        )

        /** Subject keywords. Every key must be a subject id in the catalogue (checked by tests). */
        val SUBJECT_WORDS: Map<String, List<String>> = mapOf(
            "physics" to listOf("physics", "newton", "kinematics", "thermodynamics", "optics", "electromagnetism", "quantum mechanics"),
            "chemistry" to listOf("chemistry", "organic", "inorganic", "stoichiometry", "chemical reaction", "periodic table", "mole concept"),
            "biology" to listOf("biology", "cell", "genetics", "photosynthesis", "ecology", "anatomy", "dna"),
            "mathematics" to listOf("mathematics", "maths", "math", "algebra", "calculus", "geometry", "trigonometry", "integration", "matrices"),
            "computer_science" to listOf("computer science", "algorithm", "data structure", "operating system", "dbms", "networking"),
            "programming" to listOf("programming", "python", "java", "kotlin", "javascript", "c++", "code"),
            "data_science_statistics" to listOf("statistics", "data science", "probability", "regression", "machine learning", "artificial intelligence", "ai", "deep learning", "neural network", "neural networks"),
            "economics" to listOf("economics", "gdp", "inflation", "demand and supply", "microeconomics", "macroeconomics"),
            "business" to listOf("business", "marketing", "management", "startup", "accounting"),
            "history" to listOf("history", "revolution", "empire", "ancient", "medieval", "world war"),
            "geography" to listOf("geography", "climate", "rivers", "continents", "map"),
            "literature" to listOf("literature", "poem", "novel", "shakespeare", "poetry", "prose"),
            "languages_linguistics" to listOf("grammar", "linguistics", "vocabulary", "translation"),
            "law_civics" to listOf("law", "legal", "constitution", "civics", "contract", "court"),
            "medicine_healthcare" to listOf("medicine", "medical", "health", "healthcare", "disease", "patient", "nursing", "pharmacology", "diabetes", "symptom", "symptoms", "treatment", "therapy", "diagnosis", "medication", "dosage", "clinic", "clinical", "surgery", "vaccine"),
            "engineering_architecture" to listOf("engineering", "architecture", "circuit", "thermodynamic cycle", "structural", "mechanical"),
            "arts_design" to listOf("art", "design", "painting", "typography", "illustration"),
            "general_knowledge" to listOf("general knowledge", "gk", "current affairs", "quiz"),
        )
    }
}
