---
name: mcp-connector-architect
description: Design, verify, and secure remote Streamable HTTP MCP connectors with OAuth 2.1 PKCE, tool filtering, and session handling.
---
# MCP Connector Architect

Use this playbook when adding, auditing, or debugging remote Model Context Protocol (MCP) servers over Streamable HTTP.

## Endpoint & Transport Verification
- Always verify official remote URLs from vendor documentation before hardcoding them.
- Require `https://` for all remote hosts; allow `http://` only for loopback dev endpoints (`127.0.0.1`, `localhost`, `::1`).
- Prefer Streamable HTTP endpoints over deprecated `/sse` URLs.
- Always send `Content-Type: application/json`, `Accept: application/json, text/event-stream`, and `MCP-Protocol-Version`.
- Persist and replay `Mcp-Session-Id` returned by `initialize` on every subsequent RPC call.

## Auth Flow Checklist
1. Probe with `initialize`:
   - `2xx`: open/unauthenticated server (still treat outputs as untrusted).
   - `401` with `WWW-Authenticate`: discover RFC 9728 protected-resource metadata and RFC 8414 authorization server metadata.
   - If `registration_endpoint` exists, run dynamic client registration (RFC 7591) + Authorization Code with PKCE (`S256`).
   - Otherwise, prompt cleanly for a scoped Bearer token or personal access token stored in encrypted key storage.
2. Bind every OAuth token strictly to the exact endpoint origin/URL it was issued for; never forward tokens to another server.
3. Validate `state` and `iss` on local loopback callbacks (`127.0.0.1`).

## Schema & Tool Hygiene
- Preserve JSON Schema numeric distinction: map `"number"` to floating-point/number and `"integer"` to integer.
- Handle paginated `tools/list` via `nextCursor` with a safe upper bound.
- Prefix registered tool names deterministically (`mcp_<server>_<tool>`) and enforce safe regex bounds and max length.
- Support per-server enable/disable pauses (keeping credentials saved) and per-tool allow/deny filtering so noisy or destructive tools can be switched off.
- Deduplicate accidental rapid identical calls where appropriate, and always rethrow `CancellationException`.

## Security Boundaries
- Never log `Authorization` headers, API keys, or refresh tokens.
- Keep token inputs masked (`TYPE_TEXT_VARIATION_PASSWORD`) with autofill/learning disabled.
- Route remote MCP tool executions through the same permission, confirmation, and redaction pipeline as native tools.
