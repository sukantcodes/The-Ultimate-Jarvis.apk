# JARVIS Subject-Aware Layout Module — Biology & Life Sciences (`biology`)

## Metadata
- **Subject ID**: `biology`
- **Subject Name**: Biology & Life Sciences
- **Recommended Visual Styles**: `biophilic_botanical`, `textbook_editorial`, `diagram_first`, `flat_illustration`

## Reusable Subject Generation Prompt Module

```text
SUBJECT MODULE: Biology & Life Sciences (`[SUBJECT]` = `biology`)
TOPIC: [TOPIC]

REQUIRED DOCUMENT STRUCTURE:
1. Overview & Biological Significance
2. Key Terminology & Taxonomic Classification
3. Labelled Anatomical / Cellular / Molecular Diagram
4. Step-by-Step Physiological / Biochemical Process Flow
5. Comparative Differentiation Tables (e.g., Mitosis vs Meiosis, C3 vs C4)
6. Real-World / Clinical / Ecological Relevance
7. Memory Mnemonics & Diagram-Based Questions

TYPOGRAPHY & NOTATION RULES:
- Clean legible sans-serif body with italicized binomial nomenclature (*Homo sapiens*), bold key biological terms, and clean numbered stage lists.

DIAGRAM & ILLUSTRATION REQUIREMENTS:
- High-clarity labelled anatomical, cellular, ecological cycle, and pathway flowcharts with clear pointer lines and zero overlapping labels.

TABLE & CHART REQUIREMENTS:
- Taxonomic classification hierarchies, structural-vs-functional comparison tables, hormone/enzyme source-action-deficiency matrices.

CONTENT HIERARCHY & FLOW:
- System/Organism -> Structure (Diagram) -> Mechanism/Process -> Comparisons -> Applied Questions.

PAGE LAYOUT RECOMMENDATIONS:
- Diagram-forward layout pairing large crisp illustrations with concise numbered step walkthroughs and side-by-side comparison tables.

ADAPTATION RULE:
- Apply this subject architecture cleanly inside `[SELECTED_STYLE]`. Never force an incompatible template (e.g., omit empty code blocks in Literature or omit narrative padding in Formula Sheets).
```
