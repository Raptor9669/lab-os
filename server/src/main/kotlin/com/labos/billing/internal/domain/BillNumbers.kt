package com.labos.billing.internal.domain

import java.time.LocalDate
import java.time.Month
import java.util.Locale

/** A financial year, April to March, by the year it starts in: 2026 is 2026-27. */
@JvmInline
internal value class FinancialYear(
    val startYear: Int,
) {
    /** As bill numbers write it: `2627` for 2026-27. */
    val code: String
        get() = twoDigits(startYear) + twoDigits(startYear + 1)

    companion object {
        /** The financial year [day], in IST, falls in. */
        fun of(day: LocalDate): FinancialYear = FinancialYear(if (day.month >= Month.APRIL) day.year else day.year - 1)

        private fun twoDigits(year: Int): String = (year % CENTURY).toString().padStart(2, '0')

        private const val CENTURY = 100
    }
}

/**
 * How a site's bill numbers start (ADR-040): a capital letter, then up to three capital letters or
 * digits, so that with `/2627/000123` after it a bill number fits in 16 characters (guide §6.4).
 */
@JvmInline
internal value class BillPrefix private constructor(
    val value: String,
) {
    override fun toString(): String = value

    companion object {
        private val FORMAT = Regex("^[A-Z][A-Z0-9]{0,3}$")

        /** [text] as a prefix, ignoring case and spaces around it; null when it can't be one. */
        fun parse(text: String): BillPrefix? = text.trim().uppercase(Locale.ROOT).takeIf(FORMAT::matches)?.let(::BillPrefix)

        /** A site's code as its prefix, when the code has at most four characters. */
        fun ofSiteCode(code: String): BillPrefix? = code.takeIf(FORMAT::matches)?.let(::BillPrefix)

        /** A prefix as the database holds it. */
        fun stored(value: String): BillPrefix = requireNotNull(ofSiteCode(value)) { "Not a bill prefix: $value" }
    }
}

/** Bill numbers per site per financial year: `GGN1/2627/000123` (guide §6.4). */
internal object BillNumbers {
    /** The most bills a site issues in a financial year: six digits keep a number within 16 characters. */
    const val MAX_SEQUENCE = 999_999

    private const val DIGITS = 6

    fun of(
        prefix: BillPrefix,
        year: FinancialYear,
        sequence: Int,
    ): String {
        require(sequence in 1..MAX_SEQUENCE) { "Bill $sequence of a year is out of range" }
        return "$prefix/${year.code}/${sequence.toString().padStart(DIGITS, '0')}"
    }
}
