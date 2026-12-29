package com.jarvis.assistant.owner

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.auth.AuthManager
import com.jarvis.assistant.auth.AuthResult
import com.jarvis.assistant.auth.SupabaseConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Talks to the "owner-dashboard" Edge Function. The password is sent over TLS to the server and is never
 * stored, logged or kept in a field; verification and every authorization decision happen server-side.
 * Request and response bodies are never logged.
 */
object OwnerDashboardClient {
    private val http = OkHttpClient.Builder().addInterceptor(com.jarvis.assistant.network.NetworkGuard.shared).callTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private class Raw(val code: Int, val body: JsonObject?)

    // ── Session ─────────────────────────────────────────────────────────────────────────────────

    suspend fun verify(password: CharArray): OwnerResult<VerifiedSession> {
        val payload = JsonObject().apply {
            addProperty("action", "verify")
            addProperty("password", String(password))
        }
        val raw = post(payload, sessionToken = null)
        java.util.Arrays.fill(password, '\u0000')
        return when (raw) {
            is OwnerResult.Ok -> {
                val r = raw.value
                when (r.code) {
                    200 -> {
                        val token = r.body?.str("token")
                        val exp = r.body?.str("expires_at")?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
                        if (token.isNullOrBlank() || exp == null) OwnerResult.Error
                        else OwnerResult.Ok(VerifiedSession(token, exp)).also { OwnerSession.start(token, exp) }
                    }
                    401 -> OwnerResult.Denied
                    429 -> OwnerResult.Locked(r.body?.get("retry_after")?.asIntOrNull() ?: 60)
                    503 -> OwnerResult.Unavailable
                    else -> OwnerResult.Error
                }
            }
            else -> raw.asFailure()
        }
    }

    /** Revokes the session on the server (best effort) and always clears it locally. */
    suspend fun endSession() {
        // Drop local access immediately; the server-side revoke then runs with the captured token.
        val token = OwnerSession.token()
        OwnerSession.clear()
        if (token != null) post(JsonObject().apply { addProperty("action", "logout") }, sessionToken = token)
    }

    // ── Data ────────────────────────────────────────────────────────────────────────────────────

    suspend fun overview(): OwnerResult<OverviewData> =
        call(JsonObject().apply { addProperty("action", "summary") }) { b ->
            val c = b.obj("counts") ?: JsonObject()
            val modes = b.obj("modes") ?: JsonObject()
            OverviewData(
                totalAccounts = c.long("total_accounts"),
                accountsActive30d = c.long("accounts_active_30d"),
                totalDevices = c.long("total_devices"),
                devicesActive24h = c.long("devices_active_24h"),
                devicesActive7d = c.long("devices_active_7d"),
                signins24h = c.long("signins_24h"),
                signins7d = c.long("signins_7d"),
                appOpens24h = c.long("app_opens_24h"),
                distinctIps30d = c.long("distinct_ips_30d"),
                freeUsers = modes.long("free"),
                proUsers = modes.get("pro")?.takeIf { !it.isJsonNull }?.asLong,
                proNote = modes.str("note") ?: "",
                presenceNote = b.obj("presence")?.str("note") ?: "",
                ipRetentionDays = b.obj("retention")?.get("ip_days")?.asIntOrNull() ?: 0,
                recentSignins = b.arr("recent_signins").toEventRows(),
                recentActivity = b.arr("recent_activity").toEventRows()
            )
        }

    suspend fun trends(days: Int): OwnerResult<TrendsData> =
        call(JsonObject().apply { addProperty("action", "trends"); addProperty("days", days) }) { b ->
            val sec = b.obj("security") ?: JsonObject()
            TrendsData(
                days = b.long("days").toInt(),
                daily = (b.arr("daily") ?: JsonArray()).map {
                    val o = it.asJsonObject
                    DayPoint(o.str("day") ?: "", o.long("sign_ins").toInt(), o.long("app_opens").toInt(), o.long("new_devices").toInt())
                },
                models = b.arr("models").toCounts(),
                androidVersions = b.arr("android_versions").toCounts(),
                appVersions = b.arr("app_versions").toCounts(),
                providers = b.arr("providers").toCounts(),
                lockedNow = sec.long("locked_now"),
                failedAttempts24h = sec.long("failed_attempts_24h"),
                activeDashboardSessions = sec.long("active_dashboard_sessions")
            )
        }

    suspend fun devices(page: Int, search: String, activeWithinDays: Int): OwnerResult<OwnerPage> =
        call(JsonObject().apply {
            addProperty("action", "devices"); addProperty("page", page); addProperty("page_size", PAGE_SIZE)
            if (search.isNotBlank()) addProperty("search", search.trim())
            if (activeWithinDays > 0) addProperty("active_within_days", activeWithinDays)
        }) { b ->
            b.toPage { r ->
                val model = r.str("device_model") ?: "Unknown device"
                OwnerRow(
                    title = model,
                    line2 = "Android ${r.str("android_version") ?: "?"} · JARVIS ${r.str("app_version") ?: "?"}",
                    line3 = "Device ${shortId(r.str("install_id"))} · Account ${shortId(r.str("user_id"))}\n" +
                        "First seen ${fmt(r.str("first_seen_at"))} · Last active ${fmt(r.str("last_seen_at"))}\n" +
                        "Mode: Free (no Pro backend)",
                    badge = if (r.str("status") == "recently_active") "ACTIVE 24H" else "INACTIVE",
                    tone = if (r.str("status") == "recently_active") OwnerPalette.GREEN else OwnerPalette.GREY,
                    detail = "Model\n$model\n\nAndroid version\n${r.str("android_version") ?: "?"}\n\n" +
                        "JARVIS version\n${r.str("app_version") ?: "?"}\n\nDevice (install) ID\n${r.str("install_id") ?: "—"}\n\n" +
                        "Account ID\n${r.str("user_id") ?: "—"}\n\nFirst registered\n${fmt(r.str("first_seen_at"))}\n\n" +
                        "Last active\n${fmt(r.str("last_seen_at"))}\n\nMode\nFree (no Pro entitlement backend)"
                )
            }
        }

    suspend fun ips(page: Int, search: String): OwnerResult<OwnerPage> =
        call(JsonObject().apply {
            addProperty("action", "ips"); addProperty("page", page); addProperty("page_size", PAGE_SIZE)
            if (search.isNotBlank()) addProperty("search", search.trim())
        }) { b ->
            b.toPage { r ->
                val dev = r.obj("app_devices")
                OwnerRow(
                    title = r.str("ip") ?: "—",
                    line2 = "Account ${shortId(r.str("user_id"))} · ${dev?.str("device_model") ?: "device"}",
                    line3 = "First ${fmt(r.str("first_seen_at"))} · Last ${fmt(r.str("last_seen_at"))}",
                    badge = "${r.get("request_count")?.asIntOrNull() ?: 0}×",
                    tone = OwnerPalette.CYAN,
                    detail = "IP address\n${r.str("ip") ?: "—"}\n\nAccount ID\n${r.str("user_id") ?: "—"}\n\n" +
                        "Device ID\n${dev?.str("install_id") ?: r.str("device_id") ?: "—"}\n\nFirst observed\n${fmt(r.str("first_seen_at"))}\n\n" +
                        "Last observed\n${fmt(r.str("last_seen_at"))}\n\nObserved requests\n${r.get("request_count")?.asIntOrNull() ?: 0}\n\n" +
                        "IP addresses are approximate network identifiers, not locations."
                )
            }
        }

    suspend fun events(page: Int, type: String): OwnerResult<OwnerPage> =
        call(JsonObject().apply {
            addProperty("action", "events"); addProperty("page", page); addProperty("page_size", PAGE_SIZE)
            if (type.isNotBlank()) addProperty("event_type", type)
        }) { b -> b.toPage { it.toEventRow() } }

    suspend fun blocks(): OwnerResult<OwnerPage> =
        call(JsonObject().apply { addProperty("action", "blocks") }) { b ->
            val items = b.arr("items") ?: JsonArray()
            OwnerPage(items.map { e ->
                val r = e.asJsonObject
                val type = r.str("block_type") ?: "?"
                val target = r.str("target_value") ?: "—"
                OwnerRow(target, type.uppercase() + " BLOCK", (r.str("reason") ?: "").ifBlank { "No reason supplied" } + " · " + fmt(r.str("created_at")), "BLOCKED", OwnerPalette.RED, "BLOCK|" + type + "|" + target)
            }, b.get("total")?.asIntOrNull() ?: items.size(), 0, PAGE_SIZE)
        }

    suspend fun users(page: Int, search: String): OwnerResult<OwnerPage> =
        call(JsonObject().apply {
            addProperty("action", "users"); addProperty("page", page); addProperty("page_size", PAGE_SIZE)
            if (search.isNotBlank()) addProperty("search", search.trim())
        }) { b ->
            b.toPage { r ->
                val email = r.str("email") ?: "No email available"
                val id = r.str("user_id") ?: "—"
                val devs = r.arr("devices") ?: JsonArray()
                val ips = r.arr("ips") ?: JsonArray()
                val deviceText = devs.mapNotNull { it.asJsonObject.str("device_model") }.distinct().joinToString(", ").ifBlank { "No device reported" }
                val ipText = ips.mapNotNull { it.asString }.distinct().joinToString(", ").ifBlank { "No IP observed" }
                val blocked = r.get("blocked")?.asBoolean == true
                OwnerRow(email, devs.size().toString() + " device(s) · " + ips.size() + " IP(s)", "Account " + shortId(id) + " · " + if (blocked) "BLOCKED" else "ALLOWED", if (blocked) "BLOCKED" else "USER", if (blocked) OwnerPalette.RED else OwnerPalette.GREEN, "Email\n" + email + "\n\nUser ID\n" + id + "\n\nDevices\n" + deviceText + "\n\nObserved IPs\n" + ipText + "\n\nCreated\n" + fmt(r.str("created_at")) + "\n\nLast sign in\n" + fmt(r.str("last_sign_in_at")))
            }
        }

    suspend fun setBlock(type: String, target: String, reason: String = "", blocked: Boolean): OwnerResult<Boolean> =
        call(JsonObject().apply {
            addProperty("action", if (blocked) "block" else "unblock")
            addProperty("block_type", type); addProperty("target_value", target)
            if (reason.isNotBlank()) addProperty("reason", reason)
        }) { true }

    suspend fun commIntelligence(context: android.content.Context? = null): OwnerResult<OwnerPage> =
        call(JsonObject().apply { addProperty("action", "comm_intelligence") }) { b ->
            val available = b.get("available")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean == true
            val geminiCfg = b.get("gemini_live_configured")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean == true
            val encCfg = b.get("secrets_encryption_configured")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean == true
            val voipCfg = b.get("voip_signaling_configured")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean == true
            val errorKind = b.str("error_kind").orEmpty()
            val byokKeyMode = runCatching {
                com.jarvis.assistant.JarvisApp.instance.preferences.voipGeminiKeySource()
            }.getOrDefault("none")
            val hasTurnLocal = runCatching {
                com.jarvis.assistant.JarvisApp.instance.preferences.voipTurnUrl.isNotBlank()
            }.getOrDefault(false)
            val hasCustomSigLocal = runCatching {
                com.jarvis.assistant.JarvisApp.instance.preferences.voipSignalingUrl.isNotBlank()
            }.getOrDefault(false)
            val localRows = context?.let { buildLocalRuntimeRows(it) }.orEmpty()
            if (!available) {
                val isMigrationMissing = errorKind == "migration_missing"
                val title = if (isMigrationMissing) "JCIE Schema Not Applied" else "JCIE Status Unavailable"
                val badge = if (isMigrationMissing) "SETUP" else "ERROR"
                val tone = if (isMigrationMissing) OwnerPalette.AMBER else OwnerPalette.RED
                val setupRows = localRows + OwnerRow(
                    title = title,
                    line2 = b.str("note") ?: "Apply 20261228000000_jcie_core.sql to enable live stats.",
                    line3 = "VoIP BYOK key: $byokKeyMode · Vault: ${if (encCfg) "Set" else "Missing"} · WebRTC: STUN${if (hasTurnLocal) "+TURN" else " built-in"}",
                    badge = badge,
                    tone = tone,
                    detail = "Error kind: ${errorKind.ifBlank { "unknown" }}\n\nAll Gemini keys are strictly on-device BYOK (zero server-side Gemini key stored). Apply supabase/migrations/20261228000000_jcie_core.sql for backend JCIE logs, and pair WhatsApp via JARVIS Termux runtime."
                )
                return@call OwnerPage(
                    rows = setupRows,
                    total = setupRows.size,
                    page = 0,
                    pageSize = setupRows.size.coerceAtLeast(1),
                    note = b.str("note") ?: "Communication Intelligence status could not be loaded."
                )
            }

            val rows = mutableListOf<OwnerRow>()
            rows.addAll(localRows)
            val queue = b.obj("queue")
            val accounts = b.obj("accounts")
            val devices = b.obj("devices")
            val workers = b.arr("workers") ?: JsonArray()
            val connectors = b.arr("connectors") ?: JsonArray()
            val recent = b.arr("recent_actions") ?: JsonArray()
            val security = b.arr("security_logs") ?: JsonArray()
            val activeMcpTokens = b.long("active_mcp_tokens_count")

            // 1) Emergency automation pause action row (global scope with explicit confirmation)
            val pausedCount = accounts?.long("paused") ?: 0L
            val totalAccounts = accounts?.long("total") ?: 0L
            val allPaused = totalAccounts > 0L && pausedCount == totalAccounts
            rows.add(
                OwnerRow(
                    title = if (allPaused) "Emergency Pause ACTIVE" else "Emergency Automation Pause",
                    line2 = "$pausedCount / $totalAccounts account(s) paused · Autonomous authorized: ${accounts?.long("autonomous_authorized") ?: 0}",
                    line3 = if (allPaused) "Tap to clear owner global pause (keeps user pauses)" else "Tap to immediately pause all autonomous replies",
                    badge = if (allPaused) "PAUSED" else "CONTROL",
                    tone = if (allPaused) OwnerPalette.AMBER else OwnerPalette.RED,
                    detail = if (allPaused) {
                        "Clears owner-initiated global pauses across JCIE accounts. User-specific pauses and initial_setup remain protected."
                    } else {
                        "Sets automation_paused=true across all JCIE accounts."
                    },
                    actionKind = "jcie_pause",
                    actionFlag = !allPaused
                )
            )

            // 2) VoIP WebRTC, BYOK Key Policy & Vault
            val sigMode = when {
                hasCustomSigLocal -> "Custom WSS"
                voipCfg -> "Backend WSS"
                else -> "Supabase Realtime (built-in)"
            }
            val iceMode = if (hasTurnLocal) "STUN + Custom TURN" else "Public STUN (Google/Cloudflare)"
            val ready = byokKeyMode != "none"
            rows.add(
                OwnerRow(
                    title = "JARVIS VoIP, WebRTC & BYOK Keys",
                    line2 = "VoIP BYOK key: $byokKeyMode · Vault: ${if (encCfg) "Set" else "Missing"} · MCP tokens: $activeMcpTokens",
                    line3 = "Signaling: $sigMode · ICE: $iceMode",
                    badge = if (ready) "READY" else "ADD KEY",
                    tone = if (ready) OwnerPalette.GREEN else OwnerPalette.AMBER,
                    detail = "Key policy (BYOK-only, zero server keys)\nOn-device VoIP Gemini key mode: $byokKeyMode\nServer Gemini fallback: disabled (each user brings their own key)\n\nWebRTC transport\nSDK: io.getstream:stream-webrtc-android 1.3.10\nSignaling: $sigMode\nICE servers: $iceMode\nCustom TURN configured: $hasTurnLocal (optional; needed only behind strict symmetric NAT/carrier firewalls)\n\nBackend Vault\nJCIE_MASTER_KEY: ${if (encCfg) "set" else "unset"}\nActive per-user MCP tokens: $activeMcpTokens"
                )
            )

            // 3) Queue & dead-letter health
            val pending = queue?.long("pending") ?: 0L
            val processing = queue?.long("processing") ?: 0L
            val retrying = queue?.long("retry_scheduled") ?: 0L
            val deadLetters = queue?.long("dead_letter") ?: 0L
            val completed24h = queue?.long("completed_24h") ?: 0L
            rows.add(
                OwnerRow(
                    title = "Event Queue & Dead Letters",
                    line2 = "Pending: $pending · Processing: $processing · Retry: $retrying · Dead letters: $deadLetters",
                    line3 = "Completed 24h: $completed24h · Last processed: ${fmt(queue?.str("last_processed_at"))}",
                    badge = if (deadLetters > 0L) "ALERT" else "QUEUE",
                    tone = if (deadLetters > 0L) OwnerPalette.RED else OwnerPalette.CYAN,
                    detail = "Pending: $pending\nProcessing: $processing\nRetry scheduled: $retrying\nDead letters (unreplayed): $deadLetters\nCompleted (24h): $completed24h\nEscalated (24h): ${queue?.long("escalated_24h") ?: 0}\nLast processed: ${fmt(queue?.str("last_processed_at"))}"
                )
            )

            // 4) Device compatibility overview
            val activeDevs = devices?.long("total_active") ?: 0L
            val fcmDevs = devices?.long("fcm_registered") ?: 0L
            val mfgSummary = (devices?.arr("by_manufacturer") ?: JsonArray())
                .mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject }
                .joinToString(", ") { "${it.str("label") ?: "?"}: ${it.long("count")}" }
                .ifBlank { "No devices registered yet" }
            rows.add(
                OwnerRow(
                    title = "Device Compatibility Fleet",
                    line2 = "$activeDevs active device(s) · $fcmDevs with FCM token · Policies: ${b.long("contact_policies_count")}",
                    line3 = mfgSummary,
                    badge = if (fcmDevs > 0L) "DEVICES" else "NO FCM",
                    tone = if (fcmDevs > 0L) OwnerPalette.BLUE else OwnerPalette.AMBER,
                    detail = "Active JCIE devices: $activeDevs\nFCM token registered: $fcmDevs\nContact policies: ${b.long("contact_policies_count")}\n\nBy manufacturer\n$mfgSummary"
                )
            )

            // 5) Cloud worker heartbeats
            if (workers.size() == 0) {
                rows.add(
                    OwnerRow(
                        title = "Cloud Worker Heartbeat",
                        line2 = "No persistent worker heartbeat recorded yet",
                        line3 = "Deploy cloud-worker docker-compose stack (edouard-claude/whatsapp-mcp v0.2.0 + jcie-worker)",
                        badge = "OFFLINE",
                        tone = OwnerPalette.GREY,
                        detail = "No rows in jcie_worker_heartbeats yet."
                    )
                )
            } else {
                workers.forEach { el ->
                    val w = el.asJsonObject
                    val st = w.str("status") ?: "unknown"
                    val healthy = st == "healthy"
                    rows.add(
                        OwnerRow(
                            title = "Worker · ${w.str("worker_id") ?: "worker"}",
                            line2 = "Status: $st · Lag: ${w.long("queue_lag_ms")} ms · v${w.str("version") ?: "?"}",
                            line3 = "Heartbeat: ${fmt(w.str("last_heartbeat_at"))} · Last event: ${fmt(w.str("last_event_at"))}",
                            badge = st.uppercase(),
                            tone = if (healthy) OwnerPalette.GREEN else OwnerPalette.RED,
                            detail = "Worker ID\n${w.str("worker_id") ?: "—"}\n\nRole\n${w.str("role") ?: "—"}\n\nHeartbeat\n${fmt(w.str("last_heartbeat_at"))}\n\nLast event\n${fmt(w.str("last_event_at"))}"
                        )
                    )
                }
            }

            // 6) Connected accounts & revoke controls
            connectors.forEach { el ->
                val c = el.asJsonObject
                val id = c.str("id").orEmpty()
                val name = c.str("display_name") ?: c.str("provider_type") ?: "Connector"
                val providerType = c.str("provider_type").orEmpty()
                val st = c.str("status") ?: "unknown"
                val official = c.get("provider_official")?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asBoolean == true
                val providerLabel = when {
                    providerType == "edouard_whatsapp_mcp_termux" -> "edouard-claude/whatsapp-mcp v0.2.0 (Termux, unofficial)"
                    providerType == "whatsapp_mcp_bridge" -> "edouard-claude/whatsapp-mcp v0.2.0 (Cloud, unofficial)"
                    official -> "Official"
                    else -> "Unofficial"
                }
                val canRevoke = id.isNotBlank() && st != "revoked"
                rows.add(
                    OwnerRow(
                        title = name,
                        line2 = "$providerLabel · Account: ${c.str("account_identifier") ?: "—"} · Health: ${c.str("health_status") ?: "unknown"}",
                        line3 = "Last sync: ${fmt(c.str("last_sync_at"))} · ${if (canRevoke) "Tap to revoke" else "Revoked"}",
                        badge = st.uppercase(),
                        tone = when (st) {
                            "connected" -> OwnerPalette.GREEN
                            "error" -> OwnerPalette.RED
                            "revoked" -> OwnerPalette.GREY
                            else -> OwnerPalette.AMBER
                        },
                        detail = "Connector: $name\nProvider: $providerLabel\nStatus: $st\nAccount: ${c.str("account_identifier") ?: "—"}\nError: ${c.str("last_error_summary") ?: "none"}",
                        actionKind = if (canRevoke) "jcie_revoke" else "",
                        actionTargetId = if (canRevoke) id else "",
                        actionTargetLabel = if (canRevoke) name else ""
                    )
                )
            }

            // 7) Recent communication actions
            recent.take(10).forEach { el ->
                val a = el.asJsonObject
                val sev = a.str("severity") ?: "info"
                rows.add(
                    OwnerRow(
                        title = "Action · ${a.str("action") ?: "event"}",
                        line2 = a.str("summary") ?: "—",
                        line3 = "${a.str("actor_type") ?: "system"} · ${fmt(a.str("created_at"))}",
                        badge = (a.str("outcome") ?: "ok").uppercase(),
                        tone = when (sev) {
                            "error" -> OwnerPalette.RED
                            "security", "warning" -> OwnerPalette.AMBER
                            else -> OwnerPalette.VIOLET
                        },
                        detail = "Action: ${a.str("action") ?: "—"}\nActor: ${a.str("actor_type") ?: "—"}\nOutcome: ${a.str("outcome") ?: "—"}\nSeverity: $sev\nSummary: ${a.str("summary") ?: "—"}\nTime: ${fmt(a.str("created_at"))}"
                    )
                )
            }

            // 8) Security & error logs
            security.take(10).forEach { el ->
                val s = el.asJsonObject
                rows.add(
                    OwnerRow(
                        title = "Security · ${s.str("action") ?: "alert"}",
                        line2 = s.str("summary") ?: "—",
                        line3 = "Severity: ${s.str("severity") ?: "warning"} · ${fmt(s.str("created_at"))}",
                        badge = (s.str("severity") ?: "SEC").uppercase(),
                        tone = if (s.str("severity") == "error") OwnerPalette.RED else OwnerPalette.ORANGE,
                        detail = "Action: ${s.str("action") ?: "—"}\nOutcome: ${s.str("outcome") ?: "—"}\nSummary: ${s.str("summary") ?: "—"}\nTime: ${fmt(s.str("created_at"))}"
                    )
                )
            }

            OwnerPage(
                rows = rows,
                total = rows.size,
                page = 0,
                pageSize = rows.size.coerceAtLeast(1),
                note = "Live local + JCIE backend telemetry — metadata only, zero message bodies or secrets."
            )
        }

    private fun buildLocalRuntimeRows(context: android.content.Context): List<OwnerRow> {
        val cap = runCatching {
            com.jarvis.assistant.comm.control.JarvisControlEngine.inspectCapabilities(context)
        }.getOrNull() ?: return emptyList()
        val wa = com.jarvis.assistant.comm.whatsapp.TermuxWhatsAppRuntimeManager.state.value
        val history = com.jarvis.assistant.comm.control.JarvisControlEngine.history.value
        val completed = history.count { it.status == com.jarvis.assistant.comm.control.JarvisControlEngine.ActionStatus.COMPLETED }
        val failed = history.count { it.status == com.jarvis.assistant.comm.control.JarvisControlEngine.ActionStatus.FAILED }
        val cancelled = history.count { it.status == com.jarvis.assistant.comm.control.JarvisControlEngine.ActionStatus.CANCELLED }
        val lastAction = history.lastOrNull()
        val runtimeOk = wa.mcpHealthy && wa.bridgeAlive
        return listOf(
            OwnerRow(
                title = "Device Control Engine & Terminal",
                line2 = "Backend: ${cap.activeTerminalBackend} · Actions: $completed ok / $failed fail / $cancelled cancel",
                line3 = "A11y: ${if (cap.accessibilityActive) "ON" else "OFF"} · Notif listener: ${if (cap.notificationListenerActive) "ON" else "OFF"} · MCP tools: ${cap.mcpLiveTools}",
                badge = if (cap.accessibilityActive && cap.notificationListenerActive) "LIVE" else "PARTIAL",
                tone = if (cap.accessibilityActive && cap.notificationListenerActive) OwnerPalette.GREEN else OwnerPalette.AMBER,
                detail = "Device: ${cap.manufacturer} ${cap.model} (Android ${cap.androidRelease}, API ${cap.apiLevel})\n" +
                    "Active terminal: ${cap.activeTerminalBackend}\n" +
                    "Termux installed: ${cap.termuxInstalled} · RUN_COMMAND: ${cap.runCommandGranted}\n" +
                    "Accessibility: ${cap.accessibilityActive}\n" +
                    "Notification Listener: ${cap.notificationListenerActive}\n" +
                    "MCP servers: ${cap.mcpConnectedServers} · live tools: ${cap.mcpLiveTools}\n" +
                    "BYOK Comm/Live key: ${cap.geminiKeyMode}\n" +
                    "FCM configured: ${cap.fcmConfigured} · VoIP ready: ${cap.voipReady}\n" +
                    "SIM dual-sided audio: ${cap.simDualAudioSupported} (Android SDK limit)\n" +
                    "Last action: ${lastAction?.let { "${it.toolName} (${it.status.wireValue}, ${it.durationMs}ms)" } ?: "none"}"
            ),
            OwnerRow(
                title = "Local WhatsApp MCP Runtime",
                line2 = "State: ${wa.state.label} · Bridge: ${if (wa.bridgeAlive) "UP" else "DOWN"} · MCP: ${if (wa.mcpHealthy) "UP" else "DOWN"} · Doctor: ${if (wa.doctorVerified) "OK" else "UNVERIFIED"}",
                line3 = "Cache (bridge/mcp): ${wa.bridgeCacheStatus}/${wa.mcpCacheStatus} · Build ms: ${wa.lastBridgeBuildMs}/${wa.lastMcpBuildMs} · Stage: ${wa.installStage.ifBlank { "idle" }}",
                badge = wa.state.label.uppercase(),
                tone = when {
                    runtimeOk -> OwnerPalette.GREEN
                    wa.state == com.jarvis.assistant.comm.whatsapp.WhatsAppRuntimeState.RUNTIME_ERROR -> OwnerPalette.RED
                    wa.state == com.jarvis.assistant.comm.whatsapp.WhatsAppRuntimeState.SESSION_EXPIRED -> OwnerPalette.RED
                    else -> OwnerPalette.AMBER
                },
                detail = "Upstream: edouard-claude/whatsapp-mcp v${wa.upstreamVersion} (MIT + whatsmeow MPL-2.0)\n" +
                    "Active terminal backend: ${wa.terminalBackendName}\n" +
                    "Architecture: ${wa.architecture}\n" +
                    "Supervisor running: ${wa.supervisorRunning}\n" +
                    "Install active: ${wa.installActive}\n" +
                    "Cache status: bridge=${wa.bridgeCacheStatus}, mcp=${wa.mcpCacheStatus}\n" +
                    "Last build duration: bridge=${wa.lastBridgeBuildMs}ms, mcp=${wa.lastMcpBuildMs}ms\n" +
                    "Doctor verified: ${wa.doctorVerified}\n" +
                    "Discovered tools: ${wa.discoveredToolCount}\n" +
                    "Battery optimized (risk): ${wa.batteryOptimized}"
            )
        )
    }

    suspend fun jcieSetPaused(
        paused: Boolean,
        reason: String,
        scope: String? = null,
        confirmGlobal: Boolean = false,
        userId: String? = null
    ): OwnerResult<Boolean> =
        call(JsonObject().apply {
            addProperty("action", "jcie_pause")
            addProperty("paused", paused)
            addProperty("reason", reason)
            if (!userId.isNullOrBlank()) addProperty("user_id", userId)
            if (!scope.isNullOrBlank()) addProperty("scope", scope)
            if (confirmGlobal) addProperty("confirm_global", true)
        }) { true }

    suspend fun jcieDisconnectConnector(connectorId: String): OwnerResult<Boolean> =
        call(JsonObject().apply {
            addProperty("action", "jcie_disconnect")
            addProperty("connector_id", connectorId)
        }) { true }
    // ── Plumbing ────────────────────────────────────────────────────────────────────────────────

    const val PAGE_SIZE = 20

    private suspend fun <T> call(payload: JsonObject, parse: (JsonObject) -> T): OwnerResult<T> =
        when (val raw = post(payload, sessionToken = OwnerSession.token() ?: return OwnerResult.SessionExpired)) {
            is OwnerResult.Ok -> {
                val r = raw.value
                when {
                    r.code == 200 && r.body != null ->
                        try { OwnerResult.Ok(parse(r.body)) } catch (_: Exception) { OwnerResult.Error }
                    r.code == 401 -> { OwnerSession.clear(); OwnerResult.SessionExpired }
                    else -> OwnerResult.Error
                }
            }
            else -> raw.asFailure()
        }

    private suspend fun post(payload: JsonObject, sessionToken: String?): OwnerResult<Raw> {
        if (!SupabaseConfig.isConfigured) return OwnerResult.Unavailable
        val access = when (val t = AuthManager.validAccessToken()) {
            is AuthResult.Success -> t.value
            is AuthResult.Failure -> return OwnerResult.NotSignedIn
        }
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(SupabaseConfig.url + "/functions/v1/owner-dashboard")
                    .header("apikey", SupabaseConfig.publishableKey)
                    .header("Authorization", "Bearer $access")
                    .apply { if (sessionToken != null) header("x-dashboard-session", sessionToken) }
                    .post(payload.toString().toRequestBody(jsonType))
                    .build()
                http.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    val obj = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()
                    OwnerResult.Ok(Raw(resp.code, obj))
                }
            } catch (_: IOException) {
                OwnerResult.Network
            } catch (_: Exception) {
                OwnerResult.Error
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> OwnerResult<*>.asFailure(): OwnerResult<T> = when (this) {
        is OwnerResult.Ok -> OwnerResult.Error
        else -> this as OwnerResult<T>
    }

    // ── JSON helpers ────────────────────────────────────────────────────────────────────────────

    private fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.asString

    private fun JsonObject.long(key: String): Long =
        get(key)?.takeIf { !it.isJsonNull }?.let { runCatching { it.asLong }.getOrNull() } ?: 0L

    private fun JsonElement.asIntOrNull(): Int? = runCatching { asInt }.getOrNull()

    /** Child object, or null when the key is missing or JSON null (a plain getAsJsonObject would throw). */
    private fun JsonObject.obj(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arr(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonObject.toPage(row: (JsonObject) -> OwnerRow): OwnerPage {
        val items = arr("items") ?: JsonArray()
        return OwnerPage(
            rows = items.map { row(it.asJsonObject) },
            total = get("total")?.asIntOrNull() ?: 0,
            page = get("page")?.asIntOrNull() ?: 0,
            pageSize = get("page_size")?.asIntOrNull() ?: PAGE_SIZE,
            note = str("note") ?: ""
        )
    }

    private fun JsonArray?.toCounts(): List<LabelCount> =
        this?.map { val o = it.asJsonObject; LabelCount(o.str("label") ?: "?", o.long("count").toInt()) } ?: emptyList()

    private fun JsonArray?.toEventRows(): List<OwnerRow> =
        this?.map { it.asJsonObject.toEventRow() } ?: emptyList()

    private fun JsonObject.toEventRow(): OwnerRow {
        val type = str("event_type")
        return OwnerRow(
            title = when (type) { "sign_in" -> "Sign-in"; "app_open" -> "App opened"; else -> "Sign-in" },
            line2 = "Account ${shortId(str("user_id"))} · ${obj("app_devices")?.str("device_model") ?: "device"}",
            line3 = fmt(str("created_at")),
            tone = if (type == "app_open") OwnerPalette.BLUE else OwnerPalette.VIOLET,
            badge = if (type == "app_open") "OPEN" else "SIGN-IN",
            detail = "Event\n${if (type == "app_open") "App opened" else "Sign-in"}\n\nAccount ID\n${str("user_id") ?: "—"}\n\n" +
                "Device\n${obj("app_devices")?.str("device_model") ?: "—"}\n\nTime\n${fmt(str("created_at"))}"
        )
    }

    private fun shortId(id: String?): String = id?.take(8)?.let { "$it…" } ?: "—"

    private fun fmt(iso: String?): String =
        iso?.let { runCatching {
            java.time.OffsetDateTime.parse(it).atZoneSameInstant(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm"))
        }.getOrNull() } ?: "—"
}
