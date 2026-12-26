package com.jarvis.assistant.ui.goals

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.util.ThemeManager

/**
 * Dynamic-themed Goals & Tracking Screen (Section F #3).
 * Zero static hex colors, >=48dp touch targets, responsive single-column scrolling.
 */
class GoalsActivity : AppCompatActivity() {

    private lateinit var store: GoalsStore
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        store = GoalsStore(this)
        setContentView(buildUi())
        renderGoals()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi(): ScrollView {
        val bg = ThemeManager.getThemeBackgroundColor(this)
        val accent = ThemeManager.getThemeAccentColor()
        val textPrimary = ThemeManager.getThemeTextPrimaryColor(this)
        val textSecondary = ThemeManager.getThemeTextSecondaryColor(this)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(bg)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = Button(this).apply {
            text = "←"
            minWidth = dp(48)
            minHeight = dp(48)
            setTextColor(textPrimary)
            background = ThemeManager.createDynamicCardDrawable(this@GoalsActivity, 24f)
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "Goals & Tracking"
            textSize = 22f
            setTextColor(textPrimary)
            setPadding(dp(12), 0, 0, 0)
        }
        header.addView(backBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        header.addView(title)
        root.addView(header)

        // Quick-add card
        val addCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = ThemeManager.createDynamicCardDrawable(this@GoalsActivity, 20f)
        }
        val titleInput = EditText(this).apply {
            hint = "Goal title (e.g. Ship Jarvis v1.9)"
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
            minHeight = dp(48)
        }
        val dateInput = EditText(this).apply {
            hint = "Target date (e.g. 2027-01-05)"
            setTextColor(textPrimary)
            setHintTextColor(textSecondary)
            minHeight = dp(48)
        }
        val addBtn = Button(this).apply {
            text = "Add Goal"
            isAllCaps = false
            minHeight = dp(48)
            setTextColor(contrastText(accent, textPrimary, bg))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(accent)
            }
            setOnClickListener {
                val gTitle = titleInput.text?.toString()?.trim().orEmpty()
                val gDate = dateInput.text?.toString()?.trim().orEmpty()
                if (gTitle.isNotEmpty()) {
                    store.add(gTitle, gDate.ifBlank { "No deadline" })
                    titleInput.text?.clear()
                    dateInput.text?.clear()
                    renderGoals()
                }
            }
        }
        addCard.addView(titleInput)
        addCard.addView(dateInput)
        addCard.addView(addBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8) })
        root.addView(addCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })

        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })

        scroll.addView(root)
        return scroll
    }

    private fun renderGoals() {
        listContainer.removeAllViews()
        val items = store.list()
        val accent = ThemeManager.getThemeAccentColor()
        val success = ThemeManager.getThemeSuccessColor()
        val textPrimary = ThemeManager.getThemeTextPrimaryColor(this)
        val textSecondary = ThemeManager.getThemeTextSecondaryColor(this)

        if (items.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No goals yet. Add your first goal above — reminders integrate with Scheduled Tasks."
                textSize = 14f
                setTextColor(textSecondary)
                setPadding(dp(8), dp(24), dp(8), dp(8))
            }
            listContainer.addView(empty)
            return
        }

        for (goal in items) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = ThemeManager.createDynamicCardDrawable(this@GoalsActivity, 20f)
            }
            val tvTitle = TextView(this).apply {
                text = if (goal.completed) "✓ ${goal.title}" else goal.title
                textSize = 16f
                setTextColor(if (goal.completed) success else textPrimary)
            }
            val tvDate = TextView(this).apply {
                text = "Target: ${goal.targetDateText} · ${goal.progressPercent}%"
                textSize = 13f
                setTextColor(textSecondary)
            }
            val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = goal.progressPercent
                progressTintList = android.content.res.ColorStateList.valueOf(if (goal.completed) success else accent)
            }
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val stepBtn = Button(this).apply {
                text = "+25%"
                isAllCaps = false
                minHeight = dp(44)
                setTextColor(textPrimary)
                background = ThemeManager.createDynamicCardDrawable(this@GoalsActivity, 22f)
                setOnClickListener {
                    store.updateProgress(goal.id, (goal.progressPercent + 25).coerceAtMost(100))
                    renderGoals()
                }
            }
            val doneBtn = Button(this).apply {
                text = if (goal.completed) "Reopen" else "Complete"
                isAllCaps = false
                minHeight = dp(44)
                setTextColor(if (goal.completed) textSecondary else success)
                background = ThemeManager.createDynamicCardDrawable(this@GoalsActivity, 22f)
                setOnClickListener {
                    store.toggleComplete(goal.id)
                    renderGoals()
                }
            }
            val delBtn = Button(this).apply {
                text = "Delete"
                isAllCaps = false
                minHeight = dp(44)
                setTextColor(textSecondary)
                background = ThemeManager.createDynamicCardDrawable(this@GoalsActivity, 22f)
                setOnClickListener {
                    store.delete(goal.id)
                    renderGoals()
                }
            }
            actions.addView(stepBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(4) })
            actions.addView(doneBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(4) })
            actions.addView(delBtn, LinearLayout.LayoutParams(0, dp(44), 1f))

            card.addView(tvTitle)
            card.addView(tvDate)
            card.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(8); bottomMargin = dp(10) })
            card.addView(actions)
            listContainer.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }
    }

    private fun contrastText(bg: Int, primary: Int, darkBase: Int): Int {
        val bgLum = ColorUtils.calculateLuminance(bg)
        val pLum = ColorUtils.calculateLuminance(primary)
        return if (kotlin.math.abs(bgLum - pLum) >= 0.35) primary else darkBase
    }
}
