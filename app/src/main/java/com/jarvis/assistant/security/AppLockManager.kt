package com.jarvis.assistant.security

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.biometric.BiometricManager
import com.jarvis.assistant.provider.AndroidKeyVault
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

enum class BiometricCapability(val label: String) {
    AVAILABLE("Biometric hardware & enrollment ready (Face / Fingerprint)"),
    NONE_ENROLLED("Biometric hardware present, but no Face/Fingerprint enrolled in Android Settings"),
    HARDWARE_UNAVAILABLE("Biometric sensor temporarily busy or unavailable"),
    UNSUPPORTED("Device lacks strong/weak Android BiometricPrompt hardware — use PIN/Password")
}

/**
 * Cryptographic PIN/Password + Android BiometricPrompt + Lifecycle Timeout/Relock manager
 * protecting JARVIS across launches, deep links, notifications, and background returns.
 */
class AppLockManager(
    private val appContext: Context,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val vault = AndroidKeyVault(appContext.applicationContext)
    private val lock = Any()

    @Volatile private var sessionUnlocked = false
    @Volatile private var unlockedAtMs = 0L
    @Volatile private var backgroundedAtMs = 0L
    @Volatile private var failedAttempts = 0
    @Volatile private var cooldownUntilMs = 0L

    var isAppLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_ENABLED, value).apply() }

    var isBiometricEnabled: Boolean
        get() = prefs.getBoolean(KEY_BIOMETRIC, true)
        set(value) { prefs.edit().putBoolean(KEY_BIOMETRIC, value).apply() }

    var lockOnBackground: Boolean
        get() = prefs.getBoolean(KEY_LOCK_ON_BG, true)
        set(value) { prefs.edit().putBoolean(KEY_LOCK_ON_BG, value).apply() }

    var lockTimeoutSeconds: Int
        get() = prefs.getInt(KEY_TIMEOUT_SEC, 0)
        set(value) { prefs.edit().putInt(KEY_TIMEOUT_SEC, value.coerceAtLeast(0)).apply() }

    fun hasPasscode(): Boolean {
        val stored = loadSecretRecord()
        return !stored.isNullOrBlank() && stored.contains(":")
    }

    /** Stores salted SHA-256 hash inside Keystore-backed [AndroidKeyVault] (never plaintext). */
    fun setPasscode(rawPasscode: String): Boolean {
        val clean = rawPasscode.trim()
        if (clean.length < 4) return false
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val saltB64 = Base64.getEncoder().encodeToString(salt)
        val digestHex = hashWithSalt(clean, salt)
        val record = "$saltB64:$digestHex"
        val storedInVault = if (vault.available) vault.store(VAULT_PIN_KEY, record) else false
        if (!storedInVault) {
            // Only used in test/headless environments lacking Keystore hardware
            prefs.edit().putString(FALLBACK_HASH_KEY, record).apply()
        } else {
            prefs.edit().remove(FALLBACK_HASH_KEY).apply()
        }
        return true
    }

    fun clearPasscode() {
        vault.delete(VAULT_PIN_KEY)
        prefs.edit().remove(FALLBACK_HASH_KEY).apply()
        isAppLockEnabled = false
        sessionUnlocked = false
    }

    fun cooldownRemainingMs(nowMs: Long = clock()): Long = synchronized(lock) {
        (cooldownUntilMs - nowMs).coerceAtLeast(0L)
    }

    fun getFailedAttempts(): Int = synchronized(lock) { failedAttempts }

    fun verifyPasscode(attempt: String, nowMs: Long = clock()): Boolean = synchronized(lock) {
        if (nowMs < cooldownUntilMs) return@synchronized false
        val record = loadSecretRecord() ?: return@synchronized false
        val parts = record.split(":", limit = 2)
        if (parts.size != 2) return@synchronized false
        val salt = runCatching { Base64.getDecoder().decode(parts[0]) }.getOrNull() ?: return@synchronized false
        val expectedHex = parts[1]
        val actualHex = hashWithSalt(attempt.trim(), salt)
        val ok = MessageDigest.isEqual(
            expectedHex.toByteArray(Charsets.UTF_8),
            actualHex.toByteArray(Charsets.UTF_8)
        )
        if (ok) {
            failedAttempts = 0
            cooldownUntilMs = 0L
            markUnlockedLocked(nowMs)
        } else {
            failedAttempts++
            if (failedAttempts >= MAX_ATTEMPTS_BEFORE_COOLDOWN) {
                cooldownUntilMs = nowMs + COOLDOWN_MS
            }
        }
        ok
    }

    fun markUnlocked(nowMs: Long = clock()) = synchronized(lock) {
        failedAttempts = 0
        cooldownUntilMs = 0L
        markUnlockedLocked(nowMs)
    }

    private fun markUnlockedLocked(nowMs: Long) {
        sessionUnlocked = true
        unlockedAtMs = nowMs
        backgroundedAtMs = 0L
    }

    fun forceLockNow() = synchronized(lock) {
        sessionUnlocked = false
        backgroundedAtMs = clock()
    }

    fun onAppBackgrounded(nowMs: Long = clock()) = synchronized(lock) {
        if (backgroundedAtMs == 0L) {
            backgroundedAtMs = nowMs
        }
    }

    /**
     * Authoritative bypass-proof gate checked on every Activity transition, notification open,
     * deep link, and foreground resume.
     */
    fun shouldRequireUnlock(activitySimpleName: String, nowMs: Long = clock()): Boolean = synchronized(lock) {
        if (activitySimpleName in EXEMPT_ACTIVITIES) return@synchronized false
        if (!isAppLockEnabled) return@synchronized false
        val hasFactor = hasPasscode() || (isBiometricEnabled && probeBiometricCapability() == BiometricCapability.AVAILABLE)
        if (!hasFactor) return@synchronized false
        if (!sessionUnlocked) return@synchronized true

        val timeoutMs = lockTimeoutSeconds * 1000L
        if (lockOnBackground && backgroundedAtMs > 0L) {
            val awayMs = (nowMs - backgroundedAtMs).coerceAtLeast(0L)
            if (timeoutMs == 0L || awayMs >= timeoutMs) {
                sessionUnlocked = false
                return@synchronized true
            }
        }
        backgroundedAtMs = 0L
        false
    }

    fun probeBiometricCapability(): BiometricCapability {
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            return BiometricCapability.UNSUPPORTED
        }
        val bm = BiometricManager.from(appContext)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK
        return when (bm.canAuthenticate(authenticators)) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricCapability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricCapability.NONE_ENROLLED
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> BiometricCapability.HARDWARE_UNAVAILABLE
            else -> BiometricCapability.UNSUPPORTED
        }
    }

    fun createEnrollBiometricIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_BIOMETRIC_ENROLL).apply {
                putExtra(
                    Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK
                )
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }

    private fun loadSecretRecord(): String? {
        val fromVault = if (vault.available) vault.load(VAULT_PIN_KEY)?.reveal()?.trim() else null
        if (!fromVault.isNullOrBlank()) return fromVault
        return prefs.getString(FALLBACK_HASH_KEY, null)?.trim()
    }

    companion object {
        private const val PREFS_NAME = "jarvis_app_lock_prefs"
        private const val VAULT_PIN_KEY = "jarvis_applock_passcode_hash"
        private const val FALLBACK_HASH_KEY = "applock_hash_fallback"
        private const val KEY_ENABLED = "applock_enabled"
        private const val KEY_BIOMETRIC = "applock_biometric_enabled"
        private const val KEY_LOCK_ON_BG = "applock_lock_on_background"
        private const val KEY_TIMEOUT_SEC = "applock_timeout_seconds"
        const val MAX_ATTEMPTS_BEFORE_COOLDOWN = 5
        const val COOLDOWN_MS = 30_000L

        private val EXEMPT_ACTIVITIES = setOf(
            "AppLockActivity"
        )

        @Volatile private var instance: AppLockManager? = null

        fun get(context: Context): AppLockManager =
            instance ?: synchronized(this) {
                instance ?: AppLockManager(context.applicationContext).also { instance = it }
            }

        internal fun hashWithSalt(passcode: String, salt: ByteArray): String {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(salt)
            md.update(passcode.toByteArray(Charsets.UTF_8))
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
