package com.labos.quality.internal.domain

import com.labos.quality.ComparableTest
import com.labos.quality.ComparableValue
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal

/** How the parallel run compares the old LIS's values with Lab OS's (ADR-094). Invented samples and values. */
internal class ParallelRunRulesTest {
    private val haemoglobin = ComparableValue("HB", "13.1", "g/dL", "normal", BigDecimal("12.0"), BigDecimal("15.5"))
    private val count = ComparableValue("TLC", "7.50", "10*3/uL", "normal", BigDecimal("4.00"), BigDecimal("11.00"))
    private val bloodCount = ComparableTest(SAMPLE, "CBC", sensitive = false, validated = true, values = listOf(haemoglobin, count))

    @Test
    @Verifies("REQ-QUAL-011")
    fun `a value that is the same number, unit, flag and range matches, however the old LIS writes it`() {
        val comparison =
            ParallelRunRules.compare(
                listOf(
                    row("HB", "13.10", unit = "g/dL", flag = "normal", low = "12", high = "15.50"),
                    row("TLC", " 7.5 "),
                ),
                listOf(bloodCount),
            )

        comparison.matched shouldBe 2
        comparison.differences shouldBe emptyList()
        comparison.samples shouldBe 1
        ParallelRunRules.sameValue("O Positive ", "o positive") shouldBe true
        ParallelRunRules.sameValue("<0.5", "0.5") shouldBe false
    }

    @Test
    @Verifies("REQ-QUAL-011")
    fun `each way a value differs is one difference, and a parameter only one system has is another`() {
        val comparison =
            ParallelRunRules.compare(
                listOf(
                    row("HB", "11.2", unit = "g/L", flag = "low", low = "120", high = "155"),
                    row("PLT", "250"),
                    row("HB", "13.1", sample = UNKNOWN),
                ),
                listOf(bloodCount),
            )

        comparison.matched shouldBe 0
        comparison.differences.map { it.kind } shouldContainExactly
            listOf(
                DifferenceKind.VALUE,
                DifferenceKind.UNIT,
                DifferenceKind.FLAG,
                DifferenceKind.RANGE,
                DifferenceKind.NOT_IN_LAB_OS,
                DifferenceKind.NOT_IN_LAB_OS,
                DifferenceKind.NOT_IN_EARLIER_SYSTEM,
            )
        comparison.differences.map { it.earlier to it.labOs } shouldContainExactly
            listOf(
                "11.2" to "13.1",
                "g/L" to "g/dL",
                "low" to "normal",
                "120–155" to "12.0–15.5",
                "250" to null,
                "13.1" to null,
                null to "7.50",
            )
        comparison.differences.last().parameterCode shouldBe "TLC"
    }

    @Test
    @Verifies("REQ-QUAL-011")
    fun `a test not validated is listed once and not compared, and a sensitive test's values are never copied`() {
        val pending = bloodCount.copy(validated = false)
        val sensitive =
            ComparableTest(OTHER, "HIV", sensitive = true, validated = true, values = listOf(haemoglobin.copy(parameterCode = "HIV")))

        val comparison =
            ParallelRunRules.compare(
                listOf(row("HB", "9.9"), row("HIV", "Reactive", sample = OTHER, test = "HIV")),
                listOf(pending, sensitive),
            )

        comparison.differences.map { Triple(it.sampleId, it.kind, it.parameterCode) } shouldContainExactly
            listOf(
                Triple(OTHER, DifferenceKind.VALUE, "HIV"),
                Triple(SAMPLE, DifferenceKind.NOT_VALIDATED, null),
            )
        comparison.differences.first().let {
            it.earlier shouldBe null
            it.labOs shouldBe null
        }
    }

    private fun row(
        parameter: String,
        value: String,
        sample: String = SAMPLE,
        test: String = "CBC",
        unit: String? = null,
        flag: String? = null,
        low: String? = null,
        high: String? = null,
    ): EarlierValue = EarlierValue(sample, test, parameter, value, unit, flag, low?.let(::BigDecimal), high?.let(::BigDecimal))

    private companion object {
        const val SAMPLE = "0000123455"
        const val OTHER = "0000123463"
        const val UNKNOWN = "0000999993"
    }
}
