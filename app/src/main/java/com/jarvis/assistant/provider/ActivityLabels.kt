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
    "create_presentation", "export_presentation", "create_styled_pdf", "generate_pdf_report", "restyle_pdf",
    "delete_path", "move_path", "deliver_file", "create_archive", "inspect_archive",
    "github_read_file", "github_put_file", "github_delete_file", "github_download_repo", "github_download_release_asset"
)

/** File steps that create or change a file, so the file counts as touched by this turn. */
private val FILE_WRITE_LABEL_TOOLS = setOf(
    "write_file", "edit_file", "append_file",
    "create_document", "edit_document", "create_presentation", "export_presentation",
    "create_styled_pdf", "generate_pdf_report", "restyle_pdf", "create_archive", "move_path",
    "github_put_file", "github_download_repo", "github_download_release_asset"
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
    val base = baseName() ?: responseFileName() ?: return null
    if (toolName in FILE_TOOLS) return base
    // An unknown tool only counts when the target really looks like a file path, not a sentence.
    val raw = target.trim()
    return base.takeIf { (raw.contains('/') || responseFileName() != null) && it.contains('.') && !it.contains(' ') }
}

private val RESPONSE_FILE = Regex("[A-Za-z0-9_][A-Za-z0-9_./-]*\\.(?:pdf|pptx|docx|xlsx|odt|ods|odp|zip|html?|md|txt|csv|json|png|jpe?g|svg)", RegexOption.IGNORE_CASE)

/** File named in the tool result ("Created presentations/deck.pptx …"), when the target was only the tool name. */
private fun ActivityStep.responseFileName(): String? {
    if (toolName !in FILE_TOOLS) return null
    val found = RESPONSE_FILE.find(response.orEmpty())?.value ?: return null
    return found.substringAfterLast('/').takeIf { it.isNotEmpty() && it !in PLACEHOLDER_TARGETS }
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
    "agent_plan" to Verb("Planning", "Finished the plan", "make a plan"),
    "agent_debug" to Verb("Debugging", "Finished debugging", "debug"),
    "agent_security" to Verb("Checking security", "Checked security", "check security"),
    "agent_custom" to Verb("Running your agent", "Your agent finished", "run your agent"),
    "agent_custom_writer" to Verb("Running your agent", "Your agent finished", "run your agent"),
    "agent_status" to Verb("Checking agents", "Checked agents", "check agents"),
    "agent_stop" to Verb("Stopping an agent", "Stopped an agent", "stop an agent"),
    "agent_send" to Verb("Following up with an agent", "Agent followed up", "follow up with an agent"),
    "agent_team" to Verb("Running the agent team", "Agent team finished", "run the agent team"),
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
    "memory_delete" to Verb("Deleting from memory", "Deleted from memory", "delete from memory"),
    "export_presentation" to Verb("Exporting presentation", "Exported presentation", "export presentation"),
    "open_presentation_studio" to Verb("Opening Presentation Studio", "Opened Presentation Studio", "open Presentation Studio"),
    "github_list_repos" to Verb("Listing repositories", "Listed repositories", "list repositories"),
    "github_repo_info" to Verb("Reading repository info", "Read repository info", "read repository info"),
    "github_list_branches" to Verb("Listing branches", "Listed branches", "list branches"),
    "github_create_branch" to Verb("Creating branch", "Created branch", "create branch"),
    "github_list_commits" to Verb("Listing commits", "Listed commits", "list commits"),
    "github_compare" to Verb("Comparing versions", "Compared versions", "compare versions"),
    "github_list_issues" to Verb("Listing issues", "Listed issues", "list issues"),
    "github_list_prs" to Verb("Listing pull requests", "Listed pull requests", "list pull requests"),
    "github_create_pr" to Verb("Creating pull request", "Created pull request", "create pull request"),
    "github_get_pr_diff" to Verb("Reading pull request changes", "Read pull request changes", "read pull request changes"),
    "github_actions_runs" to Verb("Checking build runs", "Checked build runs", "check build runs"),
    "github_status" to Verb("Checking GitHub status", "Checked GitHub status", "check GitHub status"),
    "github_search_repos" to Verb("Searching repositories", "Searched repositories", "search repositories"),
    "github_clone_repo" to Verb("Downloading repository", "Downloaded repository", "download repository"),
    "github_download_repo" to Verb("Downloading repository", "Downloaded repository", "download repository"),
    "github_release_assets" to Verb("Listing release files", "Listed release files", "list release files"),
    "github_download_release_asset" to Verb("Downloading release file", "Downloaded release file", "download release file"),
    "browser_open" to Verb("Opening page", "Opened page", "open page"),
    "browser_inspect" to Verb("Inspecting page", "Inspected page", "inspect page"),
    "browser_read_page" to Verb("Reading page", "Read page", "read page"),
    "browser_search_site" to Verb("Searching website", "Searched website", "search website"),
    "browser_back" to Verb("Going back", "Went back", "go back"),
    "browser_forward" to Verb("Going forward", "Went forward", "go forward"),
    "browser_reload" to Verb("Reloading page", "Reloaded page", "reload page"),
    "browser_action" to Verb("Using the page", "Used the page", "use the page"),
    "browser_eval" to Verb("Running page script", "Ran page script", "run page script"),
    "browser_screenshot" to Verb("Taking screenshot", "Took screenshot", "take screenshot"),
    "browser_tabs" to Verb("Listing browser tabs", "Listed browser tabs", "list browser tabs"),
    "browser_close_tab" to Verb("Closing browser tab", "Closed browser tab", "close browser tab"),
    "phone_open_app" to Verb("Opening app", "Opened app", "open app"),
    "phone_open_website" to Verb("Opening website", "Opened website", "open website"),
    "phone_search_in_app" to Verb("Searching in app", "Searched in app", "search in app"),
    "phone_set_volume" to Verb("Setting volume", "Set volume", "set volume"),
    "phone_set_brightness" to Verb("Setting brightness", "Set brightness", "set brightness"),
    "phone_flashlight" to Verb("Switching flashlight", "Switched flashlight", "switch flashlight"),
    "phone_media_control" to Verb("Controlling media", "Controlled media", "control media"),
    "phone_device_status" to Verb("Reading phone status", "Read phone status", "read phone status"),
    "phone_open_settings_page" to Verb("Opening settings", "Opened settings", "open settings"),
    "phone_inspect_screen" to Verb("Reading the screen", "Read the screen", "read the screen"),
    "phone_call" to Verb("Calling", "Called", "call"),
    "phone_send_whatsapp" to Verb("Sending WhatsApp message", "Sent WhatsApp message", "send WhatsApp message"),
    "uf_search_files" to Verb("Searching files", "Searched files", "search files"),
    "uf_find_duplicates" to Verb("Finding duplicate files", "Found duplicate files", "find duplicate files"),
    "uf_storage_analysis" to Verb("Analyzing storage", "Analyzed storage", "analyze storage"),
    "uf_preview_organize" to Verb("Previewing file organization", "Previewed file organization", "preview file organization"),
    "uf_apply_organize" to Verb("Organizing files", "Organized files", "organize files"),
    "uf_prepare_whatsapp_share" to Verb("Preparing WhatsApp share", "Prepared WhatsApp share", "prepare WhatsApp share"),
    "uf_open_hub" to Verb("Opening Files hub", "Opened Files hub", "open Files hub"),
    "task_plan" to Verb("Planning the task", "Planned the task", "plan the task"),
    "task_run" to Verb("Running the task", "Ran the task", "run the task"),
    "task_update" to Verb("Updating the task", "Updated the task", "update the task"),
    "task_status" to Verb("Checking task status", "Checked task status", "check task status"),
    "task_cancel" to Verb("Cancelling the task", "Cancelled the task", "cancel the task"),
    "skill_list" to Verb("Listing skills", "Listed skills", "list skills"),
    "skill_inspect_repo" to Verb("Inspecting skill", "Inspected skill", "inspect skill"),
    "skill_install" to Verb("Installing skill", "Installed skill", "install skill"),
    "skill_remove" to Verb("Removing skill", "Removed skill", "remove skill"),
    "project_export" to Verb("Exporting project", "Exported project", "export project"),
    "project_snapshot" to Verb("Saving project snapshot", "Saved project snapshot", "save project snapshot"),
    "project_restore" to Verb("Restoring project", "Restored project", "restore project"),
    "preview_status" to Verb("Checking preview", "Checked preview", "check preview"),
    "preview_stop" to Verb("Stopping preview", "Stopped preview", "stop preview"),
    "terminal_read" to Verb("Reading terminal", "Read terminal", "read terminal"),
    "terminal_sessions" to Verb("Listing terminal sessions", "Listed terminal sessions", "list terminal sessions"),
    "terminal_stop" to Verb("Stopping terminal", "Stopped terminal", "stop terminal"),
    "terminal_environment" to Verb("Checking terminal environment", "Checked terminal environment", "check terminal environment"),
    "process_list" to Verb("Listing processes", "Listed processes", "list processes"),
    "process_kill" to Verb("Stopping process", "Stopped process", "stop process"),
    "port_forward_start" to Verb("Starting port forward", "Started port forward", "start port forward"),
    "port_forward_stop" to Verb("Stopping port forward", "Stopped port forward", "stop port forward"),
    "port_forward_status" to Verb("Checking port forward", "Checked port forward", "check port forward"),
    "port_forward_detect" to Verb("Detecting ports", "Detected ports", "detect ports"),
    "web_citations" to Verb("Listing sources", "Listed sources", "list sources")
)

/** What a file step is called when its file name is unknown. */
private fun ActivityStep.genericObject(): String = when (toolName) {
    "create_document", "edit_document", "read_document", "review_document" -> "document"
    "create_presentation", "export_presentation" -> "presentation"
    "create_archive", "inspect_archive" -> "archive"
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
    // A skipped (cached/reused) step did not run this turn: never word it as if it did
    // ("Searched the web" for a search that never happened).
    if (opStatus == OpStatus.SKIPPED && state != StepState.FAILED && state != StepState.INTERRUPTED) {
        val what = verb?.infinitive ?: toolName.replace('_', ' ')
        return "Skipped " + what + obj + " (reused earlier result)"
    }
    if (verb == null) {
        val words = toolName.replace('_', ' ').trim().replace(WHITESPACE, " ")
        val human = if (words.isEmpty()) "Working" else words.replaceFirstChar { it.uppercase() }
        return when (state) {
            StepState.FAILED -> "Couldn't " + human.replaceFirstChar { it.lowercase() } + obj
            StepState.INTERRUPTED -> "Stopped during " + human.replaceFirstChar { it.lowercase() } + obj
            StepState.RUNNING, StepState.DONE -> human + obj
        }
    }
    return when (state) {
        StepState.RUNNING -> verb.present + obj
        StepState.DONE -> verb.done + obj
        StepState.FAILED -> "Couldn't " + verb.infinitive + obj
        StepState.INTERRUPTED -> "Stopped while " + verb.present.replaceFirstChar { it.lowercase() } + obj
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
        // Only a write that really completed (or is running right now) counts: failed,
        // interrupted and skipped/cached steps produced no file this turn.
        if (step.state == StepState.FAILED || step.state == StepState.INTERRUPTED) continue
        if (step.opStatus == OpStatus.SKIPPED || step.opStatus == OpStatus.FAILED) continue
        step.fileName()?.let { names += it }
    }
    return names.toList()
}
