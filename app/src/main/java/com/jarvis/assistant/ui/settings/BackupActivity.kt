package com.jarvis.assistant.ui.settings

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.backup.JarvisBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Export all data to one password-protected file, and import it again after a reinstall. */
class BackupActivity : AppCompatActivity() {
    private lateinit var exportButton: Button
    private lateinit var importButton: Button
    private lateinit var progress: ProgressBar
    private var password = CharArray(0)

    companion object { const val EXTRA_IMPORT_ONLY = "import_only" }

    private val createFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) export(uri)
    }
    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) askPassword(confirm = false) { restore(uri) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Backup & restore"
        val pad = (20 * resources.displayMetrics.density).toInt()
        fun text(value: String) = TextView(this).apply { text = value; textSize = 15f; setPadding(0, 0, 0, pad) }
        fun button(value: String, action: () -> Unit) = Button(this).apply {
            text = value; isAllCaps = false; setOnClickListener { action() }
        }
        exportButton = button("Export all data") {
            askPassword(confirm = true) { createFile.launch("jarvis-backup-${java.time.LocalDate.now()}.jarvis") }
        }
        importButton = button("Import a backup") { openFile.launch(arrayOf("*/*")) }
        progress = ProgressBar(this).apply { visibility = android.view.View.GONE }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 3, pad, pad)
            addView(text("Backup & restore").apply { textSize = 24f })
            addView(text("Export saves your chats, memories, settings, files, API keys and sign-ins into one file protected by your password. Save it outside the app, for example in Downloads or Drive.\n\nIf you forget the password, the file cannot be opened."))
            // From the sign-in screen nobody is signed in, so only importing is offered.
            if (!intent.getBooleanExtra(EXTRA_IMPORT_ONLY, false)) addView(exportButton)
            addView(importButton)
            addView(progress)
            addView(text("\nAfter importing, allow Android permissions again (notifications, microphone, accessibility, Termux) and link your other devices again."))
        }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(column) })
        JarvisBackup.consumeResult(this)?.let { message(it) }
    }

    private fun askPassword(confirm: Boolean, then: () -> Unit) {
        fun field(label: String) = EditText(this).apply {
            hint = label
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val first = field(if (confirm) "New password (8 or more characters)" else "Backup password")
        val second = field("Type it again")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(first)
            if (confirm) addView(second)
        }
        AlertDialog.Builder(this).setTitle("Password").setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ ->
                val value = first.text.toString()
                when {
                    confirm && value.length < 8 -> message("Use at least 8 characters.")
                    confirm && value != second.text.toString() -> message("The passwords do not match.")
                    else -> { password = value.toCharArray(); then() }
                }
            }.show()
    }

    private fun export(uri: Uri) {
        // The screen may be recreated while the file picker is open, which loses the password.
        if (password.isEmpty()) return message("Please tap Export again.")
        work({ JarvisBackup.export(applicationContext, uri, password) }) { skipped ->
            message(
                if (skipped.isEmpty()) "Backup saved. Check that the file is there before you uninstall."
                else "Backup saved, but these could not be read and are NOT in it:\n${skipped.joinToString("\n")}"
            )
        }
    }

    private fun restore(uri: Uri) {
        work({ JarvisBackup.stage(applicationContext, uri, password) }) {
            AlertDialog.Builder(this).setTitle("Ready to restore").setCancelable(false)
                .setMessage("This replaces all data in this app. Jarvis will close; open it again to finish.")
                .setNegativeButton("Cancel") { _, _ -> JarvisBackup.discardRestore(this) }
                .setPositiveButton("Restore and close") { _, _ ->
                    JarvisBackup.confirmRestore(this)
                    finishAffinity()
                    android.os.Process.killProcess(android.os.Process.myPid())
                }.show()
        }
    }

    private fun <T> work(job: () -> T, done: (T) -> Unit) {
        busy(true)
        lifecycleScope.launch {
            val result = withContext(NonCancellable + Dispatchers.IO) { runCatching(job) }
            busy(false)
            result.onSuccess(done).onFailure { message("Failed, do not rely on this file: ${it.message ?: it.javaClass.simpleName}") }
        }
    }

    private fun busy(on: Boolean) {
        exportButton.isEnabled = !on
        importButton.isEnabled = !on
        progress.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun message(value: String) {
        AlertDialog.Builder(this).setMessage(value).setPositiveButton("OK", null).show()
    }
}
