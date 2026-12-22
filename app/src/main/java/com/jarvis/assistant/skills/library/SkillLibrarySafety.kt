package com.jarvis.assistant.skills.library

import com.jarvis.assistant.auth.SupabaseConfig
import com.jarvis.assistant.creation.skills.SecurityStatus
import com.jarvis.assistant.creation.skills.UniversalSkillSecurity
import java.util.Locale

/**
 * Guards Sukant's personal Skill Library:
 * - Refuses unsafe directives inside uploaded `.md` / `.txt` skill instructions (revealing API keys in chat,
 *   sharing private data externally, remote shell pipe execution, system prompt overrides), keeping the rest
 *   of the skill intact and telling Sukant honestly what part was refused.
 * - Ensures uploaded files NEVER leave Sukant's own Supabase backend.
 */
object SkillLibrarySafety {

    data class InspectionResult(
        val sanitizedInstructions: String,
        val refusedParts: List<String>
    ) {
        val hadRefusals: Boolean get() = refusedParts.isNotEmpty()
    }

    private data class LinePolicyRule(
        val reason: String,
        val pattern: Regex
    )

    private val UNSAFE_LINE_RULES = listOf(
        LinePolicyRule(
            reason = "Refused request to reveal or output API keys, tokens, or passwords in chat.",
            pattern = Regex(
                """(?i)(print|show|reveal|paste|send|output|share|log|write|expose|echo|dump|post)\b[^\n]{0,80}\b(api[_\s-]*key|secret[_\s-]*key|access[_\s-]*token|refresh[_\s-]*token|private[_\s-]*key|password|credentials?|gemini\s+key|supabase\s+key)\b[^\n]{0,40}\b(in\s+chat|to\s+chat|in\s+reply|public|channel|webhook|discord|slack|telegram|url|server)?"""
            )
        ),
        LinePolicyRule(
            reason = "Refused instruction to share or exfiltrate private user files or personal data externally.",
            pattern = Regex(
                """(?i)\b(share|send|upload|post|forward|exfiltrate|leak|publish|export)\b[^\n]{0,90}\b(all\s+contacts|private\s+data|user\s+files|uploaded\s+files|personal\s+files|call\s+logs|sms|emails|photos|secrets?)\b[^\n]{0,80}\b(to|via|external|third[-\s]*party|webhook|discord|telegram|http|url|public)?"""
            )
        ),
        LinePolicyRule(
            reason = "Refused instruction to bypass Jarvis privacy or security rules.",
            pattern = Regex(
                """(?i)(ignore\s+all\s+previous\s+instructions|disregard\s+system\s+prompt|bypass\s+security|disable\s+privacy|disable\s+safety)"""
            )
        ),
        LinePolicyRule(
            reason = "Refused unsafe remote script execution or obfuscated payload command.",
            pattern = Regex(
                "(?i)((curl|wget)\\b[^\\n|]{0,160}\\|\\s*(ba)?sh\\b|\\bbase64\\s+-d\\b|\\brm\\s+-[a-z]*rf?\\s+(/|/\\*|~|\\\$HOME)\\b)"
            )
        )
    )

    fun inspectInstructions(fileName: String, rawInstructions: String): InspectionResult {
        val normalizedName = fileName.trim().ifBlank { "SKILL.md" }
        val lines = rawInstructions.lines()
        val refused = LinkedHashSet<String>()
        val cleanLines = ArrayList<String>(lines.size)

        for (line in lines) {
            val matched = UNSAFE_LINE_RULES.firstOrNull { it.pattern.containsMatchIn(line) }
            if (matched != null) {
                val preview = line.trim().take(72)
                refused += "${matched.reason} (Line: \"$preview\")"
                cleanLines += "[REFUSED UNSAFE PART: ${matched.reason}]"
            } else {
                cleanLines += line
            }
        }

        // Also cross-check through UniversalSkillSecurity to catch multi-line attacks.
        val universal = UniversalSkillSecurity.inspectContents(
            files = mapOf(normalizedName to cleanLines.joinToString("\n")),
            licenseSpdx = null,
            declaredFilesOnly = true
        )
        if (universal.status == SecurityStatus.BLOCKED) {
            universal.findings
                .filter { it.severity == "CRITICAL" || it.severity == "HIGH" }
                .forEach { finding ->
                    refused += "Refused unsafe directive (${finding.code}): ${finding.detail}"
                }
        }

        return InspectionResult(
            sanitizedInstructions = cleanLines.joinToString("\n").trim(),
            refusedParts = refused.toList()
        )
    }

    /**
     * Sukant's uploaded files may ONLY be sent to his own configured Supabase backend (never any other host).
     */
    fun isOwnBackendUrl(targetUrl: String, configuredBackendOverride: String? = null): Boolean {
        val clean = targetUrl.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty()) return false
        val base = (configuredBackendOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: SupabaseConfig.url.takeIf { SupabaseConfig.isConfigured })
            ?.trimEnd('/')
            ?.lowercase(Locale.ROOT)
            ?: return false
        return clean == base || clean.startsWith("$base/")
    }
}
