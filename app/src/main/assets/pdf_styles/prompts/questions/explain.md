# JARVIS Question-Type Structure Module — Explain / Elaborate Question (`explain`)

## Metadata
- **Question Type ID**: `explain`
- **Trigger Signals**: "explain", "describe in detail", "elaborate on", "discuss"
- **Forbidden Incompatible Templates**: `mcq_collection`, `flashcard_grid_printable`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Explain / Elaborate Question (`explain`)

MANDATORY SECTION BLUEPRINT:
1. Clear Introductory Thesis / Core Concept
2. Structured Sub-Sections (Mechanism / Causes / Working)
3. Supporting Diagram, Equation, or Example
4. Key Takeaways / Concluding Summary

VISUAL PRESENTATION RULE:
- Clear H2/H3 progression with visual breaks, bold lead-in terms, and boxed illustrative examples.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: mcq_collection, flashcard_grid_printable.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
