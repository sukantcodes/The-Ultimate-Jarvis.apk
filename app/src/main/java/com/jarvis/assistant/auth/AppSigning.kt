package com.jarvis.assistant.auth

import android.content.Context
import android.content.pm.PackageManager
import java.security.MessageDigest

/** Reads this installed app's own signing certificate, the SHA-1 that Google Cloud needs for the Android OAuth client. */
object AppSigning {
    fun sha1(context: Context): String? = try {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val signer = info.signingInfo?.apkContentsSigners?.firstOrNull()
        signer?.let {
            MessageDigest.getInstance("SHA-1").digest(it.toByteArray())
                .joinToString(":") { b -> "%02X".format(b) }
        }
    } catch (_: Exception) {
        null
    }
}
