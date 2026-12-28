# JARVIS Communication Intelligence Engine (JCIE) — Architecture & Operations Guide

## 1. Overview & Design Principles
JCIE extends the existing JARVIS Android application (`Antigravity` branch) into a **cloud-first, device-agnostic** communication system that keeps WhatsApp event processing, policy enforcement, MCP tool serving, and audit logging operational even when the Android app is closed or every registered phone is offline.

- **Additive extension, zero rewrite**: Reuses existing Supabase auth (`AuthManager`), `OwnerDashboardActivity`, `owner-dashboard` Edge Function, `ConnectorsActivity`, `McpConfigStore` / `McpRuntime`, `GeminiLiveWebSocket`, `ThemeManager`, and `LiquidGlass`.
- **Default-deny security**: All JCIE tables (`jcie_accounts`, `jcie_connectors`, `jcie_encrypted_secrets`, `jcie_mcp_tokens`, `jcie_device_profiles`, `jcie_contact_policies`, `jcie_events`, `jcie_dead_letters`, `jcie_audit_logs`, `jcie_call_records`, `jcie_worker_heartbeats`, `jcie_rate_limits`) enable and force RLS with zero client grants (`anon`/`authenticated` revoked). Client requests flow exclusively through JWT-verified Supabase Edge Functions (`jcie-api`, `gemini-live-token`, `owner-dashboard`).
- **Per-user MCP authentication**: Each user mints short-lived `jmcp_...` bearer tokens stored as SHA-256 hashes in `jcie_mcp_tokens`. The worker authenticates MCP requests strictly against the token's owning `user_id` (zero cross-tenant IDOR).
- **Zero permanent secrets in APK**: No Gemini API keys, service-role keys, encryption master keys, bridge bearer tokens, or WhatsApp SQLite session blobs are bundled in the APK, plain `SharedPreferences`, logs, or UI responses.

---

## 2. Primary WhatsApp Backend: Open-Source `lharries/whatsapp-mcp`

Meta WhatsApp Cloud API is **not** required and has been removed from the normal operational path, database CHECK constraint, Edge Functions (`whatsapp-webhook` deleted), worker providers, and UI.

| Aspect | Hardened `lharries/whatsapp-mcp` Go Bridge + `jcie-worker` |
|---|---|
| Upstream repo | `https://github.com/lharries/whatsapp-mcp` (inspected commit `7d6a06dcdce1f01dfb24f60e1030d5efba9f3b88`, 2025-07-13) |
| Licenses | `whatsapp-mcp` MIT License; underlying `go.mau.fi/whatsmeow` MPL-2.0 (see `cloud-worker/whatsapp-mcp-bridge/UPSTREAM.md`) |
| Status | **Unofficial** WhatsApp Web multi-device integration — NOT an official Meta API |
| Authentication | In-memory QR pairing fetched over TLS via authenticated `GET /api/pairing` and rendered client-side with ZXing `QRCodeWriter`; no permanent token in APK |
| Security hardening | Added constant-time `Authorization: Bearer` middleware (min 24 chars), unauthenticated minimal `/healthz`, `MEDIA_ROOT` path-traversal guard, SQLite WAL + `busy_timeout=5000`, scrubbed plaintext message body stdout logging, HMAC-SHA256 incoming event forwarding, graceful `SIGINT`/`SIGTERM` shutdown |
| MCP protocol | Streamable HTTP MCP `2025-06-18` (with `2025-03-26` negotiation) at `POST /mcp`, rejecting batch arrays and invalid JSON-RPC (`-32600` / `-32700`), supporting `ping`, `Origin` validation, `Mcp-Session-Id`, `WWW-Authenticate: Bearer`, and all 12 upstream tools |
| Risks & compliance | Unofficial reverse-engineered protocol: WhatsApp Web updates can break pairing, sessions require periodic re-authentication, and automated personal-account messaging may risk account restrictions or bans |

---

## 3. Persistent Cloud Deployment & Real Hosting Costs

Supabase Edge Functions are request-scoped and **cannot** maintain a permanently connected `whatsmeow` WebSocket or queue polling loop. Co-deploy the two containers defined in `cloud-worker/docker-compose.yml`:

1. `whatsapp-mcp-bridge` (`cloud-worker/whatsapp-mcp-bridge/Dockerfile`, CGO + SQLite3 + ffmpeg, non-root `wa` user, persistent volumes `/data/store` and `/data/media`, port `8080`).
2. `jcie-worker` (`cloud-worker/jcie-worker/Dockerfile`, Node 22 + `npm ci`, port `8081`, polls `jcie_events`, serves `POST /mcp` and `POST /internal/whatsapp-event`, sends FCM HTTP v1 wakeups).

Place a TLS-terminating reverse proxy (e.g., Caddy, Fly.io proxy, Railway/Render HTTPS) in front of public HTTPS endpoints (`bridge_url` and `mcp_url`). Never expose unencrypted port `8080` publicly.

**Typical always-on hosting cost (no unlimited free always-on tier exists):**
- **Fly.io** (`shared-cpu-1x`, 256–512 MB RAM + 1 GB persistent volume): ~$4–$8/month.
- **Railway** (Hobby/Starter always-on + volume): ~$5–$10/month.
- **Render** (Starter web service + persistent disk): ~$7–$12/month (free tier sleeps and breaks WhatsApp sessions).
- **Small VPS** (e.g., Hetzner/DigitalOcean 1 vCPU / 1 GB RAM + Caddy TLS): ~$5–$7/month.

---

## 4. Required Secrets & Environment Variables

### Supabase Edge Functions (`jcie-api`, `gemini-live-token`, `owner-dashboard`)
- `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY` (provided by Supabase runtime)
- `JCIE_MASTER_KEY` — 32-byte base64 key (`openssl rand -base64 32`) for AAD-bound AES-256-GCM secret envelope encryption
- `GEMINI_API_KEY` — server-side key for minting short-lived Gemini Live ephemeral tokens (`POST /v1beta/auth_tokens`)
- `VOIP_SIGNALING_URL` — optional `wss://` WebRTC signaling server URL (leave unset until deployed)
- `OWNER_PASSWORD_HASH`, `OWNER_USER_IDS` — existing Owner Dashboard secrets

### Go Bridge (`cloud-worker/whatsapp-mcp-bridge`)
- `BRIDGE_BEARER_TOKEN` — min 24 random chars (stored encrypted in `jcie_encrypted_secrets` per connector)
- `JCIE_WORKER_INGEST_URL` — internal URL (`http://jcie-worker:8081/internal/whatsapp-event` in Docker Compose)
- `JCIE_BRIDGE_HMAC_SECRET` — min 24 random chars matching `jcie-worker`
- `JCIE_BRIDGE_USER_ID` — owning Supabase `auth.users` UUID

### Node Cloud Worker (`cloud-worker/jcie-worker/.env.example`)
- `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`, `JCIE_MASTER_KEY` (must match Edge Functions)
- `JCIE_BRIDGE_HMAC_SECRET` (must match Go bridge)
- `ALLOW_INTERNAL_BRIDGE_URL` — `true` only on a private Docker network
- `GEMINI_API_KEY`, `GEMINI_CHAT_MODEL` (optional; enables multilingual/Hinglish reply drafting)
- `FCM_PROJECT_ID`, `FCM_SERVICE_ACCOUNT_JSON` (optional; enables FCM HTTP v1 wakeups)
- `MCP_ALLOWED_ORIGINS` (optional; browser CORS allowlist; leave empty for native Android clients)

---

## 5. Voice, VoIP, FCM & Android Compatibility Reality

- **Gemini Live voice**: `gemini-live-token` issues single-use constrained ephemeral tokens (`BidiGenerateContentConstrained`, `Authorization: Token <token>`, `sessionResumption: {}`). `JarvisConversationService` fetches ephemeral tokens when no custom key is configured and `GeminiLiveWebSocket` implements bounded exponential backoff with jitter (max 5 attempts) and scrubbed logs. Pre-existing `StudyVoice.kt` and `GameLiveVoice.kt` still use raw `x-goog-api-key` and were left untouched outside JCIE scope.
- **VoIP calling (NOT production-ready yet)**: `WebRtcSignalingClient` implements authenticated `wss://` SDP/ICE signaling and `CallSessionManager` / `AudioSessionManager` handle audio focus (API 31+ `setCommunicationDevice` guarded by `BLUETOOTH_CONNECT`), disclosure, and human takeover. However, the app currently bundles `android-vad:webrtc:2.0.10` (VAD only), **not** peer-connection WebRTC (`io.github.webrtc-sdk:android`), and no live signaling/TURN servers are deployed.
- **Normal SIM calls**: Third-party Android apps **cannot** universally answer, control, or capture both sides of cellular call audio, and cloud workers cannot answer SIM calls when a phone is offline/powered off. `SimCallCapabilityAudit` accurately reports API 33+ `FEATURE_TELEPHONY_CALLING`, API 31+ `TelephonyCallback` vs legacy `PhoneStateListener`, and Android 10+ `ROLE_CALL_SCREENING` availability.
- **FCM push notifications**: This repository does not include `google-services.json` or the Firebase Messaging Gradle plugin (`firebase-bom` `35.3.0`). `PushTokenRegistrar` remains a decoupled adapter so builds stay green until Firebase is configured, and Owner Dashboard accurately badges `NO FCM` when zero devices have registered FCM tokens.
- **Multi-OEM compatibility**: Manifest marks telephony, camera, microphone, GPS, and bluetooth hardware `android:required="false"` for tablets (e.g., Redmi Pad SE 4G), and declares `<queries>` for `com.whatsapp` and `com.whatsapp.w4b`. `DeviceCompatibilityProfile` covers Samsung, Xiaomi/Redmi/POCO, OPPO, Realme, Vivo/iQOO, OnePlus, Motorola, Google Pixel, tablets, and foldables using standard Android SDK APIs only.

---

## 6. Migration & Rollback Strategy
- **Forward migration**: Apply `supabase/migrations/20261228000000_jcie_core.sql` (strictly additive; no existing tables altered or dropped).
- **Deploy Edge Functions**: Deploy `jcie-api`, `gemini-live-token`, and updated `owner-dashboard` (respecting `supabase/config.toml` `verify_jwt = true`).
- **Rollback**: Pause automation via Owner Dashboard (`jcie_pause` with `scope: "global", confirm_global: true` — preserves user pauses on later clear), revoke connectors (`jcie_disconnect`), stop the Docker Compose stack, and optionally drop `jcie_*` tables and RPCs in reverse dependency order without affecting core JARVIS tables.

---

## 7. Brand Asset Attribution
- `app/src/main/res/drawable/ic_conn_whatsapp.xml` uses the WhatsApp glyph path from `simple-icons/simple-icons` (`icons/whatsapp.svg`, CC0-1.0) tinted with `?attr/themeTextPrimary` per repository theme rules. The WhatsApp name and logo remain trademarks of Meta Platforms, Inc.
