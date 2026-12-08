---
name: document-craft-ooxml-pdf
description: Author executive-grade PDF, DOCX, XLSX, and PPTX documents with real styling, tables, formulas, charts, headers/footers, and structural validation.
category: DOCUMENT_OOXML
version: 1.0.0
license: Apache-2.0
attribution: Synthesized from Anthropic document skills (Apache-2.0) and appautomaton/document-SKILLs (MIT).
---

# Professional PDF & OOXML Document Craft (DOCX / XLSX / PPTX / PDF)

## 1. PDF Generation Standards
- Always make PDFs with `create_document`. The app draws all design; never write HTML, CSS or a PDF script.
- Start with `design:` (heritage, academic, elegant, executive, vibrant, modern, corporate, royal, noir, magazine, minimal, aurora, blueprint, nature, voyage, coral), chosen by subject or the user's wish. Vary it between files.
- Cover lines before the first `##`: `badge:`, `# Title`, `> subtitle`, one picture, `strip:`, `motto: quote | source`, `[DETAILS Heading]` with `Label: value` lines.
- Body: `##` sections, paragraphs with `**bold**` and `[links](url)`, bullets, tables, `> **Box title** text`, `[CHART Title]`, `[PHOTOS heading]`, `[CUTOUTS heading]`, `[FINALE heading]` followed by `![Title | line](image: words)` lines, `[PAGEBREAK]`.
- Contents page and page numbers are automatic. Use `cover: off` for letters, resumes and one-page notes.
- Real content only: no invented names, figures, quotations or sources. Label AI illustrations as illustrations.

## 2. Word Documents (DOCX)
- Include complete OOXML package parts: `[Content_Types].xml`, `_rels/.rels`, `word/document.xml`, `word/styles.xml`, `word/numbering.xml`, optional `word/header1.xml`, `word/footer1.xml` (with dynamic `PAGE` / `NUMPAGES` fields), and embedded images in `word/media/`.
- Support structured Markdown/JSON input mapping to Heading 1-3 styles, bold/italic runs, bulleted/numbered lists, callout blocks, page breaks, and styled Word tables (`w:tbl`, explicit grid column widths, cell borders & shaded headers).

## 3. Spreadsheets (XLSX)
- Build real Excel workbooks with `xl/sharedStrings.xml`, `xl/styles.xml` (explicit currency, percentage, integer, decimal, date, bold header, total row double-bottom border), `xl/worksheets/sheet*.xml`, frozen header rows (`<pane ySplit="1" state="frozen"/>`), auto-filters (`<autoFilter>`), and column auto-widths.
- Always embed **live Excel formulas** (`<f>SUM(C2:C10)</f>`) alongside cached evaluated `<v>` values for totals, averages, ratios, and lookups—never hardcode calculated totals as dead static numbers!
- Add conditional formatting rules and real `xl/charts/chart1.xml` drawings when financial/metric trends are requested.

## 4. Presentations (PPTX)
- Use `create_presentation` (or `create_document` with a `.pptx` path) and write ONLY the real slide text; the app chooses/rotates layout architecture, palette, 3D visuals, transitions, and staggered animations.
- Optional top lines: `design: auto` (or family/style like `luxury`, `glass`, `neon`, `editorial`, `isometric`, `aurora`, `swiss`, `retro`, `nature`, `tech`, `academic`, `indian heritage`), `motion: calm|cinematic|dynamic|minimal|no animation`, `palette: blue and gold` (unknown values fall back safely). Separate slides with `---`; first line of each slide is its title.
- Layouts: `value | label` number cards, `year | event` timeline, markdown table, `> quote/takeaway`, pictures `![caption](image: words)`, tags `[AGENDA] [SECTION] [COMPARE] [CHART name] [STEPS] [QUOTE] [FULL] [3D globe|cubes|rings|spheres|ribbons|particles|podiums]`, `Notes:` for speaker notes. Never invent figures or filler text.
- The rules below apply only when hand-building a deck some other way.
- Design widescreen `16:9` (`12192000 x 6858000` EMU) slides using cohesive color theme (`a:clrScheme`), title/section/two-column/metric-grid/chart-table visual variety (never repeat identical dense bullet dumps on every slide), speaker notes (`ppt/notesSlides/`), clean shapes, and capped text density (max 5 concise bullets per card, <=15 words each).
- After creating any binary document, validate ZIP integrity, XML well-formedness, and round-trip text extraction before reporting completion.
