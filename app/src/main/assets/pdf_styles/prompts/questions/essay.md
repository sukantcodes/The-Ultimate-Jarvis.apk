# JARVIS Question-Type Structure Module — Structured Academic / Argumentative Essay (`essay`)

## Metadata
- **Question Type ID**: `essay`
- **Trigger Signals**: "write an essay", "essay on", "argumentative essay", "reflective essay"
- **Forbidden Incompatible Templates**: `dense_cheat_sheet`, `jarvis_hud_study`, `mcq_collection`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Structured Academic / Argumentative Essay (`essay`)

MANDATORY SECTION BLUEPRINT:
1. Engaging Opening & Clear Thesis Statement
2. Cohesive Body Paragraphs (Topic Sentence -> Evidence -> Analysis)
3. Counter-Argument & Rebuttal (for argumentative essays)
4. Synthesizing Conclusion

VISUAL PRESENTATION RULE:
- Flowing literary/editorial serif prose with generous margins, subtle drop cap or clean title block, and ZERO forced bullet lists.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: dense_cheat_sheet, jarvis_hud_study, mcq_collection.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
