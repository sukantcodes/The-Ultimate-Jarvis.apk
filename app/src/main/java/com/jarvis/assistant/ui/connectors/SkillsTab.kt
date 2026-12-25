package com.jarvis.assistant.ui.connectors

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.widget.SwitchCompat
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.R
import com.jarvis.assistant.skills.Skill
import com.jarvis.assistant.skills.SkillStore
import com.jarvis.assistant.ui.settings.UiKit
import com.jarvis.assistant.util.ThemeManager

/** Skills: install from the bundled open-source library, switch any skill on or off, or add your own. */
class SkillsTab(private val activity: AppCompatActivity, private val importFile: () -> Unit) {
    private val store = SkillStore.get(activity)
    private val library by lazy { store.library() }
    private val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var query = ""
    private var openCategory: String? = null

    fun attach(body: LinearLayout) {
        body.addView(UiKit.text(activity, "Skill matlab kaam karne ka tareeka. ON skill ko Jarvis zaroorat par khud use karta hai.", 13f, muted = true))
        val buttons = UiKit.row(activity)
        buttons.addView(UiKit.button(activity, "+ Apni skill", outlined = false) { editor() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        buttons.addView(UiKit.button(activity, "File se import") { importFile() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        body.addView(buttons)
        val search = UiKit.input(activity, "Skill dhoondo", query)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty().trim()
                render()
            }
        })
        body.addView(search)
        (list.parent as? ViewGroup)?.removeView(list)
        body.addView(list)
        render()
    }

    private fun matches(name: String, description: String) =
        query.isEmpty() || name.contains(query, ignoreCase = true) || description.contains(query, ignoreCase = true)

    fun render() {
        list.removeAllViews()
        val installed = store.installed()
        val installedNames = installed.map { it.name }.toSet()
        val (builtIn, added) = installed.partition { it.builtIn }

        val mine = added.filter { matches(it.name, it.description) }
        heading("Installed (${added.size})")
        if (mine.isEmpty()) note(if (added.isEmpty()) "Neeche library se Install karo, ya apni skill banao." else "Koi match nahi.")
        mine.forEach { installedRow(it) }

        heading("Library (${library.size})")
        library.filter { matches(it.name, it.description) }.groupBy { it.category }.forEach { (category, skills) ->
            val open = query.isNotEmpty() || openCategory == category
            list.addView(UiKit.button(activity, "${if (open) "▾" else "▸"} $category (${skills.size})") {
                openCategory = if (openCategory == category) null else category
                render()
            })
            if (open) skills.forEach { entry ->
                val ready = entry.name in installedNames
                row(entry.name, entry.description, entry.source) { card ->
                    card.addView(UiKit.button(activity, if (ready) "✓ Installed" else "Install", outlined = ready) {
                        if (ready) return@button
                        store.installFromLibrary(entry).onSuccess { toast("${entry.name} install ho gayi") }
                            .onFailure { toast(it.message ?: "Install nahi ho paayi") }
                        render()
                    })
                }
            }
        }

        val shipped = builtIn.filter { matches(it.name, it.description) }
        val open = query.isNotEmpty() || openCategory == BUILT_IN
        heading("Built-in")
        list.addView(UiKit.button(activity, "${if (open) "▾" else "▸"} Jarvis ki skills (${shipped.size})") {
            openCategory = if (openCategory == BUILT_IN) null else BUILT_IN
            render()
        })
        if (open) shipped.forEach { installedRow(it) }
    }

    private fun installedRow(skill: Skill) {
        row(skill.name, skill.description, null) { card ->
            val line = UiKit.row(activity)
            val toggle = SwitchCompat(activity).apply {
                text = "ON / OFF "
                isChecked = store.isEnabled(skill.name)
                minHeight = dp(48)
                ThemeManager.tintSwitch(this, ThemeManager.getThemeAccentColor())
                setOnCheckedChangeListener { _, on -> store.setEnabled(skill.name, on) }
            }
            line.addView(toggle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (!skill.builtIn) line.addView(UiKit.button(activity, "Remove") {
                store.uninstall(skill.name)
                render()
            })
            card.addView(line)
        }
    }

    private fun row(name: String, description: String, source: String?, actions: (LinearLayout) -> Unit) {
        val card = UiKit.card(activity)
        card.addView(UiKit.text(activity, name, 15f, bold = true))
        card.addView(UiKit.text(activity, description, 12f, muted = true))
        source?.let { card.addView(UiKit.text(activity, it, 11f, muted = true)) }
        actions(card)
        list.addView(card)
    }

    /** The person's own skill: a name, when to use it, and the steps. */
    fun editor(name: String = "", description: String = "", steps: String = "") {
        val nameField = UiKit.input(activity, "Naam (e.g. my-resume-writer)", name)
        val whenField = UiKit.input(activity, "Kab use karni hai", description)
        val stepsField = UiKit.input(activity, "Jarvis ko kya steps follow karne hain", steps).apply {
            setSingleLine(false)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 5
            maxLines = 10
            gravity = Gravity.TOP
        }
        val dialog = MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_Jarvis_MaterialDialog)
            .setTitle("Apni skill")
            .setView(UiKit.form(activity, nameField, whenField, stepsField))
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                store.saveCustom(nameField.text.toString(), whenField.text.toString(), stepsField.text.toString())
                    .onSuccess { dialog.dismiss(); toast("${it.name} save ho gayi"); render() }
                    .onFailure { toast(it.message ?: "Save nahi ho paayi") }
            }
        }
        dialog.show()
    }

    private fun heading(title: String) {
        list.addView(UiKit.text(activity, title, 13f, muted = true, bold = true).apply { setPadding(dp(4), dp(18), 0, dp(4)) })
    }

    private fun note(text: String) = list.addView(UiKit.text(activity, text, 12f, muted = true))

    private fun dp(value: Int) = UiKit.dp(activity, value)

    private fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()

    private companion object { const val BUILT_IN = "built-in" }
}
