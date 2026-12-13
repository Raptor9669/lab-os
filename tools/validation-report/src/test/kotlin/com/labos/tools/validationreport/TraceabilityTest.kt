package com.labos.tools.validationreport

import com.labos.testkit.RequirementResult
import com.labos.testkit.RequirementResult.Status
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class TraceabilityTest {
    private val requirements =
        listOf(
            requirement("REQ-PLAT-001", Risk.HIGH),
            requirement("REQ-PLAT-002", Risk.HIGH),
            requirement("REQ-PLAT-003", Risk.MEDIUM),
            requirement("REQ-PLAT-004", Risk.HIGH, Verification.MANUAL),
            requirement("REQ-PLAT-005", Risk.LOW),
        )

    @Test
    fun `each requirement's coverage follows from its tests`() {
        val traceability =
            Traceability(
                Registry(requirements, emptyList()),
                listOf(
                    result("REQ-PLAT-001", Status.PASSED),
                    result("REQ-PLAT-001", Status.PASSED),
                    result("REQ-PLAT-002", Status.FAILED),
                    result("REQ-PLAT-002", Status.PASSED),
                    result("REQ-PLAT-005", Status.ABORTED),
                ),
            )

        traceability.rows.associate { it.requirement.id to it.coverage } shouldBe
            mapOf(
                "REQ-PLAT-001" to Coverage.VERIFIED,
                "REQ-PLAT-002" to Coverage.FAILING,
                "REQ-PLAT-003" to Coverage.NOT_COVERED,
                "REQ-PLAT-004" to Coverage.MANUAL,
                "REQ-PLAT-005" to Coverage.NOT_COVERED,
            )
    }

    @Test
    fun `failing tests, uncovered high-risk requirements, unknown IDs and registry problems fail the build`() {
        val traceability =
            Traceability(
                Registry(requirements, listOf("plat.yaml: REQ-PLAT-009 has no title")),
                listOf(result("REQ-PLAT-002", Status.FAILED), result("REQ-PLAT-404", Status.PASSED)),
            )

        traceability.problems shouldContainExactlyInAnyOrder
            listOf(
                "plat.yaml: REQ-PLAT-009 has no title",
                "REQ-PLAT-404 is not in the registry, but 1 test(s) name it: com.labos.ExampleTest#REQ-PLAT-404",
                "REQ-PLAT-002 has 1 failing test(s)",
                "REQ-PLAT-001 is high-risk and has no passing automated test",
            )
    }

    @Test
    fun `uncovered medium and low-risk requirements and manual ones don't fail the build`() {
        val traceability =
            Traceability(
                Registry(requirements, emptyList()),
                listOf(result("REQ-PLAT-001", Status.PASSED), result("REQ-PLAT-002", Status.PASSED)),
            )

        traceability.problems.shouldBeEmpty()
    }

    @Test
    fun `the report lists every requirement and the tests behind it`() {
        val report =
            MarkdownReport.render(
                Traceability(Registry(requirements, emptyList()), listOf(result("REQ-PLAT-001", Status.PASSED))),
            )

        report shouldContain "**5 requirements:** 1 verified, 0 failing, 3 no passing test, 1 manual, recorded at release"
        report shouldContain "| REQ-PLAT-001 | Title of REQ-PLAT-001 | high | automated | 1 | 0 | Verified |"
        report shouldContain "| REQ-PLAT-004 | Title of REQ-PLAT-004 | high | manual | 0 | 0 | Manual, recorded at release |"
        report shouldContain "- passed: `com.labos.ExampleTest#REQ-PLAT-001`"
        report shouldContain "## Problems\n\n- REQ-PLAT-002 is high-risk and has no passing automated test"
    }

    private fun requirement(
        id: String,
        risk: Risk,
        verify: Verification = Verification.AUTOMATED,
    ) = Requirement(id, "Title of $id", "Statement of $id", listOf("guide §13.1"), risk, verify)

    private fun result(
        id: String,
        status: Status,
    ) = RequirementResult(id, "com.labos.ExampleTest#$id", status)
}
