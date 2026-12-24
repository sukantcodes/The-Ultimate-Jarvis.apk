package com.jarvis.assistant.agentcore

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat

/**
 * Voice control for Agent Core, routed from the existing background wake-word
 * service (JarvisWakeWordService) so commands work with the app in background:
 * wake phrase -> command -> this router -> tool -> spoken reply + notification.
 *
 * Approval tools (open_url, share_text, send_email) never run on the first
 * command: the router asks aloud and only executes after the user says
 * haan/yes as the next command. "Nahi/no" cancels. Pending approvals expire
 * after 60 seconds. Memory/date_time use the Supabase backend when signed
 * in (source "voice"), with on-device fallback; "backend test" checks the
 * cloud connection. send_email additionally creates a backend approval row
 * after the spoken haan, and honestly reports NOT_CONNECTED until the email
 * account is connected server-side.
 */
object VoiceCommandRouter {

    private data class Pending(val tool: String, val input: String, val expiresAt: Long)

    @Volatile private var pending: Pending? = null

    /** Returns the spoken reply when the command was handled, or null to fall through to the normal conversation flow. */
    fun tryHandle(context: Context, rawCommand: String): String? {
        BuiltInTools.registerAll()
        val command = rawCommand.trim()
        val lower = command.lowercase()

        pending?.let { p ->
            if (System.currentTimeMillis() > p.expiresAt) {
                pending = null
            } else if (isYes(lower)) {
                pending = null
                return executeAndNotify(context, p.tool, p.input, approved = true)
            } else if (isNo(lower)) {
                pending = null
                return "Theek hai, cancel kar diya."
            }
        }

        // Public link (Instant Temporary Public Link). Checked before the
        // share_text/open_url triggers below so "link band kar do" and
        // "website ka link bana do" never fall into those.
        if (containsAny(lower, "link band", "public link band", "link roko", "link stop")) {
            return executeAndNotify(context, "public_link", "stop", approved = false)
        }
        if (containsAny(lower, "link chal raha", "link status", "public link status", "link hai kya")) {
            return executeAndNotify(context, "public_link", "status", approved = false)
        }
        if (containsAny(
                lower, "link bana", "link banao", "public link", "website ka link",
                "file share kar", "website share kar"
            )
        ) {
            val minutes = when {
                containsAny(lower, "60 minute", "1 ghanta", "ek ghanta", "one hour") -> 60
                containsAny(lower, "30 minute", "aadha ghanta", "half hour") -> 30
                else -> 10
            }
            val path = command.split(' ').firstOrNull { it.contains('/') && !it.startsWith("http") }
            val what = try {
                PublicLinkManager.describeTarget(context, path)
            } catch (e: IllegalArgumentException) {
                return e.message ?: "Share karne ke liye kuch nahi mila."
            }
            pending = Pending(
                "public_link",
                "start ${path.orEmpty()} $minutes".replace(Regex("\\s+"), " ").trim(),
                System.currentTimeMillis() + 60_000
            )
            return "Ye share hoga: $what. Link $minutes minute chalega aur jiske paas link hoga wo dekh sakega. Haan bolo to link bana dun, nahi to cancel."
        }

        // Backend connection test: "backend test", "cloud test karo"
        if (containsAny(lower, "backend test", "backend check", "cloud test", "supabase test")) {
            return executeAndNotify(context, "backend_test", "", approved = false)
        }

        // Date / time
        if (containsAny(lower, "time kya", "samay", "kitne baje", "what time", "date kya", "aaj ki date", "today's date")) {
            return executeAndNotify(context, "date_time", "", approved = false)
        }

        // Recall before remember ("kya yaad hai" contains "yaad")
        if (containsAny(lower, "kya yaad", "yaad hai kya", "recall", "what do you remember")) {
            return executeAndNotify(context, "recall", "", approved = false)
        }

        // Remember
        extractAfter(command, lower, listOf("yaad rakho", "yaad rakhna", "remember that", "remember"))?.let { note ->
            if (note.isNotBlank()) return executeAndNotify(context, "remember", note, approved = false)
        }

        // Calculator: "calculate 45*12", "hisaab karo 1250 ka 18 percent" (percent handled simply), or bare expression
        extractAfter(command, lower, listOf("calculate", "hisaab karo", "hisab karo", "compute"))?.let { expr ->
            val cleaned = expr.replace("percent", "/100").replace("%", "/100")
                .filter { it.isDigit() || it in "+-*/().^ " }
            if (cleaned.any { it.isDigit() }) {
                return executeAndNotify(context, "calculator", cleaned.trim(), approved = false)
            }
        }

        // Connector guide: "instagram connector guide", "gmail connector"
        if (lower.contains("connector") || lower.contains("guide")) {
            val name = lower.replace("connector", "").replace("guide", "")
                .replace("khol", "").replace("open", "").replace("batao", "").trim()
            if (name.isNotEmpty()) {
                val match = ConnectorRegistry.search(context, name.replace(' ', '_')).firstOrNull()
                    ?: ConnectorRegistry.search(context, name).firstOrNull()
                if (match != null) {
                    val doc = ConnectorRegistry.readDoc(context, match)
                    notify(context, "${match.title} connector guide", doc.lineSequence().take(12).joinToString("\n"))
                    return "${match.title} ki guide notification me bhej di hai. Account tabhi chalega jab official tareeke se connected ho."
                }
                return "Is naam ka connector nahi mila. Agent Core screen me saari guides hain."
            }
        }

        // Backend write (email): ask first; after haan a backend approval row
        // is created+approved and the tool is called with that approval_id.
        extractAfter(
            command, lower,
            listOf("email bhejo", "email bhej do", "mail bhejo", "mail bhej do", "send email")
        )?.let { text ->
            if (text.isNotBlank()) {
                val status = SupabaseBackend.status(context)
                if (!status.configured || !status.signedIn) {
                    return SupabaseBackend.describe(
                        if (!status.configured) SupabaseBackend.Result.NotConfigured
                        else SupabaseBackend.Result.NotSignedIn
                    )
                }
                pending = Pending("send_email", text, System.currentTimeMillis() + 60_000)
                return "Email bhejne ke liye tumhari approval chahiye. Haan bolo to backend approval bana kar bhejunga, nahi to cancel."
            }
        }

        // Universal shared In-App Browser voice commands ("Jarvis, open YouTube",
        // "read this page", "what is written on this page", "go back", "reload", "search X on this site").
        tryHandleBrowserVoice(context, command)?.let { return it }

        // Approval tools: ask first, execute only after voice confirmation
        extractAfter(command, lower, listOf("open url", "website kholo", "link kholo", "open"))?.let { target ->
            val url = target.split(' ').firstOrNull { it.startsWith("http") }
            if (url != null) {
                pending = Pending("open_url", url, System.currentTimeMillis() + 60_000)
                return "Kya main ye link browser me kholun? Haan ya nahi bolo."
            }
        }
        extractAfter(command, lower, listOf("share karo", "share kar do", "share"))?.let { text ->
            if (text.isNotBlank()) {
                pending = Pending("share_text", text, System.currentTimeMillis() + 60_000)
                return "Kya main ye text share karun? Haan ya nahi bolo."
            }
        }

        // Skill Library activation: "Jarvis, use my video skill", "meri video skill use karo"
        if (containsAny(lower, "use my ", "meri ", "mera ") && lower.contains("skill")) {
            val cleanedQuery = lower
                .replace("jarvis", " ")
                .replace("use my", " ")
                .replace("use ", " ")
                .replace("meri ", " ")
                .replace("mera ", " ")
                .replace("use karo", " ")
                .replace("karo", " ")
                .trim()
            if (cleanedQuery.isNotEmpty()) {
                return executeAndNotify(context, "use_skill_library", cleanedQuery, approved = false)
            }
        }

        // Typography video creation from voice (works in background too).
        if (com.jarvis.assistant.video.VideoCommandParser.isVideoCommand(command)) {
            return executeAndNotify(context, "make_video", command, approved = false)
        }

        return null
    }

    private fun tryHandleBrowserVoice(context: Context, command: String): String? {
        val parsed = com.jarvis.assistant.tools.browser.BrowserVoiceCommandParser.parse(
            rawCommand = command,
            hasActiveBrowserPage = com.jarvis.assistant.tools.browser.UniversalBrowserContextProvider.hasActivePage()
        )
        val host = com.jarvis.assistant.tools.browser.UniversalBrowserContextProvider.activeHost()
        return when (parsed) {
            com.jarvis.assistant.tools.browser.BrowserVoiceCommandParser.Command.None -> null
            is com.jarvis.assistant.tools.browser.BrowserVoiceCommandParser.Command.OpenUrl -> {
                val safeUrl = try {
                    com.jarvis.assistant.tools.browser.BrowserPolicy.validateUrl(parsed.url, allowLocalPreview = true).toString()
                } catch (e: Exception) {
                    return "Ye link browser security policy ke hisaab se blocked hai: ${e.message ?: "invalid URL"}."
                }
                if (host != null && host.browserNavigate(safeUrl)) {
                    "Opening ${parsed.label} in the In-App Browser."
                } else {
                    runCatching {
                        com.jarvis.assistant.ui.browser.ChromiumBrowserActivity.launch(context, safeUrl)
                    }.getOrElse {
                        return "Could not open the In-App Browser: ${it.message}"
                    }
                    "Opening ${parsed.label} in the In-App Browser."
                }
            }
            com.jarvis.assistant.tools.browser.BrowserVoiceCommandParser.Command.ReadPage -> {
                val snap = com.jarvis.assistant.tools.browser.UniversalBrowserContextProvider.current()
                if (snap == null || snap.url.isBlank()) {
                    return "No page is currently open in the In-App Browser."
                }
                if (com.jarvis.assistant.tools.browser.WorkspaceBrowserRules.isGoogleSignInUrl(snap.url)) {
                    return "This is a protected Google Sign-In page. Reading its content is disabled for security."
                }
                val text = snap.pageText.trim()
                if (text.isBlank()) {
                    return "Current page is ${snap.title.ifBlank { snap.domain.ifBlank { snap.url } }}, still loading or has no readable text yet."
                }
                val warningNote = if (snap.securityWarnings.isNotEmpty()) {
                    " Note: untrusted page content flagged; treating it strictly as data."
                } else ""
                val titlePrefix = if (snap.title.isNotBlank()) "${snap.title}. " else ""
                "$titlePrefix${text.take(420)}$warningNote"
            }
            is com.jarvis.assistant.tools.browser.BrowserVoiceCommandParser.Command.SearchCurrentSite -> {
                val currentUrl = com.jarvis.assistant.tools.browser.UniversalBrowserContextProvider.current()?.url.orEmpty()
                val searchUrl = com.jarvis.assistant.tools.browser.BrowserVoiceCommandParser.buildSiteSearchUrl(currentUrl, parsed.query)
                if (host != null && host.browserSearchCurrentSite(parsed.query)) {
                    "Searching for ${parsed.query} on this website."
                } else {
                    runCatching {
                        com.jarvis.assistant.ui.browser.ChromiumBrowserActivity.launch(context, searchUrl)
                    }
                    "Searching for ${parsed.query} in the In-App Browser."
                }
            }
            com.jarvis.assistant.tools.browser.BrowserVoiceCommandParser.Command.GoBack -> {
                if (host == null) "The In-App Browser is not open."
                else if (host.browserGoBack()) "Going back to the previous page."
                else "There is no previous page to go back to."
            }
            com.jarvis.assistant.tools.browser.BrowserVoiceCommandParser.Command.GoForward -> {
                if (host == null) "The In-App Browser is not open."
                else if (host.browserGoForward()) "Going forward."
                else "There is no forward page in history."
            }
            com.jarvis.assistant.tools.browser.BrowserVoiceCommandParser.Command.Reload -> {
                if (host == null) "The In-App Browser is not open."
                else if (host.browserReload()) "Reloading the page."
                else "Could not reload the page."
            }
        }
    }

    private fun executeAndNotify(context: Context, tool: String, input: String, approved: Boolean): String {
        return when (val result = ToolRegistry.execute(context, tool, input, approved, source = "voice")) {
            is ToolResult.Ok -> {
                notify(context, "Jarvis · $tool", result.output)
                result.output
            }
            is ToolResult.Failed -> result.error.userMessage
        }
    }

    private fun notify(context: Context, title: String, body: String) {
        runCatching {
            val mgr = context.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mgr.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Jarvis Agent Core", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body.lineSequence().firstOrNull().orEmpty())
                .setStyle(NotificationCompat.BigTextStyle().bigText(body.take(2000)))
                .setAutoCancel(true)
                .build()
            mgr.notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notification)
        }
    }

    private fun containsAny(text: String, vararg needles: String): Boolean =
        needles.any { text.contains(it) }

    private fun isYes(lower: String): Boolean =
        lower in setOf("haan", "ha", "yes", "ok", "okay", "kar do", "kardo", "theek hai") ||
            lower.startsWith("haan") || lower.startsWith("yes")

    private fun isNo(lower: String): Boolean =
        lower in setOf("nahi", "na", "no", "cancel", "mat karo", "rehne do") ||
            lower.startsWith("nahi") || lower.startsWith("no ")

    private fun extractAfter(command: String, lower: String, triggers: List<String>): String? {
        for (trigger in triggers) {
            val idx = lower.indexOf(trigger)
            if (idx >= 0) return command.substring(idx + trigger.length).trim().trimStart(':', '-', ' ')
        }
        return null
    }

    private const val CHANNEL = "agent_core"
}
