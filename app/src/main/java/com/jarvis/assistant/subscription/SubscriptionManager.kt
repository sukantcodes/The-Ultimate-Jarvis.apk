package com.jarvis.assistant.subscription

import android.content.Context
import android.os.Build
import android.os.SystemClock
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.owner.DeviceTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Single app-wide source of truth for JARVIS Pro entitlement state on Android.
 *
 * Guarantees:
 * - Every basic feature remains Free forever (`SubscriptionPolicy.ALWAYS_FREE_FEATURES`).
 * - Signing in proves identity only — never grants Pro unless verified by the server.
 * - Immediately clears cached Pro state when switching accounts or signing out.
 * - Fails safely offline: already-verified active Pro accounts keep access for the 72h grace window.
 */
object SubscriptionManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val client = SubscriptionClient()

    @Volatile private var appContext: Context? = null
    @Volatile private var store: EntitlementStore? = null
    @Volatile private var activeUserId: String? = null
    @Volatile private var lastRefreshEpochMs: Long = 0L

    private val _entitlement = MutableStateFlow(EntitlementSnapshot())
    val entitlement: StateFlow<EntitlementSnapshot> = _entitlement.asStateFlow()

    private val _dashboard = MutableStateFlow<ProDashboardData?>(null)
    val dashboard: StateFlow<ProDashboardData?> = _dashboard.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    fun init(context: Context) {
        if (appContext != null) return
        val ctx = context.applicationContext
        appContext = ctx
        store = EntitlementStore(ctx)
        AuthManager.init(ctx)
        syncUserFromAuth(AuthManager.session.value?.userId)

        scope.launch {
            AuthManager.session.collect { session ->
                val changed = syncUserFromAuth(session?.userId)
                if (session != null && changed) {
                    refresh(force = true)
                }
            }
        }
    }

    private fun syncUserFromAuth(userId: String?): Boolean {
        val normalized = userId?.takeIf { it.isNotBlank() }
        if (normalized == activeUserId) return false
        activeUserId = normalized
        lastRefreshEpochMs = 0L
        _dashboard.value = null
        if (normalized == null) {
            store?.clear()
            _entitlement.value = EntitlementSnapshot()
        } else {
            val cached = store?.load(normalized)
            _entitlement.value = if (cached != null) {
                SubscriptionPolicy.evaluateSnapshot(cached, System.currentTimeMillis(), SystemClock.elapsedRealtime())
            } else {
                EntitlementSnapshot(userId = normalized)
            }
        }
        return true
    }

    fun isProActive(): Boolean {
        val evaluated = SubscriptionPolicy.evaluateSnapshot(
            _entitlement.value,
            System.currentTimeMillis(),
            SystemClock.elapsedRealtime()
        )
        return evaluated.isProActive
    }

    fun hasFeature(featureKey: String): Boolean {
        val evaluated = SubscriptionPolicy.evaluateSnapshot(
            _entitlement.value,
            System.currentTimeMillis(),
            SystemClock.elapsedRealtime()
        )
        return SubscriptionPolicy.hasFeature(evaluated, featureKey)
    }

    fun preferences(): ProUserPreferences = store?.loadPreferences() ?: ProUserPreferences()

    fun updatePreferences(prefs: ProUserPreferences) {
        store?.savePreferences(prefs)
    }

    fun canShowNudge(featureKey: String): Boolean {
        if (isProActive()) return false
        val last = store?.lastNudgeEpochMs(featureKey) ?: 0L
        return System.currentTimeMillis() - last >= 24L * 3_600_000L
    }

    fun markNudgeShown(featureKey: String) {
        store?.markNudgeShown(featureKey)
    }

    suspend fun refresh(force: Boolean = false): SubscriptionResult<ProDashboardData> = refreshMutex.withLock {
        val ctx = appContext ?: return@withLock SubscriptionResult.Failure("not_ready", "Subscription manager not initialized.")
        AuthManager.init(ctx)
        val user = AuthManager.session.value
        if (user == null) {
            syncUserFromAuth(null)
            return@withLock SubscriptionResult.Failure("signed_out", "Sign in to check your JARVIS Pro status.")
        }
        syncUserFromAuth(user.userId)
        val now = System.currentTimeMillis()
        if (!force && lastRefreshEpochMs > 0L && now - lastRefreshEpochMs < 60_000L) {
            _dashboard.value?.let { return@withLock SubscriptionResult.Success(it) }
        }
        val token = when (val auth = AuthManager.validAccessToken()) {
            is AuthResult.Success -> auth.value
            is AuthResult.Failure -> return@withLock SubscriptionResult.Failure("auth", auth.message)
        }
        _loading.value = true
        try {
            when (val res = client.fetchStatus(token)) {
                is SubscriptionResult.Success -> {
                    val data = res.value
                    lastRefreshEpochMs = System.currentTimeMillis()
                    store?.save(data.entitlement)
                    _entitlement.value = data.entitlement
                    _dashboard.value = data
                    // Register this device seat in the background (non-blocking)
                    scope.launch {
                        runCatching {
                            val installId = DeviceTelemetry.getOrCreateInstallId(ctx)
                            if (installId.isNotBlank()) {
                                client.registerDevice(token, installId, Build.MODEL ?: "Android", BuildConfig.VERSION_NAME)
                            }
                        }
                    }
                    res
                }
                is SubscriptionResult.Failure -> {
                    val cached = store?.load(user.userId)
                    if (cached != null) {
                        val eval = SubscriptionPolicy.evaluateSnapshot(
                            cached.copy(degradedOffline = true),
                            System.currentTimeMillis(),
                            SystemClock.elapsedRealtime()
                        )
                        _entitlement.value = eval
                    }
                    res
                }
            }
        } finally {
            _loading.value = false
        }
    }

    suspend fun startTrial(): SubscriptionResult<EntitlementSnapshot> {
        val token = when (val auth = AuthManager.validAccessToken()) {
            is AuthResult.Success -> auth.value
            is AuthResult.Failure -> return SubscriptionResult.Failure("auth", "Please sign in first.")
        }
        val installId = appContext?.let { runCatching { DeviceTelemetry.getOrCreateInstallId(it) }.getOrDefault("") }.orEmpty()
        val res = client.startTrial(token, installId)
        if (res is SubscriptionResult.Success) {
            store?.save(res.value)
            _entitlement.value = res.value
            refresh(force = true)
        }
        return res
    }

    suspend fun redeemKey(rawKey: String): SubscriptionResult<EntitlementSnapshot> {
        val normalized = SubscriptionPolicy.normalizeActivationKey(rawKey)
            ?: return SubscriptionResult.Failure(
                "invalid_key_format",
                "Enter a valid key formatted as JRV-PRO-XXXX-XXXX-XXXX."
            )
        val token = when (val auth = AuthManager.validAccessToken()) {
            is AuthResult.Success -> auth.value
            is AuthResult.Failure -> return SubscriptionResult.Failure("auth", "Please sign in first.")
        }
        val installId = appContext?.let { runCatching { DeviceTelemetry.getOrCreateInstallId(it) }.getOrDefault("") }.orEmpty()
        val res = client.redeemKey(token, normalized, installId)
        if (res is SubscriptionResult.Success) {
            store?.save(res.value)
            _entitlement.value = res.value
            refresh(force = true)
        }
        return res
    }

    suspend fun redeemPromo(code: String): SubscriptionResult<EntitlementSnapshot> {
        val token = when (val auth = AuthManager.validAccessToken()) {
            is AuthResult.Success -> auth.value
            is AuthResult.Failure -> return SubscriptionResult.Failure("auth", "Please sign in first.")
        }
        val res = client.redeemPromo(token, code)
        if (res is SubscriptionResult.Success) {
            store?.save(res.value)
            _entitlement.value = res.value
            refresh(force = true)
        }
        return res
    }

    /** Website URL derived from the configured HTTPS endpoint, or empty when none is configured. */
    fun websiteUrl(path: String = ""): String {
        val base = BuildConfig.VERIFICATION_ENDPOINT
            .takeIf { it.startsWith("https://") }
            ?.substringBefore("/api")
            ?.trimEnd('/')
            ?: return ""
        return if (path.isBlank()) base else "$base/${path.trimStart('/')}"
    }
}
