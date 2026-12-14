# JARVIS Modular Prompt Assembler Template

JARVIS never loads all style, subject, and question prompts into one LLM call. Instead:
1. Read `catalog/index.json` (lightweight routing index).
2. Run `PdfStyleRouter.resolve(...)` to select:
   - `selected_style_id` -> load `prompts/styles/{selected_style_id}.md`
   - `selected_subject_id` (optional) -> load `prompts/subjects/{selected_subject_id}.md`
   - `selected_question_type_id` (optional) -> load `prompts/questions/{selected_question_type_id}.md`
3. Merge them into the single Generation Request below:

```text
[SYSTEM: JARVIS PDF DOCUMENT ARCHITECT]
Generate a complete, print-ready semantic HTML5 + CSS3 Paged Media (or LaTeX source when math-engine route is active) document ready for deterministic PDF compilation.

=== LAYER 1: VISUAL STYLE SPECIFICATION ===
{{LOAD: prompts/styles/{selected_style_id}.md}}

=== LAYER 2: SUBJECT-AWARE ARCHITECTURE (IF APPLICABLE) ===
{{LOAD: prompts/subjects/{selected_subject_id}.md}}

=== LAYER 3: QUESTION-TYPE BLUEPRINT (IF APPLICABLE) ===
{{LOAD: prompts/questions/{selected_question_type_id}.md}}

=== LAYER 4: DOMAIN SAFETY & FIDELITY OVERRIDES ===
- Sensitive Domain Disclaimer: {{INJECT_IF_SENSITIVE_DOMAIN}}
- Source Fidelity Mode: {{VERBATIM_PRESERVE | STRUCTURED_SYNTHESIS}}
- Watermark Policy: {{NONE | "Created By Jarvis" subtle footer/page watermark if requested}}

=== LAYER 5: RUNTIME PARAMETERS ===
- [DOCUMENT_TITLE]: {{document_title}}
- [SUBJECT]: {{subject}}
- [TOPIC]: {{topic}}
- [TARGET_AUDIENCE]: {{target_audience}}
- [PAGE_SIZE]: {{page_size}}
- [SELECTED_STYLE]: {{selected_style_id}}
- [LANGUAGE]: {{language}}
- [CONTENT]: {{content_payload}}
- [QUESTIONS]: {{questions_payload}}

=== OUTPUT CONTRACT ===
Return structured JSON containing:
1. `metadata` (title, author, subject, keywords, page_size, orientation, bookmarks)
2. `asset_requests` (array of SVG diagrams, Matplotlib/Chart.js charts, or generated illustrations with exact dimensions & captions)
3. `document_html` (complete self-contained HTML5 + `@page` CSS + KaTeX math markup + `<figure>` slots for assets)
4. `self_check_manifest` (total sections, total questions included, equations count, tables count — used by the PDF QC Validator to verify zero silent content omission)
```
