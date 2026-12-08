# JARVIS Website Engine Foundation

## Scope

This module adds the first production foundation for model-independent website generation inside JARVIS.
It is intentionally isolated under `com.jarvis.assistant.website.engine` so it does not replace the existing
Android app architecture, provider selection, Supabase, authentication, OTA, voice, offline AI, or the
`com.jarvis.assistant.creation` scaffold.

## Design goal

The selected AI model should interpret the user's request and provide business-specific content. The JARVIS
engine supplies deterministic design intelligence, website structure, fallback behaviour, asset selection,
motion choices, compilation and quality checks.

This means weak, incomplete, invalid or unavailable model output can still produce a useful website bundle.

## Modules

| File | Responsibility |
| --- | --- |
| `WebsiteModels.kt` | Structured schema, JSON parsing, validation, model bridge and deterministic fallback spec generation. |
| `WebsiteDesignRegistry.kt` | Searchable design family registry with 12 distinct families covering the required audit scenarios. |
| `WebsiteAssets.kt` | Seeded asset index with license, attribution, type, tags, format and local/remote source metadata. |
| `WebsiteMotion.kt` | Motion recipe registry with triggers, duration, easing, intensity, performance cost and fallbacks. |
| `WebsiteCompiler.kt` | Standalone website compiler producing `index.html`, CSS and JavaScript. |
| `WebsiteQuality.kt` | Static quality rubric, critical defect detection and bounded repair loop. |
| `WebsiteEngine.kt` | End-to-end orchestration from request and model callback to compiled website bundle. |

## Request flow

1. User request enters `WebsiteEngine.generate`.
2. The configured model is called through a neutral callback.
3. `WebsiteModelBridge` parses JSON when possible.
4. Missing or invalid model fields are repaired deterministically.
5. `WebsiteSpecValidator` checks scope, pages, category, sections, content and features.
6. `WebsiteCompositionEngine` selects compatible design DNA, assets, motion and layout.
7. `WebsiteCompiler` emits a complete HTML/CSS/JS bundle.
8. `WebsiteQualityAuditor` applies the 100-point rubric and hard-fail checks.
9. `WebsiteRepairEngine` performs bounded repairs for static defects and reruns the audit.
10. The caller receives a `WebsiteGenerationResult` with bundle, score, audit and repair log.

## Model independence

The model callback returns plain text. The bridge accepts:

- complete structured JSON
- partial JSON
- prose wrapped around JSON
- empty output
- invalid output
- timeout/failure represented as `null`

If the model does not produce a valid specification, the engine builds one using deterministic heuristics from
the user's request. The selected provider is not inspected by this module, so Gemini, Groq, OpenAI-compatible,
Claude-compatible, DeepSeek-compatible or local providers can all use the same design engine when their gateway
returns text.

## Seeded design families

The initial registry contains 12 distinct design families:

1. Luxury fashion ecommerce
2. Minimal architecture portfolio
3. Colorful creative agency
4. Interactive 3D product launch
5. Corporate consulting website
6. Modern SaaS platform
7. Premium restaurant website
8. Futuristic technology website
9. Real estate website
10. Educational platform
11. Automotive website
12. Professional photography portfolio

Each family defines typography, colour strategy, backgrounds, layout rules, spacing, grid, components,
interaction style, animation language, image treatment, mobile behaviour and accessibility notes.

## Seeded asset registry

The first registry is deliberately modest and honest. It does not claim thousands of installed assets.
It seeds legally identifiable records for:

- Google Fonts families
- Lucide icon slugs
- Unsplash source handles for remote photos
- local CSS/HTML generated gradients and textures
- Three.js CDN references
- GSAP CDN references
- Lottie player reference
- Rive runtime reference

Each record has:

- stable id
- type
- tags
- license name
- attribution text
- source URL
- format
- remote/local availability
- compatibility flags

Future patches can add provider discovery, download cache, duplicate fingerprints and preview thumbnails without
changing the engine contract.

## Quality gate

The rubric is 100 points:

- Visual design: 20
- Layout and typography: 15
- Asset quality: 10
- Motion and interactions: 10
- Functional completeness: 15
- Responsiveness: 10
- Accessibility: 10
- Performance: 10

Critical defects fail the generation even when the numeric score is high. Static checks include landmarks,
section count, navigation targets, form validation hooks, reduced-motion support, CSS overflow guard, metadata,
image alt text, touch target styles and no generated `console.error`.

## Current limits

This patch does not claim:

- Playwright browser screenshots
- runtime WebGL inspection
- real payment, CMS, database or authentication integration
- thousands of downloaded assets
- in-app WebView preview controls
- real visual diff scoring

Those require follow-up patches and local CI/Android execution.

## Recommended local verification

```bash
git checkout Antigravity
git pull --ff-only origin Antigravity
git am jarvis-website-engine-patch-1.patch
./gradlew testDebugUnitTest
./gradlew assembleDebug
```
