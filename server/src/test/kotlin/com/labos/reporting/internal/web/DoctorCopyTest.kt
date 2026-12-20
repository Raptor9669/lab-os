package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.web.ConsentScenes
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.ReadyReport
import com.labos.test.TestLabs
import com.labos.test.TestMessages
import com.labos.test.TestReports
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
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
 * The doctor's copy (REQ-REPT-022, ADR-080): at the desk's asking, the signed report's link goes to
 * the visit's referring doctor, and opens with a code sent to the doctor. Invented patients, doctors
 * and values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class DoctorCopyTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val scenes: ConsentScenes,
        private val labs: TestLabs,
        private val messages: TestMessages,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-REPT-022", "REQ-ORDR-014")
        fun `the desk sends the referring doctor a copy, which opens with a code sent to the doctor`() {
            val lab = reports.lab()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val report = reports.ready(lab, labs.patient(desk))
            reports.sign(lab, report.id)

            sendToDoctor(desk, report).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_NO_REFERRING_DOCTOR") }
            }
            val doctor = practitioner(desk)
            refer(desk, report, doctor)
            sendToDoctor(desk, report).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("REPORTING_DOCTOR_HAS_NO_MOBILE") }
            }
            val mobile = scenes.nextPerson().mobile
            giveMobile(desk, doctor, "12345").andExpect { status { isBadRequest() } }
            giveMobile(desk, doctor, mobile).andExpect {
                status { isOk() }
                jsonPath("$.mobile") { value(mobile) }
            }
            deliveries(desk, report).let {
                JsonPath.read<String>(it, "$.referrer.name") shouldBe "Fixture Referrer"
                JsonPath.read<String>(it, "$.referrer.lastFour") shouldBe mobile.takeLast(4)
            }

            sendToDoctor(desk, report).andExpect {
                status { isCreated() }
                jsonPath("$.relationship") { value("referring-doctor") }
                jsonPath("$.lastFour") { value(mobile.takeLast(4)) }
            }
            val message = awaitMessage(mobile, "reporting.doctor-report-ready")
            message.text shouldContain "for your patient is ready"
            message.parameters.keys shouldBe setOf("labName", "link")
            // The doctor's copy alone leaves the tests Released: the patient has nothing yet (ADR-098).
            await().atMost(WAIT).until { JsonPath.read<List<String>>(deliveries(desk, report), "$.items[*].status") == listOf("sent") }
            labs.itemStatuses(desk, report.visitId) shouldBe listOf("released")

            val path = message.parameters.getValue("link").removePrefix(PATIENT_PAGES)
            mvc.get(path).andExpect {
                status { isOk() }
                content { string(containsString("Your patient&#39;s lab report")) }
                content { string(containsString("To open your patient&#39;s report, we&#39;ll send a code")) }
            }
            // A doctor's copy opens only with the code: a date of birth is refused, as the patient pages refuse anything, with their 404.
            mvc.post("$path/birth-date") { form("day" to "1", "month" to "1", "year" to "1990") }.andExpect { status { isNotFound() } }
            val sent = mvc.post("$path/code") { form() }.andExpect { status { isSeeOther() } }.andReturn().response.getHeader("Location")
            val sentId = checkNotNull(sent).substringAfter("sent=").substringBefore('#')
            val code = awaitMessage(mobile, "reporting.doctor-report-code").parameters.getValue("code")
            mvc.post("$path/open") { form("sent" to sentId, "code" to code) }.andExpect {
                status { isOk() }
                content { string(containsString("Your patient&#39;s report is ready")) }
                content { string(containsString("Test CBC")) }
            }
            labs.audited(lab.tenant, "identity") shouldContain "identity.practitioner.mobile-changed"
        }

        @Test
        @Verifies("REQ-REPT-022")
        fun `a report with a sensitive test is never sent to the doctor`() {
            val lab = reports.lab(sensitive = true)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val report = reports.ready(lab, labs.patient(desk))
            reports.sign(lab, report.id)
            val doctor = practitioner(desk)
            refer(desk, report, doctor)
            giveMobile(desk, doctor, scenes.nextPerson().mobile).andExpect { status { isOk() } }

            sendToDoctor(desk, report).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("REPORTING_SENSITIVE_TO_DOCTOR") }
            }
        }

        private fun sendToDoctor(
            desk: RequestPostProcessor,
            report: ReadyReport,
        ): ResultActionsDsl =
            mvc.post("$VISITS/${report.visitId}/doctor-deliveries") {
                scenes.sendJson(this, desk, mapOf("channel" to "sms", "language" to "en"), UUID.randomUUID())
            }

        private fun deliveries(
            desk: RequestPostProcessor,
            report: ReadyReport,
        ): String = mvc.get("$VISITS/${report.visitId}/deliveries") { with(desk) }.andReturn().response.contentAsString

        private fun practitioner(desk: RequestPostProcessor): UUID =
            UUID.fromString(
                JsonPath.read(
                    mvc
                        .post("/api/v1/identity/practitioners") {
                            scenes.sendJson(
                                this,
                                desk,
                                mapOf(
                                    "fullName" to "Fixture Referrer",
                                    "qualification" to "MBBS",
                                    "registerKind" to "medical",
                                    "registerState" to "IN-HR",
                                    "registrationNumber" to "FX-${UUID.randomUUID().toString().take(8).uppercase()}",
                                ),
                                UUID.randomUUID(),
                            )
                        }.andExpect { status { isCreated() } }
                        .andReturn()
                        .response.contentAsString,
                    "$.id",
                ),
            )

        private fun refer(
            desk: RequestPostProcessor,
            report: ReadyReport,
            doctor: UUID,
        ) {
            mvc
                .post("/api/v1/orders/visits/${report.visitId}/referrer-corrections") {
                    scenes.sendJson(
                        this,
                        desk,
                        mapOf("referringPractitionerId" to doctor, "reason" to "The slip named a referring doctor"),
                        UUID.randomUUID(),
                    )
                }.andExpect { status { isCreated() } }
        }

        private fun giveMobile(
            desk: RequestPostProcessor,
            doctor: UUID,
            mobile: String,
        ): ResultActionsDsl =
            mvc.put("/api/v1/identity/practitioners/$doctor/mobile") {
                with(desk)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("mobile" to mobile))
            }

        private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.form(vararg fields: Pair<String, String>) {
            contentType = MediaType.APPLICATION_FORM_URLENCODED
            param("lang", "en")
            fields.forEach { (name, value) -> param(name, value) }
        }

        private fun awaitMessage(
            mobile: String,
            template: String,
        ) = run {
            var found: com.labos.integration.internal.adapters.RenderedMessage? = null
            await().atMost(WAIT).until {
                found = messages.sentTo(mobile).firstOrNull { it.template == template }
                found != null
            }
            checkNotNull(found)
        }

        private companion object {
            const val VISITS = "/api/v1/reporting/visits"
            const val PATIENT_PAGES = "https://patient.example.invalid"
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
