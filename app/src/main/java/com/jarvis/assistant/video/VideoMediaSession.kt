package com.jarvis.assistant.video

import java.io.File
import java.util.Locale

/**
 * Tracks the most recently attached audio/voice recording and background image/video in ChatBox
 * so `make_video` can automatically pick up Sukant's attached media without requiring manual paths.
 */
object VideoMediaSession {

    @Volatile
    var lastAttachedVoicePath: String? = null
        private set

    @Volatile
    var lastAttachedBackgroundPath: String? = null
        private set

    @Volatile
    var lastAttachedBackgroundIsVideo: Boolean = false
        private set

    private val AUDIO_EXTS = setOf("wav", "mp3", "m4a", "aac", "ogg", "flac", "3gp", "amr", "opus")
    private val VIDEO_EXTS = setOf("mp4", "m4v", "mov", "webm", "3gp")
    private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")

    fun noteAttachment(path: String?, mimeType: String?) {
        val clean = path?.trim().orEmpty()
        if (clean.isEmpty()) return
        val file = File(clean)
        if (!file.isFile) return
        val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
        val ext = file.extension.lowercase(Locale.ROOT)

        when {
            mime.startsWith("audio/") || ext in AUDIO_EXTS -> {
                lastAttachedVoicePath = clean
            }
            mime.startsWith("video/") || ext in VIDEO_EXTS -> {
                lastAttachedBackgroundPath = clean
                lastAttachedBackgroundIsVideo = true
            }
            mime.startsWith("image/") || ext in IMAGE_EXTS -> {
                lastAttachedBackgroundPath = clean
                lastAttachedBackgroundIsVideo = false
            }
        }
    }

    fun isAudioAttachment(path: String?, mimeType: String?): Boolean {
        val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
        val ext = path?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
        return mime.startsWith("audio/") || ext in AUDIO_EXTS
    }

    fun isVideoAttachment(path: String?, mimeType: String?): Boolean {
        val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
        val ext = path?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
        return mime.startsWith("video/") || ext in VIDEO_EXTS
    }

    fun clear() {
        lastAttachedVoicePath = null
        lastAttachedBackgroundPath = null
        lastAttachedBackgroundIsVideo = false
    }
}
