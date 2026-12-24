package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.reporting.internal.domain.PatientCorrectedSinceValidation
import com.labos.reporting.internal.domain.SigningHelperNotConnected
import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.TestResults.Companion.TEST_RESULTS
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/**
 * A corrected patient record, from the desk to the report (ADR-103). Invented patients and values,
 * placeholder ranges: haemoglobin 12 to 15.5 for women and 13 to 17 for men.
 */
@IntegrationTest
internal class PatientCorrectionTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val reports: TestReports,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-ORDR-016", "REQ-RSLT-021", "REQ-REPT-027")
        fun `a corrected sex reaches the visit, open values are read again, and a validated test isn't signed until it is too`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val tube = instruments.acceptedSample(lab.tenant, lab.cbc, lab.abo, patient = patient)
            val tests = results.await(lab.bench, tube.sampleId, count = 2)
            val cbc = tests.getValue("CBC")
            val abo = tests.getValue("ABO")
            results.enter(lab.bench, cbc, "HB", version = 1, value = "12.5").andExpect {
                status { isOk() }
                jsonPath("$.results[0].value.flag") { value("normal") }
            }
            results.enter(lab.bench, cbc, "TLC", version = 2, value = "7.50").andExpect { status { isOk() } }
            results.enter(lab.bench, abo, "ABO", version = 1, value = "B Positive").andExpect { status { isOk() } }
            results.validate(lab.bench, abo, version = 2).andExpect { status { isOk() } }
            val visit = UUID.fromString(JsonPath.read(result(lab.bench, cbc), "$.visitId"))

            // The desk had taken a man down as a woman.
            correct(desk, patient, mapOf("fullName" to "Corrected Patient", "sex" to "male", "reason" to "Sex chosen wrongly at the desk"))
                .andExpect { status { isOk() } }

            // The value entered reads low for a man: a revision of its own says why, and the value is the same.
            val reread = results.awaitDetails(lab.bench, cbc) { JsonPath.read<List<Any>>(it, "$.results[0].revisions").size == 2 }
            JsonPath.read<String>(reread, "$.patientSex") shouldBe "male"
            JsonPath.read<String>(reread, "$.results[0].value.flag") shouldBe "low"
            JsonPath.read<String>(reread, "$.results[0].value.reportedValue") shouldBe "12.5"
            JsonPath.read<String>(reread, "$.results[0].revisions[1].reason") shouldBe
                "The patient, or their sex, birth date or pregnancy, was corrected"
            // A range for any sex reads the same, so that value has no new revision.
            JsonPath.read<List<Any>>(reread, "$.results[1].revisions") shouldHaveSize 1
            mvc.get("/api/v1/orders/visits/$visit") { with(desk) }.andExpect {
                jsonPath("$.patient.sex") { value("male") }
                jsonPath("$.patient.fullName") { value("Corrected Patient") }
            }

            // The validated test isn't changed: it says so, and its report isn't signed while it does.
            val stale = results.awaitDetails(lab.bench, abo) { JsonPath.read<Map<String, Any>>(it, "$").containsKey("patientCorrected") }
            JsonPath.read<String>(stale, "$.status") shouldBe "validated"
            JsonPath.read<String>(stale, "$.patientSex") shouldBe "female"
            results.validate(lab.bench, cbc, version = JsonPath.read(reread, "$.version")).andExpect { status { isOk() } }
            val report = reports.awaitReady(lab)
            shouldThrow<PatientCorrectedSinceValidation> { reports.prepare(lab, listOf(report.id), interim = false) }

            // Sent back to the bench, it is read against the corrected details and validated again.
            mvc
                .post("/api/v1/reporting/reports/${report.id}/test-returns") {
                    send(lab.bench, mapOf("reason" to "Patient's sex corrected", "testResultIds" to listOf(abo)))
                    header("Idempotency-Key", UUID.randomUUID())
                }.andExpect { status { isOk() } }
            val reopened = result(lab.bench, abo)
            JsonPath.read<String>(reopened, "$.patientSex") shouldBe "male"
            JsonPath.read<Map<String, Any>>(reopened, "$").containsKey("patientCorrected") shouldBe false
            results.validate(lab.bench, abo, version = JsonPath.read(reopened, "$.version")).andExpect { status { isOk() } }
            reports.awaitReady(lab)
            // Nothing about the patient stops the signing now: only the helper this test doesn't connect.
            shouldThrow<SigningHelperNotConnected> { reports.prepare(lab, listOf(report.id), interim = false) }

            labs.audited(lab.tenant, "orders") shouldContain "orders.visit.patient-corrected"
            labs.audited(lab.tenant, "results").filter { it == "results.test-result.reread" } shouldHaveSize 2
            labs.audited(lab.tenant, "results").filter { it == "results.test-result.patient-corrected" } shouldHaveSize 1
        }

        @Test
        @Verifies("REQ-CATL-021", "REQ-RSLT-021")
        fun `a value calculated by sex and age is worked out again when the patient is corrected`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val test = labs.pricedTest(lab.tenant, "BYSEX", 30_000, parameters = TestCatalog.CALCULATED_BY_SEX)
            val tube = instruments.acceptedSample(lab.tenant, test, patient = patient)
            val id = results.await(lab.bench, tube.sampleId, count = 1).getValue("BYSEX")
            results.enter(lab.bench, id, "A", version = 1, value = "12.0").andExpect {
                jsonPath("$.results[1].value.reportedValue") { value("24.0") }
            }

            correct(desk, patient, mapOf("fullName" to "Corrected Patient", "sex" to "male", "reason" to "Sex chosen wrongly at the desk"))
                .andExpect { status { isOk() } }

            val again = results.awaitDetails(lab.bench, id) { JsonPath.read<List<Any>>(it, "$.results[1].revisions").size == 2 }
            JsonPath.read<String>(again, "$.results[1].value.reportedValue") shouldBe "36.0"
            JsonPath.read<String>(again, "$.results[1].value.source") shouldBe "calculated"
            JsonPath.read<String>(again, "$.results[1].value.reason") shouldBe
                "The patient, or their sex, birth date or pregnancy, was corrected"
        }

        private fun correct(
            staff: RequestPostProcessor,
            patient: UUID,
            correction: Map<String, Any>,
        ) = mvc.put("/api/v1/identity/patients/$patient/identity") { send(staff, correction) }

        private fun result(
            staff: RequestPostProcessor,
            test: UUID,
        ): String =
            mvc
                .get("$TEST_RESULTS/$test") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.send(
            staff: RequestPostProcessor,
            body: Any,
        ) {
            with(staff)
            with(csrfToken())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }
    }
