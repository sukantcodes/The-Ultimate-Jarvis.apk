package com.jarvis.assistant.tools.browser

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.jarvis.assistant.tools.AndroidConfirmer
import com.jarvis.assistant.tools.ConfirmRequest
import com.jarvis.assistant.tools.Decision
import com.jarvis.assistant.tools.Risk
import com.jarvis.assistant.tools.Tool
import com.jarvis.assistant.tools.ToolArtifact
import com.jarvis.assistant.tools.ToolContext
import com.jarvis.assistant.tools.ToolParam
import com.jarvis.assistant.tools.ToolResult
import com.jarvis.assistant.tools.ToolSpec
import com.jarvis.assistant.tools.web.WebException
import com.jarvis.assistant.ui.browser.ChromiumBrowserActivity
import java.io.File
import kotlinx.coroutines.CancellationException

private fun JsonObject.str(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.takeIf { it.isNotEmpty() }

/**
 * Tool suite exposing JARVIS's shared [UniversalChromiumEngine] under tool group `"browser"`.
 * Integrates seamlessly with ChatBox, Website Creation/Validation, Research, and Skill Store.
 */
class BrowserTools(private val appContext: Context) {
    private val engine by lazy { UniversalChromiumEngine.get(appContext) }

    fun all(): List<Tool> = listOf(
        BrowserOpen(),
        BrowserInspect(),
        BrowserReadPage(),
        BrowserSearchSite(),
        BrowserBack(),
        BrowserForward(),
        BrowserReload(),
        BrowserEval(),
        BrowserAction(),
        BrowserScreenshot(),
        BrowserTabs(),
        BrowserCloseTab()
    )

    private suspend fun guardSensitive(toolName: String, url: String, actionOrSelector: String, payload: String): ToolResult? {
        val reason = BrowserPolicy.sensitiveActionReason(url, actionOrSelector, payload) ?: return null
        val decision = AndroidConfirmer.confirm(
            ConfirmRequest(
                tool = toolName,
                group = "browser",
                summary = "$reason\nURL: $url",
                risk = Risk.DESTRUCTIVE,
                destructive = true,
                source = "UniversalChromiumEngine"
            )
        )
        return if (decision == Decision.DENY) {
            ToolResult.Denied("User declined sensitive browser action ($reason).")
        } else null
    }

    inner class BrowserOpen : Tool {
        override val spec = ToolSpec(
            name = "browser_open",
            description = "Open a website or local dev preview inside JARVIS's internal Universal Chromium Engine tab/profile, capturing title, console errors, network status, interactive DOM elements, and an optional PNG screenshot.",
            params = listOf(
                ToolParam("url", required = true, description = "HTTP/HTTPS URL or http://127.0.0.1:<port> local preview URL."),
                ToolParam("profile", description = "Persistent browser profile name (e.g. 'default', 'research', 'dev_preview')."),
                ToolParam("tab_id", description = "Optional existing tab ID to reuse; omit to open a new tab."),
                ToolParam("viewport", description = "Viewport preset: mobile (default), tablet, or desktop."),
                ToolParam("screenshot", type = "boolean", description = "Capture PNG screenshot of rendered viewport (default true)."),
                ToolParam("show_ui", type = "boolean", description = "Bring up the interactive Chromium Browser Inspector screen too (default false).")
            ),
            risk = Risk.NETWORK,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Open ${args.str("url") ?: "page"} in Chromium Engine"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val url = args.str("url")?.trim().orEmpty()
            if (url.isBlank()) return ToolResult.Error("Missing required 'url'.")
            guardSensitive("browser_open", url, "navigate", "")?.let { return it }

            val profile = args.str("profile")?.takeIf { it.isNotBlank() } ?: "default"
            val tabId = args.str("tab_id")
            val viewport = BrowserViewport.parse(args.str("viewport"))
            val shot = args.get("screenshot")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: true
            val showUi = args.get("show_ui")?.takeIf { it.isJsonPrimitive }?.asBoolean ?: false

            ctx.progress("Loading page in Chromium Engine ($profile)…")
            return try {
                val outDir = File(ctx.workspace.root, ".jarvis_browser/screenshots")
                val report = engine.openAndInspect(
                    url = url,
                    tabId = tabId,
                    profileName = profile,
                    viewport = viewport,
                    captureScreenshot = shot,
                    screenshotOutDir = outDir
                )
                if (showUi) {
                    runCatching {
                        ChromiumBrowserActivity.launch(appContext, report.finalUrl, report.tabId, report.profile)
                    }
                }
                val artifacts = listOfNotNull(report.screenshotFile?.takeIf { it.isFile }?.let { f ->
                    ToolArtifact(ctx.workspace.relative(f), f.name, "image/png")
                })
                ToolResult.Ok(engine.formatInspectionSummary(report), artifacts)
            } catch (e: WebException) {
                ToolResult.Error(e.message ?: "Blocked/invalid URL")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult.Error("Chromium open failed: ${e.message}")
            }
        }
    }

    inner class BrowserInspect : Tool {
        override val spec = ToolSpec(
            name = "browser_inspect",
            description = "Inspect the active Chromium tab (or given URL) for DOM layout overflow, WebGL context health, console errors, failed network requests, and interactive CSS selectors.",
            params = listOf(
                ToolParam("tab_id", description = "Tab ID from browser_open/browser_tabs (defaults to active tab)."),
                ToolParam("url", description = "Optional URL if not already loaded in a tab."),
                ToolParam("viewport", description = "Viewport preset: mobile, tablet, or desktop.")
            ),
            risk = Risk.NETWORK,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Inspect DOM & console in Chromium tab"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val tab = engine.sessionStore.getTab(args.str("tab_id"))
            val targetUrl = args.str("url")?.takeIf { it.isNotBlank() } ?: tab?.url
                ?: return ToolResult.Error("No active browser tab found. Provide 'url' or call browser_open first.")
            val viewport = BrowserViewport.parse(args.str("viewport") ?: tab?.viewport)
            ctx.progress("Inspecting DOM, console & network logs…")
            return try {
                val outDir = File(ctx.workspace.root, ".jarvis_browser/screenshots")
                val report = engine.openAndInspect(
                    url = targetUrl,
                    tabId = tab?.id,
                    profileName = tab?.profile ?: "default",
                    viewport = viewport,
                    captureScreenshot = false,
                    screenshotOutDir = outDir,
                    // Inspect the page as it stands; only an explicit different URL navigates.
                    navigate = tab == null || targetUrl != tab.url
                )
                ToolResult.Ok(engine.formatInspectionSummary(report, includeDomText = false))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult.Error("Browser inspection failed: ${e.message}")
            }
        }
    }

    inner class BrowserEval : Tool {
        override val spec = ToolSpec(
            name = "browser_eval",
            description = "Execute JavaScript inside an internal Chromium Engine tab for testing interactive controls, querying computed DOM styles, or checking application state.",
            params = listOf(
                ToolParam("script", required = true, description = "JavaScript expression or IIFE to evaluate."),
                ToolParam("tab_id", description = "Target tab ID (defaults to active tab)."),
                ToolParam("url", description = "Optional URL if opening/reloading target first.")
            ),
            risk = Risk.NETWORK,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Evaluate JS in Chromium tab"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val script = args.str("script")?.trim().orEmpty()
            if (script.isBlank()) return ToolResult.Error("Missing 'script' parameter.")
            val tab = engine.sessionStore.getTab(args.str("tab_id"))
            val url = args.str("url")?.takeIf { it.isNotBlank() } ?: tab?.url
                ?: return ToolResult.Error("No active tab. Call browser_open or pass 'url'.")
            guardSensitive("browser_eval", url, "js_eval", script)?.let { return it }

            ctx.progress("Evaluating JavaScript in Chromium…")
            return try {
                val report = engine.openAndInspect(
                    url = url,
                    tabId = tab?.id,
                    profileName = tab?.profile ?: "default",
                    viewport = BrowserViewport.parse(tab?.viewport),
                    captureScreenshot = false,
                    evalJs = script,
                    // Run in the live page (form/SPA state intact) unless a different URL was given.
                    navigate = tab == null || url != tab.url
                )
                ToolResult.Ok(engine.formatInspectionSummary(report, includeDomText = false))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult.Error("JS eval failed: ${e.message}")
            }
        }
    }

    inner class BrowserAction : Tool {
        override val spec = ToolSpec(
            name = "browser_action",
            description = "Interact with elements in the active Chromium tab (click, type, scroll, or submit) using a CSS selector. Sensitive submissions require explicit user confirmation.",
            params = listOf(
                ToolParam("action", required = true, description = "One of: click, type, scroll_down, scroll_up, submit"),
                ToolParam("selector", description = "CSS selector for click/type/submit."),
                ToolParam("value", description = "Text value when action is 'type'."),
                ToolParam("tab_id", description = "Target tab ID (defaults to active tab).")
            ),
            risk = Risk.NETWORK,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Browser ${args.str("action") ?: "action"} on ${args.str("selector") ?: "page"}"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val action = args.str("action")?.trim()?.lowercase().orEmpty()
            val selector = args.str("selector")?.trim().orEmpty()
            val value = args.str("value").orEmpty()
            val tab = engine.sessionStore.getTab(args.str("tab_id"))
                ?: return ToolResult.Error("No active browser tab. Call browser_open first.")

            if (action == "submit") {
                val d = AndroidConfirmer.confirm(
                    ConfirmRequest(
                        tool = "browser_action",
                        group = "browser",
                        summary = "Submit form '$selector' on ${tab.url}",
                        risk = Risk.DESTRUCTIVE,
                        destructive = true,
                        source = "UniversalChromiumEngine"
                    )
                )
                if (d == Decision.DENY) return ToolResult.Denied("Form submission cancelled by user.")
            } else {
                guardSensitive("browser_action", tab.url, "$action $selector", value)?.let { return it }
            }

            val selJson = Gson().toJson(selector)
            val valJson = Gson().toJson(value)
            val js = when (action) {
                "click" -> """
                    (function(){
                      const el = document.querySelector($selJson);
                      if (!el) return 'Selector not found: ' + $selJson;
                      el.click();
                      return 'Clicked: ' + ($selJson);
                    })();
                """.trimIndent()
                "type" -> """
                    (function(){
                      const el = document.querySelector($selJson);
                      if (!el) return 'Selector not found: ' + $selJson;
                      el.focus();
                      el.value = $valJson;
                      el.dispatchEvent(new Event('input', {bubbles:true}));
                      el.dispatchEvent(new Event('change', {bubbles:true}));
                      return 'Typed into ' + $selJson;
                    })();
                """.trimIndent()
                "submit" -> """
                    (function(){
                      const el = document.querySelector($selJson);
                      if (!el) return 'Form/element not found: ' + $selJson;
                      if (typeof el.submit === 'function') el.submit(); else el.click();
                      return 'Submitted ' + $selJson;
                    })();
                """.trimIndent()
                "scroll_down" -> "window.scrollBy(0, Math.round(window.innerHeight * 0.75)); 'scrolled_down';"
                "scroll_up" -> "window.scrollBy(0, -Math.round(window.innerHeight * 0.75)); 'scrolled_up';"
                else -> return ToolResult.Error("Unsupported browser action '$action'. Use click, type, submit, scroll_down, or scroll_up.")
            }

            ctx.progress("Executing browser action ($action)…")
            return try {
                val outDir = File(ctx.workspace.root, ".jarvis_browser/screenshots")
                val report = engine.openAndInspect(
                    url = tab.url,
                    tabId = tab.id,
                    profileName = tab.profile,
                    viewport = BrowserViewport.parse(tab.viewport),
                    captureScreenshot = true,
                    evalJs = js,
                    screenshotOutDir = outDir,
                    // Never reload before acting: that wiped typed form values and SPA state, so a
                    // later submit sent an empty form. Act on the live page as the last call left it.
                    navigate = false
                )
                val artifacts = listOfNotNull(report.screenshotFile?.takeIf { it.isFile }?.let { f ->
                    ToolArtifact(ctx.workspace.relative(f), f.name, "image/png")
                })
                ToolResult.Ok(engine.formatInspectionSummary(report, includeDomText = false), artifacts)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult.Error("Browser action failed: ${e.message}")
            }
        }
    }

    inner class BrowserScreenshot : Tool {
        override val spec = ToolSpec(
            name = "browser_screenshot",
            description = "Capture a visual PNG screenshot of the active Chromium tab or URL across mobile, tablet, or desktop viewports.",
            params = listOf(
                ToolParam("tab_id", description = "Target tab ID (defaults to active tab)."),
                ToolParam("url", description = "Optional URL if not currently open."),
                ToolParam("viewport", description = "mobile, tablet, or desktop.")
            ),
            risk = Risk.NETWORK,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Capture Chromium viewport screenshot"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val tab = engine.sessionStore.getTab(args.str("tab_id"))
            val url = args.str("url")?.takeIf { it.isNotBlank() } ?: tab?.url
                ?: return ToolResult.Error("No open tab found to screenshot. Pass 'url' or call browser_open first.")
            val viewport = BrowserViewport.parse(args.str("viewport") ?: tab?.viewport)
            ctx.progress("Capturing Chromium ${viewport.label} screenshot…")
            return try {
                val outDir = File(ctx.workspace.root, ".jarvis_browser/screenshots")
                val report = engine.openAndInspect(
                    url = url,
                    tabId = tab?.id,
                    profileName = tab?.profile ?: "default",
                    viewport = viewport,
                    captureScreenshot = true,
                    screenshotOutDir = outDir,
                    navigate = tab == null || url != tab.url
                )
                val file = report.screenshotFile
                if (file == null || !file.isFile) {
                    return ToolResult.Ok("Inspection completed (${report.finalUrl}), but screenshot rendering requires live Android WebView UI thread.")
                }
                ToolResult.Ok(
                    "Captured ${viewport.label} (${viewport.widthPx}x${viewport.heightPx}) screenshot of ${report.finalUrl} -> ${file.name}",
                    listOf(ToolArtifact(ctx.workspace.relative(file), file.name, "image/png"))
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult.Error("Screenshot capture failed: ${e.message}")
            }
        }
    }

    inner class BrowserTabs : Tool {
        override val spec = ToolSpec(
            name = "browser_tabs",
            description = "List open JARVIS Chromium tabs & persistent profiles, switch the active tab, or open the visual Chromium Inspector screen.",
            params = listOf(
                ToolParam("switch_to_tab_id", description = "Optional tab ID to make active."),
                ToolParam("open_ui", type = "boolean", description = "Open visual Chromium Browser Inspector activity.")
            ),
            risk = Risk.READ,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Inspect or switch Chromium Engine tabs"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            args.str("switch_to_tab_id")?.takeIf { it.isNotBlank() }?.let { id ->
                engine.sessionStore.switchTab(id) ?: return ToolResult.Error("Tab '$id' does not exist.")
            }
            if (args.get("open_ui")?.takeIf { it.isJsonPrimitive }?.asBoolean == true) {
                val active = engine.sessionStore.getTab(null)
                runCatching { ChromiumBrowserActivity.launch(appContext, active?.url, active?.id, active?.profile) }
            }
            val caps = engine.probeRuntimeCapabilities()
            val tabs = engine.sessionStore.listTabs()
            val profiles = engine.sessionStore.listProfiles()
            val summary = buildString {
                appendLine("Runtime: ${caps.engineSummary}")
                appendLine("Profiles (${profiles.size}): ${profiles.joinToString { "${it.name}(cookies=${it.persistCookies})" }}")
                appendLine("Active Tab: ${engine.sessionStore.activeTabId ?: "none"}")
                if (tabs.isEmpty()) {
                    append("No tabs open yet.")
                } else {
                    tabs.forEach { t ->
                        val activeMark = if (t.id == engine.sessionStore.activeTabId) "*" else " "
                        appendLine("[$activeMark] ${t.id} | ${t.profile} | ${t.title.take(40)} | ${t.url} | consoleErr=${t.consoleErrors.size} netErr=${t.networkErrors.size}")
                    }
                }
            }.trim()
            return ToolResult.Ok(summary)
        }
    }

    inner class BrowserCloseTab : Tool {
        override val spec = ToolSpec(
            name = "browser_close_tab",
            description = "Close a tab in JARVIS's Universal Chromium Engine.",
            params = listOf(ToolParam("tab_id", required = true, description = "Tab ID to close.")),
            risk = Risk.READ,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Close Chromium tab ${args.str("tab_id") ?: ""}"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val id = args.str("tab_id")?.trim().orEmpty()
            if (id.isBlank()) return ToolResult.Error("Missing 'tab_id'.")
            return if (engine.sessionStore.closeTab(id)) {
                engine.closeLiveTab(id)
                ToolResult.Ok("Closed Chromium tab $id.")
            } else {
                ToolResult.Error("Tab '$id' was not found.")
            }
        }
    }

    inner class BrowserReadPage : Tool {
        override val spec = ToolSpec(
            name = "browser_read_page",
            description = "Read the sanitized text content, title, URL, and interactive elements of the currently open JARVIS In-App Browser page (respecting Google Sign-In protections and UntrustedContent wrapping).",
            params = listOf(
                ToolParam("tab_id", description = "Optional tab ID (defaults to active live browser tab).")
            ),
            risk = Risk.READ,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Read active in-app browser page"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val liveSnap = UniversalBrowserContextProvider.current()
            if (liveSnap != null && liveSnap.url.isNotBlank() && args.str("tab_id") == null) {
                if (WorkspaceBrowserRules.isGoogleSignInUrl(liveSnap.url)) {
                    return ToolResult.Ok("Protected Google Sign-In page (${liveSnap.url}): content reading is disabled by WorkSpace browser security rules.")
                }
                if (liveSnap.pageText.isNotBlank()) {
                    return ToolResult.Ok(UniversalBrowserContextProvider.formatPromptBlock(liveSnap))
                }
            }
            val tab = engine.sessionStore.getTab(args.str("tab_id"))
            val url = tab?.url ?: liveSnap?.url
                ?: return ToolResult.Error("No active browser page is open yet. Call browser_open first.")
            if (WorkspaceBrowserRules.isGoogleSignInUrl(url)) {
                return ToolResult.Ok("Protected Google Sign-In page ($url): content reading is disabled by WorkSpace browser security rules.")
            }
            return try {
                val report = engine.openAndInspect(
                    url = url,
                    tabId = tab?.id,
                    profileName = tab?.profile ?: "default",
                    viewport = BrowserViewport.parse(tab?.viewport),
                    captureScreenshot = false,
                    navigate = tab == null
                )
                ToolResult.Ok(engine.formatInspectionSummary(report, includeDomText = true))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult.Error("Could not read page: ${e.message}")
            }
        }
    }

    inner class BrowserSearchSite : Tool {
        override val spec = ToolSpec(
            name = "browser_search_site",
            description = "Search for a query scoped to the currently open website in the shared JARVIS In-App Browser.",
            params = listOf(
                ToolParam("query", required = true, description = "Search query to look up on the current website.")
            ),
            risk = Risk.NETWORK,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Search '${args.str("query") ?: ""}' on current site"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val query = args.str("query")?.trim().orEmpty()
            if (query.isBlank()) return ToolResult.Error("Missing required 'query'.")
            val currentUrl = UniversalBrowserContextProvider.current()?.url
                ?: engine.sessionStore.getTab(null)?.url.orEmpty()
            val searchUrl = BrowserVoiceCommandParser.buildSiteSearchUrl(currentUrl, query)
            val host = UniversalBrowserContextProvider.activeHost()
            if (host != null && host.browserSearchCurrentSite(query)) {
                return ToolResult.Ok("Searching '$query' on ${WorkspaceBrowserRules.extractHost(currentUrl) ?: "the web"} in the In-App Browser.")
            }
            runCatching {
                ChromiumBrowserActivity.launch(appContext, searchUrl)
            }
            return try {
                val report = engine.openAndInspect(url = searchUrl, captureScreenshot = false)
                ToolResult.Ok(engine.formatInspectionSummary(report, includeDomText = true))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResult.Error("Site search failed: ${e.message}")
            }
        }
    }

    inner class BrowserBack : Tool {
        override val spec = ToolSpec(
            name = "browser_back",
            description = "Navigate backward in the active JARVIS In-App Browser.",
            params = emptyList(),
            risk = Risk.READ,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Go back in browser"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val host = UniversalBrowserContextProvider.activeHost()
                ?: return ToolResult.Ok("No live In-App Browser window is open right now.")
            return if (host.browserGoBack()) {
                ToolResult.Ok("Navigated back in the In-App Browser.")
            } else {
                ToolResult.Ok("Already at the first page — cannot go back further.")
            }
        }
    }

    inner class BrowserForward : Tool {
        override val spec = ToolSpec(
            name = "browser_forward",
            description = "Navigate forward in the active JARVIS In-App Browser.",
            params = emptyList(),
            risk = Risk.READ,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Go forward in browser"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val host = UniversalBrowserContextProvider.activeHost()
                ?: return ToolResult.Ok("No live In-App Browser window is open right now.")
            return if (host.browserGoForward()) {
                ToolResult.Ok("Navigated forward in the In-App Browser.")
            } else {
                ToolResult.Ok("No forward page in history.")
            }
        }
    }

    inner class BrowserReload : Tool {
        override val spec = ToolSpec(
            name = "browser_reload",
            description = "Reload the current page in the active JARVIS In-App Browser.",
            params = emptyList(),
            risk = Risk.NETWORK,
            group = "browser"
        )

        override fun describe(args: JsonObject) = "Reload current browser page"

        override suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult {
            val host = UniversalBrowserContextProvider.activeHost()
                ?: return ToolResult.Ok("No live In-App Browser window is open right now.")
            return if (host.browserReload()) {
                ToolResult.Ok("Reloaded the current page in the In-App Browser.")
            } else {
                ToolResult.Ok("Could not reload the current browser page.")
            }
        }
    }
}
