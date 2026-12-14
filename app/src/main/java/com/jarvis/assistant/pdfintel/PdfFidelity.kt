package com.jarvis.assistant.pdfintel

/** How faithfully the PDF must follow the user's source. The mode is chosen once, shown to the user, and never changed silently. */
enum class PdfFidelity(val label: String, val directive: String) {
    VERBATIM(
        "Verbatim conversion",
        "VERBATIM_PRESERVE: reproduce every word, number, equation, table, reference, question and section order of [CONTENT] exactly. " +
            "Do not summarise, merge, reorder, paraphrase, correct or drop anything. Only layout may change.",
    ),
    LIGHTLY_REFORMATTED(
        "Lightly reformatted",
        "LIGHT_REFORMAT: keep all content and meaning of [CONTENT]. You may fix obvious typography, spacing and heading levels and group " +
            "lines into lists or tables, but never remove, shorten or reword any fact, number, equation or question.",
    ),
    SUMMARIZED(
        "Summarized document",
        "SUMMARIZE: the user asked for a summary. Condense [CONTENT] faithfully, keep every key figure, equation and definition, " +
            "and never introduce facts that are not in the source.",
    ),
    NEW_DOCUMENT(
        "Newly generated document",
        "STRUCTURED_SYNTHESIS: write a new document from the request. Do not invent citations, statistics, quotations or credentials.",
    ),
}

/** Fidelity mode plus whether the user stated it or the app defaulted it (the UI shows defaulted modes so they can be changed). */
data class PdfFidelityChoice(val mode: PdfFidelity, val explicit: Boolean)
