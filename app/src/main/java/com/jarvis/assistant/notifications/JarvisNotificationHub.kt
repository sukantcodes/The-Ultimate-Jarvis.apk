package com.jarvis.assistant.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.R
import com.jarvis.assistant.provider.LiveWorkProgress
import com.jarvis.assistant.ui.home.MainActivity
import com.jarvis.assistant.util.ThemeManager
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class JarvisNotifKind {
    BUILD_PROGRESS,
    BUILD_DONE,
    UPDATE_AVAILABLE,
    UPDATE_PROGRESS,
    UPDATE_READY,
    ALERT_WARNING,
    INTELLIGENCE
}

/**
 * Central hub for JARVIS's theme-synchronized, cybernetic Android notifications.
 * All surfaces, progress rings, animated shimmer progress tracks, and pill badges derive dynamically
 * from [ThemeManager] so notifications always match the active user theme (zero static hex literals).
 */
object JarvisNotificationHub {
    const val CHANNEL_BUILDS = "jarvis_live_builds"
    const val CHANNEL_INTELLIGENCE = "jarvis_intelligence"
    const val ID_LIVE_BUILD = 9201
    const val ID_BUILD_DONE = 9202
    const val ID_INTELLIGENCE_BASE = 9220

    private val pulseTick = AtomicInteger(0)
    private val lastProgressPostMs = AtomicLong(0L)
    @Volatile private var lastPostedPercent = -1
    @Volatile private var wasWorking = false

    fun onEngineProgress(context: Context, progress: LiveWorkProgress) {
        val app = context.applicationContext
        val title = progress.taskTitle.ifBlank { "JARVIS Workspace Build" }
        if (progress.isWorking) {
            wasWorking = true
            val now = System.currentTimeMillis()
            val prevMs = lastProgressPostMs.get()
            val pctChanged = kotlin.math.abs(progress.percent - lastPostedPercent) >= 3
            if (lastPostedPercent >= 0 && !pctChanged && (now - prevMs) < 420L) return
            lastProgressPostMs.set(now)
            lastPostedPercent = progress.percent
            val phase = progress.actionText.ifBlank { "Processing" }
            val sub = if (progress.target.isNotBlank()) "$phase · ${progress.target}" else "$phase…"
            postBuildProgress(app, title, sub, progress.percent)
            return
        }

        if (wasWorking) {
            wasWorking = false
            lastPostedPercent = -1
            cancelBuildProgress(app)
            when {
                progress.failed -> postIntelligentAlert(
                    context = app,
                    id = ID_BUILD_DONE,
                    tag = "BUILD INTERRUPTED",
                    title = title,
                    subtitle = progress.target.ifBlank { "Task stopped before finishing. Open ChatBox to inspect or retry." },
                    footer = "Tap to open ChatBox",
                    kind = JarvisNotifKind.ALERT_WARNING,
                    openTab = MainActivity.TAB_CHAT
                )
                progress.percent >= 100 || progress.actionText.equals("Done", ignoreCase = true) -> postIntelligentAlert(
                    context = app,
                    id = ID_BUILD_DONE,
                    tag = "DELIVERABLE READY ✓",
                    title = title,
                    subtitle = if (progress.target.isNotBlank()) "Completed & ready: ${progress.target}" else "100% completed and verified in ChatBox.",
                    footer = "Tap to view output & preview",
                    kind = JarvisNotifKind.BUILD_DONE,
                    openTab = MainActivity.TAB_CHAT
                )
            }
        }
    }

    fun postBuildProgress(context: Context, title: String, subtitle: String, percent: Int) {
        if (!canPost(context)) return
        ensureChannels(context)
        val pct = percent.coerceIn(0, 100)
        val tick = pulseTick.incrementAndGet()
        val intent = PendingIntent.getActivity(
            context,
            ID_LIVE_BUILD,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_CHAT),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val palette = resolvePalette(context)
        // #10: When engine reports percent<=0 (honest indeterminate step work), show "LIVE" instead of fake "0%".
        val indeterminate = pct <= 0
        val badgeText = if (indeterminate) "LIVE" else "$pct%"
        val compact = buildRemoteViews(
            context = context,
            layoutRes = R.layout.notif_jarvis_premium_compact,
            palette = palette,
            tag = "J.A.R.V.I.S // BUILDING",
            title = title,
            subtitle = subtitle,
            badgeText = badgeText,
            footer = "",
            percent = if (indeterminate) 0 else pct,
            showProgress = !indeterminate,
            phaseTick = tick,
            accentColor = palette.accent
        )
        val expanded = buildRemoteViews(
            context = context,
            layoutRes = R.layout.notif_jarvis_premium_expanded,
            palette = palette,
            tag = if (indeterminate) "J.A.R.V.I.S // ACTIVE BUILD" else "J.A.R.V.I.S // ACTIVE BUILD · $pct%",
            title = title,
            subtitle = subtitle,
            badgeText = badgeText,
            footer = "Strict completion mode active · Tap to monitor live",
            percent = if (indeterminate) 0 else pct,
            showProgress = !indeterminate,
            phaseTick = tick,
            accentColor = palette.accent
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_BUILDS)
            .setSmallIcon(R.drawable.ic_jarvis_logo)
            .setContentTitle(title)
            .setContentText(if (indeterminate) subtitle else "$subtitle ($pct%)")
            .setColor(palette.accent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(compact)
            .setCustomBigContentView(expanded)
            .setContentIntent(intent)
            .build()

        safeNotify(context, ID_LIVE_BUILD, notification)
    }

    fun cancelBuildProgress(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(ID_LIVE_BUILD) }
    }

    fun postIntelligentAlert(
        context: Context,
        id: Int = ID_INTELLIGENCE_BASE,
        tag: String = "J.A.R.V.I.S // INTELLIGENCE",
        title: String,
        subtitle: String,
        footer: String = "Tap to open JARVIS",
        kind: JarvisNotifKind = JarvisNotifKind.INTELLIGENCE,
        openTab: Int = MainActivity.TAB_CHAT,
        customIntent: Intent? = null,
        channelId: String = CHANNEL_INTELLIGENCE,
        ongoing: Boolean = false,
        percent: Int = 100
    ) {
        if (!canPost(context)) return
        ensureChannels(context)
        val palette = resolvePalette(context)
        val highlight = when (kind) {
            JarvisNotifKind.BUILD_DONE, JarvisNotifKind.UPDATE_READY -> palette.success
            JarvisNotifKind.ALERT_WARNING -> palette.warning
            JarvisNotifKind.UPDATE_AVAILABLE, JarvisNotifKind.UPDATE_PROGRESS -> palette.secondary
            else -> palette.accent
        }
        val badge = when (kind) {
            JarvisNotifKind.BUILD_DONE -> "100%"
            JarvisNotifKind.UPDATE_AVAILABLE -> "NEW"
            JarvisNotifKind.UPDATE_READY -> "READY"
            JarvisNotifKind.UPDATE_PROGRESS -> "${percent.coerceIn(0, 100)}%"
            JarvisNotifKind.ALERT_WARNING -> "CHECK"
            else -> "LIVE"
        }
        val showBar = kind == JarvisNotifKind.UPDATE_PROGRESS || kind == JarvisNotifKind.BUILD_DONE
        val launch = customIntent ?: Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_TAB, openTab)
        val pending = PendingIntent.getActivity(
            context, id, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val tick = pulseTick.incrementAndGet()
        val compact = buildRemoteViews(
            context = context,
            layoutRes = R.layout.notif_jarvis_premium_compact,
            palette = palette,
            tag = tag,
            title = title,
            subtitle = subtitle,
            badgeText = badge,
            footer = "",
            percent = percent.coerceIn(0, 100),
            showProgress = showBar,
            phaseTick = tick,
            accentColor = highlight
        )
        val expanded = buildRemoteViews(
            context = context,
            layoutRes = R.layout.notif_jarvis_premium_expanded,
            palette = palette,
            tag = "J.A.R.V.I.S // $tag",
            title = title,
            subtitle = subtitle,
            badgeText = badge,
            footer = footer,
            percent = percent.coerceIn(0, 100),
            showProgress = showBar,
            phaseTick = tick,
            accentColor = highlight
        )

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_jarvis_logo)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setColor(highlight)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(ongoing)
            .setAutoCancel(!ongoing)
            .setCategory(if (kind == JarvisNotifKind.ALERT_WARNING) NotificationCompat.CATEGORY_ERROR else NotificationCompat.CATEGORY_STATUS)
            .setPriority(if (ongoing) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(compact)
            .setCustomBigContentView(expanded)
            .setContentIntent(pending)
            .build()

        safeNotify(context, id, notification)
    }

    internal data class NotifPalette(
        val bgTop: Int,
        val bgBottom: Int,
        val border: Int,
        val titleColor: Int,
        val subtitleColor: Int,
        val accent: Int,
        val secondary: Int,
        val success: Int,
        val warning: Int,
        val onHighlight: Int
    )

    internal fun resolvePalette(context: Context): NotifPalette {
        val prefs = runCatching { JarvisApp.instance.preferences }.getOrNull()
        val themeKey = prefs?.appTheme ?: "dark"
        val customHex = prefs?.customThemeColor
        val accent = runCatching { ThemeManager.getThemeAccentColor() }.getOrDefault(Color.CYAN)
        val secondary = runCatching { ThemeManager.getThemeSecondaryColor() }.getOrDefault(accent)
        val success = runCatching { ThemeManager.getThemeSuccessColor() }.getOrDefault(accent)
        val warning = runCatching { ThemeManager.getThemeWarningColor() }.getOrDefault(accent)
        val rawBg = runCatching { ThemeManager.getThemeBgColor(themeKey, customHex) }.getOrDefault(Color.DKGRAY)
        val isLightBg = ThemeManager.isLight(rawBg)

        val bgTop = if (isLightBg) ColorUtils.blendARGB(rawBg, Color.WHITE, 0.55f)
        else ColorUtils.blendARGB(rawBg, accent, 0.14f)
        val bgBottom = if (isLightBg) ColorUtils.blendARGB(rawBg, accent, 0.08f)
        else ColorUtils.blendARGB(rawBg, Color.BLACK, 0.35f)
        val titleColor = if (isLightBg) ColorUtils.blendARGB(Color.BLACK, rawBg, 0.15f)
        else ColorUtils.blendARGB(Color.WHITE, accent, 0.08f)
        val subtitleColor = ColorUtils.setAlphaComponent(titleColor, 195)
        val border = ColorUtils.setAlphaComponent(accent, if (isLightBg) 130 else 150)
        val onHighlight = if (ThemeManager.isLight(accent)) Color.BLACK else Color.WHITE

        return NotifPalette(
            bgTop = bgTop,
            bgBottom = bgBottom,
            border = border,
            titleColor = titleColor,
            subtitleColor = subtitleColor,
            accent = accent,
            secondary = secondary,
            success = success,
            warning = warning,
            onHighlight = onHighlight
        )
    }

    private fun buildRemoteViews(
        context: Context,
        layoutRes: Int,
        palette: NotifPalette,
        tag: String,
        title: String,
        subtitle: String,
        badgeText: String,
        footer: String,
        percent: Int,
        showProgress: Boolean,
        phaseTick: Int,
        accentColor: Int
    ): RemoteViews {
        val rv = RemoteViews(context.packageName, layoutRes)
        val d = context.resources.displayMetrics.density.coerceAtLeast(1f)
        fun px(dp: Float) = (dp * d + 0.5f).toInt().coerceAtLeast(1)

        rv.setImageViewBitmap(R.id.notifBgCard, renderGlassCardBitmap(px(340f), px(120f), px(18f).toFloat(), palette, accentColor))
        rv.setImageViewBitmap(R.id.ivNotifRing, renderAnimatedRingBitmap(px(52f), percent, phaseTick, accentColor, palette.secondary, palette.titleColor))

        rv.setTextViewText(R.id.tvNotifTitle, title)
        rv.setTextColor(R.id.tvNotifTitle, palette.titleColor)
        rv.setTextViewText(R.id.tvNotifSubtitle, subtitle)
        rv.setTextColor(R.id.tvNotifSubtitle, palette.subtitleColor)
        rv.setTextViewText(R.id.tvNotifBadge, badgeText)
        val badgeTextColor = if (ThemeManager.isLight(accentColor)) palette.bgBottom else Color.WHITE
        rv.setTextColor(R.id.tvNotifBadge, badgeTextColor)
        rv.setInt(R.id.tvNotifBadge, "setBackgroundColor", ColorUtils.setAlphaComponent(accentColor, 220))

        if (layoutRes == R.layout.notif_jarvis_premium_expanded) {
            rv.setTextViewText(R.id.tvNotifTag, tag)
            rv.setTextColor(R.id.tvNotifTag, accentColor)
            rv.setTextViewText(R.id.tvNotifDetailFooter, footer)
            rv.setTextColor(R.id.tvNotifDetailFooter, palette.subtitleColor)
        }

        if (showProgress) {
            rv.setViewVisibility(R.id.ivNotifProgressBar, View.VISIBLE)
            rv.setImageViewBitmap(
                R.id.ivNotifProgressBar,
                renderAnimatedProgressBarBitmap(px(300f), px(10f), percent, phaseTick, accentColor, palette.secondary, palette.titleColor)
            )
        } else {
            rv.setViewVisibility(R.id.ivNotifProgressBar, View.GONE)
        }
        return rv
    }

    internal fun renderGlassCardBitmap(
        widthPx: Int,
        heightPx: Int,
        radiusPx: Float,
        palette: NotifPalette,
        highlight: Int
    ): Bitmap {
        val w = widthPx.coerceAtLeast(32)
        val h = heightPx.coerceAtLeast(24)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rect = RectF(1f, 1f, w - 1f, h - 1f)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), palette.bgTop, palette.bgBottom, Shader.TileMode.CLAMP)
        }
        c.drawRoundRect(rect, radiusPx, radiusPx, fillPaint)

        // Subtle left accent stripe & outer luminous hairline border
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f
            shader = LinearGradient(
                0f, 0f, w.toFloat(), 0f,
                ColorUtils.setAlphaComponent(highlight, 210),
                ColorUtils.setAlphaComponent(palette.secondary, 95),
                Shader.TileMode.CLAMP
            )
        }
        c.drawRoundRect(rect, radiusPx, radiusPx, strokePaint)
        return bmp
    }

    internal fun renderAnimatedRingBitmap(
        sizePx: Int,
        percent: Int,
        phaseTick: Int,
        primary: Int,
        secondary: Int,
        inkColor: Int
    ): Bitmap {
        val size = sizePx.coerceAtLeast(24)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val stroke = (size * 0.11f).coerceAtLeast(3f)
        val pad = stroke + 2f
        val oval = RectF(pad, pad, size - pad, size - pad)

        // Track ring
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = ColorUtils.setAlphaComponent(inkColor, 42)
        }
        c.drawArc(oval, 0f, 360f, false, trackPaint)

        // Rotating sweep arc for live orbital motion feel
        val rotationOffset = -90f + ((phaseTick % 12) * 30f)
        val sweep = (360f * percent.coerceIn(0, 100) / 100f).coerceAtLeast(18f)
        val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = stroke
            shader = SweepGradient(
                size / 2f, size / 2f,
                intArrayOf(primary, secondary, primary),
                floatArrayOf(0f, 0.55f, 1f)
            )
        }
        c.drawArc(oval, rotationOffset, sweep, false, arcPaint)

        // Center crisp percentage or pulse core
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkColor
            textSize = size * 0.27f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        val textY = size / 2f - (labelPaint.descent() + labelPaint.ascent()) / 2f
        c.drawText("${percent.coerceIn(0, 100)}%", size / 2f, textY, labelPaint)
        return bmp
    }

    internal fun renderAnimatedProgressBarBitmap(
        widthPx: Int,
        heightPx: Int,
        percent: Int,
        phaseTick: Int,
        primary: Int,
        secondary: Int,
        inkColor: Int
    ): Bitmap {
        val w = widthPx.coerceAtLeast(48)
        val h = heightPx.coerceAtLeast(6)
        val r = h / 2f
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.setAlphaComponent(inkColor, 38)
        }
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), r, r, trackPaint)

        val fillW = (w * percent.coerceIn(0, 100) / 100f).coerceAtLeast(h.toFloat())
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, fillW, 0f, primary, secondary, Shader.TileMode.CLAMP)
        }
        c.drawRoundRect(RectF(0f, 0f, fillW, h.toFloat()), r, r, fillPaint)

        // Moving cybernetic energy pulse inside the filled segment
        if (percent in 4..99) {
            val shimmerX = ((phaseTick % 10) / 10f) * fillW
            val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.setAlphaComponent(Color.WHITE, 115)
            }
            val segW = (w * 0.14f).coerceAtMost(fillW * 0.45f)
            val left = (shimmerX - segW / 2f).coerceIn(0f, (fillW - segW).coerceAtLeast(0f))
            c.drawRoundRect(RectF(left, 1f, (left + segW).coerceAtMost(fillW), h - 1f), r, r, shimmerPaint)
        }
        return bmp
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_BUILDS) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_BUILDS, "JARVIS live builds & progress", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shows animated percentage progress while JARVIS builds files, slides, or websites"
                    setShowBadge(false)
                }
            )
        }
        if (nm.getNotificationChannel(CHANNEL_INTELLIGENCE) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_INTELLIGENCE, "JARVIS smart alerts & completions", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Premium alerts for completed builds, generated images, and intelligent notifications"
                    setShowBadge(true)
                }
            )
        }
    }

    private fun canPost(context: Context): Boolean {
        val enabled = runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)
        if (!enabled) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun safeNotify(context: Context, id: Int, notification: android.app.Notification) {
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
        } catch (_: Throwable) {
        }
    }
}
