package com.jarvis.assistant.ui.home

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.jarvis.assistant.R
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.udn.UdnState
import com.jarvis.assistant.util.ThemeManager

/**
 * The navigation drawer's colours. Every option is its own glass pane (see DrawerMenu); this paints each one: a coloured
 * squircle badge behind the icon, theme-adapted ink on a frosted backing, and for the selected option an accent wash, accent
 * title and a small dot. It also fills the identity card with the account and the live Device Network state.
 * Colours are the active theme's accent rotated around the colour wheel. Nothing animates. It never changes what an option does.
 */
object DrawerDeck {

    private fun dp(ctx: Context, v: Float) = v * ctx.resources.displayMetrics.density
    private fun px(ctx: Context, v: Float) = (dp(ctx, v) + 0.5f).toInt().coerceAtLeast(1)
    private fun alpha(c: Int, a: Float) = ColorUtils.setAlphaComponent(c, (a * 255f).toInt().coerceIn(0, 255))

    private fun themeColor(ctx: Context, attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (ctx.theme.resolveAttribute(attr, tv, true)) tv.data else fallback
    }

    private fun rotate(color: Int, degrees: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + degrees) % 360f
        hsv[1] = hsv[1].coerceIn(0.5f, 0.9f)
        hsv[2] = hsv[2].coerceIn(0.75f, if (ThemeManager.isCurrentThemeLight()) 0.85f else 1f)
        return Color.HSVToColor(hsv)
    }

    private val toneOffsets = mapOf(
        R.id.drawerHome to 0f, R.id.drawerChat to 50f, R.id.drawerConnectors to 190f,
        R.id.drawerJarvisHome to 110f, R.id.drawerStudyBoard to 325f, R.id.drawerTerminal to 170f, R.id.drawerJarvisWorkSpace to 140f, R.id.drawerAutomation to 230f, R.id.drawerScheduledTasks to 260f,
        R.id.drawerMemories to 290f, R.id.drawerScreenShare to 25f,
        R.id.drawerDeviceNetwork to 80f,
        R.id.drawerSettings to 140f, R.id.drawerUpdates to 200f,
        R.id.drawerAccount to 260f
    )

    /** Computes a contrast-safe tinted ink over [surface] for both light and dark themes. */
    private fun readableInk(color: Int, surface: Int, light: Boolean, lightVal: Float = 0.56f): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        if (light) {
            hsv[1] = hsv[1].coerceIn(0.55f, 1f)
            hsv[2] = hsv[2].coerceAtMost(lightVal)
        } else {
            hsv[1] = hsv[1].coerceIn(0.35f, 0.78f)
            hsv[2] = hsv[2].coerceAtLeast(0.88f)
        }
        val candidate = Color.HSVToColor(hsv)
        val opaqueBg = ColorUtils.setAlphaComponent(surface, 255)
        if (ColorUtils.calculateContrast(candidate, opaqueBg) >= 4.5) return candidate
        val fallbackInk = if (light) Color.rgb(17, 24, 39) else Color.rgb(241, 245, 249)
        return if (ColorUtils.calculateContrast(fallbackInk, opaqueBg) >= 4.5) fallbackInk
        else com.jarvis.assistant.ui.chat.ChatThemeColors.onColor(opaqueBg)
    }

    /**
     * Styles one drawer option (its own glass pane, see DrawerMenu): a coloured squircle badge behind the icon, theme-adapted
     * ink on frosted backing, and when [checked] an accent wash, accent title and a small dot. Never changes what it does.
     */
    fun styleItem(root: View, itemId: Int, checked: Boolean) {
        val ctx = root.context
        val accent = ThemeManager.getThemeAccentColor()
        val secondary = runCatching { ThemeManager.getThemeSecondaryColor() }.getOrElse { accent }
        val tone = rotate(accent, toneOffsets[itemId] ?: 0f)
        val light = try { ThemeManager.isCurrentThemeLight() } catch (_: Throwable) { false }
        val cardBg = themeColor(ctx, R.attr.themeCardBg, if (light) Color.WHITE else Color.rgb(18, 24, 38))
        val effectiveBg = ColorUtils.blendARGB(
            themeColor(ctx, R.attr.themeBg, if (light) Color.WHITE else Color.BLACK),
            ColorUtils.setAlphaComponent(cardBg, 255),
            0.75f
        )
        val isFeatured = itemId == R.id.drawerJarvisWorkSpace
        val highlighted = checked || isFeatured
        val box = root.findViewById<View>(R.id.drawerItemIconBox)
        box?.background = if (isFeatured) {
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(alpha(accent, 0.34f), alpha(secondary, 0.14f))).apply {
                cornerRadius = dp(ctx, 13f); setStroke(px(ctx, 1f), alpha(accent, 0.72f))
            }
        } else {
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(alpha(tone, 0.26f), alpha(tone, 0.08f))).apply {
                cornerRadius = dp(ctx, 13f); setStroke(px(ctx, 1f), alpha(tone, 0.40f))
            }
        }
        root.findViewById<android.widget.ImageView>(R.id.drawerItemIcon)?.imageTintList =
            ColorStateList.valueOf(readableInk(if (isFeatured) accent else tone, effectiveBg, light, 0.65f))
        root.findViewById<TextView>(R.id.drawerItemTitle)?.apply {
            setTextColor(readableInk(if (highlighted) accent else tone, effectiveBg, light, if (highlighted) 0.52f else 0.48f))
            if (isFeatured) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        root.findViewById<View>(R.id.drawerItemWash)?.apply {
            visibility = if (highlighted) View.VISIBLE else View.GONE
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(alpha(accent, 0.20f), alpha(if (isFeatured) secondary else accent, 0.07f))
            ).apply {
                cornerRadius = dp(ctx, 22f); setStroke(px(ctx, 1f), alpha(accent, 0.55f))
            }
        }
        // The row's content sits on a themed frosted backing (see DrawerMenu); highlighted/selected options carry the theme accent.
        root.findViewById<View>(R.id.drawerItemContent)?.background = GradientDrawable().apply {
            cornerRadius = dp(ctx, 22f)
            if (highlighted) {
                setColor(ColorUtils.setAlphaComponent(ColorUtils.blendARGB(cardBg, accent, if (checked) 0.18f else 0.14f), 215))
                setStroke(px(ctx, 1f), alpha(accent, 0.62f))
            } else {
                setColor(ColorUtils.setAlphaComponent(cardBg, 178))
            }
        }
        root.findViewById<View>(R.id.drawerItemCheck)?.apply {
            visibility = if (checked) View.VISIBLE else View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(readableInk(accent, effectiveBg, light, 0.55f))
            }
        }
    }

    /** Fills the identity card from the account and the live network state. Safe to call repeatedly. */
    fun bindHeader(head: View, udn: UdnState, userName: String) {
        val ctx = head.context
        val accent = ThemeManager.getThemeAccentColor()
        val light = try { ThemeManager.isCurrentThemeLight() } catch (_: Throwable) { false }
        val cardBg = themeColor(ctx, R.attr.themeCardBg, if (light) Color.WHITE else Color.rgb(18, 24, 38))
        val effectiveBg = ColorUtils.blendARGB(
            themeColor(ctx, R.attr.themeBg, if (light) Color.WHITE else Color.BLACK),
            ColorUtils.setAlphaComponent(cardBg, 255),
            0.78f
        )
        val email = AuthManager.email
        val signedIn = AuthManager.isSignedIn
        val display = userName.ifBlank { email?.substringBefore('@') ?: "J.A.R.V.I.S." }
        head.findViewById<TextView>(R.id.tvDrawerName)?.setTextColor(readableInk(rotate(accent, 20f), effectiveBg, light, 0.48f))
        head.findViewById<TextView>(R.id.tvDrawerEmail)?.setTextColor(readableInk(rotate(accent, 200f), effectiveBg, light, 0.52f))
        head.findViewById<TextView>(R.id.tvDrawerAvatar)?.let { av ->
            val avatarBlend = ColorUtils.blendARGB(effectiveBg, accent, 0.45f)
            av.setTextColor(com.jarvis.assistant.ui.chat.ChatThemeColors.onColor(avatarBlend))
            av.text = (display.firstOrNull() ?: 'J').uppercaseChar().toString()
            av.background = LayerDrawable(arrayOf(
                GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(alpha(accent, 0.55f), alpha(rotate(accent, 60f), 0.35f))).apply { shape = GradientDrawable.OVAL },
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.TRANSPARENT); setStroke(px(ctx, 1.5f), alpha(accent, 0.8f)) }
            ))
        }
        head.findViewById<TextView>(R.id.tvDrawerName)?.text = if (signedIn || userName.isNotBlank()) display else ctx.getString(R.string.drawer_header_name_default)
        head.findViewById<TextView>(R.id.tvDrawerEmail)?.text = email ?: ctx.getString(R.string.drawer_header_tagline_guest)
        val online = udn.devices.count { it.isAuthorized && it.online }
        val (label, tone) = when {
            !udn.configured || !signedIn -> ctx.getString(R.string.drawer_network_sign_in) to themeColor(ctx, R.attr.themeTextMuted, accent)
            !udn.enrolled -> ctx.getString(R.string.drawer_network_join) to themeColor(ctx, R.attr.themeWarning, accent)
            !udn.authorized -> ctx.getString(R.string.drawer_network_joining) to themeColor(ctx, R.attr.themeWarning, accent)
            else -> {
                val role = if (udn.isParent) {
                    udn.slot?.let { ctx.getString(R.string.drawer_network_parent_slot, it) } ?: ctx.getString(R.string.drawer_network_parent)
                } else ctx.getString(R.string.drawer_network_child)
                ctx.getString(R.string.drawer_network_online, role, online) to themeColor(ctx, R.attr.themeSuccess, accent)
            }
        }
        head.findViewById<TextView>(R.id.tvDrawerNetwork)?.apply { text = label; setTextColor(readableInk(tone, effectiveBg, light, 0.48f)) }
        head.findViewById<View>(R.id.drawerNetworkDot)?.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(tone) }
        head.findViewById<View>(R.id.drawerNetworkChip)?.background = GradientDrawable().apply {
            cornerRadius = dp(ctx, 100f); setColor(alpha(tone, 0.14f)); setStroke(px(ctx, 1f), alpha(tone, 0.4f))
        }
    }
}
