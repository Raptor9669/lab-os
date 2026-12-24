package com.labos.catalog

import java.math.BigDecimal

/**
 * A unit Indian reports print a count in, in place of the UCUM unit the lab keeps it in (REQ-CATL-016,
 * ADR-114). One cumm is one cubic millimetre, which is one microlitre, and a lakh is 100,000, so each
 * conversion only moves the decimal point [places] to the right: it is exact, and never rounds.
 */
enum class DisplayUnit(
    /** As the report prints it, in every language. */
    val label: String,
    /** The UCUM units it is another way to write. */
    private val ucum: Set<String>,
    private val places: Int,
) {
    LAKHS_PER_CUMM("lakhs/cumm", setOf("10*3/uL", "10*9/L"), -2),
    CELLS_PER_CUMM("cells/cumm", setOf("10*3/uL", "10*9/L"), 3),
    MILLIONS_PER_CUMM("millions/cumm", setOf("10*6/uL", "10*12/L"), 0),
    ;

    /**
     * Whether every one of [reported], values reported in [unit], can be shown in this unit. A line
     * of a report is in one unit, so it is shown in this one only when all of it can be.
     */
    fun covers(
        unit: String?,
        reported: List<String>,
    ): Boolean = unit in ucum && reported.all { REPORTED.matches(it) }

    /** [reported], a value this unit [covers], such as `7.50` or `>100`, keeping its limit sign. */
    fun shown(reported: String): String {
        val (sign, number) = checkNotNull(REPORTED.matchEntire(reported)) { "Only a value the unit covers is shown in it" }.destructured
        return sign + shown(BigDecimal(number))
    }

    /** [value], such as a range's limit to its parameter's decimals, with its thousands and lakhs set apart: `1,50,000`. */
    fun shown(value: BigDecimal): String {
        val moved = value.movePointRight(places).toPlainString()
        val whole = moved.substringBefore('.')
        return LAKH_GROUPS.replace(whole, ",") + moved.removePrefix(whole)
    }

    companion object {
        /** Those a value in [unit] can be shown in; none without a unit. */
        fun of(unit: String?): List<DisplayUnit> = entries.filter { unit in it.ucum }

        fun fromLabel(label: String): DisplayUnit? = entries.find { it.label == label }

        /** A number as results are reported, perhaps behind a limit sign (ADR-099). */
        private val REPORTED = Regex("([<>≤≥]=? *)?([0-9]+(?:\\.[0-9]+)?)")

        /** Where India's digit groups part: before the last three digits, then before every two. */
        private val LAKH_GROUPS = Regex("(?<=[0-9])(?=(?:[0-9]{2})*[0-9]{3}$)")
    }
}
