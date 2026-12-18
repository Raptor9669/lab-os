package com.labos.catalog.internal.db

import com.labos.catalog.Formula
import com.labos.catalog.RangeSex
import com.labos.catalog.internal.domain.Answer
import com.labos.catalog.internal.domain.CalculationRule
import com.labos.catalog.internal.domain.DeltaRule
import com.labos.catalog.internal.domain.ReferenceRange
import com.labos.catalog.internal.domain.TestParameter
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.math.BigDecimal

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
            )
    }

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
            )
    }
}
