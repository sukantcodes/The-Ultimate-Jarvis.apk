package com.jarvis.assistant.skills

import android.content.Context
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.jarvis.assistant.creation.skills.SkillCategory
import java.util.Locale

enum class SkillPermissionScope(val label: String, val summary: String) {
    BROWSER_ENGINE("Universal Chromium", "Navigate, inspect DOM & capture screenshots inside JARVIS browser"),
    UNIVERSAL_FILES("Universal Files", "Search, classify & organize user-permitted files"),
    GALLERY_MEDIA("JARVIS Gallery", "Read/attach user-selected Gallery media"),
    CLOUDFLARE_FLUX("Cloudflare FLUX", "Generate bespoke visual assets for skill workflows"),
    WEB_PREVIEW("Live Preview", "Serve and validate interactive web/3D builds"),
    PRESENTATION_STUDIO("Presentation Studio", "Generate 3D interactive decks & PPTX/PDF exports")
}

data class SkillPermissionPolicyState(
    val skillId: String,
    val grantedScopes: Set<SkillPermissionScope>,
    val customConfigNote: String = ""
)

data class ExportedSkillBundle(
    val formatVersion: Int = 1,
    val exportedAtMs: Long,
    val name: String,
    val description: String,
    val body: String,
    val grantedScopes: List<String>,
    val customConfig: String
)

/**
 * Enforces least-privilege per-skill permission isolation & per-skill custom settings across
 * Universal Creation Skills, GitHub Playbook Skills, and Lifetime Skills.
 * No installed skill is auto-granted unrestricted cross-subsystem permissions.
 */
class SkillPermissionManager(private val appContext: Context) {

    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()

    fun getGrantedScopes(skillId: String, defaultCategory: SkillCategory? = null): Set<SkillPermissionScope> {
        val cleanId = sanitize(skillId)
        val raw = prefs.getStringSet(KEY_SCOPES_PREFIX + cleanId, null)
        if (raw == null) {
            return defaultScopesFor(defaultCategory)
        }
        return raw.mapNotNull { runCatching { SkillPermissionScope.valueOf(it) }.getOrNull() }.toSet()
    }

    fun isScopeGranted(skillId: String, scope: SkillPermissionScope, defaultCategory: SkillCategory? = null): Boolean =
        scope in getGrantedScopes(skillId, defaultCategory)

    fun setScopeGranted(skillId: String, scope: SkillPermissionScope, granted: Boolean, defaultCategory: SkillCategory? = null) {
        val current = getGrantedScopes(skillId, defaultCategory).toMutableSet()
        if (granted) current += scope else current -= scope
        prefs.edit().putStringSet(KEY_SCOPES_PREFIX + sanitize(skillId), current.map { it.name }.toSet()).apply()
    }

    fun getCustomConfig(skillId: String): String =
        prefs.getString(KEY_CONFIG_PREFIX + sanitize(skillId), "").orEmpty()

    fun setCustomConfig(skillId: String, configText: String) {
        prefs.edit().putString(KEY_CONFIG_PREFIX + sanitize(skillId), configText.trim()).apply()
    }

    fun exportSkillJson(
        skillId: String,
        name: String,
        description: String,
        body: String,
        defaultCategory: SkillCategory? = null
    ): String {
        val bundle = ExportedSkillBundle(
            exportedAtMs = System.currentTimeMillis(),
            name = name,
            description = description,
            body = body,
            grantedScopes = getGrantedScopes(skillId, defaultCategory).map { it.name },
            customConfig = getCustomConfig(skillId)
        )
        return gson.toJson(bundle)
    }

    fun parseImportedBundle(rawText: String, fallbackName: String = "Imported Skill"): ExportedSkillBundle? {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{")) {
            val bundle = runCatching { gson.fromJson(trimmed, ExportedSkillBundle::class.java) }.getOrNull()
            if (bundle != null && bundle.name.isNotBlank() && bundle.body.isNotBlank()) return bundle
        }
        val mdParsed = runCatching { SkillParser.parse(trimmed) }.getOrNull()
        if (mdParsed != null) {
            return ExportedSkillBundle(
                exportedAtMs = System.currentTimeMillis(),
                name = mdParsed.name,
                description = mdParsed.description,
                body = mdParsed.body,
                grantedScopes = listOf(SkillPermissionScope.WEB_PREVIEW.name),
                customConfig = ""
            )
        }
        return ExportedSkillBundle(
            exportedAtMs = System.currentTimeMillis(),
            name = fallbackName.ifBlank { "Imported Skill" },
            description = "Locally imported custom skill playbook",
            body = trimmed,
            grantedScopes = emptyList(),
            customConfig = ""
        )
    }

    companion object {
        private const val PREFS_NAME = "jarvis_skill_permissions"
        private const val KEY_SCOPES_PREFIX = "scopes_"
        private const val KEY_CONFIG_PREFIX = "cfg_"

        @Volatile private var instance: SkillPermissionManager? = null

        fun get(context: Context): SkillPermissionManager =
            instance ?: synchronized(this) {
                instance ?: SkillPermissionManager(context.applicationContext).also { instance = it }
            }

        /** Least-privilege defaults scoped tightly by skill category. */
        fun defaultScopesFor(category: SkillCategory?): Set<SkillPermissionScope> = when (category) {
            SkillCategory.FRONTEND_DESIGN,
            SkillCategory.THREE_D_WEB,
            SkillCategory.ANIMATION_MOTION -> setOf(SkillPermissionScope.WEB_PREVIEW, SkillPermissionScope.CLOUDFLARE_FLUX)
            SkillCategory.DOCUMENT_OOXML,
            SkillCategory.DOCUMENT_PDF,
            SkillCategory.DOCUMENT_ODF -> setOf(SkillPermissionScope.PRESENTATION_STUDIO, SkillPermissionScope.UNIVERSAL_FILES)
            SkillCategory.TESTING_QA -> setOf(SkillPermissionScope.BROWSER_ENGINE, SkillPermissionScope.WEB_PREVIEW)
            SkillCategory.ASSET_PIPELINE -> setOf(SkillPermissionScope.CLOUDFLARE_FLUX, SkillPermissionScope.GALLERY_MEDIA)
            else -> emptySet()
        }

        private fun sanitize(raw: String): String =
            raw.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]"), "_")
    }
}
