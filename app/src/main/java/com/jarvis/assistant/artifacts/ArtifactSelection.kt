package com.jarvis.assistant.artifacts

import java.io.File

/**
 * Chooses what a finished job hands to the person: only the files that were asked for. Helper scripts, notes and
 * intermediate files stay in the workspace. A website is delivered as one zip with all of its files.
 */
object ArtifactSelection {
    sealed class Delivery {
        data class Single(val file: File) : Delivery()
        data class Project(val zipName: String, val files: Map<String, File>) : Delivery()
    }

    private val requestedKinds = listOf(
        Regex("(?i)\\bpdf\\b|पीडीएफ|পিডিএফ") to setOf("pdf"),
        Regex("(?i)\\b(pptx?|power ?point|presentation|slide ?deck|slides)\\b") to setOf("pptx"),
        Regex("(?i)\\b(excel|xlsx|spreadsheet)\\b") to setOf("xlsx"),
        Regex("(?i)\\b(docx|word (?:file|document))\\b") to setOf("docx"),
        Regex("(?i)\\bzip\\b") to setOf("zip"),
        Regex("(?i)\\bcsv\\b") to setOf("csv"),
        Regex("(?i)\\bapk\\b") to setOf("apk")
    )
    private val site = Regex("(?i)\\b(web ?sites?|web ?pages?|web ?app|landing page|portfolio|home ?page|games?|dashboard)\\b|वेबसाइट|ওয়েবসাইট|गेम|গেম")
    private val primary = setOf("pdf", "pptx", "docx", "xlsx", "zip", "apk")
    private val helpers = setOf("py", "sh", "pyc", "log", "tmp", "lock", "bak")
    private val webParts = setOf("html", "htm", "css", "js", "mjs", "json", "svg", "png", "jpg", "jpeg", "webp", "gif", "ico", "woff", "woff2", "ttf", "mp3", "wav", "mp4", "webmanifest", "txt", "md", "glb", "gltf")
    private val secret = Regex("(?i)(^|/)(\\.env.*|id_rsa|id_ed25519|.*\\.(pem|p12|jks|keystore|key)|credentials(\\.json)?|secrets?\\..*)$")

    fun requested(userText: String): Set<String> = requestedKinds.filter { it.first.containsMatchIn(userText) }.flatMap { it.second }.toSet()

    /**
     * [made] are files the tools reported; [detected] are files noticed on disk (used only when the tools reported
     * nothing useful). Pictures are shown inline elsewhere and are not turned into cards unless part of a website.
     */
    fun select(userText: String, made: List<File>, detected: List<File>, workspaceRoot: File?, zipProjects: Boolean = true): List<Delivery> {
        fun clean(list: List<File>) = list.filter { it.isFile && it.length() > 0 }.distinctBy { it.absolutePath }
        val tool = clean(made)
        val disk = clean(detected)
        val all = clean(tool + disk)
        val wanted = requested(userText)

        val html = all.filter { it.extension.lowercase() in setOf("html", "htm") }
        val isWebFiles = html.isNotEmpty() && (site.containsMatchIn(userText) || all.any { it.extension.lowercase() in setOf("css", "js") })
        if (isWebFiles && wanted.none { it != "zip" }) {
            if (!zipProjects) return all.filter { it.extension.lowercase() !in helpers && it.extension.lowercase() != "zip" }
                .sortedBy { if (it.name.equals("index.html", true)) 0 else 1 }.map { Delivery.Single(it) }
            project(html, all, workspaceRoot)?.let { return listOf(it) }
        }

        if (wanted.isNotEmpty()) {
            val hit = all.filter { it.extension.lowercase() in wanted }
            if (hit.isNotEmpty()) return newestPerName(hit)
        }
        val documents = tool.filter { it.extension.lowercase() in primary }.ifEmpty { disk.filter { it.extension.lowercase() in primary } }
        if (documents.isNotEmpty()) return newestPerName(documents)

        val rest = tool.ifEmpty { disk }.filter { it.extension.lowercase() !in helpers && !isPicture(it) }
        return rest.takeLast(4).map { Delivery.Single(it) }
    }

    private fun isPicture(f: File) = f.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif")

    private fun newestPerName(files: List<File>) = files.groupBy { it.name }.values.map { same -> Delivery.Single(same.maxByOrNull { it.lastModified() }!!) }

    private fun project(html: List<File>, all: List<File>, workspaceRoot: File?): Delivery.Project? {
        val entry = html.filter { it.name.equals("index.html", true) }.maxByOrNull { it.lastModified() } ?: html.maxByOrNull { it.lastModified() } ?: return null
        val dir = entry.canonicalFile.parentFile ?: return null
        val root = workspaceRoot?.canonicalFile
        // A folder of its own is packed whole; files lying loose in a shared folder are packed one by one.
        val shared = dir == root || dir.name.lowercase() in setOf("download", "downloads", "documents", "projects", "0", "sdcard")
        val members = if (shared) all.map { it.canonicalFile }.filter { it.path.startsWith(dir.path + File.separator) }
        else dir.walkTopDown().maxDepth(6).onEnter { it.name != "node_modules" && !it.name.startsWith(".") }.filter { it.isFile }.take(400).toList()
        val files = LinkedHashMap<String, File>()
        var size = 0L
        for (f in members) {
            val name = f.relativeTo(dir).path.replace(File.separatorChar, '/')
            if (f.name.startsWith(".") || f.extension.lowercase() !in webParts || secret.containsMatchIn(name)) continue
            size += f.length()
            if (size > 40_000_000L) break
            files[name] = f
        }
        if (files.isEmpty()) return null
        val base = (if (shared) entry.nameWithoutExtension else dir.name).replace(Regex("[^A-Za-z0-9._-]+"), "_").ifBlank { "website" }
        return Delivery.Project("$base.zip", files)
    }
}
