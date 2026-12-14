# JARVIS Question-Type Structure Module — Long-Answer Descriptive Question (6-8 Marks) (`long_answer`)

## Metadata
- **Question Type ID**: `long_answer`
- **Trigger Signals**: "long answer", "detailed answer", "explain thoroughly", "6 marks", "8 marks"
- **Forbidden Incompatible Templates**: `flashcard_grid_printable`, `mcq_collection`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Long-Answer Descriptive Question (6-8 Marks) (`long_answer`)

MANDATORY SECTION BLUEPRINT:
1. Clear Introduction & Formal Definition
2. 3-5 Logically Ordered Sub-Headings
3. Relevant Equations, Diagrams, or Tables
4. Applications / Real-World Relevance
5. Concise Concluding Synthesis

VISUAL PRESENTATION RULE:
- Well-paced structured sections with bold subheaders, clear visual anchors, and crisp spacing.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: flashcard_grid_printable, mcq_collection.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
