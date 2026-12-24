package com.labos.reporting.internal.domain

import com.labos.platform.StoredFile

/**
 * How a lab's reports look (implementation guide §10.2, ADR-155). It never changes what a report says:
 * everything a report must show prints whatever the lab chooses here.
 */
data class ReportAppearance(
    /** The lab's logo, printed beside its name; null for none. */
    val logo: ReportLogo? = null,
    val typeface: Typeface = Typeface.SANS,
    /** The side of the page the signatory's block prints on; the QR code takes the other. */
    val signatureSide: PageSide = PageSide.LEFT,
    /** The side of the header the NABL symbol prints on, when the report claims the accreditation (ADR-084). */
    val symbolSide: PageSide = PageSide.RIGHT,
    /** The lab's own line at the foot of every page, such as its telephone and website; null for none. */
    val footer: String? = null,
) {
    init {
        require(footer == null || isFooter(footer)) { "A footer is one line of 1 to $MAX_FOOTER characters" }
    }

    companion object {
        const val MAX_FOOTER = 200

        fun isFooter(text: String): Boolean = text.isNotBlank() && text.length <= MAX_FOOTER && text.none(Char::isISOControl)
    }
}

/** A lab's logo as stored, and its SHA-256, by which one logo is told from another. */
class ReportLogo(
    val file: StoredFile,
    val sha256: ByteArray,
)

/** The typefaces reports can be set in: those our renderer has for English and the Indian scripts (guide §10.3). */
enum class Typeface(
    val code: String,
) {
    SANS("sans"),
    SERIF("serif"),
    ;

    companion object {
        fun fromCode(code: String): Typeface = entries.first { it.code == code }
    }
}

enum class PageSide(
    val code: String,
) {
    LEFT("left"),
    RIGHT("right"),
    ;

    companion object {
        fun fromCode(code: String): PageSide = entries.first { it.code == code }
    }
}
