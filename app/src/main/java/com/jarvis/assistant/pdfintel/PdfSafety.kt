package com.jarvis.assistant.pdfintel

/** Sensitive-domain handling: informational-use disclaimers and the list of things a generated PDF must never fabricate. */
object PdfSafety {
    val SENSITIVE_SUBJECTS = setOf("law_civics", "medicine_healthcare")

    const val NEVER_FABRICATE =
        "NEVER draw or invent government emblems, official seals, licence or registration numbers, professional signatures, " +
            "institutional approvals or certification stamps. Do not present the document as official, certified or issued by any authority. " +
            "Leave clearly marked blank placeholders (for example \"[Signature]\") where the user must add real ones."

    fun isSensitive(docType: PdfDocType?, subjectId: String?): Boolean =
        docType?.sensitive == true || subjectId in SENSITIVE_SUBJECTS

    /** The disclaimer text, or null when the document is not sensitive. */
    fun disclaimer(docType: PdfDocType?, subjectId: String?): String? {
        if (!isSensitive(docType, subjectId)) return null
        val key = (docType?.id.orEmpty() + " " + subjectId.orEmpty()).lowercase()
        return when {
            subjectId == "medicine_healthcare" || "medical" in key || "healthcare" in key ->
                "INFORMATIONAL NOTICE: This document is for education and general information only. It is not medical advice, a diagnosis or an official healthcare publication. Consult a qualified medical professional."
            subjectId == "law_civics" || "legal" in key || "government" in key || "policy" in key ->
                "INFORMATIONAL NOTICE: This is an unofficial informational document prepared with JARVIS. It is not legal advice and is not an official government, judicial or institutional document or certification."
            "financial" in key ->
                "INFORMATIONAL NOTICE: This document is for general financial education only. It is not investment, tax or financial advice. Consult a licensed professional before making decisions."
            else ->
                "INFORMATIONAL NOTICE: This document is for information and planning only. It does not replace certified professional, safety or regulatory guidance and is not an official or certified document."
        }
    }

    /** Words that must appear in a rendered PDF when [disclaimer] was required; used by the quality validator. */
    const val DISCLAIMER_MARKER = "INFORMATIONAL NOTICE"
}
