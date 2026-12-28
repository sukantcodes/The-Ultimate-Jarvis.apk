# JARVIS Communication Intelligence Engine (JCIE) — Architecture & Operations Guide

## 1. Overview & Design Principles
JCIE extends the existing JARVIS Android application (`Antigravity` branch) into a **cloud-first, device-agnostic** communication system that keeps WhatsApp event processing, policy enforcement, and audit logging operational even when the Android app is closed or every registered phone is offline.

- **Additive extension, zero rewrite**: Reuses existing Supabase auth (`AuthManager`), `OwnerDashboardActivity`, `owner-dashboard` Edge Function, `ConnectorsActivity`, `McpHttpClient`, `GeminiLiveWebSocket`, `JarvisCallManager` (`androidx.core:core-telecom`), `ThemeManager`, and `LiquidGlass`.
- **Default-deny security**: All 11 new `jcie_*` tables enable and force RLS with zero client grants (`anon`/`authenticated` revoked). All client access runs through authenticated Edge Functions (`jcie-api`, `gemini-live-token`, `owner-dashboard`) using `service_role` RPCs.
- **Zero secrets in APK**: No permanent Gemini API keys, Meta access tokens, service-role keys, or WhatsApp session blobs are embedded in the APK, plain `SharedPreferences`, logs, or UI responses.

---

## 2. WhatsApp MCP Integration Selection & Compliance

| Aspect | Official Meta WhatsApp Business Cloud API *(Recommended)* | Community Unofficial MCP Bridge (`lharries/whatsapp-mcp` / forks) |
|---|---|---|
| Status | Official Meta Platform API (Graph v21.0) | Unofficial (`whatsmeow` / WhatsApp Web multi-device reverse engineering) |
| Repo / License | Meta Developer Docs (proprietary platform terms) | `lharries/whatsapp-mcp` (MIT) and maintained forks (`Sealjay/mcp-whatsapp`, `FelixIsaac/whatsapp-mcp-extended`, MIT) |
| Auth | System User permanent token + HMAC-SHA256 webhook signature (`X-Hub-Signature-256`) | QR code pairing (~20-day re-auth window on some setups) |
| Deployment | Serverless webhook (`whatsapp-webhook` Edge Function) + stateless Graph calls | Requires persistent container/volume to hold SQLite session state |
| Reliability & Risk | High reliability, official delivery receipts, no unofficial ban risk | Subject to breakage after WhatsApp Web updates; may violate Meta personal-account automation terms |
| Cost (India, ref. 2026) | Free developer test number + 1,000 free service msgs/mo; paid template/utility rates apply thereafter | Self-hosted container cost only (~$5–$7/mo always-on) |

JCIE implements a **`WhatsAppProvider` abstraction** (`cloud-worker/jcie-worker/src/providers/whatsapp.ts`) so the core pipeline is decoupled from the underlying provider. Unofficial bridge setup in the UI explicitly requires user risk acknowledgment before credentials are accepted.

---

## 3. Managed Persistent Worker Hosting & Real Cost Reality
Supabase Edge Functions are request-scoped and **cannot** maintain a permanently connected WhatsApp session or continuous queue loop. Run `cloud-worker/jcie-worker/` on a persistent container host:

- **Fly.io** (`shared-cpu-1x`, 256–512 MB RAM, always-on): ~$2–$5/month typical + optional persistent volume if running an unofficial bridge.
- **Railway** (Starter/Hobby, always-on): ~$5/month minimum usage credit.
- **Render** (Starter web service): ~$7/month (free tier sleeps and is unsuitable for persistent sessions).
- **Google Cloud Run** (min-instances=1 for always-on): pay-for-idle CPU/RAM, typically ~$5–$15/month depending on allocation; **no unlimited free always-on tier** exists.

---

## 4. Required Secrets & Environment Variables

### Supabase Edge Functions (`jcie-api`, `gemini-live-token`, `whatsapp-webhook`, `owner-dashboard`)
- `SUPABASE_URL` & `SUPABASE_SERVICE_ROLE_KEY` (already provided by Supabase runtime)
- `JCIE_MASTER_KEY` — 32-byte base64 key (`openssl rand -base64 32`) for AES-256-GCM secret envelope encryption
- `GEMINI_API_KEY` — server-side key for minting short-lived Gemini Live ephemeral tokens (`/v1beta/auth_tokens`)
- `WHATSAPP_APP_SECRET` — Meta app secret used to verify `X-Hub-Signature-256` webhooks
- `WHATSAPP_WEBHOOK_VERIFY_TOKEN` — optional global verify token for Meta `hub.challenge` handshake

### Persistent Cloud Worker (`cloud-worker/jcie-worker/.env.example`)
- `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`, `JCIE_MASTER_KEY` (must match Edge Functions)
- `MCP_BEARER_TOKEN` — min 24 random chars protecting the `/mcp` Streamable HTTP endpoint
- `GEMINI_API_KEY` (optional; enables contextual multilingual/Hinglish reply drafting)
- `FCM_PROJECT_ID` & `FCM_SERVICE_ACCOUNT_JSON` (optional; enables FCM HTTP v1 push wakeups)

---

## 5. Android Compatibility & Platform Limitations
- **Multi-OEM design**: Uses only standard Android SDK APIs (`DeviceCompatibilityProfile`, `SimCallCapabilityAudit`). Covers Samsung, Xiaomi/Redmi/POCO, OPPO, Realme, Vivo/iQOO, OnePlus, Motorola, Google Pixel, foldables, tablets, and generic OEMs.
- **Normal SIM calls**: Third-party Android apps **cannot** universally answer, control, or record both sides of standard cellular call audio. Cloud services cannot answer a SIM call when a phone is offline or powered off. Only permitted `READ_PHONE_STATE` call-state detection and Android 10+ `ROLE_CALL_SCREENING` are audited/reported.
- **VoIP calling**: `CallSessionManager` coordinates `AudioSessionManager`, `GeminiLiveSessionController`, AI caller disclosure/consent, human takeover, and `VoipTransport`. Actual WebRTC media transport requires deploying signaling/TURN servers and attaching a concrete `VoipTransport` implementation.
- **FCM on Android**: This repository does not currently include `google-services.json` or the Firebase Messaging Gradle plugin. `PushTokenRegistrar` provides a decoupled adapter so existing builds stay unbroken until Firebase Messaging is explicitly added.

---

## 6. Migration & Rollback Strategy
- **Forward migration**: Apply `supabase/migrations/20261228000000_jcie_core.sql` (strictly additive; no existing tables modified or dropped).
- **Rollback**: Disable automation globally via Owner Dashboard (`jcie_pause`), revoke connectors (`jcie_disconnect`), stop the cloud worker container, and optionally drop `jcie_*` tables and RPCs in reverse dependency order without affecting any core JARVIS tables.

---

## 7. Brand Asset Attribution
- `app/src/main/res/drawable/ic_conn_whatsapp.xml` uses the official WhatsApp glyph path from `simple-icons/simple-icons` (`icons/whatsapp.svg`, CC0-1.0 repository packaging) adapted to `?attr/themeTextPrimary` per repository theme rules. The WhatsApp name and logo remain trademarks of Meta Platforms, Inc., subject to Meta's brand usage guidelines.
