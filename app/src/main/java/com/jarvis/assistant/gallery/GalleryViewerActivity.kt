package com.jarvis.assistant.gallery

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.gmail.SkillHubStorage
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.DocumentAnalysisClient
import com.jarvis.assistant.ui.chat.ZoomImageView
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Fullscreen Black Liquid-Glass Gallery Media Viewer supporting swipe browsing,
 * pinch-to-zoom images ([ZoomImageView]), native video playback, slideshow mode,
 * EXIF metadata inspection, explicit opt-in single-item Gemini analysis, Share,
 * Send to ChatBox, and MediaStore delete confirmation.
 */
class GalleryViewerActivity : AppCompatActivity() {

    private lateinit var pager: RecyclerView
    private lateinit var tvTitle: TextView
    private lateinit var tvSub: TextView
    private lateinit var btnFavorite: TextView
    private lateinit var btnSlideshow: TextView
    private lateinit var colors: ChatThemeColors
    private val prefs by lazy { getSharedPreferences("jarvis_gallery", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private var slideshowRunning = false
    private var items: MutableList<GalleryMediaItem> = mutableListOf()
    private var currentIndex = 0
    private var activeVideoView: VideoView? = null

    private val deleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && currentIndex in items.indices) {
            val removed = items.removeAt(currentIndex)
            pager.adapter?.notifyItemRemoved(currentIndex)
            Toast.makeText(this, "Deleted ${removed.displayName}", Toast.LENGTH_SHORT).show()
            if (items.isEmpty()) finish()
            else {
                currentIndex = currentIndex.coerceAtMost(items.lastIndex)
                updateHeaderFor(currentIndex)
            }
        }
    }

    private val slideRunnable = object : Runnable {
        override fun run() {
            if (!slideshowRunning || items.size <= 1) return
            currentIndex = (currentIndex + 1) % items.size
            pager.smoothScrollToPosition(currentIndex)
            updateHeaderFor(currentIndex)
            handler.postDelayed(this, 3500L)
        }
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        colors = ChatThemeColors.of(this)
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()

        val uris = intent.getStringArrayListExtra(EXTRA_URIS).orEmpty()
        val names = intent.getStringArrayListExtra(EXTRA_NAMES).orEmpty()
        val mimes = intent.getStringArrayListExtra(EXTRA_MIMES).orEmpty()
        val types = intent.getStringArrayListExtra(EXTRA_TYPES).orEmpty()
        val sizes = intent.getLongArrayExtra(EXTRA_SIZES) ?: LongArray(uris.size)
        val dates = intent.getLongArrayExtra(EXTRA_DATES) ?: LongArray(uris.size)
        val startPos = intent.getIntExtra(EXTRA_INDEX, 0)

        for (i in uris.indices) {
            val uri = Uri.parse(uris[i])
            val t = if (types.getOrNull(i) == GalleryMediaType.VIDEO.name) GalleryMediaType.VIDEO else GalleryMediaType.IMAGE
            items += GalleryMediaItem(
                id = uri.lastPathSegment?.toLongOrNull() ?: i.toLong(),
                uri = uri,
                displayName = names.getOrNull(i) ?: "Media ${i + 1}",
                mimeType = mimes.getOrNull(i),
                dateAddedSeconds = dates.getOrNull(i) ?: 0L,
                durationMs = null,
                sizeBytes = sizes.getOrNull(i) ?: 0L,
                type = t,
                albumName = null
            )
        }
        if (items.isEmpty()) { finish(); return }
        currentIndex = startPos.coerceIn(0, items.lastIndex)

        val root = FrameLayout(this)
        root.addView(GlassBackdropView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })

        // Pager RecyclerView
        val lm = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        pager = RecyclerView(this).apply {
            layoutManager = lm
            adapter = ViewerPagerAdapter()
            setHasFixedSize(true)
        }
        val snap = PagerSnapHelper()
        snap.attachToRecyclerView(pager)
        pager.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    val v = snap.findSnapView(lm) ?: return
                    val pos = lm.getPosition(v)
                    if (pos in items.indices && pos != currentIndex) {
                        activeVideoView?.pause()
                        currentIndex = pos
                        updateHeaderFor(pos)
                    }
                }
            }
        })
        root.addView(pager, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Top Liquid-Glass Chrome
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 80), ColorUtils.setAlphaComponent(colors.cardBg, 225), 0f, 1f, this@GalleryViewerActivity
            )
        }
        val btnBack = iconButton("←", colors.textPrimary) { finish() }
        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tvTitle = TextView(this).apply {
            textSize = 14f
            typeface = JarvisFonts.display(this@GalleryViewerActivity)
            setTextColor(colors.textPrimary)
            maxLines = 1
        }
        tvSub = TextView(this).apply {
            textSize = 11.5f
            setTextColor(colors.textSecondary)
            maxLines = 1
        }
        textCol.addView(tvTitle)
        textCol.addView(tvSub)
        btnFavorite = iconButton("☆", accent) { toggleCurrentFavorite() }
        btnSlideshow = iconButton("▶ Slide", secondary) { toggleSlideshow() }
        topBar.addView(btnBack, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        topBar.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(btnFavorite, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        topBar.addView(btnSlideshow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)))
        root.addView(topBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        // Bottom Liquid-Glass Action Bar
        val bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8f), dp(8f), dp(8f), dp(10f))
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 80), ColorUtils.setAlphaComponent(colors.cardBg, 225), 0f, 1f, this@GalleryViewerActivity
            )
        }
        bottomBar.addView(actionPill("Info", colors.textPrimary) { showExifInfo() },
            LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(4f) })
        bottomBar.addView(actionPill("AI Vision", accent) { analyzeWithGemini() },
            LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(4f) })
        bottomBar.addView(actionPill("ChatBox", secondary) { sendToChatBox() },
            LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(4f) })
        bottomBar.addView(actionPill("Share", colors.textPrimary) {
            GalleryShareHelper.share(this, listOf(items[currentIndex]))
        }, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(4f) })
        bottomBar.addView(actionPill("Delete", ThemeManager.getThemeWarningColor()) { requestDeleteCurrent() },
            LinearLayout.LayoutParams(0, dp(48f), 1f))

        root.addView(bottomBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        setContentView(root)
        pager.scrollToPosition(currentIndex)
        updateHeaderFor(currentIndex)
    }

    private fun updateHeaderFor(pos: Int) {
        val item = items.getOrNull(pos) ?: return
        tvTitle.text = item.displayName
        val sizeStr = if (item.sizeBytes >= 1024L * 1024L) "${item.sizeBytes / (1024 * 1024)} MB" else "${item.sizeBytes / 1024} KB"
        val dateStr = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.dateAddedSeconds * 1000L))
        tvSub.text = "${pos + 1}/${items.size} · $dateStr · $sizeStr"
        val favs = prefs.getStringSet("gallery_favorite_uris", emptySet()).orEmpty()
        btnFavorite.text = if (item.uri.toString() in favs) "★" else "☆"
    }

    private fun toggleCurrentFavorite() {
        val item = items.getOrNull(currentIndex) ?: return
        val key = item.uri.toString()
        val favs = prefs.getStringSet("gallery_favorite_uris", emptySet()).orEmpty().toMutableSet()
        val added = if (key in favs) { favs.remove(key); false } else { favs.add(key); true }
        prefs.edit().putStringSet("gallery_favorite_uris", favs).apply()
        btnFavorite.text = if (added) "★" else "☆"
        Toast.makeText(this, if (added) "Added to favorites" else "Removed from favorites", Toast.LENGTH_SHORT).show()
    }

    private fun toggleSlideshow() {
        slideshowRunning = !slideshowRunning
        btnSlideshow.text = if (slideshowRunning) "❚❚ Stop" else "▶ Slide"
        handler.removeCallbacks(slideRunnable)
        if (slideshowRunning) handler.postDelayed(slideRunnable, 3200L)
    }

    private fun showExifInfo() {
        val item = items.getOrNull(currentIndex) ?: return
        val sb = StringBuilder()
        sb.appendLine("Name: ${item.displayName}")
        sb.appendLine("Type: ${item.mimeType ?: item.type.name}")
        sb.appendLine("URI: ${item.uri}")
        if (item.type == GalleryMediaType.IMAGE) {
            runCatching {
                contentResolver.openInputStream(item.uri)?.use { stream ->
                    val exif = ExifInterface(stream)
                    exif.getAttribute(ExifInterface.TAG_MODEL)?.let { sb.appendLine("Camera: $it") }
                    val w = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
                    val h = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
                    if (w > 0 && h > 0) sb.appendLine("Resolution: ${w}x${h}")
                    exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { sb.appendLine("Aperture: f/$it") }
                    exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)?.let { sb.appendLine("ISO: $it") }
                    exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { sb.appendLine("Captured: $it") }
                }
            }
        }
        PremiumDialog.create(this, "Media Info & EXIF", message = sb.toString().trim(), positiveText = "Close").show()
    }

    private fun analyzeWithGemini() {
        val item = items.getOrNull(currentIndex) ?: return
        val apiKey = runCatching { SkillHubStorage(this).getGeminiApiKey().orEmpty() }.getOrDefault("")
        if (apiKey.isBlank()) {
            Toast.makeText(this, "Configure a Gemini API key in Settings -> API Hub to analyze individual items.", Toast.LENGTH_LONG).show()
            return
        }
        PremiumDialog.confirm(
            this,
            "Analyze Selected Media?",
            "Send ONLY '${item.displayName}' to Gemini Vision for description & insights?",
            "Analyze",
            "Cancel",
            isDestructive = false
        ) { ok ->
            if (ok) {
                Toast.makeText(this, "Analyzing ${item.displayName}…", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val result = runCatching {
                        val doc = DocumentAnalysisClient.SelectedDocument(
                            item.uri,
                            item.displayName,
                            item.mimeType ?: if (item.type == GalleryMediaType.VIDEO) "video/mp4" else "image/jpeg"
                        )
                        DocumentAnalysisClient.analyze(
                            this@GalleryViewerActivity,
                            doc,
                            "Describe this media clearly, highlight key objects, text (if any), and suggested organization category.",
                            apiKey
                        )
                    }.getOrElse { "Analysis failed: ${it.message}" }
                    PremiumDialog.create(this@GalleryViewerActivity, "JARVIS Media Analysis", message = result, positiveText = "Close").show()
                }
            }
        }
    }

    private fun sendToChatBox() {
        val item = items.getOrNull(currentIndex) ?: return
        lifecycleScope.launch {
            runCatching {
                val doc = DocumentAnalysisClient.SelectedDocument(
                    item.uri,
                    item.displayName,
                    item.mimeType ?: if (item.type == GalleryMediaType.VIDEO) "video/mp4" else "image/jpeg"
                )
                val persisted = DocumentAnalysisClient.persistForChat(this@GalleryViewerActivity, doc)
                val pathNote = persisted.savedPath ?: item.uri.toString()
                JarvisApp.instance.chatRepository.addTurn(
                    "Sent from JARVIS Gallery: ${item.displayName}",
                    "Attached **${item.displayName}** from Gallery ([path]($pathNote)). Ask me to analyze, edit, share, or include it in a presentation or website."
                )
                Toast.makeText(this@GalleryViewerActivity, "Delivered ${item.displayName} to ChatBox", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this@GalleryViewerActivity, "Could not attach media: ${it.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun requestDeleteCurrent() {
        val item = items.getOrNull(currentIndex) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val pi = MediaStore.createDeleteRequest(contentResolver, listOf(item.uri))
                deleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            }.onFailure { fallbackDeleteDialog(item) }
        } else {
            fallbackDeleteDialog(item)
        }
    }

    private fun fallbackDeleteDialog(item: GalleryMediaItem) {
        PremiumDialog.confirm(
            this,
            "Delete Media?",
            "Remove '${item.displayName}' permanently from device storage?",
            "Delete",
            "Cancel",
            isDestructive = true
        ) { ok ->
            if (ok) {
                val deleted = runCatching { contentResolver.delete(item.uri, null, null) > 0 }.getOrDefault(false)
                if (deleted) {
                    items.removeAt(currentIndex)
                    pager.adapter?.notifyItemRemoved(currentIndex)
                    if (items.isEmpty()) finish() else updateHeaderFor(currentIndex.coerceAtMost(items.lastIndex))
                } else {
                    Toast.makeText(this, "Android restricted delete without MediaStore permission.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    inner class ViewerPagerAdapter : RecyclerView.Adapter<ViewerPagerAdapter.Holder>() {
        inner class Holder(val container: FrameLayout) : RecyclerView.ViewHolder(container)

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val fl = FrameLayout(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            return Holder(fl)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = items[position]
            holder.container.removeAllViews()
            if (item.type == GalleryMediaType.VIDEO) {
                val vv = VideoView(holder.container.context).apply {
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
                    setVideoURI(item.uri)
                    setOnPreparedListener { mp -> mp.isLooping = true; start() }
                    setOnClickListener { if (isPlaying) pause() else start() }
                }
                activeVideoView = vv
                holder.container.addView(vv)
            } else {
                val zoom = ZoomImageView(holder.container.context).apply {
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                holder.container.addView(zoom)
                lifecycleScope.launch {
                    val bmp = withContext(Dispatchers.IO) {
                        runCatching {
                            contentResolver.openInputStream(item.uri)?.use { stream ->
                                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                                BitmapFactory.decodeStream(stream, null, opts)
                            }
                        }.getOrNull()
                    }
                    if (bmp != null) zoom.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun iconButton(label: String, tint: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 15f
        gravity = Gravity.CENTER
        minWidth = dp(48f)
        minHeight = dp(48f)
        setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
        setTextColor(tint)
        setOnClickListener { ViewSprings.pop(it, 1f, 0.92f); onClick() }
    }

    private fun actionPill(label: String, tint: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 11.5f
        gravity = Gravity.CENTER
        minHeight = dp(48f)
        setTextColor(tint)
        typeface = JarvisFonts.body(this@GalleryViewerActivity)
        setOnClickListener { ViewSprings.pop(it, 1f, 0.92f); onClick() }
    }

    override fun onDestroy() {
        handler.removeCallbacks(slideRunnable)
        activeVideoView?.stopPlayback()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_URIS = "uris"
        private const val EXTRA_NAMES = "names"
        private const val EXTRA_MIMES = "mimes"
        private const val EXTRA_TYPES = "types"
        private const val EXTRA_SIZES = "sizes"
        private const val EXTRA_DATES = "dates"
        private const val EXTRA_INDEX = "index"

        fun launch(context: Context, items: List<GalleryMediaItem>, startIndex: Int) {
            val capped = items.take(200)
            val safeIdx = startIndex.coerceIn(0, (capped.size - 1).coerceAtLeast(0))
            val i = Intent(context, GalleryViewerActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_URIS, ArrayList(capped.map { it.uri.toString() }))
                putStringArrayListExtra(EXTRA_NAMES, ArrayList(capped.map { it.displayName }))
                putStringArrayListExtra(EXTRA_MIMES, ArrayList(capped.map { it.mimeType.orEmpty() }))
                putStringArrayListExtra(EXTRA_TYPES, ArrayList(capped.map { it.type.name }))
                putExtra(EXTRA_SIZES, capped.map { it.sizeBytes }.toLongArray())
                putExtra(EXTRA_DATES, capped.map { it.dateAddedSeconds }.toLongArray())
                putExtra(EXTRA_INDEX, safeIdx)
            }
            context.startActivity(i)
        }
    }
}
