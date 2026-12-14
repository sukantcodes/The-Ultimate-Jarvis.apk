# JARVIS Question-Type Structure Module — Multiple-Choice Questions (MCQs) & Question Bank (`mcq_collection`)

## Metadata
- **Question Type ID**: `mcq_collection`
- **Trigger Signals**: "mcq", "multiple choice", "objective questions", "100 mcqs", "quiz"
- **Forbidden Incompatible Templates**: `essay`, `luxury_editorial`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Multiple-Choice Questions (MCQs) & Question Bank (`mcq_collection`)

MANDATORY SECTION BLUEPRINT:
1. Compact Section / Difficulty Header
2. Cleanly Numbered Questions with Aligned Options (A, B, C, D)
3. Strict Option-Keep-Together Rule (`break-inside: avoid` per question block)
4. Trailing Answer Key Grid (Compact Multi-Column Table on Final Page)
5. Optional Concise Explanations Section

VISUAL PRESENTATION RULE:
- Balanced 2-column or clean single-column question flow; never split a question from its options across a page break; compact trailing answer grid.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: essay, luxury_editorial.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
