package com.jarvis.assistant.skills.library

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

enum class ReferenceFileKind(val key: String, val label: String) {
    IMAGE("image", "Image"),
    VIDEO("video", "Video"),
    PDF("pdf", "PDF"),
    TEXT("text", "Text"),
    OTHER("other", "File");

    companion object {
        fun fromKey(key: String?): ReferenceFileKind =
            entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: OTHER

        fun classify(mimeType: String?, fileName: String): ReferenceFileKind {
            val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return when {
                mime.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic") -> IMAGE
                mime.startsWith("video/") || ext in setOf("mp4", "m4v", "mov", "webm", "3gp", "mkv") -> VIDEO
                mime == "application/pdf" || ext == "pdf" -> PDF
                mime.startsWith("text/") || ext in setOf("txt", "md", "markdown", "json", "csv", "yaml", "yml", "xml") -> TEXT
                else -> OTHER
            }
        }
    }
}

data class SkillReferenceFile(
    val id: String,
    val name: String,
    val mimeType: String,
    val kind: ReferenceFileKind,
    val localPath: String,
    val sizeBytes: Long,
    val extractedText: String? = null,
    val cloudObjectPath: String? = null,
    val syncedAtMs: Long = 0L,
    val addedAtMs: Long = System.currentTimeMillis()
) {
    fun actualBytesOnDisk(): Long {
        val f = File(localPath)
        return if (f.isFile) f.length() else sizeBytes.coerceAtLeast(0L)
    }

    fun toJson(includeLocalPath: Boolean = true): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("mimeType", mimeType)
        put("kind", kind.key)
        if (includeLocalPath) put("localPath", localPath)
        put("sizeBytes", sizeBytes)
        if (!extractedText.isNullOrBlank()) put("extractedText", extractedText.take(8_000))
        if (!cloudObjectPath.isNullOrBlank()) put("cloudObjectPath", cloudObjectPath)
        put("syncedAtMs", syncedAtMs)
        put("addedAtMs", addedAtMs)
    }

    companion object {
        fun fromJson(o: JSONObject): SkillReferenceFile = SkillReferenceFile(
            id = o.optString("id"),
            name = o.optString("name"),
            mimeType = o.optString("mimeType", "application/octet-stream"),
            kind = ReferenceFileKind.fromKey(o.optString("kind")),
            localPath = o.optString("localPath", ""),
            sizeBytes = o.optLong("sizeBytes", 0L),
            extractedText = o.optString("extractedText", "").ifBlank { null },
            cloudObjectPath = o.optString("cloudObjectPath", "").ifBlank { null },
            syncedAtMs = o.optLong("syncedAtMs", 0L),
            addedAtMs = o.optLong("addedAtMs", 0L)
        )
    }
}

data class UserSkillEntry(
    val id: String,
    val name: String,
    val description: String,
    val instructionFileName: String,
    val instructionFilePath: String,
    val instructionsText: String,
    val refusedUnsafeNotes: List<String> = emptyList(),
    val references: List<SkillReferenceFile> = emptyList(),
    val enabled: Boolean = true,
    val deleted: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = createdAtMs,
    val syncedAtMs: Long = 0L
) {
    fun totalStorageBytes(): Long {
        val instBytes = File(instructionFilePath).takeIf { it.isFile }?.length()
            ?: instructionsText.toByteArray(Charsets.UTF_8).size.toLong()
        return instBytes + references.sumOf { it.actualBytesOnDisk() }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("description", description)
        put("instructionFileName", instructionFileName)
        put("instructionFilePath", instructionFilePath)
        put("instructionsText", instructionsText)
        put("refusedUnsafeNotes", JSONArray(refusedUnsafeNotes))
        put("references", JSONArray().apply { references.forEach { put(it.toJson(includeLocalPath = true)) } })
        put("enabled", enabled)
        put("deleted", deleted)
        put("createdAtMs", createdAtMs)
        put("updatedAtMs", updatedAtMs)
        put("syncedAtMs", syncedAtMs)
    }

    companion object {
        fun fromJson(o: JSONObject): UserSkillEntry {
            val refused = ArrayList<String>()
            val refusedArr = o.optJSONArray("refusedUnsafeNotes")
            if (refusedArr != null) {
                for (i in 0 until refusedArr.length()) {
                    refusedArr.optString(i).takeIf { it.isNotBlank() }?.let { refused += it }
                }
            }
            val refs = ArrayList<SkillReferenceFile>()
            val refsArr = o.optJSONArray("references")
            if (refsArr != null) {
                for (i in 0 until refsArr.length()) {
                    refsArr.optJSONObject(i)?.let { refs += SkillReferenceFile.fromJson(it) }
                }
            }
            return UserSkillEntry(
                id = o.optString("id"),
                name = o.optString("name"),
                description = o.optString("description", ""),
                instructionFileName = o.optString("instructionFileName", "SKILL.md"),
                instructionFilePath = o.optString("instructionFilePath", ""),
                instructionsText = o.optString("instructionsText", ""),
                refusedUnsafeNotes = refused,
                references = refs,
                enabled = o.optBoolean("enabled", true),
                deleted = o.optBoolean("deleted", false),
                createdAtMs = o.optLong("createdAtMs", 0L),
                updatedAtMs = o.optLong("updatedAtMs", 0L),
                syncedAtMs = o.optLong("syncedAtMs", 0L)
            )
        }
    }
}

data class SkillLibraryStorageSummary(
    val skillCount: Int,
    val referenceCount: Int,
    val totalBytes: Long
) {
    fun formatHuman(): String = when {
        totalBytes < 1024L -> "$totalBytes B"
        totalBytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", totalBytes / 1024.0)
        totalBytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", totalBytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", totalBytes / (1024.0 * 1024.0 * 1024.0))
    }
}

data class SkillSaveOutcome(
    val skill: UserSkillEntry,
    val refusedUnsafeParts: List<String>
)

data class SkillTaskContextBundle(
    val matchedSkills: List<UserSkillEntry>,
    val promptBlock: String,
    val preferredReferenceMediaPath: String?,
    val preferredTemplateId: String?
)
