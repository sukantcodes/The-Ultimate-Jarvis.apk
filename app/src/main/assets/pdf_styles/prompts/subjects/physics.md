# JARVIS Subject-Aware Layout Module — Physics (Classical, Modern & Applied) (`physics`)

## Metadata
- **Subject ID**: `physics`
- **Subject Name**: Physics (Classical, Modern & Applied)
- **Recommended Visual Styles**: `textbook_editorial`, `jarvis_hud_study`, `technical_blueprint`, `academic_formal`, `dense_cheat_sheet`

## Reusable Subject Generation Prompt Module

```text
SUBJECT MODULE: Physics (Classical, Modern & Applied) (`[SUBJECT]` = `physics`)
TOPIC: [TOPIC]

REQUIRED DOCUMENT STRUCTURE:
1. Physical Principle / Law Statement
2. Vector & Mathematical Formulation with Variable Definitions
3. Step-by-Step Mathematical Derivation
4. Free-Body / Ray / Circuit / Field Diagram
5. Graphical Relationships (v-t, P-V, I-V, E-r curves)
6. SI Units, Dimensions & Limiting/Special Cases
7. Worked Numerical Problems (Given -> Formula -> Substitution -> Answer + Units)
8. Conceptual & Numerical Practice Set

TYPOGRAPHY & NOTATION RULES:
- Crisp sans or scholarly serif with LaTeX/KaTeX vector arrows (`\vec{F}`), Greek symbols, dimensional brackets (`[MLT^{-2}]`), and upright SI units.

DIAGRAM & ILLUSTRATION REQUIREMENTS:
- Accurate vector Free-Body Diagrams (FBDs), ray optics diagrams with arrows, circuit schematics, wave superposition plots, and coordinate graphs with labeled axes.

TABLE & CHART REQUIREMENTS:
- Physical constants table, SI units & dimensional formulas matrix, analogous quantities tables (linear vs rotational), and experimental observation tables.

CONTENT HIERARCHY & FLOW:
- Law -> Mathematical Statement -> Diagram -> Derivation -> Special Cases -> Numericals.

PAGE LAYOUT RECOMMENDATIONS:
- Clean single-column derivations (never break an equation step mid-line) with right-aligned equation numbers `(1)`, `(2)` and boxed final results.

ADAPTATION RULE:
- Apply this subject architecture cleanly inside `[SELECTED_STYLE]`. Never force an incompatible template (e.g., omit empty code blocks in Literature or omit narrative padding in Formula Sheets).
```
