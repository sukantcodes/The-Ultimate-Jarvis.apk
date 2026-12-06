package com.jarvis.assistant.gallery

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Size
import android.provider.MediaStore
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.glass.GlassBackdropView
import com.jarvis.assistant.ui.glass.ViewSprings
import com.jarvis.assistant.ui.premium.PremiumDialog
import com.jarvis.assistant.ui.premium.PremiumOptionList
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * JARVIS Gallery — Modern Black Liquid-Glass Media Experience.
 * Provides a 3-column RecyclerView grid, horizontal Album carousel, Android 14 selected-photos
 * management banner, search & multi-filter chips, multi-select actions, perceptual dHash
 * duplicate/similar cluster finder, ChatBox delivery, and full pinch-zoom/video viewer.
 */
class GalleryActivity : AppCompatActivity() {

    private lateinit var colors: ChatThemeColors
    private lateinit var thumbnailLoader: GalleryThumbnailLoader
    private var mediaObserver: GalleryMediaObserver? = null

    private lateinit var recycler: RecyclerView
    private lateinit var adapter: MediaGridAdapter
    private lateinit var tvSummary: TextView
    private lateinit var bannerLimited: TextView
    private lateinit var albumsRow: LinearLayout
    private lateinit var selectionActionBar: LinearLayout
    private lateinit var etSearch: EditText
    private lateinit var btnEnableCard: View
    private lateinit var contentContainer: LinearLayout

    private var activeSearch = ""
    private var selectedType: GalleryMediaType? = null
    private var selectedAlbum: String? = null
    private var dateWindowDays: Int? = null
    private var sortOrder = GallerySortOrder.NEWEST
    private var favoritesOnly = false
    private var sizeFilter = GallerySizeFilter.ALL
    private var formatFilter = GalleryFormatFilter.ALL
    private var selectionMode = false

    private var allLoadedItems: List<GalleryMediaItem> = emptyList()
    private var displayedItems: List<GalleryMediaItem> = emptyList()
    private val selectedItems = linkedMapOf<String, GalleryMediaItem>()

    private val prefs by lazy { getSharedPreferences("jarvis_gallery", MODE_PRIVATE) }
    private val backgroundRefreshEnabled: Boolean
        get() = prefs.getBoolean(GalleryRefreshScheduler.KEY_BACKGROUND_REFRESH, false)

    private val permissionRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val enabled = GalleryPermissionManager.hasAnyMediaAccess(this)
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        reloadMedia()
    }

    private val deleteRequestLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            selectedItems.clear()
            selectionMode = false
            Toast.makeText(this, "Selected media deleted", Toast.LENGTH_SHORT).show()
            reloadMedia()
        }
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        thumbnailLoader = GalleryThumbnailLoader(contentResolver)
        colors = ChatThemeColors.of(this)
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = ThemeManager.getThemeSecondaryColor()

        val root = FrameLayout(this)
        root.addView(GlassBackdropView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })

        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setPadding(dp(12f), dp(12f), dp(12f), dp(8f))
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnBack = TextView(this).apply {
            text = "←"
            textSize = 20f
            gravity = Gravity.CENTER
            minWidth = dp(48f)
            minHeight = dp(48f)
            setTextColor(colors.textPrimary)
            setOnClickListener { finish() }
        }
        val tvHeader = TextView(this).apply {
            text = "JARVIS Gallery"
            textSize = 20f
            typeface = JarvisFonts.display(this@GalleryActivity)
            setTextColor(colors.textPrimary)
        }
        val btnSimilar = pill("≈ Similar", secondary, colors.cardBg) { findSimilarMedia() }
        val btnMore = pill("Filters", accent, ColorUtils.setAlphaComponent(accent, 34)) { openFilterSheet() }
        val btnSelect = pill("Select", colors.textPrimary, colors.cardBg) {
            selectionMode = !selectionMode
            if (!selectionMode) selectedItems.clear()
            updateSelectionUi()
            adapter.notifyDataSetChanged()
        }
        topBar.addView(btnBack)
        topBar.addView(tvHeader, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(btnSimilar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(4f) })
        topBar.addView(btnMore, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(4f) })
        topBar.addView(btnSelect, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)))
        contentContainer.addView(topBar)

        // Android 14 Selected Photos Banner
        bannerLimited = TextView(this).apply {
            visibility = View.GONE
            text = "Partial Photo Access Active · Tap to select more or allow full access"
            textSize = 12f
            setTextColor(ThemeManager.getThemeWarningColor())
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            minHeight = dp(48f)
            gravity = Gravity.CENTER_VERTICAL
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(ThemeManager.getThemeWarningColor(), 95), colors.cardBg, 14f, 1f, this@GalleryActivity
            )
            setOnClickListener { permissionRequest.launch(GalleryPermissionManager.requiredPermissions()) }
        }
        contentContainer.addView(bannerLimited, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6f)
        })

        // Search input
        etSearch = EditText(this).apply {
            hint = "Search photos, screenshots, videos..."
            setHintTextColor(colors.textSecondary)
            setTextColor(colors.textPrimary)
            textSize = 13.5f
            isSingleLine = true
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 75), colors.cardBg, 14f, 1f, this@GalleryActivity
            )
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    activeSearch = s?.toString().orEmpty()
                    applyFiltersAndRender()
                }
            })
        }
        contentContainer.addView(etSearch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8f)
        })

        // Horizontal Album Carousel
        val albumsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        albumsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8f), 0, dp(6f))
        }
        albumsScroll.addView(albumsRow)
        contentContainer.addView(albumsScroll)

        tvSummary = TextView(this).apply {
            textSize = 12f
            setTextColor(colors.textSecondary)
            setPadding(dp(4f), 0, dp(4f), dp(6f))
        }
        contentContainer.addView(tvSummary)

        // Enable Permission Card (only shown when no media permission)
        btnEnableCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(18f), dp(18f), dp(18f), dp(18f))
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 95), colors.cardBg, 18f, 1.2f, this@GalleryActivity
            )
            addView(TextView(this@GalleryActivity).apply {
                text = "Connect Your Device Media"
                textSize = 16f
                typeface = JarvisFonts.display(this@GalleryActivity)
                setTextColor(colors.textPrimary)
            })
            addView(TextView(this@GalleryActivity).apply {
                text = "JARVIS Gallery indexes locally on-device with zero automatic cloud uploads. Grant Photos & Videos permission to unlock albums, AI similarity finder, and ChatBox handoff."
                textSize = 13f
                setTextColor(colors.textSecondary)
                setPadding(0, dp(6f), 0, dp(12f))
            })
            addView(pill("Grant Media Access", accent, colors.bg) {
                if (GalleryPermissionManager.requiredPermissions().any { shouldShowRequestPermissionRationale(it) } ||
                    !GalleryPermissionManager.hasAnyMediaAccess(this@GalleryActivity)
                ) {
                    permissionRequest.launch(GalleryPermissionManager.requiredPermissions())
                } else {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)))
        }
        contentContainer.addView(btnEnableCard)

        // 3-Column RecyclerView Grid
        adapter = MediaGridAdapter()
        recycler = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@GalleryActivity, 3)
            adapter = this@GalleryActivity.adapter
            setHasFixedSize(true)
            itemAnimator = null
        }
        contentContainer.addView(recycler, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Multi-Select Bottom Action Bar
        selectionActionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            gravity = Gravity.CENTER
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(accent, 95), colors.cardBg, 16f, 1f, this@GalleryActivity
            )
        }
        selectionActionBar.addView(pill("All", colors.textPrimary, colors.bg) {
            if (selectedItems.size == displayedItems.size) selectedItems.clear()
            else displayedItems.forEach { selectedItems[it.uri.toString()] = it }
            updateSelectionUi()
            adapter.notifyDataSetChanged()
        }, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(4f) })
        selectionActionBar.addView(pill("★ Fav", accent, colors.bg) {
            val favs = favoriteUris().toMutableSet()
            selectedItems.values.forEach { favs.add(it.uri.toString()) }
            prefs.edit().putStringSet(KEY_FAVORITES, favs).apply()
            Toast.makeText(this, "Favorited ${selectedItems.size} items", Toast.LENGTH_SHORT).show()
            applyFiltersAndRender()
        }, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(4f) })
        selectionActionBar.addView(pill("ChatBox", secondary, colors.bg) { sendSelectedToChatBox() },
            LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(4f) })
        selectionActionBar.addView(pill("Share", colors.textPrimary, colors.bg) {
            GalleryShareHelper.share(this, selectedItems.values.toList())
        }, LinearLayout.LayoutParams(0, dp(48f), 1f).apply { marginEnd = dp(4f) })
        selectionActionBar.addView(pill("Delete", ThemeManager.getThemeWarningColor(), colors.bg) { requestBulkDelete() },
            LinearLayout.LayoutParams(0, dp(48f), 1f))
        contentContainer.addView(selectionActionBar)

        root.addView(contentContainer)
        setContentView(root)
        reloadMedia()
    }

    override fun onStart() {
        super.onStart()
        if (GalleryPermissionManager.hasAnyMediaAccess(this) && mediaObserver == null) {
            mediaObserver = GalleryMediaObserver.register(contentResolver) { reloadMedia() }
        }
    }

    override fun onStop() {
        mediaObserver?.unregister(contentResolver)
        mediaObserver = null
        super.onStop()
    }

    override fun onDestroy() {
        thumbnailLoader.shutdown()
        super.onDestroy()
    }

    private fun reloadMedia() {
        val hasAccess = GalleryPermissionManager.hasAnyMediaAccess(this)
        if (!hasAccess) {
            btnEnableCard.visibility = View.VISIBLE
            recycler.visibility = View.GONE
            bannerLimited.visibility = View.GONE
            tvSummary.text = "Media permission required"
            return
        }
        btnEnableCard.visibility = View.GONE
        recycler.visibility = View.VISIBLE
        bannerLimited.visibility = if (
            GalleryPermissionManager.hasSelectedVisualAccess(this) && !GalleryPermissionManager.hasFullImageAccess(this)
        ) View.VISIBLE else View.GONE

        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                MediaStoreGalleryRepository(contentResolver).loadRecent(limit = 500)
            }
            allLoadedItems = loaded
            buildAlbumChips(loaded)
            applyFiltersAndRender()
        }
    }

    private fun buildAlbumChips(items: List<GalleryMediaItem>) {
        albumsRow.removeAllViews()
        val accent = ThemeManager.getThemeAccentColor()
        val counts = items.mapNotNull { it.albumName }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.take(8).map { it.key to it.value }

        fun addAlbumChip(label: String, albumValue: String?, isFavToggle: Boolean = false) {
            val active = if (isFavToggle) favoritesOnly else (!favoritesOnly && selectedAlbum == albumValue)
            val fill = if (active) ColorUtils.setAlphaComponent(accent, 44) else colors.cardBg
            val stroke = if (active) accent else colors.textSecondary
            albumsRow.addView(
                pill(label, stroke, fill) {
                    if (isFavToggle) {
                        favoritesOnly = !favoritesOnly
                        if (favoritesOnly) selectedAlbum = null
                    } else {
                        favoritesOnly = false
                        selectedAlbum = albumValue
                    }
                    buildAlbumChips(allLoadedItems)
                    applyFiltersAndRender()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48f)).apply { marginEnd = dp(6f) }
            )
        }

        addAlbumChip("All (${items.size})", null)
        addAlbumChip("★ Favorites (${favoriteUris().size})", "__fav__", isFavToggle = true)
        counts.forEach { (album, cnt) -> addAlbumChip("$album ($cnt)", album) }
    }

    private fun applyFiltersAndRender() {
        val q = activeSearch.trim()
        val favs = favoriteUris()
        val cutoff = dateWindowDays?.let { (System.currentTimeMillis() / 1000L) - it * 86400L }

        val filtered = allLoadedItems.filter { item ->
            (q.isEmpty() || item.displayName.contains(q, ignoreCase = true) || (item.albumName?.contains(q, ignoreCase = true) == true)) &&
                (selectedType == null || item.type == selectedType) &&
                (selectedAlbum == null || item.albumName == selectedAlbum) &&
                (cutoff == null || item.dateAddedSeconds >= cutoff) &&
                (!favoritesOnly || item.uri.toString() in favs) &&
                sizeFilter.matches(item.sizeBytes) &&
                formatFilter.matches(item.displayName, item.mimeType)
        }.let { list ->
            when (sortOrder) {
                GallerySortOrder.NEWEST -> list.sortedByDescending { it.dateAddedSeconds }
                GallerySortOrder.OLDEST -> list.sortedBy { it.dateAddedSeconds }
                GallerySortOrder.NAME -> list.sortedBy { it.displayName.lowercase() }
                GallerySortOrder.LARGEST -> list.sortedByDescending { it.sizeBytes }
            }
        }

        displayedItems = filtered
        val totalMb = filtered.sumOf { it.sizeBytes } / (1024L * 1024L)
        tvSummary.text = "${filtered.size} item(s) · ~$totalMb MB · Sort: ${sortOrder.name.lowercase()}"
        adapter.notifyDataSetChanged()
        updateSelectionUi()
    }

    private fun findSimilarMedia() {
        val photos = displayedItems.filter { it.type == GalleryMediaType.IMAGE }.take(120)
        if (photos.size < 2) {
            Toast.makeText(this, "Need at least 2 images in view to detect similarity.", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Computing perceptual hashes (dHash) on ${photos.size} photos…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val groups = withContext(Dispatchers.IO) {
                val hashed = photos.mapNotNull { item ->
                    val bmp = runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            contentResolver.loadThumbnail(item.uri, Size(64, 64), null)
                        } else {
                            @Suppress("DEPRECATION")
                            MediaStore.Images.Thumbnails.getThumbnail(contentResolver, item.id, MediaStore.Images.Thumbnails.MICRO_KIND, null)
                        }
                    }.getOrNull() ?: return@mapNotNull null
                    val h = GallerySimilarityFinder.computeDHash(bmp)
                    item to h
                }
                GallerySimilarityFinder.clusterSimilar(hashed)
            }
            if (groups.isEmpty()) {
                Toast.makeText(this@GalleryActivity, "No visually similar or duplicate photos detected!", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val msg = buildString {
                appendLine("Found ${groups.size} similar/duplicate photo cluster(s):")
                groups.take(10).forEachIndexed { idx, g ->
                    val kb = g.reclaimableBytes / 1024L
                    appendLine("${idx + 1}. ${g.items.first().displayName} (${g.items.size} similar shots · ~$kb KB reclaimable)")
                }
            }.trim()
            PremiumDialog.confirm(
                this@GalleryActivity,
                "Similar & Duplicate Photos",
                msg,
                "Select Redundant Copies",
                "Close",
                isDestructive = false
            ) { selectExtras ->
                if (selectExtras) {
                    selectionMode = true
                    selectedItems.clear()
                    groups.forEach { grp ->
                        grp.items.drop(1).forEach { extra -> selectedItems[extra.uri.toString()] = extra }
                    }
                    updateSelectionUi()
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    private fun openFilterSheet() {
        val options = listOf(
            PremiumOptionList.Option("type_all", "Media: All Types", "Photos and Videos"),
            PremiumOptionList.Option("type_img", "Media: Photos Only", "Images, Screenshots, Memes"),
            PremiumOptionList.Option("type_vid", "Media: Videos Only", "Clips & Recordings"),
            PremiumOptionList.Option("sort_newest", "Sort: Newest First", "Most recently captured/added"),
            PremiumOptionList.Option("sort_largest", "Sort: Largest Files First", "Find storage-heavy media"),
            PremiumOptionList.Option("sort_name", "Sort: Name (A-Z)", "Alphabetical"),
            PremiumOptionList.Option("bg_refresh", "Background Gallery Refresh: ${if (backgroundRefreshEnabled) "ON" else "OFF"}", "Periodic local index sync"),
            PremiumOptionList.Option("reset", "Reset All Filters", "Show entire accessible gallery")
        )
        val view = PremiumOptionList(this, options, null).onSelect { chosen ->
            when (chosen.id) {
                "type_all" -> selectedType = null
                "type_img" -> selectedType = GalleryMediaType.IMAGE
                "type_vid" -> selectedType = GalleryMediaType.VIDEO
                "sort_newest" -> sortOrder = GallerySortOrder.NEWEST
                "sort_largest" -> sortOrder = GallerySortOrder.LARGEST
                "sort_name" -> sortOrder = GallerySortOrder.NAME
                "bg_refresh" -> GalleryRefreshScheduler.setEnabled(this, !backgroundRefreshEnabled)
                "reset" -> {
                    selectedType = null; selectedAlbum = null; dateWindowDays = null
                    favoritesOnly = false; sizeFilter = GallerySizeFilter.ALL; formatFilter = GalleryFormatFilter.ALL
                }
            }
            applyFiltersAndRender()
        }.view
        PremiumDialog.create(this, "Gallery Filters & Sort", customView = view, negativeText = "Close").show()
    }

    private fun sendSelectedToChatBox() {
        val chosen = selectedItems.values.toList()
        if (chosen.isEmpty()) return
        val summary = chosen.joinToString("\n") { "- ${it.displayName} (${it.uri})" }
        JarvisApp.instance.chatRepository.addTurn(
            "Shared ${chosen.size} media item(s) from JARVIS Gallery",
            "Selected from Gallery:\n$summary\n\nAsk me to summarize, compare, or build a presentation with these."
        )
        Toast.makeText(this, "Sent ${chosen.size} item(s) to ChatBox", Toast.LENGTH_SHORT).show()
    }

    private fun requestBulkDelete() {
        val uris = selectedItems.values.map { it.uri }
        if (uris.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val pi = MediaStore.createDeleteRequest(contentResolver, uris)
                deleteRequestLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            }.onFailure { Toast.makeText(this, "System delete request failed", Toast.LENGTH_SHORT).show() }
        } else {
            PremiumDialog.confirm(
                this,
                "Delete ${uris.size} Media Item(s)?",
                "This permanently deletes the selected photos/videos from your device.",
                "Delete",
                "Cancel",
                isDestructive = true
            ) { ok ->
                if (ok) {
                    var count = 0
                    uris.forEach { if (runCatching { contentResolver.delete(it, null, null) > 0 }.getOrDefault(false)) count++ }
                    Toast.makeText(this, "Deleted $count item(s)", Toast.LENGTH_SHORT).show()
                    selectedItems.clear()
                    selectionMode = false
                    reloadMedia()
                }
            }
        }
    }

    private fun updateSelectionUi() {
        selectionActionBar.visibility = if (selectionMode || selectedItems.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun favoriteUris(): Set<String> = prefs.getStringSet(KEY_FAVORITES, emptySet()).orEmpty()

    inner class MediaGridAdapter : RecyclerView.Adapter<MediaGridAdapter.TileHolder>() {
        inner class TileHolder(
            val frame: FrameLayout,
            val image: ImageView,
            val badge: TextView,
            val check: TextView
        ) : RecyclerView.ViewHolder(frame)

        override fun getItemCount(): Int = displayedItems.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TileHolder {
            val side = (parent.measuredWidth.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) / 3 - dp(6f)
            val card = FrameLayout(parent.context).apply {
                layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, side.coerceAtLeast(dp(105f))).apply {
                    setMargins(dp(3f), dp(3f), dp(3f), dp(3f))
                }
                background = ThemeManager.createDynamicCardDrawable(
                    ColorUtils.setAlphaComponent(ThemeManager.getThemeAccentColor(), 55), colors.cardBg, 12f, 1f, parent.context
                )
                clipToPadding = true
            }
            val iv = ImageView(parent.context).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            val badge = TextView(parent.context).apply {
                textSize = 10.5f
                setPadding(dp(6f), dp(3f), dp(6f), dp(3f))
                setTextColor(colors.textPrimary)
                background = ThemeManager.createDynamicCardDrawable(
                    colors.textSecondary, ColorUtils.setAlphaComponent(colors.bg, 195), 8f, 0.8f, parent.context
                )
            }
            val check = TextView(parent.context).apply {
                textSize = 13f
                gravity = Gravity.CENTER
                minWidth = dp(28f)
                minHeight = dp(28f)
                setTextColor(colors.textPrimary)
                background = ThemeManager.createDynamicCardDrawable(
                    ThemeManager.getThemeAccentColor(), ColorUtils.setAlphaComponent(colors.bg, 210), 14f, 1.2f, parent.context
                )
                visibility = View.GONE
            }
            card.addView(iv)
            card.addView(badge, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
                setMargins(dp(5f), dp(5f), dp(5f), dp(5f))
            })
            card.addView(check, FrameLayout.LayoutParams(dp(28f), dp(28f), Gravity.TOP or Gravity.END).apply {
                setMargins(dp(5f), dp(5f), dp(5f), dp(5f))
            })
            return TileHolder(card, iv, badge, check)
        }

        override fun onBindViewHolder(holder: TileHolder, position: Int) {
            val item = displayedItems[position]
            thumbnailLoader.load(item, holder.image)
            val isFav = item.uri.toString() in favoriteUris()
            holder.badge.text = when {
                item.type == GalleryMediaType.VIDEO -> "▶ ${(item.durationMs ?: 0L) / 1000}s"
                isFav -> "★"
                else -> item.displayName.substringAfterLast('.', "").uppercase().take(4)
            }
            holder.badge.visibility = if (holder.badge.text.isNotEmpty()) View.VISIBLE else View.GONE

            val selected = selectedItems.containsKey(item.uri.toString())
            holder.check.visibility = if (selectionMode || selected) View.VISIBLE else View.GONE
            holder.check.text = if (selected) "✓" else ""

            holder.frame.setOnClickListener {
                if (selectionMode) {
                    val key = item.uri.toString()
                    if (selectedItems.containsKey(key)) selectedItems.remove(key) else selectedItems[key] = item
                    updateSelectionUi()
                    notifyItemChanged(position)
                } else {
                    GalleryViewerActivity.launch(this@GalleryActivity, displayedItems, position)
                }
            }
            holder.frame.setOnLongClickListener {
                selectionMode = true
                selectedItems[item.uri.toString()] = item
                updateSelectionUi()
                notifyDataSetChanged()
                true
            }
        }
    }

    private fun pill(label: String, strokeColor: Int, fillColor: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 11.5f
            gravity = Gravity.CENTER
            minWidth = dp(48f)
            minHeight = dp(48f)
            setPadding(dp(11f), dp(4f), dp(11f), dp(4f))
            setTextColor(strokeColor)
            typeface = JarvisFonts.body(this@GalleryActivity)
            background = ThemeManager.createDynamicCardDrawable(
                ColorUtils.setAlphaComponent(strokeColor, 90), fillColor, 14f, 1f, this@GalleryActivity
            )
            setOnClickListener { ViewSprings.pop(it, 1f, 0.94f); onClick() }
        }

    companion object {
        private const val KEY_ENABLED = "gallery_access_enabled"
        private const val KEY_FAVORITES = "gallery_favorite_uris"
    }
}
