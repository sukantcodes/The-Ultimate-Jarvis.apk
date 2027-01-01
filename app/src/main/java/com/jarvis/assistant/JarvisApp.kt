package com.jarvis.assistant

import android.app.Application
import com.jarvis.assistant.security.SecurityManager
import com.jarvis.assistant.audio.VoskModelManager
import com.jarvis.assistant.automation.command.CommandExecutor
import com.jarvis.assistant.automation.action.ActionRouter
import com.jarvis.assistant.automation.contacts.ContactResolver
import com.jarvis.assistant.automation.phone.PhoneControlManager
import com.jarvis.assistant.automation.whatsapp.WhatsAppAssistant
import com.jarvis.assistant.automation.youtube.YouTubeAutomationManager
import com.jarvis.assistant.data.memory.MemoryDatabase
import com.jarvis.assistant.data.memory.MemoryManager
import com.jarvis.assistant.data.memory.MemoryRepository
import com.jarvis.assistant.data.preferences.AppPreferences
import com.jarvis.assistant.data.preferences.YouTubePreferences
import com.jarvis.assistant.data.repository.ChatRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class JarvisApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var preferences: AppPreferences
        private set

    lateinit var chatRepository: ChatRepository
        private set

    lateinit var memoryDatabase: MemoryDatabase
        private set

    lateinit var memoryRepository: MemoryRepository
        private set

    lateinit var memoryManager: MemoryManager
        private set

    lateinit var youTubePreferences: YouTubePreferences
        private set

    lateinit var youTubeAutomationManager: YouTubeAutomationManager
        private set

    lateinit var contactResolver: ContactResolver
        private set

    lateinit var phoneControlManager: PhoneControlManager
        private set

    lateinit var whatsAppAssistant: WhatsAppAssistant
        private set

    lateinit var commandExecutor: CommandExecutor
        private set

    lateinit var actionRouter: ActionRouter
        private set

    override fun onCreate() {
        super.onCreate()
        // First, before anything opens a database or settings file.
        com.jarvis.assistant.backup.JarvisBackup.applyPendingRestore(this)
        com.jarvis.assistant.util.PredictiveBack.install(this)
        com.jarvis.assistant.ui.glass.GlassScreens.install(this)
        com.jarvis.assistant.util.CrashReporter.install(this)
        SecurityManager.verify(this)
        instance = this
        com.jarvis.assistant.lifememory.LifeReminders.reschedule(this)
        preferences = AppPreferences(this)
        com.jarvis.assistant.backup.JarvisBackup.finishRestore(this)
        runCatching { com.jarvis.assistant.subscription.SubscriptionManager.init(this) }
        com.jarvis.assistant.ui.glass.LiquidTouch.install(this)
        com.jarvis.assistant.ui.glass.AppFonts.install(this)
        com.jarvis.assistant.util.ImmersiveStatusBar.install(this)
        com.jarvis.assistant.util.ThemeManager.installFollower(this)
        // From the first moment, remember every settings change (made on a screen, by the app, or by Jarvis).
        com.jarvis.assistant.tools.appcontrol.AppChangeWatcher.start(this)
        // The chat's token total is kept in preferences so it survives a restart and is cleared with the chat.
        com.jarvis.assistant.provider.ChatTokenLedger.attach(object : com.jarvis.assistant.provider.ChatTokenLedger.Store {
            override var total: Int
                get() = preferences.cumulativeChatTokens
                set(value) { preferences.cumulativeChatTokens = value }
            override var approximate: Boolean
                get() = preferences.chatTokensApproximate
                set(value) { preferences.chatTokensApproximate = value }
        })
        // Each genuinely new app process begins with the logo-only opening animation pending.
        preferences.openingAnimationPending = true
        com.jarvis.assistant.auth.AuthManager.init(this)
        com.jarvis.assistant.owner.DeviceTelemetry.init(this)
        // JARVIS Home: re-plan scheduled routines for this process (cheap; does nothing when there are none).
        runCatching { com.jarvis.assistant.home.automation.AutomationScheduler.rescheduleAll(this) }
        com.jarvis.assistant.owner.DeviceTelemetry.onAppOpen()
        // Phone home-screen icon: catch up on the daily change if the phone missed it, and keep the nightly job scheduled.
        runCatching { com.jarvis.assistant.util.LauncherIcons.rotateIfDue(this); com.jarvis.assistant.util.LauncherIcons.ensureScheduled(this) }
        chatRepository = ChatRepository(preferences, com.jarvis.assistant.data.repository.ChatDiskStore.forApp(this))

        // Memory System
        memoryDatabase = MemoryDatabase.getInstance(this)
        memoryRepository = MemoryRepository(memoryDatabase.memoryDao())
        memoryManager = MemoryManager(memoryRepository, preferences, chatRepository, appScope)

        // Automation Systems
        youTubePreferences = YouTubePreferences(this)
        youTubeAutomationManager = YouTubeAutomationManager(this, youTubePreferences)
        contactResolver = ContactResolver(this)
        phoneControlManager = PhoneControlManager(this, contactResolver)
        whatsAppAssistant = WhatsAppAssistant(this, contactResolver)

        // Native-first routing is opt-in; legacy execution remains the default.
        actionRouter = ActionRouter(this)
        com.jarvis.assistant.automation.command.CommandParser.prewarm()

        // Command Engine
        commandExecutor = CommandExecutor(
            phoneManager = phoneControlManager,
            youtubeManager = youTubeAutomationManager,
            whatsappAssistant = whatsAppAssistant,
            memoryManager = memoryManager,
            actionRouter = actionRouter
        )
        // Recover an interrupted typing/looping task (auto-resumes only if it was cut off moments ago).
        try { commandExecutor.unifiedTasks.resumeAfterRestart() } catch (_: Exception) { }
        appScope.launch(Dispatchers.IO) {
            runCatching { com.jarvis.assistant.video.VideoRenderCleanup.purgeOrphans(this@JarvisApp) }
        }

        VoskModelManager.init(this, CoroutineScope(Dispatchers.Default))
        // Pet clips and backgrounds that are not in the APK; waits a little so startup stays quick.
        com.jarvis.assistant.util.RemoteFiles.fetchMissing(this, delayMs = 4_000L)

        // Keep the "Hey Jarvis" check-in alarm armed whenever the person wants Jarvis listening.
        com.jarvis.assistant.background.WakeKeepAlive.scheduleWatchdog(this)

        // Open the Keystore-backed provider store, Universal Skills Engine, & Sunday Gmail report schedule off the main thread.
        Thread({
            try { com.jarvis.assistant.provider.ProviderRuntime.manager(this) } catch (_: Throwable) { }
            try { com.jarvis.assistant.gmail.GmailReportScheduler.syncSchedule(this) } catch (_: Throwable) { }
            appScope.launch(Dispatchers.IO) {
                runCatching { com.jarvis.assistant.scheduled.ScheduledTaskScheduler.rescheduleAll(this@JarvisApp) }
            }
            try {
                val universalEngine = com.jarvis.assistant.creation.skills.UniversalSkillRuntime.get(this)
                val isRobolectric = android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
                if (!isRobolectric) {
                    appScope.launch(Dispatchers.IO) {
                        runCatching { universalEngine.ensureCorePrivateSkillsInstalled(forceRefresh = false) }
                    }
                    runCatching { com.jarvis.assistant.comm.whatsapp.TermuxWhatsAppRuntimeManager.startupRestoreAsync(this) }
                }
            } catch (_: Throwable) { }
        }, "provider-prewarm").start()

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var startedActivities = 0
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {
                com.jarvis.assistant.util.ThemeManager.applyTheme(activity)
                com.jarvis.assistant.util.DisplayRefreshRateController.applyMaximumRefreshRate(activity)
            }
            override fun onActivityStarted(activity: android.app.Activity) {
                startedActivities++
                if (startedActivities == 1) {
                    _isAppForeground.value = true
                    com.jarvis.assistant.notifications.JarvisNotificationHub.onAppForegroundChanged(this@JarvisApp, true)
                }
            }
            override fun onActivityResumed(activity: android.app.Activity) {
                currentResumedActivity = activity
                com.jarvis.assistant.util.LandscapeSupport.install(activity)
                com.jarvis.assistant.util.ThemeManager.applyTheme(activity)
                com.jarvis.assistant.util.DisplayRefreshRateController.applyMaximumRefreshRate(activity)
                com.jarvis.assistant.perf.JarvisPerformanceGovernor.attachWindow(activity)
                com.jarvis.assistant.perf.TouchLatencyBoost.install(activity)
                if (activity !is com.jarvis.assistant.util.JarvisOwnsTheme) {
                    com.jarvis.assistant.util.TouchGlowController.install(activity, preferences.touchGlowEnabled && !com.jarvis.assistant.util.VenomMode.active())
                }
                if (com.jarvis.assistant.security.AppLockManager.get(this@JarvisApp)
                        .shouldRequireUnlock(activity::class.java.simpleName)
                ) {
                    com.jarvis.assistant.ui.security.AppLockActivity.launch(activity)
                }
            }
            override fun onActivityPaused(activity: android.app.Activity) {
                com.jarvis.assistant.perf.JarvisPerformanceGovernor.detachWindow(activity)
                if (currentResumedActivity === activity) {
                    currentResumedActivity = null
                }
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) {
                    _isAppForeground.value = false
                    com.jarvis.assistant.notifications.JarvisNotificationHub.onAppForegroundChanged(this@JarvisApp, false)
                    com.jarvis.assistant.security.AppLockManager.get(this@JarvisApp).onAppBackgrounded()
                }
            }
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {
                com.jarvis.assistant.util.TouchGlowController.uninstall(activity)
                if (currentResumedActivity === activity) {
                    currentResumedActivity = null
                }
            }
        })
    }

    var currentResumedActivity: android.app.Activity? = null
        private set

    fun moveAppToBack(): Boolean {
        val act = currentResumedActivity ?: return false
        return try {
            act.moveTaskToBack(true)
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        private val _isAppForeground = MutableStateFlow(false)
        val isAppForeground: StateFlow<Boolean> = _isAppForeground.asStateFlow()

        lateinit var instance: JarvisApp
            private set
    }
}

