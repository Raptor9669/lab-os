package com.labos.results.internal.domain

import com.labos.catalog.RangeSex
import com.labos.catalog.TestVersionDetails
import com.labos.identity.Sex
import com.labos.platform.FieldError
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * How a value is reported and flagged (REQ-RSLT-003, REQ-RSLT-004, ADR-044). The ranges, units and
 * decimals are the test version's, which a pathologist approved; these rules only apply them. A
 * value behind a limit sign, and a patient no one range applies to, are compared as far as the
 * limits settle it (ADR-104).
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

    /** A measurement as staff may type it (ADR-099): a plain number, or one behind a limit sign, such as `<0.1` or `>= 1000`. */
    private val MEASUREMENT = Regex("""^([<>]=?\s?)?[+-]?(\d+(\.\d*)?|\.\d+)$""")
    private val LIMIT_SIGN = Regex("""^[<>]=?""")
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
        val range = rangeUsed(parameter, sex, ageDays)
        val limits = range ?: criticalLimits(parameter, ageDays)
        val decimals = checkNotNull(parameter.decimals) { "A parameter with a unit has decimals" }
        val reading = reading(text, decimals) ?: return Evaluation(text, unit, Flag.NOT_NUMERIC, limits)
        val reported = if (reading.exact) reading.number.toPlainString() else text
        return Evaluation(reported, unit, flag(reading, limits, oneRange = range != null), limits)
    }

    /**
     * The limits a value of [parameter] is flagged against for a patient of [sex] aged [ageDays], or
     * null when no range applies: what the bench sees before a value is in, and what a value keeps.
     */
    fun rangeUsed(
        parameter: TestVersionDetails.Parameter,
        sex: Sex,
        ageDays: Int,
    ): RangeUsed? = range(parameter, sex, ageDays)?.let { RangeUsed(it.low, it.high, it.criticalLow, it.criticalHigh) }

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
     * a number, or one behind a limit sign, for a parameter with a unit (ADR-099); a rerun, which
     * replaces a value, or a dilution with its factor (ADR-069).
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

    /**
     * What is wrong with the kind of a value: a rerun of nothing, or a dilution without a factor, of a
     * value that can't be, or of a reading behind a limit sign, such as `>20`, which can't be
     * multiplied; any other text is refused as a value already.
     */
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
                MEASUREMENT.matches(value) && !NUMBER.matches(value) -> add(FieldError("value", "Format"))
            }
        }

    /**
     * What is wrong with [value] for [parameter], if anything: its length or characters, not being one
     * of its answers, or, for a parameter with a unit, not being a measurement (ADR-099).
     */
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

            parameter.answers.isEmpty() && parameter.unit != null && !MEASUREMENT.matches(value) -> {
                FieldError("value", "NotNumeric")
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

    /**
     * What a measurement says of the true value: that it is [number], rounded to the parameter's
     * decimals, or, behind a limit sign, only that it lies beyond [number] (ADR-104).
     */
    private data class Reading(
        val number: BigDecimal,
        val sign: String,
    ) {
        val exact: Boolean get() = sign.isEmpty()

        /** Whether the true value is below [limit] whatever it is. */
        fun below(limit: BigDecimal): Boolean =
            when (sign) {
                "" -> number < limit
                "<" -> number <= limit
                "<=" -> number < limit
                else -> false
            }

        /** Whether the true value is above [limit] whatever it is. */
        fun above(limit: BigDecimal): Boolean =
            when (sign) {
                "" -> number > limit
                ">" -> number >= limit
                ">=" -> number > limit
                else -> false
            }
    }

    /** [text] as a reading, or null when it is no measurement, such as `***`. */
    private fun reading(
        text: String,
        decimals: Int,
    ): Reading? {
        if (NUMBER.matches(text)) return Reading(BigDecimal(text).setScale(decimals, RoundingMode.HALF_UP), "")
        if (!MEASUREMENT.matches(text)) return null
        val sign = checkNotNull(LIMIT_SIGN.find(text)) { "A measurement that is no plain number has a limit sign" }.value
        return Reading(BigDecimal(text.removePrefix(sign).trim()), sign)
    }

    /**
     * The critical limits a value is still held to when no one range applies to the patient
     * (ADR-104): the tightest of the ranges for the patient's age, whatever the sex, or of every
     * range when none is for that age. Null when none of them has a critical limit.
     */
    private fun criticalLimits(
        parameter: TestVersionDetails.Parameter,
        ageDays: Int,
    ): RangeUsed? {
        val ofAge = parameter.ranges.filter { ageDays >= it.ageFromDays && ageDays < (it.ageToDays ?: Int.MAX_VALUE) }
        val candidates = ofAge.ifEmpty { parameter.ranges }
        val low = candidates.mapNotNull { it.criticalLow }.maxOrNull()
        val high = candidates.mapNotNull { it.criticalHigh }.minOrNull()
        return if (low == null && high == null) null else RangeUsed(null, null, low, high)
    }

    /**
     * How [reading] compares with [limits]: the range used when [oneRange] applies to the patient,
     * and otherwise critical limits only, which can say a value is critical and never that it is
     * normal. A reading behind a limit sign is flagged where the sign settles it, and is not numeric
     * where it doesn't (ADR-104).
     */
    private fun flag(
        reading: Reading,
        limits: RangeUsed?,
        oneRange: Boolean,
    ): Flag =
        when {
            limits?.criticalLow != null && reading.below(limits.criticalLow) -> Flag.CRITICAL_LOW
            limits?.criticalHigh != null && reading.above(limits.criticalHigh) -> Flag.CRITICAL_HIGH
            limits?.low != null && reading.below(limits.low) -> Flag.LOW
            limits?.high != null && reading.above(limits.high) -> Flag.HIGH
            !reading.exact -> Flag.NOT_NUMERIC
            oneRange -> Flag.NORMAL
            else -> Flag.NO_RANGE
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
