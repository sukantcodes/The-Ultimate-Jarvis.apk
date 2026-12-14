# JARVIS Question-Type Structure Module — Multi-Chapter Question Compilation (`multi_chapter_questions`)

## Metadata
- **Question Type ID**: `multi_chapter_questions`
- **Trigger Signals**: "questions from chapters", "chapter 1 to", "unit 1 and unit 2", "all chapters"
- **Forbidden Incompatible Templates**: `certificate_ceremonial`, `scientific_poster_grid`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Multi-Chapter Question Compilation (`multi_chapter_questions`)

MANDATORY SECTION BLUEPRINT:
1. Master Table of Contents by Chapter & Mark Weightage
2. Distinct Chapter Divider Banners (Reset or Continuous Numbering clearly labeled)
3. Within Each Chapter: Grouped by Question Type / Mark Weight (1M -> 2M -> 3M -> 5M)
4. Consolidated Formula/Answer Reference Appendix

VISUAL PRESENTATION RULE:
- Color-coded or clearly tabbed chapter dividers with running headers showing the active chapter name.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: certificate_ceremonial, scientific_poster_grid.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
