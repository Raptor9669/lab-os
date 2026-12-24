package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.web.ConsentScene
import com.labos.consent.internal.web.ConsentScenes
import com.labos.platform.StandardRole
import com.labos.reporting.internal.domain.InterimNotAllowed
import com.labos.reporting.internal.domain.InvalidSignBatch
import com.labos.reporting.internal.domain.ReportNotReady
import com.labos.test.DraftReport
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestLabs
import com.labos.test.TestMessages
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.golden.RenderedPdf
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.Duration
import java.util.UUID

/**
 * Interim reports (REQ-REPT-017, ADR-076): a signatory signs a draft with a test still to come, and
 * the version signed once every test is validated replaces it for everyone who had it. Invented
 * patients and values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class InterimReportsTest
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
        @Verifies("REQ-REPT-017")
        fun `a draft is signed as an interim naming the tests to follow, and its final version replaces it for everyone who had it`() {
            val (scene, lab) = patient()
            val report = reports.draft(lab, scene.patient)
            JsonPath.read<Boolean>(details(labs.registeredSignatory(lab.tenant), report), "$.signing.interimEligible") shouldBe true
            shouldThrow<ReportNotReady> { reports.prepare(lab, listOf(report.id), interim = false) }

            val interim = reports.sign(lab, report.id, interim = true)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            details(signatory, report).let {
                JsonPath.read<String>(it, "$.status") shouldBe "draft"
                JsonPath.read<Int>(it, "$.interimVersion") shouldBe 1
                JsonPath.read<Boolean>(it, "$.versions[0].interim") shouldBe true
            }
            RenderedPdf.of(pdf(signatory, report, interim)).text.let {
                it shouldContain "INTERIM REPORT"
                it shouldContain "Tests to follow"
                it shouldContain "13.1"
            }
            awaitMessages(scene.mobile, count = 1)
            verificationPage(details(signatory, report), 0).andExpect { content { string(containsString("Valid, interim")) } }

            results.enter(lab.bench, report.abo, "ABO", version = 1, value = "B").andExpect { status { isOk() } }
            results.validate(lab.bench, report.abo, version = 2).andExpect { status { isOk() } }
            await().atMost(WAIT).until { JsonPath.read<String>(details(signatory, report), "$.status") == "ready" }
            val final = reports.sign(lab, report.id)

            val signed = details(signatory, report)
            JsonPath.read<List<String>>(signed, "$.versions[*].status") shouldBe listOf("superseded", "authorised")
            JsonPath.read<List<Boolean>>(signed, "$.versions[*].interim") shouldBe listOf(true, false)
            verificationPage(signed, 0).andExpect { content { string(containsString("Superseded")) } }
            verificationPage(signed, 1).andExpect {
                content { string(containsString("The lab signed this report, and it is the current version.")) }
            }
            JsonPath.read<Map<String, Any>>(signed, "$").containsKey("interimVersion") shouldBe false
            RenderedPdf.of(pdf(signatory, report, final)).text.let {
                it shouldContain "FINAL REPORT"
                it shouldContain "This report completes and replaces the interim report, version 1."
                it shouldNotContain "Tests to follow"
            }
            awaitMessages(scene.mobile, count = 2)
            messages.sentTo(scene.mobile).none { it.template == AMENDED } shouldBe true
            labs.audited(lab.tenant, "reporting") shouldContain "reporting.report.authorised"
        }

        @Test
        @Verifies("REQ-REPT-017")
        fun `an interim is signed alone, only from a draft with a validated test, and an amendment replaces it`() {
            val (scene, lab) = patient()
            val ready = reports.ready(lab, scene.patient)
            shouldThrow<InterimNotAllowed> { reports.prepare(lab, listOf(ready.id), interim = true) }
            shouldThrow<InvalidSignBatch> { reports.prepare(lab, listOf(ready.id, UUID.randomUUID()), interim = true) }
            reports.sign(lab, ready.id)

            val draft = reports.draft(lab, scene.patient)
            reports.sign(lab, draft.id, interim = true)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            mvc.post("$REPORTS/${draft.id}/amendment") {
                scenes.sendJson(
                    this,
                    signatory,
                    mapOf("reason" to "Referring doctor corrected", "testResultIds" to emptyList<UUID>()),
                    UUID.randomUUID(),
                )
            }.andExpect {
                status { isOk() }
                jsonPath("$.amendment.replaces") { value(1) }
                jsonPath("$.interimVersion") { doesNotExist() }
            }
            // Its other test is still to come, so the amendment may go out as an interim too (ADR-141).
            JsonPath.read<Boolean>(details(labs.registeredSignatory(lab.tenant), draft), "$.signing.interimEligible") shouldBe true
        }

        /** The verification page of the version at [index] of [details]' versions. */
        private fun verificationPage(
            details: String,
            index: Int,
        ): ResultActionsDsl =
            mvc.get("/r/" + JsonPath.read<String>(details, "$.versions[$index].verificationUrl").substringAfterLast("/r/"))

        private fun details(
            staff: RequestPostProcessor,
            report: DraftReport,
        ): String =
            mvc
                .get("$REPORTS/${report.id}") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private fun pdf(
            staff: RequestPostProcessor,
            report: DraftReport,
            version: UUID,
        ): ByteArray =
            mvc
                .get("$REPORTS/${report.id}/versions/$version/pdf") { with(staff) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsByteArray

        private fun awaitMessages(
            mobile: String,
            count: Int,
        ) {
            await().atMost(WAIT).until { messages.sentTo(mobile).count { it.template == READY } == count }
        }

        /** A patient with their own number, who agreed to reports by WhatsApp, at a lab whose reports sign. */
        private fun patient(): Pair<ConsentScene, ResultsLab> {
            val lab = reports.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            scenes.publishNotice(admin, ifMatch = 0)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val mobile = scenes.nextPerson().mobile
            val created =
                mvc
                    .post("/api/v1/identity/patients") {
                        scenes.sendJson(
                            this,
                            desk,
                            mapOf(
                                "fullName" to "Test Patient",
                                "sex" to "female",
                                "birth" to mapOf("birthYear" to BIRTH_YEAR),
                                "contacts" to listOf(mapOf("mobile" to mobile, "relationship" to "self")),
                            ),
                            UUID.randomUUID(),
                        )
                    }.andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            val scene = ConsentScene(lab.tenant, admin, desk, UUID.fromString(JsonPath.read(created, "$.id")), mobile)
            scenes.consent(scene, listOf("testing-and-reporting", "report-by-whatsapp"), "en")
            return scene to lab
        }

        private companion object {
            const val REPORTS = "/api/v1/reporting/reports"
            const val READY = "reporting.report-ready"
            const val AMENDED = "reporting.report-amended"
            const val BIRTH_YEAR = 1985
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
