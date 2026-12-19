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

    /** The longest narrative, such as a smear's findings (ADR-067). */
    const val MAX_NARRATIVE = 2000

    /** The longest value kept: an analyzer's longer value stays in instruments only. */
    const val MAX_VALUE = 200
    const val MAX_REASON = 500

    /** The dilutions a lab makes, from 1 in 2 to 1 in 10,000 (ADR-069). */
    const val MIN_DILUTION = 2
    const val MAX_DILUTION = 10_000

    private val NUMBER = Regex("""^[+-]?(\d+(\.\d*)?|\.\d+)$""")
    private val CONTROL = Regex("""\p{Cntrl}""")

    /** A narrative keeps its line breaks, and nothing else of the control characters. */
    private val NARRATIVE_CONTROL = Regex("""[\p{Cntrl}&&[^\n]]""")

    /** [text] as a plain decimal number, such as `13.5`, `-2` or `.5`; null for anything else, such as `<0.1`. */
    fun plainNumber(text: String): BigDecimal? = if (NUMBER.matches(text)) BigDecimal(text) else null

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
        if (parameter.answers.isNotEmpty()) return answer(text, parameter.answers)
        val unit = parameter.unit ?: return Evaluation(text, null, null, null)
        if (!analyzerUnits.isNullOrBlank() && analyzerUnits.trim() != unit) return Evaluation(text, unit, Flag.UNIT_MISMATCH, null)
        val range = range(parameter, sex, ageDays)?.let { RangeUsed(it.low, it.high, it.criticalLow, it.criticalHigh) }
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

    /**
     * [entered] as staff typed it for [parameter], checked, and [reason], which a value that replaces
     * another needs: one of the answers of an answer list, or a narrative of several lines (ADR-067);
     * a rerun, which replaces a value, or a dilution with its factor (ADR-069).
     */
    fun checkEntry(
        entered: String,
        reason: String?,
        replaces: Boolean,
        parameter: TestVersionDetails.Parameter,
        kind: RevisionKind = RevisionKind.ENTRY,
        dilutionFactor: Int? = null,
    ): Pair<String, String?> {
        val value = (if (parameter.narrative) entered.replace("\r\n", "\n") else entered).trim()
        val why = reason?.trim()?.takeIf { it.isNotEmpty() }
        // A calculated value is worked out by the server alone (ADR-071).
        if (parameter.calculation != null) throw InvalidValue(listOf(FieldError("value", "Calculated")))
        val errors =
            buildList {
                valueError(value, parameter)?.let(::add)
                addAll(repeatErrors(value, replaces, parameter, kind, dilutionFactor))
                if (replaces && why == null) add(FieldError("reason", "Required"))
                if (why != null && (why.length > MAX_REASON || CONTROL.containsMatchIn(why))) add(FieldError("reason", "Format"))
            }
        if (errors.isNotEmpty()) throw InvalidValue(errors)
        return value to (if (replaces) why else null)
    }

    /**
     * The reported value of a dilution (ADR-069): [reading], a plain number checked by [checkEntry],
     * times [factor]. It is then rounded and flagged as any value is.
     */
    fun diluted(
        reading: String,
        factor: Int,
    ): String = BigDecimal(reading).multiply(BigDecimal(factor)).toPlainString()

    /** What is wrong with the kind of a value: a rerun of nothing, or a dilution without a factor, of a value that can't be. */
    private fun repeatErrors(
        value: String,
        replaces: Boolean,
        parameter: TestVersionDetails.Parameter,
        kind: RevisionKind,
        dilutionFactor: Int?,
    ): List<FieldError> =
        buildList {
            if (kind == RevisionKind.RERUN && !replaces) add(FieldError("repeat", "NothingToRepeat"))
            if (kind != RevisionKind.DILUTION) {
                if (dilutionFactor != null) add(FieldError("dilutionFactor", "NotAllowed"))
                return@buildList
            }
            when {
                parameter.unit == null || parameter.answers.isNotEmpty() -> add(FieldError("dilutionFactor", "NotAllowed"))
                dilutionFactor == null -> add(FieldError("dilutionFactor", "Required"))
                dilutionFactor !in MIN_DILUTION..MAX_DILUTION -> add(FieldError("dilutionFactor", "Range"))
                value.isNotEmpty() && !NUMBER.matches(value) -> add(FieldError("value", "Format"))
            }
        }

    /** What is wrong with [value] for [parameter], if anything: its length or characters, or not being one of its answers. */
    private fun valueError(
        value: String,
        parameter: TestVersionDetails.Parameter,
    ): FieldError? {
        val max = if (parameter.narrative) MAX_NARRATIVE else MAX_ENTERED
        val control = if (parameter.narrative) NARRATIVE_CONTROL else CONTROL
        return when {
            value.isEmpty() || value.length > max || control.containsMatchIn(value) -> {
                FieldError("value", "Format")
            }

            parameter.answers.isNotEmpty() && parameter.answers.none { it.label.equals(value, ignoreCase = true) } -> {
                FieldError("value", "Answer")
            }

            else -> {
                null
            }
        }
    }

    /** [text] as one of [answers], kept as the answer's label and flagged by it; or flagged as not in the list. */
    private fun answer(
        text: String,
        answers: List<TestVersionDetails.Answer>,
    ): Evaluation {
        val answer =
            answers.firstOrNull { it.label.equals(text, ignoreCase = true) } ?: return Evaluation(text, null, Flag.NOT_IN_LIST, null)
        return Evaluation(answer.label, null, if (answer.abnormal) Flag.ABNORMAL else Flag.NORMAL, null)
    }

    private fun flag(
        reported: BigDecimal,
        range: RangeUsed?,
    ): Flag =
        when {
            range == null -> Flag.NO_RANGE
            range.criticalLow != null && reported < range.criticalLow -> Flag.CRITICAL_LOW
            range.criticalHigh != null && reported > range.criticalHigh -> Flag.CRITICAL_HIGH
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
