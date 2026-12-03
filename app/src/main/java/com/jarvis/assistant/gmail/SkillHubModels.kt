package com.jarvis.assistant.gmail

/** Reply authorization policy configured in API & Email Skill Hub. */
enum class ReplyMode(val storageValue: String, val label: String) {
    CONFIRMATION_REQUIRED("CONFIRMATION_REQUIRED", "Mode A — Confirmation Required"),
    AUTONOMOUS_SENDING("AUTONOMOUS_SENDING", "Mode B — Authorized Autonomous Sending");

    companion object {
        fun fromStorage(raw: String?): ReplyMode =
            entries.firstOrNull { it.storageValue.equals(raw?.trim(), ignoreCase = true) }
                ?: CONFIRMATION_REQUIRED
    }
}

/** Current Gmail OAuth authorization state. */
enum class GmailConnectionStatus {
    DISCONNECTED,
    CONNECTED,
    REAUTH_REQUIRED,
    ERROR
}

/** Gemini Flash / Pro models supported for built-in Jarvis intelligence & function calling. */
data class GeminiIntelligenceModelOption(
    val id: String,
    val displayName: String,
    val tier: String,
    val summary: String
)

/** Result of parsing an imported public Google OAuth JSON configuration. */
data class ParsedOAuthConfig(
    val clientId: String,
    val projectId: String?,
    val clientType: String,
    val packageName: String?,
    val redirectUri: String?,
    val strippedClientSecret: Boolean
)

/** Optional Google Custom Search configuration. */
data class CustomSearchConfig(
    val apiKey: String,
    val engineId: String,
    val enabled: Boolean
) {
    val isConfigured: Boolean get() = apiKey.isNotBlank() && engineId.isNotBlank()
}

/** Optional Custom Webhook configuration. */
data class WebhookConfig(
    val url: String,
    val secret: String,
    val enabled: Boolean
) {
    val isConfigured: Boolean get() = url.isNotBlank()
}

/** Execution status for the Sunday 9:00 AM Gmail intelligence auto-report. */
enum class ReportExecutionStatus(val label: String) {
    NEVER_RUN("Not yet run"),
    RUNNING("Running audit..."),
    SUCCEEDED("Completed"),
    SKIPPED_NO_AUTH("Skipped (Gmail disconnected)"),
    FAILED("Failed")
}

/** Persisted snapshot of Sunday Weekly Gmail Report configuration and status. */
data class SundayScheduleState(
    val enabled: Boolean,
    val hour: Int,
    val minute: Int,
    val lastRunAtMs: Long,
    val lastSuccessAtMs: Long,
    val lastStatus: ReportExecutionStatus,
    val lastMessage: String,
    val lastPdfPath: String?,
    val lastTurnId: String?,
    val nextRunAtMs: Long
)

object SkillHubCatalog {
    const val GMAIL_SCOPE = "https://www.googleapis.com/auth/gmail.modify"

    val INTELLIGENCE_MODELS: List<GeminiIntelligenceModelOption> = listOf(
        GeminiIntelligenceModelOption(
            id = "gemini-2.5-flash",
            displayName = "Gemini 2.5 Flash",
            tier = "Flash",
            summary = "Recommended • Fast reasoning & low-latency tool calling"
        ),
        GeminiIntelligenceModelOption(
            id = "gemini-2.5-pro",
            displayName = "Gemini 2.5 Pro",
            tier = "Pro",
            summary = "Deep email analysis, audit synthesis & complex reasoning"
        ),
        GeminiIntelligenceModelOption(
            id = "gemini-2.5-flash-lite",
            displayName = "Gemini 2.5 Flash Lite",
            tier = "Flash",
            summary = "Lightweight & high-throughput summarization"
        ),
        GeminiIntelligenceModelOption(
            id = "gemini-2.0-flash",
            displayName = "Gemini 2.0 Flash",
            tier = "Flash",
            summary = "Stable Flash generation for tool workflows"
        ),
        GeminiIntelligenceModelOption(
            id = "gemini-3-flash-preview",
            displayName = "Gemini 3 Flash Preview",
            tier = "Flash",
            summary = "Next-gen Flash preview model"
        ),
        GeminiIntelligenceModelOption(
            id = "gemini-3-pro-preview",
            displayName = "Gemini 3 Pro Preview",
            tier = "Pro",
            summary = "Next-gen Pro preview model"
        )
    )
}
