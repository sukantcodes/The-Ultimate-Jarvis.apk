# Android integration guide

## Scope
This package is a chatbox response asset library. It does not modify or inspect the JARVIS repository and is not a drop-in implementation of the 89 runtime components.

## Recommended integration sequence
1. Inspect the existing chat message model, Ask/Debug/Code/Develop mode boundaries, provider streaming, theme tokens, state restoration, media pipeline and existing development animations.
2. Add the response envelope and component registry behind the existing chatbox boundary. Do not redesign the app shell or unrelated systems.
3. Negotiate renderer/action capabilities with the model. Unknown or unsupported blocks must fall back to safe Markdown/plain text.
4. Validate each block against strict per-type data schemas before rendering. The included per-component schemas define the envelope; tighten `data` schemas against actual Kotlin data classes before production.
5. Implement native Compose/XML renderers and lifecycle-aware state holders. Keep stable message/block IDs and persist quiz/checklist/document edits deliberately.
6. Keep all model output as untrusted data. Never evaluate model HTML/JS, execute code blocks, or execute terminal commands during rendering.
7. Route actions through an allowlisted dispatcher. Validate URLs, content URIs, file types, permissions and authorization. Require explicit confirmation for consequential actions.
8. Integrate shared renderer into Ask, Debug, Code and Develop without replacing their mode-specific workflows.
9. Baseline and regression-test existing Debug/Code/Develop animation triggers, sequencing, timing, progress and error/completion states before and after integration.
10. Add device tests for streaming, rotation, font scaling, screen readers, reduced motion, narrow phones, tablets, offline fallback, media failure and restoration.

## Static vs runtime
SVG specimens and CSS provide visual direction only. Android must supply touch behavior, accessibility semantics, media playback, map SDK integration, file operations, state persistence, streaming parser, intent classification and real tool/action results. A preview SVG is not evidence that the corresponding runtime feature is implemented.

## WebView
If HTML rendering is chosen, use a local packaged document, disable JavaScript unless a reviewed renderer requires it, block untrusted navigation, intercept external links, apply a restrictive CSP, and never concatenate raw model HTML into the DOM. Prefer native UI for interactive controls and accessibility.
