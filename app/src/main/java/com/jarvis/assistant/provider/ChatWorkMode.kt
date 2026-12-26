package com.jarvis.assistant.provider

import android.content.Context
import com.jarvis.assistant.tools.ToolBackend
import com.jarvis.assistant.tools.ToolCall
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec

/**
 * What the ChatBox model is asked to do. The mode decides which tools it may use and what it is told to produce:
 *  - ASK: answers questions only, never code, no tools.
 *  - DEBUG: finds and explains bugs in pasted code or in a file or folder from the phone, read-only unless asked to fix.
 *  - CODE: writes code into the chat only; no files, no folders, no commands.
 *  - DEVELOP: the full builder (files, folders, local server, preview). The default.
 */
enum class ChatWorkMode(
    val key: String,
    val label: String,
    val inputHint: String,
    val usesTools: Boolean,
    /** Tools the model may use in this mode, or null for all of them. Ignored when [usesTools] is false. */
    val allowedTools: Set<String>?,
    val instruction: String,
    /**
     * Read-only lookups a mode that normally uses no tools may still make, but only on a turn that clearly needs them (see
     * [LookupIntent]). Nothing here can create, change or run anything.
     */
    val lookupTools: Set<String> = emptySet()
) {
    ASK(
        key = "ask",
        label = "Ask",
        inputHint = "Ask me anything…",
        usesTools = false,
        allowedTools = emptySet(),
        instruction = "MODE: ASK. Give the answer itself, straight away. Your first sentence must already be the answer. Never show your thinking or planning, and never describe the request: " +
            "do not write things like 'The user asked', 'The user wants', 'You asked me', 'Let me think', 'I need to' or 'Okay,'. Do not restate the question and do not add a preamble or a closing offer. Keep simple answers short. " +
            "Keep the whole answer under about 120 words unless the person asks for detail: the direct answer first, then at most 5 short bullets. " +
            "Use a markdown table only to compare several things, a heading only in a long answer the person asked for, and **bold** for at most a few key terms. " +
            "Do not use ==highlighted== text, colour marks such as {red:text} or size marks such as {big:text} unless the person asks for them. " +
            "You only answer questions. Do NOT write any code, code blocks, scripts or commands, and do not create or change files. " +
            "If the user asks you to write or fix code, say in one short line that Ask mode only answers questions and suggest Code, Debug or Develop mode. You have no tools in this mode, " +
            "except that when a question needs fresh or personal facts (news, prices, weather, today's information, something saved in memory) a read-only web and memory lookup is offered; " +
            "use it only to fetch the facts, then answer in this mode's style.",
        lookupTools = setOf("web_search", "web_fetch", "web_citations", "memory_search", "memory_list", "chatbox_read")
    ),
    DEBUG(
        key = "debug",
        label = "Debug",
        inputHint = "Paste code, or a file / folder path or name…",
        usesTools = true,
        allowedTools = setOf(
            "list_files", "read_file", "search_files", "read_document", "search_document", "compare_documents", "inspect_archive",
            "edit_file", "write_file", "append_file", "terminal_run", "project_check",
            "web_search", "web_fetch", "memory_search", "github_read_file", "github_search_code",
            "agent_explore", "agent_review", "agent_plan", "agent_debug", "agent_security", "agent_custom", "agent_status", "agent_stop"
        ),
        instruction = "MODE: DEBUG. These mode rules override the tool rules above. The user gives you code, or a file or folder path, or only a file or folder name. " +
            "If they give only a name, find it yourself: use list_files on /sdcard, /storage/emulated/0 and the workspace and search_files until you locate it; if several match, list them and ask which one. " +
            "Read the file, or walk the folder and read its source files, then find every real problem: crashes, wrong logic, unhandled edge cases, bad imports, syntax errors, security holes, resource leaks. " +
            "For each problem give the file and line, what is wrong and why, and the corrected code. Never invent file contents: only talk about what you really read. " +
            "Do NOT change any file unless the user asks you to fix or apply it. When they do, make the smallest correct change with edit_file and read the file again to confirm. " +
            "Never start a preview or a server in this mode."
    ),
    CODE(
        key = "code",
        label = "Code",
        inputHint = "Describe the code you want…",
        usesTools = false,
        allowedTools = emptySet(),
        instruction = "MODE: CODE. Write the code directly in your reply, in fenced code blocks with the language name, complete and ready to run, with one or two lines on how to run it. " +
            "You have no tools in this mode: never create files or folders, never run commands, never say you saved anything. The user copies the code from the chat. " +
            "Keep each block self-contained, with no placeholders or TODOs. " +
            "The only exception to having no tools is reading the web for documentation when the user asks you to look something up.",
        lookupTools = setOf("web_search", "web_fetch", "web_citations", "memory_search")
    ),
    DEVELOP(
        key = "develop",
        label = "Develop",
        inputHint = "Describe what to build…",
        usesTools = true,
        allowedTools = null,
        instruction = "MODE: DEVELOP. You are a full-stack builder. Create real files and folders in the workspace, write complete production-grade code with no placeholders, shortcuts or TODOs, " +
            "check the result (project_check, running it), and when a website or web app is ready start the local server and its preview. " +
            "Follow the user's prompt exactly, whether it is one line or a long specification, and keep working until everything is finished and working."
    );

    companion object {
        /** How every written chat reply is laid out, whatever the mode. */
        const val REPLY_STYLE = "REPLY LAYOUT: write replies that are easy to scan, the way the best chat assistants do. " +
            "Open with the direct answer in one or two sentences. Keep paragraphs to three sentences or fewer, with a blank line between blocks. " +
            "When there is more than one topic, give each a short ### heading. Use numbered lists for steps and bullets for sets of points, " +
            "one idea per item, starting the item with a **bold label** when that helps. Use a table to compare things across several attributes. " +
            "Put a --- rule only between major sections. A greeting or a one-line answer stays plain, with no headings or lists."

        val DEFAULT = DEVELOP
        fun fromKey(key: String?): ChatWorkMode = values().firstOrNull { it.key == key } ?: DEFAULT
    }
}

/** Dynamic Response UI guidance appended to every mode prompt; modes keep their own rules/animation untouched. */
fun dynamicUiDirective(mode: ChatWorkMode): String =
    com.jarvis.assistant.ui.chat.dynamic.ResponseSelector.promptDirective(mode.key)

/** Per-turn reinforcement naming the exact components this question needs; appended to the user turn itself. */
fun dynamicTurnDirective(mode: ChatWorkMode, query: String): String =
    com.jarvis.assistant.ui.chat.dynamic.ResponseSelector.turnDirective(query, mode.key)

/**
 * Decides whether this message needs a live lookup in a mode that otherwise has no tools. Ordinary questions never match,
 * so Ask and Code stay as fast and simple as they were; only a request for fresh or remembered facts opens the lookup.
 */
object LookupIntent {
    const val NOTE = "\n\n[LOOKUP ONLY] In this turn you may use only the read-only lookup tools you were offered (web search/fetch, memory). " +
        "You still have no file, folder, terminal or app tools. Look up what is needed, then answer in the style the mode asks for."

    private val ASK_HINTS = listOf(
        "search the web", "search online", "search for", "google ", "look up", "lookup", "latest", "news", "today", "right now",
        "current price", "price of", "weather", "score", "stock price", "exchange rate", "http://", "https://", "www.",
        "my memory", "remember", "did i tell", "what did i", "previous chat", "earlier chat",
        "khabar", "aaj ka", "abhi ", "mausam", "daam", "kitne ka", "dhundh", "khoj"
    )
    private val CODE_HINTS = listOf(
        "search the web", "search online", "google ", "look up", "lookup", "documentation", "latest version", "http://", "https://", "www.", "stack overflow"
    )
    private val OTHER_SCRIPT_HINTS = listOf("आज", "ताज़ा", "ताजा", "खबर", "समाचार", "कीमत", "मौसम", "खोज", "इंटरनेट", "ऑनलाइन", "सर्च", "याद")

    fun matches(mode: ChatWorkMode, text: String): Boolean {
        if (mode.usesTools || mode.lookupTools.isEmpty()) return false
        val lower = text.lowercase()
        val hints = if (mode == ChatWorkMode.CODE) CODE_HINTS else ASK_HINTS
        if (hints.any { lower.contains(it) }) return true
        return mode == ChatWorkMode.ASK && OTHER_SCRIPT_HINTS.any { text.contains(it) }
    }
}

object ChatWorkModeStore {
    private const val PREFS = "jarvis_chat_work_mode"
    private const val KEY = "mode"

    fun get(context: Context): ChatWorkMode =
        ChatWorkMode.fromKey(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, ChatWorkMode.DEFAULT.key))

    fun set(context: Context, mode: ChatWorkMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, mode.key).apply()
    }
}

/** Default sampling temperature for work modes (Develop/Code/Debug). Ask mode keeps provider default. */
object WorkTemperatureStore {
    private const val PREFS = "jarvis_chat_work_mode"
    private const val KEY = "work_temperature"
    const val DEFAULT_WORK_TEMP = 0.3

    fun get(context: Context): Double =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(KEY, DEFAULT_WORK_TEMP.toFloat()).toDouble().coerceIn(0.0, 1.2)

    fun set(context: Context, temp: Double) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat(KEY, temp.coerceIn(0.0, 1.2).toFloat()).apply()
    }

    fun effectiveFor(mode: ChatWorkMode, configuredProviderTemp: Double?, workTemp: Double = DEFAULT_WORK_TEMP): Double? {
        if (configuredProviderTemp != null) return configuredProviderTemp
        return if (mode == ChatWorkMode.ASK) null else workTemp
    }
}

/** Lets the model use only the tools a mode allows. Everything else is neither offered nor executed. */
class FilteredToolBackend(private val inner: ToolBackend, private val allowed: Set<String>) : ToolBackend {
    override fun specs(): List<ToolSpec> = inner.specs().filter { it.name in allowed }

    override suspend fun execute(call: ToolCall): ToolResult =
        if (call.name in allowed) inner.execute(call) else ToolResult.Error("${call.name} is not available in this mode.")
}

/** Ask mode never shows code, even if the model writes some: fenced blocks are replaced by a short note. */
object AskModeGuard {
    const val NOTE = "_(Ask mode doesn't write code. Switch to Code or Develop mode for that.)_"

    private val thinkBlock = Regex("(?is)<(think|thinking|thought|reasoning)>.*?(</\\1>|$)")
    private val narration = Regex(
        "(?i)^\\s*(okay,?\\s+|ok,?\\s+|alright,?\\s+|so,?\\s+|let me think[^\\n]*\\n\\s*)?" +
            "(the user|user)\\s+(is\\s+)?(asked|asks|asking|wants|wanted|is asking|would like|needs|said|wrote|is curious|seems)\\b[^\\n]*\\n+"
    )
    private val planLine = Regex("(?i)^\\s*(let me think|let me break|i need to (figure|understand|answer|think|explain)|i should (answer|explain|respond))\\b[^\\n]*\\n+")

    /** Removes <think> blocks and leading "The user asked me…" narration so only the answer remains. */
    fun clean(text: String): String {
        var t = thinkBlock.replace(text, "")
        // While a block is still open (no closing tag yet) it was removed through the end above.
        repeat(4) {
            val m = narration.find(t) ?: planLine.find(t) ?: return@repeat
            if (m.range.first != 0 || m.value.length >= t.length) return@repeat
            t = t.substring(m.value.length)
        }
        return t.trimStart()
    }

    fun strip(raw: String): String {
        val text = clean(raw)
        if (!text.contains("```")) return text
        val out = StringBuilder()
        var i = 0
        var noted = false
        while (i < text.length) {
            val open = text.indexOf("```", i)
            if (open < 0) { out.append(text, i, text.length); break }
            out.append(text, i, open)
            // A jarvis-ui envelope is data for the native renderer, not code to show or run: keep it verbatim.
            var langStart = open + 3
            while (langStart < text.length && (text[langStart] == ' ' || text[langStart] == '\t' || text[langStart] == '\r')) langStart++
            val isEnvelope = text.regionMatches(langStart, "jarvis-ui", 0, 9)
            val close = text.indexOf("```", open + 3)
            if (isEnvelope) {
                if (close < 0) { out.append(text, open, text.length); break }
                out.append(text, open, close + 3)
                i = close + 3
                continue
            }
            if (!noted) { out.append(NOTE); noted = true }
            if (close < 0) break            // still being written: hide it until it closes
            i = close + 3
        }
        return out.toString().replace(Regex("\n{3,}"), "\n\n")
    }
}
