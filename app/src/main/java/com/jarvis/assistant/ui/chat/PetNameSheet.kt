package com.jarvis.assistant.ui.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * "Name your companion": Muse-style bottom sheet that asks the person to choose the pet's name
 * (once on first open, and any time later from the name tag). The chosen name is stored in
 * [PetNamePrefs], shown under the pet and told to the model.
 */
object PetNameSheet {

    private val suggestions = listOf("Jarvis", "Nova", "Pixel", "Sage", "Atlas", "Mochi", "Ziggy")

    /**
     * @param firstTime true on the first ask (the secondary button reads "Skip for now").
     * @param onDone runs with the chosen name after saving; not called when skipped or cancelled.
     */
    fun show(context: Context, firstTime: Boolean, onDone: (String) -> Unit) {
        val activity = unwrap(context) ?: return
        if (activity.isFinishing || activity.isDestroyed) return
        val ui = activity as Context
        val d = ui.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val primary = ChatThemeColors.textPrimary(ui)
        val muted = ChatThemeColors.textMuted(ui)
        val accent = ChatThemeColors.accent(ui)
        val fieldFill = ChatThemeColors.chipBg(ui)

        val root = LinearLayout(ui).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24f), dp(10f), dp(24f), dp(22f))
        }
        root.addView(View(ui).apply {
            background = ChatThemeColors.cardDrawable(ui, ColorUtils.setAlphaComponent(muted, 120), Color.TRANSPARENT, 3f, 1f)
        }, LinearLayout.LayoutParams(dp(40f), dp(5f)).apply { bottomMargin = dp(22f) })

        root.addView(TextView(ui).apply {
            text = "Name your companion"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(primary)
            gravity = Gravity.CENTER
        })
        root.addView(TextView(ui).apply {
            text = "Choose a name. It shows under your pet, and it is what your assistant answers to."
            textSize = 15f
            setTextColor(muted)
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.2f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f); bottomMargin = dp(20f)
        })

        val field = EditText(ui).apply {
            setText(PetNamePrefs.saved(ui).orEmpty())
            hint = "Name"
            textSize = 17f
            setTextColor(primary)
            setHintTextColor(muted)
            setSingleLine(true)
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(PetNamePrefs.MAX_LENGTH))
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setPadding(dp(20f), 0, dp(20f), 0)
            background = ChatThemeColors.cardDrawable(ui, fieldFill, ChatThemeColors.cardBorder(ui), 28f, 1f)
        }
        root.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56f)))

        // A few ideas; tapping one only fills the field, the person still decides.
        val chips = LinearLayout(ui).apply { orientation = LinearLayout.HORIZONTAL }
        for (idea in suggestions) {
            chips.addView(TextView(ui).apply {
                text = idea
                textSize = 14f
                setTextColor(primary)
                gravity = Gravity.CENTER
                setPadding(dp(16f), 0, dp(16f), 0)
                background = ChatThemeColors.cardDrawable(ui, fieldFill, ChatThemeColors.cardBorder(ui), 18f, 1f)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    field.setText(idea)
                    field.setSelection(field.text.length)
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44f)).apply { marginEnd = dp(8f) })
        }
        root.addView(HorizontalScrollView(ui).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(chips)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(14f)
        })

        val save = TextView(ui).apply {
            text = "Save"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(ChatThemeColors.onAccent(ui, accent))
            background = ChatThemeColors.cardDrawable(ui, accent, Color.TRANSPARENT, 28f, 1f)
            isClickable = true
            isFocusable = true
        }
        root.addView(save, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56f)).apply { topMargin = dp(24f) })
        val skip = TextView(ui).apply {
            text = if (firstTime) "Skip for now" else "Cancel"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(primary)
            isClickable = true
            isFocusable = true
        }
        root.addView(skip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48f)).apply { topMargin = dp(6f) })

        val dialog = BottomSheetDialog(activity)
        dialog.setContentView(android.widget.ScrollView(ui).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
        ChatThemeColors.applyBottomSheetSurface(dialog, root)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED

        fun valid() = PetNamePrefs.clean(field.text.toString()).isNotEmpty()
        fun refresh() {
            val on = valid()
            save.isEnabled = on
            save.alpha = if (on) 1f else 0.42f
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) = refresh()
        })
        refresh()

        var done = false
        fun commit() {
            if (!valid()) return
            val name = PetNamePrefs.clean(field.text.toString())
            PetNamePrefs.save(ui, name)
            done = true
            dialog.dismiss()
            onDone(name)
        }
        save.setOnClickListener { commit() }
        field.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { commit(); true } else false
        }
        dialog.setCanceledOnTouchOutside(false) // D130: Avoid accidentally dismissing unsaved pet name input.
        skip.setOnClickListener {
            if (field.text.isNotBlank() && PetNamePrefs.clean(field.text.toString()) != PetNamePrefs.saved(ui)) {
                androidx.appcompat.app.AlertDialog.Builder(ui)
                    .setTitle(ui.getString(com.jarvis.assistant.R.string.pet_discard_title))
                    .setMessage(ui.getString(com.jarvis.assistant.R.string.pet_discard_message))
                    .setPositiveButton(ui.getString(com.jarvis.assistant.R.string.pet_discard_confirm)) { _, _ -> dialog.dismiss() }
                    .setNegativeButton(ui.getString(com.jarvis.assistant.R.string.pet_discard_keep), null)
                    .show()
            } else {
                dialog.dismiss()
            }
        }
        // Swiping it away or tapping outside counts as "not now": it is not asked again on its own.
        dialog.setOnDismissListener { if (!done) PetNamePrefs.markAsked(ui) }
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
}
