package com.jarvis.assistant.ui.chat

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File

/**
 * A see-through screen that opens the gallery, camera or file picker for a spoken document request and hands the
 * choice back to [VoiceDocumentIntake]. It can appear over the lock screen and wakes the display.
 */
class DocumentSourcePickerActivity : ComponentActivity() {
    private var finished = false
    private var cameraFile: File? = null

    private val gallery = registerForActivityResult(ActivityResultContracts.GetContent()) { done(it) }
    private val photoPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { done(it) }
    private val files = registerForActivityResult(ActivityResultContracts.OpenDocument()) { done(it) }
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val file = cameraFile
        done(if (saved && file != null && file.length() > 0) Uri.fromFile(file) else null)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        if (savedInstanceState != null) return
        val source = VoiceDocumentIntake.Source.of(intent.getStringExtra(EXTRA_SOURCE).orEmpty().lowercase())
            ?: runCatching { VoiceDocumentIntake.Source.valueOf(intent.getStringExtra(EXTRA_SOURCE).orEmpty()) }.getOrNull()
        try {
            when (source) {
                VoiceDocumentIntake.Source.CAMERA -> {
                    val dir = File(filesDir, "chat_attachments").also { it.mkdirs() }
                    val file = File(dir, "capture_${System.currentTimeMillis()}.jpg").also { cameraFile = it }
                    camera.launch(FileProvider.getUriForFile(this, "$packageName.artifacts", file))
                }
                VoiceDocumentIntake.Source.GALLERY ->
                    if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)) photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    else gallery.launch("image/*")
                else -> files.launch(arrayOf("*/*"))
            }
        } catch (e: Exception) {
            done(null)
        }
    }

    private fun done(uri: Uri?) {
        if (finished) return
        finished = true
        VoiceDocumentIntake.complete(uri)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        if (!finished && isFinishing) VoiceDocumentIntake.complete(null)
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SOURCE = "document_source"
    }
}
