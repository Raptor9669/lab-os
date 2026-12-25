package com.labos.catalog.internal.domain

import com.labos.catalog.CollectionMoment
import com.labos.catalog.CollectionTiming
import com.labos.catalog.DisplayUnit
import com.labos.catalog.Formula
import com.labos.catalog.InvalidFormula
import com.labos.catalog.RangeSex
import com.labos.catalog.SampleStability
import com.labos.catalog.SampleTemperature
import com.labos.catalog.Trimester
import com.labos.catalog.Tube
import com.labos.platform.Department
import com.labos.platform.FieldError
import java.math.BigDecimal
import java.util.Locale
import java.util.UUID

/** A version of a test as staff wrote it, before [TestContentRules] checks it. */
internal data class TestContentForm(
    val name: String,
    val department: String,
    val method: String?,
    val tube: String,
    val routineHours: Int,
    val urgentHours: Int?,
    val preparation: String?,
    val parameters: List<ParameterForm>,
    val sensitive: Boolean = false,
    val stability: StabilityForm? = null,
    val timing: TimingForm? = null,
    val reportComment: ReportCommentForm? = null,
)

internal data class ReportCommentForm(
    val text: String,
    val source: String,
)

internal data class TimingForm(
    val moment: String,
    val minutesAfter: Int?,
)

internal data class StabilityForm(
    val roomHours: Int?,
    val fridgeHours: Int?,
    val frozenHours: Int?,
    val source: String,
)

internal data class ParameterForm(
    val code: String,
    val name: String,
    val baseTest: String,
    val decimals: Int?,
    val ranges: List<RangeForm>,
    val answers: List<AnswerForm> = emptyList(),
    val narrative: Boolean = false,
    val delta: DeltaForm? = null,
    val calculation: CalculationForm? = null,
    val reflexes: List<ReflexForm> = emptyList(),
    val displayUnit: String? = null,
    val possible: PossibleValuesForm? = null,
)

internal data class PossibleValuesForm(
    val low: BigDecimal?,
    val high: BigDecimal?,
    val source: String,
)

internal data class ReflexForm(
    val testId: UUID,
    val abnormal: Boolean,
    val below: BigDecimal?,
    val above: BigDecimal?,
    val source: String,
)

internal data class CalculationForm(
    val formula: String,
    val source: String,
)

internal data class DeltaForm(
    val maxChange: BigDecimal?,
    val maxPercent: Int?,
    val withinDays: Int,
    val source: String,
)

internal data class AnswerForm(
    val label: String,
    val abnormal: Boolean,
)

internal data class RangeForm(
    val sex: String,
    val ageFromDays: Int,
    val ageToDays: Int?,
    val low: BigDecimal?,
    val high: BigDecimal?,
    val source: String,
    val criticalLow: BigDecimal? = null,
    val criticalHigh: BigDecimal? = null,
    val trimester: String? = null,
)

/**
 * Checks a version of a test against the catalogue's rules (REQ-CATL-004, REQ-CATL-005, ADR-037),
 * and names every field that breaks one, as the contract names it.
 */
internal object TestContentRules {
    const val MAX_NAME = 100
    const val MAX_METHOD = 100
    const val MAX_PREPARATION = 500
    const val MAX_REPORT_COMMENT = 1_000
    const val MAX_HOURS = 720
    const val MAX_PARAMETERS = 60

    /** A year: the longest a stability limit may be. */
    const val MAX_STABILITY_HOURS = 8_760

    /** A day: the longest after a meal or a dose a sample may be asked for. */
    const val MAX_TIMING_MINUTES = 1_440
    const val MAX_RANGES = 20
    const val MAX_DECIMALS = 4
    const val MAX_SOURCE = 200
    const val MAX_DELTA_PERCENT = 1000
    const val MAX_DELTA_DAYS = 365
    const val MIN_ANSWERS = 2
    const val MAX_ANSWERS = 20
    const val MAX_ANSWER = 40
    const val MAX_REFLEXES = 5

    /** A hundred and fifty years, in days: older than anyone. */
    const val MAX_AGE_DAYS = 54_750

    /** The largest limit a range may have, in any unit. */
    private val MAX_LIMIT = BigDecimal("1000000000")
    private val PARAMETER_CODE = Regex("^[A-Z][A-Z0-9-]{0,15}$")

    /**
     * [form], checked, with each parameter's base test looked up in [units]: the base test's UCUM
     * unit, null for one without a unit, and no entry for a code the base catalogue doesn't have.
     * [reflexTests] are the tests a reflex rule may add: the lab's, other than the one being written.
     */
    fun check(
        form: TestContentForm,
        units: Map<String, String?>,
        reflexTests: Set<UUID> = emptySet(),
    ): TestContent {
        val errors = mutableListOf<FieldError>()
        val name = text(form.name, "name", MAX_NAME, errors)
        val department = Department.fromCode(form.department) ?: null.also { errors += FieldError("department", "Unknown") }
        val method = optionalText(form.method, "method", MAX_METHOD, errors)
        val preparation = optionalText(form.preparation, "preparation", MAX_PREPARATION, errors)
        val tube = Tube.fromCode(form.tube) ?: null.also { errors += FieldError("tube", "Unknown") }
        if (form.routineHours !in 1..MAX_HOURS) errors += FieldError("turnaroundHours.routine", "Range")
        form.urgentHours?.let { urgent ->
            if (urgent !in 1..MAX_HOURS) {
                errors += FieldError("turnaroundHours.urgent", "Range")
            } else if (urgent > form.routineHours) {
                errors += FieldError("turnaroundHours.urgent", "AboveRoutine")
            }
        }
        val stability = form.stability?.let { stability(it, errors) }
        val timing = form.timing?.let { timing(it, errors) }
        val reportComment = form.reportComment?.let { reportComment(it, errors) }
        val parameters = parameters(form.parameters, units, reflexTests, errors)
        if (errors.isNotEmpty()) throw InvalidTest(errors)
        return TestContent(
            name = checkNotNull(name),
            department = checkNotNull(department),
            method = method,
            tube = checkNotNull(tube),
            routineHours = form.routineHours,
            urgentHours = form.urgentHours,
            preparation = preparation,
            parameters = parameters,
            sensitive = form.sensitive,
            stability = stability,
            timing = timing,
            reportComment = reportComment,
        )
    }

    /** What every report of the test says under its values (ADR-131), with where it comes from. */
    private fun reportComment(
        form: ReportCommentForm,
        errors: MutableList<FieldError>,
    ): ReportComment? {
        val text = text(form.text, "reportComment.text", MAX_REPORT_COMMENT, errors)
        val source = text(form.source, "reportComment.source", MAX_SOURCE, errors)
        return if (text == null || source == null) null else ReportComment(text, source)
    }

    /** When the sample is taken (ADR-130): the minutes only, and always, for a moment counted from a meal or a dose. */
    private fun timing(
        form: TimingForm,
        errors: MutableList<FieldError>,
    ): CollectionTiming? {
        val moment = CollectionMoment.fromCode(form.moment)
        val problem =
            when {
                moment == null -> FieldError("timing.moment", "Unknown")
                moment.counted && form.minutesAfter == null -> FieldError("timing.minutesAfter", "Required")
                !moment.counted && form.minutesAfter != null -> FieldError("timing.minutesAfter", "NotAllowed")
                form.minutesAfter != null && form.minutesAfter !in 1..MAX_TIMING_MINUTES -> FieldError("timing.minutesAfter", "Range")
                else -> null
            }
        if (problem != null) errors += problem
        return if (moment == null || problem != null) null else CollectionTiming(moment, form.minutesAfter)
    }

    /** The sample's stability limits (ADR-111): hours at one temperature or more, and their source. */
    private fun stability(
        form: StabilityForm,
        errors: MutableList<FieldError>,
    ): SampleStability? {
        val entered =
            listOf(
                Triple("roomHours", SampleTemperature.ROOM, form.roomHours),
                Triple("fridgeHours", SampleTemperature.FRIDGE, form.fridgeHours),
                Triple("frozenHours", SampleTemperature.FROZEN, form.frozenHours),
            )
        val hours =
            entered
                .mapNotNull { (field, temperature, hours) ->
                    if (hours != null && hours !in 1..MAX_STABILITY_HOURS) errors += FieldError("stability.$field", "Range")
                    hours?.let { temperature to it }
                }.toMap()
        if (hours.isEmpty()) errors += FieldError("stability.roomHours", "Required")
        val source = text(form.source, "stability.source", MAX_SOURCE, errors)
        return if (hours.isEmpty() || source == null) null else SampleStability(hours, source)
    }

    /** The version's parameters, checked one by one, then together: codes once each, and formulas on the others. */
    private fun parameters(
        forms: List<ParameterForm>,
        units: Map<String, String?>,
        reflexTests: Set<UUID>,
        errors: MutableList<FieldError>,
    ): List<TestParameter> {
        if (forms.isEmpty() || forms.size > MAX_PARAMETERS) errors += FieldError("parameters", "Size")
        val parameters =
            forms.mapIndexedNotNull { index, parameter -> parameter(parameter, "parameters[$index]", units, reflexTests, errors) }
        forms
            .map { it.code.trim().uppercase(Locale.ROOT) }
            .withIndex()
            .groupBy({ it.value }, { it.index })
            .values
            .filter { it.size > 1 }
            .forEach { repeats -> repeats.drop(1).forEach { errors += FieldError("parameters[$it].code", "Duplicate") } }
        if (errors.isEmpty()) checkInputs(parameters, units, errors)
        return parameters
    }

    private fun parameter(
        form: ParameterForm,
        at: String,
        units: Map<String, String?>,
        reflexTests: Set<UUID>,
        errors: MutableList<FieldError>,
    ): TestParameter? {
        val before = errors.size
        val code = form.code.trim().uppercase(Locale.ROOT)
        if (!PARAMETER_CODE.matches(code)) errors += FieldError("$at.code", "Format")
        val name = text(form.name, "$at.name", MAX_NAME, errors)
        val baseTest = form.baseTest.trim().uppercase(Locale.ROOT)
        if (baseTest !in units) {
            errors += FieldError("$at.baseTest", "Unknown")
            return null
        }
        val unit = units[baseTest]
        val ranges = measurement(form, at, unit, errors)
        val answers = answers(form, at, unit, errors)
        if (form.narrative && (unit != null || form.answers.isNotEmpty())) errors += FieldError("$at.narrative", "NotAllowed")
        val delta = form.delta?.let { delta(it, "$at.delta", unit, form.decimals, errors) }
        val calculation = form.calculation?.let { calculation(it, "$at.calculation", unit, errors) }
        val reflexes = reflexes(form, at, unit, reflexTests, errors)
        val displayUnit = form.displayUnit?.let(DisplayUnit::fromLabel)
        if (form.displayUnit != null && displayUnit !in DisplayUnit.of(unit)) errors += FieldError("$at.displayUnit", "NotAllowed")
        val possible = form.possible?.let { possible(it, form, "$at.possible", unit, errors) }
        if (errors.size > before) return null
        return TestParameter(
            code,
            checkNotNull(name),
            baseTest,
            form.decimals,
            ranges,
            answers,
            form.narrative,
            delta,
            calculation,
            reflexes,
            displayUnit,
            possible,
        )
    }

    /**
     * [form]'s possible values (ADR-160): only for a parameter in a [unit] that is measured or entered,
     * with a limit or two and a source. They lie at or beyond every limit of [parameter]'s ranges, so no
     * low, high or critical value is ever taken for a mistake.
     */
    private fun possible(
        form: PossibleValuesForm,
        parameter: ParameterForm,
        at: String,
        unit: String?,
        errors: MutableList<FieldError>,
    ): PossibleValues? {
        if (unit == null || parameter.calculation != null) {
            errors += FieldError(at, "NotAllowed")
            return null
        }
        val before = errors.size
        if (form.low == null && form.high == null) errors += FieldError(at, "NoLimit")
        limit(form.low, "$at.low", parameter.decimals, errors)
        limit(form.high, "$at.high", parameter.decimals, errors)
        if (form.low != null && form.high != null && form.high <= form.low) errors += FieldError("$at.high", "BelowLow")
        val limits = parameter.ranges.flatMap { listOfNotNull(it.low, it.high, it.criticalLow, it.criticalHigh) }
        if (form.low != null && limits.any { it < form.low }) errors += FieldError("$at.low", "InsideRange")
        if (form.high != null && limits.any { it > form.high }) errors += FieldError("$at.high", "InsideRange")
        val source = text(form.source, "$at.source", MAX_SOURCE, errors)
        if (errors.size > before) return null
        return PossibleValues(form.low?.stripTrailingZeros(), form.high?.stripTrailingZeros(), checkNotNull(source))
    }

    /**
     * [form]'s reflex rules (ADR-112): only for a parameter in a [unit] or with an answer list, whose
     * value a rule can read, each adding another of the lab's [tests], once.
     */
    private fun reflexes(
        form: ParameterForm,
        at: String,
        unit: String?,
        tests: Set<UUID>,
        errors: MutableList<FieldError>,
    ): List<ReflexRule> {
        if (form.reflexes.isEmpty()) return emptyList()
        if (unit == null && form.answers.isEmpty()) {
            errors += FieldError("$at.reflexes", "NotAllowed")
            return emptyList()
        }
        if (form.reflexes.size > MAX_REFLEXES) errors += FieldError("$at.reflexes", "Size")
        return form.reflexes.mapIndexedNotNull { index, reflex ->
            val rule = "$at.reflexes[$index]"
            if (reflex.testId !in tests) errors += FieldError("$rule.testId", "Unknown")
            if (form.reflexes.take(index).any { it.testId == reflex.testId }) errors += FieldError("$rule.testId", "Duplicate")
            reflexCondition(reflex, rule, unit, form.decimals, errors)
            val source = text(reflex.source, "$rule.source", MAX_SOURCE, errors)
            source?.let {
                ReflexRule(reflex.testId, reflex.abnormal, reflex.below?.stripTrailingZeros(), reflex.above?.stripTrailingZeros(), it)
            }
        }
    }

    /** When [reflex] applies: to an abnormal value, or to one past its limits, never both; an answer is only ever abnormal. */
    private fun reflexCondition(
        reflex: ReflexForm,
        at: String,
        unit: String?,
        decimals: Int?,
        errors: MutableList<FieldError>,
    ) {
        val limits = listOfNotNull(reflex.below?.let { "below" to it }, reflex.above?.let { "above" to it })
        when {
            limits.isEmpty() && !reflex.abnormal -> errors += FieldError(at, "NoLimit")
            limits.isNotEmpty() && (reflex.abnormal || unit == null) -> errors += FieldError("$at.${limits.first().first}", "NotAllowed")
            else -> limits.forEach { (field, value) -> limit(value, "$at.$field", decimals, errors) }
        }
        if (reflex.below != null && reflex.above != null && reflex.above < reflex.below) errors += FieldError("$at.above", "BelowLow")
    }

    /**
     * [form]'s formula, read, and its source (ADR-071): only for a parameter in a [unit]. Its inputs
     * are checked with the version's parameters.
     */
    private fun calculation(
        form: CalculationForm,
        at: String,
        unit: String?,
        errors: MutableList<FieldError>,
    ): CalculationRule? {
        if (unit == null) {
            errors += FieldError(at, "NotAllowed")
            return null
        }
        val formula =
            try {
                Formula.parse(form.formula)
            } catch (_: InvalidFormula) {
                errors += FieldError("$at.formula", if (form.formula.isBlank()) "Required" else "Format")
                null
            }
        val source = text(form.source, "$at.source", MAX_SOURCE, errors)
        return if (formula == null || source == null) null else CalculationRule(formula, source)
    }

    /**
     * Each formula uses only other parameters of the version with units that aren't calculated
     * themselves, so none depends on another or on itself (ADR-071).
     */
    private fun checkInputs(
        parameters: List<TestParameter>,
        units: Map<String, String?>,
        errors: MutableList<FieldError>,
    ) {
        val measured =
            parameters
                .filter { it.calculation == null && units[it.baseTest] != null }
                .map { it.code }
                .toSet()
        parameters.forEachIndexed { index, parameter ->
            val inputs = parameter.calculation?.formula?.inputs ?: return@forEachIndexed
            if (!measured.containsAll(inputs)) errors += FieldError("parameters[$index].calculation.formula", "Inputs")
        }
    }

    /**
     * [form]'s delta rule, checked (ADR-070): only for a parameter in a [unit], with a largest change
     * above 0, a percent from 1 to 1,000 or both, a window from 1 to 365 days, and a source.
     */
    private fun delta(
        form: DeltaForm,
        at: String,
        unit: String?,
        decimals: Int?,
        errors: MutableList<FieldError>,
    ): DeltaRule? {
        if (unit == null) {
            errors += FieldError(at, "NotAllowed")
            return null
        }
        val before = errors.size
        if (form.maxChange == null && form.maxPercent == null) errors += FieldError(at, "NoLimit")
        form.maxChange?.let { change ->
            if (change.signum() <= 0) errors += FieldError("$at.maxChange", "Range") else limit(change, "$at.maxChange", decimals, errors)
        }
        if (form.maxPercent != null && form.maxPercent !in 1..MAX_DELTA_PERCENT) errors += FieldError("$at.maxPercent", "Range")
        if (form.withinDays !in 1..MAX_DELTA_DAYS) errors += FieldError("$at.withinDays", "Range")
        val source = text(form.source, "$at.source", MAX_SOURCE, errors)
        if (errors.size > before) return null
        return DeltaRule(form.maxChange?.stripTrailingZeros(), form.maxPercent, form.withinDays, checkNotNull(source))
    }

    /** [form]'s decimals and ranges, checked: a parameter in a [unit] has decimals, and one without has neither. */
    private fun measurement(
        form: ParameterForm,
        at: String,
        unit: String?,
        errors: MutableList<FieldError>,
    ): List<ReferenceRange> {
        val decimals = form.decimals
        when {
            unit == null && decimals != null -> errors += FieldError("$at.decimals", "NotAllowed")
            unit == null && form.ranges.isNotEmpty() -> errors += FieldError("$at.ranges", "NotAllowed")
            unit != null && decimals == null -> errors += FieldError("$at.decimals", "Required")
            decimals != null && decimals !in 0..MAX_DECIMALS -> errors += FieldError("$at.decimals", "Range")
        }
        if (form.ranges.size > MAX_RANGES) errors += FieldError("$at.ranges", "Size")
        val ranges = form.ranges.mapIndexedNotNull { index, range -> range(range, "$at.ranges[$index]", decimals, errors) }
        ranges.forEachIndexed { index, range ->
            if (ranges.take(index).any { it.overlaps(range) }) errors += FieldError("$at.ranges[$index]", "Overlap")
        }
        return ranges
    }

    /** [form]'s answer list, checked: only without a unit, 2 to 20 answers, each labelled once whatever its case (ADR-067). */
    private fun answers(
        form: ParameterForm,
        at: String,
        unit: String?,
        errors: MutableList<FieldError>,
    ): List<Answer> {
        if (form.answers.isEmpty()) return emptyList()
        if (unit != null) {
            errors += FieldError("$at.answers", "NotAllowed")
            return emptyList()
        }
        if (form.answers.size !in MIN_ANSWERS..MAX_ANSWERS) errors += FieldError("$at.answers", "Size")
        val answers =
            form.answers.mapIndexedNotNull { index, answer ->
                text(answer.label, "$at.answers[$index].label", MAX_ANSWER, errors)?.let { Answer(it, answer.abnormal) }
            }
        form.answers
            .map { it.label.trim().lowercase(Locale.ROOT) }
            .withIndex()
            .groupBy({ it.value }, { it.index })
            .values
            .filter { it.size > 1 }
            .forEach { repeats -> repeats.drop(1).forEach { errors += FieldError("$at.answers[$it].label", "Duplicate") } }
        return answers
    }

    private fun range(
        form: RangeForm,
        at: String,
        decimals: Int?,
        errors: MutableList<FieldError>,
    ): ReferenceRange? {
        val before = errors.size
        val sex = RangeSex.fromCode(form.sex) ?: null.also { errors += FieldError("$at.sex", "Unknown") }
        val trimester = trimester(form, sex, at, errors)
        ages(form, at, errors)
        if (form.low == null && form.high == null) errors += FieldError(at, "NoLimit")
        limit(form.low, "$at.low", decimals, errors)
        limit(form.high, "$at.high", decimals, errors)
        if (form.low != null && form.high != null && form.low > form.high) errors += FieldError("$at.high", "BelowLow")
        critical(form, at, decimals, errors)
        val source = text(form.source, "$at.source", MAX_SOURCE, errors)
        if (errors.size > before) return null
        return ReferenceRange(
            sex = checkNotNull(sex),
            ageFromDays = form.ageFromDays,
            ageToDays = form.ageToDays,
            low = form.low?.stripTrailingZeros(),
            high = form.high?.stripTrailingZeros(),
            source = checkNotNull(source),
            criticalLow = form.criticalLow?.stripTrailingZeros(),
            criticalHigh = form.criticalHigh?.stripTrailingZeros(),
            trimester = trimester,
        )
    }

    /** [form]'s trimester, if it has one: only a range for women is for a trimester (ADR-110). */
    private fun trimester(
        form: RangeForm,
        sex: RangeSex?,
        at: String,
        errors: MutableList<FieldError>,
    ): Trimester? {
        val code = form.trimester ?: return null
        if (sex != null && sex != RangeSex.FEMALE) errors += FieldError("$at.trimester", "NotFemale")
        return Trimester.fromCode(code) ?: null.also { errors += FieldError("$at.trimester", "Unknown") }
    }

    /** [form]'s ages, checked: from one, and until a later one if it has an end. */
    private fun ages(
        form: RangeForm,
        at: String,
        errors: MutableList<FieldError>,
    ) {
        if (form.ageFromDays !in 0 until MAX_AGE_DAYS) errors += FieldError("$at.ageFromDays", "Range")
        form.ageToDays?.let { to ->
            if (to !in 1..MAX_AGE_DAYS) {
                errors += FieldError("$at.ageToDays", "Range")
            } else if (to <= form.ageFromDays) {
                errors += FieldError("$at.ageToDays", "NotAfterFrom")
            }
        }
    }

    /** [form]'s critical limits, checked (ADR-068): the critical low at most the low limit, the critical high at least the high. */
    private fun critical(
        form: RangeForm,
        at: String,
        decimals: Int?,
        errors: MutableList<FieldError>,
    ) {
        limit(form.criticalLow, "$at.criticalLow", decimals, errors)
        limit(form.criticalHigh, "$at.criticalHigh", decimals, errors)
        val lowest = form.low ?: form.high
        val highest = form.high ?: form.low
        if (form.criticalLow != null && lowest != null && form.criticalLow > lowest) errors += FieldError("$at.criticalLow", "AboveLow")
        if (form.criticalHigh != null && highest != null &&
            form.criticalHigh < highest
        ) {
            errors += FieldError("$at.criticalHigh", "BelowHigh")
        }
    }

    /** A limit is within reach of any unit, and has no more decimals than the parameter is reported to. */
    private fun limit(
        value: BigDecimal?,
        at: String,
        decimals: Int?,
        errors: MutableList<FieldError>,
    ) {
        if (value == null) return
        if (value.abs() >= MAX_LIMIT) {
            errors += FieldError(at, "Range")
        } else if (decimals != null && value.stripTrailingZeros().scale() > decimals) {
            errors += FieldError(at, "Decimals")
        }
    }

    private fun text(
        value: String,
        at: String,
        max: Int,
        errors: MutableList<FieldError>,
    ): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed.length > max) {
            errors += FieldError(at, if (trimmed.isEmpty()) "Required" else "Size")
            return null
        }
        return trimmed
    }

    private fun optionalText(
        value: String?,
        at: String,
        max: Int,
        errors: MutableList<FieldError>,
    ): String? = value?.takeIf { it.isNotBlank() }?.let { text(it, at, max, errors) }
}
