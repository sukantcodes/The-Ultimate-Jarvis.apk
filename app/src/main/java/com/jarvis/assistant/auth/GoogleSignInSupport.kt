package com.jarvis.assistant.auth

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure helpers for the in-app Google account picker (Android Credential Manager).
 *
 * Google puts whatever nonce string it is given into the ID token, while Supabase hashes the raw nonce it
 * receives and compares the result, so the app sends Google the SHA-256 hex of a random value and sends
 * Supabase the raw value.
 */
object GoogleSignInSupport {
    private const val CLIENT_ID_SUFFIX = ".apps.googleusercontent.com"

    fun newRawNonce(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return bytes.toHex()
    }

    fun hashedNonce(rawNonce: String): String =
        MessageDigest.getInstance("SHA-256").digest(rawNonce.toByteArray(Charsets.UTF_8)).toHex()

    /**
     * Returns a valid "<id>.apps.googleusercontent.com" Web client ID, or "" when [value] is blank or is not
     * one. A doubled suffix (".apps.googleusercontent.com.apps.googleusercontent.com") is repaired.
     */
    fun normalizeWebClientId(value: String?): String {
        var id = value?.trim().orEmpty()
        if (id.isEmpty()) return ""
        while (id.endsWith(CLIENT_ID_SUFFIX + CLIENT_ID_SUFFIX)) id = id.removeSuffix(CLIENT_ID_SUFFIX)
        if (!id.endsWith(CLIENT_ID_SUFFIX)) return ""
        val prefix = id.removeSuffix(CLIENT_ID_SUFFIX)
        return if (prefix.isNotEmpty() && prefix.all { it.isLetterOrDigit() || it == '-' || it == '_' }) id else ""
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
