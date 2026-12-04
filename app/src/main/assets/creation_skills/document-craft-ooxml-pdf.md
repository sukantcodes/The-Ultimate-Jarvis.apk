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
- Never dump raw unformatted lines into an edge-clipped PDF. Always establish consistent page margins (`>= 54pt`), typography scale (Title `20-24pt`, H1 `15pt`, H2 `12.5pt`, Body `10.5pt` with `1.4x` line leading), accent header rules, running page header & footer (`Page X of Y`), and automatic page-break pagination with table header repeat when overflowing!
- Wrap long paragraphs using true font metric width estimation and escape non-Latin-1 glyphs cleanly without corrupting streams.
- Render crisp structured tables (header shading, alternating zebra rows, cell padding, right-aligned numeric columns) and vector data charts (bar/line charts with axis labels) when presenting quantitative data.

## 2. Word Documents (DOCX)
- Include complete OOXML package parts: `[Content_Types].xml`, `_rels/.rels`, `word/document.xml`, `word/styles.xml`, `word/numbering.xml`, optional `word/header1.xml`, `word/footer1.xml` (with dynamic `PAGE` / `NUMPAGES` fields), and embedded images in `word/media/`.
- Support structured Markdown/JSON input mapping to Heading 1-3 styles, bold/italic runs, bulleted/numbered lists, callout blocks, page breaks, and styled Word tables (`w:tbl`, explicit grid column widths, cell borders & shaded headers).

## 3. Spreadsheets (XLSX)
- Build real Excel workbooks with `xl/sharedStrings.xml`, `xl/styles.xml` (explicit currency, percentage, integer, decimal, date, bold header, total row double-bottom border), `xl/worksheets/sheet*.xml`, frozen header rows (`<pane ySplit="1" state="frozen"/>`), auto-filters (`<autoFilter>`), and column auto-widths.
- Always embed **live Excel formulas** (`<f>SUM(C2:C10)</f>`) alongside cached evaluated `<v>` values for totals, averages, ratios, and lookups—never hardcode calculated totals as dead static numbers!
- Add conditional formatting rules and real `xl/charts/chart1.xml` drawings when financial/metric trends are requested.

## 4. Presentations (PPTX)
- Design widescreen `16:9` (`12192000 x 6858000` EMU) slides using cohesive color theme (`a:clrScheme`), title/section/two-column/metric-grid/chart-table visual variety (never repeat identical dense bullet dumps on every slide), speaker notes (`ppt/notesSlides/`), clean shapes, and capped text density (max 5 concise bullets per card, <=15 words each).
- After creating any binary document, validate ZIP integrity, XML well-formedness, and round-trip text extraction before reporting completion.
