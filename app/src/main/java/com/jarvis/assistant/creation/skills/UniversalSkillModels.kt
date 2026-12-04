package com.jarvis.assistant.creation.skills

enum class SkillDeliveryMode {
    BUNDLED_APK,
    PRIVATE_CORE,
    DYNAMIC_GITHUB
}

enum class SkillCategory {
    FRONTEND_DESIGN,
    THREE_D_WEB,
    ANIMATION_MOTION,
    DOCUMENT_OOXML,
    DOCUMENT_PDF,
    DOCUMENT_ODF,
    SOFTWARE_ENGINEERING,
    SKILL_ROUTING,
    TESTING_QA,
    ASSET_PIPELINE
}

enum class LicenseStatus {
    VERIFIED_PERMISSIVE,
    STANDARD_NON_COMMERCIAL_CAVEAT,
    COPYLEFT_LGPL,
    UNSPECIFIED_LICENSE,
    UNKNOWN
}

enum class SecurityStatus {
    VERIFIED,
    CAUTION,
    QUARANTINED,
    BLOCKED
}

enum class CompatibilityStatus {
    COMPATIBLE,
    REQUIRES_ADAPTER,
    NEEDS_LOCAL_RUNTIME,
    INCOMPATIBLE
}

enum class SkillAdapterType {
    BUNDLED_ASSET,
    STANDARD_SKILL_MD,
    README_COLLECTION,
    AWESOME_DIRECTORY
}

data class SkillUpdateRecord(
    val timestampMs: Long,
    val fromCommit: String?,
    val toCommit: String?,
    val action: String,
    val summary: String
)

data class SecurityFinding(
    val severity: String, // INFO, WARN, HIGH, CRITICAL
    val code: String,
    val filePath: String,
    val detail: String
)

data class SecurityInspectionResult(
    val status: SecurityStatus,
    val licenseStatus: LicenseStatus,
    val contentSha256: String,
    val findings: List<SecurityFinding>,
    val blockedReasons: List<String>,
    val warnings: List<String>,
    val scriptFilesDetected: List<String>,
    val requiresManualApproval: Boolean
) {
    val isSafeToLoad: Boolean
        get() = status == SecurityStatus.VERIFIED || status == SecurityStatus.CAUTION
}

data class SkillCatalogEntry(
    val id: String,
    val name: String,
    val description: String,
    val triggers: List<String>,
    val repository: String,
    val canonicalRepository: String,
    val repoUrl: String,
    val branch: String,
    val pinnedCommitSha: String,
    val skillPaths: List<String>,
    val priority: Int,
    val deliveryMode: SkillDeliveryMode,
    val category: SkillCategory,
    val supportedTasks: List<String>,
    val supportedFormats: List<String>,
    val dependencies: List<String>,
    val runtimeRequirements: List<String>,
    val author: String,
    val licenseSpdx: String,
    val licenseStatus: LicenseStatus,
    val licenseNote: String,
    val adapterType: SkillAdapterType,
    val autoCoreApproved: Boolean,
    val complementaryGroup: String,
    val overlapsWith: List<String>,
    val overlapNote: String = ""
)

data class InstalledUniversalSkill(
    val skillId: String,
    val name: String,
    val description: String,
    val triggers: List<String>,
    val repository: String,
    val canonicalRepository: String,
    val sourcePath: String,
    val author: String,
    val licenseSpdx: String,
    val licenseStatus: LicenseStatus,
    val version: String,
    val commitHash: String,
    val dependencies: List<String>,
    val runtimeRequirements: List<String>,
    val supportedTasks: List<String>,
    val supportedFormats: List<String>,
    val installLocation: String,
    val deliveryMode: SkillDeliveryMode,
    val securityStatus: SecurityStatus,
    val securityFindings: List<SecurityFinding>,
    val compatibilityStatus: CompatibilityStatus,
    val compatibilityNote: String,
    val category: SkillCategory,
    val contentSha256: String,
    val rollbackCommitHash: String? = null,
    val rollbackContentPath: String? = null,
    val quarantined: Boolean = false,
    val enabled: Boolean = true,
    val updateHistory: List<SkillUpdateRecord> = emptyList(),
    val installedAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
)

enum class InstallStage {
    IDLE,
    PREPARING,
    DOWNLOADING,
    VERIFYING_SECURITY,
    INSTALLING,
    COMPLETE,
    PARTIAL_FAILURE
}

data class SkillInstallProgress(
    val stage: InstallStage = InstallStage.IDLE,
    val totalCount: Int = 0,
    val completedCount: Int = 0,
    val currentSkillId: String = "",
    val currentSkillName: String = "",
    val currentBytesRead: Long = 0L,
    val currentTotalBytes: Long = -1L,
    val failedSkills: Map<String, String> = emptyMap(),
    val message: String = ""
)

data class SelectedSkillContext(
    val skillId: String,
    val name: String,
    val category: SkillCategory,
    val deliveryMode: SkillDeliveryMode,
    val commitHash: String,
    val licenseSpdx: String,
    val instructionsBody: String,
    val matchReason: String
)

data class ResolvedSkillBundle(
    val selectedSkills: List<SelectedSkillContext>,
    val skippedOverlaps: List<String>,
    val isolatedPromptBlock: String,
    val estimatedTokens: Int
)
