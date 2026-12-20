package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.web.ConsentScene
import com.labos.consent.internal.web.ConsentScenes
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.ReadyReport
import com.labos.test.ResultsLab
import com.labos.test.TestLabs
import com.labos.test.TestMessages
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.Duration
import java.util.UUID

/**
 * Amending signed reports (REQ-REPT-015, ADR-073): a signatory reopens one with a reason, the bench
 * corrects the tests sent back, and the version signed next replaces the old one, says why, and goes
 * to everyone who had it. Invented patients and values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class ReportAmendmentsTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val results: TestResults,
        private val scenes: ConsentScenes,
        private val labs: TestLabs,
        private val messages: TestMessages,
    ) {
        @Test
        @Verifies("REQ-REPT-015", "REQ-ORDR-014")
        fun `a signatory amends a signed report, the bench corrects it, and its next version replaces it for everyone who had it`() {
            val (scene, lab, parent) = patient()
            val report = reports.ready(lab, scene.patient)
            val first = reports.sign(lab, report.id)
            awaitMessage(scene.mobile, READY)
            awaitItemStatus(scene.desk, report, "delivered")
            deliver(scene.desk, report, mobile = 1).andExpect { status { isCreated() } }
            awaitMessage(parent, READY)

            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            val test = testResultOf(signatory, report)
            amend(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), report, REASON, listOf(test)).andExpect { status { isForbidden() } }
            amend(signatory, report, REASON, listOf(test)).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("draft") }
                jsonPath("$.validatedCount") { value(0) }
                jsonPath("$.amendment.replaces") { value(1) }
                jsonPath("$.amendment.reason") { value(REASON) }
                jsonPath("$.versions[0].status") { value("authorised") }
            }
            amend(signatory, report, REASON, emptyList()).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_REPORT_NOT_AMENDABLE") }
            }
            JsonPath.read<Boolean>(deliveries(scene.desk, report), "$.beingAmended") shouldBe true
            verificationPage(details(signatory, report), 0).andExpect { content { string(containsString("Being corrected")) } }
            deliver(scene.desk, report, mobile = 0).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_REPORT_BEING_AMENDED") }
            }

            labs.itemStatuses(scene.desk, report.visitId) shouldBe listOf("resulted")

            // The bench replaces the wrong value, with a reason, and validates the test again.
            results.enter(lab.bench, test, "HB", version = REOPENED_VERSION, value = "12.4", reason = "Entered for the wrong sample")
                .andExpect { status { isOk() } }
            results.validate(lab.bench, test, version = REOPENED_VERSION + 1).andExpect { status { isOk() } }
            labs.itemStatuses(scene.desk, report.visitId) shouldBe listOf("technically_validated")
            await().atMost(WAIT).until { JsonPath.read<String>(details(signatory, report), "$.status") == "ready" }
            val second = reports.sign(lab, report.id)

            val signed = details(signatory, report)
            JsonPath.read<List<String>>(signed, "$.versions[*].status") shouldBe listOf("superseded", "authorised")
            JsonPath.read<String>(signed, "$.versions[1].amendmentReason") shouldBe REASON
            JsonPath.read<Map<String, Any>>(signed, "$").containsKey("amendment") shouldBe false
            RenderedPdf.of(pdf(signatory, report, second)).text.let {
                it shouldContain "AMENDED REPORT"
                it shouldContain "This report replaces version 1. Reason: $REASON"
                it shouldContain "12.4"
            }
            listOf(scene.mobile, parent).forEach { awaitMessage(it, AMENDED) }
            awaitItemStatus(scene.desk, report, "delivered")
            verificationPage(signed, 0).andExpect { content { string(containsString("Superseded")) } }
            verificationPage(signed, 1).andExpect { content { string(containsString("Valid, amended")) } }
            first shouldBe UUID.fromString(JsonPath.read(signed, "$.versions[0].id"))

            labs.audited(lab.tenant, "reporting") shouldContainAll
                listOf("reporting.report.amendment-started", "reporting.report.authorised")
            labs.audited(lab.tenant, "results") shouldContainAll listOf("results.test-result.reopened")
        }

        @Test
        @Verifies("REQ-REPT-015")
        fun `an amendment that reopens no test is ready to sign at once, and a reason and the report's own tests are required`() {
            val (scene, lab) = patient()
            val report = reports.ready(lab, scene.patient)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            amend(signatory, report, REASON, emptyList()).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_REPORT_NOT_AMENDABLE") }
            }
            reports.sign(lab, report.id)

            amend(signatory, report, " ", listOf(UUID.randomUUID())).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("REPORTING_AMENDMENT_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("reason", "testResultIds")) }
            }
            amend(signatory, report, "Referring doctor corrected", emptyList()).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("ready") }
                jsonPath("$.amendment.reason") { value("Referring doctor corrected") }
            }
        }

        @Test
        @Verifies("REQ-REPT-030")
        fun `an amended sensitive report that went to no one is listed for the desk until it is sent`() {
            val (scene, lab) = patient(sensitive = true)
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)
            deliver(scene.desk, report, mobile = 0).andExpect { status { isCreated() } }
            awaitMessage(scene.mobile, READY)
            unsentVisits(scene.desk) shouldBe emptyList()

            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            amend(signatory, report, "Referring doctor corrected", emptyList()).andExpect { status { isOk() } }
            unsentVisits(scene.desk) shouldBe emptyList()
            reports.sign(lab, report.id)

            // A sensitive report never goes on its own, an amended one neither: both signings withheld it.
            await().atMost(WAIT).until { labs.audited(lab.tenant, "reporting").count { it == "reporting.delivery.withheld" } == 2 }
            mvc.get(UNSENT) { with(scene.desk) }.andExpect {
                status { isOk() }
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].visitId") { value(report.visitId.toString()) }
                jsonPath("$.items[0].versionNumber") { value(2) }
            }
            JsonPath.read<Boolean>(deliveries(scene.desk, report), "$.versionUnsent") shouldBe true
            mvc.get(UNSENT) { with(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)) }.andExpect { status { isForbidden() } }

            deliver(scene.desk, report, mobile = 0).andExpect { status { isCreated() } }
            unsentVisits(scene.desk) shouldBe emptyList()
            JsonPath.read<Boolean>(deliveries(scene.desk, report), "$.versionUnsent") shouldBe false
        }

        /** The visits of the reports whose signed version no one was sent, as [staff] are listed them. */
        private fun unsentVisits(staff: RequestPostProcessor): List<String> =
            JsonPath.read(
                mvc
                    .get(UNSENT) { with(staff) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
                "$.items[*].visitId",
            )

        private fun amend(
            staff: RequestPostProcessor,
            report: ReadyReport,
            reason: String,
            tests: List<UUID>,
        ): ResultActionsDsl =
            mvc.post("$REPORTS/${report.id}/amendment") { json(staff, mapOf("reason" to reason, "testResultIds" to tests)) }

        private fun details(
            staff: RequestPostProcessor,
            report: ReadyReport,
        ): String =
            mvc
                .get("$REPORTS/${report.id}") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private fun testResultOf(
            staff: RequestPostProcessor,
            report: ReadyReport,
        ): UUID = UUID.fromString(JsonPath.read(details(staff, report), "$.tests[0].testResultId"))

        private fun pdf(
            staff: RequestPostProcessor,
            report: ReadyReport,
            version: UUID,
        ): ByteArray =
            mvc
                .get("$REPORTS/${report.id}/versions/$version/pdf") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsByteArray

        /** The verification page of the version at [index] of [details]' versions. */
        private fun verificationPage(
            details: String,
            index: Int,
        ): ResultActionsDsl =
            mvc.get(
                "/r/" + JsonPath.read<String>(details, "$.versions[$index].verificationUrl").substringAfterLast("/r/"),
            )

        private fun deliver(
            staff: RequestPostProcessor,
            report: ReadyReport,
            mobile: Int,
        ): ResultActionsDsl =
            mvc.post("$VISITS/${report.visitId}/deliveries") {
                json(staff, mapOf("channel" to "whatsapp", "mobile" to mobile, "language" to "en"))
            }

        private fun deliveries(
            staff: RequestPostProcessor,
            report: ReadyReport,
        ): String =
            mvc
                .get("$VISITS/${report.visitId}/deliveries") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private fun awaitMessage(
            mobile: String,
            template: String,
        ) {
            await().atMost(WAIT).until { messages.sentTo(mobile).any { it.template == template } }
        }

        /** Waits until [report]'s visit shows its one test as [status], as [staff] see it. */
        private fun awaitItemStatus(
            staff: RequestPostProcessor,
            report: ReadyReport,
            status: String,
        ) {
            await().atMost(WAIT).until { labs.itemStatuses(staff, report.visitId) == listOf(status) }
        }

        private data class Scene(
            val consent: ConsentScene,
            val lab: ResultsLab,
            /** A parent's number, second on the patient's record. */
            val parent: String,
        )

        /**
         * A patient with their own number and a parent's, who agreed to reports by WhatsApp, at a lab
         * whose reports sign, and whose test is [sensitive] or not.
         */
        private fun patient(sensitive: Boolean = false): Scene {
            val lab = reports.lab(sensitive)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            scenes.publishNotice(admin, ifMatch = 0)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val mobile = scenes.nextPerson().mobile
            val parent = scenes.nextPerson().mobile
            val created =
                mvc
                    .post("/api/v1/identity/patients") {
                        json(
                            desk,
                            mapOf(
                                "fullName" to "Test Patient",
                                "sex" to "female",
                                "birth" to mapOf("birthYear" to BIRTH_YEAR),
                                "contacts" to
                                    listOf(
                                        mapOf("mobile" to mobile, "relationship" to "self"),
                                        mapOf(
                                            "mobile" to parent,
                                            "relationship" to "parent",
                                        ),
                                    ),
                            ),
                        )
                    }.andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            val scene = ConsentScene(lab.tenant, admin, desk, UUID.fromString(JsonPath.read(created, "$.id")), mobile)
            scenes.consent(scene, listOf("testing-and-reporting", "report-by-whatsapp"), "en")
            return Scene(scene, lab, parent)
        }

        private fun MockHttpServletRequestDsl.json(
            staff: RequestPostProcessor,
            body: Any,
        ) = scenes.sendJson(this, staff, body, UUID.randomUUID())

        private companion object {
            const val REPORTS = "/api/v1/reporting/reports"
            const val UNSENT = "/api/v1/reporting/unsent-versions"
            const val VISITS = "/api/v1/reporting/visits"
            const val READY = "reporting.report-ready"
            const val AMENDED = "reporting.report-amended"
            const val REASON = "Haemoglobin was entered for the wrong sample"
            const val BIRTH_YEAR = 1985

            /** The test's version once reopened: entered twice, validated, then reopened. */
            const val REOPENED_VERSION = 5
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
