package com.jarvis.assistant.artifacts

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * Dedicated FileProvider for Jarvis generated reports, universal file artifacts,
 * and workspace deliverables (`${applicationId}.artifacts`).
 */
class JarvisFileProvider : FileProvider() {
    companion object {
        fun authority(context: Context): String = "${context.packageName}.artifacts"

        fun uriForFile(context: Context, file: File): Uri =
            getUriForFile(context, authority(context), file)
    }
}
