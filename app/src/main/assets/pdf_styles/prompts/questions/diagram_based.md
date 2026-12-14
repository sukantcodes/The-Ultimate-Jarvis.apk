# JARVIS Question-Type Structure Module — Diagram-Based Identification & Analysis Questions (`diagram_based`)

## Metadata
- **Question Type ID**: `diagram_based`
- **Trigger Signals**: "diagram based", "identify parts", "label the diagram", "observe the figure"
- **Forbidden Incompatible Templates**: `essay`, `legal_classic`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Diagram-Based Identification & Analysis Questions (`diagram_based`)

MANDATORY SECTION BLUEPRINT:
1. High-Clarity Numbered/Lettered Vector Diagram (A, B, C, D)
2. Targeted Identification & Functional Questions
3. Clean Label-to-Function Answer Table

VISUAL PRESENTATION RULE:
- Centered framed diagram with crisp callout letters paired immediately with questions and a compact key table.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: essay, legal_classic.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
