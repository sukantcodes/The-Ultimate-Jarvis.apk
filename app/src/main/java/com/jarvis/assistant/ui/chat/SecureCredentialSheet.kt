package com.jarvis.assistant.ui.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.jarvis.assistant.R
import com.jarvis.assistant.provider.SecureBackend

/**
 * "Secure credentials store": the one place a key or token is typed, instead of the chat.
 * Muse-style bottom sheet: lock badge, title, plain disclaimer, a host field and a key field, a
 * big Add pill (enabled only when both are filled) and Cancel. The value goes straight into the
 * encrypted store and is never logged, shown again or sent to the chat.
 */
object SecureCredentialSheet {

    /** Where a saved connector key lives in the encrypted store. */
    fun storageKey(name: String, host: String): String =
        "connector_" + (name.ifBlank { host }).trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')

    /** Whether a key is already stored for this connector. */
    fun isSaved(context: Context, name: String, host: String): Boolean = try {
        !SecureBackend.store(context.applicationContext)?.get(storageKey(name, host)).isNullOrBlank()
    } catch (_: Throwable) {
        false
    }

    /** Opens the sheet. [onSaved] runs after the key is safely stored. */
    fun show(context: Context, name: String, host: String, onSaved: () -> Unit) {
        val activity = unwrap(context) ?: return
        val ui = activity as Context
        val d = ui.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()

        val primary = ChatThemeColors.textPrimary(ui)
        val secondary = ChatThemeColors.textSecondary(ui)
        val muted = ChatThemeColors.textMuted(ui)
        val accent = ChatThemeColors.accent(ui)
        val fieldFill = ChatThemeColors.chipBg(ui)

        val root = LinearLayout(ui).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24f), dp(10f), dp(24f), dp(22f))
        }
        // Drag handle
        root.addView(View(ui).apply {
            background = ChatThemeColors.cardDrawable(ui, ColorUtils.setAlphaComponent(muted, 120), Color.TRANSPARENT, 3f, 1f)
        }, LinearLayout.LayoutParams(dp(40f), dp(5f)).apply { bottomMargin = dp(20f) })

        // Lock badge
        val badge = FrameLayout(ui).apply {
            background = ChatThemeColors.cardDrawable(ui, fieldFill, ChatThemeColors.cardBorder(ui), 16f, 1f)
        }
        badge.addView(ImageView(ui).apply {
            setImageResource(R.drawable.ic_dyn_lock)
            imageTintList = android.content.res.ColorStateList.valueOf(primary)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }, FrameLayout.LayoutParams(dp(26f), dp(26f), Gravity.CENTER))
        root.addView(badge, LinearLayout.LayoutParams(dp(56f), dp(56f)).apply { bottomMargin = dp(16f) })

        root.addView(TextView(ui).apply {
            text = "Secure credentials store"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            gravity = Gravity.CENTER
        })
        root.addView(TextView(ui).apply {
            text = "Add custom connector"
            textSize = 15f
            setTextColor(muted)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6f); bottomMargin = dp(18f)
        })
        root.addView(TextView(ui).apply {
            text = "Jarvis doesn't review custom connectors or how they use your information. " +
                "Grant access with caution and supervise your agent's use."
            textSize = 14.5f
            setTextColor(secondary)
            setLineSpacing(0f, 1.2f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(18f)
        })

        fun field(hint: String, value: String, secret: Boolean): EditText = EditText(ui).apply {
            setText(value)
            this.hint = hint
            textSize = 15.5f
            setTextColor(primary)
            setHintTextColor(muted)
            setSingleLine(true)
            inputType = if (secret) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            }
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setPadding(dp(20f), 0, dp(20f), 0)
            background = ChatThemeColors.cardDrawable(ui, fieldFill, ChatThemeColors.cardBorder(ui), 28f, 1f)
        }
        val hostField = field("api.example.com", host, secret = false)
        val keyField = field("API key", "", secret = true)
        root.addView(hostField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56f)))
        root.addView(keyField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56f)).apply { topMargin = dp(12f) })

        val error = TextView(ui).apply {
            textSize = 13f
            setTextColor(ChatThemeColors.error(ui))
            visibility = View.GONE
        }
        root.addView(error, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) })

        root.addView(View(ui).apply { setBackgroundColor(ChatThemeColors.cardBorder(ui)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { topMargin = dp(16f); bottomMargin = dp(14f) })

        root.addView(TextView(ui).apply {
            text = "You can disconnect at any time in Settings. The key is stored encrypted on this phone " +
                "and goes only to this connector, never into the chat."
            textSize = 13f
            setTextColor(muted)
            setLineSpacing(0f, 1.2f)
        })
        root.addView(TextView(ui).apply {
            text = "Jarvis will exchange info with this connector. Check their policies to understand how they use your data."
            textSize = 13f
            setTextColor(muted)
            setLineSpacing(0f, 1.2f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) })

        val add = TextView(ui).apply {
            text = "Add"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(ChatThemeColors.onAccent(ui, accent))
            background = ChatThemeColors.cardDrawable(ui, accent, Color.TRANSPARENT, 28f, 1f)
            isClickable = true
            isFocusable = true
        }
        root.addView(add, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56f)).apply { topMargin = dp(20f) })
        val cancel = TextView(ui).apply {
            text = "Cancel"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(primary)
            isClickable = true
            isFocusable = true
        }
        root.addView(cancel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)).apply { topMargin = dp(6f) })

        val dialog = BottomSheetDialog(activity)
        dialog.setContentView(ScrollWrap.wrap(ui, root))
        ChatThemeColors.applyBottomSheetSurface(dialog, root)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED

        fun ready() = hostField.text.isNotBlank() && keyField.text.isNotBlank()
        fun refreshAdd() {
            val on = ready()
            add.isEnabled = on
            add.alpha = if (on) 1f else 0.42f
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                error.visibility = View.GONE
                refreshAdd()
            }
        }
        hostField.addTextChangedListener(watcher)
        keyField.addTextChangedListener(watcher)
        refreshAdd()

        add.setOnClickListener {
            if (!ready()) return@setOnClickListener
            val resolvedHost = hostField.text.toString().trim()
            val saved = try {
                SecureBackend.store(ui.applicationContext)?.put(storageKey(name, resolvedHost), keyField.text.toString().trim()) == true
            } catch (_: Throwable) {
                false
            }
            if (!saved) {
                error.text = "Secure storage isn't available right now. Nothing was saved."
                error.visibility = View.VISIBLE
                return@setOnClickListener
            }
            keyField.setText("")
            dialog.dismiss()
            onSaved()
        }
        dialog.setCanceledOnTouchOutside(false) // D130: Prevent accidental tap-outside losing a pasted API key.
        cancel.setOnClickListener {
            if (keyField.text.isNotBlank()) {
                androidx.appcompat.app.AlertDialog.Builder(ui)
                    .setTitle("Cancel karein?")
                    .setMessage("Aapne API key type ki hai — band karne par mit jayegi.")
                    .setPositiveButton("Discard") { _, _ -> dialog.dismiss() }
                    .setNegativeButton("Raho", null)
                    .show()
            } else {
                dialog.dismiss()
            }
        }
        dialog.setOnDismissListener { keyField.setText("") }
        dialog.show()
    }

    private fun unwrap(context: Context): Activity? {
        var c: Context? = context
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    /** Lets the sheet scroll on short screens or with the keyboard open. */
    private object ScrollWrap {
        fun wrap(ctx: Context, content: View): View =
            android.widget.ScrollView(ctx).apply {
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
    }
}
