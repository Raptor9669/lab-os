package com.labos.results.internal.domain

import com.labos.catalog.RangeSex
import com.labos.catalog.TestVersionDetails
import com.labos.identity.Sex
import com.labos.platform.FieldError
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * How a value is reported and flagged (REQ-RSLT-003, REQ-RSLT-004, ADR-044). The ranges, units and
 * decimals are the test version's, which a pathologist approved; these rules only apply them.
 */
object ResultRules {
    /** The longest value staff may enter. */
    const val MAX_ENTERED = 60

    /** The longest value kept: an analyzer's longer value stays in instruments only. */
    const val MAX_VALUE = 200
    const val MAX_REASON = 500

    private val NUMBER = Regex("""^[+-]?(\d+(\.\d*)?|\.\d+)$""")
    private val CONTROL = Regex("""\p{Cntrl}""")

    /**
     * [value] of [parameter] for a patient of [sex] aged [ageDays], sent in [analyzerUnits] by an
     * analyzer, or null when staff entered it in the parameter's unit.
     */
    fun evaluate(
        value: String,
        parameter: TestVersionDetails.Parameter,
        sex: Sex,
        ageDays: Int,
        analyzerUnits: String? = null,
    ): Evaluation {
        val text = value.trim()
        val unit = parameter.unit ?: return Evaluation(text, null, null, null)
        if (!analyzerUnits.isNullOrBlank() && analyzerUnits.trim() != unit) return Evaluation(text, unit, Flag.UNIT_MISMATCH, null)
        val range = range(parameter, sex, ageDays)?.let { RangeUsed(it.low, it.high) }
        if (!NUMBER.matches(text)) return Evaluation(text, unit, Flag.NOT_NUMERIC, range)
        val reported =
            BigDecimal(text).setScale(
                checkNotNull(parameter.decimals) {
                    "A parameter with a unit has decimals"
                },
                RoundingMode.HALF_UP,
            )
        return Evaluation(reported.toPlainString(), unit, flag(reported, range), range)
    }

    /** The one range of [parameter] for a patient of [sex] aged [ageDays], or null when none applies. */
    fun range(
        parameter: TestVersionDetails.Parameter,
        sex: Sex,
        ageDays: Int,
    ): TestVersionDetails.Range? =
        parameter.ranges
            .filter { covers(it.sex, sex) && ageDays >= it.ageFromDays && ageDays < (it.ageToDays ?: Int.MAX_VALUE) }
            .singleOrNull()

    /** [entered] as staff typed it, checked, and [reason], which a value that replaces another needs. */
    fun checkEntry(
        entered: String,
        reason: String?,
        replaces: Boolean,
    ): Pair<String, String?> {
        val value = entered.trim()
        val why = reason?.trim()?.takeIf { it.isNotEmpty() }
        val errors =
            buildList {
                if (value.isEmpty() || value.length > MAX_ENTERED || CONTROL.containsMatchIn(value)) add(FieldError("value", "Format"))
                if (replaces && why == null) add(FieldError("reason", "Required"))
                if (why != null && (why.length > MAX_REASON || CONTROL.containsMatchIn(why))) add(FieldError("reason", "Format"))
            }
        if (errors.isNotEmpty()) throw InvalidValue(errors)
        return value to (if (replaces) why else null)
    }

    private fun flag(
        reported: BigDecimal,
        range: RangeUsed?,
    ): Flag =
        when {
            range == null -> Flag.NO_RANGE
            range.low != null && reported < range.low -> Flag.LOW
            range.high != null && reported > range.high -> Flag.HIGH
            else -> Flag.NORMAL
        }

    private fun covers(
        range: RangeSex,
        sex: Sex,
    ): Boolean =
        when (range) {
            RangeSex.ANY -> true
            RangeSex.FEMALE -> sex == Sex.FEMALE
            RangeSex.MALE -> sex == Sex.MALE
        }
}
