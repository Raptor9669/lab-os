package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.reporting.internal.domain.RangesCorrectedSinceValidation
import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID

/**
 * The signed reports a corrected record or an undone merge leaves behind (REQ-REPT-033, ADR-103,
 * ADR-059). Invented patients and values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class OutdatedReportsTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val tenants: TestTenants,
        private val reports: TestReports,
        private val results: TestResults,
        private val catalog: TestCatalog,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-REPT-033")
        fun `a signed report whose patient is corrected is listed until a signatory keeps it as signed or amends it`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val report = reports.ready(lab, patient)
            val version = reports.sign(lab, report.id)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            listed(signatory) shouldBe emptyList()

            correct(desk, patient, name = "Corrected Patient", sex = "female")
            val found = awaitListed(signatory, listOf("patient_details"))
            found["versionId"] shouldBe version.toString()
            found["reportId"] shouldBe report.id.toString()
            found["patientName"] shouldBe "Corrected Patient"
            found["version"] shouldBe 1

            // Only those who amend reports see or decide it, and no lab another's.
            mvc.get(OUTDATED) { with(desk) }.andExpect { status { isForbidden() } }
            keep(desk, version, 1, "Spelling only").andExpect { status { isForbidden() } }
            val elsewhere = labs.staff(tenants.create(), StandardRole.SIGNATORY)
            listed(elsewhere) shouldBe emptyList()
            keep(elsewhere, version, 1, "Spelling only").andExpect { status { isNotFound() } }

            keep(signatory, version, 1, "  ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("REPORTING_KEPT_REASON_INVALID") }
                jsonPath("$.errors[0].code") { value("Required") }
            }
            keep(signatory, version, 1, "Spelling only: the patient has the report they need").andExpect { status { isNoContent() } }
            listed(signatory) shouldBe emptyList()
            keep(signatory, version, 1, "Spelling only").andExpect { status { isPreconditionFailed() } }

            // Its sex is corrected next: the values were read as a woman's, so it is listed again.
            correct(desk, patient, name = "Corrected Patient", sex = "male")
            awaitListed(signatory, listOf("patient_details"))["version"] shouldBe 3
            mvc
                .post("/api/v1/reporting/reports/${report.id}/amendment") {
                    send(signatory, mapOf("reason" to "Patient's sex corrected", "testResultIds" to emptyList<UUID>()))
                    header("Idempotency-Key", UUID.randomUUID())
                }.andExpect { status { isOk() } }
            listed(signatory) shouldBe emptyList()

            labs.audited(lab.tenant, "reporting") shouldContainAll listOf("reporting.report.outdated", "reporting.report.kept-as-signed")
        }

        @Test
        @Verifies("REQ-REPT-033")
        fun `a signed report showing another person's earlier results is listed once the merge is undone, until they are merged again`() {
            val lab = reports.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            mvc
                .put("/api/v1/reporting/report-settings") {
                    send(admin, mapOf("earlierResults" to 2))
                    header("If-Match", "\"0\"")
                }.andExpect { status { isOk() } }
            val kept = labs.patient(desk)
            val other = labs.patient(desk)
            reports.sign(lab, reports.ready(lab, other, values = listOf("HB" to "11.4", "TLC" to "6.20")).id)
            val merge = labs.merge(admin, kept, other)
            val version = reports.sign(lab, reports.ready(lab, kept).id)

            undo(admin, merge)
            awaitListed(signatory, listOf("earlier_results"))["versionId"] shouldBe version.toString()

            labs.merge(admin, kept, other)
            await().atMost(WAIT).until { listed(signatory).isEmpty() }
        }

        @Test
        @Verifies("REQ-RSLT-035")
        fun `a report read against a corrected range isn't signed until its test is, and one already signed is listed as outdated`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val test = labs.pricedTest(lab.tenant, "RNG", 20_000L, parameters = TestCatalog.WRONG_RANGE)
            val values = listOf("HB" to "11.5")
            val signed = reports.ready(lab, labs.patient(desk), test, "RNG", values)
            val version = reports.sign(lab, signed.id)
            val waiting = reports.ready(lab, labs.patient(desk), test, "RNG", values)

            catalog.approveNewVersion(lab.tenant, test, testVersion = 2, name = "Corrected", parameters = TestCatalog.CORRECTED_RANGE)
            val affected = results.affected(signatory, test).andReturn().response.contentAsString
            val ids = JsonPath.read<List<String>>(affected, "$.items[*].test.id").map(UUID::fromString)
            ids.size shouldBe 2
            results
                .correctRanges(signatory, test, UUID.fromString(JsonPath.read(affected, "$.versionId")), ids, "Typed 11 for 12")
                .andExpect {
                    status { isCreated() }
                    jsonPath("$.toSendBack") { value(2) }
                }

            awaitListed(signatory, listOf("reference_ranges"))["versionId"] shouldBe version.toString()
            shouldThrow<RangesCorrectedSinceValidation> { reports.prepare(lab, listOf(waiting.id), interim = false) }

            val ofWaiting = JsonPath.read<List<String>>(affected, "$.items[?(@.test.visitId == '${waiting.visitId}')].test.id").single()
            mvc
                .post("/api/v1/reporting/reports/${waiting.id}/test-returns") {
                    send(signatory, mapOf("reason" to "Read against the corrected range", "testResultIds" to listOf(ofWaiting)))
                    header("Idempotency-Key", UUID.randomUUID())
                }.andExpect { status { isOk() } }
            val reread = results.awaitDetails(lab.bench, UUID.fromString(ofWaiting)) { true }
            JsonPath.read<String>(reread, "$.results[0].value.flag") shouldBe "low"
        }

        private fun undo(
            admin: RequestPostProcessor,
            merge: UUID,
        ) = mvc
            .post("/api/v1/identity/patient-merges/$merge/undo") {
                send(admin, mapOf("reason" to "Two people after all"))
            }.andExpect { status { is2xxSuccessful() } }

        private fun correct(
            desk: RequestPostProcessor,
            patient: UUID,
            name: String,
            sex: String,
        ) = mvc
            .put("/api/v1/identity/patients/$patient/identity") {
                send(desk, mapOf("fullName" to name, "sex" to sex, "reason" to "Taken down wrongly at the desk"))
            }.andExpect { status { isOk() } }

        private fun keep(
            staff: RequestPostProcessor,
            version: UUID,
            at: Int,
            reason: String,
        ): ResultActionsDsl =
            mvc.post("$OUTDATED/$version/keep") {
                send(staff, mapOf("reason" to reason))
                header("If-Match", "\"$at\"")
            }

        /** The one report listed for [staff], once it is, for [reasons]. */
        private fun awaitListed(
            staff: RequestPostProcessor,
            reasons: List<String>,
        ): Map<String, Any> {
            await().atMost(WAIT).until { listed(staff).map { it["reasons"] } == listOf(reasons) }
            return listed(staff).single()
        }

        private fun listed(staff: RequestPostProcessor): List<Map<String, Any>> =
            JsonPath.read(
                mvc
                    .get(OUTDATED) { with(staff) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
                "$.items",
            )

        private fun MockHttpServletRequestDsl.send(
            staff: RequestPostProcessor,
            body: Any,
        ) {
            with(staff)
            with(csrfToken())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }

        private companion object {
            const val OUTDATED = "/api/v1/reporting/outdated-reports"
            val WAIT: Duration = Duration.ofSeconds(20)
        }
    }
