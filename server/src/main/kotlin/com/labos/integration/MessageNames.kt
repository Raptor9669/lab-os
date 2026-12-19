package com.labos.integration

/** How the lab is named in a text message, where a template variable holds at most 30 characters. */
object MessageNames {
    const val MAX_LENGTH = 30
    private val LEGAL_FORM = Regex("""[\s,]+(private limited|pvt\.? ?ltd\.?|limited|ltd\.?|llp)$""", RegexOption.IGNORE_CASE)
    private const val ELLIPSIS = "…"

    /**
     * The lab's [legalName] for an [OutboundMessage]: without its legal form ("Private Limited",
     * "Pvt. Ltd.", "LLP"), and cut at a word with an ellipsis if it is still too long.
     */
    fun labName(legalName: String): String = fit(legalName.trim().replace(LEGAL_FORM, "").ifBlank { legalName.trim() })

    /** Any other name for an [OutboundMessage], such as a site's: trimmed, and cut at a word with an ellipsis if too long. */
    fun fit(raw: String): String {
        val name = raw.trim()
        if (name.length <= MAX_LENGTH) return name
        val cut = name.take(MAX_LENGTH - ELLIPSIS.length)
        val atWord = cut.substringBeforeLast(' ').takeIf { ' ' in cut && it.isNotBlank() } ?: cut
        return atWord.trimEnd(',', ' ') + ELLIPSIS
    }
}
