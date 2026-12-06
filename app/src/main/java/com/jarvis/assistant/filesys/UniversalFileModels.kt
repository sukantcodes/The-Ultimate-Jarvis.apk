package com.jarvis.assistant.filesys

enum class FileCategory(val label: String) {
    PHOTO("Photos"),
    SCREENSHOT("Screenshots"),
    WALLPAPER("Wallpapers"),
    MEME("Memes"),
    VIDEO("Videos"),
    SCREEN_RECORDING("Screen Recordings"),
    AUDIO_RECORDING("Audio Recordings"),
    MUSIC("Music"),
    PDF("PDFs"),
    DOCUMENT("Documents"),
    APK("APKs"),
    ARCHIVE("Archives"),
    PROJECT("Projects"),
    OTHER("Other")
}

enum class StorageSourceKind(val label: String) {
    INTERNAL_SHARED("Internal Shared"),
    MEDIA_STORE("MediaStore"),
    SAF_EXTERNAL("SAF Folder"),
    USB_OTG("USB OTG"),
    SD_CARD("SD Card"),
    JARVIS_WORKSPACE("JARVIS Workspace")
}

data class IndexedFileEntry(
    val id: String,
    val name: String,
    val extension: String,
    val path: String,
    val uriString: String,
    val category: FileCategory,
    val sourceKind: StorageSourceKind,
    val sizeBytes: Long,
    val modifiedAtMs: Long,
    val mimeType: String,
    val folderLabel: String
)

data class SearchQuerySpec(
    val query: String = "",
    val categories: Set<FileCategory> = emptySet(),
    val extensions: Set<String> = emptySet(),
    val folderContains: String = "",
    val modifiedAfterMs: Long? = null,
    val modifiedBeforeMs: Long? = null,
    val minSizeBytes: Long? = null,
    val largestFirst: Boolean = false,
    val limit: Int = 50
)

data class ScoredFileResult(
    val entry: IndexedFileEntry,
    val score: Double
)

data class DuplicateGroup(
    val sha256: String,
    val sizeBytes: Long,
    val entries: List<IndexedFileEntry>
) {
    val reclaimableBytes: Long get() = (entries.size - 1).coerceAtLeast(0) * sizeBytes
}

data class CategoryStorageStat(
    val category: FileCategory,
    val count: Int,
    val totalBytes: Long
)

data class StorageAnalysisReport(
    val totalFiles: Int,
    val totalBytes: Long,
    val byCategory: List<CategoryStorageStat>,
    val largestFiles: List<IndexedFileEntry>,
    val duplicateGroups: List<DuplicateGroup>,
    val totalReclaimableDuplicateBytes: Long
)

enum class OrganizePreset(val label: String) {
    ORGANIZE_DOWNLOADS("Organize Downloads by Type"),
    SORT_VIDEOS_BY_DATE("Sort Videos by Year / Month"),
    SEPARATE_SCREENSHOTS("Separate Screenshots from Photos"),
    CUSTOM_RULE("Custom Organization Rule")
}

data class CustomOrganizeRule(
    val name: String,
    val categories: Set<FileCategory> = emptySet(),
    val extensions: Set<String> = emptySet(),
    val sourceFolderContains: String = "",
    val destinationRelativeDir: String,
    val sortByYearMonth: Boolean = false,
    val renameCleanly: Boolean = false
)

data class OrganizePlanItem(
    val entry: IndexedFileEntry,
    val sourcePath: String,
    val destinationPath: String,
    val suggestedName: String,
    val action: String,
    val reason: String
)

data class OrganizePlan(
    val preset: OrganizePreset,
    val title: String,
    val items: List<OrganizePlanItem>,
    val skippedCount: Int,
    val requiresUserConfirmation: Boolean
)

data class OrganizeExecutionResult(
    val succeeded: Int,
    val failed: Int,
    val movedFiles: List<String>,
    val errors: List<String>
)

data class FileOperationLogEntry(
    val timestampMs: Long,
    val action: String,
    val sourcePath: String,
    val destinationPath: String,
    val success: Boolean,
    val details: String
)
