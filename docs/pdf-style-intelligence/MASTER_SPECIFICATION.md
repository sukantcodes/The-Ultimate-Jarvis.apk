# JARVIS Complete PDF Style Intelligence & Generation System — Master Specification

**Target Platform:** The Ultimate Jarvis (Kotlin Android Application — Chatbox PDF Creation Module)  
**Primary Orchestrator:** Gemini 4 Neon / Gemini API  
**Package Version:** `1.0.0` (Implementation-Ready Specification + Modular Asset & Kotlin Package)

---

## Executive Architecture Overview

This specification defines a production-grade, modular **PDF Style Intelligence & Generation System** built to plug directly into the existing **JARVIS Chatbox PDF Creation** workflow without redesigning unrelated parts of the Android application.

Rather than relying on static templates or dumping a massive monolithic prompt into every request, the system separates **routing metadata**, **reusable style/subject/question prompt modules**, **visual asset generation**, **deterministic PDF rendering**, and **automated quality control** into independently extensible layers.

```mermaid
flowchart LR
    U["User Prompt + Optional Upload"] --> P["1. Source Parser / OCR"]
    P --> I["2. Intent & Profile Extractor (Gemini)"]
    I --> R["3. PdfStyleRouter (index.json ~35KB)"]
    R -->|"Lazy Load 1 Style + 1 Subject + 1 Question Module"| A["4. 5-Layer Prompt Assembler"]
    A --> G["5. Content & HTML/LaTeX Planner (Gemini)"]
    G --> V["6. Visual Asset Providers (SVG / Charts / AI Images)"]
    V --> E["7. Deterministic PDF Render Engine"]
    E --> Q["8. Automated QC Validator"]
    Q -->|"Issues Detected (Max 2 Loops)"| G
    Q -->|"Verified Pass"| C["9. JARVIS Chatbox PDF Delivery"]
```

### Core Architectural Guarantees

- **Zero Context Bloat (O(1) Lazy Retrieval):** JARVIS reads only `catalog/index.json` (~34.6 KB) at routing time, then loads the exact 1–3 Markdown prompt modules needed (`prompts/styles/<style_id>.md`, `prompts/subjects/<subject_id>.md`, `prompts/questions/<question_type_id>.md`).
- **Genuine Visual Diversity:** 60 distinct visual styles defined by grid mechanics, typographic systems, header/footer architecture, table rules, and diagram treatments—never superficial color swaps.
- **Zero Silent Content Omission:** The automated QC validator cross-checks expected section counts, question counts, and verbatim fidelity against the rendered PDF text layer before presenting the file.
- **Strict Sensitive-Domain Boundaries:** Legal, medical, government-style, financial, safety, and compliance templates automatically inject an informational-use disclaimer and never claim official institutional certification.

---

## Phase 1 — Master PDF Document Taxonomy

The machine-readable taxonomy (`catalog/document_taxonomy.json`) organizes **131 distinct document types** across **7 primary families**, each tagged with typical page counts, information density, diagram affinity, and sensitive-domain flags.

| Family ID | Family Name | Document Types | Default Recommended Styles | Sensitive Disclaimer |
| :--- | :--- | :---: | :--- | :---: |
| `educational` | Educational PDFs | 29 | `textbook_editorial`, `jarvis_hud_study`, `minimalist_clean`, `notebook_handwritten` | No |
| `academic_research` | Academic and Research PDFs | 16 | `academic_formal`, `scientific_journal`, `minimal_monochrome`, `swiss_international` | No |
| `professional_business` | Professional and Business PDFs | 22 | `corporate_professional`, `light_premium`, `modern_editorial`, `data_centric_dashboard` | No |
| `technical` | Technical and Engineering PDFs | 16 | `technical_blueprint`, `dark_premium`, `swiss_international`, `diagram_first` | No |
| `creative_editorial` | Creative and Editorial PDFs | 16 | `modern_editorial`, `luxury_editorial`, `magazine_spread`, `high_end_portfolio` | No |
| `personal_organizational` | Personal and Organizational PDFs | 16 | `minimalist_clean`, `scandinavian_minimalism`, `bento_grid`, `elegant_serif_editorial` | No |
| `specialized` | Specialized & Domain-Regulated PDFs | 16 | `corporate_professional`, `academic_formal`, `data_centric_dashboard`, `modern_infographic` | **Conditional (Yes for 7 types)** |

### Complete Category Coverage

1. **Educational PDFs (29 types):** NCERT/board-aligned notes, school textbooks, college study notes, university lecture notes, chapter summaries, revision notes, 30-minute last-minute revision sheets, examination preparation guides, question banks, MCQ collections with OMR/keys, Q&A reference books, solved papers with marking schemes, unsolved practice/mock papers, previous-year question (PYQ) paper layouts, worksheets, practice workbooks, assignments, practical records, lab manuals, formula sheets/handbooks, cut-out flashcard collections, mind-map documents, concept maps, step-by-step learning guides, illustrated educational guides, subject-specific mini reference books, course syllabi, assessment rubrics, and case-study workbooks.
2. **Academic & Research PDFs (16 types):** Research papers (1- and 2-column), systematic review papers, literature reviews, academic case studies, capstone/project reports, dissertations, theses, research/grant proposals, scientific reports, experimental reports, citation-heavy monographs, conference papers (IEEE/ACM), technical academic papers, extended abstracts/executive summaries, annotated bibliographies, and research whitepapers.
3. **Professional & Business PDFs (22 types):** Corporate reports, annual reports, financial reports, business proposals, project proposals, pitch decks (landscape PDF), business plans, market research reports, executive strategy/OKR docs, meeting minutes/reports, professional portfolios, company profiles, product catalogues, marketing brochures, company presentation handouts, client reports, commercial invoices, price quotations, structured business forms, SOP manuals, RFP/tender responses, and B2B ROI case studies.
4. **Technical & Engineering PDFs (16 types):** Software documentation, REST/GraphQL/SDK API documentation, programming tutorials, developer onboarding handbooks, architecture documents (ADRs), system design specifications (RFC/HLD/LLD), technical specifications, user manuals, installation/deployment guides, troubleshooting playbooks, engineering analysis reports, technical reference books, code-heavy cookbooks, diagram-rich topology atlases, flowchart operations guides, and component datasheets.
5. **Creative & Editorial PDFs (16 types):** Feature magazines, broadsheet/tabloid newspapers, digital books, interactive-style e-books, coffee-table book spreads, editorial essays, travel guides, photography monographs, fine-art portfolios, UX/product design portfolios, seasonal lookbooks, product showcases, infographic collections, visual storytelling books, minimalist literary zines, and luxury editorial publications.
6. **Personal & Organizational PDFs (16 types):** Personal planners, study planners, project planners, printable calendars, habit trackers, checklists, reflection journals, goal-setting workbooks, personal portfolios, ATS-clean resumes, academic CVs, formal cover letters, executive bio profiles, event programmes, award/completion certificates, and formal invitations.
7. **Specialized PDFs (16 types):** Legal-style informational drafts, organizational policy documents, unofficial government-style intake forms, non-diagnostic medical informational sheets, healthcare educational guides, financial literacy guides, large-format scientific conference posters, statistical reports, data analysis/BI reports, thematic maps & atlases, historical/project timelines, annotated historical primary-source documents, illustrated recipes & cookbooks, employee training manuals, workplace/lab safety manuals, and compliance/audit checklists.

### Sensitive-Domain Safeguard Policy

Whenever `document_type.sensitive == true` (legal drafts, policy docs, government-style forms, medical/healthcare sheets, financial literacy guides, safety manuals, compliance docs), JARVIS **must**:
- Inject a visible informational-use disclaimer banner on Page 1 and in the running footer.
- Explicitly distinguish **informational document design** from certified legal, medical, financial, or safety advice.
- Never fabricate official government emblems, license numbers, doctor/attorney signatures, or institutional certification stamps.

---

## Phase 2 — Visual Design Style Library (60 Distinct Styles)

The complete machine-readable registry (`catalog/visual_styles_registry.json`) defines **60 architecturally distinct visual styles** across 9 design clusters. Every style specifies: visual identity, best use cases, typography system (heading/body/mono/scale), semantic color palette, page composition & grid, header/footer treatment, image treatment, diagram treatment, table treatment, suitable categories, design limitations, print-friendliness, dark-mode support, and a dedicated 20-section prompt file in `prompts/styles/<style_id>.md`.

### Style Clusters & Highlights

| Design Cluster | Included Style IDs | Architectural Signature |
| :--- | :--- | :--- |
| **Modern & Clean** | `minimalist_clean`, `light_premium`, `minimal_monochrome`, `scandinavian_minimalism`, `japanese_minimalism` | Wide negative space (35–50%), strict baseline grids, calibrated neutral hierarchies, hairline dividers. |
| **Editorial & Publishing** | `modern_editorial`, `luxury_editorial`, `magazine_spread`, `newspaper_broadsheet`, `elegant_serif_editorial`, `image_rich_visual`, `high_end_portfolio`, `storybook_narrative_illustrated` | Expressive serif display titles, drop caps, asymmetric 2–4 column grids, pull quotes, gallery-grade image pacing. |
| **Grid & Constructivist** | `swiss_international`, `high_contrast_bw`, `brutalist_typography`, `geometric_bauhaus`, `bold_typography` | Mathematical modular grids, stark weight contrast, flush-left grotesque typography, exposed structural rules. |
| **Educational & Pedagogical** | `textbook_editorial`, `jarvis_hud_study`, `exam_paper_official`, `cornell_study_notes`, `dense_cheat_sheet`, `notebook_handwritten`, `childrens_illustrated`, `accessible_dyslexia_friendly`, `flashcard_grid_printable` | Pedagogical callout tracks, Cornell 28/72 active-recall splits, HUD mark-weight cards, exam headers, duplex cut-guides, WCAG AAA dyslexia-safe spacing. |
| **Academic & Scientific** | `academic_formal`, `scientific_journal`, `scientific_poster_grid`, `dual_column_reference_manual` | LaTeX/booktabs tables, numbered theorem/equation environments, 2-column IEEE/Nature flow, A0/A3 conference poster grids, encyclopedia thumb-tabs. |
| **Business & Executive** | `corporate_professional`, `executive_pitch_landscape`, `premium_catalogue`, `financial_ledger_corporate` | Navy/slate executive authority, 16:9 action-title slide pages, showroom SKU grids, right-aligned accounting ledgers. |
| **Technical & Engineering** | `technical_blueprint`, `code_developer_docs`, `diagram_first`, `isometric_illustration` | CAD title-block headers, syntax-highlighted code containers with HTTP pills, hero schematic plates, 30° isometric stacks. |
| **Digital & Screen-First** | `dark_premium`, `glassmorphism_digital`, `neumorphism_soft`, `gradient_modern` | Obsidian dark surfaces, frosted translucent cards, soft tactile relief, multi-stop SaaS cover gradients (with automatic print-safe fallbacks). |
| **Visual, Heritage & Specialized** | `bento_grid`, `data_centric_dashboard`, `modern_infographic`, `flat_illustration`, `color_block_editorial`, `timeline_chronological`, `biophilic_botanical`, `vintage_publication`, `retro_editorial`, `legal_classic`, `medical_clinical_clean`, `safety_industrial_manual`, `culinary_editorial`, `cartographic_atlas`, `planner_productivity`, `certificate_ceremonial` | 12-column bento modules, KPI scorecards, ANSI/ISO hazard banners, chronological spines, cartographic neatlines, ceremonial borders, writable 7mm planner grids. |

*(All 60 styles are individually indexed in `catalog/index.json`, fully specified in `catalog/visual_styles_registry.json`, and paired 1-to-1 with standalone prompt files in `prompts/styles/<style_id>.md`.)*

---

## Phase 3 — Topic-Aware Subject Layout Library (18 Subjects)

JARVIS never forces one rigid layout onto unrelated subjects. When a subject is detected, `PdfStyleRouter` loads the corresponding `prompts/subjects/<subject_id>.md` module from `catalog/subject_layouts.json`:

| Subject ID | Core Structural Modules | Primary Visual & Diagram Requirements | Top Recommended Styles |
| :--- | :--- | :--- | :--- |
| `chemistry` | Law/Concept -> Balanced Reactions (`mhchem`) -> Mechanism -> Formula Box -> Worked Numericals -> Exceptions | Skeletal structures, MO/hybridization diagrams, enthalpy reaction-coordinate curves | `textbook_editorial`, `jarvis_hud_study`, `academic_formal`, `dense_cheat_sheet` |
| `physics` | Principle -> Vector Formulation -> Step-by-Step Derivation -> Diagram -> SI Units/Dimensions -> Numericals | Free-body diagrams, ray optics, circuits, P-V/v-t/I-V graphs | `textbook_editorial`, `jarvis_hud_study`, `technical_blueprint`, `dense_cheat_sheet` |
| `mathematics` | Definition -> Boxed Theorem -> Rigorous Proof (`■`) -> Geometric Intuition -> Graded Solutions | Function plots, geometric constructions, Venn diagrams, truth tables | `academic_formal`, `textbook_editorial`, `jarvis_hud_study`, `dense_cheat_sheet` |
| `biology` | Overview -> Taxonomy/Terms -> Labelled Diagram -> Process Flow -> Differentiation Tables -> Mnemonics | High-clarity labelled anatomical, cellular & ecological diagrams | `biophilic_botanical`, `textbook_editorial`, `diagram_first`, `flat_illustration` |
| `computer_science` | Motivation -> Architecture/DS Diagram -> Pseudocode & Dry-Run Trace -> Big-O Complexity -> Code -> Trade-Offs | Trees/graphs, FSMs, stack/heap layouts, CPU/network layers | `code_developer_docs`, `technical_blueprint`, `jarvis_hud_study`, `diagram_first` |
| `programming` | Goal -> API/Syntax -> Annotated Code -> Exact Runtime Output -> Walkthrough -> Pitfalls -> Exercises | Execution flowcharts, sequence diagrams, git/component trees | `code_developer_docs`, `dark_premium`, `minimalist_clean`, `jarvis_hud_study` |
| `history` | Era Context -> Chronological Timeline -> Causes & Actors -> Primary Quotes -> Map -> Consequences | Vertical/horizontal timelines, causal chains, historical maps | `timeline_chronological`, `vintage_publication`, `modern_editorial`, `textbook_editorial` |
| `geography` | Spatial Overview -> Physical Systems -> Map Plate -> Human/Resource Data -> Comparative Tables | Thematic maps with scale/north arrow, climographs, cross-sections | `cartographic_atlas`, `textbook_editorial`, `modern_infographic`, `biophilic_botanical` |
| `economics` | Definition -> Assumptions -> Supply/Demand Curves -> Elasticity Math -> Case Study -> Policy Critique | Labeled equilibrium graphs (E1 -> E2), cost/revenue schedules | `data_centric_dashboard`, `corporate_professional`, `academic_formal`, `textbook_editorial` |
| `business` | Pyramid Executive Summary -> KPI Scorecard -> Strategic Matrix -> Financials -> Roadmap -> Risks | Waterfall/trend charts, SWOT/2x2 matrices, Gantt timelines | `corporate_professional`, `data_centric_dashboard`, `light_premium`, `executive_pitch_landscape` |
| `literature` | Work Metadata -> Plot Arc -> Character Map -> Themes/Devices -> Verbatim Quotes & Close Reading | Character relationship webs, Freytag plot pyramids | `elegant_serif_editorial`, `modern_editorial`, `vintage_publication`, `cornell_study_notes` |
| `general_knowledge` | At-a-Glance Factbox -> Categorized Modules -> Key Dates -> Comparative Tables -> Rapid-Fire Recall | Stat callout cards, timelines, regional highlight maps | `modern_infographic`, `bento_grid`, `dual_column_reference_manual`, `jarvis_hud_study` |
| `law_civics` | **Disclaimer Banner** -> Definitions -> Numbered Clauses -> Precedents -> Obligations Table | Procedural decision trees, institutional org charts | `legal_classic`, `corporate_professional`, `minimal_monochrome` |
| `medicine_healthcare` | **Disclaimer Banner** -> Key Facts -> Anatomy Diagram -> Symptoms/Prevention -> Red-Flag Box | Clean anatomical & physiological flow diagrams | `medical_clinical_clean`, `accessible_dyslexia_friendly`, `flat_illustration` |
| `engineering_architecture` | CAD Title Block -> Operating Constraints -> Schematics -> Governing Equations -> BOM -> Safety Margins | Orthogonal schematics, isometric assemblies, Bode/stress plots | `technical_blueprint`, `isometric_illustration`, `diagram_first`, `safety_industrial_manual` |
| `data_science_statistics` | Executive Question -> Dataset/Method -> EDA Plots -> Math/Model -> Benchmarks Table -> Bias Audit | ROC/PR curves, heatmaps, distributions, architecture graphs | `data_centric_dashboard`, `scientific_journal`, `code_developer_docs`, `gradient_modern` |
| `languages_linguistics` | Learning Focus -> Grammar Box -> Multi-Script Vocab/IPA Table -> Dialogues -> Pitfalls -> Drills | Syntax trees, tense timelines, full Unicode script support | `textbook_editorial`, `flashcard_grid_printable`, `minimalist_clean`, `notebook_handwritten` |
| `arts_design` | Concept Statement -> Hero Plates -> Palette/Type Specimens -> Process Iterations -> Credits | Hex/RGB swatch bars, grid overlays, type specimens | `high_end_portfolio`, `luxury_editorial`, `japanese_minimalism`, `brutalist_typography` |

---

## Phase 4 — Question-Type-Aware PDF Generation (26 Structures)

Before selecting layout blocks, JARVIS classifies the user's question type (`catalog/question_structures.json` + `prompts/questions/<question_type_id>.md`) and enforces **anti-mismatch guardrails** (for example, never forcing a numerical `Given/Formula` template onto a theory or essay question).

| Category | Question Type IDs | Structural Blueprint Highlights |
| :--- | :--- | :--- |
| **Conceptual & Analytical** | `what_is`, `definition`, `explain`, `why`, `how` | Definition box -> intuitive explanation; Causal chains for *Why*; Numbered process flowcharts for *How*. |
| **Comparative & Enumerative** | `compare_contrast`, `differentiate`, `state_list` | Strict 3-column `Basis \| Item A \| Item B` aligned tables for *Differentiate*; exact-count crisp lists for *State-and-List*. |
| **Quantitative & Derivations** | `derivation`, `numerical_problem`, `mathematical_problem` | *Numerical*: Given (SI) -> To Find -> Formula -> Substitution -> Calculation -> Boxed Final Answer + Units -> Interpretation -> Diagram. *Derivation*: Target -> Setup -> Justified aligned steps -> Boxed Result -> Limiting cases. |
| **Computing & Code** | `programming_question`, `code_explanation` | Syntax-highlighted code + sample I/O + Big-O badge; Dry-run variable state-trace tables for *Code Explanation*. |
| **Exam Mark-Weight** | `short_answer` (1–2M), `five_mark_exam` (5M), `long_answer` (6–8M), `ten_mark_exam` (10M+) | Calibrated strictly to exam mark weight: e.g., *5-Mark*: Definition (1M) -> 3–4 Organized Points (2M) -> Equation/Diagram (1.5M) -> Conclusion (0.5M). |
| **Objective & Stimulus** | `mcq_collection`, `assertion_reason`, `case_based`, `diagram_based` | Atomic `break-inside: avoid` per question block; compact trailing Answer Key grid on final page; shaded stimulus boxes for Case-Based. |
| **Long-Form & Composite** | `essay`, `research_question`, `project_question`, `multi_chapter_questions`, `multi_topic_document` | Flowing serif prose (zero forced bullets) for *Essay*; chapter divider banners + master TOC for *Multi-Chapter*; unified wrapper with adaptive inner subject modules for *Multi-Topic*. |

---

## Phase 5 — Reusable Style Prompt Library & 5-Layer Assembler

Every one of the **60 visual styles**, **18 subjects**, and **26 question types** is stored as an independent Markdown prompt module (`105` total prompt files including `prompts/assembler_system_prompt.md`).

### Standardized Placeholder Contract

Every style prompt in `prompts/styles/<style_id>.md` specifies all 20 structural and visual dimensions (purpose, audience, page size, orientation, margins, grid, typography, color palette, heading system, body spacing, header/footer, page numbers, tables, charts, diagrams, illustrations, callouts, formulas, code blocks, cover/TOC, chapters, references, accessibility, print-readiness, and zero-omission rules) and accepts these exact runtime placeholders:

- `[DOCUMENT_TITLE]` — Document title for cover, metadata, and running header
- `[SUBJECT]` — Academic, technical, or business domain
- `[TOPIC]` — Specific chapter, concept, or project scope
- `[CONTENT]` — Raw or parsed source content (notes, prose, data, uploaded document text)
- `[QUESTIONS]` — Explicit question list (preserved verbatim when supplied)
- `[TARGET_AUDIENCE]` — Grade level, academic tier, executive role, or general public
- `[PAGE_SIZE]` — `A4`, `A3`, `A5`, `Letter`, or custom `Wmm x Hmm`
- `[SELECTED_STYLE]` — Resolved `style_id` from `catalog/index.json`
- `[LANGUAGE]` — Target output language and script (full Unicode)

### 5-Layer Dynamic Prompt Assembly

At generation time, JARVIS composes **only** the required layers (`prompts/assembler_system_prompt.md`):
1. **Layer 1:** Selected Visual Style (`prompts/styles/{selected_style_id}.md`)
2. **Layer 2:** Selected Subject Module (`prompts/subjects/{selected_subject_id}.md`, if applicable)
3. **Layer 3:** Selected Question-Type Blueprint (`prompts/questions/{selected_question_type_id}.md`, if applicable)
4. **Layer 4:** Domain Safety & Fidelity Overrides (Sensitive-Domain Disclaimer, Verbatim Preservation Lock, optional `"Created By Jarvis"` watermark)
5. **Layer 5:** Runtime User Parameters & Structured Output Contract (`metadata`, `asset_requests`, `document_html`, `self_check_manifest`)

---

## Phase 6 — Intelligent Style Selection Engine

Implemented in `android_integration/PdfStyleRouter.kt` and configured via `catalog/compatibility_matrix.json`.

### Multi-Factor Scoring Algorithm

Each candidate style in `catalog/index.json` is scored deterministically:

$$\text{Score}(s) = 0.30\,M_{\text{category}} + 0.25\,M_{\text{subject}} + 0.20\,M_{\text{question}} + 0.15\,M_{\text{medium}} + 0.10\,M_{\text{density/pref}} + \Delta_{\text{hard\_rules}}$$

### Hard Conflict-Resolution Rules

1. **`PRINT_SAFE_BLOCK`:** If `output_medium == PRINT` and `style.print_friendly == false`, penalize by `-1.0` and automatically suggest/substitute the print-friendly sibling (`dark_premium` -> `light_premium`, `glassmorphism_digital` -> `minimalist_clean`, `neumorphism_soft` -> `scandinavian_minimalism`).
2. **`SENSITIVE_DOMAIN_DISCLAIMER`:** Auto-injects mandatory informational disclaimer for legal, medical, government, financial, safety, and compliance outputs.
3. **`QUESTION_TEMPLATE_LOCK`:** Locks exact structural blueprints for `numerical_problem`, `derivation`, `mcq_collection`, `five_mark_exam`, and `differentiate`, blocking incompatible styles.
4. **`VERBATIM_SOURCE_PRESERVATION`:** When reformatting an uploaded study PDF or question paper, locks `content_fidelity = VERBATIM` so zero lines, questions, or equation steps are condensed or dropped.
5. **`DARK_MODE_EXPLICIT_OVERRIDE`:** Boosts `dark_mode`-capable styles when the user requests dark mode for digital viewing.

### Three Selection Modes

- **Automatic Mode (Default):** Resolves the highest-scoring compatible combination immediately and starts generation with zero extra taps.
- **Recommended Mode:** Returns the **Top 3** ranked styles with concise 1-line rationale cards (plus any print warnings) right inside Chatbox; user taps one to proceed.
- **Manual Mode:** Opens a compact bottom-sheet picker grouped by the 7 document families and 9 visual clusters; user explicitly picks category, visual style, page size, and orientation.

---

## Phase 7 — PDF Generation Quality & Rendering Architecture

### Full Capability Matrix

| Capability | Implementation Mechanism |
| :--- | :--- |
| **Page Sizes & Orientation** | Dynamic CSS `@page { size: A4 portrait; }` supporting `A4`, `A3`, `A5`, `Letter`, and custom `Wmm Hmm` in portrait or landscape. |
| **Unicode & Multilingual** | Bundled/system **Noto** font stack (`Noto Sans`, `Noto Serif`, `Noto Sans Devanagari`, `Noto Sans Kannada`, `Noto Sans Arabic`, `Noto Sans CJK`) with `dir="rtl"` for Arabic/Hebrew. |
| **Mathematical Notation** | Local **KaTeX** (fast offline HTML/CSS math + `mhchem` for Chemistry) for HTML->PDF routes; **LuaLaTeX** (`amsmath`, `unicode-math`, `mhchem`) for publication-grade academic/math-heavy routes. |
| **Multi-Page Tables** | Semantic `<thead>` (`display: table-header-group;`) for automatic repeating headers across page breaks; `tr { break-inside: avoid; }`; right-aligned `tabular-nums`. |
| **Vector Graphics & Charts** | Inline SVG for flowcharts/schematics/molecular diagrams; 300-DPI PNG or SVG from Matplotlib/Chart.js for statistical plots. |
| **Syntax-Highlighted Code** | Local Prism.js / Highlight.js token CSS with monospace fallback, language badge, and clean wrapped/paginated long blocks. |
| **Bookmarks, TOC & Links** | Native PDF outline bookmarks generated from `<h1>`–`<h3>` tags; clickable internal `#anchor` TOC links and external `https://` hyperlinks; selectable/searchable UTF-8 text layer. |
| **Compression & Print Readiness** | Embedded subsetted fonts, 88% JPEG compression for raster photos (preserving lossless PNG/SVG for diagrams), WCAG >= 4.5:1 body contrast, clean metadata (`Title`, `Author`, `Subject`, `Creator: JARVIS`). |

### 12 Automated Quality-Control (QC) Safeguards

Before JARVIS hands the PDF to the user, `PdfQualityValidator` executes deterministic checks (and triggers up to **2 targeted self-repair loops** if any `CRITICAL` issue fires):

1. **Zero Silent Content Omission:** Compares `self_check_manifest` (expected sections, questions, equations) against extracted PDF text via `PdfBox-Android` / `pypdf`. If any question number or section heading is missing, fails QC and repairs.
2. **No Text Clipping / Horizontal Overflow:** Pre-render DOM bounding-box probe verifies `scrollWidth <= clientWidth` for every table, code block, and equation container.
3. **No Overlapping Elements:** Checks bounding-box intersections between text nodes, floating images, and margin headers/footers.
4. **No Broken Page Breaks / Orphaned Headings:** Enforces `break-after: avoid` on headings, `break-inside: avoid` on atomic cards/MCQ stems+options/figures, and flags any heading sitting alone in the bottom 12% of a page.
5. **Zero Empty / Trailing Blank Pages:** Detects pages with `< 20` characters and zero images/vector paths, trimming trailing overflow automatically.
6. **Zero Raw Math Markup Leaks:** Regex scans extracted PDF text for unrendered `$$`, `\frac{`, `\ce{`, `\begin{aligned}`, or KaTeX error classes (`.katex-error`).
7. **Zero Font Substitution / Tofu Glyphs:** Verifies embedded font table and checks for Unicode replacement characters (`\uFFFD`).
8. **Diagram & Image Resolution Check:** Ensures raster images meet `>= 150 DPI` (target `300 DPI`) at rendered physical print size and preserve native aspect ratio (distortion ratio `< 1.03`).
9. **Table Alignment & Repeating Headers:** Verifies multi-page tables contain `<thead>` and consistent column counts.
10. **Searchable / Selectable Text Check:** Confirms PDF text layer is non-empty (rejects accidental full-page rasterization).
11. **Metadata & Bookmarks Check:** Verifies non-empty PDF title metadata and valid outline tree for documents `> 3` pages.
12. **Sensitive-Domain Disclaimer Check:** For flagged sensitive categories, verifies disclaimer text is present on Page 1.

---

## Phase 8 — Multi-Model & Asset Workflow

JARVIS cleanly separates six responsibilities behind Kotlin interfaces (`android_integration/PdfPipelineContract.kt`) so new AI models, diagram generators, or cloud/local renderers can be swapped without touching Chatbox UI:

| Stage | Responsibility | Recommended Default Provider | Extensible Alternatives |
| :--- | :--- | :--- | :--- |
| **1. Source Parsing / OCR** | Extract text, headings, tables, and equations from user PDFs/images | Android ML Kit Text Recognition + `PdfBox-Android` (on-device) or Gemini Multimodal OCR (for handwritten/equation-heavy scans) | Cloud Document AI, Mathpix-style OCR |
| **2. Content & Design Planning** | Understand intent, write structured content, emit semantic HTML + `asset_requests` + `self_check_manifest` | **Gemini 4 Neon** / Gemini API (structured JSON output) | Any future Gemini/LLM provider |
| **3. Structured Diagrams & Charts** | Generate crisp vector schematics, flowcharts, and data plots | Inline SVG / Mermaid.js (flowcharts, sequences, ER) + Chart.js / QuickChart / Python Matplotlib (data charts) | TikZ (via LaTeX route), D3.js |
| **4. Original Illustrations** | Generate educational/editorial illustrations when requested | Image Generation API (clean, text-free, matched aspect ratio) | User-supplied local gallery/Drive images |
| **5. Layout Rendering & PDF Export** | Compile HTML+CSS+KaTeX+SVG or LaTeX into a paginated PDF | **Tier 1 (On-Device Offline):** Android `WebView` + Custom `PrintDocumentAdapter` / Chromium Print<br>**Tier 2 (Cloud/Termux High-Fidelity):** Headless Chromium (`--print-to-pdf` / Playwright) or WeasyPrint<br>**Tier 3 (Academic/Math):** `LuaLaTeX` | PrinceXML, Typst (experimental fast math compiler) |
| **6. PDF Validation & Repair** | Verify text integrity, zero clipping, zero raw LaTeX, page count | `PdfBox-Android` + WebView DOM pre-flight probe (on-device) or `pypdf` + `pypdfium2` visual audit (server/Termux) | Vision-model page-preview critique |

---

## Phase 9 — JARVIS Android Chatbox Integration Specification

Scoped strictly to the existing **Chatbox PDF Creation** feature inside *The Ultimate Jarvis* Kotlin Android app.

### 1. Asset & Code Placement
- Place `catalog/` and `prompts/` in `app/src/main/assets/pdf_styles/`.
- Add `PdfStyleRouter.kt` and `PdfPipelineContract.kt` under `app/src/main/java/com/jarvis/pdf/intelligence/`.
- Bundle offline minified `katex.min.js`, `katex.min.css`, `mhchem.min.js`, `prism.min.js`, and compact Noto subset fonts (or dynamic Google Fonts fallback when online) under `app/src/main/assets/pdf_runtime/`.

### 2. Minimal Chatbox UI Additions (Zero App Redesign)
- **Compact PDF Mode Pill Bar** (visible only when PDF Creation mode is active or PDF intent is detected):
  - Mode toggle: `Auto` (default) | `Recommend` | `Manual`
  - Quick options chip: `A4 / Letter` · `Digital / Print`
- **Recommended Mode Inline Card:** When `Recommend` is active, JARVIS renders 3 sleek compact style chips inside the chat stream (Style Name + 1-line reason + print badge). Tapping a chip triggers generation immediately.
- **Live `InlineActivityView` Progress Hooks:** Emit `InlineActivityEvent` stages directly into your existing transparent inline animation view:
  - `Reading uploaded document...` -> `Selecting PDF style & structure...` -> `Writing structured content...` -> `Generating diagrams & charts...` -> `Compiling print-ready PDF...` -> `Checking layout, math & page breaks...` -> `PDF ready`
- **Final PDF Chatbox Card:** Displays Document Title, Selected Style badge, Page Count, File Size, and 3 quick actions: **Open Preview**, **Share / Save**, and **Change Style** (re-renders the already-generated content in a different visual style without regenerating the prose!).

### 3. Hybrid On-Device + Cloud/Termux Rendering Strategy
- **Default Fast Path (100% On-Device Android):** Renders semantic HTML5 + CSS `@page` + offline KaTeX + inline SVG inside an off-screen Android `WebView` (`WebView.createPrintDocumentAdapter()` routed to a custom `PdfDocument` / `ParcelFileDescriptor` writer), giving instant offline PDF creation with zero server cost.
- **Pro Fidelity Path (Optional Backend / Local Termux Service):** For 2-column IEEE papers, repeating multi-page complex tables, clickable PDF bookmarks/outlines, or heavy LaTeX derivations (where Android `WebView`'s native print adapter has limited CSS Paged Media bookmark/margin-box support — **explicitly flagged as an Android WebView limitation**), route the exact same HTML/LaTeX payload to headless Chromium or `LuaLaTeX` on a lightweight backend or local Termux worker.

---

## Phase 10 — Example Workflows, Libraries, Testing & Developer Guide

### End-to-End Example Workflows (All 10 Prompts)

| # | User Request | Auto-Detected Profile | Selected Style & Modules | Key Pipeline Actions |
| :-: | :--- | :--- | :--- | :--- |
| 1 | *"Make detailed Class 11 Chemistry notes on Thermodynamics."* | `educational` / `ncert_notes` / `chemistry` / `explain` | `textbook_editorial` (or `jarvis_hud_study`) + `chemistry.md` + `explain.md` | KaTeX + `mhchem` formulas, enthalpy SVG diagram, standard values table, worked numericals with SI units. |
| 2 | *"Create a premium physics formula handbook."* | `educational` / `formula_sheet` / `physics` / `state_list` | `jarvis_hud_study` (or `dense_cheat_sheet`) + `physics.md` + `state_list.md` | Multi-column HUD formula cards, SI units & dimensions column, repeating-header constants table. |
| 3 | *"Convert these questions into a five-mark answer PDF."* | `educational` / `qa_book` / auto-subject / `five_mark_exam` | `jarvis_hud_study` + `five_mark_exam.md` | Verbatim question preservation, 5-mark blueprint cards (Definition -> Points -> Equation/Diagram -> Conclusion), QC verifies 100% question count. |
| 4 | *"Create a research-style report about artificial intelligence."* | `academic_research` / `research_paper` / `data_science_statistics` / `research_question` | `academic_formal` (or `scientific_journal`) + `data_science_statistics.md` + `research_question.md` | Abstract, numbered sections, vector benchmark charts, booktabs tables, PDF bookmarks, References. |
| 5 | *"Turn this code tutorial into a professional programming handbook."* | `technical` / `developer_handbook` / `programming` / `programming_question` | `code_developer_docs` + `programming.md` + `programming_question.md` | Prism syntax-highlighted blocks with language badges, runtime output panels, Tip/Warning admonitions, copy-paste-safe code. |
| 6 | *"Make an illustrated biology chapter guide."* | `educational` / `illustrated_edu_guide` / `biology` / `explain` | `biophilic_botanical` + `biology.md` + `explain.md` | Generates clean labelled biological diagrams + comparative tables + italicized taxonomy. |
| 7 | *"Create a modern magazine-style PDF."* | `creative_editorial` / `magazine_layout` / `general_knowledge` / `explain` | `magazine_spread` + `explain.md` | Full-bleed cover opener, expressive serif headlines, 3-column editorial grid, pull quotes, framed hero imagery. |
| 8 | *"Convert this uploaded document into a clean academic PDF."* | `academic_research` / `project_report` / auto-subject / `multi_topic_document` | `academic_formal` + `multi_topic_document.md` | OCR/Parser extracts all source text/tables/equations; `VERBATIM_PRESERVE` lock prevents content dropping; academic booktabs reformatting. |
| 9 | *"Make a question bank containing 100 MCQs."* | `educational` / `mcq_collection` / auto-subject / `mcq_collection` | `exam_paper_official` + `mcq_collection.md` | Atomic `break-inside: avoid` per MCQ (1..100), compact trailing 100-item Answer Key grid on final page, QC verifies exact count = 100. |
| 10 | *"Create a professional business proposal."* | `professional_business` / `business_proposal` / `business` / `project_question` | `corporate_professional` + `business.md` + `project_question.md` | Executive summary, KPI cards, scope & timeline roadmap, right-aligned pricing ledger (with clean placeholders for unprovided figures), sign-off block. |

### Rendering Libraries, Dependencies & Capabilities Matrix

| Component | Android On-Device Option | High-Fidelity Backend / Termux Option | Capabilities & Limitations |
| :--- | :--- | :--- | :--- |
| **HTML -> PDF Renderer** | Android `WebView` + Custom `PrintDocumentAdapter` | Headless Chromium (Playwright / Puppeteer) or WeasyPrint | **WebView:** Zero server cost, offline, supports CSS Grid/Flex/KaTeX/SVG; *limitation:* no native PDF bookmark outline generation and limited `@page` margin-box counters. **Chromium/WeasyPrint:** Full `@page` counters, bookmarks, crisp repeating `<thead>`. |
| **Math Engine** | Offline `KaTeX` + `mhchem` (JS/CSS in `assets/pdf_runtime/`) | `KaTeX` (HTML) or `LuaLaTeX` (`texlive-luatex`, `amsmath`, `mhchem`) | Instant sub-50ms rendering in WebView; `LuaLaTeX` recommended for PhD theses & dense multi-page proofs. |
| **Code Highlighting** | Offline `Prism.js` or `Highlight.js` | Same | 50+ languages, zero network dependency. |
| **Diagrams & Charts** | Inline SVG + `Mermaid.js` + `Chart.js` (Canvas->PNG) | Same + Python `matplotlib` / `seaborn` | Vector sharpness at any zoom level. |
| **PDF Inspection & QC** | `com.tom-roush:pdfbox-android` | `pypdf`, `pdfplumber`, `pypdfium2` | Extracts text layer, page count, fonts, metadata, and detects blank pages / raw LaTeX leaks. |
| **OCR / Upload Parsing** | Google ML Kit Text Recognition + `pdfbox-android` | Gemini Multimodal API + `pdfplumber` | Preserves tables, equations, and multi-column reading order. |
| **Experimental / Future** | `Typst` (Rust CLI compiled for `android/arm64` in Termux) | `Typst` server binary | *Experimental:* Blazingly fast (<100ms) native math + multi-page layout engine; ideal future Tier-2 upgrade. |

### Testing & Acceptance Criteria

The package includes `tests/acceptance_test_suite.json` with **12 structured test cases** (`TC-01` through `TC-10` covering all 10 example prompts, plus `TC-11-EDGE-MULTILINGUAL` for Hindi/Kannada Unicode ligatures and `TC-12-EDGE-SENSITIVE` for medical informational disclaimers). A build passes acceptance only when:
1. **Routing Accuracy:** 100% of test prompts route to the expected family, subject, question blueprint, and top-3 visual style set.
2. **Lazy-Load Budget:** Peak prompt-loading memory/context overhead remains `< 40 KB` for routing (`index.json`) + `< 12 KB` for assembled prompt modules per request.
3. **Zero Omission:** 100% of input questions/sections appear in the rendered PDF text layer (`renderedItemsCount == expectedItemsCount`).
4. **Visual & Math Integrity:** 0 raw LaTeX leaks, 0 tofu/replacement glyphs, 0 blank trailing pages, 0 horizontal overflows, and verified WCAG >= 4.5:1 contrast.
5. **Safety Compliance:** 100% of sensitive-domain test cases display the informational disclaimer and make zero false certification claims.

### Developer Implementation Guide (5-Step Rollout)

1. **Bundle Assets:** Copy `catalog/` and `prompts/` from `jarvis_pdf_style_intelligence_package.zip` into `app/src/main/assets/pdf_styles/`.
2. **Wire Router:** Add `PdfStyleRouter.kt` and `PdfPipelineContract.kt` to your Kotlin project; unit-test `PdfStyleRouter.rankStyles()` against `tests/acceptance_test_suite.json`.
3. **Connect Intent Extraction:** Add a lightweight Gemini Function Calling / JSON schema step in your Chatbox PDF handler that populates `PdfStyleRouter.PdfRequestProfile`.
4. **Wire Off-Screen WebView Renderer + QC:** Bundle offline `KaTeX`, `Prism.js`, and `Noto` fonts in `assets/pdf_runtime/`; render via off-screen `WebView` -> `PdfDocument` (or optional Chromium endpoint for Pro mode), then validate with `pdfbox-android`.
5. **Connect Chatbox UI:** Add the `Auto / Recommend / Manual` pill toggle, pipe `InlineActivityEvent` into `InlineActivityView`, and wire the **Change Style** re-render button on the delivered PDF card.

---

## Final Completeness & Referential Integrity Audit

Verified programmatically by `audit_and_package.py` across the entire deliverable package:

| Audit Dimension | Expected | Verified Actual | Status |
| :--- | :---: | :---: | :---: |
| Phase 1 — Document Taxonomy Families | 7 | **7** | PASS |
| Phase 1 — Document Types Catalogued | Comprehensive | **131** | PASS |
| Phase 2 — Distinct Visual Design Styles | Comprehensive | **60** | PASS |
| Phase 3 — Subject-Aware Layout Profiles | 12+ | **18** | PASS |
| Phase 4 — Question-Type Blueprints | 26 | **26** | PASS |
| Phase 5 — Individual Reusable Prompt Files | 1 per style + subject + question + assembler | **105** (`60 + 18 + 26 + 1`) | PASS |
| Phase 5 — All 9 Required Placeholders in Every Style Prompt | 100% | **100% (60/60)** | PASS |
| Phase 6 — Lightweight Lazy-Load Index (`catalog/index.json`) | Single small file | **34.65 KB** | PASS |
| Referential Integrity (Taxonomy / Subjects / Matrix -> Styles) | 0 broken IDs | **0 broken IDs** | PASS |
| JSON Schema Validity (All 7 JSON files) | 100% valid | **7/7 valid** | PASS |
| Phase 7–10 — QC, Multi-Model, Android Kotlin Integration & Tests | Complete | **Included (`PdfStyleRouter.kt`, `PdfPipelineContract.kt`, 12 tests)** | PASS |

**Explicitly Flagged Limitations / Experimental Areas:**
- Android's built-in `WebView` print adapter does not natively generate clickable PDF outline bookmarks or full CSS `@page` margin-box counters; use the Tier-2 headless Chromium / WeasyPrint / LuaLaTeX route when full publication bookmarks and running page-number margins are required.
- `Typst` on `android/arm64` Termux is marked **experimental** as a future ultra-fast local math/layout backend.
