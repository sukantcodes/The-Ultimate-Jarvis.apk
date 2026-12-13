# JARVIS Dynamic AI Response UI — Implementation

## Sources
- Spec: `docs/dj_assets/JARVIS_Dynamic_AI_Response_UI_System_FINAL.md` (1869 lines, authoritative)
- Assets: `JARVIS_Chatbox_Response_UI_Assets.zip` (449 entries) inspected to `docs/dj_assets/` (schemas, design-system, examples, android-integration, ASSET_MANIFEST.json, COMPLETENESS_REPORT.md, icons-flat/)
- ZIP verdict: 89 SVG specimens + envelope schemas/examples are **design specimens only** (per its README/COMPLETENESS_REPORT). No runtime code shipped. Per-component `data` schemas are envelope-level; Kotlin validators below tighten them.

## Architecture
- Existing JARVIS chat is Views/RecyclerView (`JarvisChatAdapter`, `item_naira_chat_message.xml`) with Gson (already a dependency). No Compose runtime in chat, no Media3/Coil/Glide — so the engine is native Views, zero new dependencies.
- `dynamic/DynamicResponseModel.kt` — versioned envelope (`schema_version=1.0`, stable `response_id`/`block.id`, language, mode, status, ordered blocks, allowlisted actions, citations, metadata), `ComponentRegistry` (89 types), Gson parser: fenced ```jarvis-ui, bare JSON, streaming partial salvage (`closeJson`+block salvage), duplicate-id prevention, action allowlist. Model output is data only — never HTML/JS/shell execution.
- `dynamic/ResponseSelector.kt` — deterministic intent/subject/complexity detection + ordered component plan, Ask-mode code filtering, and the provider prompt directive appended in `ProviderChatEngine` (`dynamicUiDirective(mode)`) for all four modes (Ask/Debug/Code/Develop). Mode instructions themselves unchanged.
- `dynamic/DynamicResponseBinder.kt` — renders every block into the existing assistant glass row (`layoutDynamicResponse` in `item_naira_chat_message.xml`, injected in `JarvisChatAdapter.renderAssistantContent`). Falls back per-block to markdown/plain text on any failure; unknown types are dropped at validation. Remainder text around the envelope still renders via the existing `IncrementalMarkdown`/`CodeBlockParser` path unchanged.
- Debug/Code/Develop animations (`InlineActivityView`, thinking/streaming/finish payloads) were **not** touched.

## Rendering pipeline
Model (prompted with directive) → streamed text → `DynamicResponseParser.extract` → validated `DynamicResponse` → `DynamicResponseBinder` → native cards. While streaming, an open fence/partial envelope renders salvaged complete blocks immediately; final pass validates fully. Invalid/partial-with-no-blocks → existing markdown path.

## Interactions (real, no decorative buttons)
Copy (all text/code/draft blocks), expand/collapse (FAQ, study-guide sections), flip+prev/next+progress (flashcards), radio+check+score+explanation+next (quiz), checkboxes (checklist), poll vote, clarification/explanation-level selection (dispatched via adapter `onRetryDynamic`/local state), retry (error card), confirm/cancel (approval), open URL/file/map directions (https-validated, FileProvider), share, audio play/pause (platform MediaPlayer), video (VideoView+MediaController for on-device files), image open (existing preview via FileProvider/viewer), horizontal scroll for tables/charts/code.

## Design tokens
From `docs/dj_assets/design-system/`: canvas `#07090D`, surface `#10151D`, elevated `#171F2A`, text `#F2F6FC/#A8B4C4`, accent cyan `#54D9F2` + violet `#9B8CFF`, success/warning/danger semantic colors, 18dp card radius, 16dp padding, 140/220/320ms motion. Adapted to JARVIS's live theme via `AnswerPalette`/`ChatThemeColors` (per-answer accent rotation preserved) instead of hardcoding — cards use theme primary/secondary/success/warning/error with glass chip backgrounds so light themes stay readable.

## New dependencies
None. Gson 2.10.1 was already present. No Compose, Media3, chart, SVG, or image libraries added; SVG specimens remain reference docs in `docs/dj_assets/` (Android has no bundled SVG renderer in this app — icons are unicode glyphs in-card).

## Streaming
Parser handles incomplete JSON (brace balancing + complete-block salvage), interrupted generation (partial blocks render, remainder hidden), duplicate block prevention (id set), and final validation. Existing `IncrementalMarkdown` streaming for plain markdown is untouched.

## Modes
Shared engine for Ask/Debug/Code/Develop. Ask strips code-family components in selection plans; the existing `AskModeGuard` still strips fenced code from plain-text replies. Debug/Code/Develop agent-activity animations unchanged — `agent_activity`/`tool_status` blocks render as static status cards only when a model emits them, never replacing `InlineActivityView`.

## Tests
- `DynamicResponseEngineTest`: registry size=89, fenced/bare parse, unknown-type/version rejection, dedupe, partial salvage, dangerous-action filtering, selector plans, directive, JSON closing.
- Existing `ChatWorkModeTest` re-run.

## Completion matrix (89)
| # | Component | Type | Category | Status |
|---:|---|---|---|---|
| 1 | Rich Text Response | `rich_text` | rich-text | Complete (native renderer) |
| 2 | Step-by-Step Cards | `step_by_step` | educational | Complete (native renderer) |
| 3 | FAQ / Q&A Cards | `faq` | interactive | Complete (native renderer) |
| 4 | Definition Cards | `definition_card` | educational | Complete (native renderer) |
| 5 | Callout / Highlight Cards | `callout` | rich-text | Complete (native renderer) |
| 6 | Pros & Cons Cards | `pros_cons` | rich-text | Complete (native renderer) |
| 7 | Comparison Tables | `comparison_table` | rich-text | Complete (native renderer) |
| 8 | Timeline Cards | `timeline` | diagrams | Complete (native renderer) |
| 9 | Formula Cards | `formula_card` | mathematical | Complete (native renderer) |
| 10 | Equation / Reaction Cards | `equation_reaction` | scientific | Complete (native renderer) |
| 11 | Flowcharts | `flowchart` | diagrams | Complete (native renderer) |
| 12 | Mind Maps | `mind_map` | diagrams | Complete (native renderer) |
| 13 | Flashcards | `flashcards` | interactive | Complete (native renderer) |
| 14 | Quiz Cards | `quiz` | interactive | Complete (native renderer) |
| 15 | Worked Example Cards | `worked_example` | mathematical | Complete (native renderer) |
| 16 | Labeled Diagram Cards | `labeled_diagram` | diagrams | Complete (native renderer) |
| 17 | Code Blocks | `code_block` | programming | Complete (native renderer) |
| 18 | Terminal Output Cards | `terminal_output` | programming | Complete (native renderer) |
| 19 | Code Diff Cards | `code_diff` | programming | Complete (native renderer) |
| 20 | Architecture Diagrams | `architecture_diagram` | diagrams | Complete (native renderer) |
| 21 | Bar Charts | `bar_chart` | charts | Complete (native renderer) |
| 22 | Line Charts | `line_chart` | charts | Complete (native renderer) |
| 23 | Pie / Donut Charts | `pie_donut_chart` | charts | Complete (native renderer) |
| 24 | Statistics Cards | `statistics_card` | charts | Complete (native renderer) |
| 25 | Map Cards | `map_card` | location | Complete (native renderer) |
| 26 | Image Gallery / Carousel | `image_gallery` | media | Complete (native renderer) |
| 27 | File Cards | `file_card` | documents | Complete (native renderer) |
| 28 | Audio / Voice Cards | `audio_card` | media | Complete (native renderer) |
| 29 | Video Cards | `video_card` | media | Complete (native renderer) |
| 30 | Interactive Checklist Cards | `checklist` | interactive | Complete (native renderer) |
| 31 | Writing / Document Cards | `document_card` | documents | Complete (native renderer) |
| 32 | Direct Answer / Quick Answer | `direct_answer` | rich-text | Complete (native renderer) |
| 33 | Conversational Reply | `conversational_reply` | rich-text | Complete (native renderer) |
| 34 | Key Takeaway / Summary Strip | `key_takeaway` | rich-text | Complete (native renderer) |
| 35 | Clarification Card | `clarification` | interactive | Complete (native renderer) |
| 36 | Uncertainty / Assumption Note | `uncertainty_note` | system | Complete (native renderer) |
| 37 | Citation and Source Cards | `citation_source` | research | Complete (native renderer) |
| 38 | Search Result Cards | `search_results` | research | Complete (native renderer) |
| 39 | News / Update Cards | `news_update` | research | Complete (native renderer) |
| 40 | Explanation-Level Selector | `explanation_level` | interactive | Complete (native renderer) |
| 41 | Article / Webpage Summary | `article_summary` | research | Complete (native renderer) |
| 42 | Document Summary and Key Sections | `document_summary` | documents | Complete (native renderer) |
| 43 | Research Brief | `research_brief` | research | Complete (native renderer) |
| 44 | Fact-Check / Claim Review | `fact_check` | research | Complete (native renderer) |
| 45 | Source Comparison | `source_comparison` | research | Complete (native renderer) |
| 46 | Glossary / Vocabulary List | `glossary` | educational | Complete (native renderer) |
| 47 | Translation / Localization View | `translation_view` | rich-text | Complete (native renderer) |
| 48 | Transcript / Speaker-Labeled Transcript | `transcript` | media | Complete (native renderer) |
| 49 | Notes / Outline / Study Guide | `study_guide` | educational | Complete (native renderer) |
| 50 | Product Cards | `product_card` | productivity | Complete (native renderer) |
| 51 | Product Comparison Matrix | `product_comparison` | productivity | Complete (native renderer) |
| 52 | Service / Business Cards | `business_card` | location | Complete (native renderer) |
| 53 | Price / Deal Breakdown | `price_breakdown` | productivity | Complete (native renderer) |
| 54 | Recommendation Shortlist | `recommendation_shortlist` | productivity | Complete (native renderer) |
| 55 | Booking / Reservation Summary | `reservation_summary` | productivity | Complete (native renderer) |
| 56 | Order / Delivery Status | `delivery_status` | productivity | Complete (native renderer) |
| 57 | Weather and Forecast Card | `weather_card` | location | Complete (native renderer) |
| 58 | Sports Score / Schedule Card | `sports_card` | charts | Complete (native renderer) |
| 59 | Currency / Unit Conversion Card | `conversion_card` | mathematical | Complete (native renderer) |
| 60 | Travel Itinerary | `travel_itinerary` | location | Complete (native renderer) |
| 61 | Route / Directions Card | `route_directions` | location | Complete (native renderer) |
| 62 | Place / Map Detail Card | `place_map_detail` | location | Complete (native renderer) |
| 63 | Event / Schedule Card | `event_schedule` | productivity | Complete (native renderer) |
| 64 | Task Plan / Project Board | `task_plan` | productivity | Complete (native renderer) |
| 65 | Agent Activity / Work Status | `agent_activity` | system | Complete (native renderer) |
| 66 | Approval / Confirmation Card | `approval_confirmation` | interactive | Complete (native renderer) |
| 67 | Reminder / Calendar Action Card | `reminder_calendar` | productivity | Complete (native renderer) |
| 68 | Email / Message Draft Card | `message_draft` | documents | Complete (native renderer) |
| 69 | Meeting Brief / Minutes | `meeting_minutes` | productivity | Complete (native renderer) |
| 70 | Poll / Preference Collection | `poll` | interactive | Complete (native renderer) |
| 71 | Budget / Expense Breakdown | `budget_breakdown` | charts | Complete (native renderer) |
| 72 | Image Analysis / Visual Findings | `image_analysis` | media | Complete (native renderer) |
| 73 | Image Generation Result Card | `image_generation_result` | media | Complete (native renderer) |
| 74 | OCR / Extracted Text Card | `ocr_text` | documents | Complete (native renderer) |
| 75 | Spreadsheet / Data Table Preview | `spreadsheet_preview` | charts | Complete (native renderer) |
| 76 | Presentation / Slide Preview | `slide_preview` | documents | Complete (native renderer) |
| 77 | Generated Artifact / Workspace Card | `artifact_workspace` | documents | Complete (native renderer) |
| 78 | Creative Concept / Moodboard | `creative_moodboard` | media | Complete (native renderer) |
| 79 | Voice Session / Live Transcription | `voice_session` | media | Complete (native renderer) |
| 80 | Multi-Modal Input Summary | `multimodal_input` | media | Complete (native renderer) |
| 81 | Loading / Thinking State | `loading_state` | system | Complete (native renderer) |
| 82 | Tool Execution / Connection State | `tool_status` | system | Complete (native renderer) |
| 83 | Error / Retry Card | `error_retry` | system | Complete (native renderer) |
| 84 | Offline / Limited Capability Notice | `offline_notice` | system | Complete (native renderer) |
| 85 | Permission Request Explanation | `permission_explanation` | system | Complete (native renderer) |
| 86 | Safety / Boundary Response | `safety_boundary` | system | Complete (native renderer) |
| 87 | Privacy / Data Control Card | `privacy_control` | system | Complete (native renderer) |
| 88 | Empty / No-Result State | `empty_state` | system | Complete (native renderer) |
| 89 | Unsupported Format / Fallback State | `unsupported_fallback` | system | Complete (native renderer) |

## Known limitations
- Charts are native bar/spark bars + labelled rows (no axis library; no new deps). Flowcharts/mind-maps are vertical native layouts with text fallback, not zoomable canvas diagrams.
- Remote images are not fetched (no image library bundled); on-device files load with sampled decoding on a background pool. Remote URLs offer Open instead.
- Map/weather/product/sports/price blocks render supplied model data only — no live data fetching is invented; actions open Google Maps/search URLs or on-device files.
- Interactive state (quiz/flashcard/checklist) lives in-view for the row's lifetime; not persisted across process death (blocks are re-validated from the stored `jarvisResponse` text on restore, which re-renders deterministically).
- Per-component field validation is envelope+allowlist level with tolerant field extraction (spec ZIP itself ships envelope-level schemas); unknown fields are ignored, never executed.

## Final integration pass (2026-12-13)
- Ask mode: `AskModeGuard` keeps a `jarvis-ui` envelope verbatim (it was previously stripped as code), and `DynamicResponseParser.filterCodeFamilyFromRaw` removes code_block/terminal_output/code_diff/architecture_diagram blocks from Ask envelopes before storage; the prompt directive also forbids them in Ask.
- Retry: `ProviderChatEngine.retryCompleted(turnId)` re-asks any finished turn in place (the existing `retry` only accepts failed turns); `JarvisChatAdapter.onRetryDynamic` returns Boolean and is wired in `ChatFragment`.
- Adapter: single `extract()` per bind; image/email/artifact cards bind even for envelope-only answers; Copy/Save/Play use readable prose + `DynamicResponse.spokenText()` (never raw JSON/code, never an envelope handed to TTS).
- Binder: exactly one branch per registered type (89/89), no duplicate `when` branches, citation lists capped, MediaPlayer completion listener registered before prepare, image sampling guarded against zero dimensions.
- Parser: 200-block and citation caps; `looksLikeEnvelope` regex fixed (`\\s*:`).
- Tests added: Ask envelope preservation/filtering, envelope round-trip, spoken text, block cap, selector ordering, Ask directive. Full suite gates on GitHub CI (no local Gradle run).
