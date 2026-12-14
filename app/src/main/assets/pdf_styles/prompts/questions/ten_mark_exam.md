# JARVIS Question-Type Structure Module — Ten-Mark Examination Answer (University / Mains Standard) (`ten_mark_exam`)

## Metadata
- **Question Type ID**: `ten_mark_exam`
- **Trigger Signals**: "10 mark", "ten mark", "10-mark", "ten-mark", "15 mark"
- **Forbidden Incompatible Templates**: `short_answer`, `mcq_collection`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Ten-Mark Examination Answer (University / Mains Standard) (`ten_mark_exam`)

MANDATORY SECTION BLUEPRINT:
1. Contextual Introduction & Thesis (1.5 Marks)
2. Multi-Dimensional Structured Analysis (4-5 Thematic Subsections, 5 Marks)
3. Diagram / Flowchart / Data Table / Equation Proof (2 Marks)
4. Critical Evaluation / Counter-Arguments / Applications (1 Mark)
5. Forward-Looking Conclusion (0.5 Mark)

VISUAL PRESENTATION RULE:
- Formal multi-section structured layout with bold sub-headings, visual anchor diagram/table, and crisp exam-ready conclusion.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: short_answer, mcq_collection.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
