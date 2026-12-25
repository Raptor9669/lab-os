package com.labos.catalog.internal.db

import com.labos.catalog.DisplayUnit
import com.labos.catalog.Formula
import com.labos.catalog.RangeSex
import com.labos.catalog.Trimester
import com.labos.catalog.internal.domain.Answer
import com.labos.catalog.internal.domain.CalculationRule
import com.labos.catalog.internal.domain.DeltaRule
import com.labos.catalog.internal.domain.PossibleValues
import com.labos.catalog.internal.domain.ReferenceRange
import com.labos.catalog.internal.domain.ReflexRule
import com.labos.catalog.internal.domain.TestParameter
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.math.BigDecimal
import java.util.UUID

/**
 * A version's parameters as the catalog schema stores them: a JSON array in report order, each with
 * its ranges. Limits are strings, so a range keeps exactly the digits the pathologist approved. The
 * module's own mapper, so the stored form never changes with the web API's settings.
 */
internal object TestJson {
    private val mapper =
        JsonMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()

    fun write(parameters: List<TestParameter>): String = mapper.writeValueAsString(parameters.map { it.stored() })

    fun read(json: String): List<TestParameter> = mapper.readValue<List<StoredParameter>>(json).map { it.parameter() }

    private fun TestParameter.stored() =
        StoredParameter(
            code,
            name,
            baseTest,
            decimals,
            ranges.map {
                it.stored()
            },
            answers.map { StoredAnswer(it.label, it.abnormal) },
            narrative,
            delta?.let { StoredDelta(it.maxChange?.toPlainString(), it.maxPercent, it.withinDays, it.source) },
            calculation?.let { StoredCalculation(it.formula.text, it.source) },
            reflexes.map { StoredReflex(it.testId, it.abnormal, it.below?.toPlainString(), it.above?.toPlainString(), it.source) },
            displayUnit?.label,
            possible?.let { StoredPossible(it.low?.toPlainString(), it.high?.toPlainString(), it.source) },
        )

    private fun ReferenceRange.stored() =
        StoredRange(
            sex.code,
            ageFromDays,
            ageToDays,
            low?.toPlainString(),
            high?.toPlainString(),
            source,
            criticalLow?.toPlainString(),
            criticalHigh?.toPlainString(),
            trimester?.code,
        )

    internal data class StoredParameter(
        val code: String,
        val name: String,
        val baseTest: String,
        val decimals: Int?,
        val ranges: List<StoredRange>,
        /** Absent in a version saved before answer lists (ADR-067): none. */
        val answers: List<StoredAnswer> = emptyList(),
        val narrative: Boolean = false,
        /** Absent in a version saved before delta checks (ADR-070): none. */
        val delta: StoredDelta? = null,
        /** Absent in a version saved before calculated parameters (ADR-071): measured or entered. */
        val calculation: StoredCalculation? = null,
        /** Absent in a version saved before reflex rules (ADR-112): none. */
        val reflexes: List<StoredReflex> = emptyList(),
        /** Absent in a version saved before display units (ADR-114): the base test's unit. */
        val displayUnit: String? = null,
        /** Absent in a version saved before possible values (ADR-160): no check. */
        val possible: StoredPossible? = null,
    ) {
        fun parameter() =
            TestParameter(
                code,
                name,
                baseTest,
                decimals,
                ranges.map {
                    it.range()
                },
                answers.map { Answer(it.label, it.abnormal) },
                narrative,
                delta?.let { DeltaRule(it.maxChange?.let(::BigDecimal), it.maxPercent, it.withinDays, it.source) },
                calculation?.let { CalculationRule(Formula.parse(it.formula), it.source) },
                reflexes.map { ReflexRule(it.testId, it.abnormal, it.below?.let(::BigDecimal), it.above?.let(::BigDecimal), it.source) },
                displayUnit?.let { checkNotNull(DisplayUnit.fromLabel(it)) { "A display unit in use is never removed" } },
                possible?.let { PossibleValues(it.low?.let(::BigDecimal), it.high?.let(::BigDecimal), it.source) },
            )
    }

    internal data class StoredPossible(
        val low: String?,
        val high: String?,
        val source: String,
    )

    internal data class StoredReflex(
        val testId: UUID,
        val abnormal: Boolean,
        val below: String?,
        val above: String?,
        val source: String,
    )

    internal data class StoredCalculation(
        val formula: String,
        val source: String,
    )

    internal data class StoredDelta(
        val maxChange: String?,
        val maxPercent: Int?,
        val withinDays: Int,
        val source: String,
    )

    internal data class StoredAnswer(
        val label: String,
        val abnormal: Boolean,
    )

    internal data class StoredRange(
        val sex: String,
        val ageFromDays: Int,
        val ageToDays: Int?,
        val low: String?,
        val high: String?,
        val source: String,
        /** Absent in a version saved before critical limits (ADR-068): none. */
        val criticalLow: String? = null,
        val criticalHigh: String? = null,
        /** Absent in a version saved before ranges by trimester (ADR-110): none. */
        val trimester: String? = null,
    ) {
        fun range() =
            ReferenceRange(
                checkNotNull(RangeSex.fromCode(sex)),
                ageFromDays,
                ageToDays,
                low?.let(::BigDecimal),
                high?.let(::BigDecimal),
                source,
                criticalLow?.let(::BigDecimal),
                criticalHigh?.let(::BigDecimal),
                trimester?.let { checkNotNull(Trimester.fromCode(it)) },
            )
    }
}
