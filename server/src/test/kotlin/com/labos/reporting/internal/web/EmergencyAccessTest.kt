package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.ReadyReport
import com.labos.test.ResultsLab
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/**
 * Opening a sensitive result in an emergency (ADR-116): by the lab admin, whose role withholds its
 * values, with a reason, for an hour, and reviewed by someone else. Invented patients and values.
 */
@IntegrationTest
internal class EmergencyAccessTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-PLAT-028")
        fun `the lab admin opens one restricted report for an hour, to see and never to copy, and each view is audited`() {
            val lab = reports.lab(sensitive = true)
            val report = sensitiveReport(lab)
            val version = reports.sign(lab, report.id)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            restricted(admin, report) shouldBe true

            open(admin, "report", report.id, "  Too short  ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PLATFORM_EMERGENCY_ACCESS_INVALID") }
            }
            open(admin, "report", report.id).andExpect {
                status { isCreated() }
                jsonPath("$.visitNumber") { exists() }
                jsonPath("$.reviewable") { value(false) }
            }

            restricted(admin, report) shouldBe false
            mvc.get("$REPORTS/${report.id}/versions/$version/pdf") { with(admin) }.andExpect { status { isOk() } }
            mvc.get("$REPORTS/${report.id}/versions/$version/letterhead-copy") { with(admin) }.andExpect { status { is4xxClientError() } }
            labs.audited(lab.tenant, "reporting").count { it == "reporting.report.viewed" } shouldBe 2

            // It opens that record to that person only: not the test result behind it, nor to another admin.
            val testResult = testResult(admin, report)
            mvc.get("$RESULTS/$testResult") { with(admin) }.andExpect { status { isForbidden() } }
            restricted(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), report) shouldBe true

            TestDatabase.executeAsOwner(
                """
                update platform.emergency_access
                   set opened_at = opened_at - interval '61 minutes', expires_at = expires_at - interval '61 minutes'
                 where tenant_id = '${lab.tenant.tenantId.value}'
                """,
            )
            restricted(admin, report) shouldBe true
            mvc.get("$REPORTS/${report.id}/versions/$version/pdf") { with(admin) }.andExpect { status { isForbidden() } }
        }

        @Test
        @Verifies("REQ-PLAT-028")
        fun `a restricted test result opens in an emergency, and someone else reviews it once`() {
            val lab = reports.lab(sensitive = true)
            val report = sensitiveReport(lab)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val quality = labs.staff(lab.tenant, StandardRole.QUALITY_MANAGER)
            val testResult = testResult(admin, report)

            val access = open(admin, "test-result", testResult).andExpect { status { isCreated() } }.id()
            mvc.get("$RESULTS/$testResult") { with(admin) }.andExpect { status { isOk() } }
            labs.audited(lab.tenant, "results") shouldContain "results.test-result.viewed"

            mvc.get(ACCESSES) { with(quality) }.andExpect {
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].reviewable") { value(true) }
                jsonPath("$.items[0].reason") { value(REASON) }
            }
            review(admin, access).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_EMERGENCY_ACCESS_OWN") }
            }
            review(quality, access, note = " ").andExpect { status { isBadRequest() } }
            review(quality, access).andExpect {
                status { isOk() }
                jsonPath("$.justified") { value(true) }
                jsonPath("$.reviewedByName") { exists() }
            }
            review(quality, access).andExpect { jsonPath("$.code") { value("PLATFORM_EMERGENCY_ACCESS_REVIEWED") } }
            labs.audited(lab.tenant, "platform.emergency-access") shouldContainExactly
                listOf("platform.emergency-access.opened", "platform.emergency-access.reviewed")
        }

        @Test
        @Verifies("REQ-PLAT-028")
        fun `only a restricted record of the lab opens, to someone whose role withholds it`() {
            val lab = reports.lab(sensitive = true)
            val report = sensitiveReport(lab)
            val both = labs.tenants.addStaff(lab.tenant, StandardRole.LAB_ADMIN, StandardRole.SIGNATORY)
            open(labs.signIn.asStaff(lab.tenant, both), "report", report.id).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_EMERGENCY_ACCESS_NOT_NEEDED") }
            }
            open(labs.staff(lab.tenant, StandardRole.FRONT_DESK), "report", report.id).andExpect { status { isForbidden() } }

            val other = reports.lab()
            val ordinary = sensitiveReport(other)
            val elsewhere = labs.staff(other.tenant, StandardRole.LAB_ADMIN)
            open(elsewhere, "report", report.id).andExpect { status { isNotFound() } }
            open(elsewhere, "report", ordinary.id).andExpect { status { isNotFound() } }
            labs.audited(other.tenant, "platform") shouldNotContain "platform.emergency-access.opened"
        }

        private fun sensitiveReport(lab: ResultsLab): ReadyReport =
            reports.ready(lab, labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK)))

        private fun details(
            staff: RequestPostProcessor,
            report: ReadyReport,
        ): String =
            mvc.get("$REPORTS/${report.id}") { with(staff) }.andExpect { status { isOk() } }.andReturn().response.contentAsString

        private fun restricted(
            staff: RequestPostProcessor,
            report: ReadyReport,
        ): Boolean = JsonPath.read(details(staff, report), "$.restricted")

        private fun testResult(
            staff: RequestPostProcessor,
            report: ReadyReport,
        ): UUID = UUID.fromString(JsonPath.read(details(staff, report), "$.tests[0].testResultId"))

        private fun open(
            staff: RequestPostProcessor,
            kind: String,
            record: UUID,
            reason: String = REASON,
        ): ResultActionsDsl = post(staff, ACCESSES, mapOf("recordKind" to kind, "recordId" to record, "reason" to reason))

        private fun review(
            staff: RequestPostProcessor,
            access: UUID,
            note: String = "The doctor's call is on the log",
        ): ResultActionsDsl = post(staff, "$ACCESSES/$access/review", mapOf("justified" to true, "note" to note))

        private fun post(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, Any>,
        ): ResultActionsDsl =
            mvc.post(path) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val ACCESSES = "/api/v1/platform/emergency-accesses"
            const val REPORTS = "/api/v1/reporting/reports"
            const val RESULTS = "/api/v1/results/test-results"
            const val REASON = "A doctor needs the result for surgery now"
        }
    }
