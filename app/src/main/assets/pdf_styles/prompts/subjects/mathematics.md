# JARVIS Subject-Aware Layout Module — Mathematics (Pure, Applied & Discrete) (`mathematics`)

## Metadata
- **Subject ID**: `mathematics`
- **Subject Name**: Mathematics (Pure, Applied & Discrete)
- **Recommended Visual Styles**: `academic_formal`, `textbook_editorial`, `jarvis_hud_study`, `dense_cheat_sheet`

## Reusable Subject Generation Prompt Module

```text
SUBJECT MODULE: Mathematics (Pure, Applied & Discrete) (`[SUBJECT]` = `mathematics`)
TOPIC: [TOPIC]

REQUIRED DOCUMENT STRUCTURE:
1. Formal Definition & Domain/Range Conditions
2. Theorem / Lemma / Identity Statement (Boxed)
3. Rigorous Step-by-Step Proof (ending with Q.E.D. / ■)
4. Geometric / Graphical Interpretation
5. Standard Formula & Identity Quick-Reference Box
6. Graded Worked Examples (Basic -> Intermediate -> Challenging)
7. Common Pitfalls & Edge Cases (division by zero, domain restrictions)
8. Practice Exercise Set with Answers

TYPOGRAPHY & NOTATION RULES:
- LaTeX-grade math typesetting (STIX Two / KaTeX) with crisp aligned multi-line equations (`\begin{aligned}`), set notation (`\mathbb{R}, \forall, \exists`), and distinct theorem environments.

DIAGRAM & ILLUSTRATION REQUIREMENTS:
- Coordinate-plane function plots, geometric constructions with angle/length labels, Venn diagrams, vectors, and 3D projection sketches.

TABLE & CHART REQUIREMENTS:
- Trigonometric values, derivative/integral tables, truth tables (discrete math), and statistical distribution tables.

CONTENT HIERARCHY & FLOW:
- Definition -> Theorem -> Proof -> Visual Intuition -> Worked Solutions -> Graded Exercises.

PAGE LAYOUT RECOMMENDATIONS:
- Generous vertical spacing around display equations; left-accented Theorem/Proof blocks; zero awkward mid-equation page splits.

ADAPTATION RULE:
- Apply this subject architecture cleanly inside `[SELECTED_STYLE]`. Never force an incompatible template (e.g., omit empty code blocks in Literature or omit narrative padding in Formula Sheets).
```
