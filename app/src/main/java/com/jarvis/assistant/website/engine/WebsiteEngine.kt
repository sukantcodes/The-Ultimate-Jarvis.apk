package com.jarvis.assistant.website.engine

data class WebsiteGenerationRequest(
    val prompt: String,
    val preferredCategory: WebsiteCategory? = null,
    val preferredStyleKeywords: List<String> = emptyList(),
    val requiredFeatures: Set<WebsiteFeature> = emptySet(),
    val seed: Long = promptStableSeed(prompt)
)

data class WebsiteGenerationResult(
    val spec: WebsiteSpec,
    val bundle: WebsiteBundle,
    val audit: WebsiteQualityAudit,
    val repairLog: List<String>,
    val modelStatus: WebsiteModelStatus,
    val registryCounts: WebsiteRegistryCounts
)

data class WebsiteRegistryCounts(
    val designFamilies: Int,
    val assets: Int,
    val motionRecipes: Int
)

class WebsiteEngine(
    private val modelBridge: WebsiteModelBridge = WebsiteModelBridge(),
    private val compositionEngine: WebsiteCompositionEngine = WebsiteCompositionEngine(),
    private val compiler: WebsiteCompiler = WebsiteCompiler(),
    private val auditor: WebsiteQualityAuditor = WebsiteQualityAuditor(),
    private val repairEngine: WebsiteRepairEngine = WebsiteRepairEngine(compiler, auditor),
    private val designRegistry: WebsiteDesignRegistry = WebsiteDesignRegistry(),
    private val assetRegistry: WebsiteAssetRegistry = WebsiteAssetRegistry(),
    private val motionRegistry: WebsiteMotionRegistry = WebsiteMotionRegistry()
) {
    fun generate(
        request: WebsiteGenerationRequest,
        modelCallback: ((String) -> String?)? = null
    ): WebsiteGenerationResult {
        val modelPrompt = WebsitePromptBuilder.build(request)
        val modelOutput = safeModelCall(modelPrompt, modelCallback)
        val modelSpecResult = modelBridge.toSpec(
            userPrompt = request.prompt,
            preferredCategory = request.preferredCategory,
            requiredFeatures = request.requiredFeatures,
            preferredStyleKeywords = request.preferredStyleKeywords,
            modelOutput = modelOutput
        )
        val composition = compositionEngine.compose(modelSpecResult.spec, request.seed)
        val bundle = compiler.compile(modelSpecResult.spec, composition)
        val repaired = repairEngine.repair(bundle, maxPasses = 2)
        return WebsiteGenerationResult(
            spec = modelSpecResult.spec,
            bundle = repaired.bundle,
            audit = repaired.audit,
            repairLog = modelSpecResult.warnings + repaired.repairLog,
            modelStatus = modelSpecResult.status,
            registryCounts = WebsiteRegistryCounts(
                designFamilies = designRegistry.count(),
                assets = assetRegistry.count(),
                motionRecipes = motionRegistry.count()
            )
        )
    }

    private fun safeModelCall(prompt: String, modelCallback: ((String) -> String?)?): String? =
        try {
            modelCallback?.invoke(prompt)
        } catch (error: RuntimeException) {
            null
        } catch (error: IllegalStateException) {
            null
        }
}

object WebsitePromptBuilder {
    fun build(request: WebsiteGenerationRequest): String =
        """
Return only valid JSON for a website specification.
Required keys:
businessName, category, targetAudience, tone, headline, description, primaryCallToAction,
pages, features, contentHighlights, styleKeywords.
Use category names from WebsiteCategory enum and feature names from WebsiteFeature enum.
Request:
${request.prompt}
Preferred category: ${request.preferredCategory ?: "infer"}
Preferred style keywords: ${request.preferredStyleKeywords.joinToString()}
Required features: ${request.requiredFeatures.joinToString()}
        """.trimIndent()
}

data class WebsiteRepairResult(
    val bundle: WebsiteBundle,
    val audit: WebsiteQualityAudit,
    val repairLog: List<String>
)

class WebsiteRepairEngine(
    private val compiler: WebsiteCompiler,
    private val auditor: WebsiteQualityAuditor
) {
    fun repair(bundle: WebsiteBundle, maxPasses: Int): WebsiteRepairResult {
        var current = bundle
        val log = mutableListOf<String>()
        var audit = auditor.audit(current)
        var pass = 0
        while ((!audit.passed || audit.score.total < 90) && pass < maxPasses) {
            val repairedSpec = repairSpec(current.spec, audit)
            val repairedComposition = repairComposition(current.composition, audit)
            current = compiler.compile(repairedSpec, repairedComposition)
            pass += 1
            val nextAudit = auditor.audit(current)
            log += "Repair pass $pass: ${audit.criticalDefects.joinToString().ifBlank { "quality score ${audit.score.total}" }} -> ${nextAudit.score.total}"
            if (nextAudit.score.total <= audit.score.total && nextAudit.criticalDefects == audit.criticalDefects) {
                audit = nextAudit
                break
            }
            audit = nextAudit
        }
        return WebsiteRepairResult(current, audit, log)
    }

    private fun repairSpec(spec: WebsiteSpec, audit: WebsiteQualityAudit): WebsiteSpec {
        var repaired = spec
        if (audit.criticalDefects.any { it.contains("navigation", ignoreCase = true) }) {
            repaired = repaired.copy(pages = repaired.pages.ifEmpty { listOf("Home", "Work", "Services", "Contact") })
        }
        if (audit.criticalDefects.any { it.contains("form", ignoreCase = true) }) {
            repaired = repaired.copy(features = repaired.features + WebsiteFeature.FORMS)
        }
        if (repaired.contentHighlights.size < 4) {
            repaired = repaired.copy(
                contentHighlights = (repaired.contentHighlights + listOf(
                    "Responsive implementation",
                    "Accessible user journey",
                    "Performance-aware motion",
                    "Clear conversion path"
                )).distinct().take(6)
            )
        }
        return repaired
    }

    private fun repairComposition(
        composition: WebsiteComposition,
        audit: WebsiteQualityAudit
    ): WebsiteComposition {
        if (audit.criticalDefects.none { it.contains("section", ignoreCase = true) }) return composition
        val extraSections = listOf(
            WebsiteSectionPlan(
                anchor = "accessibility-performance",
                title = "Accessibility and performance",
                detail = "The generated experience includes reduced-motion, responsive layout and readable content fallbacks.",
                points = listOf("Keyboard-friendly navigation", "Reduced-motion CSS", "Responsive content hierarchy"),
                layout = "cards"
            )
        )
        return composition.copy(sections = (composition.sections + extraSections).distinctBy { it.anchor })
    }
}

fun promptStableSeed(prompt: String): Long {
    var hash = 1125899906842597L
    prompt.forEach { char ->
        hash = 31L * hash + char.code
    }
    return hash
}

object WebsiteEngineFacade {
    private val engine = WebsiteEngine()

    fun generateFromPrompt(prompt: String, modelCallback: ((String) -> String?)? = null): WebsiteGenerationResult =
        engine.generate(WebsiteGenerationRequest(prompt = prompt), modelCallback)

    fun generateFashionEcommerce(prompt: String, modelCallback: ((String) -> String?)? = null): WebsiteGenerationResult =
        engine.generate(
            WebsiteGenerationRequest(
                prompt = prompt,
                preferredCategory = WebsiteCategory.ECOMMERCE,
                preferredStyleKeywords = listOf("luxury", "fashion", "editorial"),
                requiredFeatures = setOf(WebsiteFeature.ECOMMERCE, WebsiteFeature.FORMS)
            ),
            modelCallback
        )
}
