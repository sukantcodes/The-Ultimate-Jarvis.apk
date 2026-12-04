---
name: opendocument-craft
description: Create and validate OASIS OpenDocument ODT, ODS, ODP, and ODG files with compliant packaging, XML schemas, styles, formulas, and shapes.
category: DOCUMENT_ODF
version: 1.0.0
license: MIT
attribution: Synthesized from leiverkus/open-document-skills (MIT).
---

# OpenDocument Standards (ODT / ODS / ODP / ODG)

## 1. Strict ODF Container Rules
- Every OpenDocument archive (`.odt`, `.ods`, `.odp`, `.odg`) MUST store the `mimetype` ZIP entry **first** (`ZipEntry.STORED`, uncompressed, no trailing newline) with the exact OASIS MIME string:
  - `.odt`: `application/vnd.oasis.opendocument.text`
  - `.ods`: `application/vnd.oasis.opendocument.spreadsheet`
  - `.odp`: `application/vnd.oasis.opendocument.presentation`
  - `.odg`: `application/vnd.oasis.opendocument.graphics`
- Include `META-INF/manifest.xml` declaring `/` and `content.xml`, `styles.xml`, `meta.xml` with valid `manifest:media-type` and XML namespace `urn:oasis:names:tc:opendocument:xmlns:manifest:1.0`.

## 2. Content & Format Specifics
- **ODT (`office:text`)**: Use `<text:h text:outline-level="...">`, `<text:p>`, `<text:list>`, and `<table:table>` with automatic styles in `<office:automatic-styles>` + named heading/body styles in `styles.xml`.
- **ODS (`office:spreadsheet`)**: Include `office:value-type` (`float`, `currency`, `percentage`, `string`, `date`), numeric `office:value`, and valid OpenFormula expressions (`table:formula="of:=SUM([.B2:.B10])"`).
- **ODP (`office:presentation`)**: Organize slides as `<draw:page draw:name="Slide1" draw:master-page-name="Default">` containing positioned `<draw:frame>` + `<draw:text-box>` elements in `cm`/`pt`, plus optional `<presentation:notes>`.
- **ODG (`office:drawing`)**: Render scalable vector shapes (`<draw:rect>`, `<draw:ellipse>`, `<draw:line>`, `<draw:connector>`, `<draw:custom-shape>`) with stroke/fill styles (`draw:stroke`, `svg:stroke-color`, `draw:fill-color`).

## 3. Verification
- Verify ZIP entry ordering (`mimetype` first & stored), XML parseability of `content.xml` / `styles.xml` / `META-INF/manifest.xml`, and non-empty round-trip text extraction.
