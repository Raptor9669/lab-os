package com.labos.quality.internal.domain

import com.labos.catalog.TestId
import com.labos.instruments.AnalyzerId
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** What LIS verification makes of each value, and of a run (ADR-085): invented tests and values. */
@Verifies("REQ-QUAL-009")
class VerificationRulesTest {
    @Test
    fun `a value matches when stored as the analyzer sent it, less the spaces around it, and printed as reported`() {
        value(analyzer = " 9.8 ").outcome shouldBe ValueOutcome.MATCH
        value(analyzer = "9.80").outcome shouldBe ValueOutcome.MISMATCH
        value(analyzer = null).outcome shouldBe ValueOutcome.MISMATCH
        value(printed = "9.9").outcome shouldBe ValueOutcome.MISMATCH
    }

    @Test
    fun `a test no signed version printed is not printed, unless what was stored already differs`() {
        value(printedVersion = null).outcome shouldBe ValueOutcome.NOT_PRINTED
        value(analyzer = "10.1", printedVersion = null).outcome shouldBe ValueOutcome.MISMATCH
    }

    @Test
    fun `a version that printed the test without the value is a mismatch`() {
        value(printed = null).outcome shouldBe ValueOutcome.MISMATCH
    }

    @Test
    fun `a count printed in lakhs matches the value stored in thousands, and only that value`() {
        platelets(printed = "2,50,000", unit = "cells/cumm").outcome shouldBe ValueOutcome.MATCH
        platelets(printed = "2.50", unit = "lakhs/cumm").outcome shouldBe ValueOutcome.MATCH
        platelets(printed = "2.51", unit = "lakhs/cumm").outcome shouldBe ValueOutcome.MISMATCH
        // Printed as it is kept, with no display unit; and never the kept value under a unit that isn't its own.
        platelets(printed = "250", unit = "10³/µL").outcome shouldBe ValueOutcome.MATCH
        platelets(printed = "250", unit = "lakhs/cumm").outcome shouldBe ValueOutcome.MISMATCH
    }

    @Test
    fun `a run passes with 10 test types compared and every value matching`() {
        val ten = (1..10).map { value(test = TestId(UUID.randomUUID())) }

        VerificationRules.outcome(ten) shouldBe VerificationOutcome.PASSED
        VerificationRules.testTypes(ten) shouldBe 10
    }

    @Test
    fun `fewer than 10 test types compared is too few, and a test not printed doesn't count`() {
        val nine = (1..9).map { value(test = TestId(UUID.randomUUID())) }
        val unprinted = value(test = TestId(UUID.randomUUID()), printedVersion = null)

        VerificationRules.outcome(nine + unprinted) shouldBe VerificationOutcome.TOO_FEW_TESTS
        VerificationRules.testTypes(nine + unprinted) shouldBe 9
        VerificationRules.outcome(nine.map { it.copy(testId = TEST) }) shouldBe VerificationOutcome.TOO_FEW_TESTS
    }

    @Test
    fun `a single mismatch fails the run, however many test types it compared`() {
        val ten = (1..10).map { value(test = TestId(UUID.randomUUID())) }

        VerificationRules.outcome(ten + value(printed = "9.9")) shouldBe VerificationOutcome.FAILED
    }

    @Test
    fun `the next verification is due six months after the last one that passed`() {
        VerificationRules.nextDue(LocalDate.of(2026, 6, 30)) shouldBe LocalDate.of(2026, 12, 30)
        VerificationRules.nextDue(LocalDate.of(2026, 8, 31)) shouldBe LocalDate.of(2027, 2, 28)
    }

    private fun value(
        test: TestId = TEST,
        analyzer: String? = "9.8",
        printed: String? = "9.8",
        printedVersion: Int? = 1,
    ): VerifiedValue =
        VerifiedValue(
            testResultId = UUID.randomUUID(),
            testId = test,
            testCode = "CBC",
            testName = "Complete blood count",
            sampleId = "2612160001",
            validatedAt = AT,
            parameterCode = "HB",
            parameterName = "Haemoglobin",
            analyzerId = AnalyzerId(UUID.randomUUID()),
            analyzer = analyzer?.let { AnalyzerReading(it, "g/dL", AT) },
            stored = StoredReading("9.8", "9.8", "g/dL"),
            printed = printedVersion?.let { PrintedReading(it, AT, printed, printed?.let { "g/dL" }) },
        )

    private fun platelets(
        printed: String,
        unit: String,
    ): VerifiedValue =
        value(analyzer = "250").copy(
            stored = StoredReading("250", "250", "10*3/uL"),
            printed = PrintedReading(1, AT, printed, unit),
        )

    private companion object {
        val TEST = TestId(UUID.randomUUID())
        val AT: Instant = Instant.parse("2026-12-16T05:00:00Z")
    }
}
