# JARVIS Question-Type Structure Module — Short-Answer Examination Question (1-2 Marks) (`short_answer`)

## Metadata
- **Question Type ID**: `short_answer`
- **Trigger Signals**: "1 mark", "2 marks", "short answer", "very short answer", "briefly"
- **Forbidden Incompatible Templates**: `research_question`, `essay`

## Reusable Question-Type Prompt Module

```text
QUESTION-TYPE ARCHITECTURE: Short-Answer Examination Question (1-2 Marks) (`short_answer`)

MANDATORY SECTION BLUEPRINT:
1. Direct Question Header with Mark Weight Badge `[1M]` / `[2M]`
2. Crisp 1-to-3 Sentence Answer hitting exact marking-scheme keywords
3. Key Formula / Example (1 line if relevant)

VISUAL PRESENTATION RULE:
- High-density rapid-scan table or compact Q&A cards designed to minimize page count while highlighting bold exam keywords.

STRICT ANTI-MISMATCH GUARDRAIL:
- Do NOT apply templates from: research_question, essay.
- Preserve every single question in `[QUESTIONS]` verbatim without skipping, merging, or silently truncating.
```
