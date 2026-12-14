package com.jarvis.assistant.pdfintel

import android.content.res.AssetManager

/** The library bundled in the APK under `assets/pdf_styles/`. */
class AndroidPdfAssetSource(
    private val assets: AssetManager,
    private val root: String = "pdf_styles",
) : PdfAssetSource {
    override fun readText(path: String): String? {
        if (!PdfAssetSource.isSafePath(path)) return null
        return runCatching { assets.open("$root/$path").bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
    }

    override fun list(dir: String): List<String> {
        if (!PdfAssetSource.isSafePath(dir)) return emptyList()
        return runCatching { assets.list("$root/$dir")?.sorted().orEmpty() }.getOrDefault(emptyList())
    }
}
