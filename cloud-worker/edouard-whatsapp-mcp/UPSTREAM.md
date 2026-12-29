# Upstream Attribution — `edouard-claude/whatsapp-mcp`

- **Repository**: `https://github.com/edouard-claude/whatsapp-mcp.git`
- **Release / Tag**: `v0.2.0`
- **Inspected Commit**: `27b6aa5` (`0.2.0 : wa-mcp service, session partagée en Streamable HTTP`)
- **Licenses**:
  - `whatsapp-mcp` (`wa-mcp` Rust server + `wa-bridge` Go bridge): **MIT License** (see [`LICENSE`](./LICENSE)).
  - Linked dependency `go.mau.fi/whatsmeow`: **MPL-2.0** (source available upstream at `https://github.com/tulir/whatsmeow`).
- **Status**: **Unofficial** WhatsApp Web multi-device protocol integration. Not affiliated with, endorsed by, or officially supported by WhatsApp or Meta Platforms, Inc.
  - Automated or bulk messaging may risk WhatsApp account restrictions or bans.
  - WhatsApp Web protocol changes can break sessions and require upstream updates or re-pairing.
  - Linked devices may be unlinked if the primary phone remains offline for ~14 days.

## Calling Capability Audit (`v0.2.0` / `27b6aa5`)
Inspected `proto/bridge.proto` and all files under `crates/wa-mcp/src/`:
- **WhatsApp Messaging**: **Supported** (39 MCP tools, resources, subscriptions, 5 prompts, SQLite FTS5 search, media download/send, reactions, edits, deletes, polls, locations, groups, communities, `list_accounts`, `session_status`, `session_pair` 8-char code, `session_logout`, and QR pairing via `wa-mcp pair <alias>`).
- **WhatsApp Voice / Video Calling**: **NOT supported** by upstream (`calladd` exists only as a WhatsApp privacy setting enum in `manage.rs`). JARVIS never invents or mocks WhatsApp call tools.

## Termux Compatibility Patch (`patches/0001-jarvis-qr-output.patch`)
Minimal opt-in patch (14 lines added in `crates/wa-mcp/src/main.rs`) gated behind `WA_EMIT_RAW_QR=1`:
- Emits `JARVIS_QR_DATA:<account>:<code>` on stderr whenever `whatsmeow` rotates a QR code so JARVIS renders a crisp scannable ZXing QR inside its in-app sheet without asking the user to open a terminal.
- Emits `JARVIS_PAIR_STATE:<account>:<state>:<detail>` on `pair_success`, `connected`, `logged_out`, `stream_replaced`, and `client_outdated`.
- Zero behavioral change when `WA_EMIT_RAW_QR` is unset.

## Android / Termux Runtime Notes
- Upstream release archives target `*-unknown-linux-gnu` (glibc) and macOS, **not** Android Bionic.
- On Android Termux, `install-termux.sh` compiles native Bionic `wa-bridge` (`CGO_ENABLED=0` pure Go with `modernc.org/sqlite`) and `wa-mcp` (Rust) side-by-side in `$HOME/.local/share/jarvis-wa-mcp/bin/`, then launches `wa-mcp service --port 47311` (`127.0.0.1` loopback only, bearer token `0600`).
