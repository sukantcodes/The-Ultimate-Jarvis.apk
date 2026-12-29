# JARVIS Communication Intelligence Engine (JCIE) — Architecture & Operations Guide

## 1. Overview & Live Deployment Status
JCIE extends the existing JARVIS Android application (`Antigravity` branch) using:
1. **Local Termux Runtime (Primary on Android)**: Real open-source **`edouard-claude/whatsapp-mcp` v0.2.0** (commit `27b6aa5`, MIT License; Rust `wa-mcp` + pure Go `wa-bridge` on `whatsmeow` MPL-2.0) running inside JARVIS's existing Termux environment (`TermuxBackend`).
2. **Deployed Supabase Backend (`JARVIS-CLOUD_CLI`, ref `yeggjbjcoaaoqntqyjdv`)**: Strictly separated from the *Jarvis WorkSpace OTA* project (`iytmispszoiueaxqbtrg`).
   - Migration `20261228000000_jcie_core.sql` applied & recorded (12 `jcie_*` tables with forced default-deny RLS, zero `anon`/`authenticated` grants, 10 `jcie_*` RPCs).
   - Server secret `JCIE_MASTER_KEY` provisioned server-side (never committed or printed).
   - Deployed Edge Functions (`verify_jwt = true`, verified HTTP 401 unauthenticated): `jcie-api`, `gemini-live-token`, `owner-dashboard` (v10).
3. **Optional Cloud Worker (`cloud-worker/`)**: Co-deployment config (`docker-compose.yml`) for always-on container hosting when phones are offline (~$5–$12/month; no unlimited free always-on tier). **Not yet deployed to a cloud container host** (no hosting account credentials/authorization available).

---

## 2. WhatsApp MCP Upstream & Honest Capability Audit
- **Repository**: `https://github.com/edouard-claude/whatsapp-mcp.git` (`v0.2.0`, commit `27b6aa5`)
- **Licenses**: MIT (`whatsapp-mcp`) + MPL-2.0 (`go.mau.fi/whatsmeow`) — see `cloud-worker/edouard-whatsapp-mcp/UPSTREAM.md` and `LICENSE`.
- **Architecture**: `wa-mcp` (Rust, `rmcp`, SQLite FTS5) spawns `wa-bridge` (Go, `modernc.org/sqlite`, `CGO_ENABLED=0`) over length-prefixed protobuf pipes (`proto/bridge.proto`). `wa-mcp service --port 47311` serves Streamable HTTP on `127.0.0.1:47311/mcp` + `GET /health` with constant-time `Authorization: Bearer <token>` (`0600` token files).
- **Minimal Termux Patch** (`cloud-worker/edouard-whatsapp-mcp/patches/0001-jarvis-qr-output.patch`): 14 opt-in lines gated by `WA_EMIT_RAW_QR=1` so `wa-mcp pair` emits `JARVIS_QR_DATA:<account>:<code>` and `JARVIS_PAIR_STATE:...` for JARVIS's in-app ZXing QR renderer.
- **Capabilities (Strictly Separated in UI)**:
  1. **WhatsApp Messaging**: **Supported** (39 real MCP tools, resources, subscriptions, 5 prompts, SQLite FTS5 search, media, reactions, edits, deletes, polls, groups, communities).
  2. **WhatsApp Voice & Video Calling**: **Unsupported** (not exposed by `edouard-claude/whatsapp-mcp` v0.2.0; `calladd` is a privacy enum only).
  3. **JARVIS VoIP**: **Not production-ready** (`WebRtcSignalingClient` implemented, but native `io.github.webrtc-sdk:android`, signaling server, and STUN/TURN are not provisioned).
  4. **Normal SIM Calling**: Standard Android SDK permitted observation/screening only (no universal dual-sided cellular call audio capture).
- **Risk Disclosure**: Unofficial WhatsApp Web multi-device client — not affiliated with or officially supported by Meta/WhatsApp. Automated/bulk messaging risks account restriction.

---

## 3. Termux Runtime Persistence & Zero-Terminal UX
- Managed by [`TermuxWhatsAppRuntimeManager.kt`](../../app/src/main/java/com/jarvis/assistant/comm/whatsapp/TermuxWhatsAppRuntimeManager.kt) reusing JARVIS's existing [`TermuxBackend.kt`](../../app/src/main/java/com/jarvis/assistant/tools/terminal/TermuxBackend.kt).
- **First-time flow**: User taps *Connect* → JARVIS checks Termux + `RUN_COMMAND` → builds native Android Bionic `wa-bridge` + `wa-mcp` inside Termux (upstream release archives are glibc Linux, not Bionic) → renders real ZXing QR code (or 8-char phone pairing code) → verifies `/health` `200` + real `session_status` MCP tool → syncs bearer token once into `McpConfigStore` (never logged) → exposes real discovered tools to Chatbox.
- **12 Real States**: `Not Installed`, `Checking Runtime`, `Installing Dependencies`, `Starting Bridge`, `Starting MCP Server`, `Awaiting Pairing`, `Pairing`, `Connected`, `Reconnecting`, `Session Expired`, `Runtime Error`, `Disconnected`.
- **Persistence**: `flock`-locked `supervisor.sh` with exponential backoff (2s → 120s), `termux-wake-lock`, `~/.termux/boot/jarvis-wa-mcp.sh` for `Termux:Boot`, [`WhatsAppMcpKeepAliveService.kt`](../../app/src/main/java/com/jarvis/assistant/comm/whatsapp/WhatsAppMcpKeepAliveService.kt) (`START_STICKY`, `dataSync`, 60s health watchdog), [`WhatsAppMcpBootReceiver.kt`](../../app/src/main/java/com/jarvis/assistant/comm/whatsapp/WhatsAppMcpBootReceiver.kt) (`BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`), async `JarvisApp.onCreate()` restoration, and OEM battery optimization guidance.

---

## 4. Remaining External Configuration
1. **Gemini Live ephemeral tokens**: Set `GEMINI_API_KEY` as a Supabase secret on `yeggjbjcoaaoqntqyjdv` (deployed `gemini-live-token` rejects unauth calls and fails cleanly until `GEMINI_API_KEY` is set).
2. **Always-on cloud worker (~$5–$12/mo)**: Optionally deploy `cloud-worker/docker-compose.yml` to Fly.io/Railway/Render/VPS with persistent `/data` volume and matching `JCIE_MASTER_KEY`, `SUPABASE_SERVICE_ROLE_KEY`, and `JCIE_BRIDGE_HMAC_SECRET`. Note: `jcie-worker/src/providers/whatsapp.ts` currently speaks the REST adapter contract; wire it to `wa-mcp service` Streamable HTTP if operating cloud-only without Termux.
3. **FCM**: Add Firebase project, `google-services.json`, Messaging Gradle plugin, and `FCM_PROJECT_ID` / `FCM_SERVICE_ACCOUNT_JSON`.
4. **VoIP**: Add `io.github.webrtc-sdk:android`, deploy `wss://` signaling + STUN/TURN, and set `VOIP_SIGNALING_URL`.
5. **Physical Device Verification**: Install the published APK on Redmi Pad SE 4G (and additional OEMs), grant `RUN_COMMAND` + `allow-external-apps=true` in Termux, pair via QR, and verify end-to-end tool calls.

---

## 5. Brand Asset Attribution
- `app/src/main/res/drawable/ic_conn_whatsapp.xml` uses the WhatsApp glyph path from `simple-icons/simple-icons` (`icons/whatsapp.svg`, CC0-1.0), adapted to `?attr/themeTextPrimary`. Trademark remains property of Meta Platforms, Inc.
