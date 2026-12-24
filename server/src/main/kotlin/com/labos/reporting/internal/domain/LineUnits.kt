package com.labos.reporting.internal.domain

import com.labos.catalog.DisplayUnit
import com.labos.catalog.TestVersionDetails
import com.labos.results.ReportedValue
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * The unit one line of a report is in: its values, its range and its earlier values alike. It is the
 * display unit the test's version gives the parameter (ADR-114), or the unit the lab keeps it in.
 */
internal class LineUnits private constructor(
    private val display: DisplayUnit?,
    private val decimals: Int?,
    ucum: String?,
) {
    /** The unit as the line prints it. */
    val printed: String = display?.label ?: ReportFormat.unit(ucum)

    fun value(reported: String): String = display?.shown(reported) ?: reported

    /**
     * A range's limit to the parameter's decimals, as the bench shows it; as given when the parameter is
     * reported as text. The catalogue never gives a limit more decimals than its parameter has, so this
     * only pads.
     */
    fun limit(value: BigDecimal): String {
        val padded = if (decimals == null) value else value.setScale(decimals, RoundingMode.UNNECESSARY)
        return display?.shown(padded) ?: padded.toPlainString()
    }

    companion object {
        /** The units of the line with [value] of [parameter] and its [earlier] values, all in the same UCUM unit. */
        fun of(
            parameter: TestVersionDetails.Parameter?,
            value: ReportedValue,
            earlier: List<ReportedValue> = emptyList(),
        ): LineUnits =
            LineUnits(
                parameter?.displayUnit?.takeIf { it.covers(value.unit, (earlier + value).map(ReportedValue::reported)) },
                parameter?.decimals,
                value.unit,
            )
    }
}
