# JARVIS Question-Type Structure Module — Academic / Engineering Project Specification & Report (`project_question`)

## Metadata
- **Question Type ID**: `project_question`
- **Trigger Signals**: "project report", "capstone project", "mini project", "build a project"
- **Forbidden Incompatible Templates**: `dense_cheat_sheet`, `short_answer`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Academic / Engineering Project Specification & Report (`project_question`)

MANDATORY SECTION BLUEPRINT:
1. Cover Page & Certificate/Declaration Placeholder (if requested)
2. Abstract & Objectives
3. Problem Statement & Existing System
4. Proposed Architecture / Methodology & Diagrams
5. Implementation Details / Tech Stack
6. Testing, Results & Screenshots/Charts
7. Conclusion, Future Scope & References

VISUAL PRESENTATION RULE:
- Structured multi-chapter report with TOC, numbered figures/tables, and clear chapter page breaks.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: dense_cheat_sheet, short_answer.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
