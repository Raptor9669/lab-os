package com.labos.catalog.internal.db

import com.labos.catalog.internal.domain.RangeSex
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

    private fun TestParameter.stored() = StoredParameter(code, name, baseTest, decimals, ranges.map { it.stored() })

    private fun ReferenceRange.stored() =
        StoredRange(sex.code, ageFromDays, ageToDays, low?.toPlainString(), high?.toPlainString(), source)

    internal data class StoredParameter(
        val code: String,
        val name: String,
        val baseTest: String,
        val decimals: Int?,
        val ranges: List<StoredRange>,
    ) {
        fun parameter() = TestParameter(code, name, baseTest, decimals, ranges.map { it.range() })
    }

    internal data class StoredRange(
        val sex: String,
        val ageFromDays: Int,
        val ageToDays: Int?,
        val low: String?,
        val high: String?,
        val source: String,
    ) {
        fun range() =
            ReferenceRange(
                checkNotNull(RangeSex.fromCode(sex)),
                ageFromDays,
                ageToDays,
                low?.let(::BigDecimal),
                high?.let(::BigDecimal),
                source,
            )
    }
}
