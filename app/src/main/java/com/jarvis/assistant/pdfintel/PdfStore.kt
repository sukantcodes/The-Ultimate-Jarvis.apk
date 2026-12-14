package com.jarvis.assistant.pdfintel

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.security.MessageDigest

/** The user's PDF choices from the chat controls. Tool arguments given explicitly by the request override these. */
class PdfCreationSettings(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("pdf_intel_settings", Context.MODE_PRIVATE)

    var mode: PdfSelectionMode
        get() = runCatching { PdfSelectionMode.valueOf(prefs.getString("mode", null).orEmpty()) }.getOrDefault(PdfSelectionMode.AUTO)
        set(v) = prefs.edit().putString("mode", v.name).apply()
    var pageSize: String
        get() = prefs.getString("page_size", "A4").orEmpty().ifBlank { "A4" }
        set(v) = prefs.edit().putString("page_size", v).apply()
    var landscape: Boolean
        get() = prefs.getBoolean("landscape", false)
        set(v) = prefs.edit().putBoolean("landscape", v).apply()
    var medium: PdfMedium
        get() = runCatching { PdfMedium.valueOf(prefs.getString("medium", null).orEmpty()) }.getOrDefault(PdfMedium.HYBRID)
        set(v) = prefs.edit().putString("medium", v.name).apply()
    var manualStyleId: String?
        get() = prefs.getString("manual_style", null)?.takeIf { it.isNotBlank() }
        set(v) = prefs.edit().putString("manual_style", v.orEmpty()).apply()
    var manualFamilyId: String?
        get() = prefs.getString("manual_family", null)?.takeIf { it.isNotBlank() }
        set(v) = prefs.edit().putString("manual_family", v.orEmpty()).apply()
}

/**
 * Keeps what Change Style needs. A document is found again by the SHA-1 of its PDF bytes, so it still works after the chat copies the
 * file into its own storage under another name.
 */
class PdfDocumentStore(context: Context, private val catalog: PdfCatalog) {
    private val dir = File(context.applicationContext.filesDir, "pdf_intel/docs").apply { mkdirs() }

    fun save(pdf: File, saved: PdfSavedDocument) {
        val f = File(dir, hash(pdf) + ".json")
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(PdfSavedDocumentCodec.toJson(saved))
        if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
    }

    fun find(pdf: File): PdfSavedDocument? {
        if (!pdf.isFile) return null
        val f = File(dir, hash(pdf) + ".json")
        return if (f.isFile) PdfSavedDocumentCodec.fromJson(f.readText(), catalog) else null
    }

    companion object {
        fun hash(file: File): String {
            val md = MessageDigest.getInstance("SHA-1")
            file.inputStream().use { input -> val buf = ByteArray(64 * 1024); while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** The styles of the user's latest PDFs, newest first, so automatic choices keep rotating instead of repeating one look. */
class PdfStyleHistory(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("pdf_intel_history", Context.MODE_PRIVATE)

    fun recent(): List<String> = prefs.getString("recent", "").orEmpty().split(',').filter { it.isNotBlank() }

    fun record(styleId: String) {
        val updated = (listOf(styleId) + recent().filter { it != styleId }).take(PdfStyleRouter.HISTORY_WINDOW)
        prefs.edit().putString("recent", updated.joinToString(",")).apply()
    }
}
