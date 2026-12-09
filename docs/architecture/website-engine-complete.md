# JARVIS Website Engine — Complete Guide

This is the authoritative reference for the model-independent website creation
engine inside JARVIS. It records what is actually implemented, how to use it,
and what is deliberately not implemented. It is written to be honest: anything
listed under "Not implemented" has not been built and is not simulated.

## 1. What this is

A deterministic design-intelligence layer that sits between the selected AI
model and a standalone website compiler. The model supplies interpretation and
content; JARVIS supplies design systems, composition, assets, motion, code
assembly, static inspection and bounded repair. A weak, incomplete, invalid or
unavailable model still yields a complete website because the engine owns the
design decisions.

All code lives under `com.jarvis.assistant.website.engine`. It does not change
`main`, OTA, Supabase, authentication, voice, offline AI, provider selection,
Android architecture, or the existing `creation/` scaffold.

## 2. Request flow

1. `WebsiteEngine.generate(request, modelCallback)` is the entry point.
2. The selected provider is called through a neutral text callback.
3. `WebsiteModelBridge` parses complete JSON, partial JSON, prose-wrapped JSON,
   empty output or a null timeout, and repairs or falls back deterministically.
4. `WebsiteSpecValidator` normalises and validates the specification.
5. `WebsiteCompositionEngine` selects a design family, palette, typography,
   hero pattern, section plan, assets and motion by deterministic scoring and a
   stable seed.
6. `WebsiteCompiler` emits a standalone `index.html` with inline CSS and JS.
7. `WebsiteQualityAuditor` applies the 100-point rubric and, since the gate was
   unified, promotes every `WebsiteStaticInspector` ERROR to a critical defect.
8. `WebsiteRepairEngine` runs bounded repairs and re-audits.
9. `WebsiteProjectExporter` writes a full deployable project.

## 3. Model independence

The model callback returns plain text. The engine never inspects which provider
is selected, so Gemini, Groq, OpenAI-compatible, Claude-compatible,
DeepSeek-compatible and local providers all use the same design intelligence.

Model outcome handling:

| Model result | Engine behaviour | Status flag |
| --- | --- | --- |
| Valid structured JSON | Used directly after normalisation | STRUCTURED |
| Partial JSON | Missing fields filled from deterministic heuristics | PARTIAL_REPAIRED |
| Invalid or non-JSON | Full deterministic fallback spec from the prompt | INVALID_FALLBACK |
| Empty, timeout or failure | Full deterministic fallback spec from the prompt | UNAVAILABLE_FALLBACK |

## 4. Registry counts (actual)

- Design families: 25 (12 seeded + 13 expanded)
- Asset records: 65 (32 seeded + 33 expanded)
- Website categories covered by a dedicated family: 30 of 30
- Motion recipes: 22, each with trigger, duration, easing, intensity,
  performance cost, mobile behaviour, reduced-motion fallback and no-WebGL
  fallback

These are code constants, not estimates. The asset registry is honest: it holds
indexed records with license and attribution metadata, not thousands of
downloaded files.

## 5. Quality rubric

100 points: visual design 20, layout and typography 15, asset quality 10,
motion and interactions 10, functional completeness 15, responsiveness 10,
accessibility 10, performance 10. A generation passes only when there are no
critical defects and the score is at least 90. Because the gate is unified, a
high score cannot hide a duplicate id, a broken fragment link, a broken ARIA
reference, a missing landmark, missing alt text, an unlabelled control, a
placeholder link or a console-error statement.

## 6. In-app tools

Registered in `ServerTools.all()`, callable by any provider:

- `website_generate` — generate a complete project into `projects/<name>/`.
  Accepts an optional `spec_json` argument.
- `website_design_families` — list the available families and their design DNA.
- `website_inspect` — run the static DOM and accessibility inspector on HTML.

The existing `preview_start`, `preview_stop`, `preview_status`, `project_export`
and `project_*` tools continue to serve and package the generated folder.

## 7. Files generated per website

```
index.html  404.html  robots.txt  sitemap.xml  site.webmanifest
humans.txt  ASSET_ATTRIBUTIONS.md  README.md  .gitignore  QUALITY_REPORT.md
```

Each site includes responsive navigation with a working mobile menu, a skip
link, a hero, a proof strip, content sections, a browser-validated contact form
with an accessible status region, a full footer, reduced-motion handling,
IntersectionObserver reveals, pointer card effects, and a CSS fallback stage for
3D and WebGL.

## 8. Usage

In chat, ask JARVIS to build a site, for example:

```
Create a premium dark restaurant website for Maison Ember with reservations
and cinematic motion.
```

Then:

```
Preview the website.
Export this website as a ZIP.
Show me the available website design families.
Inspect my website for accessibility and structural errors.
```

## 9. Integration boundaries (honest)

These are explicit boundaries, not working integrations. The code says so and
does not fake success:

- The contact form validates and shows a local success state. It posts nowhere
  until a backend endpoint is connected.
- Checkout, authentication, CMS and database features are marked as boundaries
  and require a real provider.
- The robots.txt and sitemap.xml carry a placeholder domain until the real one
  is set.

## 10. Not implemented (not simulated)

The following items from the original directive are not built. None of them are
faked anywhere in the code or in generated reports:

- In-chat WebView preview controls with family, seed and motion toggles
- Real headless browser rendering, Playwright, and screenshot capture
- Visual regression and screenshot diff scoring
- Runtime console and network error capture from a live page
- Real WebGL scene verification; 3D families render a CSS object stage, not a
  live Three.js scene
- No-WebGL, slow-network and missing-CDN browser test matrices
- Download caching and file-level duplicate fingerprints for assets
- Broken remote-asset liveness checks
- Real payment, CMS, database, authentication or ecommerce adapters
- Measured desktop, tablet and mobile performance numbers
- Verification against real strong, standard and weak model providers

## 11. The correct way to close the browser-dependent gap

The browser-dependent items above are real engineering work that belongs in CI,
not in a chat transcript. The honest path is a GitHub Actions job that writes
the engine's generated HTML to disk, then runs Playwright on the runner to
capture screenshots, console errors, no-WebGL and slow-network runs, and an
axe-core accessibility pass. That produces real artefacts instead of claimed
ones. It is the recommended next body of work.
