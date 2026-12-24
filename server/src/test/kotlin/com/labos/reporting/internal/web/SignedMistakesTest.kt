package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.reporting.internal.domain.PatientCorrectedSinceValidation
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.csrfToken
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID

/**
 * The ways back from a report signed by mistake (ADR-141): voiding one for the wrong patient, taking
 * off a test that should never have been on it, and calling off an amendment that changed nothing.
 * Invented patients and values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class SignedMistakesTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val results: TestResults,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-REPT-038", "REQ-ORDR-022", "REQ-RSLT-031")
        fun `a report signed for the wrong patient is voided, its visit moves, and it is signed afresh for the right one`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val right = labs.patient(desk)
            val report = reports.ready(lab, labs.patient(desk))
            void(signatory, report.id, WRONG_PATIENT).andExpect { refused("REPORTING_REPORT_NOT_VOIDABLE") }
            reports.sign(lab, report.id)

            move(signatory, report.visitId, right).andExpect { refused("REPORTING_VISIT_REPORT_SIGNED") }
            void(lab.bench, report.id, WRONG_PATIENT).andExpect { status { isForbidden() } }
            void(signatory, report.id, " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].code") { value("Required") }
            }
            void(signatory, report.id, WRONG_PATIENT).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("ready") }
                jsonPath("$.authorisedAt") { doesNotExist() }
                jsonPath("$.versions[0].status") { value("voided") }
                jsonPath("$.versions[0].voidReason") { value(WRONG_PATIENT) }
            }
            labs.itemStatuses(desk, report.visitId) shouldBe listOf("technically_validated")
            verificationPage(details(signatory, report.id), 0).andExpect { content { string(containsString("Voided")) } }

            move(signatory, report.visitId, right).andExpect {
                status { isCreated() }
                jsonPath("$.patient.id") { value(right.toString()) }
                jsonPath("$.patientMoves[0].reason") { value(WRONG_PATIENT) }
            }
            // Who the values are about has changed, so the bench sees each test again before anyone signs.
            val test = testResults(signatory, report.id).single()
            results.awaitDetails(lab.bench, test) { "patientCorrected" in it }
            shouldThrow<PatientCorrectedSinceValidation> { reports.prepare(lab, listOf(report.id), interim = false) }
            post(signatory, "$REPORTS/${report.id}/test-returns", mapOf("reason" to WRONG_PATIENT, "testResultIds" to listOf(test)))
                .andExpect { status { isOk() } }
            validateAgain(lab, test)
            await().atMost(WAIT).until { JsonPath.read<String>(details(signatory, report.id), "$.status") == "ready" }
            val second = reports.sign(lab, report.id)

            val signed = details(signatory, report.id)
            JsonPath.read<List<String>>(signed, "$.versions[*].status") shouldBe listOf("voided", "authorised")
            JsonPath.read<List<Int>>(signed, "$.versions[*].number") shouldBe listOf(1, 2)
            RenderedPdf.of(pdf(signatory, report.id, second)).text shouldContain "This report replaces version 1, which the lab has voided."
            labs.audited(lab.tenant, "reporting") shouldContainAll listOf("reporting.report.voided")
            labs.audited(lab.tenant, "orders") shouldContainAll listOf("orders.visit.moved")
        }

        @Test
        @Verifies("REQ-REPT-039")
        fun `an amendment withdraws a test for good, and the next version says so and why`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val report = signedWithBoth(lab, labs.patient(desk))
            val tests = testResults(signatory, report)

            amend(signatory, report, reopened = tests.take(1), withdrawn = tests).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("withdrawnTestResultIds") }
                jsonPath("$.errors[0].code") { value("Duplicate") }
            }
            amend(signatory, report, withdrawn = tests).andExpect { jsonPath("$.errors[0].code") { value("EveryTest") } }
            amend(signatory, report, withdrawn = tests.drop(1)).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("ready") }
                jsonPath("$.tests.length()") { value(1) }
            }
            val visit = UUID.fromString(JsonPath.read(details(signatory, report), "$.visitId"))
            mvc.get("/api/v1/orders/visits/$visit") { with(desk) }.andExpect {
                jsonPath("$.items[1].status") { value("cancelled") }
                jsonPath("$.items[1].withdrawn") { value(true) }
                jsonPath("$.items[1].cancelReason") { value(REASON) }
            }
            callOff(signatory, report).andExpect { refused("REPORTING_AMENDMENT_CHANGED") }

            RenderedPdf.of(pdf(signatory, report, reports.sign(lab, report))).text.let {
                it shouldContain "AMENDED REPORT"
                it shouldContain "Tests withdrawn by the lab"
                it shouldContain "Reason: $REASON"
            }
        }

        @Test
        @Verifies("REQ-REPT-040")
        fun `an amendment that changed nothing is called off once its tests are validated again`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val report = reports.ready(lab, labs.patient(desk))
            callOff(signatory, report.id).andExpect { refused("REPORTING_REPORT_NOT_BEING_AMENDED") }
            reports.sign(lab, report.id)
            val test = testResults(signatory, report.id).single()

            amend(signatory, report.id, reopened = listOf(test)).andExpect { status { isOk() } }
            callOff(signatory, report.id).andExpect { refused("REPORTING_AMENDMENT_CHANGED") }
            validateAgain(lab, test)
            await().atMost(WAIT).until { JsonPath.read<String>(details(signatory, report.id), "$.status") == "ready" }
            callOff(signatory, report.id).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("authorised") }
                jsonPath("$.amendment") { doesNotExist() }
                jsonPath("$.versions.length()") { value(1) }
                jsonPath("$.versions[0].status") { value("authorised") }
            }
            labs.itemStatuses(desk, report.visitId) shouldBe listOf("authorised")
        }

        @Test
        @Verifies("REQ-REPT-041")
        fun `a report being amended goes out as an interim, and the version completing it still says why it was amended`() {
            val lab = reports.lab()
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val report = signedWithBoth(lab, labs.patient(labs.staff(lab.tenant, StandardRole.FRONT_DESK)))
            val (cbc, abo) = testResults(signatory, report)

            amend(signatory, report, reopened = listOf(abo)).andExpect { status { isOk() } }
            RenderedPdf.of(pdf(signatory, report, reports.sign(lab, report, interim = true))).text.let {
                it shouldContain "INTERIM REPORT"
                it shouldContain "This report replaces version 1. Reason: $REASON"
                it shouldContain "Tests to follow"
            }
            JsonPath.read<Int>(details(signatory, report), "$.interimVersion") shouldBe 2

            validateAgain(lab, abo)
            await().atMost(WAIT).until { JsonPath.read<String>(details(signatory, report), "$.status") == "ready" }
            RenderedPdf.of(pdf(signatory, report, reports.sign(lab, report))).text.let {
                it shouldContain "FINAL REPORT"
                it shouldContain "Reason: $REASON"
                it shouldNotContain "Tests to follow"
            }
            testResults(signatory, report) shouldBe listOf(cbc, abo)
        }

        /** A signed report of the CBC and ABO, both validated. */
        private fun signedWithBoth(
            lab: ResultsLab,
            patient: UUID,
        ): UUID {
            val draft = reports.draft(lab, patient)
            results.enter(lab.bench, draft.abo, "ABO", version = 1, value = "B").andExpect { status { isOk() } }
            results.validate(lab.bench, draft.abo, version = 2).andExpect { status { isOk() } }
            reports.awaitReady(lab)
            reports.sign(lab, draft.id)
            return draft.id
        }

        /** Validates reopened [test] again, its values as they were. */
        private fun validateAgain(
            lab: ResultsLab,
            test: UUID,
        ) {
            val body =
                mvc
                    .get("/api/v1/results/test-results/$test") { with(lab.bench) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString
            results.validate(lab.bench, test, version = JsonPath.read(body, "$.version")).andExpect { status { isOk() } }
        }

        private fun amend(
            staff: RequestPostProcessor,
            report: UUID,
            reopened: List<UUID> = emptyList(),
            withdrawn: List<UUID> = emptyList(),
        ): ResultActionsDsl =
            post(
                staff,
                "$REPORTS/$report/amendment",
                mapOf("reason" to REASON, "testResultIds" to reopened, "withdrawnTestResultIds" to withdrawn),
            )

        private fun callOff(
            staff: RequestPostProcessor,
            report: UUID,
        ): ResultActionsDsl =
            mvc.delete("$REPORTS/$report/amendment") {
                with(staff)
                with(csrfToken())
            }

        private fun void(
            staff: RequestPostProcessor,
            report: UUID,
            reason: String,
        ): ResultActionsDsl = post(staff, "$REPORTS/$report/voiding", mapOf("reason" to reason))

        private fun move(
            staff: RequestPostProcessor,
            visit: UUID,
            patient: UUID,
        ): ResultActionsDsl =
            post(staff, "/api/v1/orders/visits/$visit/patient-moves", mapOf("patientId" to patient, "reason" to WRONG_PATIENT))

        private fun post(
            staff: RequestPostProcessor,
            path: String,
            body: Any,
        ): ResultActionsDsl =
            mvc.post(path) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isConflict() }
            jsonPath("$.code") { value(code) }
        }

        private fun testResults(
            staff: RequestPostProcessor,
            report: UUID,
        ): List<UUID> = JsonPath.read<List<String>>(details(staff, report), "$.tests[*].testResultId").map(UUID::fromString)

        private fun details(
            staff: RequestPostProcessor,
            report: UUID,
        ): String =
            mvc
                .get("$REPORTS/$report") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private fun pdf(
            staff: RequestPostProcessor,
            report: UUID,
            version: UUID,
        ): ByteArray =
            mvc
                .get("$REPORTS/$report/versions/$version/pdf") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsByteArray

        /** The verification page of the version at [index] of [details]' versions. */
        private fun verificationPage(
            details: String,
            index: Int,
        ): ResultActionsDsl =
            mvc.get("/r/" + JsonPath.read<String>(details, "$.versions[$index].verificationUrl").substringAfterLast("/r/"))

        private companion object {
            const val REPORTS = "/api/v1/reporting/reports"
            const val WRONG_PATIENT = "Registered on a patient of the same name"
            const val REASON = "Done on the wrong sample"
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
