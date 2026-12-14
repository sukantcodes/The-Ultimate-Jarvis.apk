package com.jarvis.assistant.pdfintel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Runs against the real bundled library in `src/main/assets/pdf_styles` (Gradle runs unit tests from the module folder). */
class PdfIntelCoreTest {
    private val root = File("src/main/assets/pdf_styles").takeIf { it.isDirectory } ?: File("app/src/main/assets/pdf_styles")
    private val source = DirPdfAssetSource(root)
    private val catalog = PdfCatalog.load(source)
    private val router = PdfStyleRouter(catalog)
    private val classifier = PdfRequestClassifier(catalog)

    private fun params(content: String = "Newton's laws of motion", styleId: String = "minimalist_clean") = PdfRuntimeParams(
        "Physics Notes", "Physics", "Laws of motion", content, "", "Class 11 students", "A4", styleId, "English",
    )

    // ---- library integrity -------------------------------------------------------------------------------------------

    @Test fun libraryCountsMatchTheSpecification() {
        assertEquals(7, catalog.families.size)
        assertEquals(131, catalog.documentTypes.size)
        assertEquals(60, catalog.styles.size)
        assertEquals(18, catalog.subjects.size)
        assertEquals(26, catalog.questionTypes.size)
    }

    @Test fun everyReferencedFileExistsAndEveryIdResolves() {
        assertEquals(emptyList<String>(), catalog.problems(source))
    }

    @Test fun allOneHundredFivePromptModulesLoadIndividually() {
        val assembler = PdfPromptAssembler(source, catalog, cacheSize = 200)
        var count = 0
        for (s in catalog.styles) { assertNotNull("style ${s.id}", assembler.module(s.promptPath)); count++ }
        for (s in catalog.subjects) { assertNotNull("subject ${s.id}", assembler.module(s.promptPath)); count++ }
        for (q in catalog.questionTypes) { assertNotNull("question ${q.id}", assembler.module(q.promptPath)); count++ }
        assertNotNull(assembler.module(catalog.assemblerPath)); count++
        assertEquals(105, count)
    }

    @Test fun everyModuleUsesOnlyTheDocumentedPlaceholders() {
        val assembler = PdfPromptAssembler(source, catalog, cacheSize = 200)
        val paths = catalog.styles.map { it.promptPath } + catalog.subjects.map { it.promptPath } + catalog.questionTypes.map { it.promptPath }
        for (p in paths) assertEquals(p, emptyList<String>(), assembler.moduleProblems(assembler.module(p)!!))
    }

    @Test fun routerReferenceDataPointsAtRealIds() {
        for (r in PdfStyleRouter.FIT_RULES) {
            for (q in r.questions) assertNotNull("question $q", catalog.questionType(q))
            for (d in r.docTypes) assertNotNull("doc type $d", catalog.documentType(d))
            for (s in r.styles) assertNotNull("style $s", catalog.style(s))
        }
        for (id in PdfStyleRouter.QUESTION_LOCKED) assertTrue(id, catalog.questionType(id) != null || catalog.documentType(id) != null)
        for (id in PdfRequestClassifier.SUBJECT_WORDS.keys) assertNotNull("subject $id", catalog.subject(id))
        for (id in PdfRequestClassifier.DOC_SYNONYMS.keys) assertNotNull("doc type $id", catalog.documentType(id))
    }

    // ---- lazy loading and prompt assembly ----------------------------------------------------------------------------

    @Test fun assemblyReadsOnlyTheNeededModules() {
        val assembler = PdfPromptAssembler(PdfFileCounter(source), catalog)
        val c = classifier.classify("make physics numerical problems notes for printing")
        val sel = router.select(c.profile)
        val bundle = assembler.assemble(sel, params(), PdfFidelity.NEW_DOCUMENT)
        assertTrue("loaded ${bundle.loadedModules}", bundle.loadedModules.size <= 4)
        assertTrue(bundle.loadedModules.count { it.startsWith("prompts/styles/") } == 1)
        assertTrue(assembler.readCount <= 4)
        assertTrue(bundle.prompt.contains("Physics Notes"))
        assertTrue(bundle.prompt.contains("[CONTENT]:"))
        assertTrue(bundle.prompt.length < 40_000)
    }

    @Test fun repeatedAssemblyUsesTheCache() {
        val assembler = PdfPromptAssembler(source, catalog)
        val sel = router.select(classifier.classify("physics notes").profile)
        assembler.assemble(sel, params(), PdfFidelity.NEW_DOCUMENT)
        val first = assembler.readCount
        assembler.assemble(sel, params(), PdfFidelity.NEW_DOCUMENT)
        assertEquals(first, assembler.readCount)
    }

    @Test fun missingStyleModuleFallsBackToTheDefaultWithAWarning() {
        val assembler = PdfPromptAssembler(MissingFile(source, "prompts/styles/jarvis_hud_study.md"), catalog)
        val sel = router.select(PdfRequestProfile("educational", explicitStyleId = "jarvis_hud_study"), PdfSelectionMode.MANUAL)
        assertEquals("jarvis_hud_study", sel.styleId)
        val bundle = assembler.assemble(sel, params(styleId = "jarvis_hud_study"), PdfFidelity.NEW_DOCUMENT)
        assertEquals(PdfCatalog.DEFAULT_STYLE, bundle.styleId)
        assertTrue(bundle.warnings.any { it.contains("falling back") })
    }

    @Test fun malformedAndUnsafeModulePathsAreRejected() {
        val assembler = PdfPromptAssembler(source, catalog)
        assertNull(assembler.module("../catalog/index.json"))
        assertNull(assembler.module("/etc/passwd"))
        assertNull(assembler.module("prompts/styles/does_not_exist.md"))
        assertNull(assembler.module("catalog/index.json"))
        assertNull(PdfPromptAssembler.extractPromptBlock("no fence here"))
        assertNull(PdfPromptAssembler.extractPromptBlock("```text\na\n```\n```text\nb\n```"))
    }

    @Test fun blankSourceContentIsRefusedForConversionButAllowedForNewDocuments() {
        val assembler = PdfPromptAssembler(source, catalog)
        val sel = router.select(classifier.classify("convert this exactly").profile)
        var refused = false
        try { assembler.assemble(sel, params(content = ""), PdfFidelity.VERBATIM) } catch (e: PdfPromptException) { refused = true }
        assertTrue(refused)
        val ok = assembler.assemble(sel, params(content = ""), PdfFidelity.NEW_DOCUMENT)
        assertTrue(ok.warnings.any { it.contains("blank [CONTENT]") })
    }

    @Test fun everyStyleSubjectAndQuestionTypeCanBeAssembledOnItsOwn() {
        val assembler = PdfPromptAssembler(source, catalog)
        for (s in catalog.styles) {
            val b = assembler.assemble(router.select(PdfRequestProfile("educational", explicitStyleId = s.id), PdfSelectionMode.MANUAL).copy(styleId = s.id), params(styleId = s.id), PdfFidelity.NEW_DOCUMENT)
            assertEquals(s.id, b.styleId)
        }
        for (s in catalog.subjects) assertEquals(s.id, assembler.assemble(router.select(PdfRequestProfile("educational", subjectId = s.id)), params(), PdfFidelity.NEW_DOCUMENT).subjectId)
        for (q in catalog.questionTypes) assertEquals(q.id, assembler.assemble(router.select(PdfRequestProfile("educational", questionTypeId = q.id)), params(), PdfFidelity.NEW_DOCUMENT).questionTypeId)
    }

    // ---- routing -----------------------------------------------------------------------------------------------------

    @Test fun scoresAreNormalisedAndRecommendationsAreRankedThree() {
        val sel = router.select(classifier.classify("chemistry revision notes").profile, PdfSelectionMode.RECOMMEND)
        assertEquals(3, sel.ranked.size)
        for (r in sel.ranked) assertTrue(r.score in 0.0..1.0)
        assertTrue(sel.ranked[0].score >= sel.ranked[1].score && sel.ranked[1].score >= sel.ranked[2].score)
        assertTrue(sel.ranked.all { it.reason.isNotBlank() })
        assertEquals(sel.ranked[0].styleId, sel.styleId)
    }

    @Test fun subjectProfileInfluencesTheChoice() {
        val chem = router.select(PdfRequestProfile("educational", subjectId = "chemistry"))
        assertTrue(chem.ranked.any { it.styleId in catalog.subject("chemistry")!!.recommendedStyles })
    }

    @Test fun printModeNeverSelectsAScreenFirstStyle() {
        for (name in listOf("dark_premium", "glassmorphism_digital", "neumorphism_soft")) {
            val manual = router.select(PdfRequestProfile("technical", explicitStyleId = name, medium = PdfMedium.PRINT), PdfSelectionMode.MANUAL)
            assertTrue(name, catalog.style(manual.styleId)!!.printFriendly)
            assertTrue(manual.notes.any { it.contains("ink-safe") })
        }
        val auto = router.select(PdfRequestProfile("technical", medium = PdfMedium.PRINT, preferDarkMode = true))
        assertTrue(auto.ranked.all { it.printFriendly })
    }

    @Test fun explicitDarkPreferenceBoostsDarkStylesOnScreenOnly() {
        val digital = router.select(PdfRequestProfile("technical", medium = PdfMedium.DIGITAL, preferDarkMode = true))
        assertTrue(catalog.style(digital.ranked[0].styleId)!!.darkMode)
    }

    @Test fun manualModeHonoursAValidStyleAndIgnoresAnInvalidOne() {
        assertEquals("bento_grid", router.select(PdfRequestProfile("educational", explicitStyleId = "bento_grid"), PdfSelectionMode.MANUAL).styleId)
        val bad = router.select(PdfRequestProfile("educational", explicitStyleId = "nope"), PdfSelectionMode.MANUAL)
        assertNotNull(catalog.style(bad.styleId))
        assertTrue(bad.notes.isNotEmpty())
    }

    @Test fun sensitiveDomainsAlwaysGetADisclaimerAndNoCertificationClaims() {
        val medical = router.select(classifier.classify("make a medical info sheet about diabetes").profile)
        assertNotNull(medical.disclaimer)
        assertTrue(medical.disclaimer!!.startsWith(PdfSafety.DISCLAIMER_MARKER))
        val legal = router.select(PdfRequestProfile("specialized", documentTypeId = "legal_style_draft"))
        assertNotNull(legal.disclaimer)
        val plain = router.select(PdfRequestProfile("educational", documentTypeId = "worksheet"))
        assertNull(plain.disclaimer)
        val bundle = PdfPromptAssembler(source, catalog).assemble(legal, params(), PdfFidelity.NEW_DOCUMENT)
        assertTrue(bundle.prompt.contains("NEVER draw or invent government emblems"))
        assertTrue(bundle.prompt.contains(legal.disclaimer!!))
    }

    @Test fun everyCatalogueSensitiveTypeProducesADisclaimer() {
        for (d in catalog.documentTypes.filter { it.sensitive }) assertNotNull(d.id, router.select(PdfRequestProfile(d.familyId, documentTypeId = d.id)).disclaimer)
        for (id in PdfSafety.SENSITIVE_SUBJECTS) assertNotNull(id, router.select(PdfRequestProfile("educational", subjectId = id)).disclaimer)
    }

    @Test fun lockedQuestionTypesAreFlaggedAndReachThePrompt() {
        val sel = router.select(PdfRequestProfile("educational", questionTypeId = "numerical_problem"))
        assertTrue(sel.questionLocked)
        val b = PdfPromptAssembler(source, catalog).assemble(sel, params(), PdfFidelity.VERBATIM)
        assertTrue(b.prompt.contains("Question template lock"))
        assertFalse(router.select(PdfRequestProfile("educational", questionTypeId = "what_is")).questionLocked)
    }

    @Test fun automaticChoicesRotateSoDocumentsDoNotAllLookAlike() {
        val request = "make physics notes"
        val recent = ArrayList<String>()
        val used = ArrayList<String>()
        repeat(10) {
            val profile = classifier.classify(request).profile.copy(recentStyleIds = recent.toList())
            val sel = router.select(profile)
            used += sel.styleId
            recent.add(0, sel.styleId); if (recent.size > PdfStyleRouter.HISTORY_WINDOW) recent.removeAt(recent.size - 1)
        }
        assertTrue("distinct styles over 10 requests: ${used.toSet()}", used.toSet().size >= 5)
        assertTrue("no immediate repeats: $used", used.zipWithNext().none { it.first == it.second })
        // Still sensible: every rotated choice is a style the catalogue lists as suited to educational documents.
        val unsuited = used.filter { "educational" !in catalog.style(it)!!.categories }
        assertTrue("styles not meant for study documents: $unsuited", unsuited.isEmpty())
        // The first (no history) choice is the best match.
        assertEquals("textbook_editorial", used.first())
    }

    @Test fun anExplicitStyleIsNeverRotatedAway() {
        val profile = PdfRequestProfile("educational", explicitStyleId = "bento_grid", recentStyleIds = listOf("bento_grid", "bento_grid"))
        assertEquals("bento_grid", router.select(profile, PdfSelectionMode.AUTO).styleId)
    }

    @Test fun rotationNeverBreaksPrintSafetyOrSensitiveDisclaimers() {
        val recent = listOf("textbook_editorial", "jarvis_hud_study", "academic_formal")
        val print = router.select(PdfRequestProfile("educational", subjectId = "medicine_healthcare", medium = PdfMedium.PRINT, recentStyleIds = recent))
        assertTrue(catalog.style(print.styleId)!!.printFriendly)
        assertNotNull(print.disclaimer)
    }

    @Test fun forbiddenStylesOfAQuestionTypeAreNeverChosen() {
        var checked = 0
        for (q in catalog.questionTypes) for (styleId in catalog.forbiddenStyles(q.id)) {
            checked++
            val manual = router.select(PdfRequestProfile("educational", questionTypeId = q.id, explicitStyleId = styleId), PdfSelectionMode.MANUAL)
            assertTrue("${q.id} must not use $styleId", manual.styleId != styleId)
            assertTrue(manual.ranked.none { it.styleId == styleId })
        }
        assertTrue("catalogue has style-level exclusions", checked > 0)
    }

    @Test fun lowConfidenceAsksOneQuestionButManualNeverDoes() {
        val vague = classifier.classify("make me a pdf")
        assertTrue(vague.profile.confidence < PdfStyleRouter.LOW_CONFIDENCE)
        val sel = router.select(vague.profile)
        assertNotNull(sel.clarification)
        assertNotNull(catalog.style(sel.styleId))
        assertNull(router.select(vague.profile, PdfSelectionMode.MANUAL).clarification)
    }

    // ---- classification and fidelity ---------------------------------------------------------------------------------

    @Test fun classifiesDocumentTypeSubjectAndQuestionType() {
        val c = classifier.classify("Create a 5 mark answers chemistry exam paper for printing on Letter size")
        assertEquals("chemistry", c.profile.subjectId)
        assertEquals("five_mark_exam", c.profile.questionTypeId)
        assertEquals(PdfMedium.PRINT, c.profile.medium)
        assertEquals("Letter", c.profile.pageSize)
        assertEquals("resume", classifier.classify("make my resume").profile.documentTypeId)
        assertEquals("mcq_collection", classifier.classify("50 MCQs on biology").profile.documentTypeId)
    }

    @Test fun fidelityIsNeverChangedSilently() {
        assertEquals(PdfFidelityChoice(PdfFidelity.VERBATIM, false), classifier.classify("make this pdf look nice", hasSourceDocument = true).fidelity)
        assertEquals(PdfFidelityChoice(PdfFidelity.VERBATIM, true), classifier.classify("convert it exactly as it is", hasSourceDocument = true).fidelity)
        assertEquals(PdfFidelityChoice(PdfFidelity.SUMMARIZED, true), classifier.classify("summarize this document into a pdf", hasSourceDocument = true).fidelity)
        assertEquals(PdfFidelityChoice(PdfFidelity.LIGHTLY_REFORMATTED, true), classifier.classify("reformat and clean up this", hasSourceDocument = true).fidelity)
        assertEquals(PdfFidelityChoice(PdfFidelity.NEW_DOCUMENT, false), classifier.classify("write notes on photosynthesis").fidelity)
        assertTrue(classifier.classify("convert it exactly", hasSourceDocument = true).profile.preserveVerbatim)
    }

    @Test fun detectsScriptsForMultilingualRequests() {
        assertEquals("Devanagari", PdfRequestClassifier.detectScript("भौतिकी के नोट्स बनाओ"))
        assertEquals("Hindi", classifier.classify("भौतिकी के नोट्स बनाओ").profile.language)
        assertEquals("Bengali", classifier.classify("পদার্থবিজ্ঞান নোট তৈরি করো").profile.language)
        assertEquals("Latin", PdfRequestClassifier.detectScript("plain english"))
    }

    // ---- test doubles ------------------------------------------------------------------------------------------------

    private class MissingFile(private val inner: PdfAssetSource, private val missing: String) : PdfAssetSource {
        override fun readText(path: String): String? = if (path == missing) null else inner.readText(path)
    }

    private class PdfFileCounter(private val inner: PdfAssetSource) : PdfAssetSource {
        override fun readText(path: String): String? = inner.readText(path)
    }
}
