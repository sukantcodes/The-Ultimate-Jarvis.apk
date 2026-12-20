package com.jarvis.assistant.ui.chat

import android.app.Dialog
import android.content.Context
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.jarvis.assistant.R
import java.util.Calendar

/**
 * Full-screen dance moment (9:16 clips with sound). Only ever opened by the
 * user (triple tap on the pet, or asking for a dance), plays once, has a
 * Mute and a Close button, and closes itself when the dance ends so the pet
 * is back on its Idle clip.
 */
class DancePlayerDialog private constructor(
    context: Context,
    private val clip: Int
) : Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {

    private var player: MediaPlayer? = null
    private var surface: Surface? = null
    private var muted = false

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setBackgroundDrawable(ColorDrawable(ContextCompat.getColor(context, android.R.color.black)))
        val d = context.resources.displayMetrics.density
        val root = FrameLayout(context)
        val tv = TextureView(context)
        root.addView(tv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        fun pill(label: String, align: Int): TextView = TextView(context).apply {
            text = label
            textSize = 15f
            gravity = Gravity.CENTER
            minHeight = (48 * d).toInt()
            minWidth = (88 * d).toInt()
            setPadding((18 * d).toInt(), 0, (18 * d).toInt(), 0)
            setTextColor(ContextCompat.getColor(context, android.R.color.white))
            background = GradientDrawable().apply {
                cornerRadius = 24 * d
                setColor(ContextCompat.getColor(context, android.R.color.darker_gray))
                alpha = 150
            }
            val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, align)
            lp.setMargins((16 * d).toInt(), (40 * d).toInt(), (16 * d).toInt(), (40 * d).toInt())
            layoutParams = lp
        }

        val mute = pill("Mute", Gravity.TOP or Gravity.START)
        val close = pill("Close", Gravity.TOP or Gravity.END)
        mute.setOnClickListener {
            muted = !muted
            player?.setVolume(if (muted) 0f else 1f, if (muted) 0f else 1f)
            mute.text = if (muted) "Unmute" else "Mute"
        }
        close.setOnClickListener { dismiss() }
        root.addView(mute)
        root.addView(close)
        setContentView(root)

        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                val s = Surface(st)
                surface = s
                begin(s)
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                stop()
                return true
            }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
        setOnDismissListener { stop() }
    }

    private fun begin(surface: Surface) {
        val mp = MediaPlayer()
        try {
            context.resources.openRawResourceFd(clip).use { afd ->
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            }
            mp.setSurface(surface)
            mp.isLooping = false
            mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
            mp.setOnPreparedListener { it.start() }
            mp.setOnCompletionListener { dismiss() }
            mp.setOnErrorListener { _, _, _ -> dismiss(); true }
            player = mp
            mp.prepareAsync()
        } catch (e: Exception) {
            runCatching { mp.release() }
            dismiss()
        }
    }

    private fun stop() {
        val mp = player
        player = null
        if (mp != null) {
            runCatching { mp.setOnCompletionListener(null) }
            runCatching { mp.setOnErrorListener(null) }
            runCatching { mp.reset() }
            runCatching { mp.release() }
        }
        surface?.release()
        surface = null
    }

    companion object {
        private val ASK = Regex("""\bdance\b|नाच|नाचो""", RegexOption.IGNORE_CASE)

        /** True for a short message that is just asking the pet to dance. */
        fun isDanceRequest(text: String): Boolean = text.length <= 40 && ASK.containsMatchIn(text)

        /** Dance that fits the words (or the season) in [hint]. */
        fun clipFor(hint: String?): Int {
            val t = hint?.lowercase().orEmpty()
            // Whole words only: "win" must not fire on "window", "dil" not on "dilemma".
            fun has(vararg w: String) = w.any { Regex("\\b" + Regex.escape(it) + "\\b").containsMatchIn(t) }
            return when {
                has("love", "like", "valentine", "dil", "pyaar", "pyar") -> R.raw.pet_dance_cupid
                has("workout", "exercise", "gym", "motivation", "motivate") -> R.raw.pet_dance_training
                has("halloween", "spooky", "october") ||
                    Calendar.getInstance().get(Calendar.MONTH) == Calendar.OCTOBER -> R.raw.pet_dance_halloween
                has("music", "party", "song", "gana") -> R.raw.pet_dance_mi_chico
                has("win", "jeet", "paisa", "money", "success", "premium", "million") -> R.raw.pet_dance_million_dollar
                else -> R.raw.pet_dance_babydoll
            }
        }

        fun show(context: Context, hint: String? = null) {
            DancePlayerDialog(context, clipFor(hint)).show()
        }
    }
}
