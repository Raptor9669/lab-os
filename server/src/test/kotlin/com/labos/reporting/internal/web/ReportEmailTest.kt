package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.web.ConsentScene
import com.labos.consent.internal.web.ConsentScenes
import com.labos.integration.MessageChannel
import com.labos.integration.internal.adapters.RenderedMessage
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.ReadyReport
import com.labos.test.ResultsLab
import com.labos.test.TestLabs
import com.labos.test.TestMessages
import com.labos.test.TestReports
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.containsString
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
import java.time.Duration
import java.util.UUID

/**
 * Reports by email (REQ-REPT-023, REQ-IDEN-013, ADR-081): the link goes to the patient's own address
 * when they agreed to it, on its own beside the WhatsApp message or when the desk sends it, and the
 * code that opens it goes there too. Invented patients, addresses and values, placeholder ranges:
 * not a medical report.
 */
@IntegrationTest
internal class ReportEmailTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val scenes: ConsentScenes,
        private val labs: TestLabs,
        private val messages: TestMessages,
    ) {
        @Test
        @Verifies("REQ-REPT-023", "REQ-IDEN-013", "REQ-INTG-004")
        fun `a signed report goes by email beside WhatsApp on its own, and opens with a code sent by email`() {
            val local = "Invented.Patient.${UUID.randomUUID().toString().take(8)}"
            val (scene, lab) = patient(email = "$local@Example.COM", purposes = listOf(WHATSAPP, EMAIL))
            val address = "$local@example.com"
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)

            awaitMessage { messages.sentTo(scene.mobile).filter { it.template == READY } }.channel shouldBe MessageChannel.WHATSAPP
            val email = awaitMessage { messages.emailsTo(address).filter { it.template == READY } }
            email.channel shouldBe MessageChannel.EMAIL
            checkNotNull(email.subject) shouldStartWith "Your report from "
            email.text shouldContain "To open it, go to"
            val link = email.parameters.getValue("link")
            link shouldStartWith "$PATIENT_PAGES/d/"

            val body = awaitDeliveries(scene.desk, report) { JsonPath.read<List<Any>>(it, "$.items").size == 2 }
            JsonPath.read<List<String>>(body, "$.items[*].channel") shouldContainExactlyInAnyOrder listOf("whatsapp", "email")
            JsonPath.read<List<String>>(body, "$.items[?(@.channel == 'email')].email") shouldBe listOf("I•••@example.com")
            JsonPath.read<List<Any>>(body, "$.items[?(@.channel == 'email')].lastFour") shouldBe emptyList()
            JsonPath.read<String>(body, "$.email") shouldBe "I•••@example.com"
            JsonPath.read<List<String>>(body, "$.channels") shouldBe listOf("whatsapp", "email")

            val path = link.removePrefix(PATIENT_PAGES)
            mvc.get(path).andExpect {
                status { isOk() }
                content { string(containsString("To open your report, we&#39;ll send a code to I•••@example.com by email.")) }
            }
            val sent = mvc.post("$path/code") { form() }.andExpect { status { isSeeOther() } }.andReturn().response.getHeader("Location")
            val sentId = checkNotNull(sent).substringAfter("sent=").substringBefore('#')
            mvc.get(sent.substringBefore('#')).andExpect {
                content { string(containsString("A code was sent to I•••@example.com by email.")) }
            }
            val code = awaitMessage { messages.emailsTo(address).filter { it.template == CODE } }
            checkNotNull(code.subject) shouldStartWith "Your code to open your report from "
            mvc.post("$path/open") { form("sent" to sentId, "code" to code.parameters.getValue("code")) }.andExpect {
                status { isOk() }
                content { string(containsString("Your report is ready")) }
            }
        }

        @Test
        @Verifies("REQ-REPT-023", "REQ-IDEN-013")
        fun `the desk adds the patient's address and sends by email, only with their consent, never to the doctor`() {
            val (scene, lab) = patient(email = null, purposes = listOf(SMS))
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)
            val address = "invented.${UUID.randomUUID().toString().take(8)}@example.com"

            deliver(scene.desk, report, "email").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("REPORTING_NO_CHANNEL_CONSENT") }
            }
            scenes.consent(scene, listOf("testing-and-reporting", SMS, EMAIL), "en")
            deliver(scene.desk, report, "email").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("REPORTING_NO_EMAIL_ON_RECORD") }
            }
            giveEmail(scene, "not an address").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("IDENTITY_EMAIL_INVALID") }
            }
            giveEmail(scene, address).andExpect {
                status { isOk() }
                jsonPath("$.email") { value(address) }
            }

            deliver(scene.desk, report, "email").andExpect {
                status { isCreated() }
                jsonPath("$.channel") { value("email") }
                jsonPath("$.email") { value("i•••@example.com") }
                jsonPath("$.relationship") { value("self") }
            }
            awaitMessage { messages.emailsTo(address) }.template shouldBe READY
            mvc
                .post("$VISITS/${report.visitId}/deliveries") {
                    scenes.sendJson(this, scene.desk, mapOf("channel" to "sms", "language" to "en"), UUID.randomUUID())
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("REPORTING_DELIVERY_INVALID") }
                    jsonPath("$.errors[0].field") { value("mobile") }
                }
            mvc
                .post("$VISITS/${report.visitId}/doctor-deliveries") {
                    scenes.sendJson(this, scene.desk, mapOf("channel" to "email", "language" to "en"), UUID.randomUUID())
                }.andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors[0].field") { value("channel") }
                }
            labs.audited(lab.tenant, "identity") shouldContain "identity.patient.email-changed"
        }

        private fun patient(
            email: String?,
            purposes: List<String>,
        ): Pair<ConsentScene, ResultsLab> {
            val lab = reports.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            scenes.publishNotice(admin, ifMatch = 0)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val mobile = scenes.nextPerson().mobile
            val registration =
                buildMap {
                    put("fullName", "Test Patient")
                    put("sex", "female")
                    put("birth", mapOf("birthYear" to BIRTH_YEAR))
                    put("contacts", listOf(mapOf("mobile" to mobile, "relationship" to "self")))
                    email?.let { put("email", it) }
                }
            val patient =
                UUID.fromString(
                    JsonPath.read(
                        mvc
                            .post("/api/v1/identity/patients") { scenes.sendJson(this, desk, registration, UUID.randomUUID()) }
                            .andExpect { status { isCreated() } }
                            .andReturn()
                            .response.contentAsString,
                        "$.id",
                    ),
                )
            val scene = ConsentScene(lab.tenant, admin, desk, patient, mobile)
            scenes.consent(scene, listOf("testing-and-reporting") + purposes, "en")
            return scene to lab
        }

        private fun giveEmail(
            scene: ConsentScene,
            email: String,
        ): ResultActionsDsl =
            mvc.put("/api/v1/identity/patients/${scene.patient}/email") {
                scenes.sendJson(this, scene.desk, mapOf("email" to email), UUID.randomUUID())
            }

        private fun deliver(
            staff: RequestPostProcessor,
            report: ReadyReport,
            channel: String,
        ): ResultActionsDsl =
            mvc.post("$VISITS/${report.visitId}/deliveries") {
                scenes.sendJson(this, staff, mapOf("channel" to channel, "language" to "en"), UUID.randomUUID())
            }

        private fun awaitDeliveries(
            staff: RequestPostProcessor,
            report: ReadyReport,
            check: (String) -> Boolean,
        ): String {
            var body = ""
            await().atMost(WAIT).until {
                messages.deliverQueued()
                body = mvc.get("$VISITS/${report.visitId}/deliveries") { with(staff) }.andReturn().response.contentAsString
                check(body)
            }
            return body
        }

        private fun awaitMessage(sent: () -> List<RenderedMessage>): RenderedMessage {
            var found: RenderedMessage? = null
            await().atMost(WAIT).until {
                found = sent().firstOrNull()
                found != null
            }
            return checkNotNull(found)
        }

        private fun MockHttpServletRequestDsl.form(vararg fields: Pair<String, String>) {
            contentType = MediaType.APPLICATION_FORM_URLENCODED
            param("lang", "en")
            fields.forEach { (name, value) -> param(name, value) }
        }

        private companion object {
            const val VISITS = "/api/v1/reporting/visits"
            const val PATIENT_PAGES = "https://patient.example.invalid"
            const val WHATSAPP = "report-by-whatsapp"
            const val SMS = "report-by-sms"
            const val EMAIL = "report-by-email"
            const val CODE = "reporting.report-code"
            const val READY = "reporting.report-ready"
            const val BIRTH_YEAR = 1985
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
