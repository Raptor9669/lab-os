package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.ReadyReport
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.TestResults.Companion.TEST_RESULTS
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID

/**
 * Sending a validated test back to the bench before its report is signed (ADR-101). Invented
 * patients and values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class TestReturnsTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val results: TestResults,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-REPT-026", "REQ-RSLT-020")
        fun `a validated test goes back to the bench before signing, with a reason the bench sees, and never once signed`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val report = reports.ready(lab, labs.patient(desk))
            val test = UUID.fromString(JsonPath.read(details(signatory, report), "$.tests[0].testResultId"))

            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            sendBack(admin, report, listOf(test), REASON).andExpect { status { isForbidden() } }
            sendBack(lab.bench, report, listOf(UUID.randomUUID()), " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("REPORTING_TEST_RETURN_INVALID") }
                jsonPath("$.errors[?(@.field == 'reason')].code") { value("Required") }
                jsonPath("$.errors[?(@.field == 'testResultIds')].code") { value("NotOnReport") }
            }

            // In one step the test waits for validation again and the report is a draft: nothing is left to sign.
            sendBack(lab.bench, report, listOf(test), " $REASON ").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("draft") }
                jsonPath("$.validatedCount") { value(0) }
            }
            labs.itemStatuses(desk, report.visitId) shouldBe listOf("resulted")
            val reopened = result(lab.bench, test)
            JsonPath.read<String>(reopened, "$.status") shouldBe "to-validate"
            JsonPath.read<String>(reopened, "$.reopened.reason") shouldBe REASON
            JsonPath.read<String>(reopened, "$.results[0].value.reportedValue") shouldBe "13.1"
            // A test that isn't validated has nothing to send back.
            sendBack(lab.bench, report, listOf(test), REASON).andExpect { jsonPath("$.errors[0].code") { value("NotOnReport") } }

            // The bench replaces the wrong value, with a reason, and validates the test again.
            val version = JsonPath.read<Int>(reopened, "$.version")
            results.enter(lab.bench, test, "HB", version = version, value = "12.4", reason = "Typed for the wrong sample").andExpect {
                status { isOk() }
            }
            results.validate(lab.bench, test, version = version + 1).andExpect { status { isOk() } }
            JsonPath.read<Map<String, Any>>(result(lab.bench, test), "$").containsKey("reopened") shouldBe false
            await().atMost(WAIT).until { JsonPath.read<String>(details(signatory, report), "$.status") == "ready" }

            // Once a signed version carries the test, it goes back only by an amendment.
            reports.sign(lab, report.id)
            sendBack(signatory, report, listOf(test), REASON).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_REPORT_SIGNED") }
            }
            labs.audited(lab.tenant, "reporting") shouldContainAll listOf("reporting.report.tests-returned")
            labs.audited(lab.tenant, "results") shouldContainAll listOf("results.test-result.reopened")
        }

        private fun sendBack(
            staff: RequestPostProcessor,
            report: ReadyReport,
            tests: List<UUID>,
            reason: String,
        ): ResultActionsDsl =
            mvc.post("$REPORTS/${report.id}/test-returns") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("reason" to reason, "testResultIds" to tests))
            }

        private fun details(
            staff: RequestPostProcessor,
            report: ReadyReport,
        ): String =
            mvc
                .get("$REPORTS/${report.id}") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private fun result(
            staff: RequestPostProcessor,
            test: UUID,
        ): String =
            mvc
                .get("$TEST_RESULTS/$test") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private companion object {
            const val REPORTS = "/api/v1/reporting/reports"
            const val REASON = "Haemoglobin was typed for the wrong sample"
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
