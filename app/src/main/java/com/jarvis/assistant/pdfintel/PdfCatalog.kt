package com.jarvis.assistant.pdfintel

import org.json.JSONArray
import org.json.JSONObject

data class PdfFamily(val id: String, val name: String, val disclaimerRequired: Boolean, val defaultStyles: List<String>)

data class PdfDocType(
    val id: String,
    val name: String,
    val familyId: String,
    val sensitive: Boolean,
    val diagramHeavy: Boolean,
    val density: String,
    val typicalPages: String,
)

data class PdfStyle(
    val id: String,
    val name: String,
    val cluster: String,
    val categories: Set<String>,
    val printFriendly: Boolean,
    val darkMode: Boolean,
    val promptPath: String,
    /** Free-text use cases from the full registry; used to match audience and density. */
    val bestUseCases: List<String>,
)

data class PdfSubject(val id: String, val name: String, val recommendedStyles: List<String>, val promptPath: String)

data class PdfQuestionType(
    val id: String,
    val name: String,
    val signals: List<String>,
    val forbiddenTemplates: List<String>,
    val promptPath: String,
)

/**
 * The lightweight routing index: families, document types, styles, subjects and question types. Only JSON catalogues are read here;
 * the (large) prompt modules are never loaded by the catalogue, see [PdfPromptAssembler].
 */
class PdfCatalog private constructor(
    val families: List<PdfFamily>,
    val documentTypes: List<PdfDocType>,
    val styles: List<PdfStyle>,
    val subjects: List<PdfSubject>,
    val questionTypes: List<PdfQuestionType>,
    val familyTopStyles: Map<String, List<String>>,
    val printFallback: Map<String, String>,
    val assemblerPath: String,
) {
    private val styleById = styles.associateBy { it.id }
    private val subjectById = subjects.associateBy { it.id }
    private val questionById = questionTypes.associateBy { it.id }
    private val docTypeById = documentTypes.associateBy { it.id }
    private val familyById = families.associateBy { it.id }

    fun style(id: String?): PdfStyle? = id?.let { styleById[it] }
    fun subject(id: String?): PdfSubject? = id?.let { subjectById[it] }
    fun questionType(id: String?): PdfQuestionType? = id?.let { questionById[it] }
    fun documentType(id: String?): PdfDocType? = id?.let { docTypeById[it] }
    fun family(id: String?): PdfFamily? = id?.let { familyById[it] }

    /** Styles a question type forbids (its `forbidden_templates` that name a style). Enforced as a hard routing rule. */
    fun forbiddenStyles(questionTypeId: String?): Set<String> =
        questionType(questionTypeId)?.forbiddenTemplates?.filter { styleById.containsKey(it) }?.toSet().orEmpty()

    /** Print-safe replacement for a screen-first style, or null when the style is already print friendly. */
    fun printSafeSubstitute(styleId: String): String? {
        val s = style(styleId) ?: return null
        if (s.printFriendly) return null
        val mapped = printFallback[styleId]?.takeIf { style(it)?.printFriendly == true }
        return mapped ?: DEFAULT_STYLE
    }

    /**
     * Cross-checks the catalogue against the files that really exist. Returns human readable problems; an empty list means every
     * referenced module is present and every id used by another table resolves.
     */
    fun problems(source: PdfAssetSource): List<String> {
        val out = mutableListOf<String>()
        for (s in styles) if (!source.exists(s.promptPath)) out += "missing style prompt ${s.promptPath}"
        for (s in subjects) if (!source.exists(s.promptPath)) out += "missing subject prompt ${s.promptPath}"
        for (q in questionTypes) if (!source.exists(q.promptPath)) out += "missing question prompt ${q.promptPath}"
        if (!source.exists(assemblerPath)) out += "missing assembler prompt $assemblerPath"
        for (sub in subjects) for (id in sub.recommendedStyles) if (style(id) == null) out += "subject ${sub.id} recommends unknown style $id"
        for ((fam, ids) in familyTopStyles) for (id in ids) if (style(id) == null) out += "family $fam lists unknown style $id"
        for ((from, to) in printFallback) {
            if (style(from) == null || style(to) == null) out += "print fallback $from -> $to references an unknown style"
            else if (!style(to)!!.printFriendly) out += "print fallback $from -> $to is not print friendly"
        }
        for (d in documentTypes) if (family(d.familyId) == null) out += "document type ${d.id} has unknown family ${d.familyId}"
        for (q in questionTypes) for (f in q.forbiddenTemplates) if (questionType(f) == null && documentType(f) == null && style(f) == null) out += "question ${q.id} forbids unknown template $f"
        if (style(DEFAULT_STYLE) == null) out += "default style $DEFAULT_STYLE is missing"
        return out
    }

    companion object {
        const val DEFAULT_STYLE = "minimalist_clean"
        private const val ASSEMBLER = "prompts/assembler_system_prompt.md"

        /** Parses the five catalogue files. Throws [IllegalStateException] naming the file when one is missing or malformed. */
        fun load(source: PdfAssetSource): PdfCatalog {
            fun json(path: String): JSONObject {
                val text = source.readText(path) ?: error("PDF library file missing: $path")
                return try { JSONObject(text) } catch (e: Exception) { error("PDF library file malformed: $path (${e.message})") }
            }
            val index = json("catalog/index.json")
            val taxonomy = json("catalog/document_taxonomy.json")
            val registry = json("catalog/visual_styles_registry.json")
            val questions = json("catalog/question_structures.json")
            val compat = json("catalog/compatibility_matrix.json")

            val useCases = HashMap<String, List<String>>()
            registry.getJSONArray("styles").forEachObject { useCases[it.getString("style_id")] = it.optJSONArray("best_use_cases").strings() }

            val styles = index.getJSONArray("styles_index").mapObject {
                PdfStyle(
                    id = it.getString("id"), name = it.getString("name"), cluster = it.optString("cluster"),
                    categories = it.getJSONArray("categories").strings().toSet(),
                    printFriendly = it.getBoolean("print_friendly"), darkMode = it.getBoolean("dark_mode"),
                    promptPath = it.getString("prompt_path"), bestUseCases = useCases[it.getString("id")].orEmpty(),
                )
            }
            val subjects = index.getJSONArray("subjects_index").mapObject {
                PdfSubject(it.getString("id"), it.getString("name"), it.getJSONArray("recommended_styles").strings(), it.getString("prompt_path"))
            }
            val forbidden = HashMap<String, List<String>>()
            questions.getJSONArray("question_types").forEachObject { forbidden[it.getString("question_type_id")] = it.optJSONArray("forbidden_templates").strings() }
            val questionTypes = index.getJSONArray("question_types_index").mapObject {
                PdfQuestionType(it.getString("id"), it.getString("name"), it.optJSONArray("signals").strings().map { s -> s.lowercase() },
                    forbidden[it.getString("id")].orEmpty(), it.getString("prompt_path"))
            }
            val families = ArrayList<PdfFamily>()
            val docTypes = ArrayList<PdfDocType>()
            taxonomy.getJSONArray("families").forEachObject { f ->
                val fid = f.getString("family_id")
                families += PdfFamily(fid, f.optString("name"), f.optBoolean("disclaimer_required"), f.optJSONArray("default_recommended_styles").strings())
                f.getJSONArray("document_types").forEachObject { d ->
                    docTypes += PdfDocType(d.getString("id"), d.optString("name"), fid, d.optBoolean("sensitive"), d.optBoolean("diagram_heavy"),
                        d.optString("density"), d.optString("typical_pages"))
                }
            }
            val top = HashMap<String, List<String>>()
            compat.getJSONObject("family_to_top_styles").let { o -> o.keys().forEach { k -> top[k] = o.getJSONArray(k).strings() } }
            val fallback = HashMap<String, String>()
            compat.getJSONObject("print_fallback_map").let { o -> o.keys().forEach { k -> fallback[k] = o.getString(k) } }
            return PdfCatalog(families, docTypes, styles, subjects, questionTypes, top, fallback, ASSEMBLER)
        }
    }
}

internal fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else List(length()) { getString(it) }
internal inline fun JSONArray.forEachObject(block: (JSONObject) -> Unit) { for (i in 0 until length()) block(getJSONObject(i)) }
internal inline fun <T> JSONArray.mapObject(block: (JSONObject) -> T): List<T> = List(length()) { block(getJSONObject(it)) }
