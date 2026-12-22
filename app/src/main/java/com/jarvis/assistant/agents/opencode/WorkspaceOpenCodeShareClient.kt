package com.jarvis.assistant.agents.opencode

import android.content.Context
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI

/** Discovers the sibling Workspace app's already-running OpenCode bridge. */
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

    companion object {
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

        internal fun parse(bundle: Bundle?): Result<Config> = runCatching {
            val b = bundle ?: error("Workspace did not return a configuration.")
            require(b.getBoolean(KEY_OK, false)) { "Workspace bridge did not provide a usable configuration." }
            require(b.getBoolean(KEY_BRIDGE_RUNNING, false)) { "Workspace OpenCode bridge is not running." }
            require(b.getBoolean(KEY_BRIDGE_STATUS_KNOWN, false)) { "Workspace bridge status is unavailable." }
            require(b.getBoolean(KEY_OPENCODE_ENABLED, false)) { "OpenCode is disabled in Workspace." }
            require(b.getBoolean(KEY_OPENCODE_INSTALLED, false)) { "OpenCode is not installed in Workspace." }

            val bridgeUrl = b.getString(KEY_BRIDGE_URL).orEmpty().trim().trimEnd('/')
            require(isValidHttpUrl(bridgeUrl)) { "Workspace returned an invalid bridge URL." }

            val framedHeader = b.getString(KEY_FRAMED_HEADER).orEmpty().trim()
            require(FRAMED_HEADER.matches(framedHeader)) { "Workspace returned an invalid bridge header." }

            val edgeName = b.getString(KEY_EDGE_HEADER_NAME).orEmpty().trim()
            val edgeValue = b.getString(KEY_EDGE_HEADER_VALUE).orEmpty()
            require((edgeName.isBlank() && edgeValue.isBlank()) || (isValidEdgeName(edgeName) && isValidEdgeValue(edgeValue))) {
                "Workspace returned an invalid edge header."
            }

            Config(
                bridgeUrl = bridgeUrl,
                framedHeaderName = framedHeader,
                edgeHeaderName = edgeName.takeIf { it.isNotBlank() },
                edgeHeaderValue = edgeValue.takeIf { it.isNotBlank() }
            )
        }

        private val FRAMED_HEADER = Regex("^x-ag[0-9a-z]{12}_9qx$")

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

    data class Config(
        val bridgeUrl: String,
        val framedHeaderName: String,
        val edgeHeaderName: String?,
        val edgeHeaderValue: String?
    )
}
