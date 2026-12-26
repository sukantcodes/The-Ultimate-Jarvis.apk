---
name: android-webview-security
description: Harden Android WebViews and in-app browsers with origin allowlists, safe JS bridges, blocked file access, and URL validation.
---
# Android WebView Security Hardening

Use this playbook whenever embedding, reviewing, or modifying Android `WebView`, OAuth browser flows, HTML previewers, or JS bridges.

## Mandatory Hardening Defaults
- Disable `allowFileAccess`, `allowContentAccess`, `allowFileAccessFromFileURLs`, and `allowUniversalAccessFromFileURLs` unless strictly required for a sandboxed local asset directory.
- Disable `setWebContentsDebuggingEnabled(true)` in release builds.
- Enforce `MIXED_CONTENT_NEVER_ALLOW` for production HTTPS pages.
- Enable Safe Browsing (`safeBrowsingEnabled = true`).

## Navigation & Origin Controls
- Override `shouldOverrideUrlLoading` to validate schemes explicitly: allow only `https:` (and loopback `http://127.0.0.1` / `localhost` for local previews).
- Block dangerous schemes (`javascript:`, `file:`, `data:` top-level navigations, arbitrary `intent://` redirects) or send external domains to the system browser/Custom Tabs.
- Use Android Custom Tabs or external browser for third-party OAuth sign-in rather than embedded WebViews.

## Safe JavaScript Bridges
- Avoid exposing `addJavascriptInterface` to untrusted or third-party origins; gate every bridge method on exact verified origin checks.
- Keep bridge methods minimal, strongly typed, and never pass raw SQL, shell commands, or secret tokens into page JS.
- Prefer `WebViewCompat.addWebMessageListener` with explicit `allowedOriginRules` over legacy global JS interfaces.

## Content Rendering & Verification
- Treat fetched HTML, Markdown, and MCP responses as untrusted; escape or sanitize before rendering.
- Test malicious redirect URLs (`javascript:alert(1)`, `file:///etc/passwd`, `http://169.254.169.254`) and confirm they are cleanly blocked.
