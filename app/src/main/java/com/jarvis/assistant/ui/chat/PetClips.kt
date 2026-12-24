package com.jarvis.assistant.ui.chat

import android.content.Context
import android.media.MediaPlayer
import com.jarvis.assistant.R
import com.jarvis.assistant.util.RemoteFiles
import java.io.FileInputStream

/**
 * Where a pet clip comes from. The default (red) idle pet ships in the APK; every other clip is downloaded,
 * and the bundled pet plays in its place until it arrives.
 */
object PetClips {
    const val IDLE_LIGHT = "jolly_idle_red"
    const val IDLE_DARK = "jolly_idle_red_dark"

    fun isBundled(clip: String): Boolean = clip == IDLE_LIGHT || clip == IDLE_DARK

    fun remotePath(clip: String): String = "pet/$clip.mp4"

    fun setSource(context: Context, player: MediaPlayer, clip: String) {
        if (!isBundled(clip)) {
            val file = RemoteFiles.file(context, remotePath(clip))
            if (file != null) {
                FileInputStream(file).use { player.setDataSource(it.fd) }
                return
            }
            RemoteFiles.fetchMissing(context)
        }
        val res = if (clip.endsWith("_dark")) R.raw.jolly_idle_red_dark else R.raw.jolly_idle_red
        context.resources.openRawResourceFd(res).use {
            player.setDataSource(it.fileDescriptor, it.startOffset, it.length)
        }
    }
}
