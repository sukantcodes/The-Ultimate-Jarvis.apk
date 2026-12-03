package com.jarvis.assistant.auth

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.R
import kotlinx.coroutines.CancellationException

/**
 * Shows Google's own account picker inside the app (a bottom sheet over JARVIS), so the user picks an account
 * already on the phone instead of being sent to a browser. The ID token it returns is exchanged with Supabase.
 */
internal object GoogleNativeSignIn {

    sealed class Outcome {
        data class Token(val idToken: String, val rawNonce: String) : Outcome()
        object Cancelled : Outcome()
        /** The picker could not run (not set up in Google Cloud, no Play services, ...). The caller falls back to the browser. */
        data class Unavailable(val reason: String) : Outcome()
    }

    /** The Web client ID Supabase's Google provider uses, or "" when none is configured. */
    fun webClientId(context: Context): String =
        GoogleSignInSupport.normalizeWebClientId(BuildConfig.GOOGLE_WEB_CLIENT_ID)
            .ifBlank { GoogleSignInSupport.normalizeWebClientId(context.getString(R.string.google_web_client_id)) }

    suspend fun requestIdToken(activity: Activity, webClientId: String): Outcome {
        val rawNonce = GoogleSignInSupport.newRawNonce()
        val option = GetSignInWithGoogleOption.Builder(webClientId)
            .setNonce(GoogleSignInSupport.hashedNonce(rawNonce))
            .build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        return try {
            val credential = CredentialManager.create(activity).getCredential(activity, request).credential
            if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                Outcome.Token(GoogleIdTokenCredential.createFrom(credential.data).idToken, rawNonce)
            } else {
                Outcome.Unavailable("unexpected_credential")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: GetCredentialCancellationException) {
            Outcome.Cancelled
        } catch (e: GetCredentialException) {
            Outcome.Unavailable(e.type)
        } catch (_: GoogleIdTokenParsingException) {
            Outcome.Unavailable("token_parsing")
        } catch (_: Exception) {
            Outcome.Unavailable("error")
        }
    }
}
