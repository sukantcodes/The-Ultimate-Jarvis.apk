package com.jarvis.assistant.artifacts

import java.io.File

/** "Give me that PDF here": finds a file that already exists on the phone, so it can be handed over at once. */
object FileRecall {
    data class Request(val extensions: Set<String>, val words: List<String>)

    private val ask = Regex("(?i)\\b(give|send|show|share|attach|put|bring|do|dikhao|bhejo|dedo)\\b|दो|भेजो|দাও")
    private val where = Regex("(?i)\\b(artifacts?|in (?:the )?chat(?: ?box)?|here in chat|from (?:my )?downloads?|download folder)\\b|आर्टिफैक्ट|আর্টিফ্যাক্ট")
    private val create = Regex("(?i)\\b(create|make|generate|build|write|design|convert|banao|bana)\\b|बनाओ|বানাও")
    private val kinds = listOf(
        Regex("(?i)\\bpdf\\b|पीडीएफ|পিডিএফ") to setOf("pdf"),
        Regex("(?i)\\b(pptx?|power ?point|presentation|slides?)\\b") to setOf("pptx"),
        Regex("(?i)\\b(excel|xlsx|spreadsheet|sheet)\\b") to setOf("xlsx", "csv"),
        Regex("(?i)\\b(docx|word (?:file|document)|word)\\b") to setOf("docx"),
        Regex("(?i)\\bzip\\b") to setOf("zip")
    )
    private val any = setOf("pdf", "pptx", "xlsx", "docx", "zip", "csv", "html", "txt")
    private val stop = setOf(
        "give", "send", "show", "share", "attach", "put", "bring", "that", "this", "the", "file", "files", "artifact", "artifacts", "chat", "chatbox",
        "please", "from", "download", "downloads", "folder", "here", "into", "jarvis", "last", "latest", "again", "saved", "you", "created", "made", "just",
        "pdf", "ppt", "pptx", "powerpoint", "presentation", "slides", "excel", "xlsx", "spreadsheet", "sheet", "docx", "word", "document", "zip", "for", "and"
    )

    fun parse(text: String): Request? {
        val t = text.trim()
        if (t.length > 220 || !ask.containsMatchIn(t) || !where.containsMatchIn(t) || create.containsMatchIn(t)) return null
        val extensions = kinds.filter { it.first.containsMatchIn(t) }.flatMap { it.second }.toSet()
        if (extensions.isEmpty() && !Regex("(?i)\\bfiles?\\b").containsMatchIn(t)) return null
        val words = t.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 && it !in stop }
        return Request(extensions.ifEmpty { any }, words)
    }

    /** The best match: most name words found, then the newest. */
    fun find(request: Request, roots: List<File>): File? = roots.asSequence()
        .filter { it.isDirectory }
        .flatMap { root -> root.walkTopDown().maxDepth(4).onEnter { !it.name.startsWith(".") && it.name != "node_modules" }.asSequence() }
        .filter { it.isFile && it.length() > 0 && !it.name.startsWith(".") && it.extension.lowercase() in request.extensions }
        .take(20_000)
        .maxWithOrNull(compareBy<File> { f -> request.words.count { f.name.lowercase().contains(it) } }.thenBy { it.lastModified() })
}
