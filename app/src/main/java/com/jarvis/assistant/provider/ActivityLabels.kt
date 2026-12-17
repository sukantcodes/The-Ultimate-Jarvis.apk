package com.jarvis.assistant.provider

/**
 * Human-readable labels for live work activity: what Jarvis is doing right now, in plain words.
 *
 * Pure and Android-free, like [WorkActivityStore], so the ChatBox (and unit tests) can read the same
 * wording the engine produces. A running step reads in the present tense ("Writing index.html"), a
 * finished one in the past tense ("Wrote index.html") and a failed one honestly ("Couldn't write
 * index.html"). File steps are named by base name only; the full path stays on [ActivityStep.target]
 * for any surface that wants to show where the file lives.
 */

/** Tools that act on one file (or path) named by [ActivityStep.target]. */
private val FILE_TOOLS = setOf(
    "write_file", "edit_file", "append_file", "read_file",
    "create_document", "edit_document", "read_document", "review_document",
    "create_presentation", "create_styled_pdf", "generate_pdf_report", "restyle_pdf",
    "delete_path", "move_path", "deliver_file",
    "github_read_file", "github_put_file", "github_delete_file"
)

/** File steps that create or change a file, so the file counts as touched by this turn. */
private val FILE_WRITE_LABEL_TOOLS = setOf(
    "write_file", "edit_file", "append_file",
    "create_document", "edit_document", "create_presentation",
    "create_styled_pdf", "generate_pdf_report", "restyle_pdf",
    "github_put_file"
)

/** Tools whose target is a command, query or name rather than a path, so it is never a file name. */
private val NON_FILE_TARGET_TOOLS = setOf(
    "terminal_run", "search_web", "web_search", "todo_write",
    "make_directory", "project_create", "project_check", "project_validate_browser",
    "preview_start", "fetch_url", "web_fetch", "open_url"
)

/** Fallback targets the tool loop uses when a path argument is missing; never real names. */
private val PLACEHOLDER_TARGETS = setOf("file", "folder", "Plan", "terminal", "web search")

private const val MAX_LABEL_NAME_CHARS = 60

private val WHITESPACE = Regex("\\s+")

/** Base name of a path-like target ("projects/site/index.html" -> "index.html"), or null when there is none. */
private fun ActivityStep.baseName(): String? {
    val raw = target.trim().trim('`', '"', '\'')
    if (raw.isEmpty() || raw == toolName || raw.contains('\n')) return null
    val base = raw.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').trim()
    if (base.isEmpty() || base in PLACEHOLDER_TARGETS) return null
    return base
}

/**
 * The file this step acts on, by base name only ("index.html"), or null when the step is not about a
 * file or its target does not look like a file path. A folder step ([make_directory]) and a command
 * or search step therefore return null even though their targets have a last path segment.
 */
fun ActivityStep.fileName(): String? {
    if (toolName in NON_FILE_TARGET_TOOLS) return null
    val base = baseName() ?: return null
    if (toolName in FILE_TOOLS) return base
    // An unknown tool only counts when the target really looks like a file path, not a sentence.
    val raw = target.trim()
    return base.takeIf { raw.contains('/') && it.contains('.') && !it.contains(' ') }
}

/** True when this step reads, writes, edits or otherwise acts on one file or path. */
fun ActivityStep.isFileStep(): Boolean = toolName in FILE_TOOLS

/** Present tense, past tense and the infinitive used after "Couldn't", for one tool. */
private class Verb(val present: String, val done: String, val infinitive: String)

private val VERBS = mapOf(
    "write_file" to Verb("Writing", "Wrote", "write"),
    "append_file" to Verb("Adding to", "Added to", "add to"),
    "edit_file" to Verb("Editing", "Edited", "edit"),
    "read_file" to Verb("Reading", "Read", "read"),
    "create_document" to Verb("Creating", "Created", "create"),
    "edit_document" to Verb("Editing", "Edited", "edit"),
    "read_document" to Verb("Reading", "Read", "read"),
    "review_document" to Verb("Checking", "Checked", "check"),
    "create_presentation" to Verb("Creating", "Created", "create"),
    "create_styled_pdf" to Verb("Creating", "Created", "create"),
    "generate_pdf_report" to Verb("Creating", "Created", "create"),
    "restyle_pdf" to Verb("Restyling", "Restyled", "restyle"),
    "delete_path" to Verb("Deleting", "Deleted", "delete"),
    "move_path" to Verb("Moving", "Moved", "move"),
    "deliver_file" to Verb("Delivering", "Delivered", "deliver"),
    "github_read_file" to Verb("Reading", "Read", "read"),
    "github_put_file" to Verb("Writing", "Wrote", "write"),
    "github_delete_file" to Verb("Deleting", "Deleted", "delete"),
    "make_directory" to Verb("Creating folder", "Created folder", "create folder"),
    "project_create" to Verb("Creating project", "Created project", "create project"),
    "project_check" to Verb("Checking project", "Checked project", "check project"),
    "project_validate_browser" to Verb("Checking project", "Checked project", "check project"),
    "preview_start" to Verb("Starting preview", "Started preview", "start preview"),
    "terminal_run" to Verb("Running command", "Ran command", "run command"),
    "find_files" to Verb("Searching files", "Searched files", "search files"),
    "search_files" to Verb("Searching files", "Searched files", "search files"),
    "list_files" to Verb("Listing files", "Listed files", "list files"),
    "github_list_files" to Verb("Listing files", "Listed files", "list files"),
    "grep" to Verb("Searching code", "Searched code", "search code"),
    "github_search_code" to Verb("Searching code", "Searched code", "search code"),
    "search_document" to Verb("Searching the document", "Searched the document", "search the document"),
    "search_web" to Verb("Searching the web", "Searched the web", "search the web"),
    "web_search" to Verb("Searching the web", "Searched the web", "search the web"),
    "fetch_url" to Verb("Fetching page", "Fetched page", "fetch page"),
    "web_fetch" to Verb("Fetching page", "Fetched page", "fetch page"),
    "open_url" to Verb("Opening page", "Opened page", "open page"),
    "todo_write" to Verb("Updating the plan", "Updated the plan", "update the plan"),
    "agent_explore" to Verb("Researching", "Finished researching", "research"),
    "agent_worker" to Verb("Working on a subtask", "Finished a subtask", "finish a subtask"),
    "agent_review" to Verb("Reviewing the work", "Reviewed the work", "review the work"),
    "asset_search" to Verb("Searching assets", "Searched assets", "search assets"),
    "asset_import" to Verb("Importing asset", "Imported asset", "import asset"),
    "inspect_3d_model" to Verb("Inspecting model", "Inspected model", "inspect model"),
    "create_archive" to Verb("Creating archive", "Created archive", "create archive"),
    "inspect_archive" to Verb("Inspecting archive", "Inspected archive", "inspect archive"),
    "compare_documents" to Verb("Comparing documents", "Compared documents", "compare documents"),
    "memory_save" to Verb("Saving to memory", "Saved to memory", "save to memory"),
    "memory_search" to Verb("Searching memory", "Searched memory", "search memory"),
    "memory_list" to Verb("Reading memory", "Read memory", "read memory"),
    "memory_delete" to Verb("Deleting from memory", "Deleted from memory", "delete from memory")
)

/** What a file step is called when its file name is unknown. */
private fun ActivityStep.genericObject(): String = when (toolName) {
    "create_document", "edit_document", "read_document", "review_document" -> "document"
    "create_presentation" -> "presentation"
    "create_styled_pdf", "generate_pdf_report", "restyle_pdf" -> "PDF"
    else -> "file"
}

private fun cappedName(name: String): String =
    if (name.length <= MAX_LABEL_NAME_CHARS) name else name.take(MAX_LABEL_NAME_CHARS - 1).trimEnd() + "…"

/** The thing a step acts on, as it should appear after the verb ("" when the verb already says it). */
private fun ActivityStep.labelObject(): String = when {
    toolName in FILE_TOOLS -> " " + cappedName(fileName() ?: genericObject())
    toolName == "make_directory" -> baseName()?.let { " " + cappedName(it) }.orEmpty()
    toolName in setOf("project_create", "project_check", "project_validate_browser", "preview_start") -> {
        val name = target.trim()
        if (name.isEmpty() || name == toolName) "" else " " + cappedName(name.replace(WHITESPACE, " "))
    }
    toolName == "search_web" || toolName == "web_search" -> {
        val query = target.trim().replace(WHITESPACE, " ")
        if (query.isEmpty() || query == toolName || query in PLACEHOLDER_TARGETS) ""
        else ": " + cappedName(query)
    }
    toolName == "fetch_url" || toolName == "web_fetch" || toolName == "open_url" -> {
        val host = target.trim()
            .substringAfter("://", "")
            .substringBefore('/')
            .substringBefore('?')
            .trim()
        if (host.isEmpty() || host == toolName || host.contains(' ')) "" else " from " + cappedName(host)
    }
    // A tool with a known verb phrase ("Running command") needs no object; an unknown tool still
    // names its file when it has one.
    toolName in VERBS -> ""
    else -> fileName()?.let { " " + cappedName(it) }.orEmpty()
}

/**
 * What this step is doing, did, or failed to do, in plain words: "Writing index.html" while it runs,
 * "Wrote index.html" once it is done, "Couldn't write index.html" when it failed. File steps use the
 * base name; the full path remains on [ActivityStep.target].
 */
fun ActivityStep.humanLabel(): String {
    val verb = VERBS[toolName]
    val obj = labelObject()
    if (verb == null) {
        val words = toolName.replace('_', ' ').trim().replace(WHITESPACE, " ")
        val human = if (words.isEmpty()) "Working" else words.replaceFirstChar { it.uppercase() }
        return when (state) {
            StepState.FAILED -> "Couldn't " + human.replaceFirstChar { it.lowercase() } + obj
            StepState.RUNNING, StepState.DONE -> human + obj
        }
    }
    return when (state) {
        StepState.RUNNING -> verb.present + obj
        StepState.DONE -> verb.done + obj
        StepState.FAILED -> "Couldn't " + verb.infinitive + obj
    }
}

/** The honest "what is happening" line for a mode before any tool step or phase says something better. */
internal fun defaultPhaseForMode(mode: String): String = when (mode) {
    "ask" -> "Thinking…"
    "debug" -> "Investigating…"
    "code" -> "Working on the code…"
    else -> "Planning…"
}

/**
 * The one line that says what Jarvis is doing right now: the running step's label when a tool is
 * running, otherwise the current non-tool [TurnActivity.phase], otherwise a mode-appropriate default
 * ("Thinking…" in Ask). A finished turn reports its outcome ("Done", "Paused", "Couldn't finish")
 * instead of pretending to still be thinking.
 */
fun TurnActivity.currentActionLabel(): String {
    steps.lastOrNull { it.state == StepState.RUNNING }?.let { return it.humanLabel() }
    val cleanPhase = phase.trim()
    if (cleanPhase.isNotEmpty()) return cleanPhase
    if (!running) return when {
        interrupted -> "Paused"
        failed -> "Couldn't finish"
        else -> "Done"
    }
    return defaultPhaseForMode(mode)
}

/**
 * Distinct base names of the files this turn has written, edited or created so far, in the order they
 * were first touched. The file being written right now counts; a failed write does not, because the
 * file was not actually produced.
 */
fun TurnActivity.filesTouched(): List<String> {
    val names = LinkedHashSet<String>()
    for (step in steps) {
        if (step.toolName !in FILE_WRITE_LABEL_TOOLS) continue
        if (step.state == StepState.FAILED) continue
        step.fileName()?.let { names += it }
    }
    return names.toList()
}
