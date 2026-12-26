package com.jarvis.assistant.ui.home

import android.animation.ValueAnimator
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.setPadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.jarvis.assistant.BuildConfig
import com.jarvis.assistant.R
import com.jarvis.assistant.databinding.FragmentUpdatesBinding
import com.jarvis.assistant.ui.chat.ChatThemeColors
import com.jarvis.assistant.ui.chat.GlassMotion
import com.jarvis.assistant.ui.chat.liquid.LiquidMotion
import com.jarvis.assistant.ui.glass.DockPods
import com.jarvis.assistant.ui.glass.GlassMode
import com.jarvis.assistant.ui.glass.LiquidTouch
import com.jarvis.assistant.ui.settings.SoftwareUpdatesActivity
import com.jarvis.assistant.updates.OtaFormat
import com.jarvis.assistant.updates.OtaManager
import com.jarvis.assistant.updates.OtaState
import com.jarvis.assistant.updates.WorkSpaceInstalledInfo
import com.jarvis.assistant.updates.WorkSpaceLauncher
import com.jarvis.assistant.updates.WorkSpaceOtaManager
import com.jarvis.assistant.updates.WorkSpaceOtaState
import com.jarvis.assistant.util.JarvisFonts
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

class UpdatesFragment : Fragment() {

    private var _binding: FragmentUpdatesBinding? = null
    private val binding get() = _binding!!

    private var heroBadge: TextView? = null
    private var heroTitle: TextView? = null
    private var heroSubtitle: TextView? = null
    private var heroMeta: TextView? = null
    private var heroProgress: ProgressBar? = null
    private var heroProgressWrap: View? = null
    private var heroPrimaryBtn: TextView? = null
    private var heroSecondaryBtn: TextView? = null
    private var heroWsRow: View? = null
    private var heroWsLabel: TextView? = null
    private var heroProgressAnimator: ValueAnimator? = null

    private var highlightsBody: LinearLayout? = null
    private var highlightsActionLabel: TextView? = null
    private var highlightsChevron: ImageView? = null
    private var highlightsExpanded = true
    private var didStagger = false

    private val progressEase = PathInterpolator(0.2f, 0f, 0f, 1f)

    private enum class Tone { ACCENT, SECONDARY, SUCCESS, WARNING }

    private data class FeatureNotice(
        val category: String,
        val title: String,
        val details: String,
        val tone: Tone,
        val tag: String = "NEW"
    )

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentUpdatesBinding.inflate(inflater, container, false)
        renderVersionBadge()
        buildContent()
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        ThemeManager.applyFragmentBackground(binding.root)
        OtaManager.restoreAsync(requireContext().applicationContext)
        WorkSpaceOtaManager.refreshInstalledStatus(requireContext().applicationContext)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { OtaManager.state.collect { renderHeroState(it) } }
                launch { WorkSpaceOtaManager.state.collect { renderWorkSpaceLine(it, WorkSpaceOtaManager.installed.value) } }
                launch { WorkSpaceOtaManager.installed.collect { renderWorkSpaceLine(WorkSpaceOtaManager.state.value, it) } }
            }
        }
    }

    private fun renderVersionBadge() {
        val badge = binding.tvVersionBadge
        badge.text = getString(R.string.ota_version_pill, BuildConfig.VERSION_NAME)
        badge.typeface = JarvisFonts.semibold
        badge.contentDescription = getString(R.string.updates_version_cd, BuildConfig.VERSION_NAME)
        if (GlassMode.plain()) badge.setBackgroundResource(R.drawable.bg_updates_version_pill)
        DockPods.install(badge, heightDp = 30f, maxWidthDp = 240f, padDp = 0f, interactive = false, group = "updates")
    }

    private fun resolveTone(tone: Tone): Int {
        val ctx = requireContext()
        return when (tone) {
            Tone.ACCENT -> ChatThemeColors.accent(ctx)
            Tone.SECONDARY -> ChatThemeColors.secondary(ctx)
            Tone.SUCCESS -> ChatThemeColors.success(ctx)
            Tone.WARNING -> ChatThemeColors.warning(ctx)
        }
    }

    private fun buildContent() {
        val list = binding.updatesList
        list.removeAllViews()
        val animatedItems = ArrayList<View>()

        val heroCard = createHeroStatusCard()
        list.addView(heroCard)
        animatedItems += heroCard

        val updates = featureNotices()
        val toggleHeader = createHighlightsHeader(updates.size)
        list.addView(toggleHeader)
        animatedItems += toggleHeader

        val body = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (highlightsExpanded) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        var currentCategory: String? = null
        updates.forEach { item ->
            val toneColor = resolveTone(item.tone)
            if (item.category != currentCategory) {
                currentCategory = item.category
                val header = createCategoryHeader(item.category, toneColor)
                body.addView(header)
                if (animatedItems.size < 8) animatedItems += header
            }
            val card = createUpdateCard(item, toneColor)
            body.addView(card)
            if (animatedItems.size < 8) animatedItems += card
        }
        highlightsBody = body
        list.addView(body)

        renderHeroState(OtaManager.state.value)
        renderWorkSpaceLine(WorkSpaceOtaManager.state.value, WorkSpaceOtaManager.installed.value)

        if (!didStagger) {
            didStagger = true
            list.post {
                if (_binding != null) {
                    LiquidMotion.staggerIn(animatedItems, startDelayMs = 20L, stepMs = 38L, riseDp = 12f)
                }
            }
        }
    }

    private fun createHeroStatusCard(): View {
        val ctx = requireContext()
        val accent = ChatThemeColors.accent(ctx)
        val glassStart = ChatThemeColors.attr(ctx, R.attr.themeCardGlassStart, ChatThemeColors.sheetCardFillColor(ctx))
        val glassEnd = ChatThemeColors.attr(ctx, R.attr.themeCardGlassEnd, ChatThemeColors.sheetCardFillColor(ctx))

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(glassStart, glassEnd)
            ).apply {
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 110))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
            elevation = if (GlassMode.plain()) dp(4).toFloat() else 0f
        }

        val topRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val eyebrow = TextView(ctx).apply {
            text = getString(R.string.updates_hero_eyebrow)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            letterSpacing = 0.14f
            typeface = JarvisFonts.semibold
            setTextColor(accent)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val badge = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = JarvisFonts.semibold
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        topRow.addView(eyebrow)
        topRow.addView(badge)

        val title = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = JarvisFonts.bold
            setTextColor(ChatThemeColors.textPrimary(ctx))
            setPadding(0, dp(12), 0, dp(4))
        }
        val subtitle = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = JarvisFonts.regular
            setTextColor(ChatThemeColors.textSecondary(ctx))
            setLineSpacing(0f, 1.35f)
        }
        val meta = TextView(ctx).apply {
            text = getString(R.string.updates_hero_installed_meta, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = JarvisFonts.medium
            setTextColor(ChatThemeColors.textMuted(ctx))
            setPadding(0, dp(8), 0, 0)
        }

        val progress = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressDrawable = roundedProgressDrawable(
                accent,
                ColorUtils.setAlphaComponent(ChatThemeColors.textMuted(ctx), 52)
            )
            indeterminateTintList = ColorStateList.valueOf(accent)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8)
            )
        }
        val progressWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(12), 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(progress)
        }

        val stackActions = com.jarvis.assistant.updates.UpdatesLayoutRules.shouldStackHeroActions(
            ctx.resources.configuration.screenWidthDp,
            ctx.resources.configuration.fontScale
        )
        val actionRow = LinearLayout(ctx).apply {
            orientation = if (stackActions) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        val primary = TextView(ctx).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.onAccent(ctx, accent))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = ChatThemeColors.pillDrawable(ctx, startColor = accent, cornerRadiusDp = 16f)
            isClickable = true
            isFocusable = true
            layoutParams = if (stackActions) {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            } else {
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            setOnClickListener { onHeroPrimary() }
        }
        val secondary = TextView(ctx).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = JarvisFonts.medium
            setTextColor(ChatThemeColors.textPrimary(ctx))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            text = getString(R.string.updates_hero_btn_details)
            background = ChatThemeColors.pillDrawable(
                ctx,
                startColor = ChatThemeColors.chipBg(ctx),
                cornerRadiusDp = 16f,
                strokeColor = ChatThemeColors.cardBorder(ctx),
                strokeWidthDp = 1f
            )
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            layoutParams = if (stackActions) {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(8) }
            } else {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginStart = dp(8) }
            }
            setOnClickListener { openSoftwareUpdates() }
        }
        LiquidMotion.pressFeel(primary)
        LiquidMotion.pressFeel(secondary)
        actionRow.addView(primary)
        actionRow.addView(secondary)

        val wsDivider = View(ctx).apply {
            setBackgroundColor(ColorUtils.setAlphaComponent(ChatThemeColors.cardBorder(ctx), 110))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { topMargin = dp(14) }
        }
        val wsRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(2), dp(6), dp(2), dp(2))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                WorkSpaceLauncher.openOrOfferInstall(requireContext())
            }
        }
        val wsText = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = JarvisFonts.medium
            setTextColor(ChatThemeColors.textSecondary(ctx))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val wsArrow = ImageView(ctx).apply {
            setImageDrawable(ContextCompat.getDrawable(ctx, R.drawable.ic_arrow_right))
            imageTintList = ColorStateList.valueOf(ChatThemeColors.textMuted(ctx))
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) }
        }
        LiquidMotion.pressFeel(wsRow)
        wsRow.addView(wsText)
        wsRow.addView(wsArrow)

        card.addView(topRow)
        card.addView(title)
        card.addView(subtitle)
        card.addView(meta)
        card.addView(progressWrap)
        card.addView(actionRow)
        card.addView(wsDivider)
        card.addView(wsRow)
        LiquidTouch.decorate(card, dp(22).toFloat(), 0.5f)

        heroBadge = badge
        heroTitle = title
        heroSubtitle = subtitle
        heroMeta = meta
        heroProgress = progress
        heroProgressWrap = progressWrap
        heroPrimaryBtn = primary
        heroSecondaryBtn = secondary
        heroWsRow = wsRow
        heroWsLabel = wsText
        return card
    }

    private fun renderHeroState(state: OtaState) {
        val ctx = context ?: return
        val badge = heroBadge ?: return
        val title = heroTitle ?: return
        val subtitle = heroSubtitle ?: return
        val meta = heroMeta ?: return
        val progress = heroProgress ?: return
        val progressWrap = heroProgressWrap ?: return
        val primary = heroPrimaryBtn ?: return
        val secondary = heroSecondaryBtn ?: return

        val accent = ChatThemeColors.accent(ctx)
        val success = ChatThemeColors.success(ctx)
        val warning = ChatThemeColors.warning(ctx)
        val error = ChatThemeColors.error(ctx)

        meta.text = getString(R.string.updates_hero_installed_meta, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        primary.isEnabled = true
        primary.alpha = 1f
        secondary.visibility = View.GONE

        when (state) {
            OtaState.Idle -> {
                applyPill(badge, getString(R.string.updates_hero_badge_idle), accent)
                title.text = getString(R.string.updates_hero_title_default)
                subtitle.text = getString(R.string.updates_hero_sub_default)
                primary.text = getString(R.string.updates_hero_btn_check)
                secondary.visibility = View.VISIBLE
                GlassMotion.setExpanded(progressWrap, show = false, animate = true)
            }
            OtaState.Checking -> {
                applyPill(badge, getString(R.string.updates_hero_badge_checking), accent)
                title.text = getString(R.string.ota_status_checking)
                subtitle.text = getString(R.string.updates_hero_sub_checking)
                primary.text = getString(R.string.updates_hero_btn_open_updates)
                showIndeterminateProgress(progressWrap, progress)
            }
            is OtaState.UpToDate -> {
                applyPill(badge, getString(R.string.updates_hero_badge_uptodate), success)
                title.text = getString(R.string.ota_status_uptodate)
                subtitle.text = state.message.ifBlank { getString(R.string.updates_hero_sub_uptodate) }
                primary.text = getString(R.string.updates_hero_btn_check)
                secondary.visibility = View.VISIBLE
                GlassMotion.setExpanded(progressWrap, show = false, animate = true)
            }
            is OtaState.Available -> {
                applyPill(badge, getString(R.string.updates_hero_badge_available), accent)
                title.text = getString(R.string.ota_status_available, state.release.versionName)
                subtitle.text = getString(
                    R.string.updates_hero_sub_available,
                    state.release.versionName,
                    OtaFormat.bytes(state.release.sizeBytes)
                )
                primary.text = getString(R.string.updates_hero_btn_update)
                secondary.visibility = View.VISIBLE
                GlassMotion.setExpanded(progressWrap, show = false, animate = true)
            }
            is OtaState.Downloading -> {
                val percent = OtaFormat.percent(state.bytes, state.total).coerceIn(0, 100)
                applyPill(badge, getString(R.string.updates_hero_badge_downloading, percent), accent)
                title.text = getString(R.string.ota_status_downloading, state.release.versionName)
                subtitle.text = state.note?.takeIf { it.isNotBlank() } ?: getString(
                    R.string.updates_hero_sub_downloading,
                    percent,
                    OtaFormat.bytes(state.bytes),
                    OtaFormat.bytes(state.total)
                )
                primary.text = getString(R.string.updates_hero_btn_open_updates)
                showDeterminateProgress(progressWrap, progress, percent)
            }
            is OtaState.Verifying -> {
                applyPill(badge, getString(R.string.updates_hero_badge_verifying), accent)
                title.text = getString(R.string.ota_status_verifying)
                subtitle.text = getString(R.string.updates_hero_sub_verifying)
                primary.text = getString(R.string.updates_hero_btn_open_updates)
                showIndeterminateProgress(progressWrap, progress)
            }
            is OtaState.Ready -> {
                applyPill(badge, getString(R.string.updates_hero_badge_ready), success)
                title.text = getString(R.string.ota_status_ready, state.release.versionName)
                subtitle.text = getString(R.string.updates_hero_sub_ready, state.release.versionName)
                primary.text = getString(R.string.updates_hero_btn_install)
                secondary.visibility = View.VISIBLE
                GlassMotion.setExpanded(progressWrap, show = false, animate = true)
            }
            is OtaState.NeedsInstallPermission -> {
                applyPill(badge, getString(R.string.updates_hero_badge_permission), warning)
                title.text = getString(R.string.ota_status_permission)
                subtitle.text = getString(R.string.updates_hero_sub_permission)
                primary.text = getString(R.string.updates_hero_btn_open_updates)
                GlassMotion.setExpanded(progressWrap, show = false, animate = true)
            }
            is OtaState.Installing -> {
                applyPill(badge, getString(R.string.updates_hero_badge_installing), accent)
                title.text = getString(R.string.ota_status_installing)
                subtitle.text = getString(R.string.updates_hero_sub_installing)
                primary.text = getString(R.string.updates_hero_btn_open_updates)
                showIndeterminateProgress(progressWrap, progress)
            }
            is OtaState.Failed -> {
                applyPill(badge, getString(R.string.updates_hero_badge_failed), error)
                title.text = getString(R.string.ota_status_failed)
                subtitle.text = state.message
                primary.text = if (state.canRetry && state.release != null) {
                    getString(R.string.updates_hero_btn_update)
                } else {
                    getString(R.string.updates_hero_btn_check)
                }
                secondary.visibility = View.VISIBLE
                GlassMotion.setExpanded(progressWrap, show = false, animate = true)
            }
        }
    }

    private fun renderWorkSpaceLine(state: WorkSpaceOtaState, installed: WorkSpaceInstalledInfo) {
        val ctx = context ?: return
        val label = heroWsLabel ?: return
        val summary = when (state) {
            is WorkSpaceOtaState.Downloading -> {
                val pct = OtaFormat.percent(state.bytes, state.total).coerceIn(0, 100)
                getString(R.string.updates_hero_ws_downloading, pct)
            }
            is WorkSpaceOtaState.UpdateAvailable -> getString(R.string.updates_hero_ws_update, state.release.versionName)
            is WorkSpaceOtaState.NotInstalledAvailable -> getString(R.string.updates_hero_ws_not_installed)
            is WorkSpaceOtaState.InstalledReady -> {
                val ver = state.installed.versionName ?: state.release?.versionName ?: getString(R.string.ws_ota_unknown_version)
                getString(R.string.updates_hero_ws_installed, ver)
            }
            else -> if (installed.installed) {
                getString(R.string.updates_hero_ws_installed, installed.versionName ?: getString(R.string.ws_ota_unknown_version))
            } else {
                getString(R.string.updates_hero_ws_not_installed)
            }
        }
        label.text = getString(R.string.updates_hero_ws_prefix) + " · " + summary
        heroWsRow?.contentDescription = label.text
    }

    private fun onHeroPrimary() {
        val ctx = context ?: return
        val app = ctx.applicationContext
        when (val state = OtaManager.state.value) {
            is OtaState.Available -> viewLifecycleOwner.lifecycleScope.launch { OtaManager.download(app) }
            is OtaState.Ready -> {
                if (ctx.packageManager.canRequestPackageInstalls()) {
                    viewLifecycleOwner.lifecycleScope.launch { OtaManager.install(app) }
                } else {
                    openSoftwareUpdates()
                }
            }
            is OtaState.Failed -> {
                if (state.canRetry && state.release != null) {
                    viewLifecycleOwner.lifecycleScope.launch { OtaManager.download(app) }
                } else {
                    viewLifecycleOwner.lifecycleScope.launch { OtaManager.check(app, manual = true) }
                }
            }
            OtaState.Idle, is OtaState.UpToDate -> {
                viewLifecycleOwner.lifecycleScope.launch { OtaManager.check(app, manual = true) }
            }
            else -> openSoftwareUpdates()
        }
    }

    private fun openSoftwareUpdates() {
        startActivity(Intent(requireContext(), SoftwareUpdatesActivity::class.java))
    }

    private fun applyPill(view: TextView, text: String, tone: Int) {
        val ctx = view.context
        view.text = text
        view.setTextColor(ChatThemeColors.readableInkOverTint(ctx, tone, 0.16f))
        view.background = ChatThemeColors.pillDrawable(
            ctx,
            startColor = ColorUtils.setAlphaComponent(tone, 36),
            cornerRadiusDp = 12f,
            strokeColor = ColorUtils.setAlphaComponent(tone, 92),
            strokeWidthDp = 0.9f
        )
    }

    private fun showIndeterminateProgress(wrap: View, bar: ProgressBar) {
        heroProgressAnimator?.cancel()
        heroProgressAnimator = null
        bar.isIndeterminate = true
        GlassMotion.setExpanded(wrap, show = true, animate = true)
    }

    private fun showDeterminateProgress(wrap: View, bar: ProgressBar, target: Int) {
        val clamped = target.coerceIn(0, 100)
        GlassMotion.setExpanded(wrap, show = true, animate = true)
        if (bar.isIndeterminate) {
            bar.isIndeterminate = false
            bar.progress = clamped
            return
        }
        val start = bar.progress
        if (start == clamped) return
        if (!GlassMotion.animationsOn(bar)) {
            heroProgressAnimator?.cancel()
            bar.progress = clamped
            return
        }
        heroProgressAnimator?.cancel()
        heroProgressAnimator = ValueAnimator.ofInt(start, clamped).apply {
            duration = 260L
            interpolator = progressEase
            addUpdateListener { bar.progress = it.animatedValue as Int }
            start()
        }
    }

    private fun roundedProgressDrawable(fill: Int, track: Int): LayerDrawable {
        val radius = dp(4).toFloat()
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(track)
        }
        val fg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fill)
        }
        return LayerDrawable(arrayOf(bg, ClipDrawable(fg, Gravity.START, ClipDrawable.HORIZONTAL))).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

    private fun createHighlightsHeader(count: Int): View {
        val ctx = requireContext()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val left = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        left.addView(TextView(ctx).apply {
            text = getString(R.string.updates_highlights_title)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = JarvisFonts.bold
            setTextColor(ChatThemeColors.textPrimary(ctx))
        })
        left.addView(TextView(ctx).apply {
            text = getString(R.string.updates_highlights_count, count)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = JarvisFonts.regular
            setTextColor(ChatThemeColors.textMuted(ctx))
            setPadding(0, dp(2), 0, 0)
        })
        val actionLabel = TextView(ctx).apply {
            text = getString(if (highlightsExpanded) R.string.updates_highlights_hide else R.string.updates_highlights_show)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.accent(ctx))
            setPadding(dp(8), dp(4), dp(4), dp(4))
        }
        val chevron = ImageView(ctx).apply {
            setImageDrawable(ContextCompat.getDrawable(ctx, R.drawable.ic_chevron_down))
            imageTintList = ColorStateList.valueOf(ChatThemeColors.accent(ctx))
            rotation = if (highlightsExpanded) 180f else 0f
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
        }
        highlightsActionLabel = actionLabel
        highlightsChevron = chevron
        row.addView(left)
        row.addView(actionLabel)
        row.addView(chevron)
        LiquidMotion.pressFeel(row)
        row.setOnClickListener {
            highlightsExpanded = !highlightsExpanded
            highlightsBody?.let { body ->
                GlassMotion.setExpanded(body, show = highlightsExpanded, animate = true)
            }
            highlightsActionLabel?.text = getString(
                if (highlightsExpanded) R.string.updates_highlights_hide else R.string.updates_highlights_show
            )
            highlightsChevron?.animate()?.rotation(if (highlightsExpanded) 180f else 0f)?.setDuration(220L)?.start()
        }
        return row
    }

    private fun createCategoryHeader(category: String, toneColor: Int): View {
        val ctx = requireContext()
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(6))
        }
        val label = TextView(ctx).apply {
            text = category
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            letterSpacing = 0.14f
            typeface = JarvisFonts.semibold
            setTextColor(toneColor)
        }
        val rule = View(ctx).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(1).toFloat()
                setColor(ColorUtils.setAlphaComponent(toneColor, 64))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f).apply {
                marginStart = dp(10)
            }
        }
        row.addView(label)
        row.addView(rule)
        return row
    }

    private fun createUpdateCard(item: FeatureNotice, toneColor: Int): View {
        val ctx = requireContext()
        val glassStart = ChatThemeColors.attr(ctx, R.attr.themeCardGlassStart, ChatThemeColors.sheetCardFillColor(ctx))
        val glassEnd = ChatThemeColors.attr(ctx, R.attr.themeCardGlassEnd, ChatThemeColors.sheetCardFillColor(ctx))

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(glassStart, glassEnd)
            ).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), ColorUtils.setAlphaComponent(toneColor, 76))
            }
            elevation = if (GlassMode.plain()) dp(2).toFloat() else 0f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }

        val edge = View(ctx).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(2).toFloat()
                setColor(ColorUtils.setAlphaComponent(toneColor, 220))
            }
            layoutParams = LinearLayout.LayoutParams(dp(3), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                marginEnd = dp(12)
            }
        }

        val body = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val topLine = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val category = TextView(ctx).apply {
            text = item.category
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            letterSpacing = 0.12f
            typeface = JarvisFonts.semibold
            setTextColor(toneColor)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tag = TextView(ctx).apply {
            text = item.tag
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            letterSpacing = 0.08f
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.readableInkOverTint(ctx, toneColor, 0.16f))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = ChatThemeColors.pillDrawable(
                ctx,
                startColor = ColorUtils.setAlphaComponent(toneColor, 34),
                cornerRadiusDp = 12f,
                strokeColor = ColorUtils.setAlphaComponent(toneColor, 110),
                strokeWidthDp = 0.8f
            )
        }
        topLine.addView(category)
        topLine.addView(tag)
        body.addView(topLine)

        body.addView(TextView(ctx).apply {
            text = item.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = JarvisFonts.semibold
            setTextColor(ChatThemeColors.textPrimary(ctx))
            setPadding(0, dp(6), 0, dp(4))
        })

        body.addView(TextView(ctx).apply {
            text = item.details
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = JarvisFonts.regular
            setTextColor(ChatThemeColors.textSecondary(ctx))
            setLineSpacing(0f, 1.24f)
        })

        val cardRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        cardRow.addView(edge)
        cardRow.addView(body)
        card.addView(cardRow)
        LiquidTouch.decorate(card, dp(18).toFloat(), 0.45f, toneColor)
        return card
    }

    private fun featureNotices(): List<FeatureNotice> = listOf(
        FeatureNotice("DEVICE CARE", "Junk Clean", "Scan accessible shared phone storage for cleanup candidates. Review the results before confirming deletion.", Tone.ACCENT),
        FeatureNotice("DEVICE CARE", "Boost", "View memory and device status with shortcuts to Android's app-management controls.", Tone.SECONDARY),
        FeatureNotice("DEVICE CARE", "Battery Saver", "Quick access to Android battery-saving controls and battery information.", Tone.SUCCESS),
        FeatureNotice("DEVICE CARE", "Large Files Cleanup", "Find large files in accessible shared storage and choose what you want to remove.", Tone.ACCENT),
        FeatureNotice("DEVICE CARE", "WhatsApp Clean", "Scan accessible WhatsApp media folders for reviewable cleanup candidates.", Tone.SECONDARY),
        FeatureNotice("DEVICE CARE", "Photos Clean", "Browse accessible photo files and review selections before deleting.", Tone.WARNING),
        FeatureNotice("DEVICE CARE", "App Uninstaller", "Open Android's uninstall confirmation flow for apps you choose.", Tone.SECONDARY),
        FeatureNotice("VISUAL EXPERIENCE", "Cleanup animations", "Integrated smooth Lottie animation assets for supported cleanup and scan states.", Tone.ACCENT),
        FeatureNotice("DEVICE ACCESS", "Phone-wide storage scan", "Cleanup scans can inspect accessible shared storage across folders, not only JARVIS files. Android private app data remains protected by the OS.", Tone.SUCCESS),
        FeatureNotice("AGENT TASKS", "Verified actions and recovery", "JARVIS observes the current screen, checks action results, tracks progress, and stops safely when the UI is unclear.", Tone.SECONDARY),
        FeatureNotice("FLOATING AVATAR", "Always-on or working-only display", "Choose an avatar, double-tap for compact task progress, drag it anywhere on screen, and choose a dock edge in Settings.", Tone.ACCENT),
        FeatureNotice("TASK PROGRESS", "Four-step compact status", "The task HUD shows the goal, recent steps, a running indicator, completed checks, and a quiet progress line.", Tone.SECONDARY),
        FeatureNotice("AUTOMATION", "Quiet task automation", "When enabled, task narration is muted while ordinary conversation stays audible.", Tone.WARNING),
        FeatureNotice("WHATSAPP", "Saved contact lookup", "Contact aliases are supported. Grant Contacts permission first; JARVIS reports missing permission separately from a name mismatch.", Tone.SUCCESS),
        FeatureNotice("PHONE CALLS", "Permission-aware calling", "Normal calls require Contacts and Phone permissions. WhatsApp calls use WhatsApp and do not place a cellular call.", Tone.ACCENT),
        FeatureNotice("MUSIC", "Spotify search and playback checks", "Searches can inspect results and verify playback before reporting success. Device behavior depends on the Spotify screen and account.", Tone.SECONDARY),
        FeatureNotice("PERMISSIONS", "Per-feature access status", "The System Authorizations page lists microphone, location, notifications, overlay, Accessibility, contacts, phone, camera, Bluetooth, battery, and brightness access.", Tone.ACCENT),
        FeatureNotice("AI PERSONA", "Operator profile preview", "Preview your selected assistant voice and the name it will use before activating the persona.", Tone.SECONDARY),
        FeatureNotice("APPEARANCE", "Sunset theme by default", "Fresh installs start with the sunset theme; you can still select other themes in Settings.", Tone.WARNING),
        FeatureNotice("DIAGNOSTIC", "Google Flow / AI Studio", "Some web editor fields may not be exposed to Accessibility; a fresh screen capture is needed to investigate.", Tone.WARNING, "INFO"),
        FeatureNotice("DIAGNOSTIC", "Instagram bulk-action safety", "Bulk tasks track list progress and require end-of-list evidence. A task is not marked complete without verified completion evidence.", Tone.WARNING, "INFO")
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            ThemeManager.applyFragmentBackground(binding.root)
            WorkSpaceOtaManager.refreshInstalledStatus(requireContext().applicationContext)
            renderWorkSpaceLine(WorkSpaceOtaManager.state.value, WorkSpaceOtaManager.installed.value)
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (_binding != null) {
            binding.root.visibility = if (hidden) View.GONE else View.VISIBLE
            if (!hidden) {
                ThemeManager.applyFragmentBackground(binding.root)
                WorkSpaceOtaManager.refreshInstalledStatus(requireContext().applicationContext)
                renderWorkSpaceLine(WorkSpaceOtaManager.state.value, WorkSpaceOtaManager.installed.value)
            }
        }
    }

    override fun onDestroyView() {
        heroProgressAnimator?.cancel()
        heroProgressAnimator = null
        heroBadge = null
        heroTitle = null
        heroSubtitle = null
        heroMeta = null
        heroProgress = null
        heroProgressWrap = null
        heroPrimaryBtn = null
        heroSecondaryBtn = null
        heroWsRow = null
        heroWsLabel = null
        highlightsBody = null
        highlightsActionLabel = null
        highlightsChevron = null
        super.onDestroyView()
        _binding = null
    }
}