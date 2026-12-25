package com.jarvis.assistant.ui.chat

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * The model picker: a bottom sheet that never takes more than about half the screen, scrolls inside itself,
 * searches long lists, and closes by swiping down, tapping outside, Back or picking a model.
 */
object ComposerModelSheet {

    fun show(context: Context, title: String, models: List<String>, current: String, onPick: (String) -> Unit) {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val dialog = BottomSheetDialog(context)
        var shown = models.sortedByDescending { it.equals(current, ignoreCase = true) }

        fun label(text: String, size: Float, color: Int) = TextView(context).apply {
            this.text = text
            textSize = size
            setTextColor(color)
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(8))
            background = ChatThemeColors.cardDrawable(
                context = context,
                fillColor = ColorUtils.setAlphaComponent(ChatThemeColors.sheetCardFillColor(context), 255),
                strokeColor = ChatThemeColors.cardBorder(context),
                cornerRadiusDp = 24f,
                strokeWidthDp = 0.75f
            )
        }
        root.addView(label(title, 16f, ChatThemeColors.textPrimary(context)).apply {
            typeface = com.jarvis.assistant.util.JarvisFonts.semibold
            setPadding(dp(4), 0, 0, dp(8))
        })

        val modelAdapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = shown.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val row = label("", 14f, ChatThemeColors.textPrimary(context)).apply {
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
                    gravity = Gravity.CENTER_VERTICAL
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    setPadding(dp(12), 0, dp(12), 0)
                }
                return object : RecyclerView.ViewHolder(row) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val id = shown[position]
                val selected = id.equals(current, ignoreCase = true)
                (holder.itemView as TextView).apply {
                    text = if (selected) "$id   \u2713" else id
                    setTextColor(if (selected) ChatThemeColors.accent(context) else ChatThemeColors.textPrimary(context))
                    contentDescription = "Use AI model $id"
                    setOnClickListener {
                        dialog.dismiss()
                        onPick(id)
                    }
                }
            }
        }

        if (models.size > 8) {
            root.addView(EditText(context).apply {
                hint = "Search models"
                textSize = 14f
                maxLines = 1
                inputType = android.text.InputType.TYPE_CLASS_TEXT
                setTextColor(ChatThemeColors.textPrimary(context))
                setHintTextColor(ChatThemeColors.textMuted(context))
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                    override fun afterTextChanged(s: Editable?) {
                        val q = s?.toString()?.trim().orEmpty()
                        shown = models.filter { it.contains(q, ignoreCase = true) }
                        modelAdapter.notifyDataSetChanged()
                    }
                })
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)))
        }

        val listHeight = minOf(dp(48) * models.size, (context.resources.displayMetrics.heightPixels * 0.42f).toInt())
        root.addView(RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = modelAdapter
            overScrollMode = View.OVER_SCROLL_NEVER
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, listHeight))

        dialog.setContentView(root)
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.setOnShowListener {
            (root.parent as? View)?.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        dialog.show()
    }
}
