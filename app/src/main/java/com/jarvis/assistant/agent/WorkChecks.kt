package com.jarvis.assistant.agent

import java.io.File

/** Which files a worker agent owns. Used to enforce what it may write and to decide which workers can run at the same time. */
object PathClaims {
    private fun norm(p: String): String {
        var s = p.trim().replace('\\', '/')
        while (s.startsWith("./")) s = s.removePrefix("./")
        s = s.replace(Regex("/{2,}"), "/").trimEnd('/')
        if (s.startsWith("/storage/emulated/0")) s = "/sdcard" + s.removePrefix("/storage/emulated/0")
        return s
    }

    /** True when [target] is the claimed file or lies inside the claimed folder. */
    fun covers(claim: File, target: File): Boolean {
        val c = claim.path.replace('\\', '/').trimEnd('/')
        val t = target.path.replace('\\', '/')
        return t == c || t.startsWith("$c/")
    }

    private fun stringOverlap(a: String, b: String) = a == b || a.startsWith("$b/") || b.startsWith("$a/")

    /**
     * Two workers may run side by side only when no file or folder of one is inside the other. When one uses absolute
     * paths and the other relative ones they could be the same place, so that pair is treated as overlapping.
     */
    fun overlaps(a: List<String>, b: List<String>): Boolean {
        val x = a.map(::norm).filter { it.isNotEmpty() }
        val y = b.map(::norm).filter { it.isNotEmpty() }
        if (x.any { ".." in it.split('/') } || y.any { ".." in it.split('/') }) return true
        if ((x.any { it.startsWith("/") } && y.any { !it.startsWith("/") }) || (y.any { it.startsWith("/") } && x.any { !it.startsWith("/") })) return true
        return x.any { p -> y.any { q -> stringOverlap(p, q) } }
    }

    /** The ids of calls whose claims are non-empty and overlap with no other call in the list. */
    fun parallelIds(claimsById: List<Pair<String, List<String>>>): Set<String> =
        claimsById.filter { (id, mine) ->
            id.isNotBlank() && mine.any { it.isNotBlank() } &&
                claimsById.none { (otherId, theirs) -> otherId != id && overlaps(mine, theirs) }
        }.map { it.first }.toSet()
}

/** Cheap, instant checks that catch the mistakes models make most: placeholders instead of code, broken JSON, empty files. */
object WorkChecks {
    private val CODE_EXT = setOf("kt", "java", "js", "mjs", "ts", "tsx", "jsx", "py", "html", "htm", "css", "json", "xml", "sh", "c", "cpp", "go", "rs", "php", "rb", "swift", "dart", "vue", "svelte")

    private val PLACEHOLDERS = listOf(
        "rest of (the )?(code|file|implementation|function|component)" to "\"rest of the code\" placeholder",
        "(existing|previous|original|remaining) code (here|goes here|remains|unchanged)" to "\"existing code\" placeholder",
        "your (code|implementation|logic) (goes )?here" to "\"your code here\" placeholder",
        "(todo|fixme)\\s*:?\\s*implement" to "TODO: implement",
        "implement (me|this|later)\\b" to "\"implement this\" placeholder",
        "lorem ipsum" to "lorem ipsum filler",
        "(?m)^\\s*(//|#|/\\*|<!--)\\s*\\.{3}\\s*(\\*/|-->)?\\s*$" to "a comment that is only \"...\"",
        "\\.\\.\\.\\s*\\((?:[^)]*)(unchanged|omitted|same as before|rest)[^)]*\\)" to "\"... (unchanged)\" omission"
    ).map { Regex(it.first, RegexOption.IGNORE_CASE) to it.second }

    fun isCode(name: String) = name.substringAfterLast('.', "").lowercase() in CODE_EXT

    /** A short description of the first placeholder found, or null when the text looks complete. */
    fun placeholder(text: String): String? = PLACEHOLDERS.firstOrNull { it.first.containsMatchIn(text) }?.second

    fun isValidJson(text: String) = ToolHooks.isValidJson(text)

    /** Problems found in [roots] (files or folders). Empty list means every check passed. */
    fun verify(roots: List<File>, display: (File) -> String = { it.path }): List<String> {
        val problems = ArrayList<String>()
        var seen = 0
        for (root in roots) {
            if (!root.exists()) { problems += "${display(root)} was not created"; continue }
            val files = if (root.isDirectory)
                root.walkTopDown().onEnter { it.name != "node_modules" && !it.name.startsWith(".") }.filter { it.isFile }.take(200).toList()
            else listOf(root)
            for (f in files) {
                if (++seen > 300) return problems
                if (f.length() == 0L) { problems += "${display(f)} is empty"; continue }
                if (!isCode(f.name) || f.length() > 1_500_000L) continue
                val text = runCatching { f.readText() }.getOrNull() ?: continue
                placeholder(text)?.let { problems += "${display(f)} contains $it" }
                val ext = f.extension.lowercase()
                if (ext == "json" && !isValidJson(text)) problems += "${display(f)} is not valid JSON"
                if ((ext == "html" || ext == "htm") && text.contains("<html", true) && !text.contains("</html>", true)) problems += "${display(f)} is cut off: no closing </html>"
            }
        }
        return problems
    }
}
