# JARVIS Question-Type Structure Module — Five-Mark Examination Answer (Board / University Standard) (`five_mark_exam`)

## Metadata
- **Question Type ID**: `five_mark_exam`
- **Trigger Signals**: "5 mark", "five mark", "5-mark", "five-mark"
- **Forbidden Incompatible Templates**: `mcq_collection`, `research_question`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Five-Mark Examination Answer (Board / University Standard) (`five_mark_exam`)

MANDATORY SECTION BLUEPRINT:
1. Clear Definition / Opening Statement (1 Mark)
2. Organized Explanation in 3-4 Numbered/Bulleted Key Points (2 Marks)
3. Relevant Equation, Derivation Step, or Labelled Diagram (1-1.5 Marks)
4. Concise Conclusion / Application (0.5 Mark)

VISUAL PRESENTATION RULE:
- Color-coded `[5 MARKS]` answer card calibrated strictly to exam-writing length—complete enough for full marks, compact enough to memorize and write in 7-8 minutes.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: mcq_collection, research_question.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
