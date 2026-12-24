package com.jarvis.assistant.tools.browser

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.Locale

/**
 * Exact parity implementation of JARVIS WorkSpace's In-App Browser security, identity,
 * URL normalization, resource-blocking, and lifecycle rules for JARVIS Chatbox & Agents Mode.
 *
 * Source of truth:
 * - `workspace/app/src/main/java/ai/antigem/ui/browser/BrowserIdentity.kt`
 * - `workspace/app/src/main/java/ai/antigem/ui/browser/ResourceBlocker.kt`
 * - `workspace/app/src/main/java/ai/antigem/ui/browser/BrowserScreen.kt`
 * - `workspace/app/src/main/java/ai/antigem/ui/browser/BrowserSessionManager.kt`
 *
 * Note: Where JARVIS's [BrowserPolicy] is stricter (e.g. blocking `file://` and SSRF metadata IPs),
 * the stricter rule wins so Chatbox is NEVER more permissive than WorkSpace.
 */
object WorkspaceBrowserRules {

    private const val WEBVIEW_BRAND = "Android WebView"
    private const val CHROME_BRAND = "Google Chrome"

    const val BLOCK_IMAGES = 1
    const val BLOCK_MEDIA = 2
    const val BLOCK_FONTS = 4
    const val BLOCK_TRACKERS = 8

    @Volatile private var defaultMetadata: UserAgentMetadata? = null
    @Volatile private var clientHintsUnavailable = false

    private val GOOGLE_SIGN_IN_HOST = Regex("""^accounts\.google\.[a-z.]+$""")
    private val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val LAN_172_REGEX = Regex("""^172\.(1[6-9]|2\d|3[01])\.""")
    private val HOST_WITH_TLD_REGEX = Regex("""^[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}(/.*)?$""")

    private val MEDIA_EXTENSIONS = setOf(
        "mp4", "m4v", "webm", "mov", "mkv", "avi", "m3u8", "mpd", "m4s",
        "mp3", "m4a", "aac", "oga", "ogg", "ogv", "opus", "wav", "flac"
    )
    private val FONT_EXTENSIONS = setOf("woff", "woff2", "ttf", "otf", "eot")

    private val TRACKER_HOSTS = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com",
        "googletagmanager.com", "googletagservices.com", "adservice.google.com", "app-measurement.com",
        "analytics.google.com", "connect.facebook.net", "analytics.tiktok.com", "ads-twitter.com",
        "analytics.twitter.com", "ads.linkedin.com", "snap.licdn.com", "ct.pinterest.com",
        "sc-static.net", "tr.snapchat.com", "bat.bing.com", "clarity.ms", "hotjar.com", "hotjar.io",
        "mixpanel.com", "segment.com", "segment.io", "amplitude.com", "heapanalytics.com", "heap.io",
        "fullstory.com", "mouseflow.com", "crazyegg.com", "luckyorange.com", "inspectlet.com",
        "kissmetrics.io", "statcounter.com", "histats.com", "mc.yandex.ru", "nr-data.net",
        "js-agent.newrelic.com", "quantserve.com", "quantcount.com", "scorecardresearch.com",
        "chartbeat.com", "chartbeat.net", "criteo.com", "criteo.net", "taboola.com", "outbrain.com",
        "adnxs.com", "adsrvr.org", "rubiconproject.com", "pubmatic.com", "openx.net", "casalemedia.com",
        "amazon-adsystem.com", "moatads.com", "adroll.com", "smartadserver.com", "teads.tv",
        "zemanta.com", "media.net", "33across.com", "sharethrough.com", "bidswitch.net", "lijit.com",
        "yieldmo.com", "indexww.com", "adform.net", "serving-sys.com", "popads.net", "propellerads.com"
    )

    /** Normalizes user address-bar input matching WorkSpace's `formatBrowserUrl`. `file://` stays rejected. */
    fun formatBrowserUrl(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return ""
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        // Reject file://, javascript:, content:, data: directly in address bar for strict safety.
        if (trimmed.contains("://") ||
            trimmed.startsWith("javascript:", ignoreCase = true) ||
            trimmed.startsWith("file:", ignoreCase = true) ||
            trimmed.startsWith("content:", ignoreCase = true) ||
            trimmed.startsWith("data:", ignoreCase = true)
        ) {
            return trimmed
        }
        if (trimmed.startsWith("localhost", ignoreCase = true) ||
            trimmed.startsWith("127.0.0.1") ||
            trimmed.startsWith("192.168.") ||
            trimmed.startsWith("10.0.") ||
            HOST_WITH_TLD_REGEX.matches(trimmed) ||
            (trimmed.contains(":") && trimmed.substringBefore(":").all { it.isLetterOrDigit() || it == '.' })
        ) {
            val isLocal = trimmed.startsWith("localhost", ignoreCase = true) ||
                trimmed.startsWith("127.0.0.1") ||
                trimmed.startsWith("192.168.") ||
                trimmed.startsWith("10.0.")
            return if (isLocal) "http://$trimmed" else "https://$trimmed"
        }
        val encoded = runCatching { URLEncoder.encode(trimmed, "UTF-8") }.getOrDefault(trimmed)
        return "https://www.google.com/search?q=$encoded"
    }

    /** Pages where nothing may be injected and no DevTools/automation helper may attach. */
    fun isGoogleSignInUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val host = extractHost(url) ?: return false
        return host == "accounts.youtube.com" ||
            host == "myaccount.google.com" ||
            GOOGLE_SIGN_IN_HOST.matches(host)
    }

    /** Exact host match (never URL substring) for loopback self-signed dev preview TLS handling. */
    fun isLoopbackHost(urlOrHost: String?): Boolean {
        val host = extractHost(urlOrHost) ?: return false
        return host == "localhost" || host == "127.0.0.1"
    }

    /** Exact IPv4 host match for private LAN addresses where user confirmation is required per cert. */
    fun isLanIpv4Host(urlOrHost: String?): Boolean {
        val host = extractHost(urlOrHost) ?: return false
        if (!IPV4_REGEX.matches(host)) return false
        return host.startsWith("192.168.") || host.startsWith("10.") || LAN_172_REGEX.containsMatchIn(host)
    }

    /** External app schemes (tel:, market:, etc.) may only open from main frame after explicit user gesture. */
    fun isAllowedExternalAppLaunch(isMainFrame: Boolean, hasGesture: Boolean, isRedirect: Boolean): Boolean =
        isMainFrame && (hasGesture || isRedirect)

    /** Matches WorkSpace's desktop-mode mobile-subdomain rewrites. */
    fun desktopHostRewrite(url: String): String? {
        val host = extractHost(url) ?: return null
        return when (host) {
            "m.youtube.com" -> {
                val upgraded = url.replace("://m.youtube.com", "://www.youtube.com")
                if (upgraded.contains("app=desktop")) upgraded
                else upgraded + if (upgraded.contains("?")) "&app=desktop" else "?app=desktop"
            }
            "m.facebook.com" -> url.replace("://m.facebook.com", "://www.facebook.com")
            "mobile.twitter.com" -> url.replace("://mobile.twitter.com", "://twitter.com")
            "m.wikipedia.org" -> url.replace("://m.wikipedia.org", "://en.wikipedia.org")
            else -> null
        }
    }

    fun isTrackerHost(host: String?): Boolean {
        var h = host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        while (true) {
            if (h in TRACKER_HOSTS) return true
            val dot = h.indexOf('.')
            if (dot < 0 || h.indexOf('.', dot + 1) < 0) return false
            h = h.substring(dot + 1)
        }
    }

    /** Subresource blocker matching WorkSpace `ResourceBlocker.check` (main frame always loads). */
    fun interceptSubresource(mask: Int, request: WebResourceRequest): WebResourceResponse? {
        if (mask == 0 || request.isForMainFrame) return null
        val url = request.url ?: return null
        val scheme = url.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return null
        if (mask and BLOCK_TRACKERS != 0 && isTrackerHost(url.host)) return emptyBlockedResponse()
        if (mask and (BLOCK_MEDIA or BLOCK_FONTS or BLOCK_IMAGES) == 0) return null
        val ext = url.lastPathSegment?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
        val accept = request.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }
            ?.value.orEmpty().lowercase(Locale.ROOT)
        if (mask and BLOCK_MEDIA != 0 && (ext in MEDIA_EXTENSIONS || accept.startsWith("video/") || accept.startsWith("audio/"))) {
            return emptyBlockedResponse()
        }
        if (mask and BLOCK_FONTS != 0 && (ext in FONT_EXTENSIONS || accept.startsWith("font/") || accept.contains("application/font"))) {
            return emptyBlockedResponse()
        }
        if (mask and BLOCK_IMAGES != 0 && accept.startsWith("image/")) {
            return emptyBlockedResponse()
        }
        return null
    }

    private fun emptyBlockedResponse() = WebResourceResponse(
        "text/plain",
        "utf-8",
        204,
        "Blocked by JARVIS Browser Policy",
        mapOf("Cache-Control" to "no-store"),
        ByteArrayInputStream(ByteArray(0))
    )

    fun chromeFullVersion(userAgent: String): String {
        Regex("""Chrome/(\d+\.\d+\.\d+\.\d+)""").find(userAgent)?.groupValues?.get(1)?.let { return it }
        Regex("""Chrome/(\d+)""").find(userAgent)?.groupValues?.get(1)?.let { return "$it.0.0.0" }
        return "0.0.0.0"
    }

    fun mobileUserAgent(context: Context): String {
        val defaultUa = WebSettings.getDefaultUserAgent(context)
        val major = chromeFullVersion(defaultUa).substringBefore('.')
        val mobile = if (defaultUa.contains(" Mobile")) " Mobile" else ""
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0$mobile Safari/537.36"
    }

    fun desktopUserAgent(context: Context): String {
        val major = chromeFullVersion(WebSettings.getDefaultUserAgent(context)).substringBefore('.')
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
    }

    /** Applies WorkSpace's exact UA, Sec-CH-UA client hints, and X-Requested-With removal. */
    fun applyIdentity(settings: WebSettings, context: Context, desktop: Boolean) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            runCatching { WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet()) }
        }
        if (!clientHintsUnavailable && WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            runCatching {
                val base = defaultMetadata ?: WebSettingsCompat.getUserAgentMetadata(settings).also {
                    defaultMetadata = it
                }
                WebSettingsCompat.setUserAgentMetadata(settings, chromeMetadata(base, desktop))
            }.onFailure {
                clientHintsUnavailable = true
            }
        }
        settings.userAgentString = if (desktop) desktopUserAgent(context) else mobileUserAgent(context)
    }

    private fun chromeMetadata(base: UserAgentMetadata, desktop: Boolean): UserAgentMetadata {
        val brands = base.brandVersionList.map { brand ->
            if (brand.brand == WEBVIEW_BRAND) {
                UserAgentMetadata.BrandVersion.Builder(brand).setBrand(CHROME_BRAND).build()
            } else brand
        }.toMutableList()
        if (brands.none { it.brand == CHROME_BRAND }) {
            brands.firstOrNull { it.brand == "Chromium" }?.let {
                brands.add(UserAgentMetadata.BrandVersion.Builder(it).setBrand(CHROME_BRAND).build())
            }
        }
        val builder = UserAgentMetadata.Builder(base).setBrandVersionList(brands)
        if (desktop) {
            builder.setPlatform("Linux")
                .setPlatformVersion("")
                .setArchitecture("x86")
                .setBitness(64)
                .setModel("")
                .setMobile(false)
                .setWow64(false)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA_FORM_FACTORS)) {
            builder.setFormFactors(
                listOf(if (desktop) UserAgentMetadata.FORM_FACTOR_DESKTOP else UserAgentMetadata.FORM_FACTOR_MOBILE)
            )
        }
        return builder.build()
    }

    /** Pure-JVM-safe host extractor (works identically in unit tests without Android Uri stub). */
    internal fun extractHost(urlOrHost: String?): String? {
        if (urlOrHost.isNullOrBlank()) return null
        val trimmed = urlOrHost.trim()
        val parsed = runCatching {
            val u = java.net.URI(if (trimmed.contains("://")) trimmed else "https://$trimmed")
            u.host
        }.getOrNull()
        val fallback = runCatching { Uri.parse(trimmed).host }.getOrNull()
        return (parsed ?: fallback)?.lowercase(Locale.ROOT)?.trimEnd('.')?.takeIf { it.isNotBlank() }
    }
}
