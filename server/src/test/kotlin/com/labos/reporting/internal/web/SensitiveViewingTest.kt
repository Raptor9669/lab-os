package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

/**
 * The release policy's restricted viewing (REQ-REPT-021, ADR-079): a sensitive test's values are seen
 * only by the signatories and the bench, and every time is audited. Invented patients and values,
 * placeholder ranges, the CBC standing in for an HIV test: not a medical report.
 */
@IntegrationTest
internal class SensitiveViewingTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val labs: TestLabs,
    ) {
        @Test
        @Verifies("REQ-REPT-021")
        fun `a sensitive test's values are withheld from the lab admin, and each view by the bench is audited`() {
            val lab = reports.lab(sensitive = true)
            val report = reports.ready(lab, labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK)))
            val version = reports.sign(lab, report.id)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val technologist = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            labs.audited(lab.tenant, "reporting") shouldNotContain VIEWED

            val withheld = mvc.get("$REPORTS/${report.id}") { with(admin) }.andReturn().response.contentAsString
            JsonPath.read<Boolean>(withheld, "$.sensitive") shouldBe true
            JsonPath.read<Boolean>(withheld, "$.restricted") shouldBe true
            JsonPath.read<List<Any>>(withheld, "$.tests[0].values") shouldBe emptyList()
            mvc.get("$REPORTS/${report.id}/preview") { with(admin) }.andExpect { status { isForbidden() } }
            mvc.get("$REPORTS/${report.id}/versions/$version/pdf") { with(admin) }.andExpect { status { isForbidden() } }
            val testResult = JsonPath.read<String>(withheld, "$.tests[0].testResultId")
            mvc.get("$RESULTS/$testResult") { with(admin) }.andExpect { status { isForbidden() } }
            labs.audited(lab.tenant, "reporting") shouldNotContain VIEWED
            labs.audited(lab.tenant, "results") shouldNotContain RESULT_VIEWED

            val shown = mvc.get("$REPORTS/${report.id}") { with(technologist) }.andReturn().response.contentAsString
            JsonPath.read<Boolean>(shown, "$.restricted") shouldBe false
            JsonPath.read<List<String>>(shown, "$.tests[0].values[*].value") shouldBe listOf("13.1", "7.50")
            mvc.get("$REPORTS/${report.id}/versions/$version/pdf") { with(technologist) }.andExpect { status { isOk() } }
            labs.audited(lab.tenant, "reporting").count { it == VIEWED } shouldBe 2
            mvc.get("$RESULTS/$testResult") { with(technologist) }.andExpect {
                status { isOk() }
                jsonPath("$.sensitive") { value(true) }
            }
            labs.audited(lab.tenant, "results") shouldContain RESULT_VIEWED
        }

        @Test
        @Verifies("REQ-REPT-021")
        fun `a report with no sensitive test shows the lab admin its values, and its views aren't audited`() {
            val lab = reports.lab()
            val report = reports.ready(lab, labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK)))
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)

            val body = mvc.get("$REPORTS/${report.id}") { with(admin) }.andReturn().response.contentAsString
            JsonPath.read<Boolean>(body, "$.sensitive") shouldBe false
            JsonPath.read<Boolean>(body, "$.restricted") shouldBe false
            JsonPath.read<List<String>>(body, "$.tests[0].values[*].value") shouldBe listOf("13.1", "7.50")
            labs.audited(lab.tenant, "reporting") shouldNotContain VIEWED
        }

        private companion object {
            const val REPORTS = "/api/v1/reporting/reports"
            const val RESULTS = "/api/v1/results/test-results"
            const val VIEWED = "reporting.report.viewed"
            const val RESULT_VIEWED = "results.test-result.viewed"
        }
    }
