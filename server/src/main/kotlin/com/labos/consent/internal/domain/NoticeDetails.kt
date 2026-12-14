package com.labos.consent.internal.domain

import com.labos.platform.FieldError

/**
 * The lab's own details, which fill a template's placeholders: who the data fiduciary is, and how
 * patients reach it to withdraw consent, exercise their rights or complain (DPDP, plan §4.2).
 * Each value is kept on one line, trimmed, with single spaces. Made only through [of], which checks
 * them, so `copy` is private too.
 */
@ConsistentCopyVisibility
data class NoticeDetails private constructor(
    val fiduciaryName: String,
    val fiduciaryAddress: String,
    val contactEmail: String,
    val contactPhone: String,
) {
    companion object {
        const val MAX_NAME = 200
        const val MAX_ADDRESS = 500
        const val MAX_EMAIL = 254
        const val MAX_PHONE = 20
        private val SPACES = Regex("\\s+")
        private val EMAIL = Regex("""^[^@\s]+@[^@\s]+\.[^@\s]+$""")
        private val PHONE = Regex("^\\+?[0-9][0-9 -]{4,18}[0-9]$")

        /** The details, normalised; [InvalidNoticeDetails] names each field that is blank, too long or malformed. */
        fun of(
            fiduciaryName: String,
            fiduciaryAddress: String,
            contactEmail: String,
            contactPhone: String,
        ): NoticeDetails {
            val details = NoticeDetails(oneLine(fiduciaryName), oneLine(fiduciaryAddress), oneLine(contactEmail), oneLine(contactPhone))
            val errors =
                listOfNotNull(
                    problem("fiduciaryName", details.fiduciaryName, MAX_NAME),
                    problem("fiduciaryAddress", details.fiduciaryAddress, MAX_ADDRESS),
                    problem("contactEmail", details.contactEmail, MAX_EMAIL, EMAIL),
                    problem("contactPhone", details.contactPhone, MAX_PHONE, PHONE),
                )
            if (errors.isNotEmpty()) throw InvalidNoticeDetails(errors)
            return details
        }

        /** Details as they were published, which were checked then. */
        fun published(
            fiduciaryName: String,
            fiduciaryAddress: String,
            contactEmail: String,
            contactPhone: String,
        ): NoticeDetails = NoticeDetails(fiduciaryName, fiduciaryAddress, contactEmail, contactPhone)

        private fun oneLine(value: String): String = value.trim().replace(SPACES, " ")

        private fun problem(
            field: String,
            value: String,
            maxLength: Int,
            format: Regex? = null,
        ): FieldError? =
            when {
                value.isEmpty() -> FieldError(field, "NotBlank")
                value.length > maxLength -> FieldError(field, "Size")
                format != null && !format.matches(value) -> FieldError(field, "Pattern")
                else -> null
            }
    }
}

/** The placeholders a template may use, each filled from one of the lab's [NoticeDetails]. */
enum class NoticePlaceholder(
    val key: String,
    val valueIn: (NoticeDetails) -> String,
) {
    FIDUCIARY_NAME("fiduciaryName", NoticeDetails::fiduciaryName),
    FIDUCIARY_ADDRESS("fiduciaryAddress", NoticeDetails::fiduciaryAddress),
    CONTACT_EMAIL("contactEmail", NoticeDetails::contactEmail),
    CONTACT_PHONE("contactPhone", NoticeDetails::contactPhone),
    ;

    companion object {
        fun fromKey(key: String): NoticePlaceholder? = entries.firstOrNull { it.key == key }
    }
}

/** Placeholders are written `{fiduciaryName}`; a template may contain no other braces. */
internal object NoticePlaceholders {
    private val PLACEHOLDER = Regex("\\{([A-Za-z]+)}")

    /** What is wrong with [text]'s placeholders: unknown names, and braces that open or close none. */
    fun problemsIn(text: String): List<String> {
        val unknown =
            PLACEHOLDER.findAll(text).map {
                it.groupValues[1]
            }.filter { NoticePlaceholder.fromKey(it) == null }.map { "unknown placeholder {$it}" }
        val stray =
            if (PLACEHOLDER.replace(text, "").any {
                    it == '{' || it == '}'
                }
            ) {
                listOf("a brace that is not part of a placeholder")
            } else {
                emptyList()
            }
        return unknown.toList() + stray
    }

    /** [text] with each placeholder replaced by its value, inserted as it is: a value's own braces are never read as placeholders. */
    fun fill(
        text: String,
        details: NoticeDetails,
    ): String =
        PLACEHOLDER.replace(text) { match ->
            val placeholder = checkNotNull(NoticePlaceholder.fromKey(match.groupValues[1])) { "Templates are checked when imported" }
            placeholder.valueIn(details)
        }
}
