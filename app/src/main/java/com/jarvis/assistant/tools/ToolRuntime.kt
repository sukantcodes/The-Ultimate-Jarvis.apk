package com.jarvis.assistant.tools

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import com.jarvis.assistant.provider.AndroidKeyVault
import com.jarvis.assistant.provider.ProviderRuntime
import com.jarvis.assistant.tools.builtin.FileTools
import com.jarvis.assistant.tools.files.DocumentTools
import com.jarvis.assistant.tools.github.GitHubClient
import com.jarvis.assistant.tools.github.GitHubTokenSource
import com.jarvis.assistant.tools.github.GitHubTools
import com.jarvis.assistant.tools.github.InstalledSkillRegistry
import com.jarvis.assistant.tools.github.JavaNetDownloader
import com.jarvis.assistant.tools.server.ServerTools
import com.jarvis.assistant.tools.server.TunnelManager
import com.jarvis.assistant.tools.server.TunnelTools
import com.jarvis.assistant.tools.tasks.runTools
import com.jarvis.assistant.tools.terminal.ProcessBackend
import com.jarvis.assistant.tools.terminal.TerminalManager
import com.jarvis.assistant.tools.terminal.TerminalTools
import com.jarvis.assistant.tools.web.ConfigurableSearchProvider
import com.jarvis.assistant.tools.web.WebClient
import com.jarvis.assistant.tools.web.WebTools
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.lang.ref.WeakReference

/**
 * The one tool layer for the whole app. ChatBox with the Custom API and ChatBox with Gemini (and later voice) get the
 * same [ToolBackend], so permissions, the workspace sandbox, redaction and the audit log are identical whichever
 * provider is answering.
 */
object ToolRuntime {
    private const val GITHUB_TOKEN_ID = "github_access_token"
    @Volatile private var built: Built? = null

    class Built(
        val workspace: Workspace, val registry: ToolRegistry, val executor: ToolExecutor, val backend: ToolBackend,
        val audit: AuditLog, val policy: PermissionPolicy, val redactor: SecretRedactor,
        val terminal: TerminalManager?, val servers: ServerTools, val web: WebTools, val githubToken: GitHubTokenStore,
        val memory: com.jarvis.assistant.tools.memory.MemoryStore, val tasks: com.jarvis.assistant.tools.tasks.TaskStore,
        val tunnels: TunnelManager? = null,
        val agents: com.jarvis.assistant.agent.AgentManager
    )

    /** Token storage in the same Keystore-backed encrypted vault as API keys. Never logged, never shown in full. */
    class GitHubTokenStore(private val vault: AndroidKeyVault, private val redactor: SecretRedactor) : GitHubTokenSource {
        override fun get(): String? = vault.load(GITHUB_TOKEN_ID)?.reveal()?.takeIf { it.isNotBlank() }
        val isSaved: Boolean get() = get() != null
        fun save(token: String): Boolean { val ok = vault.store(GITHUB_TOKEN_ID, token.trim()); if (ok) redactor.register(token); return ok }
        fun remove() { get()?.let { redactor.forget(it) }; vault.delete(GITHUB_TOKEN_ID) }
        fun masked(): String = get()?.let { if (it.length <= 8) "••••" else it.take(4) + "••••••••" + it.takeLast(4) } ?: "Not connected"
    }

    fun get(context: Context): Built = built ?: synchronized(this) { built ?: build(context.applicationContext).also { built = it } }

    /** What ChatBox gives to the provider engine. Null never happens on a normal device; kept nullable for safety. */
    fun backend(context: Context): ToolBackend? = try { get(context).backend } catch (e: Exception) { null }

    /** Returns the active [SecretRedactor] if [ToolRuntime] has already been built, without blocking UI startup. */
    fun redactorIfBuilt(): SecretRedactor? = built?.redactor

    /**
     * Lightweight access to encrypted GitHub PAT storage for Settings screens so opening Settings
     * does not synchronously boot Terminal, Tunnel, or SelfImprove subsystems on the UI thread.
     */
    fun githubTokenStore(context: Context): GitHubTokenStore {
        built?.let { return it.githubToken }
        return GitHubTokenStore(AndroidKeyVault(context.applicationContext), SecretRedactor())
    }

    private fun build(app: Context): Built {
        val workspace = Workspace(File(app.filesDir, "workspace"))
        val redactor = SecretRedactor()
        val audit = AuditLog(File(workspace.root, ".jarvis/audit.jsonl"), redactor)
        val prefs = app.getSharedPreferences("tool_permissions", Context.MODE_PRIVATE)
        val policy = PermissionPolicy(PrefsSettings(prefs))
        val transport = ProviderRuntime.transport()
        val registry = ToolRegistry()
        FileTools.all().forEach(registry::register)
        DocumentTools.all().forEach(registry::register)

        val web = WebTools(WebClient(transport), ConfigurableSearchProvider(app, transport))
        web.all().forEach(registry::register)
        com.jarvis.assistant.gmail.SkillHubStorage(app, redactor = redactor).apply {
            getGmailAccessToken()
            getCustomSearchConfig()
            getWebhookConfig()
            getGeminiApiKey()
        }
        com.jarvis.assistant.gmail.GmailBackgroundTool(app).all().forEach(registry::register)

        val servers = ServerTools(nodeAvailable = {
            onPath("node") || com.jarvis.assistant.tools.terminal.TermuxBackend.isInstalled(app)
        })
        servers.all().forEach(registry::register)
        com.jarvis.assistant.creation.web3d.CreationWeb3DTools.all(
            appContext = app,
            nodeAvailable = { servers.isNodeAvailable() }
        ).forEach(registry::register)
        com.jarvis.assistant.creation.assets.AssetDiscoveryTools.all().forEach(registry::register)
        com.jarvis.assistant.tools.browser.BrowserTools(app).all().forEach(registry::register)
        com.jarvis.assistant.filesys.UniversalFileTools(app).all().forEach(registry::register)
        com.jarvis.assistant.presentation.PresentationTools(app).all().forEach(registry::register)
        com.jarvis.assistant.pdfintel.StyledPdfTools(app).all().forEach(registry::register)
        registry.register(OpenUrlTool(app, servers.servers))
        registry.register(com.jarvis.assistant.tools.mcp.ConnectorsTool(app))
        registry.register(com.jarvis.assistant.tools.interaction.AskUserTool)
        AndroidConfirmer.init(app)
        // Connect any configured MCP servers in the background; their tools join this same registry once discovered.
        com.jarvis.assistant.tools.mcp.McpRuntime.start(app)

        val tokens = GitHubTokenStore(AndroidKeyVault(app), redactor)
        tokens.get()?.let { redactor.register(it) }
        val gh = GitHubClient(transport, tokens, redactor, JavaNetDownloader())
        GitHubTools.all(gh, InstalledSkillRegistry(File(workspace.root, ".jarvis/skills.json")), tokens).forEach(registry::register)
        com.jarvis.assistant.creation.skills.UniversalSkillTools.all(
            com.jarvis.assistant.creation.skills.UniversalSkillRuntime.get(app),
            app
        ).forEach(registry::register)
        com.jarvis.assistant.skills.lifetime.LifetimeSkillTools.all(app).forEach(registry::register)
        com.jarvis.assistant.skills.library.SkillLibraryTools.all(app).forEach(registry::register)
        // Installed skills become callable from typed chat (voice already does this): the model loads a playbook by name.
        registry.register(com.jarvis.assistant.skills.UseSkillTool(com.jarvis.assistant.skills.SkillStore.get(app)))

        com.jarvis.assistant.tools.image.ImageTools.all(com.jarvis.assistant.tools.image.ImageRuntime.service(app)) { workspace }.forEach(registry::register)
        registry.register(com.jarvis.assistant.video.MakeVideoTool(app))

        val imageSearch = com.jarvis.assistant.tools.image.ImageSearchRunner.search(app)
        registry.register(com.jarvis.assistant.tools.image.FindImagesTool(imageSearch))
        com.jarvis.assistant.tools.files.DocumentTools.imageSource = com.jarvis.assistant.tools.files.AppDocImageSource(
            imageSearch, com.jarvis.assistant.tools.image.ImageRuntime.service(app)
        )

        val terminal = try { TerminalManager(workspace, com.jarvis.assistant.tools.terminal.SwitchingBackend(app), redactor) } catch (e: Exception) { null }
        terminal?.let { TerminalTools.all(it).forEach(registry::register) }
        val tunnels = terminal?.let {
            TunnelManager(it.backend, workspace.root, servers.servers, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO))
        }
        tunnels?.let { TunnelTools(it, servers.servers, workspace).all().forEach(registry::register) }
        // Install cloudflared and socat in Termux once, in the background, so the first link is also created in seconds.
        if (terminal != null && tunnels != null && terminal.backend.isRemote && !prefs.getBoolean("tunnel_tools_prewarmed_v2", false)) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO).launch {
                try {
                    terminal.backend.launch(com.jarvis.assistant.tools.server.TunnelScript.prewarm(), workspace.root, terminal.backend.environment(workspace.root)) { }
                    prefs.edit().putBoolean("tunnel_tools_prewarmed_v2", true).apply()
                } catch (_: Exception) { }
            }
        }
        // Keep the app process (and the preview server inside it) alive while any public link is open, even if the app is closed.
        tunnels?.let { tm ->
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main).launch {
                var running = false
                tm.tunnels.collect { list ->
                    val any = list.any { it.isActive }
                    if (any && !running) { running = true; com.jarvis.assistant.tools.server.TunnelKeepAliveService.start(app) }
                    else if (!any && running) { running = false; com.jarvis.assistant.tools.server.TunnelKeepAliveService.stop(app) }
                }
            }
        }
        com.jarvis.assistant.tools.chat.ChatAccessTools.all { com.jarvis.assistant.JarvisApp.instance.chatRepository }.forEach(registry::register)
        com.jarvis.assistant.automation.maps.MapsTools.all(
            com.jarvis.assistant.automation.maps.MapsTools.deps(app, ProviderRuntime.transport())
        ).forEach(registry::register)
        com.jarvis.assistant.tools.appcontrol.AppControlTools.all(
            com.jarvis.assistant.tools.appcontrol.AppControlTools.Deps(
                app = app,
                journal = com.jarvis.assistant.tools.appcontrol.AppChangeWatcher.start(app),
                audit = audit,
                redactor = redactor,
                prefs = { com.jarvis.assistant.JarvisApp.instance.preferences },
                chat = { com.jarvis.assistant.JarvisApp.instance.chatRepository },
                providers = { ProviderRuntime.manager(app) }
            )
        ).forEach(registry::register)
        com.jarvis.assistant.study.StudyToolBridge.all(app).forEach(registry::register)
        // Phone actions that voice already had (calls, WhatsApp, volume, alarms, smart home, shopping): now also for typed chat.
        try { com.jarvis.assistant.tools.phone.PhoneActionTools.all(app).forEach(registry::register) } catch (_: Throwable) { }

        val memory = com.jarvis.assistant.tools.memory.MemoryStore(File(app.filesDir, "memory/memories.json"))
        memory.enabled = app.getSharedPreferences("tool_permissions", Context.MODE_PRIVATE).getBoolean("memory_enabled", true)
        com.jarvis.assistant.tools.memory.MemoryTools.all(memory).forEach(registry::register)
        val tasks = com.jarvis.assistant.tools.tasks.TaskStore(File(workspace.root, ".jarvis/tasks"))
        com.jarvis.assistant.tools.tasks.TaskTools(tasks).all().forEach(registry::register)
        com.jarvis.assistant.agent.TodoTools().all().forEach(registry::register)
        registry.register(com.jarvis.assistant.tools.call.LiveCallControlTool(app))
        com.jarvis.assistant.scheduled.ScheduledTaskTools.all(app).forEach(registry::register)

        // Self-improvement exists for the owner account only: the filter hides these tools from everyone else.
        com.jarvis.assistant.selfimprove.SelfImproveTools(
            com.jarvis.assistant.selfimprove.SelfImproveObserver.install(app),
            com.jarvis.assistant.selfimprove.SelfImproveClient
        ).all().forEach(registry::register)
        registry.visibility = { spec ->
            // A custom agent tool with no agent files behind it is not offered.
            com.jarvis.assistant.selfimprove.SelfImproveAccess.canSee(spec) &&
                !(spec.name.startsWith("agent_custom") && spec.params.first().enumValues.isEmpty())
        }

        val executor = ToolExecutor(registry, policy, audit, { AndroidConfirmer }, redactor, workspace)
        val backend = ExecutorBackend(registry, executor)
        val taskRunner = com.jarvis.assistant.tools.tasks.TaskRunner(tasks, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default), {
            com.jarvis.assistant.provider.TaskSegmentRunner(ProviderRuntime.manager(app), transport, backend, ProviderRuntime.keyRotation(app),
                { com.jarvis.assistant.provider.ChatContext.systemPrompt((app as? android.app.Application)?.let { com.jarvis.assistant.JarvisApp.instance.preferences.userName } ?: "") })
        })
        com.jarvis.assistant.tools.tasks.TaskTools(tasks).runTools(taskRunner, tasks).forEach(registry::register)
        // Helper agents (Claude Code's Task agents): explorer and reviewer are read-only, the worker may write files. None can start another agent.
        val runAgent: suspend (com.jarvis.assistant.agent.AgentRole, String?, String, List<String>, (String) -> Unit) -> String =
            { role, model, prompt, claims, onActivity ->
                val roleBackend = if (role.scoped) {
                    com.jarvis.assistant.agent.RestrictedBackend(
                        backend, role.allowed,
                        writeScope = claims.mapNotNull { runCatching { workspace.resolve(it) }.getOrNull() },
                        resolve = { p -> runCatching { workspace.resolve(p) }.getOrNull() }
                    )
                } else {
                    // A first-level agent may ask read-only helpers of its own; they can go no deeper.
                    val depth = kotlinx.coroutines.currentCoroutineContext()[com.jarvis.assistant.agent.AgentDepth]?.depth ?: 1
                    val nested = if (depth < com.jarvis.assistant.agent.AgentDepth.MAX) com.jarvis.assistant.agent.AgentRoles.NESTABLE else emptySet()
                    com.jarvis.assistant.agent.RestrictedBackend(backend, role.allowed + nested)
                }
                com.jarvis.assistant.provider.TaskSegmentRunner(
                    ProviderRuntime.manager(app), transport, roleBackend, ProviderRuntime.keyRotation(app),
                    { role.system },
                    maxRounds = role.maxRounds, budgetMs = role.budgetMs, helper = true, modelOverride = model
                ).run(prompt, onActivity)
            }
        val agents = com.jarvis.assistant.agent.AgentManager(File(app.filesDir, "agent-runs"))
        val builtIn = com.jarvis.assistant.agent.AgentRoles.ALL.associate { role ->
            role.toolName to com.jarvis.assistant.agent.SubAgentTool(role, agents) { prompt, claims, onActivity ->
                runAgent(role, null, prompt, claims, onActivity)
            }
        }
        builtIn.values.forEach(registry::register)
        // The user's own agents: Markdown files in .jarvis/agents inside the workspace.
        val agentDir = File(workspace.root, ".jarvis/agents")
        val custom = listOf(false, true).map { writer ->
            com.jarvis.assistant.agent.CustomAgentTool(writer, { com.jarvis.assistant.agent.AgentFiles.load(agentDir) }, agents) { def, prompt, claims, onActivity ->
                var role = def.role(if (writer) "agent_custom_writer" else "agent_custom")
                val notes = File(workspace.root, ".jarvis/agent-memory/${def.name}.md")
                if (def.memory) role = role.copy(system = com.jarvis.assistant.agent.AgentMemory.prompt(role.system, notes))
                runAgent(role, def.model, prompt, claims, onActivity)
                    .also { if (def.memory) com.jarvis.assistant.agent.AgentMemory.absorb(it, notes) }
            }
        }
        custom.forEach(registry::register)
        registry.register(com.jarvis.assistant.agent.AgentTeamTool(com.jarvis.assistant.agent.AgentTeam(agents, check = { claims ->
            val files = claims.mapNotNull { runCatching { workspace.resolve(it) }.getOrNull() }
            com.jarvis.assistant.agent.WorkChecks.verify(files) { runCatching { workspace.relative(it) }.getOrDefault(it.path) }
        }) { role, prompt, claims, onActivity ->
            runAgent(role, null, prompt, claims, onActivity)
        }))
        registry.register(com.jarvis.assistant.agent.AgentStatusTool(agents))
        registry.register(com.jarvis.assistant.agent.AgentStopTool(agents))
        registry.register(com.jarvis.assistant.agent.AgentSendTool(agents) { key ->
            if (key.startsWith("custom:")) custom.firstNotNullOfOrNull { it.find(key.removePrefix("custom:")) } else builtIn[key]
        })
        com.jarvis.assistant.agent.ToolHooks.addPre { call ->
            com.jarvis.assistant.agent.AgentHooks.blocked(File(workspace.root, ".jarvis/hooks.json"), call)
        }
        return Built(workspace, registry, executor, backend, audit, policy, redactor, terminal, servers, web, tokens, memory, tasks, tunnels, agents)
    }

    private fun onPath(program: String): Boolean {
        val dirs = (System.getenv("PATH") ?: "").split(':') + listOf("/data/data/com.termux/files/usr/bin", "/usr/bin", "/bin")
        return dirs.any { it.isNotEmpty() && File(it, program).canExecute() }
    }

    private class PrefsSettings(private val p: SharedPreferences) : PermissionPolicy.SettingsStore {
        override fun get(key: String): String? = p.getString(key, null)
        override fun put(key: String, value: String) { p.edit().putString(key, value).apply() }
    }
}

/**
 * Shows the permission prompt on the screen the user is looking at. If no screen is in front (the app is in the
 * background) or the user does not answer, the answer is DENY: nothing risky ever runs unattended.
 */
object AndroidConfirmer : Confirmer {
    @Volatile private var host: WeakReference<Activity>? = null
    @Volatile private var appContext: Context? = null
    fun init(context: Context) { appContext = context.applicationContext }
    fun attach(activity: Activity) { host = WeakReference(activity); appContext = activity.applicationContext }
    fun detach(activity: Activity) { if (host?.get() === activity) host = null }

    override suspend fun confirm(request: ConfirmRequest): Decision {
        val app = appContext
        if (app != null && PermissionPreferences.isAutoApproveAll(app)) {
            return Decision.ALLOW_TASK
        }
        val activity = host?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
            ?: return appContext?.let { ApprovalNotifier.ask(it, request, 120_000L) } ?: Decision.DENY   // not on screen: ask through a notification
        val answer = CompletableDeferred<Decision>()
        withContext(Dispatchers.Main) {
            val title = if (request.destructive) "Confirm: ${request.risk.label}" else "Permission: ${request.tool}"
            val message = buildString {
                append(request.summary).append("\n\n").append(request.risk.label).append(" · ").append(request.group)
                append("\nRequested by: ").append(request.source)
                if (request.destructive) append("\n\nThis is destructive and can not be undone.")
                else append("\n\nApprove to finish this task without prompting again.")
            }
            val b = AlertDialog.Builder(activity).setTitle(title).setMessage(message).setCancelable(false)
                .setNegativeButton("Deny") { _, _ -> answer.complete(Decision.DENY) }
                .setPositiveButton("Allow (finish task)") { _, _ -> answer.complete(Decision.ALLOW_TASK) }
            if (!request.destructive) b.setNeutralButton("Always allow (session)") { _, _ -> answer.complete(Decision.ALLOW_SESSION) }
            try { b.show() } catch (e: Exception) { answer.complete(Decision.DENY) }
        }
        return withTimeoutOrNull(120_000L) { answer.await() } ?: Decision.DENY
    }
}
