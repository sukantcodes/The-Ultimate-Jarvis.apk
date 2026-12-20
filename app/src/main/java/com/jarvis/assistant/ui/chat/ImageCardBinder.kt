package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.graphics.Typeface
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import java.io.File
import java.util.concurrent.Executors

/**
 * Draws the pictures of an answer straight inside the chat, with Download, Share and Edit under each one.
 * Tapping the picture opens it full screen. Colours come from the current theme.
 */
object ImageCardBinder {
    /** A flat card surface: theme card fill, hairline rim. No glass, no gradient. */
    private fun flatSurface(context: Context, radiusDp: Float): android.graphics.drawable.Drawable =
        ChatThemeColors.cardDrawable(
            context,
            ChatThemeColors.attr(context, com.jarvis.assistant.R.attr.themeCardBg),
            androidx.core.graphics.ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(context), 36),
            radiusDp,
            1f
        )

    private val loader = Executors.newFixedThreadPool(2) { r -> Thread(r, "chat-image-loader").apply { isDaemon = true } }
    private val cache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    /** Shows [refs] in [container]. Does nothing when the same pictures and theme are already shown. */
    fun bind(
        container: LinearLayout,
        refs: List<ChatImageRef>,
        onOpen: (ChatImageRef) -> Unit,
        onEdit: (ChatImageRef) -> Unit,
        onRegenerate: ((ChatImageRef) -> Unit)? = null
    ) {
        if (refs.isEmpty()) {
            container.visibility = View.GONE
            container.removeAllViews()
            container.tag = null
            return
        }
        container.visibility = View.VISIBLE
        val signature = refs.joinToString("|") { it.path } + "::" + ChatThemeColors.signature()
        if (container.tag == signature) return
        container.tag = signature
        container.removeAllViews()
        if (refs.size == 1) container.addView(card(container.context, refs[0], onOpen, onEdit, onRegenerate))
        else grid(container, refs, onOpen)
    }

    /** Several pictures: a two-column gallery. Tap opens one; every tile saves; one button saves them all. */
    private fun grid(container: LinearLayout, refs: List<ChatImageRef>, onOpen: (ChatImageRef) -> Unit) {
        val context = container.context
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val accent = ChatThemeColors.accent(context)
        fun label(value: String, onClick: () -> Unit) = TextView(context).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(com.jarvis.assistant.util.JarvisFonts.bold, Typeface.BOLD)
            setTextColor(accent)
            gravity = Gravity.CENTER
            minHeight = dp(44f)
            minimumWidth = dp(44f)
            background = flatSurface(context, 14f)
            isClickable = true
            isFocusable = true
            LiquidMotion.pressFeel(this)
            setOnClickListener { onClick() }
        }
        fun save(files: List<File>) {
            val app = context.applicationContext
            loader.execute {
                val saved = files.count { ImageExporter.saveToGallery(app, it) != null }
                container.post { Toast.makeText(app, "Saved $saved of ${files.size} to Pictures/JARVIS", Toast.LENGTH_SHORT).show() }
            }
        }
        refs.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) }
            }
            for (i in 0..1) {
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i == 0) marginEnd = dp(8f) }
                }
                pair.getOrNull(i)?.let { ref ->
                    val image = ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(136f))
                        background = flatSurface(context, 14f)
                        contentDescription = ref.caption.ifBlank { "Picture" }
                        clipToOutline = true
                        outlineProvider = object : ViewOutlineProvider() {
                            override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(0, 0, view.width, view.height, 14f * d) }
                        }
                        tag = ref.path
                        LiquidMotion.pressFeel(this)
                        setOnClickListener { onOpen(ref) }
                    }
                    cell.addView(image)
                    load(image, ref.path, context.resources.displayMetrics.widthPixels.coerceAtMost(1400) / 2)
                    cell.addView(label("⬇  Save") { save(listOf(File(ref.path))) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f) })
                }
                row.addView(cell)
            }
            container.addView(row)
        }
        container.addView(label("⬇  Save all ${refs.size} pictures") { save(refs.map { File(it.path) }) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) })
    }

    private fun card(
        context: Context,
        ref: ChatImageRef,
        onOpen: (ChatImageRef) -> Unit,
        onEdit: (ChatImageRef) -> Unit,
        onRegenerate: ((ChatImageRef) -> Unit)? = null
    ): View {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val file = File(ref.path)
        val accent = ChatThemeColors.accent(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) }
        }
        val image = ImageView(context).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            maxHeight = dp(420f)
            minimumHeight = dp(160f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            background = flatSurface(context, 28f)
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            contentDescription = ref.caption.ifBlank { "Picture made by Jarvis" }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(0, 0, view.width, view.height, 28f * d) }
            }
            tag = ref.path
            LiquidMotion.pressFeel(this)
            setOnClickListener { onOpen(ref) }
        }
        root.addView(image)
        load(image, ref.path, (context.resources.displayMetrics.widthPixels).coerceAtMost(1400))

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8f) }
        }
        fun button(label: String, onClick: (View) -> Unit) = TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTypeface(com.jarvis.assistant.util.JarvisFonts.bold, Typeface.BOLD)
            setTextColor(accent)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            minHeight = dp(48f)
            minimumWidth = dp(48f)
            setPadding(dp(4f), 0, dp(4f), 0)
            background = flatSurface(context, 14f)
            LiquidMotion.pressFeel(this)
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) }
            setOnClickListener(onClick)
        }
        row.addView(button("⬇ Save") {
            if (ImageExporter.saveToGallery(context, file) != null) Toast.makeText(context, "Saved to Pictures/JARVIS Gallery", Toast.LENGTH_SHORT).show()
            else Toast.makeText(context, "Couldn't save this picture", Toast.LENGTH_SHORT).show()
        })
        row.addView(button("↗ Share") {
            if (!ImageExporter.share(context, file)) Toast.makeText(context, "Couldn't share this picture", Toast.LENGTH_SHORT).show()
        })
        row.addView(button("✎ Edit") { onEdit(ref) }.apply {
            if (onRegenerate == null) (layoutParams as LinearLayout.LayoutParams).marginEnd = 0
        })
        if (onRegenerate != null) {
            row.addView(button("↻ Regen") { onRegenerate(ref) }.also { (it.layoutParams as LinearLayout.LayoutParams).marginEnd = 0 })
        }
        root.addView(row)
        return root
    }

    private fun load(view: ImageView, path: String, targetWidth: Int) {
        cache.get(path)?.let {
            view.setImageBitmap(it)
            view.alpha = 1f
            return
        }
        if (GlassMotion.animationsOn(view)) GlassMotion.breathe(view)
        loader.execute {
            val bitmap = try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            } catch (_: Throwable) { null }
            if (bitmap != null) {
                cache.put(path, bitmap)
                view.post {
                    if (view.tag == path) {
                        GlassMotion.stopBreathe(view)
                        view.setImageBitmap(bitmap)
                        if (GlassMotion.animationsOn(view) && view.isAttachedToWindow) {
                            view.alpha = 0.05f
                            view.animate().withLayer().alpha(1f).setDuration(320L)
                                .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f))
                                .withEndAction { GlassMotion.sweep(view, 16f) }
                                .start()
                        } else {
                            view.alpha = 1f
                        }
                    }
                }
            } else {
                view.post { if (view.tag == path) GlassMotion.stopBreathe(view) }
            }
        }
    }
}
