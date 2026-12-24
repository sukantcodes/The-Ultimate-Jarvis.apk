package com.jarvis.assistant.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import java.io.File
import java.util.concurrent.Executors

/**
 * Draws the pictures of an answer straight inside the chat, with Save, Share and Edit in each card's ⋯ menu.
 * Tapping the picture opens it full screen. Colours come from the current theme.
 */
object ImageCardBinder {
    /** A flat card surface: theme card fill, hairline rim. No glass, no gradient. */
    private fun flatSurface(context: Context, radiusDp: Float): android.graphics.drawable.Drawable =
        ChatThemeColors.cardDrawable(
            context,
            ChatThemeColors.attr(context, com.jarvis.assistant.R.attr.themeCardBg),
            ChatThemeColors.cardBorder(context),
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
        val signature = refs.joinToString("|") { "${it.path}:${File(it.path).lastModified()}" } + "::" + ChatThemeColors.signature()
        if (container.tag == signature) return
        container.tag = signature
        container.removeAllViews()
        if (refs.size == 1) container.addView(card(container.context, refs[0], onOpen, onEdit, onRegenerate))
        else grid(container, refs, onOpen)
    }

    /** Several pictures: a two-column gallery. Tap opens one; each tile's ⋯ saves it; header ⋯ saves them all. */
    private fun grid(container: LinearLayout, refs: List<ChatImageRef>, onOpen: (ChatImageRef) -> Unit) {
        val context = container.context
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        fun save(files: List<File>) {
            val app = context.applicationContext
            loader.execute {
                val saved = files.count { ImageExporter.saveToGallery(app, it) != null }
                container.post { Toast.makeText(app, "Saved $saved of ${files.size} to Pictures/JARVIS", Toast.LENGTH_SHORT).show() }
            }
        }
        container.addView(
            header(context, "Images", "${refs.size} pictures") {
                listOf(CardMenuItem("Save all ${refs.size} pictures") { save(refs.map { File(it.path) }) })
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10f) }
        )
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
                    val frame = FrameLayout(context).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(136f))
                    }
                    val image = ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        background = flatSurface(context, 16f)
                        contentDescription = ref.caption.ifBlank { "Jarvis generated image ${File(ref.path).nameWithoutExtension}" } // D100
                        clipToOutline = true
                        outlineProvider = object : ViewOutlineProvider() {
                            override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(0, 0, view.width, view.height, 16f * d) }
                        }
                        tag = ref.path
                        LiquidMotion.pressFeel(this)
                        setOnClickListener { onOpen(ref) }
                    }
                    frame.addView(image)
                    frame.addView(moreButton(context, onImage = true) { anchor ->
                        showCardMenu(anchor, listOf(CardMenuItem("Save") { save(listOf(File(ref.path))) }))
                    }, FrameLayout.LayoutParams(dp(44f), dp(44f), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(6f); marginEnd = dp(6f)
                    })
                    cell.addView(frame)
                    load(image, ref.path, context.resources.displayMetrics.widthPixels.coerceAtMost(1400) / 2)
                }
                row.addView(cell)
            }
            container.addView(row)
        }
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
            background = flatSurface(context, 20f)
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            contentDescription = ref.caption.ifBlank { "Jarvis generated image ${file.nameWithoutExtension}" } // D100
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(0, 0, view.width, view.height, 20f * d) }
            }
            tag = ref.path
            LiquidMotion.pressFeel(this)
            setOnClickListener { onOpen(ref) }
        }
        // Header: icon + title + subtitle + ⋯. Tapping the picture still opens
        // it full screen; Save/Share/Edit/Regenerate move into the menu.
        root.addView(
            header(context, "Image", ref.caption.ifBlank { file.name }) {
                val items = mutableListOf(
                    CardMenuItem("Save") {
                        if (ImageExporter.saveToGallery(context, file) != null) Toast.makeText(context, "Saved to Pictures/JARVIS Gallery", Toast.LENGTH_SHORT).show()
                        else Toast.makeText(context, "Couldn't save this picture", Toast.LENGTH_SHORT).show()
                    },
                    CardMenuItem("Share") {
                        if (!ImageExporter.share(context, file)) Toast.makeText(context, "Couldn't share this picture", Toast.LENGTH_SHORT).show()
                    },
                    CardMenuItem("Edit") { onEdit(ref) }
                )
                if (onRegenerate != null) items += CardMenuItem("Regenerate") { onRegenerate(ref) }
                items
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8f) }
        )
        root.addView(image)
        load(image, ref.path, (context.resources.displayMetrics.widthPixels).coerceAtMost(1400))

        return root
    }

    /** Muse-style card header: type badge + title + subtitle + ⋯ overflow. */
    private fun header(
        context: Context,
        title: String,
        subtitle: String,
        menuItems: () -> List<CardMenuItem>
    ): View {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val accent = ChatThemeColors.accent(context)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(TextView(context).apply {
            text = "IMG"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = com.jarvis.assistant.util.JarvisFonts.bold
            setTextColor(accent)
            gravity = Gravity.CENTER
            minWidth = dp(46f)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            background = flatSurface(context, 12f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(10f) }
        })
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = com.jarvis.assistant.util.JarvisFonts.bold
            setTextColor(ChatThemeColors.textPrimary(context))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(TextView(context).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(ChatThemeColors.textSecondary(context))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(col)
        row.addView(moreButton(context, onImage = false) { anchor -> showCardMenu(anchor, menuItems()) })
        return row
    }

    /** The ⋯ button itself; [onImage] adds a dark scrim so it stays readable over a picture. */
    private fun moreButton(context: Context, onImage: Boolean, onClick: (View) -> Unit): TextView {
        val d = context.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        return TextView(context).apply {
            text = "⋯"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = com.jarvis.assistant.util.JarvisFonts.bold
            gravity = Gravity.CENTER
            minWidth = dp(44f)
            minHeight = dp(44f)
            contentDescription = "More actions"
            isClickable = true
            isFocusable = true
            if (onImage) {
                setTextColor(android.graphics.Color.WHITE)
                background = ChatThemeColors.pillDrawable(
                    context,
                    android.graphics.Color.argb(140, 0, 0, 0),
                    strokeColor = android.graphics.Color.argb(60, 255, 255, 255),
                    cornerRadiusDp = 22f
                )
            } else {
                setTextColor(ChatThemeColors.textSecondary(context))
            }
            LiquidMotion.pressFeel(this)
            setOnClickListener { onClick(this) }
        }
    }

    /** One entry in a card's ⋯ overflow menu. */
    private data class CardMenuItem(val title: String, val enabled: Boolean = true, val action: () -> Unit)

    /** Muse-style card overflow: secondary actions behind ⋯, same handlers as the old buttons. */
    private fun showCardMenu(anchor: View, items: List<CardMenuItem>) {
        val menu = android.widget.PopupMenu(anchor.context, anchor, Gravity.END)
        items.forEachIndexed { index, item ->
            menu.menu.add(android.view.Menu.NONE, index, index, item.title).isEnabled = item.enabled
        }
        menu.setOnMenuItemClickListener { chosen ->
            items.getOrNull(chosen.itemId)?.takeIf { it.enabled }?.action?.invoke()
            true
        }
        menu.show()
    }

    private fun load(view: ImageView, path: String, targetWidth: Int) {
        // D64: Include file mtime in cache key so regenerated images at the same path always refresh.
        val cacheKey = "$path:${File(path).lastModified()}"
        cache.get(cacheKey)?.let {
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
                cache.put(cacheKey, bitmap)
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
