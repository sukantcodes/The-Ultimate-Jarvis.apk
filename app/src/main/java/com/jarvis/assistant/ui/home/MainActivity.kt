package com.jarvis.assistant.ui.home

import com.google.android.material.dialog.MaterialAlertDialogBuilder

import android.Manifest
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.MotionEvent
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.snackbar.Snackbar
import com.jarvis.assistant.R
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.SessionCheck
import com.jarvis.assistant.ui.auth.AuthActivity
import com.jarvis.assistant.background.JarvisConversationService
import com.jarvis.assistant.data.model.ConversationState
import com.jarvis.assistant.databinding.ActivityMainBinding
import com.jarvis.assistant.ui.chat.ChatFragment
import com.jarvis.assistant.ui.glass.GlassChips
import com.jarvis.assistant.ui.settings.SettingsFragment
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.updates.UpdateNotificationChecker
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity(), com.jarvis.assistant.util.JarvisStatusStripHost, com.jarvis.assistant.util.JarvisHandlesInsets {

    companion object {
        const val TAB_HOME = 0
        const val TAB_CHAT = 1
        const val TAB_SETTINGS = 2
        const val TAB_UPDATES = 3
        const val EXTRA_SHOW_POST_LOGIN_WELCOME = "com.jarvis.assistant.SHOW_POST_LOGIN_WELCOME"
        const val EXTRA_OPEN_UPDATES = "com.jarvis.assistant.OPEN_UPDATES"
        const val EXTRA_OPEN_TAB = "com.jarvis.assistant.OPEN_TAB"
        const val EXTRA_PROMPT_UPDATE_RESTART = "com.jarvis.assistant.PROMPT_UPDATE_RESTART"
        @Volatile private var updateCheckStartedThisProcess = false
    }

    private lateinit var binding: ActivityMainBinding
    val viewModel: MainViewModel by viewModels()
    private var activeSnackbar: Snackbar? = null
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    // ChatBox bottom-dock choreography: dock tucks away in chat, swipe-up above the
    // bottom edge reveals it again. Never GONE-snapped (except IME, where it parks).
    private var dockTucked = false
    private var imeDockParked = false
    private var dockRevealCandidate = false
    // One consent request per active Jarvis session; Android still requires its system prompt.
    private var autoScreenCaptureRequestedForSession = false
    private var accessCheckInProgress = false
    private var lastAccessCheckMs = 0L

    private var currentTab = TAB_HOME
    private val homeFragment by lazy { HomeFragment() }
    private val chatFragment by lazy { ChatFragment() }
    private val settingsFragment by lazy { SettingsFragment() }
    private val updatesFragment by lazy { UpdatesFragment() }

    private val requestAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            checkPermissionsAndStart()
        } else {
            Toast.makeText(
                this,
                "Microphone permission is required for voice conversation.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val requestNotificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            checkPermissionsAndStart()
        } else {
            Toast.makeText(
                this,
                "Notification permission is required to run in the background.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val mediaProjectionManager by lazy {
        getSystemService(MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
    }

    val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            try {
                if (!JarvisConversationService.isSessionOn.value || JarvisConversationService.connectionStatus.value != "LIVE") {
                    Toast.makeText(this, "Start Jarvis and wait for LIVE before sharing your screen.", Toast.LENGTH_LONG).show()
                    return@registerForActivityResult
                }
                if (!JarvisConversationService.elevateToMediaProjection()) {
                    Toast.makeText(this, "Could not start Android's screen-capture service.", Toast.LENGTH_LONG).show()
                    return@registerForActivityResult
                }
                val projection = mediaProjectionManager.getMediaProjection(result.resultCode, result.data!!)
                val metrics = android.util.DisplayMetrics()
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay.getRealMetrics(metrics)
                val started = JarvisConversationService.startScreenCapture(projection, metrics)
                if (!started) {
                    JarvisConversationService.demoteFromMediaProjection()
                    Toast.makeText(this, "Android did not start screen capture. Please try again.", Toast.LENGTH_LONG).show()
                    return@registerForActivityResult
                }
                Toast.makeText(this, "Checking screen capture…", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    delay(2500L)
                    val captureManager = com.jarvis.assistant.vision.ScreenCaptureManager.getInstance()
                    if (!captureManager.isSharing.value) return@launch
                    if (captureManager.hasReceivedFrame.value) {
                        Toast.makeText(this@MainActivity, "Screen sharing is live. Jarvis is receiving screen frames.", Toast.LENGTH_LONG).show()
                    } else {
                        JarvisConversationService.stopScreenCapture()
                        Toast.makeText(this@MainActivity, "No screen frames arrived, so sharing was stopped. Please try again.", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "Error starting MediaProjection: ${e.message}", e)
                JarvisConversationService.demoteFromMediaProjection()
                Toast.makeText(this, "Screen capture failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, "Screen capture permission denied.", Toast.LENGTH_SHORT).show()
        }
    }

    private var appliedThemeKey: String = ""
    private var appliedCustomHex: String = ""
    private var appliedVisualSignature: String = ""

    private fun visualSignature(prefs: com.jarvis.assistant.data.preferences.AppPreferences): String =
        "${com.jarvis.assistant.util.ThemeManager.liveThemeKey()}|${prefs.customThemeSignature}|${prefs.appFont}|${prefs.coloredText}|${prefs.liquidGlassEnabled}|${prefs.crystalBackground}|${prefs.orbAnimation}"

    fun toggleScreenShare() {
        if (com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing.value) {
            JarvisConversationService.stopScreenCapture()
            Toast.makeText(this, "Screen sharing stopped.", Toast.LENGTH_SHORT).show()
        } else {
            if (!JarvisConversationService.isSessionOn.value || JarvisConversationService.connectionStatus.value != "LIVE") {
                Toast.makeText(this, "Start Jarvis and wait for LIVE before sharing your screen.", Toast.LENGTH_LONG).show()
                return
            }
            autoScreenCaptureRequestedForSession = true
            screenCaptureLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Let Activity/AppCompat finish attaching and initializing the window before theme
        // application touches decorView, contentView, or window attributes. Theme is still
        // applied before any layout is inflated, so the first frame uses the selected palette.
        super.onCreate(savedInstanceState)
        com.jarvis.assistant.util.ThemeManager.applyTheme(this)
        window.decorView.post { com.jarvis.assistant.util.CrashReporter.showIfAny(this) }
        val prefs = com.jarvis.assistant.JarvisApp.instance.preferences
        appliedThemeKey = com.jarvis.assistant.util.ThemeManager.liveThemeKey()
        appliedCustomHex = prefs.customThemeSignature
        appliedVisualSignature = visualSignature(prefs)

        // First-run cinematic plays before Login / Register / Guest. Existing users who have
        // already seen it go directly to the auth screen; no Home UI is exposed behind Login.
        AuthManager.init(applicationContext)
        if (AuthManager.needsAuthScreen()) {
            if (!prefs.hasSeenPreLoginIntro) {
                val preLoginRoot = android.widget.FrameLayout(this)
                setContentView(preLoginRoot)
                WelcomeIntroOverlay.show(this, preLoginRoot) {
                    prefs.hasSeenPreLoginIntro = true
                    startActivity(Intent(this, AuthActivity::class.java))
                    finish()
                }
            } else if (prefs.openingAnimationPending) {
                // Returning users who are signed out still receive the logo ident on every
                // fresh launch, but never see the first-run text slides again.
                val authRoot = android.widget.FrameLayout(this)
                setContentView(authRoot)
                prefs.openingAnimationPending = false
                // The login screen is a separate Activity, so keep the ident opaque until it hands over.
                WelcomeIntroOverlay.showCinematicOnly(this, authRoot, false) {
                    startActivity(Intent(this, AuthActivity::class.java))
                    finish()
                }
            } else {
                startActivity(Intent(this, AuthActivity::class.java))
                finish()
            }
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // Edge-to-edge: the root's own background paints behind the bars; only its content is kept clear of them.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.drawerLayout) { _, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())
            val imeVisible = insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) || ime.bottom > bars.bottom
            // No top padding: Jarvis' status strip sits in that area and follows the camera cut-out itself.
            binding.rootMainLayout.setPadding(bars.left, 0, bars.right, bars.bottom)
            // Only pad fragmentContainer for IME above bars.bottom so the dock is not pushed up with the keyboard.
            binding.fragmentContainer.setPadding(0, 0, 0, (ime.bottom - bars.bottom).coerceAtLeast(0))
            // Keyboard open: park the dock behind it (instant, no anim). Keyboard closed:
            // restore instantly if visible-state calls for it; the tuck animation owns chat.
            if (imeVisible) {
                imeDockParked = true
                binding.bottomDock.animate().cancel(); binding.micDock.animate().cancel()
                binding.bottomDock.visibility = View.GONE
                binding.micDock.visibility = View.GONE
            } else {
                imeDockParked = false
                if (!dockTucked) {
                    binding.bottomDock.visibility = View.VISIBLE
                    binding.micDock.visibility = View.VISIBLE
                    binding.bottomDock.translationY = 0f; binding.bottomDock.alpha = 1f
                    binding.micDock.translationY = 0f; binding.micDock.alpha = 1f
                    binding.bottomDock.isEnabled = true; binding.micDock.isEnabled = true
                }
            }
            // Add bars.left for display-cutout offset on the navigation drawer.
            binding.navDrawer.setPadding(bars.left, bars.top, 0, bars.bottom)
            insets
        }

        // Premium JARVIS entrance: a smooth fade, subtle lift, and scale settle on cold launch.
        // Keep it lightweight and avoid replaying it on configuration changes or theme recreation.
        if (savedInstanceState == null) {
            val entranceScale = com.jarvis.assistant.util.ResponsiveMotionMetrics.scaleFactor(this)
            val density = resources.displayMetrics.density
            val startScale = 1f - (0.035f * entranceScale)
            val liftDistancePx = 28f * entranceScale * density
            val entranceDuration = (360L * (0.9f + entranceScale * 0.1f)).toLong().coerceIn(330L, 430L)
            binding.rootMainLayout.apply {
                alpha = 0f
                translationY = liftDistancePx
                scaleX = startScale
                scaleY = startScale
                post {
                    animate()
                        .alpha(1f)
                        .translationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(entranceDuration)
                        .setInterpolator(android.view.animation.DecelerateInterpolator(1.5f))
                        .start()
                }
            }
        }

        if (!com.jarvis.assistant.security.AppIdentityVerifier.isTrustedRelease(this)) {
            MaterialAlertDialogBuilder(this, com.jarvis.assistant.R.style.ThemeOverlay_Jarvis_MaterialDialog)
                .setTitle("App integrity check failed")
                .setMessage("This JARVIS build is not signed with the configured official release certificate. Sensitive features have been blocked.")
                .setCancelable(false)
                .setPositiveButton("Close") { _, _ -> finish() }
                .show()
            return
        }

        com.jarvis.assistant.util.ThemeManager.applyDynamicBackground(binding.rootMainLayout)

        currentTab = savedInstanceState?.getInt("CURRENT_TAB", TAB_HOME) ?: TAB_HOME

        // Clear any old restored fragments to prevent ghost overlapping
        val existingFragments = supportFragmentManager.fragments
        if (existingFragments.isNotEmpty()) {
            val trans = supportFragmentManager.beginTransaction()
            for (fragment in existingFragments) {
                trans.remove(fragment)
            }
            trans.commitNowAllowingStateLoss()
        }

        // Inflate only the selected tab. The other screens are created on first visit,
        // avoiding four expensive view trees competing for the first frame on mid-range phones.
        val initialFragment = fragmentForTab(currentTab)
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .add(R.id.fragmentContainer, initialFragment, "TAB_$currentTab")
            .setMaxLifecycle(initialFragment, Lifecycle.State.RESUMED)
            .commitNow()

        // Build the heavy tabs in the background of the main thread, while Home is already on screen and the phone is idle,
        // so the first tap on ChatBox / Settings no longer freezes for a moment while hundreds of views are inflated.
        schedulePrewarm(TAB_CHAT, 1200L)
        schedulePrewarm(TAB_SETTINGS, 3200L)

        // Allow fragment content (orb, overlays) to draw outside its own bounds.
        binding.fragmentContainer.clipChildren = false
        binding.fragmentContainer.clipToPadding = false

        // Badge: start hidden; tint with the error theme colour.
        binding.badgeUpdates.visibility = View.GONE
        binding.badgeUpdates.backgroundTintList = android.content.res.ColorStateList.valueOf(
            com.google.android.material.color.MaterialColors.getColor(
                this, R.attr.themeError, com.jarvis.assistant.util.ThemeManager.getThemeAccentColor()
            )
        )

        setupNavigationDock()
        configureNavigationDrawer()
        setupDrawerNavigation()
        selectTab(currentTab)
        if (intent.getBooleanExtra(EXTRA_OPEN_UPDATES, false)) {
            selectTab(TAB_UPDATES)
            intent.removeExtra(EXTRA_OPEN_UPDATES)
        }
        openRequestedTab(intent)
        if (!updateCheckStartedThisProcess) {
            updateCheckStartedThisProcess = true
            UpdateNotificationChecker.checkOnForeground(applicationContext)
        }
        UpdatePromptController(this).attach()
        observeViewModel()
        onBackPressedDispatcher.addCallback(this, object : com.jarvis.assistant.util.PredictiveBack.MotionCallback(
            this,
            target = { binding.fragmentContainer },
            shouldAnimate = { currentTab != TAB_HOME && !binding.drawerLayout.isDrawerOpen(GravityCompat.START) }
        ) {
            override fun handleOnBackPressed() {
                if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    binding.drawerLayout.closeDrawer(GravityCompat.START)
                } else if (currentTab != TAB_HOME) {
                    endMotion()
                    selectTab(TAB_HOME)
                } else {
                    // Preserve Android's normal root behavior (return to launcher) only
                    // after the user is already on JARVIS Home.
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })

        // Creator/text welcome is a one-time experience. The logo-only ident is a separate
        // launch event and is requested again when the app process starts or its task is removed.
        val showFirstTimeTextWelcome =
            intent.getBooleanExtra(EXTRA_SHOW_POST_LOGIN_WELCOME, false) && !prefs.hasSeenWelcomeIntro
        intent.removeExtra(EXTRA_SHOW_POST_LOGIN_WELCOME)

        val launchedFresh = savedInstanceState == null
        fun continueAfterOpeningAnimation() {
            if (isFinishing || isDestroyed) return
            // The interactive first-launch tutorial replaces the older text-only welcome. It opens once for new
            // users, resumes where it stopped until finished, and never re-opens for people who had already seen
            // the earlier welcome (they can replay it from Settings). Only on a fresh launch: after a recreation
            // Android restores the tutorial itself, so launching again would stack a second copy.
            val onboardingStore = com.jarvis.assistant.onboarding.OnboardingStore(this)
            // The previous setup tutorial recorded completion in hasCompletedSetupTutorial; treat that as "already onboarded".
            val alreadyOnboarded = prefs.hasSeenWelcomeIntro || prefs.hasCompletedSetupTutorial
            if (launchedFresh && onboardingStore.shouldAutoLaunch(alreadyOnboarded)) {
                prefs.hasSeenWelcomeIntro = true
                startActivity(com.jarvis.assistant.ui.onboarding.OnboardingActivity.intent(this))
                return
            }
            if (showFirstTimeTextWelcome) {
                prefs.hasSeenWelcomeIntro = true
                WelcomeIntroOverlay.showPostLoginWelcome(this, binding.rootMainLayout) {
                    // The normal Home screen is now ready for the user.
                }
            }
        }

        if (savedInstanceState == null && prefs.openingAnimationPending) {
            // Consume before showing so Activity recreation cannot queue a duplicate overlay.
            prefs.openingAnimationPending = false
            WelcomeIntroOverlay.showCinematicOnly(
                this,
                binding.rootMainLayout,
                ::continueAfterOpeningAnimation
            )
        } else {
            continueAfterOpeningAnimation()
        }
    }

    /**
     * Let a horizontal swipe anywhere on the app surface open the navigation drawer;
     * swiping left closes it. The original touch is always dispatched to the child first,
     * so scrolling, buttons, and the orb remain interactive.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!::binding.isInitialized) return super.dispatchTouchEvent(event)
        detectDockSwipe(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeStartX = event.rawX
                swipeStartY = event.rawY
                swipeMayOpen = com.jarvis.assistant.util.DrawerSwipe.mayStart(
                    event.rawX, resources.displayMetrics.density,
                    onDock = listOf(R.id.bottomDock, R.id.micDock).any { id -> findViewById<android.view.View>(id)?.let { isUnder(it, event) } == true },
                    childScrolls = scrollsSidewaysUnder(binding.rootMainLayout, event)
                )
            }
            // A second finger means pinch or pan, never "open the menu".
            MotionEvent.ACTION_POINTER_DOWN -> swipeMayOpen = false
            MotionEvent.ACTION_UP -> {
                if (com.jarvis.assistant.util.HorizontalPanGuard.isHeld()) return super.dispatchTouchEvent(event)
                val dx = event.rawX - swipeStartX
                val dy = event.rawY - swipeStartY
                if (com.jarvis.assistant.util.DrawerSwipe.isHorizontal(dx, dy, resources.displayMetrics.density)) {
                    if (dx > 0 && swipeMayOpen && !binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                        binding.drawerLayout.openDrawer(GravityCompat.START, true)
                    } else if (dx < 0 && binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                        binding.drawerLayout.closeDrawer(GravityCompat.START, true)
                    }
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private var swipeMayOpen = false

    private fun isUnder(view: android.view.View, event: MotionEvent): Boolean {
        val area = android.graphics.Rect()
        return view.isShown && view.getGlobalVisibleRect(area) && area.contains(event.rawX.toInt(), event.rawY.toInt())
    }

    /** True when the finger is on something that a rightward drag would move: a scrolled carousel, a pager, a slider. */
    private fun scrollsSidewaysUnder(view: android.view.View, event: MotionEvent): Boolean {
        if (!isUnder(view, event)) return false
        if (view is android.widget.SeekBar || view.canScrollHorizontally(-1)) return true
        val group = view as? android.view.ViewGroup ?: return false
        return (0 until group.childCount).any { scrollsSidewaysUnder(group.getChildAt(it), event) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("CURRENT_TAB", currentTab)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_PROMPT_UPDATE_RESTART, false) && ::binding.isInitialized) {
            intent.removeExtra(EXTRA_PROMPT_UPDATE_RESTART)
            showUpdateRestartPrompt(force = true)
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_UPDATES, false) && ::binding.isInitialized) {
            selectTab(TAB_UPDATES)
            intent.removeExtra(EXTRA_OPEN_UPDATES)
        }
        if (::binding.isInitialized) openRequestedTab(intent)
    }

    /** Lets a Device Network command or Sunday Gmail notification open a specific tab/turn on this device. */
    private fun openRequestedTab(intent: Intent) {
        val scrollTurnId = intent.getStringExtra(com.jarvis.assistant.gmail.GmailReportScheduler.EXTRA_SCROLL_TO_TURN_ID)
        if (!scrollTurnId.isNullOrBlank()) {
            intent.removeExtra(com.jarvis.assistant.gmail.GmailReportScheduler.EXTRA_SCROLL_TO_TURN_ID)
            intent.removeExtra(EXTRA_OPEN_TAB)
            selectTab(TAB_CHAT)
            binding.fragmentContainer.postDelayed({
                chatFragment.scrollToTurnId(scrollTurnId)
            }, 180L)
            return
        }
        if (!intent.hasExtra(EXTRA_OPEN_TAB)) return
        val tab = intent.getIntExtra(EXTRA_OPEN_TAB, -1)
        intent.removeExtra(EXTRA_OPEN_TAB)
        if (tab in TAB_HOME..TAB_UPDATES) selectTab(tab)
    }

    /**
     * One-time, consent-based offer to join the Device Network (never automatic). Once joined and approved, the
     * background link resumes on its own whenever the app is opened.
     */
    private fun maybeOfferDeviceNetwork() {
        if (isFinishing || isDestroyed) return
        val udn = com.jarvis.assistant.udn.UdnManager.get(applicationContext)
        val settings = com.jarvis.assistant.udn.UdnSettings.get(applicationContext)
        val st = udn.state.value
        if (!st.configured || !com.jarvis.assistant.auth.AuthManager.isSignedIn) return
        if (st.enrolled || settings.enrollmentPrompted) {
            // Already agreed once: (re)join silently and resume the link. No pairing step exists.
            lifecycleScope.launch { udn.ensureJoined() }
            return
        }
        settings.enrollmentPrompted = true
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Join your JARVIS Device Network?")
            .setMessage("Register this device with your account so your other JARVIS devices can see it. Nothing can control it until a parent device you own approves it, and you can leave at any time.")
            .setPositiveButton("Join") { _, _ ->
                lifecycleScope.launch { udn.enroll() }
                startActivity(Intent(this, com.jarvis.assistant.ui.udn.UdnActivity::class.java))
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun showUpdateRestartPrompt(force: Boolean) {
        if (!::binding.isInitialized || isFinishing || isDestroyed) return
        val prefs = getSharedPreferences(com.jarvis.assistant.updates.UpdateInstallReceiver.PREFS, MODE_PRIVATE)
        if (!prefs.getBoolean(com.jarvis.assistant.updates.UpdateInstallReceiver.KEY_PENDING_RESTART, false)) return
        if (!force && prefs.getBoolean(com.jarvis.assistant.updates.UpdateInstallReceiver.KEY_PROMPT_SHOWN, false)) return

        prefs.edit().putBoolean(com.jarvis.assistant.updates.UpdateInstallReceiver.KEY_PROMPT_SHOWN, true).apply()
        MaterialAlertDialogBuilder(this, com.jarvis.assistant.R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("JARVIS update installed")
            .setMessage("The update was installed successfully. Restart JARVIS now to finish applying it?")
            .setCancelable(false)
            .setPositiveButton("Restart Now") { _, _ ->
                prefs.edit().putBoolean(com.jarvis.assistant.updates.UpdateInstallReceiver.KEY_PENDING_RESTART, false).apply()
                (getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager)
                    .cancel(com.jarvis.assistant.updates.UpdateInstallReceiver.NOTIFICATION_ID)
                val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    finishAffinity()
                    startActivity(launchIntent)
                } else {
                    recreate()
                }
            }
            .setNegativeButton("Later", null)
            .show()
    }

    override fun onPause() {
        com.jarvis.assistant.tools.AndroidConfirmer.detach(this)
        super.onPause()
    }

    /** Opening Jarvis makes sure "Hey Jarvis" is listening in the background (it keeps going after the app is closed). */
    private fun ensureWakeListening() {
        if (!PermissionHelper.hasRecordAudioPermission(this)) return
        if (JarvisConversationService.isSessionOn.value || JarvisConversationService.isStandby.value) return
        com.jarvis.assistant.background.WakeKeepAlive.startStandby(this, "app opened")
    }

    override fun onResume() {
        super.onResume()
        com.jarvis.assistant.tools.AndroidConfirmer.attach(this)
        if (!::binding.isInitialized) return // redirected to the auth screen
        applyChatChrome()
        UpdateNotificationChecker.checkOnForeground(applicationContext)
        showUpdateRestartPrompt(force = false)
        viewModel.refreshSettings()
        updateAccountMenuItem()
        updateWorkSpaceMenuItem()
        ensureWakeListening()
        maybeOfferDeviceNetwork()
        lifecycleScope.launch {
            // Refresh an expired access token when returning to the app. A rejected refresh token ends the
            // session; being offline does not.
            if (AuthManager.checkSession() == SessionCheck.EXPIRED) {
                AuthManager.consumeNotice()
                AuthManager.continueAsGuest() // keep using JARVIS as a guest rather than locking the app
                Toast.makeText(this@MainActivity, R.string.auth_session_expired_toast, Toast.LENGTH_LONG).show()
                updateAccountMenuItem()
            }
            if (AuthManager.isSignedIn && !accessCheckInProgress &&
                System.currentTimeMillis() - lastAccessCheckMs >= 30_000L) {
                accessCheckInProgress = true
                // The screen stays visible while the owner check runs. Hiding it made the whole app go black every time
                // you came back from another screen, until the network answered. Only a refusal hides it.
                val allowed = com.jarvis.assistant.owner.DeviceTelemetry.isAccessAllowed()
                accessCheckInProgress = false
                if (isFinishing || isDestroyed) return@launch
                if (allowed) {
                    lastAccessCheckMs = System.currentTimeMillis()
                } else {
                    binding.rootMainLayout.visibility = View.INVISIBLE
                    com.jarvis.assistant.background.WakeKeepAlive.setEnabled(this@MainActivity, false)
                    stopService(Intent(this@MainActivity, JarvisConversationService::class.java))
                    MaterialAlertDialogBuilder(this@MainActivity, com.jarvis.assistant.R.style.ThemeOverlay_Jarvis_MaterialDialog)
                        .setTitle("JARVIS access restricted")
                        .setMessage("This account, device, or network address has been blocked by the app owner. Contact the owner if you believe this is a mistake.")
                        .setCancelable(false)
                        .setPositiveButton("Close") { _, _ -> finish() }
                        .show()
                }
            }
        }
        val prefs = com.jarvis.assistant.JarvisApp.instance.preferences
        val sig = visualSignature(prefs)
        if (appliedThemeKey != com.jarvis.assistant.util.ThemeManager.liveThemeKey() || appliedCustomHex != prefs.customThemeSignature || appliedVisualSignature != sig) {
            appliedThemeKey = com.jarvis.assistant.util.ThemeManager.liveThemeKey()
            appliedCustomHex = prefs.customThemeSignature
            appliedVisualSignature = sig
            recreate()
        }
    }

    private fun setupNavigationDock() {
        // Every option is its own 3D glass bubble inside the dock bubble, with a springy press and a liquid ripple.
        // Swipe along the dock and the glass bubble follows the finger, then settles with the swipe's momentum.
        val swipe = com.jarvis.assistant.ui.glass.DockSwipe(
            binding.dockBubble,
            listOf(binding.tabHome, binding.tabChat, binding.tabCameraScan, binding.tabUpdates),
            setOf(binding.tabHome, binding.tabChat, binding.tabUpdates)
        )
        listOf(binding.tabHome, binding.tabChat, binding.tabCameraScan, binding.tabUpdates).forEach {
            com.jarvis.assistant.ui.glass.DockPods.install(it, touchHook = swipe::onTouch)
        }
        com.jarvis.assistant.ui.glass.DockPods.install(
            binding.tabMic, heightDp = 46f, circle = true, offsetYDp = 0f, hero = true
        )
        com.jarvis.assistant.ui.glass.DockPods.setGlow(binding.tabMic, true)
        // The voice button is a detached crystal sphere: its whole disc is a lens that magnifies what is behind it.
        binding.micDock.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = (r - l).toFloat()
            val h = (b - t).toFloat()
            if (w > 0f && h > 0f) binding.micDock.setLens(w / 2f, h / 2f, w / 2f - 1f, h / 2f - 1f, 1f, 1.38f)
        }
        binding.tabHome.setOnClickListener { selectTab(TAB_HOME) }
        binding.tabChat.setOnClickListener { selectTab(TAB_CHAT) }
        binding.tabUpdates.setOnClickListener { selectTab(TAB_UPDATES) }
        binding.tabCameraScan.setOnClickListener {
            startActivity(Intent(this, com.jarvis.assistant.ui.scan.CameraScanActivity::class.java))
        }

        binding.tabMic.setOnClickListener {
            handleMicOrOrbClick()
        }

        binding.tabMic.setOnLongClickListener {
            handleHoldMicOrOrb()
            true
        }
    }

    fun openNavigationDrawer() {
        if (com.jarvis.assistant.util.HorizontalPanGuard.isHeld()) return
        if (!binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
            binding.drawerLayout.openDrawer(GravityCompat.START)
        }
    }

    /**
     * ChatBox dock choreography. Tucked = translated below its resting spot + faded,
     * kept VISIBLE so layout (micDock lens, composer constraints) never jumps.
     * Reduced-motion (GlassMotion.animationsOn == false) snaps instantly.
     */
    fun setDockTucked(tucked: Boolean, animate: Boolean = true) {
        if (!::binding.isInitialized) return
        val dock = binding.bottomDock
        val mic = binding.micDock
        dockTucked = tucked
        val density = resources.displayMetrics.density
        val hiddenY = 92f * density
        val reduced = !com.jarvis.assistant.ui.chat.GlassMotion.animationsOn(dock)
        if (tucked) {
            if (imeDockParked) return
            dock.isEnabled = false; mic.isEnabled = false
            if (!animate || reduced) {
                dock.animate().cancel(); mic.animate().cancel()
                dock.translationY = hiddenY; dock.alpha = 0f
                mic.translationY = hiddenY; mic.alpha = 0f
                dock.visibility = View.GONE; mic.visibility = View.GONE
            } else {
                val interp = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
                dock.animate().cancel(); mic.animate().cancel()
                dock.animate().translationY(hiddenY).alpha(0f).setDuration(360L).setInterpolator(interp)
                    .withLayer().withEndAction { if (dockTucked) dock.visibility = View.GONE }
                    .start()
                mic.animate().translationY(hiddenY).alpha(0f).setDuration(360L).setInterpolator(interp)
                    .withLayer().withEndAction { if (dockTucked) mic.visibility = View.GONE }
                    .start()
            }
        } else {
            dock.isEnabled = true; mic.isEnabled = true
            if (imeDockParked) return
            dock.visibility = View.VISIBLE; mic.visibility = View.VISIBLE
            if (!animate || reduced) {
                dock.animate().cancel(); mic.animate().cancel()
                dock.translationY = 0f; dock.alpha = 1f
                mic.translationY = 0f; mic.alpha = 1f
            } else {
                val interp = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
                dock.animate().cancel(); mic.animate().cancel()
                dock.animate().translationY(0f).alpha(1f).setDuration(360L).setInterpolator(interp).start()
                mic.animate().translationY(0f).alpha(1f).setDuration(360L).setInterpolator(interp).start()
            }
        }
    }

    fun hideDockForComposerInput() {
        if (currentTab == TAB_CHAT && !dockTucked) setDockTucked(tucked = true)
    }

    private fun detectDockSwipe(event: MotionEvent) {
        if (currentTab != TAB_CHAT || imeDockParked || !::binding.isInitialized) return
        val density = resources.displayMetrics.density
        val screenH = resources.displayMetrics.heightPixels.toFloat()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val fromBottom = screenH - event.rawY
                dockRevealCandidate = dockTucked && fromBottom in (24f * density)..(100f * density)
            }
            MotionEvent.ACTION_MOVE -> {
                if (dockRevealCandidate && dockTucked) {
                    val dy = event.rawY - (dockSwipeDownY.takeIf { it > 0f } ?: event.rawY.also { dockSwipeDownY = it })
                    if (dy < -36f * density) {
                        setDockTucked(tucked = false)
                        chatFragment.setChatDockTucked(false)
                        dockRevealCandidate = false; dockSwipeDownY = 0f
                    }
                }
                if (!dockTucked) {
                    val dyDown = event.rawY - (dockSwipeDownY.takeIf { it > 0f } ?: event.rawY.also { dockSwipeDownY = it })
                    if (dyDown > 36f * density && (screenH - event.rawY) > 100f * density) {
                        setDockTucked(tucked = true)
                        chatFragment.setChatDockTucked(true)
                        dockSwipeDownY = 0f
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dockRevealCandidate = false; dockSwipeDownY = 0f
            }
        }
    }
    private var dockSwipeDownY = 0f

    /**
     * Size the drawer against the actual display rather than relying on a fixed
     * width. This keeps navigation comfortable on compact phones and avoids
     * covering too much of a large-screen layout.
     */
    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    /** The drawer's options: one layout file and one glass pane each, built once on first use. */
    private val drawerMenu: DrawerMenu by lazy { DrawerMenu(binding.drawerItems).also { it.build() } }

    private fun configureNavigationDrawer() {
        val availableWidth = (resources.displayMetrics.widthPixels - dp(32)).coerceAtLeast(dp(240))
        val drawerWidth = minOf(dp(360), availableWidth)
        binding.drawerPanel.layoutParams = binding.drawerPanel.layoutParams.apply {
            width = drawerWidth
        }
        binding.drawerPanel.requestLayout()
        binding.drawerSnapshot.setBleed(dp(28).toFloat())
        // Siblings draw in elevation order, so the base glass (4dp by default) would paint OVER the menu and hide every
        // option. It sits flat at 0 and the menu is lifted above it.
        binding.drawerGlass.elevation = 0f
        binding.navDrawer.elevation = dp(8).toFloat()
        drawerMenu.restyle()
        // The glass behind the drawer shows a frozen picture of the screen taken as the drawer starts to open: nothing animates in it.
        var snapped = false
        binding.drawerLayout.addDrawerListener(object : androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                if (slideOffset > 0f && !snapped) {
                    snapped = true
                    binding.drawerSnapshot.capture(binding.rootMainLayout, drawerWidth)
                    binding.drawerGlass.invalidate()
                    drawerMenu.invalidateGlass()
                }
            }
            override fun onDrawerClosed(drawerView: View) {
                snapped = false
                binding.drawerSnapshot.release()
            }
        })
        refreshDrawerHeader()
        updateWorkSpaceMenuItem()
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                com.jarvis.assistant.udn.UdnManager.get(applicationContext).state.collect { refreshDrawerHeader() }
            }
        }
        // Multi-identity switch: distinct full-screen transition animations for all nine identities.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                launch {
                    com.jarvis.assistant.persona.PersonaMode.switchEvents.collect { target ->
                        com.jarvis.assistant.ui.ultron.PersonaSwitchAnimator.show(this@MainActivity, target)
                    }
                }
                launch {
                    com.jarvis.assistant.identity.AIIdentityManager.switchEvents.collect { ev ->
                        if (ev.playOverlay) {
                            com.jarvis.assistant.ui.ultron.PersonaSwitchAnimator.showByIdentity(this@MainActivity, ev.from, ev.to)
                        }
                    }
                }
            }
        }
    }

    private fun refreshDrawerHeader() {
        if (!::binding.isInitialized) return
        val name = runCatching { com.jarvis.assistant.JarvisApp.instance.preferences.userName }.getOrDefault("")
        DrawerDeck.bindHeader(drawerMenu.header, com.jarvis.assistant.udn.UdnManager.get(applicationContext).state.value, name)
    }

    private fun setupDrawerNavigation() {
        drawerMenu.onItemClick = { itemId ->
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            when (itemId) {
                R.id.drawerHome -> selectTab(TAB_HOME)
                R.id.drawerChat -> selectTab(TAB_CHAT)
                R.id.drawerConnectors -> startActivity(Intent(this, com.jarvis.assistant.ui.connectors.ConnectorsActivity::class.java))
                R.id.drawerJarvisHome -> startActivity(Intent(this, com.jarvis.assistant.ui.jarvishome.HomeActivity::class.java))
                R.id.drawerStudyBoard -> startActivity(Intent(this, com.jarvis.assistant.ui.studyboard.StudyBoardActivity::class.java))
                R.id.drawerTerminal -> startActivity(Intent(this, com.jarvis.assistant.ui.terminal.JarvisTerminalActivity::class.java))
                R.id.drawerJarvisWorkSpace -> com.jarvis.assistant.updates.WorkSpaceLauncher.openOrOfferInstall(this)
                R.id.drawerSettings -> selectTab(TAB_SETTINGS)
                R.id.drawerDeviceNetwork -> startActivity(Intent(this, com.jarvis.assistant.ui.udn.UdnActivity::class.java))
                R.id.drawerUpdates -> selectTab(TAB_UPDATES)
                R.id.drawerAutomation -> startActivity(Intent(this, com.jarvis.assistant.studio.ui.AutomationStudioActivity::class.java))
                R.id.drawerScheduledTasks -> startActivity(Intent(this, com.jarvis.assistant.ui.scheduled.ScheduledTasksActivity::class.java))
                R.id.drawerMemories -> startActivity(Intent(this, com.jarvis.assistant.ui.memory.MemoryActivity::class.java))
                R.id.drawerScreenShare -> toggleScreenShare()
                R.id.drawerAccount -> onAccountClicked()
                else -> Unit
            }
        }
    }

    /** "Sign in / Create account" for guests; "Log out · email" when signed in. */
    private fun updateAccountMenuItem() {
        refreshDrawerHeader()
        val email = AuthManager.email
        drawerMenu.setTitle(R.id.drawerAccount, when {
            !AuthManager.isSignedIn -> getString(R.string.drawer_account_sign_in)
            email != null -> getString(R.string.drawer_account_switch) + " · " + email
            else -> getString(R.string.drawer_account_switch)
        })
    }

    private fun updateWorkSpaceMenuItem() {
        if (!::binding.isInitialized) return
        com.jarvis.assistant.updates.WorkSpaceOtaManager.refreshInstalledStatus(this)
        drawerMenu.setTitle(
            R.id.drawerJarvisWorkSpace,
            getString(R.string.drawer_title_jarvis_workspace)
        )
        drawerMenu.restyle()
    }

    /** Signed in: the separate Switch account / Log out screen. Guests go to sign-in. */
    private fun onAccountClicked() {
        if (!AuthManager.isSignedIn) {
            startActivity(AuthActivity.returnIntent(this))
            return
        }
        startActivity(Intent(this, com.jarvis.assistant.ui.auth.AccountSwitcherActivity::class.java))
    }

    /**
     * Adds [tab] hidden and capped at CREATED once the main thread is idle. This is exactly the state a tab is left in
     * after the first visit (see selectTabNow), so showing it later is just a show plus the slide animation.
     * Skipped when the tab is already added, is the current tab, or the activity is going away.
     */
    private fun schedulePrewarm(tab: Int, delayMs: Long, attempt: Int = 0) {
        binding.root.postDelayed({
            android.os.Looper.myQueue().addIdleHandler {
                // Never build a big screen in the middle of a slide animation: wait for it to finish (a few tries at most).
                if (com.jarvis.assistant.ui.glass.AuroraClock.quiet && attempt < 5) schedulePrewarm(tab, 700L, attempt + 1)
                else prewarmTab(tab)
                false
            }
        }, delayMs)
    }

    private fun prewarmTab(tab: Int) {
        if (isFinishing || isDestroyed || !::binding.isInitialized) return
        if (tab == currentTab || supportFragmentManager.isStateSaved || supportFragmentManager.isDestroyed) return
        val fragment = fragmentForTab(tab)
        if (fragment.isAdded) return
        try {
            supportFragmentManager.beginTransaction()
                .setReorderingAllowed(true)
                .add(R.id.fragmentContainer, fragment, "TAB_$tab")
                .hide(fragment)
                .setMaxLifecycle(fragment, Lifecycle.State.STARTED)
                .commitAllowingStateLoss()
        } catch (_: IllegalStateException) {
            // The fragment manager changed under us; the tab simply gets built on first visit as before.
        }
    }

    private fun fragmentForTab(tab: Int): Fragment = when (tab) {
        TAB_CHAT -> chatFragment
        TAB_SETTINGS -> settingsFragment
        TAB_UPDATES -> updatesFragment
        else -> homeFragment
    }

    private var tabSnapshotPending = false

    fun selectTab(tab: Int) {
        // See-through Settings shows the screen you came from under its glass, so picture it before the switch.
        if (tab == TAB_SETTINGS && currentTab != TAB_SETTINGS && ::binding.isInitialized && !tabSnapshotPending &&
            com.jarvis.assistant.ui.glass.ScreenSnapshot.wanted()
        ) {
            tabSnapshotPending = true
            val at = IntArray(2)
            binding.bottomDock.getLocationInWindow(at)
            val crop = (window.decorView.height - at[1]).coerceAtLeast(0)
            com.jarvis.assistant.ui.glass.ScreenSnapshot.capture(this, crop) {
                tabSnapshotPending = false
                selectTabNow(tab)
            }
            return
        }
        selectTabNow(tab)
    }

    private fun selectTabNow(tab: Int) {
        com.jarvis.assistant.ui.glass.TransitionQuiet.begin(520L)
        val previousTab = currentTab
        currentTab = tab
        val drawerItem = when (tab) {
            TAB_CHAT -> R.id.drawerChat
            TAB_SETTINGS -> R.id.drawerSettings
            TAB_UPDATES -> R.id.drawerUpdates
            else -> R.id.drawerHome
        }
        if (::binding.isInitialized) drawerMenu.setChecked(drawerItem)

        val targetFragment = fragmentForTab(tab)
        val trans = supportFragmentManager.beginTransaction().setReorderingAllowed(true)
        supportFragmentManager.fragments.toList().forEach { fragment ->
            if (fragment === targetFragment) {
                trans.show(fragment)
                trans.setMaxLifecycle(fragment, Lifecycle.State.RESUMED)
            } else {
                trans.hide(fragment)
                // STARTED, not CREATED: CREATED destroys the view, so the next visit would inflate the screen again.
                trans.setMaxLifecycle(fragment, Lifecycle.State.STARTED)
            }
        }
        if (!targetFragment.isAdded) {
            trans.add(R.id.fragmentContainer, targetFragment, "TAB_$tab")
                .setMaxLifecycle(targetFragment, Lifecycle.State.RESUMED)
        }
        trans.commitNowAllowingStateLoss()

        val density = resources.displayMetrics.density
        val slide = 44f * density
        val outgoingFragment = if (previousTab != tab) fragmentForTab(previousTab) else null
        supportFragmentManager.fragments.forEach { fragment ->
            val v = fragment.view ?: return@forEach
            if (fragment === targetFragment) {
                v.visibility = View.VISIBLE
                com.jarvis.assistant.util.ThemeManager.applyDynamicBackground(v)
                v.animate().cancel()
                if (previousTab != tab) {
                    // Incoming tab: glides in from the side it logically lives on, easing to a very soft stop.
                    // A tab built ahead of time has not been laid out yet, so fall back to the container size.
                    v.pivotX = (if (v.width > 0) v.width else binding.fragmentContainer.width) / 2f
                    v.pivotY = (if (v.height > 0) v.height else binding.fragmentContainer.height) / 2f
                    v.alpha = 0f
                    v.scaleX = 0.96f
                    v.scaleY = 0.96f
                    v.translationX = if (tab > previousTab) slide else -slide
                    v.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationX(0f)
                        .setDuration(420L)
                        .setInterpolator(android.view.animation.PathInterpolator(0.05f, 0.7f, 0.1f, 1f))
                        .withLayer()
                        .start()
                } else {
                    v.alpha = 1f
                    v.scaleX = 1f
                    v.scaleY = 1f
                    v.translationX = 0f
                }
            } else if (fragment === outgoingFragment && v.width > 0) {
                // Outgoing tab: drifts away the opposite way and fades while the new one arrives (a real cross-motion,
                // not a cut). FragmentManager already hid it, so it is shown again just for the exit.
                val outgoingTab = previousTab
                v.animate().cancel()
                v.visibility = View.VISIBLE
                v.pivotX = v.width / 2f
                v.pivotY = v.height / 2f
                v.animate()
                    .alpha(0f)
                    .scaleX(0.97f)
                    .scaleY(0.97f)
                    .translationX(if (tab > previousTab) -slide * 0.6f else slide * 0.6f)
                    .setDuration(240L)
                    .setInterpolator(android.view.animation.PathInterpolator(0.3f, 0f, 0.8f, 0.15f))
                    .withLayer()
                    .withEndAction {
                        // Only reset if the person has not come back to that tab meanwhile.
                        if (currentTab != outgoingTab) {
                            v.visibility = View.GONE
                            v.alpha = 1f
                            v.scaleX = 1f
                            v.scaleY = 1f
                            v.translationX = 0f
                        }
                    }
                    .start()
            } else {
                v.animate().cancel()
                v.visibility = View.GONE
            }
        }

        // Leaving ChatBox always restores the dock cleanly; entering ChatBox tucks it.
        if (tab == TAB_CHAT) {
            setDockTucked(tucked = true, animate = previousTab != tab)
            chatFragment.setChatDockTucked(true)
        } else {
            setDockTucked(tucked = false, animate = false)
            if (previousTab == TAB_CHAT) chatFragment.setChatDockTucked(false)
        }
        updateDockUI(tab)
        applyChatChrome()
    }

    /**
     * ChatBox shows the phone's real status bar (time, signal, battery) like Muse and no Jarvis strip;
     * every other tab keeps the strip. The strip stays laid out (invisible) so nothing shifts.
     */
    private fun applyChatChrome() {
        if (!::binding.isInitialized) return
        val chat = currentTab == TAB_CHAT
        findViewById<View>(R.id.jarvisStatusStrip)?.visibility = if (chat) View.INVISIBLE else View.VISIBLE
        com.jarvis.assistant.util.ImmersiveStatusBar.setStatusBarVisible(
            window, chat, com.jarvis.assistant.ui.chat.ChatThemeColors.isLight(this)
        )
    }


    private fun updateDockUI(tab: Int) {
        val tvAccent = android.util.TypedValue()
        theme.resolveAttribute(R.attr.themeAccent, tvAccent, true)
        val activeColor = if (tvAccent.data != 0) tvAccent.data else ContextCompat.getColor(this, R.color.accent_sapphire)

        val tvMuted = android.util.TypedValue()
        theme.resolveAttribute(R.attr.themeTextMuted, tvMuted, true)
        val inactiveColor = if (tvMuted.data != 0) tvMuted.data else ContextCompat.getColor(this, R.color.text_subtle)

        val tvPrimary = android.util.TypedValue()
        theme.resolveAttribute(R.attr.themeTextPrimary, tvPrimary, true)
        val activeTextColor = if (tvPrimary.data != 0) tvPrimary.data else android.graphics.Color.WHITE

        val navItems = listOf(
            Triple(TAB_HOME, binding.pillTabHome, Pair(binding.ivTabHome, binding.tvTabHome)),
            Triple(TAB_CHAT, binding.pillTabChat, Pair(binding.ivTabChat, binding.tvTabChat)),
            Triple(TAB_UPDATES, binding.pillTabUpdates, Pair(binding.ivTabUpdates, binding.tvTabUpdates))
        )

        navItems.forEach { (tabId, pill, views) ->
            val isSelected = tabId == tab
            val (iv, tv) = views
            tv.visibility = View.GONE
            if (isSelected) {
                // The sliding crystal lens (dockBubble) marks the selected tab; the icon pops inside it.
                pill.background = null
                pill.alpha = 1f
                pill.animate().cancel()
                com.jarvis.assistant.ui.glass.ViewSprings.pop(pill, 0.88f, 1.12f)
                iv.imageTintList = ColorStateList.valueOf(activeTextColor)
            } else {
                pill.animate().cancel()
                pill.setBackgroundResource(0)
                pill.alpha = 1f
                com.jarvis.assistant.ui.glass.ViewSprings.pop(pill, pill.scaleX, 1f, stiffness = 380f, ratio = 0.7f)
                iv.imageTintList = ColorStateList.valueOf(inactiveColor)
            }
        }

        binding.dockBubble.setTint(activeColor)
        binding.dockBubble.attachTo(
            when (tab) {
                TAB_HOME -> binding.tabHome
                TAB_CHAT -> binding.tabChat
                TAB_UPDATES -> binding.tabUpdates
                else -> null
            }
        )
        com.jarvis.assistant.ui.glass.DockPods.setActive(
            when (tab) {
                TAB_HOME -> binding.tabHome
                TAB_CHAT -> binding.tabChat
                TAB_UPDATES -> binding.tabUpdates
                else -> null
            }
        )
    }

    fun handleMicOrOrbClick() {
        if (JarvisConversationService.isSessionOn.value && JarvisConversationService.textOnlySession) {
            // A typed chat session is running with the mic closed; this explicit press turns voice on.
            if (!PermissionHelper.hasRecordAudioPermission(this)) { requestAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO); return }
            JarvisConversationService.enableVoiceCapture()
        } else if (!JarvisConversationService.isSessionOn.value) {
            checkPermissionsAndStart()
        } else if (JarvisConversationService.conversationState.value == ConversationState.SPEAKING) {
            JarvisConversationService.interruptPlayback()
        } else {
            viewModel.toggleMicMute()
        }
    }

    fun handleHoldMicOrOrb() {
        binding.tabMic.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        if (JarvisConversationService.isSessionOn.value) {
            viewModel.turnOffSession()
        } else {
            checkPermissionsAndStart()
        }
    }

    fun handleTurnOff() {
        handleHoldMicOrOrb()
    }

    fun handlePowerClick() {
        handleHoldMicOrOrb()
    }

    private fun checkPermissionsAndStart() {
        if (JarvisConversationService.isSessionOn.value && JarvisConversationService.textOnlySession && PermissionHelper.hasRecordAudioPermission(this)) {
            JarvisConversationService.enableVoiceCapture(); return
        }
        if (!PermissionHelper.hasRecordAudioPermission(this)) {
            requestAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        if (!PermissionHelper.hasNotificationPermission(this)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestNotificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }

        if (!PermissionHelper.hasBatteryOptimizationPermission(this)) {
            showBatteryPermissionDialog()
            return
        }

        viewModel.toggleSession()
    }

    /**
     * Uses a custom view instead of MaterialAlertDialogBuilder's internal m3_alert_dialog
     * layout. This avoids the reported layout_width inflation crash on affected devices/themes.
     */
    private fun showBatteryPermissionDialog() {
        if (isFinishing || isDestroyed) return

        val dialog = android.app.Dialog(this, R.style.ThemeOverlay_Jarvis_MaterialDialog)
        val dialogContext = dialog.context
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density + 0.5f).toInt()

        fun resolveColor(attribute: Int, fallback: Int): Int {
            val value = android.util.TypedValue()
            if (!dialogContext.theme.resolveAttribute(attribute, value, true)) return fallback
            if (value.resourceId != 0) {
                return try {
                    androidx.core.content.ContextCompat.getColor(dialogContext, value.resourceId)
                } catch (_: Exception) {
                    value.data
                }
            }
            return value.data
        }

        val surfaceColor = resolveColor(
            com.google.android.material.R.attr.colorSurface,
            android.graphics.Color.rgb(18, 22, 48)
        )
        val titleColor = resolveColor(R.attr.themeTextPrimary, android.graphics.Color.WHITE)
        val bodyColor = resolveColor(R.attr.themeTextSecondary, android.graphics.Color.LTGRAY)
        val accentColor = resolveColor(R.attr.themeAccent, android.graphics.Color.rgb(91, 140, 255))

        val content = android.widget.LinearLayout(dialogContext).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(surfaceColor)
                setStroke(dp(1), (accentColor and 0x00FFFFFF) or 0x44000000)
            }
        }

        content.addView(android.widget.TextView(dialogContext).apply {
            text = "Unrestricted Battery Required"
            setTextColor(titleColor)
            textSize = 21f
            typeface = android.graphics.Typeface.create(
                "sans-serif-medium",
                android.graphics.Typeface.NORMAL
            )
            includeFontPadding = false
        }, android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        content.addView(android.widget.TextView(dialogContext).apply {
            text = "Jarvis requires Unrestricted Battery access so it can stay active in the background and respond to wake words.\n\nPlease allow it or open Settings."
            setTextColor(bodyColor)
            textSize = 15f
            setLineSpacing(dp(3).toFloat(), 1f)
        }, android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(14)
            bottomMargin = dp(10)
        })

        fun addAction(label: String, action: () -> Unit) {
            val button = android.widget.Button(dialogContext).apply {
                text = label
                isAllCaps = true
                textSize = 13f
                setTextColor(accentColor)
                minHeight = dp(48)
                setPadding(dp(8), 0, dp(8), 0)
                background = android.graphics.drawable.ColorDrawable(
                    android.graphics.Color.TRANSPARENT
                )
                setOnClickListener {
                    dialog.dismiss()
                    action()
                }
            }
            content.addView(button, android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            ))
        }

        addAction("ALLOW") { PermissionHelper.requestBatteryOptimization(this) }
        addAction("OPEN SETTINGS") { selectTab(TAB_SETTINGS) }
        addAction("CANCEL") { /* Dismiss only. */ }

        dialog.setContentView(content)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnShowListener {
            dialog.window?.apply {
                setBackgroundDrawableResource(android.R.color.transparent)
                val screenWidth = resources.displayMetrics.widthPixels
                val width = minOf(dp(420), screenWidth - dp(40)).coerceAtLeast(dp(280))
                setLayout(width, android.view.WindowManager.LayoutParams.WRAP_CONTENT)
                addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.48f)
            }
        }
        if (!isFinishing && !isDestroyed) dialog.show()
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    combine(viewModel.isSessionOn, JarvisConversationService.connectionStatus) { isOn, status ->
                        isOn to status
                    }.collect { (isOn, status) ->
                        if (!isOn) {
                            autoScreenCaptureRequestedForSession = false
                            if (com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing.value) {
                                JarvisConversationService.stopScreenCapture()
                            }
                        } else if (
                            status == "LIVE" &&
                            !autoScreenCaptureRequestedForSession &&
                            !com.jarvis.assistant.vision.ScreenCaptureManager.getInstance().isSharing.value
                        ) {
                            // Launch Android's mandatory consent UI automatically once Jarvis is LIVE.
                            // The OS prompt cannot be suppressed or permanently pre-approved by an APK.
                            autoScreenCaptureRequestedForSession = true
                            Toast.makeText(
                                this@MainActivity,
                                "Allow screen capture to enable JARVIS Screen Awareness. Screen frames are sent to the active AI session for analysis.",
                                Toast.LENGTH_LONG
                            ).show()
                            screenCaptureLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
                        }
                    }
                }
                launch {
                    combine(viewModel.isMicMuted, viewModel.conversationState, viewModel.isSessionOn) { isMuted, state, isOn ->
                        Triple(isMuted, state, isOn)
                    }.collect { (isMuted, state, isOn) ->
                        val tvAccent = android.util.TypedValue()
                        theme.resolveAttribute(R.attr.themeAccent, tvAccent, true)
                        val accentColor = if (tvAccent.data != 0) tvAccent.data else ContextCompat.getColor(this@MainActivity, R.color.accent_sapphire)

                        val tvMuted = android.util.TypedValue()
                        theme.resolveAttribute(R.attr.themeTextMuted, tvMuted, true)
                        val inactiveColor = if (tvMuted.data != 0) tvMuted.data else ContextCompat.getColor(this@MainActivity, R.color.text_subtle)

                        if (!isOn) {
                            binding.ivTabMic.setImageResource(R.drawable.ic_mic_jarvis)
                            binding.ivTabMic.imageTintList = ColorStateList.valueOf(inactiveColor)
                            binding.tvTabMic.setTextColor(inactiveColor)
                            binding.pillTabMic.setBackgroundResource(R.drawable.bg_dock_mic_off)
                            binding.pillTabMic.animate().cancel()
                            binding.pillTabMic.alpha = 0.85f
                            binding.pillTabMic.scaleX = 1f
                            binding.pillTabMic.scaleY = 1f
                        } else if (isMuted) {
                            val mutedInk = com.jarvis.assistant.ui.chat.ChatThemeColors.onColor(
                                android.graphics.Color.rgb(220, 38, 38)
                            )
                            binding.ivTabMic.setImageResource(R.drawable.ic_mic_mute_jarvis)
                            binding.ivTabMic.imageTintList = ColorStateList.valueOf(mutedInk)
                            binding.tvTabMic.setTextColor(mutedInk)
                            binding.pillTabMic.setBackgroundResource(R.drawable.bg_dock_mic_muted)
                            binding.pillTabMic.animate().cancel()
                            binding.pillTabMic.alpha = 1f
                            binding.pillTabMic.scaleX = 1f
                            binding.pillTabMic.scaleY = 1f
                        } else {
                            val activeInk = com.jarvis.assistant.ui.chat.ChatThemeColors.onColor(accentColor)
                            binding.ivTabMic.setImageResource(R.drawable.ic_mic_jarvis)
                            binding.ivTabMic.imageTintList = ColorStateList.valueOf(activeInk)
                            binding.tvTabMic.setTextColor(activeInk)
                            binding.pillTabMic.background = null // the hero glass bubble behind it is the highlight
                            binding.pillTabMic.alpha = 1f
                            if (state == ConversationState.LISTENING || state == ConversationState.SPEAKING) {
                                binding.pillTabMic.animate()
                                    .scaleX(1.08f)
                                    .scaleY(1.08f)
                                    .setDuration(300)
                                    .start()
                            } else {
                                binding.pillTabMic.animate().cancel()
                                binding.pillTabMic.scaleX = 1f
                                binding.pillTabMic.scaleY = 1f
                            }
                        }
                    }
                }

                launch {
                    viewModel.eventFlow.collect { message ->
                        activeSnackbar?.dismiss()
                        activeSnackbar = Snackbar.make(binding.rootMainLayout, message, Snackbar.LENGTH_SHORT).apply {
                            setAnchorView(binding.bottomDock)
                            show()
                        }
                    }
                }
                launch {
                    com.jarvis.assistant.util.ThemeManager.themeChanges.collect {
                        if (!isFinishing && !isDestroyed) {
                            val prefs = com.jarvis.assistant.JarvisApp.instance.preferences
                            appliedThemeKey = com.jarvis.assistant.util.ThemeManager.liveThemeKey()
                            appliedCustomHex = prefs.customThemeSignature
                            appliedVisualSignature = visualSignature(prefs)
                            recreate()
                        }
                    }
                }
            }
        }
    }
}
