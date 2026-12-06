package com.jarvis.assistant.ui.glass

import android.content.Context
import android.view.View
import android.widget.EditText
import com.jarvis.assistant.R
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.util.ThemeManager

internal data class StudioColors(
    val bg: Int,
    val cardBg: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val accent: Int,
    val secondary: Int
)

internal object StudioUiTheme {
    fun colors(context: Context): StudioColors = StudioColors(
        bg = ChatThemeColors.attr(context, R.attr.themeBg, ChatThemeColors.opaqueThemeBase(context)),
        cardBg = ChatThemeColors.sheetSurfaceColor(context),
        textPrimary = ChatThemeColors.textPrimary(context),
        textSecondary = ChatThemeColors.textSecondary(context),
        accent = ThemeManager.getThemeAccentColor(),
        secondary = ThemeManager.getThemeSecondaryColor()
    )

    fun confirm(
        context: Context,
        eyebrow: String,
        title: String,
        message: String,
        confirmLabel: String,
        destructive: Boolean = false,
        onConfirm: () -> Unit
    ) {
        PremiumDialog.confirm(context, eyebrow, title, message, confirmLabel, destructive, onConfirm)
    }

    fun info(context: Context, eyebrow: String, title: String, message: CharSequence) {
        PremiumDialog.info(context, eyebrow, title, message)
    }

    fun choice(
        context: Context,
        eyebrow: String,
        title: String,
        items: List<CharSequence>,
        selected: Int = 0,
        onPick: (Int) -> Unit
    ) {
        if (items.isEmpty()) return
        PremiumDialog.choice(
            ctx = context,
            eyebrow = eyebrow,
            title = title,
            message = null,
            items = items,
            selected = selected.coerceIn(0, items.lastIndex),
            instant = true,
            onPick = onPick
        )
    }

    fun promptView(
        context: Context,
        eyebrow: String,
        title: String,
        message: String? = null,
        customView: View,
        positiveLabel: String = "Save",
        negativeLabel: String = "Cancel",
        onPositive: () -> Unit
    ) {
        PremiumDialog.create(context)
            .eyebrow(eyebrow)
            .title(title)
            .apply { if (!message.isNullOrBlank()) message(message) }
            .add(customView)
            .negative(negativeLabel)
            .positive(positiveLabel) {
                onPositive()
                true
            }
            .show()
    }
}
