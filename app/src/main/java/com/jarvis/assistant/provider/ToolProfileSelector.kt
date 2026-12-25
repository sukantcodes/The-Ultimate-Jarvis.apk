package com.jarvis.assistant.provider

import com.jarvis.assistant.tools.ToolSpec
import java.util.Locale

/**
 * Selects a focused, task-appropriate subset of tools for ChatWorkMode.DEVELOP instead of
 * overwhelming every model (especially local or smaller-context models) with ~70 unrelated tool schemas.
 *
 * ChatWorkMode.DEVELOP.allowedTools itself stays `null` so broad/multi-domain capabilities remain intact;
 * filtering narrows out noisy domain tools (maps, phone hardware settings, gmail, study board, self-improve)
 * unless the prompt actually involves them.
 */
object ToolProfileSelector {

    data class Selection(
        val profileName: String,
        val allowedToolNames: Set<String>?,
        val totalRegistered: Int,
        val selectedCount: Int
    )

    private val coreCreationCategories = setOf(
        "files",
        "documents",
        "server",
        "creation_skills",
        "lifetime_skills",
        "skill_library",
        "video",
        "web",
        "tasks",
        // helper agents (agent_explore / agent_review / agent_worker) must always be offered, or the model says it has none
        "agent"
    )

    /**
     * Words that mean the person wants the phone itself to do something (English and Hinglish). The tools stay out of the way
     * of coding tasks and come in only when one of these shows up.
     */
    private val PHONE_HINTS = listOf(
        "open ", "launch ", "call ", "dial ", "whatsapp", "volume", "brightness", "flashlight", "torch", "alarm", "timer",
        "wake me", "youtube", "pause", "resume", "next song", "previous song", "mute", "wifi", "wi-fi", "bluetooth", "battery",
        "settings", "lights", "light on", "light off", "fan on", "fan off", "plug", "scene", "amazon", "rapido", "cab", "ride",
        "blinkit", "grocer", "send a message", "send message", "text message", "screen", "phone",
        "kholo", "karo", "band kar", "chalu", "lagao", "badhao", "awaaz", "roshni", "gaana", "bhejo", "bajao"
    )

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
        // Memory is always on offer: "remember this" must work in any wording or language, not only when a keyword matches.
        val extraToolNames = mutableSetOf(
            "open_url", "find_images", "deliver_file", "edit_document", "review_document", "read_document",
            "memory_save", "memory_search", "memory_list", "make_video",
            "skill_library_list", "skill_library_load"
        )
        // A request written in another script (Hindi, Bengali, Tamil, Arabic...) can not be matched against the English
        // keywords below, so nothing is hidden: the model sees every tool and decides for itself.
        val broad = prompt.any { it.isLetter() && it.code > 0x24F }

        val isCodeOrBuildTask = listOf(
            "code", "build", "website", "3d", "three", "webgl", "react", "vite", "node", "npm",
            "python", "kotlin", "script", "test", "debug", "terminal", "run ", "pdf", "docx",
            "xlsx", "pptx", "odt", "ods", "odp", "odg", "shader", "glb", "gltf", "project", "presentation", "slides"
        ).any { lower.contains(it) }

        val mentionsTerminal = isCodeOrBuildTask || listOf("termux", "shell", "command", "bash", "pip", "cli").any { lower.contains(it) }
        val mentionsImage = listOf(
            "image", "photo", "picture", "visual", "hero", "banner", "thumbnail", "texture",
            "poster", "logo", "illustration", "wallpaper", "gallery", "3d", "website", "landing",
            "portfolio", "ecommerce", "product", "presentation", "deck", "pptx", "odp"
        ).any { lower.contains(it) }
        val mentionsGitHub = listOf("github", "git ", "repository", "repo ", "commit", "branch", "pull request", "clone", "release", "skill_").any { lower.contains(it) }
        val mentionsTunnel = listOf("tunnel", "public url", "public link", "share online", "cloudflare", "ngrok").any { lower.contains(it) }
        val hasLiveBrowser = com.jarvis.assistant.tools.browser.UniversalBrowserContextProvider.hasActivePage()
        val mentionsBrowser = hasLiveBrowser || ScopedDomain.BROWSER_AUTOMATION in domains || ScopedDomain.CODING_WEB in domains ||
            listOf(
                "browse", "inspect page", "screenshot", "dom", "playwright", "chromium", "website",
                "this page", "current page", "this site", "read page", "read this", "go back", "go forward",
                "reload", "youtube", "is page", "ye page", "kya likha", "page padho"
            ).any { lower.contains(it) }
        val mentionsUniversalFiles = ScopedDomain.FILES_ORGANIZER in domains || listOf("duplicate", "organize downloads", "usb", "sdcard", "whatsapp", "largest files", "apk files").any { lower.contains(it) }
        val mentionsPresentation = ScopedDomain.PRESENTATION in domains
        val mentionsGmail = ScopedDomain.GMAIL in domains
        val mentionsMaps = ScopedDomain.GOOGLE_MAPS in domains
        val mentionsAppControl = ScopedDomain.APP_SETTINGS in domains || (lower.length < 220 && listOf("open app", "launch app", "brightness", "volume", "bluetooth", "wifi", "alarm", "torch", "settings").any { lower.contains(it) })
        val mentionsHistory = listOf("chat history", "previous chat", "earlier conversation", "remember", "memory", "forgot").any { lower.contains(it) }
        val mentionsStudy = ScopedDomain.STUDY_BOARD in domains
        val mentionsSelfImprove = ScopedDomain.SELF_IMPROVE in domains
        val mentionsPhone = PHONE_HINTS.any { lower.contains(it) }

        if (mentionsTerminal) enabledCategories += "terminal"
        if (mentionsHistory) enabledCategories += "memory"
        if (mentionsImage) enabledCategories += "image"
        if (mentionsBrowser) enabledCategories += "browser"
        if (mentionsUniversalFiles) enabledCategories += "universal_files"
        if (mentionsPresentation) enabledCategories += "presentation"
        if (mentionsGitHub) enabledCategories += setOf("github", "github_skills")
        if (mentionsTunnel) enabledCategories += "tunnel"
        if (mentionsPhone || broad) enabledCategories += "phone"

        val selected = LinkedHashSet<String>()
        for (spec in specs) {
            val cat = spec.group.lowercase(Locale.ROOT)
            val name = spec.name.lowercase(Locale.ROOT)
            val include = when {
                broad -> true
                name in extraToolNames -> true
                cat in enabledCategories -> true
                mentionsGmail && ("gmail" in name || "gmail" in cat) -> true
                mentionsMaps && ("maps" in name || "maps" in cat) -> true
                mentionsAppControl && ("appcontrol" in cat || name.startsWith("app_") || name.startsWith("device_")) -> true
                mentionsHistory && ("chat" in cat || name.startsWith("chat_")) -> true
                mentionsStudy && ("study" in cat || name.startsWith("study_")) -> true
                mentionsSelfImprove && ("self" in cat || "improve" in name) -> true
                else -> false
            }
            if (include) selected += spec.name
        }

        // If nothing domain-specific matched (very open-ended prompt), keep memory & terminal available too
        if (selected.isEmpty()) {
            return Selection("develop-full", null, specs.size, specs.size)
        }

        // Respect models with tighter tool/context limits by prioritizing essential creation tools when > 26
        val compactBudget = model?.contextWindow?.let { it > 0L && it <= 16_384L } == true
        val finalSet = if (compactBudget && selected.size > 26) {
            val priority = setOf(
                "list_files", "read_file", "write_file", "edit_file", "delete_path", "search_files",
                "project_create", "project_check", "project_validate_browser", "preview_start",
                "create_document", "read_document", "inspect_3d_model", "asset_search", "asset_import",
                "creation_skill_select", "terminal_run", "web_search", "web_fetch", "open_url",
                "todo_write", "agent_explore", "agent_review", "agent_worker", "agent_plan"
            )
            selected.filter { it in priority }.toSet().ifEmpty { selected }
        } else {
            selected
        }

        val profileTag = when {
            lower.contains("3d") || lower.contains("three") || lower.contains("webgl") -> "creation-3d"
            lower.contains("pdf") || lower.contains("docx") || lower.contains("xlsx") || lower.contains("pptx") ||
                lower.contains("odt") || lower.contains("ods") || lower.contains("odp") -> "creation-documents"
            lower.contains("website") || lower.contains("landing") || lower.contains("html") -> "creation-web"
            else -> "creation-focused"
        }
        return Selection(profileTag, finalSet, specs.size, finalSet.size)
    }
}
