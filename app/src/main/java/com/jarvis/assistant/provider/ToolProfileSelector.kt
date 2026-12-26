package com.jarvis.assistant.provider

import com.jarvis.assistant.tools.ToolSpec
import java.util.Locale

/**
 * Selects a focused, task-appropriate core subset of tools for [ChatWorkMode.DEVELOP] instead of
 * overwhelming every model with ~185 unrelated tool schemas (~19k tokens).
 *
 * Non-Latin scripts (Hindi/Devanagari, etc.) use explicit multilingual keyword matching rather than
 * blindly dumping all tools, and any remaining tool is discoverable on demand via [LazyToolBackend]
 * (`tool_search` / `tool_load`).
 */
object ToolProfileSelector {

    data class Selection(
        val profileName: String,
        val allowedToolNames: Set<String>?,
        val totalRegistered: Int,
        val selectedCount: Int
    )

    /** Slim always-on categories so normal turns stay compact (target <= 4k schema tokens). */
    private val coreCreationCategories = setOf(
        "files",
        "web",
        "tasks",
        "agent"
    )

    private val ESSENTIAL_CORE_NAMES = setOf(
        "list_files", "read_file", "write_file", "edit_file", "append_file", "delete_path", "search_files",
        "make_directory", "move_path",
        "open_url", "web_search", "web_fetch", "deliver_file",
        "find_images", "edit_document", "review_document", "read_document", "create_document",
        "memory_save", "memory_search", "memory_list",
        "todo_write", "agent_explore", "agent_review", "agent_worker", "agent_plan",
        "skill_library_list", "skill_library_load"
    )

    /** English, Hinglish, and Devanagari hints that mean the person wants the phone itself to act. */
    private val PHONE_HINTS = listOf(
        "open ", "launch ", "call ", "dial ", "whatsapp", "volume", "brightness", "flashlight", "torch", "alarm", "timer",
        "wake me", "youtube", "pause", "resume", "next song", "previous song", "mute", "wifi", "wi-fi", "bluetooth", "battery",
        "settings", "lights", "light on", "light off", "fan on", "fan off", "plug", "scene", "amazon", "rapido", "cab", "ride",
        "blinkit", "grocer", "send a message", "send message", "text message", "screen", "phone",
        "kholo", "karo", "band kar", "chalu", "lagao", "badhao", "awaaz", "roshni", "gaana", "bhejo", "bajao",
        "कॉल", "फोन", "फ़ोन", "व्हाट्सएप", "वॉल्यूम", "आवाज़", "आवाज", "ब्राइटनेस", "टॉर्च", "फ्लैशलाइट",
        "अलार्म", "टाइमर", "बंद", "चालू", "खोलो", "खोल", "बजाओ", "गाना", "भेजो", "मैसेज", "बैटरी", "वाईफाई", "ब्लूटूथ"
    )

    private val FILE_DEVANAGARI_HINTS = listOf("फाइल", "फ़ाइल", "फोल्डर", "पीडीएफ", "डॉक्यूमेंट", "बनाओ", "लिखो", "पढ़ो")
    private val WEB_DEVANAGARI_HINTS = listOf("सर्च", "खोज", "वेबसाइट", "इंटरनेट", "ऑनलाइन", "खबर", "ताजा", "ताज़ा", "मौसम", "पेज")
    private val GMAIL_DEVANAGARI_HINTS = listOf("जीमेल", "ईमेल", "मेल", "इनबॉक्स")
    private val MAPS_DEVANAGARI_HINTS = listOf("मैप", "रास्ता", "दूरी", "नज़दीकी", "नजदीकी", "दिशा")
    private val IMAGE_DEVANAGARI_HINTS = listOf("इमेज", "फोटो", "फ़ोटो", "चित्र", "तस्वीर", "लोगो", "पोस्टर")
    private val SCHEDULE_HINTS = listOf("remind", "reminder", "schedule", "every day", "daily", "weekly", "recurring", "cron", "yaad dila", "रिमाइंडर", "याद दिला", "रोज़", "रोज")
    private val MCP_HINTS = listOf("mcp", "connector", "integration", "notion", "slack", "linear", "jira", "drive", "calendar")

    fun select(
        mode: ChatWorkMode,
        prompt: String,
        specs: List<ToolSpec>,
        model: ModelInfo? = null
    ): Selection {
        if (!mode.usesTools) {
            return Selection(mode.key, emptySet(), specs.size, 0)
        }
        mode.allowedTools?.let { fixed ->
            val count = specs.count { it.name in fixed }
            return Selection(mode.key, fixed, specs.size, count)
        }

        val lower = prompt.lowercase(Locale.ROOT)
        val domains = PromptContextManager.detectScopedDomains(prompt)
        val enabledCategories = coreCreationCategories.toMutableSet()
        val extraToolNames = ESSENTIAL_CORE_NAMES.toMutableSet()

        val isCodeOrBuildTask = listOf(
            "code", "build", "website", "3d", "three", "webgl", "react", "vite", "node", "npm",
            "python", "kotlin", "script", "test", "debug", "terminal", "run ", "pdf", "docx",
            "xlsx", "pptx", "odt", "ods", "odp", "odg", "shader", "glb", "gltf", "project", "presentation", "slides",
            "कोड", "वेबसाइट", "प्रोजेक्ट", "स्क्रिप्ट"
        ).any { lower.contains(it) }

        val mentionsDocs = listOf(
            "pdf", "docx", "xlsx", "pptx", "odt", "ods", "odp", "odg", "document", "report", "word", "excel", "spreadsheet", "पीडीएफ", "डॉक्यूमेंट"
        ).any { lower.contains(it) }
        val mentionsServer = listOf(
            "website", "web app", "landing", "html", "server", "preview", "localhost", "host ", "deploy", "react", "vite", "node", "वेबसाइट", "सर्वर"
        ).any { lower.contains(it) }
        val mentionsTerminal = isCodeOrBuildTask || listOf("termux", "shell", "command", "bash", "pip", "cli", "टर्मिनल").any { lower.contains(it) }
        val mentionsImage = listOf(
            "image", "photo", "picture", "visual", "hero", "banner", "thumbnail", "texture",
            "poster", "logo", "illustration", "wallpaper", "gallery", "3d", "website", "landing",
            "portfolio", "ecommerce", "product", "presentation", "deck", "pptx", "odp"
        ).any { lower.contains(it) } || IMAGE_DEVANAGARI_HINTS.any { prompt.contains(it) }
        val mentionsVideo = listOf("video", "reel", "clip", "mp4", "animate", "narration", "वीडियो").any { lower.contains(it) }
        val mentionsGitHub = listOf("github", "git ", "repository", "repo ", "commit", "branch", "pull request", "clone", "release", "skill_", "गिटहब").any { lower.contains(it) }
        val mentionsTunnel = listOf("tunnel", "public url", "public link", "share online", "cloudflare", "ngrok", "पब्लिक लिंक").any { lower.contains(it) }
        val hasLiveBrowser = runCatching { com.jarvis.assistant.tools.browser.UniversalBrowserContextProvider.hasActivePage() }.getOrDefault(false)
        val mentionsBrowser = hasLiveBrowser || ScopedDomain.BROWSER_AUTOMATION in domains ||
            listOf(
                "browse", "inspect page", "screenshot", "dom", "playwright", "chromium",
                "this page", "current page", "this site", "read page", "read this", "go back", "go forward",
                "reload", "youtube", "is page", "ye page", "kya likha", "page padho", "ब्राउज़र", "पेज"
            ).any { lower.contains(it) }
        val mentionsUniversalFiles = ScopedDomain.FILES_ORGANIZER in domains ||
            listOf("duplicate", "organize downloads", "usb", "sdcard", "whatsapp", "largest files", "apk files").any { lower.contains(it) } ||
            FILE_DEVANAGARI_HINTS.any { prompt.contains(it) }
        val mentionsPresentation = ScopedDomain.PRESENTATION in domains
        val mentionsGmail = ScopedDomain.GMAIL in domains || GMAIL_DEVANAGARI_HINTS.any { prompt.contains(it) }
        val mentionsMaps = ScopedDomain.GOOGLE_MAPS in domains || MAPS_DEVANAGARI_HINTS.any { prompt.contains(it) }
        val mentionsAppControl = ScopedDomain.APP_SETTINGS in domains ||
            (lower.length < 220 && listOf("open app", "launch app", "brightness", "volume", "bluetooth", "wifi", "alarm", "torch", "settings").any { lower.contains(it) })
        val mentionsHistory = listOf("chat history", "previous chat", "earlier conversation", "remember", "memory", "forgot", "याद").any { lower.contains(it) }
        val mentionsStudy = ScopedDomain.STUDY_BOARD in domains
        val mentionsSelfImprove = ScopedDomain.SELF_IMPROVE in domains
        val mentionsPhone = PHONE_HINTS.any { lower.contains(it) }
        val mentionsSchedule = SCHEDULE_HINTS.any { lower.contains(it) }
        val mentionsMcp = MCP_HINTS.any { lower.contains(it) }
        val mentionsWeb = WEB_DEVANAGARI_HINTS.any { prompt.contains(it) } ||
            listOf("search", "web", "online", "news", "latest", "weather", "price", "url", "http").any { lower.contains(it) }

        if (mentionsDocs) enabledCategories += "documents"
        if (mentionsServer) enabledCategories += "server"
        if (mentionsTerminal) enabledCategories += "terminal"
        if (mentionsVideo) {
            enabledCategories += "video"
            extraToolNames += "make_video"
        }
        if (isCodeOrBuildTask) enabledCategories += setOf("creation_skills", "lifetime_skills", "skill_library")
        if (mentionsHistory) enabledCategories += "memory"
        if (mentionsImage) enabledCategories += "image"
        if (mentionsBrowser) enabledCategories += "browser"
        if (mentionsUniversalFiles) enabledCategories += "universal_files"
        if (mentionsPresentation) enabledCategories += "presentation"
        if (mentionsGitHub) enabledCategories += setOf("github", "github_skills")
        if (mentionsTunnel) enabledCategories += "tunnel"
        if (mentionsPhone) enabledCategories += "phone"
        if (mentionsSchedule) enabledCategories += "scheduled"
        if (mentionsMcp) enabledCategories += "mcp"
        if (mentionsWeb) enabledCategories += "web"

        val selected = LinkedHashSet<String>()
        for (spec in specs) {
            val cat = spec.group.lowercase(Locale.ROOT)
            val name = spec.name.lowercase(Locale.ROOT)
            val include = when {
                name in extraToolNames -> true
                cat in enabledCategories -> true
                mentionsGmail && ("gmail" in name || "gmail" in cat) -> true
                mentionsMaps && ("maps" in name || "maps" in cat) -> true
                mentionsAppControl && ("appcontrol" in cat || name.startsWith("app_") || name.startsWith("device_")) -> true
                mentionsHistory && ("chat" in cat || name.startsWith("chat_")) -> true
                mentionsStudy && ("study" in cat || name.startsWith("study_")) -> true
                mentionsSelfImprove && ("self" in cat || "improve" in name) -> true
                mentionsSchedule && ("sched" in cat || name.startsWith("schedule_")) -> true
                else -> false
            }
            if (include) selected += spec.name
        }

        // Never fall back to dumping all ~185 schemas; keep a lean core and let LazyToolBackend load extras on demand.
        if (selected.isEmpty()) {
            val fallbackCore = specs.filter { it.name in ESSENTIAL_CORE_NAMES || it.group.lowercase(Locale.ROOT) in setOf("files", "web", "memory") }
                .mapTo(LinkedHashSet()) { it.name }
            val chosen = fallbackCore.ifEmpty { specs.take(12).mapTo(LinkedHashSet()) { it.name } }
            return Selection("creation-core", chosen, specs.size, chosen.size)
        }

        // Enforce tight schema budget (<= ~4k tokens on normal models, <= 24 tools on small <=16k windows).
        val effectiveWindow = ModelContextWindows.resolve(model?.id.orEmpty(), model?.contextWindow ?: 0L)
        val compactBudget = effectiveWindow <= 16_384L
        val maxToolsCap = if (compactBudget) 22 else 36
        val finalSet = if (selected.size > maxToolsCap) {
            val priority = LinkedHashSet<String>().apply {
                addAll(ESSENTIAL_CORE_NAMES)
                if (mentionsPhone) addAll(specs.filter { it.group.equals("phone", true) }.map { it.name })
                if (mentionsGmail) addAll(specs.filter { it.name.contains("gmail", true) || it.group.contains("gmail", true) }.map { it.name })
                if (mentionsMaps) addAll(specs.filter { it.name.contains("maps", true) || it.group.contains("maps", true) }.map { it.name })
                if (mentionsSchedule) addAll(specs.filter { it.name.startsWith("schedule_", true) }.map { it.name })
                if (mentionsServer) addAll(listOf("project_create", "project_check", "project_validate_browser", "preview_start", "port_forward_start"))
                if (mentionsTerminal) add("terminal_run")
                if (mentionsVideo) add("make_video")
            }
            val prioritized = selected.filter { it in priority }.take(maxToolsCap).toSet()
            prioritized.ifEmpty { selected.take(maxToolsCap).toSet() }
        } else {
            selected
        }

        val profileTag = when {
            lower.contains("3d") || lower.contains("three") || lower.contains("webgl") -> "creation-3d"
            lower.contains("pdf") || lower.contains("docx") || lower.contains("xlsx") || lower.contains("pptx") ||
                lower.contains("odt") || lower.contains("ods") || lower.contains("odp") -> "creation-documents"
            lower.contains("website") || lower.contains("landing") || lower.contains("html") -> "creation-web"
            mentionsPhone -> "phone-action"
            else -> "creation-focused"
        }
        return Selection(profileTag, finalSet, specs.size, finalSet.size)
    }
}
