# JARVIS Question-Type Structure Module — Research Inquiry & Analytical Investigation (`research_question`)

## Metadata
- **Question Type ID**: `research_question`
- **Trigger Signals**: "research report on", "investigate", "literature analysis", "empirical study"
- **Forbidden Incompatible Templates**: `flashcard_grid_printable`, `childrens_illustrated`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Research Inquiry & Analytical Investigation (`research_question`)

MANDATORY SECTION BLUEPRINT:
1. Abstract / Executive Summary
2. Research Question & Hypotheses
3. Background & Literature Context
4. Methodology / Analytical Framework
5. Findings, Data Visualizations & Discussion
6. Limitations & Future Work
7. Formatted References

VISUAL PRESENTATION RULE:
- Academic formal or scientific journal layout with numbered sections, figures, tables, and formal citations.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: flashcard_grid_printable, childrens_illustrated.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
