package com.jarvis.assistant.filesys

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class UniversalFileOrganizerTest {

    private fun entryFor(file: File, modifiedAtMs: Long = System.currentTimeMillis()): IndexedFileEntry {
        val ext = file.extension.lowercase()
        val path = file.absolutePath
        return IndexedFileEntry(
            id = file.name,
            name = file.name,
            extension = ext,
            path = path,
            uriString = file.toURI().toString(),
            category = FileOrganizerEngine.classify(file.name, path),
            sourceKind = StorageSourceKind.INTERNAL_SHARED,
            sizeBytes = file.length(),
            modifiedAtMs = modifiedAtMs,
            mimeType = "*/*",
            folderLabel = file.parentFile?.name.orEmpty()
        )
    }

    @Test
    fun fuzzySearchFindsNaturalQueriesAndLargestDownloads() {
        val now = 1_750_000_000_000L
        val entries = listOf(
            IndexedFileEntry("1", "Physics_Practicals_2025.pdf", "pdf", "/sdcard/Documents/Physics_Practicals_2025.pdf", "u1", FileCategory.PDF, StorageSourceKind.INTERNAL_SHARED, 2_400_000L, now - 10_000L, "application/pdf", "Documents"),
            IndexedFileEntry("2", "lecture_recording.mp4", "mp4", "/sdcard/Download/lecture_recording.mp4", "u2", FileCategory.VIDEO, StorageSourceKind.INTERNAL_SHARED, 80_000_000L, now - 3L * 24 * 3600_000L, "video/mp4", "Download"),
            IndexedFileEntry("3", "jarvis_beta.apk", "apk", "/sdcard/Download/jarvis_beta.apk", "u3", FileCategory.APK, StorageSourceKind.INTERNAL_SHARED, 45_000_000L, now - 100L, "application/vnd.android.package-archive", "Download"),
            IndexedFileEntry("4", "Screenshot_20250601_1200.png", "png", "/sdcard/Pictures/Screenshot_20250601_1200.png", "u4", FileCategory.SCREENSHOT, StorageSourceKind.MEDIA_STORE, 420_000L, now - 100L, "image/png", "Pictures")
        )

        // Typo-tolerant fuzzy search ("phisics practical pdf")
        val phys = FileOrganizerEngine.search(entries, FileOrganizerEngine.parseNaturalQuery("open my phisics practical pdf", now))
        assertEquals("Physics_Practicals_2025.pdf", phys.first().entry.name)

        // Last week video
        val vids = FileOrganizerEngine.search(entries, FileOrganizerEngine.parseNaturalQuery("Find the video I downloaded last week", now))
        assertEquals("lecture_recording.mp4", vids.first().entry.name)

        // Largest in Downloads
        val dl = FileOrganizerEngine.search(entries, FileOrganizerEngine.parseNaturalQuery("Find the largest files in Downloads", now))
        assertEquals("lecture_recording.mp4", dl.first().entry.name)
        assertEquals("jarvis_beta.apk", dl[1].entry.name)

        // Classification check
        assertEquals(FileCategory.SCREENSHOT, entries[3].category)
    }

    @Test
    fun duplicateSha256FinderAndSafeOrganizationExecutionWorkEndToEnd() {
        val root = Files.createTempDirectory("uf-org").toFile()
        try {
            val dl = File(root, "Download").apply { mkdirs() }
            val pdf1 = File(dl, "notes_a.pdf").apply { writeBytes("identical-pdf-content".repeat(50).toByteArray()) }
            val pdf2 = File(dl, "notes_copy.pdf").apply { writeBytes("identical-pdf-content".repeat(50).toByteArray()) }
            val apk = File(dl, "tool_v1.apk").apply { writeBytes("apk-bytes-here".toByteArray()) }
            val unique = File(dl, "other.pdf").apply { writeBytes("completely-different-content".repeat(40).toByteArray()) }

            val entries = listOf(entryFor(pdf1), entryFor(pdf2), entryFor(apk), entryFor(unique))
            val dupes = FileOrganizerEngine.findDuplicates(entries)
            assertEquals(1, dupes.size)
            assertEquals(2, dupes.single().entries.size)

            // Dry-run plan preview leaves originals untouched
            val plan = FileOrganizerEngine.previewOrganization(entries, OrganizePreset.ORGANIZE_DOWNLOADS, root)
            assertEquals(4, plan.items.size)
            assertTrue(pdf1.exists())
            assertTrue(apk.exists())

            // Execute plan and verify audit logs + safe collision-free moves
            val logs = mutableListOf<FileOperationLogEntry>()
            val result = FileOrganizerEngine.applyPlan(plan) { logs += it }
            assertEquals(4, result.succeeded)
            assertEquals(0, result.failed)
            assertEquals(4, logs.size)
            assertTrue(File(root, "Download/Organized/PDFs/notes_a.pdf").isFile)
            assertTrue(File(root, "Download/Organized/APKs/tool_v1.apk").isFile)
            assertFalse(pdf1.exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
