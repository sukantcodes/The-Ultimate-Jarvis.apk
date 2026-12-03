package com.jarvis.assistant.gmail

import android.accounts.Account
import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.jarvis.assistant.provider.HttpTransport
import com.jarvis.assistant.provider.ProviderRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Manages Gmail OAuth 2.0 authorization (`https://www.googleapis.com/auth/gmail.modify`) via
 * Android Google Identity `AuthorizationClient`.
 *
 * Security guarantees:
 * - Zero confidential OAuth client secrets are ever stored in or shipped with the APK.
 * - Tokens are stored exclusively inside Keystore-backed [SkillHubStorage] and never logged.
 * - Supports silent refresh, 401 token invalidation via `ClearTokenRequest`, and revocation via
 *   `RevokeAccessRequest`.
 */
class GmailAuthManager(
    context: Context,
    val storage: SkillHubStorage = SkillHubStorage(context.applicationContext),
    private val transport: HttpTransport = ProviderRuntime.transport(),
    private val apiService: GmailApiService = GmailApiService(transport),
    private val silentTokenFetcher: (suspend (accountEmail: String?) -> SilentFetchOutcome)? = null
) {
    private val appContext: Context = context.applicationContext

    sealed class InteractiveAuthOutcome {
        data class Authorized(val email: String, val accessToken: String) : InteractiveAuthOutcome()
        data class NeedsResolution(val pendingIntent: PendingIntent, val selectedAccountEmail: String?) : InteractiveAuthOutcome()
        data class Error(val message: String) : InteractiveAuthOutcome()
    }

    sealed class TokenOutcome {
        data class Available(val accessToken: String, val email: String) : TokenOutcome()
        data class Unavailable(val error: GmailError) : TokenOutcome()
    }

    sealed class SilentFetchOutcome {
        data class Token(val accessToken: String, val email: String? = null, val expiresInSec: Long = DEFAULT_TOKEN_TTL_SEC) :
            SilentFetchOutcome()
        object NeedsConsent : SilentFetchOutcome()
        data class Failed(val message: String) : SilentFetchOutcome()
    }

    fun isPlayServicesAvailable(): Boolean {
        val code = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(appContext)
        return code == ConnectionResult.SUCCESS
    }

    /** Creates an Android system Google Account picker intent constrained to `com.google` accounts. */
    fun createGoogleAccountPickerIntent(preferredEmail: String? = null): Intent {
        val initialAccount = preferredEmail?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { Account(it, GOOGLE_ACCOUNT_TYPE) }
        return android.accounts.AccountManager.newChooseAccountIntent(
            initialAccount,
            null,
            arrayOf(GOOGLE_ACCOUNT_TYPE),
            null,
            null,
            null,
            null
        )
    }

    suspend fun startAuthorization(selectedAccountEmail: String?): InteractiveAuthOutcome =
        withContext(Dispatchers.IO) {
            if (!isPlayServicesAvailable()) {
                val msg = "Google Play Services is unavailable or outdated on this device."
                storage.markGmailError(GmailConnectionStatus.ERROR, msg)
                return@withContext InteractiveAuthOutcome.Error(msg)
            }
            val cleanEmail = selectedAccountEmail?.trim()?.takeIf { it.isNotEmpty() }
                ?: storage.getConnectedGmailEmail().takeIf { it.isNotEmpty() }

            val requestBuilder = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(SkillHubCatalog.GMAIL_SCOPE)))
            if (cleanEmail != null) {
                requestBuilder.setAccount(Account(cleanEmail, GOOGLE_ACCOUNT_TYPE))
            }
            val request = requestBuilder.build()

            try {
                val authResult = Identity.getAuthorizationClient(appContext).authorize(request).awaitCancellable()
                if (authResult.hasResolution()) {
                    val pi = authResult.pendingIntent
                    if (pi != null) {
                        if (cleanEmail != null) storage.setConnectedGmailEmail(cleanEmail)
                        return@withContext InteractiveAuthOutcome.NeedsResolution(pi, cleanEmail)
                    }
                    val msg = "Google authorization requires user consent, but no consent dialog was returned."
                    storage.markGmailError(GmailConnectionStatus.ERROR, msg)
                    return@withContext InteractiveAuthOutcome.Error(msg)
                }
                completeAuthorizedResult(authResult, cleanEmail)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val msg = mapPlayServicesFailure(t)
                storage.markGmailError(GmailConnectionStatus.ERROR, msg)
                InteractiveAuthOutcome.Error(msg)
            }
        }

    suspend fun handleAuthorizationIntentResult(
        resultCode: Int,
        data: Intent?,
        selectedAccountEmail: String? = null
    ): InteractiveAuthOutcome = withContext(Dispatchers.IO) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return@withContext InteractiveAuthOutcome.Error("Gmail authorization was cancelled.")
        }
        try {
            val authResult = Identity.getAuthorizationClient(appContext).getAuthorizationResultFromIntent(data)
            val fallbackEmail = selectedAccountEmail?.trim()?.takeIf { it.isNotEmpty() }
                ?: storage.getConnectedGmailEmail().takeIf { it.isNotEmpty() }
            completeAuthorizedResult(authResult, fallbackEmail)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val msg = mapPlayServicesFailure(t)
            storage.markGmailError(GmailConnectionStatus.REAUTH_REQUIRED, msg)
            InteractiveAuthOutcome.Error(msg)
        }
    }

    private suspend fun completeAuthorizedResult(
        authResult: AuthorizationResult,
        fallbackEmail: String?
    ): InteractiveAuthOutcome {
        val token = authResult.accessToken?.trim().orEmpty()
        if (token.isEmpty()) {
            val msg = "Google Identity did not return an OAuth access token. Verify Android OAuth Client ID and SHA-1 in Google Cloud Console (see GMAIL_SETUP.md)."
            storage.markGmailError(GmailConnectionStatus.ERROR, msg)
            return InteractiveAuthOutcome.Error(msg)
        }

        // Confirm the active mailbox directly via Gmail API profile endpoint.
        val profileRes = apiService.getProfile(token)
        val verifiedEmail = profileRes.getOrNull()?.emailAddress?.trim().orEmpty()
            .ifEmpty {
                authResult.toGoogleSignInAccount()?.email?.trim().orEmpty()
            }
            .ifEmpty { fallbackEmail.orEmpty() }

        if (profileRes.isFailure) {
            val err = (profileRes.exceptionOrNull() as? GmailOperationException)?.error
                ?: GmailErrorHandler.fromThrowable(profileRes.exceptionOrNull()!!)
            storage.markGmailError(GmailConnectionStatus.ERROR, err.userMessage)
            return InteractiveAuthOutcome.Error(err.userMessage)
        }

        val expiryMs = System.currentTimeMillis() + (DEFAULT_TOKEN_TTL_SEC * 1_000L)
        val saved = storage.saveGmailToken(verifiedEmail, token, expiryMs)
        if (!saved) {
            val msg = "Could not store Gmail token securely in Android Keystore."
            storage.markGmailError(GmailConnectionStatus.ERROR, msg)
            return InteractiveAuthOutcome.Error(msg)
        }
        return InteractiveAuthOutcome.Authorized(
            email = verifiedEmail.ifBlank { "Authorized Gmail Account" },
            accessToken = token
        )
    }

    /**
     * Returns an active Gmail OAuth access token, refreshing silently via Play Services if expired
     * or invalidated. Never opens interactive consent UI from background workers.
     */
    suspend fun ensureValidAccessToken(forceRefresh: Boolean = false): TokenOutcome =
        withContext(Dispatchers.IO) {
            val status = storage.getGmailStatus()
            if (status == GmailConnectionStatus.DISCONNECTED) {
                return@withContext TokenOutcome.Unavailable(GmailError.NotConnected())
            }
            val currentToken = storage.getGmailAccessToken()
            if (!forceRefresh && currentToken != null && !storage.isGmailTokenExpired()) {
                return@withContext TokenOutcome.Available(currentToken, storage.getConnectedGmailEmail())
            }
            if (forceRefresh && currentToken != null) {
                clearCachedTokenQuietly(currentToken)
                storage.clearGmailTokenOnly()
            }

            val email = storage.getConnectedGmailEmail().takeIf { it.isNotEmpty() }
            val outcome = if (silentTokenFetcher != null) {
                silentTokenFetcher.invoke(email)
            } else {
                fetchSilentlyFromGoogleIdentity(email)
            }

            when (outcome) {
                is SilentFetchOutcome.Token -> {
                    val clean = outcome.accessToken.trim()
                    if (clean.isEmpty()) {
                        val err = GmailError.Unauthorized("Empty OAuth token returned during refresh.")
                        storage.markGmailError(GmailConnectionStatus.REAUTH_REQUIRED, err.userMessage)
                        return@withContext TokenOutcome.Unavailable(err)
                    }
                    val resolvedEmail = outcome.email?.trim()?.takeIf { it.isNotEmpty() } ?: email.orEmpty()
                    val expiryMs = System.currentTimeMillis() + (outcome.expiresInSec.coerceAtLeast(300L) * 1_000L)
                    storage.saveGmailToken(resolvedEmail, clean, expiryMs)
                    TokenOutcome.Available(clean, resolvedEmail)
                }
                SilentFetchOutcome.NeedsConsent -> {
                    storage.clearGmailTokenOnly()
                    val err = GmailError.Unauthorized(
                        "Gmail authorization needs to be refreshed interactively. Open API & Email Skill Hub and tap Re-authorize."
                    )
                    storage.markGmailError(GmailConnectionStatus.REAUTH_REQUIRED, err.userMessage)
                    TokenOutcome.Unavailable(err)
                }
                is SilentFetchOutcome.Failed -> {
                    val err = GmailError.Unauthorized(outcome.message)
                    storage.markGmailError(GmailConnectionStatus.REAUTH_REQUIRED, err.userMessage)
                    TokenOutcome.Unavailable(err)
                }
            }
        }

    private suspend fun fetchSilentlyFromGoogleIdentity(email: String?): SilentFetchOutcome {
        if (!isPlayServicesAvailable()) {
            return SilentFetchOutcome.Failed("Google Play Services unavailable for token refresh.")
        }
        val builder = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(SkillHubCatalog.GMAIL_SCOPE)))
        if (!email.isNullOrBlank()) {
            builder.setAccount(Account(email, GOOGLE_ACCOUNT_TYPE))
        }
        return try {
            val result = Identity.getAuthorizationClient(appContext).authorize(builder.build()).awaitCancellable()
            if (result.hasResolution()) {
                SilentFetchOutcome.NeedsConsent
            } else {
                val token = result.accessToken?.trim().orEmpty()
                if (token.isEmpty()) {
                    SilentFetchOutcome.NeedsConsent
                } else {
                    val resolvedEmail = result.toGoogleSignInAccount()?.email?.trim()
                    SilentFetchOutcome.Token(token, resolvedEmail, DEFAULT_TOKEN_TTL_SEC)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            SilentFetchOutcome.Failed(mapPlayServicesFailure(t))
        }
    }

    suspend fun clearCachedTokenQuietly(token: String) {
        val clean = token.trim()
        if (clean.isEmpty()) return
        try {
            val req = ClearTokenRequest.builder().setToken(clean).build()
            Identity.getAuthorizationClient(appContext).clearToken(req).awaitCancellable()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    suspend fun disconnectAndRevoke(): Result<Unit> = withContext(Dispatchers.IO) {
        val email = storage.getConnectedGmailEmail()
        val token = storage.getGmailAccessToken()
        try {
            if (!token.isNullOrBlank()) {
                clearCachedTokenQuietly(token)
            }
            if (email.isNotBlank() && isPlayServicesAvailable()) {
                val revokeReq = RevokeAccessRequest.builder()
                    .setAccount(Account(email, GOOGLE_ACCOUNT_TYPE))
                    .setScopes(listOf(Scope(SkillHubCatalog.GMAIL_SCOPE)))
                    .build()
                runCatching {
                    Identity.getAuthorizationClient(appContext).revokeAccess(revokeReq).awaitCancellable()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        } finally {
            storage.disconnectGmail()
        }
        Result.success(Unit)
    }

    private fun mapPlayServicesFailure(t: Throwable): String {
        val msg = t.message.orEmpty()
        return when {
            msg.contains("DEVELOPER_ERROR", ignoreCase = true) || msg.contains("10:") ->
                "Google OAuth configuration mismatch (DEVELOPER_ERROR / 10). Check package name & app signing SHA-1 in Google Cloud Console (see GMAIL_SETUP.md)."
            msg.contains("NETWORK_ERROR", ignoreCase = true) || msg.contains("7:") ->
                "Network error communicating with Google Identity Services. Check internet connection."
            msg.contains("SIGN_IN_REQUIRED", ignoreCase = true) ->
                "Google account sign-in or Gmail consent is required."
            else -> "Google authorization failed: ${msg.ifBlank { t.javaClass.simpleName }.take(180)}"
        }
    }

    private suspend fun <T> Task<T>.awaitCancellable(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { res ->
            if (cont.isActive) cont.resume(res)
        }
        addOnFailureListener { ex ->
            if (cont.isActive) cont.resumeWithException(ex)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }

    companion object {
        private const val GOOGLE_ACCOUNT_TYPE = "com.google"
        private const val DEFAULT_TOKEN_TTL_SEC = 3300L
    }
}
