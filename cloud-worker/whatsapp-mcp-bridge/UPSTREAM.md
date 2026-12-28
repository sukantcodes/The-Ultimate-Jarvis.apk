# Upstream Attribution & License Notice

This directory integrates and hardens the Go `whatsmeow` bridge from:

- **Repository**: https://github.com/lharries/whatsapp-mcp
- **Inspected Commit**: `7d6a06dcdce1f01dfb24f60e1030d5efba9f3b88` (2025-07-13)
- **License**: MIT License (Copyright (c) 2025 Luke Harries — see `LICENSE` in this directory)
- **Underlying Protocol Library**: `go.mau.fi/whatsmeow` (MPL-2.0 License)

## Modifications Made for JARVIS JCIE
1. Added `bridge_api.go` with mandatory timing-safe Bearer authentication (`BRIDGE_BEARER_TOKEN`, min 24 chars) on `/health` and all `/api/*` routes (unauthenticated `/healthz` leaks zero metadata).
2. Added HTTP QR pairing lifecycle (`GET /api/pairing`, `POST /api/pairing/start`), `POST /api/reconnect`, and `POST /api/disconnect` (`client.Logout`).
3. Added REST endpoints covering all 12 `lharries/whatsapp-mcp` tools (`search_contacts`, `list_messages`, `list_chats`, `get_chat`, `get_direct_chat_by_contact`, `get_contact_chats`, `get_last_interaction`, `get_message_context`, `send_message`, `send_file`, `send_audio_message`, `download_media`).
4. Added HMAC-SHA256-signed incoming message forwarding to `JCIE_WORKER_INGEST_URL`.
5. Removed raw message content logging to stdout (metadata-only logging).
6. Enforced strict `MEDIA_ROOT` path-traversal protection on `/api/send` and `/api/download`.
7. Enabled SQLite WAL mode + busy timeout and graceful `SIGINT`/`SIGTERM` shutdown.

## Unofficial Integration Notice
This integration uses WhatsApp Web's multi-device protocol via `whatsmeow`. It is **NOT** affiliated with, endorsed by, or officially supported by Meta/WhatsApp. Protocol updates may break compatibility, sessions can expire or be invalidated, and automated personal-account messaging may carry account-restriction risks under WhatsApp's Terms of Service.
