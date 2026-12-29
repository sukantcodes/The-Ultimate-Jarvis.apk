package com.jarvis.assistant.comm.client

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.auth.SupabaseConfig
import com.jarvis.assistant.comm.compat.DeviceCompatibilityProfile
import com.jarvis.assistant.network.NetworkGuard
import com.jarvis.assistant.owner.DeviceTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Authenticated HTTP client for the `jcie-api` Supabase Edge Function (v2).
 * Primary WhatsApp backend: open-source `edouard-claude/whatsapp-mcp` v0.2.0 (Termux local runtime + optional cloud worker).
 * Never logs or persists plaintext provider tokens, QR payloads, or API keys.
 */
object JcieApiClient {

    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val http: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(NetworkGuard.shared)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    sealed class Result<out T> {
        data class Ok<T>(val data: T) : Result<T>()
        data class Error(val code: String, val message: String, val httpStatus: Int = 0) : Result<Nothing>()
    }

    data class ConnectorSummary(
        val id: String,
        val providerType: String,
        val official: Boolean,
        val displayName: String,
        val status: String,
        val healthStatus: String,
        val accountIdentifier: String?,
        val mcpUrl: String?,
        val lastSyncAt: String?,
        val lastErrorSummary: String?,
        val verifiedAt: String?
    )

    data class StatusSnapshot(
        val automationPaused: Boolean,
        val pauseReason: String,
        val defaultReplyDelayMs: Int,
        val autonomousAuthorized: Boolean,
        val geminiLiveBackendConfigured: Boolean,
        val secretsEncryptionConfigured: Boolean,
        val voipSignalingConfigured: Boolean,
        val workerOnline: Boolean,
        val workerLastHeartbeatAt: String?,
        val mcpTokensActive: Int,
        val connectors: List<ConnectorSummary>,
        val activeDevicesCount: Int,
        val policiesCount: Int,
        val pendingEvents: Int,
        val deadLetters: Int
    ) {
        fun whatsAppConnector(): ConnectorSummary? =
            connectors.firstOrNull {
                it.providerType == "edouard_whatsapp_mcp_termux" && it.status != "revoked"
            } ?: connectors.firstOrNull {
                it.providerType == "whatsapp_mcp_bridge" && it.status != "revoked"
            }
    }

    data class PairingInfo(
        val status: String,
        val qrAvailable: Boolean,
        val qrCode: String?,
        val expiresInSeconds: Int,
        val pairedJidMasked: String?,
        val instructions: String
    )

    data class ContactPolicy(
        val id: String,
        val channel: String,
        val contactId: String,
        val displayLabel: String,
        val automationMode: String,
        val allowAutonomousSend: Boolean,
        val replyDelayMs: Int?,
        val maxRepliesPerHour: Int,
        val preferredLanguage: String
    )

    data class IssuedMcpToken(
        val token: String,
        val tokenId: String,
        val label: String,
        val expiresAt: String
    )

    data class VoipConfig(
        val configured: Boolean,
        val signalingUrl: String?,
        val turnConfigured: Boolean,
        val message: String?
    )

    private suspend fun post(payload: JsonObject): Result<JsonObject> {
        if (!SupabaseConfig.isConfigured) {
            return Result.Error("not_configured", "Supabase backend is not configured in this build.")
        }
        val token = when (val auth = AuthManager.validAccessToken()) {
            is AuthResult.Success -> auth.value
            is AuthResult.Failure -> return Result.Error("not_signed_in", auth.message.ifBlank { "Sign in to your JARVIS account first." })
        }
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url("${SupabaseConfig.url}/functions/v1/jcie-api")
                    .header("apikey", SupabaseConfig.publishableKey)
                    .header("Authorization", "Bearer $token")
                    .post(payload.toString().toRequestBody(jsonType))
                    .build()
                http.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    val obj = runCatching { JsonParser.parseString(raw).asJsonObject }.getOrNull()
                    val bodyOk = obj?.get("ok")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let { runCatching { it.asBoolean }.getOrNull() }
                    if (resp.isSuccessful && obj != null && bodyOk != false) {
                        Result.Ok(obj)
                    } else {
                        val code = obj?.str("error") ?: "http_${resp.code}"
                        val msg = obj?.str("message") ?: "Request failed (HTTP ${resp.code})."
                        Result.Error(code, msg, resp.code)
                    }
                }
            } catch (_: IOException) {
                Result.Error("network_error", "Could not reach JARVIS cloud backend.")
            } catch (_: Exception) {
                Result.Error("unexpected_error", "Unexpected communication error.")
            }
        }
    }

    suspend fun fetchStatus(): Result<StatusSnapshot> {
        val body = JsonObject().apply { addProperty("action", "status") }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> {
                val obj = r.data
                val acc = obj.obj("account")
                val connectors = obj.arr("connectors").toListOrEmpty().mapNotNull { el ->
                    val c = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    ConnectorSummary(
                        id = c.str("id").orEmpty(),
                        providerType = c.str("provider_type").orEmpty(),
                        official = c.bool("provider_official"),
                        displayName = c.str("display_name") ?: "WhatsApp MCP",
                        status = c.str("status") ?: "disconnected",
                        healthStatus = c.str("health_status") ?: "unknown",
                        accountIdentifier = c.str("account_identifier"),
                        mcpUrl = c.str("mcp_url"),
                        lastSyncAt = c.str("last_sync_at"),
                        lastErrorSummary = c.str("last_error_summary"),
                        verifiedAt = c.str("verified_at")
                    )
                }
                Result.Ok(
                    StatusSnapshot(
                        automationPaused = acc?.bool("automation_paused") ?: true,
                        pauseReason = acc?.str("pause_reason") ?: "unknown",
                        defaultReplyDelayMs = acc?.int("default_reply_delay_ms") ?: 3500,
                        autonomousAuthorized = acc?.bool("autonomous_messaging_authorized") ?: false,
                        geminiLiveBackendConfigured = obj.bool("gemini_live_backend_configured"),
                        secretsEncryptionConfigured = obj.bool("secrets_encryption_configured"),
                        voipSignalingConfigured = obj.bool("voip_signaling_configured"),
                        workerOnline = obj.bool("worker_online"),
                        workerLastHeartbeatAt = obj.str("worker_last_heartbeat_at"),
                        mcpTokensActive = obj.int("mcp_tokens_active"),
                        connectors = connectors,
                        activeDevicesCount = obj.arr("devices")?.size() ?: 0,
                        policiesCount = obj.int("policies_count"),
                        pendingEvents = obj.int("pending_events"),
                        deadLetters = obj.int("dead_letters")
                    )
                )
            }
        }
    }

    suspend fun voipConfig(): Result<VoipConfig> {
        val body = JsonObject().apply { addProperty("action", "voip_config") }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(
                VoipConfig(
                    configured = r.data.bool("configured"),
                    signalingUrl = r.data.str("signaling_url"),
                    turnConfigured = r.data.bool("turn_configured"),
                    message = r.data.str("message")
                )
            )
        }
    }

    suspend fun registerDevice(
        installId: String,
        udnDeviceId: String?,
        profile: DeviceCompatibilityProfile.CapabilityReport
    ): Result<Long> {
        val body = JsonObject().apply {
            addProperty("action", "register_device")
            addProperty("install_id", installId)
            if (!udnDeviceId.isNullOrBlank()) addProperty("udn_device_id", udnDeviceId)
            addProperty("manufacturer", profile.manufacturer)
            addProperty("brand", profile.brand)
            addProperty("model", profile.model)
            addProperty("device_class", profile.deviceClass.wireValue)
            addProperty("android_release", profile.androidRelease)
            addProperty("api_level", profile.apiLevel)
            addProperty("app_version", profile.appVersion)
            add("capabilities", JsonObject().apply {
                profile.capabilities.forEach { (k, v) -> addProperty(k, v) }
            })
            add("unavailable_reasons", JsonObject().apply {
                profile.unavailableReasons.forEach { (k, v) -> addProperty(k, v) }
            })
        }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(r.data.obj("device")?.long("sync_cursor") ?: 0L)
        }
    }

    suspend fun updateFcmToken(installId: String, fcmToken: String?): Result<Boolean> {
        val body = JsonObject().apply {
            addProperty("action", "update_fcm_token")
            addProperty("install_id", installId)
            if (!fcmToken.isNullOrBlank()) addProperty("fcm_token", fcmToken)
        }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(r.data.bool("fcm_configured"))
        }
    }

    suspend fun revokeDevice(installId: String): Result<Boolean> =
        post(JsonObject().apply {
            addProperty("action", "revoke_device")
            addProperty("install_id", installId)
        }).let { if (it is Result.Ok) Result.Ok(true) else it as Result.Error }

    suspend fun setupMcpBridge(
        bridgeUrl: String,
        bearerToken: String,
        mcpUrl: String?,
        acknowledgeUnofficialRisk: Boolean
    ): Result<String> {
        val body = JsonObject().apply {
            addProperty("action", "connector_setup_mcp_bridge")
            addProperty("bridge_url", bridgeUrl.trim())
            addProperty("bearer_token", bearerToken.trim())
            if (!mcpUrl.isNullOrBlank()) addProperty("mcp_url", mcpUrl.trim())
            addProperty("acknowledge_unofficial_risk", acknowledgeUnofficialRisk)
        }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(r.data.str("status") ?: "disconnected")
        }
    }

    suspend fun pairingStart(): Result<PairingInfo> {
        val body = JsonObject().apply { addProperty("action", "connector_pairing_start") }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(
                PairingInfo(
                    status = r.data.str("status") ?: "pairing",
                    qrAvailable = !r.data.str("qr_code").isNullOrBlank(),
                    qrCode = r.data.str("qr_code"),
                    expiresInSeconds = r.data.int("expires_in_seconds", 60),
                    pairedJidMasked = null,
                    instructions = "Open WhatsApp → Linked Devices → Link a Device, and scan this QR code."
                )
            )
        }
    }

    suspend fun pairingQr(): Result<PairingInfo> {
        val body = JsonObject().apply { addProperty("action", "connector_pairing_qr") }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(
                PairingInfo(
                    status = r.data.str("status") ?: "disconnected",
                    qrAvailable = r.data.bool("qr_available"),
                    qrCode = r.data.str("qr_code"),
                    expiresInSeconds = r.data.int("expires_in_seconds", 0),
                    pairedJidMasked = r.data.str("paired_jid"),
                    instructions = r.data.str("instructions").orEmpty()
                )
            )
        }
    }

    suspend fun verifyConnector(): Result<String> {
        val body = JsonObject().apply { addProperty("action", "connector_verify") }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(r.data.str("status") ?: "disconnected")
        }
    }

    suspend fun reconnectConnector(): Result<String> {
        val body = JsonObject().apply { addProperty("action", "connector_reconnect") }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(r.data.str("status") ?: "reconnecting")
        }
    }

    suspend fun disconnectConnector(): Result<Int> {
        val body = JsonObject().apply { addProperty("action", "connector_disconnect") }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(r.data.int("revoked_count"))
        }
    }

    suspend fun issueMcpToken(label: String = "Android Chatbox MCP"): Result<IssuedMcpToken> {
        val body = JsonObject().apply {
            addProperty("action", "issue_mcp_token")
            addProperty("label", label.take(64))
        }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(
                IssuedMcpToken(
                    token = r.data.str("token").orEmpty(),
                    tokenId = r.data.str("token_id").orEmpty(),
                    label = r.data.str("label") ?: label,
                    expiresAt = r.data.str("expires_at").orEmpty()
                )
            )
        }
    }

    suspend fun revokeMcpToken(tokenId: String? = null): Result<Boolean> {
        val body = JsonObject().apply {
            addProperty("action", "revoke_mcp_token")
            if (!tokenId.isNullOrBlank()) addProperty("token_id", tokenId)
        }
        return post(body).let { if (it is Result.Ok) Result.Ok(true) else it as Result.Error }
    }

    suspend fun setPause(paused: Boolean, reason: String): Result<Boolean> {
        val body = JsonObject().apply {
            addProperty("action", "set_pause")
            addProperty("paused", paused)
            addProperty("reason", reason)
        }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(r.data.bool("automation_paused"))
        }
    }

    suspend fun setAutonomousConsent(authorized: Boolean, defaultDelayMs: Int): Result<Boolean> {
        val body = JsonObject().apply {
            addProperty("action", "set_autonomous_consent")
            addProperty("authorized", authorized)
            addProperty("default_reply_delay_ms", defaultDelayMs.coerceIn(0, 60_000))
        }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(r.data.bool("autonomous_messaging_authorized"))
        }
    }

    suspend fun listPolicies(): Result<List<ContactPolicy>> {
        val body = JsonObject().apply { addProperty("action", "list_policies") }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> {
                val list = r.data.arr("policies").toListOrEmpty().mapNotNull { el ->
                    val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    ContactPolicy(
                        id = o.str("id").orEmpty(),
                        channel = o.str("channel") ?: "whatsapp",
                        contactId = o.str("contact_id").orEmpty(),
                        displayLabel = o.str("display_label").orEmpty(),
                        automationMode = o.str("automation_mode") ?: "human_review",
                        allowAutonomousSend = o.bool("allow_autonomous_send"),
                        replyDelayMs = o.get("reply_delay_ms")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() },
                        maxRepliesPerHour = o.int("max_replies_per_hour", 6),
                        preferredLanguage = o.str("preferred_language") ?: "auto"
                    )
                }
                Result.Ok(list)
            }
        }
    }

    suspend fun upsertPolicy(
        contactId: String,
        displayLabel: String,
        automationMode: String,
        allowAutonomousSend: Boolean,
        replyDelayMs: Int?,
        preferredLanguage: String = "auto",
        maxRepliesPerHour: Int = 6
    ): Result<Boolean> {
        val body = JsonObject().apply {
            addProperty("action", "upsert_policy")
            addProperty("channel", "whatsapp")
            addProperty("contact_id", contactId.trim())
            addProperty("display_label", displayLabel.trim())
            addProperty("automation_mode", automationMode)
            addProperty("allow_autonomous_send", allowAutonomousSend)
            if (replyDelayMs != null) addProperty("reply_delay_ms", replyDelayMs.coerceIn(0, 60_000))
            addProperty("max_replies_per_hour", maxRepliesPerHour.coerceIn(0, 60))
            addProperty("preferred_language", preferredLanguage)
        }
        return post(body).let { if (it is Result.Ok) Result.Ok(true) else it as Result.Error }
    }

    suspend fun deletePolicy(policyId: String): Result<Boolean> {
        val body = JsonObject().apply {
            addProperty("action", "delete_policy")
            addProperty("id", policyId)
        }
        return post(body).let { if (it is Result.Ok) Result.Ok(true) else it as Result.Error }
    }

    suspend fun replayDeadLetter(deadLetterId: String): Result<Boolean> {
        val body = JsonObject().apply {
            addProperty("action", "replay_dead_letter")
            addProperty("dead_letter_id", deadLetterId)
        }
        return post(body).let { if (it is Result.Ok) Result.Ok(true) else it as Result.Error }
    }

    suspend fun recordCall(
        context: Context,
        callKind: String,
        direction: String,
        remotePartyLabel: String,
        consentDisclosed: Boolean,
        humanTakeover: Boolean,
        durationSeconds: Int,
        status: String,
        summaryText: String,
        failureReason: String? = null
    ): Result<String> {
        val installId = DeviceTelemetry.getOrCreateInstallId(context)
        val body = JsonObject().apply {
            addProperty("action", "record_call")
            addProperty("device_install_id", installId)
            addProperty("call_kind", callKind)
            addProperty("direction", direction)
            addProperty("remote_party_label", remotePartyLabel.take(80))
            addProperty("consent_disclosed", consentDisclosed)
            addProperty("human_takeover", humanTakeover)
            addProperty("duration_seconds", durationSeconds.coerceAtLeast(0))
            addProperty("status", status)
            addProperty("summary_text", summaryText.take(1000))
            if (!failureReason.isNullOrBlank()) addProperty("failure_reason", failureReason.take(200))
        }
        return when (val r = post(body)) {
            is Result.Error -> r
            is Result.Ok -> Result.Ok(r.data.obj("call")?.str("id").orEmpty())
        }
    }

    suspend fun reportTermuxRuntime(
        status: String,
        healthStatus: String,
        accountIdentifier: String?,
        toolCount: Int,
        termuxInstalled: Boolean,
        bridgeAlive: Boolean,
        mcpAlive: Boolean,
        upstreamVersion: String,
        architecture: String,
        lastErrorCode: String? = null,
        lastErrorSummary: String? = null
    ): Result<Boolean> {
        val body = JsonObject().apply {
            addProperty("action", "termux_runtime_report")
            addProperty("status", status)
            addProperty("health_status", healthStatus)
            if (!accountIdentifier.isNullOrBlank()) addProperty("account_identifier", accountIdentifier.take(80))
            addProperty("tool_count", toolCount.coerceIn(0, 500))
            addProperty("termux_installed", termuxInstalled)
            addProperty("bridge_alive", bridgeAlive)
            addProperty("mcp_alive", mcpAlive)
            addProperty("upstream_version", upstreamVersion.take(24))
            addProperty("architecture", architecture.take(32))
            if (!lastErrorCode.isNullOrBlank()) addProperty("last_error_code", lastErrorCode.take(64))
            if (!lastErrorSummary.isNullOrBlank()) addProperty("last_error_summary", lastErrorSummary.take(280))
        }
        return post(body).let { if (it is Result.Ok) Result.Ok(true) else it as Result.Error }
    }

    private fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString

    private fun JsonObject.bool(key: String): Boolean =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let { runCatching { it.asBoolean }.getOrDefault(false) } ?: false

    private fun JsonObject.int(key: String, fallback: Int = 0): Int =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() } ?: fallback

    private fun JsonObject.long(key: String): Long =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let { runCatching { it.asLong }.getOrNull() } ?: 0L

    private fun JsonObject.obj(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arr(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonArray?.toListOrEmpty() = this?.map { it } ?: emptyList()
}
