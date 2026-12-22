package ai.antigem.data.opencode

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import ai.antigem.data.agent.AgentPreferences
import ai.antigem.data.preferences.AuthPreferences
import ai.antigem.domain.model.AgentKind
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Shares this app's bridge configuration with the sibling JARVIS app (com.jarvis.assistant) so its Agents Mode can
 * connect to the same running bridge/OpenCode runtime without a manually entered token or server password.
 *
 * Exported (no manifest permission), so access is enforced here: only a caller whose UID belongs to exactly
 * `com.jarvis.assistant` is served. No API keys or tokens are ever placed in the returned Bundle beyond
 * the bridge's own request header names/values (which JARVIS needs to talk to the bridge).
 */
class OpenCodeShareProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != METHOD_CONFIG && method != METHOD_SYNC) return null
        if (!isAllowedCaller()) return Bundle().apply { putBoolean(KEY_OK, false) }
        return runCatching { buildConfigBundle() }.getOrElse { Bundle().apply { putBoolean(KEY_OK, false) } }
    }

    private fun isAllowedCaller(): Boolean {
        val ctx = context ?: return false
        val uid = Binder.getCallingUid()
        val packages = try {
            ctx.packageManager.getPackagesForUid(uid)
        } catch (_: Exception) {
            null
        } ?: return false
        return packages.size == 1 && packages[0] == ALLOWED_PACKAGE
    }

    private fun buildConfigBundle(): Bundle {
        val ctx = context ?: return Bundle().apply { putBoolean(KEY_OK, false) }
        val prefs = AuthPreferences(ctx)
        // Initialize the in-memory security token from storage before reading the static values.
        prefs.getSecurityTokenSync()
        val bridgeUrl = AuthPreferences.currentBridgeHttpUrl
        val framedHeader = AuthPreferences.currentFramedHeader
        val edge = AuthPreferences.edgeHeader()
        val chroot = prefs.isChrootModeSync()

        val (running, known) = checkBridgeHealth(bridgeUrl, framedHeader, edge)

        val opencodeEnabled = AgentKind.OPENCODE in AgentPreferences.enabledSync(ctx)
        val opencodeInstalled = isOpenCodeInstalled(ctx, prefs)

        val home = File(ctx.filesDir, "home")
        val providersFile = File(home, ".antigem_bridge/opencode/custom_providers.json")
        var providerCount = 0
        var hasConnectedHint = false
        try {
            if (providersFile.isFile) {
                val arr = JSONArray(providersFile.readText())
                providerCount = arr.length()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val key = obj.optString("api_key", "")
                    val base = obj.optString("base_url", "")
                    if (key.isNotBlank() || base.isNotBlank()) {
                        hasConnectedHint = true
                        break
                    }
                }
            }
        } catch (_: Exception) {
            // best effort
        }

        return Bundle().apply {
            putBoolean(KEY_OK, true)
            putString(KEY_BRIDGE_URL, bridgeUrl)
            putString(KEY_FRAMED_HEADER, framedHeader)
            putString(KEY_EDGE_HEADER_NAME, edge?.first ?: "")
            putString(KEY_EDGE_HEADER_VALUE, edge?.second ?: "")
            putBoolean(KEY_REMOTE_MODE, AuthPreferences.currentRemoteMode)
            putBoolean(KEY_REMOTE_TUNNEL, AuthPreferences.currentRemoteTunnel)
            putBoolean(KEY_CHROOT, chroot)
            putBoolean(KEY_BRIDGE_RUNNING, running)
            putBoolean(KEY_BRIDGE_STATUS_KNOWN, known)
            putBoolean(KEY_OPENCODE_ENABLED, opencodeEnabled)
            putBoolean(KEY_OPENCODE_INSTALLED, opencodeInstalled)
            putInt(KEY_PROVIDER_COUNT, providerCount)
            putBoolean(KEY_HAS_CONNECTED_PROVIDER_HINT, hasConnectedHint)
        }
    }

    private fun checkBridgeHealth(
        bridgeUrl: String,
        framedHeader: String,
        edge: Pair<String, String>?,
    ): Pair<Boolean, Boolean> {
        return try {
            val client = OkHttpClient.Builder()
                .connectTimeout(1200, TimeUnit.MILLISECONDS)
                .readTimeout(1500, TimeUnit.MILLISECONDS)
                .callTimeout(2000, TimeUnit.MILLISECONDS)
                .build()
            val builder = Request.Builder()
                .url(bridgeUrl.trimEnd('/') + "/api/health")
                .get()
                .header(framedHeader, "true")
            if (edge != null) builder.header(edge.first, edge.second)
            client.newCall(builder.build()).execute().use { resp ->
                resp.isSuccessful to true
            }
        } catch (_: Exception) {
            false to false
        }
    }

    private fun isOpenCodeInstalled(ctx: Context, prefs: AuthPreferences): Boolean {
        val home = File(ctx.filesDir, "home")
        val defaultBin = File(home, ".opencode/bin/opencode")
        if (defaultBin.exists() && defaultBin.canExecute()) return true
        val configured = prefs.getOpenCodeBinaryPathSync().trim()
        if (configured.isEmpty()) return false
        val expanded = when {
            configured == "~" -> home.absolutePath
            configured.startsWith("~/") -> File(home, configured.removePrefix("~/")).absolutePath
            else -> configured
        }
        val f = File(expanded)
        return f.exists() && f.canExecute()
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val METHOD_CONFIG = "config"
        const val METHOD_SYNC = "sync"
        const val ALLOWED_PACKAGE = "com.jarvis.assistant"

        const val KEY_OK = "ok"
        const val KEY_BRIDGE_URL = "bridge_url"
        const val KEY_FRAMED_HEADER = "framed_header"
        const val KEY_EDGE_HEADER_NAME = "edge_header_name"
        const val KEY_EDGE_HEADER_VALUE = "edge_header_value"
        const val KEY_REMOTE_MODE = "remote_mode"
        const val KEY_REMOTE_TUNNEL = "remote_tunnel"
        const val KEY_CHROOT = "chroot"
        const val KEY_BRIDGE_RUNNING = "bridge_running"
        const val KEY_BRIDGE_STATUS_KNOWN = "bridge_status_known"
        const val KEY_OPENCODE_ENABLED = "opencode_enabled"
        const val KEY_OPENCODE_INSTALLED = "opencode_installed"
        const val KEY_PROVIDER_COUNT = "provider_count"
        const val KEY_HAS_CONNECTED_PROVIDER_HINT = "has_connected_provider_hint"

        fun authority(packageName: String) = "$packageName.opencode.share"
    }
}
