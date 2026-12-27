package com.jarvis.assistant.call.incoming

import android.app.KeyguardManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.ui.call.CallPetStageView
import com.jarvis.assistant.ui.call.lipsync.CallState
import com.jarvis.assistant.ui.chat.PetNamePrefs
import com.jarvis.assistant.util.ThemeManager

/**
 * Lock-screen incoming call UI for Jarvis-initiated calls (Section J).
 *
 * Strictly zero static hex colors — all surfaces, borders, text, and buttons pull dynamically
 * from [ThemeManager] / [ChatThemeColors]. Clearly displays "Jarvis · In-App Call" (no fake
 * phone number), a one-line honest summary, big >=48dp Answer/Decline buttons, 3 quick-reply
 * chips ("Okay 👍", "Baad me batao", "Chat me bhej do"), and an inline custom reply box.
 */
class IncomingCallActivity : AppCompatActivity() {

    private var eventId: String = ""
    private var summary: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(KeyguardManager::class.java)
            km?.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }

        eventId = intent?.getStringExtra(JarvisCallManager.EXTRA_EVENT_ID).orEmpty()
        summary = intent?.getStringExtra(JarvisCallManager.EXTRA_SUMMARY)
            ?.takeIf { it.isNotBlank() }
            ?: "Aapka kaam pura ho gaya hai"

        setContentView(buildDynamicUi())
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildDynamicUi(): ScrollView {
        val bgColor = ThemeManager.getThemeBackgroundColor(this)
        val cardBg = ThemeManager.getThemeCardColor(this)
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()
        val success = ThemeManager.getThemeSuccessColor()
        val warning = ThemeManager.getThemeWarningColor()
        val textPrimary = ThemeManager.getThemeTextPrimaryColor(this)
        val textSecondary = ThemeManager.getThemeTextSecondaryColor(this)

        val root = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(bgColor)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(48), dp(24), dp(36))
        }

        val subtitlePill = TextView(this).apply {
            text = "${PetNamePrefs.displayName(this@IncomingCallActivity)} · In-App Call"
            textSize = 13f
            setTextColor(accent)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = ThemeManager.createDynamicBadgeDrawable(accent, secondary, 24f, this@IncomingCallActivity)
        }
        container.addView(subtitlePill)

        val petStage = CallPetStageView(this).apply {
            setCallState(CallState.CONNECTING, muted = false)
            triggerWave()
        }
        container.addView(
            petStage,
            LinearLayout.LayoutParams(dp(196), dp(196)).apply { topMargin = dp(24) }
        )

        val summaryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = ThemeManager.createDynamicCardDrawable(this@IncomingCallActivity, 20f)
        }
        val summaryTitle = TextView(this).apply {
            text = PetNamePrefs.displayName(this@IncomingCallActivity)
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(textPrimary)
        }
        val summaryBody = TextView(this).apply {
            text = summary
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(textSecondary)
            setPadding(0, dp(8), 0, 0)
        }
        summaryCard.addView(summaryTitle)
        summaryCard.addView(summaryBody)
        container.addView(
            summaryCard,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(20)
            }
        )

        // Quick-reply chips (reply & cut call politely without answering!)
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val chips = listOf("Okay 👍", "Baad me batao", "Chat me bhej do")
        for (chipText in chips) {
            val chip = Button(this).apply {
                text = chipText
                isAllCaps = false
                textSize = 12f
                minHeight = dp(48)
                setTextColor(textPrimary)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(24).toFloat()
                    setColor(cardBg)
                    setStroke(dp(1), accent)
                }
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                    JarvisCallManager.onQuickReply(this@IncomingCallActivity, eventId, summary, chipText)
                    finish()
                }
            }
            chipRow.addView(
                chip,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(4)
                    marginEnd = dp(4)
                }
            )
        }
        container.addView(
            chipRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(24)
            }
        )

        // Inline custom reply box
        val replyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val replyInput = EditText(this).apply {
            hint = "Write a quick reply & hang up…"
            setHintTextColor(textSecondary)
            setTextColor(textPrimary)
            textSize = 14f
            minHeight = dp(48)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = ThemeManager.createDynamicCardDrawable(this@IncomingCallActivity, 20f)
        }
        val sendReplyBtn = Button(this).apply {
            text = "Send"
            isAllCaps = false
            minHeight = dp(48)
            minWidth = dp(64)
            setTextColor(contrastText(accent, textPrimary, bgColor))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(accent)
            }
            setOnClickListener {
                val msg = replyInput.text?.toString()?.trim().orEmpty()
                if (msg.isNotEmpty()) {
                    JarvisCallManager.onQuickReply(this@IncomingCallActivity, eventId, summary, msg)
                    finish()
                }
            }
        }
        replyRow.addView(
            replyInput,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        replyRow.addView(sendReplyBtn)
        container.addView(
            replyRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            }
        )

        // Big >=56dp Answer / Decline row
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val declineBtn = Button(this).apply {
            text = "Decline"
            isAllCaps = false
            textSize = 16f
            minHeight = dp(56)
            setTextColor(contrastText(warning, textPrimary, bgColor))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(warning)
            }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.REJECT)
                JarvisCallManager.onDeclined(this@IncomingCallActivity, eventId, summary)
                finish()
            }
        }
        val answerBtn = Button(this).apply {
            text = "Answer"
            isAllCaps = false
            textSize = 16f
            minHeight = dp(56)
            setTextColor(contrastText(success, textPrimary, bgColor))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(28).toFloat()
                setColor(success)
            }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                JarvisCallManager.onAnswered(this@IncomingCallActivity, eventId)
                finish()
            }
        }
        actionRow.addView(
            declineBtn,
            LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginEnd = dp(12) }
        )
        actionRow.addView(
            answerBtn,
            LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = dp(12) }
        )
        container.addView(
            actionRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(32)
            }
        )

        root.addView(container)
        return root
    }

    private fun contrastText(bg: Int, primary: Int, darkBase: Int): Int {
        val bgLum = androidx.core.graphics.ColorUtils.calculateLuminance(bg)
        val pLum = androidx.core.graphics.ColorUtils.calculateLuminance(primary)
        return if (kotlin.math.abs(bgLum - pLum) >= 0.35) primary else darkBase
    }
}
