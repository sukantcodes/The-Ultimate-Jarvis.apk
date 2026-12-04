package com.jarvis.assistant.artifacts

import java.io.File
import java.util.Locale

/**
 * Detects real, verified, non-secret files produced by integrated Termux/terminal workflows or native
 * tools so they can be promoted into universal downloadable [ChatFileArtifact] cards in ChatBox.
 */
object TerminalArtifactDetector {

    private val SUPPORTED_EXTENSIONS = setOf(
        "pdf", "zip", "html", "htm", "pptx", "docx", "xlsx",
        "odt", "ods", "odp", "odg", "glb", "gltf",
        "png", "jpg", "jpeg", "webp", "gif",
        "txt", "json", "csv", "md", "apk", "svg", "tar", "gz", "tgz"
    )

    private val BLOCKED_EXTENSIONS = setOf(
        "key", "pem", "p12", "jks", "keystore", "env", "secret", "db", "db-wal", "db-shm"
    )

    private val PATH_TOKEN_REGEX = Regex(
        """(?:"([^"\n]+\.[A-Za-z0-9]{1,8})"|'([^'\n]+\.[A-Za-z0-9]{1,8})'|((?:/|~/)[^\s"'<>|;,\]]+\.[A-Za-z0-9]{1,8})|\b([A-Za-z0-9_./-]+\.(?:pdf|zip|html?|pptx|docx|xlsx|odt|ods|odp|odg|glb|gltf|png|jpe?g|webp|txt|json|csv|md|apk|svg))\b)"""
    )

    /**
     * Takes a pre-execution snapshot of supported files inside [roots] (`path -> mtime|size`)
     * so we can deterministically identify newly created or updated files after a command finishes.
     */
    fun snapshotRoots(roots: List<File>, maxFilesPerRoot: Int = 500): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for (root in roots) {
            if (!root.isDirectory) continue
            collectFiles(root, depth = 0, limit = maxFilesPerRoot) { file ->
                if (isShareableArtifactCandidate(file)) {
                    out[file.absolutePath] = file.lastModified() xor (file.length() shl 16)
                }
            }
        }
        return out
    }

    /**
     * Finds newly created or modified files in [roots] since [beforeSnapshot], plus any explicitly
     * referenced existing files found in [commandOutputTexts] inside allowed [allowedSearchRoots].
     */
    fun detectCreatedOrUpdatedFiles(
        beforeSnapshot: Map<String, Long>?,
        roots: List<File>,
        commandOutputTexts: List<String> = emptyList(),
        additionalAllowedDirs: List<File> = emptyList(),
        maxResults: Int = 12
    ): List<File> {
        val seen = LinkedHashSet<String>()
        val detected = ArrayList<File>()
        val validRoots = (roots + additionalAllowedDirs)
            .mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
            .distinct()

        // 1. Diff filesystem snapshot across workspace / working directories
        if (beforeSnapshot != null) {
            for (root in roots) {
                if (!root.isDirectory) continue
                collectFiles(root, depth = 0, limit = 500) { file ->
                    if (!isShareableArtifactCandidate(file)) return@collectFiles
                    val canonical = runCatching { file.canonicalFile }.getOrElse { file }
                    val sig = canonical.lastModified() xor (canonical.length() shl 16)
                    val prev = beforeSnapshot[file.absolutePath] ?: beforeSnapshot[canonical.absolutePath]
                    if (prev == null || prev != sig) {
                        if (seen.add(canonical.absolutePath)) {
                            detected.add(canonical)
                        }
                    }
                }
            }
        }

        // 2. Scan terminal/tool-result stdout text for verified output paths inside allowed directories
        for (text in commandOutputTexts) {
            if (text.isBlank()) continue
            for (match in PATH_TOKEN_REGEX.findAll(text)) {
                val rawToken = match.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: continue
                val candidate = resolveCandidatePath(rawToken, roots) ?: continue
                if (!isShareableArtifactCandidate(candidate)) continue
                val canonical = runCatching { candidate.canonicalFile }.getOrElse { continue }
                val insideSafeRoot = validRoots.isEmpty() || validRoots.any { root ->
                    canonical.path == root.path || canonical.path.startsWith(root.path + File.separator)
                }
                if (insideSafeRoot && seen.add(canonical.absolutePath)) {
                    detected.add(canonical)
                }
            }
        }

        return detected
            .sortedByDescending { it.lastModified() }
            .take(maxResults)
    }

    fun isShareableArtifactCandidate(file: File): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        val name = file.name
        if (name.startsWith(".")) return false
        val pathLower = file.absolutePath.lowercase(Locale.ROOT)
        if ("/.jarvis/" in pathLower || "/.git/" in pathLower || "/node_modules/" in pathLower || "/__pycache__/" in pathLower) {
            return false
        }
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext in BLOCKED_EXTENSIONS) return false
        val lowerName = name.lowercase(Locale.ROOT)
        if (lowerName == "audit.jsonl" || lowerName.contains("token") && lowerName.endsWith(".json")) {
            return false
        }
        return ext in SUPPORTED_EXTENSIONS
    }

    private fun resolveCandidatePath(token: String, searchRoots: List<File>): File? {
        val cleaned = token.trim().trimEnd('.', ',', ';', ':', ')', ']')
        if (cleaned.isBlank()) return null
        if (cleaned.startsWith("/")) {
            return File(cleaned).takeIf { it.isFile }
        }
        for (root in searchRoots) {
            val f = File(root, cleaned)
            if (f.isFile) return f
        }
        return null
    }

    private fun collectFiles(dir: File, depth: Int, limit: Int, visitor: (File) -> Unit) {
        if (depth > 4) return
        val name = dir.name
        if (name.startsWith(".") || name == "node_modules" || name == "__pycache__" || name == "build") return
        val children = dir.listFiles() ?: return
        var visited = 0
        for (child in children) {
            if (visited >= limit) break
            if (child.isDirectory) {
                collectFiles(child, depth + 1, limit - visited, visitor)
            } else if (child.isFile) {
                visitor(child)
                visited++
            }
        }
    }
}
