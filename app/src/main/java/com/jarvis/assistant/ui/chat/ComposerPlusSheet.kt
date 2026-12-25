package com.jarvis.assistant.ui.chat

import android.content.Context
import android.content.res.ColorStateList
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.graphics.ColorUtils
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.switchmaterial.SwitchMaterial
import com.jarvis.assistant.R
import com.jarvis.assistant.util.ThemeManager

/** The typing box's "+" menu: three attach tiles, then one clean list of things Jarvis can make or do. */
object ComposerPlusSheet {

    class Actions(
        val camera: () -> Unit,
        val photos: () -> Unit,
        val files: () -> Unit,
        val recordVoice: () -> Unit,
        val media: () -> Unit,
        val capabilities: () -> Unit,
        val connectors: () -> Unit,
        /** Puts the opening words of a request in the typing box, ready to finish. */
        val starter: (String) -> Unit,
        val speakReplies: Boolean,
        val onSpeakReplies: (Boolean) -> Unit,
        val onDismiss: () -> Unit
    )

    fun show(context: Context, actions: Actions) {
        val sheet = BottomSheetDialog(context, R.style.ThemeOverlay_Jarvis_BottomSheet)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), dp(context, 10), dp(context, 16), dp(context, 20))
        }
        fun run(action: () -> Unit) {
            sheet.dismiss()
            action()
        }

        root.addView(View(context).apply {
            background = ChatThemeColors.pillDrawable(context, ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(context), 60))
        }, LinearLayout.LayoutParams(dp(context, 36), dp(context, 4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(context, 16)
        })

        // #29: Clear title + accessible close button so beginners know how to close the sheet.
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 4), 0, 0, dp(context, 10))
        }
        header.addView(text(context, "Kya karna hai?", 18f, ChatThemeColors.textPrimary(context)).apply {
            typeface = com.jarvis.assistant.util.JarvisFonts.bold
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(ChatThemeColors.textSecondary(context))
            contentDescription = "Band karo"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12))
            val ripple = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
            setBackgroundResource(ripple.resourceId)
            isClickable = true
            isFocusable = true
            setOnClickListener { sheet.dismiss() }
        }, LinearLayout.LayoutParams(dp(context, 48), dp(context, 48)))
        root.addView(header)

        root.addView(section(context, "Lagao"))
        val tiles = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        tiles.addView(tile(context, R.drawable.ic_chat_camera, "Camera") { run(actions.camera) }, tileParams(context, 0))
        tiles.addView(tile(context, R.drawable.ic_dyn_image, "Photos") { run(actions.photos) }, tileParams(context, 10))
        tiles.addView(tile(context, R.drawable.ic_dyn_file, "Files") { run(actions.files) }, tileParams(context, 10))
        root.addView(tiles)

        // #27/#28: Distinct icons + Hinglish headings & natural starter prefixes.
        root.addView(section(context, "Banao"))
        root.addView(row(context, R.drawable.ic_sparkle, "Create image", "Describe karo, Jarvis bana dega") { run { actions.starter("Image banao: ") } })
        root.addView(row(context, R.drawable.ic_dyn_file, "Make a PDF", "Notes, reports aur study sheets") { run { actions.starter("PDF banao: ") } })
        root.addView(row(context, R.drawable.ic_dyn_video, "Make slides", "Kisi bhi topic par presentation") { run { actions.starter("Presentation banao: ") } })

        root.addView(section(context, "Aur"))
        root.addView(row(context, R.drawable.ic_connectors, "Connectors", "GitHub, Gmail aur baaki apps jodo") { run(actions.connectors) })
        root.addView(row(context, R.drawable.ic_sparkle, "Tools & Skills", "Agents, skills aur tools") { run(actions.capabilities) })
        root.addView(row(context, R.drawable.ic_chat_voice, "Record voice", "Video ke liye apni awaaz") { run(actions.recordVoice) })
        root.addView(row(context, R.drawable.ic_dyn_video, "Video and audio", "Background clip ya music chuno") { run(actions.media) })

        val toggle = SwitchMaterial(context).apply {
            isChecked = actions.speakReplies
            contentDescription = "Speak replies"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnCheckedChangeListener { _, checked -> actions.onSpeakReplies(checked) }
        }
        ThemeManager.tintSwitch(toggle)
        // #30: Expose the whole row to TalkBack as a proper Switch with ON/OFF state.
        root.addView(row(context, R.drawable.ic_cc_volume, "Speak replies", "Jarvis jawab bol kar sunayega") { toggle.toggle() }.apply {
            addView(toggle)
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Switch::class.java.name
                    info.isCheckable = true
                    info.isChecked = toggle.isChecked
                    info.contentDescription = "Speak replies"
                }
            }
        })

        val scroll = ScrollView(context).apply { addView(root) }
        sheet.setContentView(scroll)
        ChatThemeColors.applyBottomSheetSurface(sheet, scroll)
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        sheet.setOnDismissListener { actions.onDismiss() }
        sheet.show()
    }

    private fun section(context: Context, title: String) = text(context, title, 13f, ChatThemeColors.textMuted(context)).apply {
        setPadding(dp(context, 6), dp(context, 18), 0, dp(context, 4))
    }

    private fun tileParams(context: Context, start: Int) =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(context, start) }

    private fun tile(context: Context, @DrawableRes icon: Int, label: String, onClick: () -> Unit) =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(context, 92)
            setPadding(dp(context, 6), dp(context, 14), dp(context, 6), dp(context, 14))
            background = ChatThemeColors.cardDrawable(
                context,
                ChatThemeColors.sheetSubtleFillColor(context),
                ColorUtils.setAlphaComponent(ChatThemeColors.textPrimary(context), 22),
                22f,
                1f
            )
            contentDescription = label
            isClickable = true
            isFocusable = true // D129: Keyboard & Switch Access focusable
            addView(icon(context, icon).apply { imageTintList = ColorStateList.valueOf(ThemeManager.getThemeAccentColor()) },
                LinearLayout.LayoutParams(dp(context, 26), dp(context, 26)))
            addView(text(context, label, 13f, ChatThemeColors.textPrimary(context)).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(context, 8)
                })
            setOnClickListener { onClick() }
            premiumTap()
        }

    private fun row(context: Context, @DrawableRes icon: Int, title: String, subtitle: String, onClick: () -> Unit) =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 60)
            setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 6))
            val ripple = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            setBackgroundResource(ripple.resourceId)
            isClickable = true
            isFocusable = true // D129: Keyboard & Switch Access focusable
            addView(icon(context, icon).apply {
                setPadding(dp(context, 9), dp(context, 9), dp(context, 9), dp(context, 9))
                background = ChatThemeColors.circleDrawable(context, ChatThemeColors.sheetSubtleFillColor(context))
            }, LinearLayout.LayoutParams(dp(context, 42), dp(context, 42)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(context, title, 16f, ChatThemeColors.textPrimary(context)))
                addView(text(context, subtitle, 12.5f, ChatThemeColors.textMuted(context)))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(context, 14) })
            setOnClickListener { onClick() }
        }

    private fun icon(context: Context, @DrawableRes res: Int) = ImageView(context).apply {
        setImageResource(res)
        scaleType = ImageView.ScaleType.FIT_CENTER
        imageTintList = ColorStateList.valueOf(ChatThemeColors.textPrimary(context))
    }

    private fun text(context: Context, value: String, size: Float, color: Int) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density).toInt()
}
