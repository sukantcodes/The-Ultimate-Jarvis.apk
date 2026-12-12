package com.jarvis.assistant.ui.clay

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Drop-in replacements for the Material dialog classes. In a clay theme the dialog or sheet they build is a single piece of
 * raised clay; in every other theme they behave exactly like the classes they extend. Screens use them through an import
 * alias, so existing code keeps calling `MaterialAlertDialogBuilder` / `BottomSheetDialog` unchanged.
 */
open class ClayAlertDialogBuilder : MaterialAlertDialogBuilder {
    constructor(context: Context) : super(context)
    constructor(context: Context, overrideThemeResId: Int) : super(context, overrideThemeResId)

    override fun create(): AlertDialog {
        val dialog = super.create()
        try { if (ClayMode.active()) ClayPolish.styleDialog(dialog) } catch (_: Throwable) { /* look only */ }
        return dialog
    }
}

open class ClayBottomSheetDialog : BottomSheetDialog {
    constructor(context: Context) : super(context)
    constructor(context: Context, theme: Int) : super(context, theme)

    override fun show() {
        super.show()
        try { if (ClayMode.active()) ClayPolish.styleDialog(this) } catch (_: Throwable) { /* look only */ }
    }
}
