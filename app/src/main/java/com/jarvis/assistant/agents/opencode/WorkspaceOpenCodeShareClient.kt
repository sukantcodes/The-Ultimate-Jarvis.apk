package com.jarvis.assistant.agents.opencode

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Discovers the sibling JARVIS WorkSpace (`ai.jarrvis`) OpenCode bridge and full runtime state. */
class WorkspaceOpenCodeShareClient(private val context: Context) {

    suspend fun discover(): Result<Config> = withContext(Dispatchers.IO) {
        runCatching {
            val bundle = context.contentResolver.call(
                Uri.parse("content://$AUTHORITY"),
                METHOD_CONFIG,
                null,
                null
            )
            parse(bundle).getOrThrow()
        }
    }

    suspend fun discoverState(): Discovery = withContext(Dispatchers.IO) {
        val installed = isWorkspaceInstalled(context)
        if (!installed) return@withContext Discovery.WorkspaceNotInstalled
        runCatching {
            val bundle = context.contentResolver.call(
                Uri.parse("content://$AUTHORITY"),
                METHOD_CONFIG,
                null,
                null
            )
            if (bundle == null) {
                return@runCatching Discovery.Unavailable(
                    "JARVIS WorkSpace is installed but its bridge provider ($AUTHORITY) did not answer. Open WorkSpace once or update it to the latest version."
                )
            }
            parseDiscovery(bundle)
        }.getOrElse { e ->
            Discovery.Unavailable(
                "Could not reach JARVIS WorkSpace (${e.message ?: e.javaClass.simpleName}). Open WorkSpace once and try again."
            )
        }
    }

    companion object {
        const val WORKSPACE_PACKAGE = "ai.jarrvis"
        const val AUTHORITY = "ai.jarrvis.opencode.share"
        const val METHOD_CONFIG = "config"

        internal const val KEY_OK = "ok"
        internal const val KEY_BRIDGE_URL = "bridge_url"
        internal const val KEY_FRAMED_HEADER = "framed_header"
        internal const val KEY_EDGE_HEADER_NAME = "edge_header_name"
        internal const val KEY_EDGE_HEADER_VALUE = "edge_header_value"
        internal const val KEY_BRIDGE_RUNNING = "bridge_running"
        internal const val KEY_BRIDGE_STATUS_KNOWN = "bridge_status_known"
        internal const val KEY_OPENCODE_ENABLED = "opencode_enabled"
        internal const val KEY_OPENCODE_INSTALLED = "opencode_installed"
        internal const val KEY_PROVIDER_COUNT = "provider_count"
        internal const val KEY_HAS_CONNECTED_PROVIDER_HINT = "has_connected_provider_hint"

        private val FRAMED_HEADER = Regex("^x-ag[0-9a-z]{12}_9qx$")

        fun isWorkspaceInstalled(context: Context): Boolean = runCatching {
            val info = context.packageManager.getPackageInfo(WORKSPACE_PACKAGE, 0)
            info.applicationInfo?.enabled != false
        }.getOrDefault(false)

        /** Pure helper verifying whether a saved bridge URL should be treated as stale/unconfigured. */
        fun isStaleBridgeUrl(url: String): Boolean {
            val clean = url.trim().trimEnd('/')
            return clean.isBlank() || clean == OpenCodePreferences.LEGACY_DEFAULT_BRIDGE_URL
        }

        /** Quick GET /api/health probe confirming the discovered bridge is genuinely listening. */
        fun verifyBridgeHealth(config: Config): Boolean = runCatching {
            if (!isValidHttpUrl(config.bridgeUrl)) return@runCatching false
            val client = okhttp3.OkHttpClient.Builder()
                .connectTimeout(1_500L, java.util.concurrent.TimeUnit.MILLISECONDS)
                .readTimeout(2_000L, java.util.concurrent.TimeUnit.MILLISECONDS)
                .callTimeout(2_500L, java.util.concurrent.TimeUnit.MILLISECONDS)
                .build()
            val req = okhttp3.Request.Builder()
                .url("${config.bridgeUrl.trimEnd('/')}/api/health")
                .header(config.framedHeaderName, "true")
                .apply {
                    if (!config.edgeHeaderName.isNullOrBlank() && !config.edgeHeaderValue.isNullOrBlank()) {
                        header(config.edgeHeaderName, config.edgeHeaderValue)
                    }
                }
                .get()
                .build()
            client.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)

        internal fun parseConfigStrict(b: Bundle): Result<Config> = runCatching {
            val bridgeUrl = b.getString(KEY_BRIDGE_URL).orEmpty().trim().trimEnd('/')
            require(isValidHttpUrl(bridgeUrl)) { "Workspace returned an invalid bridge URL." }

            val framedHeader = b.getString(KEY_FRAMED_HEADER).orEmpty().trim()
            require(FRAMED_HEADER.matches(framedHeader)) { "Workspace returned an invalid bridge header." }

            val edgeName = b.getString(KEY_EDGE_HEADER_NAME).orEmpty().trim()
            val edgeValue = b.getString(KEY_EDGE_HEADER_VALUE).orEmpty()
            require(
                (edgeName.isBlank() && edgeValue.isBlank()) ||
                    (isValidEdgeName(edgeName) && isValidEdgeValue(edgeValue))
            ) {
                "Workspace returned an invalid edge header."
            }

            Config(
                bridgeUrl = bridgeUrl,
                framedHeaderName = framedHeader,
                edgeHeaderName = edgeName.takeIf { it.isNotBlank() },
                edgeHeaderValue = edgeValue.takeIf { it.isNotBlank() },
                providerCount = b.getInt(KEY_PROVIDER_COUNT, 0).coerceAtLeast(0),
                hasConnectedProviderHint = b.getBoolean(KEY_HAS_CONNECTED_PROVIDER_HINT, false)
            )
        }

        internal fun parse(bundle: Bundle?): Result<Config> = runCatching {
            val b = bundle ?: error("Workspace did not return a configuration.")
            require(b.getBoolean(KEY_OK, false)) { "Workspace bridge did not provide a usable configuration." }
            require(b.getBoolean(KEY_BRIDGE_RUNNING, false)) { "Workspace OpenCode bridge is not running." }
            require(b.getBoolean(KEY_BRIDGE_STATUS_KNOWN, false)) { "Workspace bridge status is unavailable." }
            require(b.getBoolean(KEY_OPENCODE_ENABLED, false)) { "OpenCode is disabled in Workspace." }
            require(b.getBoolean(KEY_OPENCODE_INSTALLED, false)) { "OpenCode is not installed in Workspace." }
            parseConfigStrict(b).getOrThrow()
        }

        internal fun parseDiscovery(bundle: Bundle?): Discovery {
            val b = bundle ?: return Discovery.Unavailable("JARVIS WorkSpace did not respond. Open WorkSpace once and try again.")
            if (!b.getBoolean(KEY_OK, false)) {
                return Discovery.Unavailable("JARVIS WorkSpace denied or could not share its bridge status.")
            }
            val running = b.getBoolean(KEY_BRIDGE_RUNNING, false)
            val statusKnown = b.getBoolean(KEY_BRIDGE_STATUS_KNOWN, false)
            val enabled = b.getBoolean(KEY_OPENCODE_ENABLED, false)
            val installed = b.getBoolean(KEY_OPENCODE_INSTALLED, false)

            if (!running || !statusKnown) {
                return Discovery.BridgeStopped(opencodeInstalled = installed)
            }
            if (!enabled) {
                return Discovery.OpenCodeDisabled
            }
            val configRes = parseConfigStrict(b)
            if (configRes.isFailure) {
                return Discovery.Unavailable(
                    configRes.exceptionOrNull()?.message ?: "JARVIS WorkSpace returned an invalid bridge configuration."
                )
            }
            val config = configRes.getOrThrow()
            return if (installed) {
                Discovery.Ready(config)
            } else {
                Discovery.NeedsInstall(config)
            }
        }

        private fun isValidHttpUrl(value: String): Boolean = runCatching {
            val uri = URI(value)
            (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
                !uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null
        }.getOrDefault(false)

        private fun isValidEdgeName(value: String): Boolean =
            value.length <= 64 && value.isNotBlank() && value.all { (it.isLetterOrDigit() && it.code < 128) || it == '-' }

        private fun isValidEdgeValue(value: String): Boolean =
            value.length in 8..200 && value.all { it.code in 33..126 && it != '"' && it != '\\' && it != '\'' }
    }

    sealed class Discovery {
        data class Ready(val config: Config) : Discovery()
        data class NeedsInstall(val config: Config) : Discovery()
        data class BridgeStopped(val opencodeInstalled: Boolean) : Discovery()
        data object OpenCodeDisabled : Discovery()
        data object WorkspaceNotInstalled : Discovery()
        data class Unavailable(val reason: String) : Discovery()
    }

    data class Config(
        val bridgeUrl: String,
        val framedHeaderName: String,
        val edgeHeaderName: String?,
        val edgeHeaderValue: String?,
        val providerCount: Int = 0,
        val hasConnectedProviderHint: Boolean = false
    )
}
