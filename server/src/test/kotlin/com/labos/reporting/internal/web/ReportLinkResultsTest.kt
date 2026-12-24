package com.labos.reporting.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.web.ConsentScene
import com.labos.consent.internal.web.ConsentScenes
import com.labos.integration.internal.adapters.RenderedMessage
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.ResultsLab
import com.labos.test.TestLabs
import com.labos.test.TestMessages
import com.labos.test.TestReports
import com.labos.testkit.Verifies
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.time.Duration
import java.util.UUID

/** The results on the page a patient's link opens (ADR-158). Invented patients and values, placeholder ranges: not a medical report. */
@IntegrationTest
internal class ReportLinkResultsTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val scenes: ConsentScenes,
        private val labs: TestLabs,
        private val messages: TestMessages,
    ) {
        @Test
        @Verifies("REQ-REPT-046")
        fun `once the lab turns it on, a patient's link shows the signed results against the lab's ranges`() {
            val (scene, lab) = patient(sensitive = false)
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)
            val link = awaitMessage(scene.mobile, READY).link()
            val opening = open(link, scene.mobile)
            page(link, opening) shouldNotContain RESULTS

            showResultsOnPage(scene)

            page(link, opening).let {
                it shouldContain RESULTS
                it shouldContain "Parameter HB"
                it shouldContain "13.1"
                it shouldContain "Within the lab&#39;s range"
                it shouldContain "class=\"range-bar\""
            }
        }

        @Test
        @Verifies("REQ-REPT-046")
        fun `a report with a sensitive test shows no results on the page`() {
            val (scene, lab) = patient(sensitive = true)
            showResultsOnPage(scene)
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)
            mvc
                .post("/api/v1/reporting/visits/${report.visitId}/deliveries") {
                    scenes.sendJson(this, scene.desk, mapOf("channel" to "whatsapp", "mobile" to 0, "language" to "en"), UUID.randomUUID())
                }.andExpect { status { isCreated() } }

            val link = awaitMessage(scene.mobile, READY).link()
            page(link, open(link, scene.mobile)) shouldNotContain RESULTS
        }

        /** A lab whose test may be [sensitive], and its patient, who agreed to reports by WhatsApp. */
        private fun patient(sensitive: Boolean): Pair<ConsentScene, ResultsLab> {
            val lab = reports.lab(sensitive)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            scenes.publishNotice(admin, ifMatch = 0)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val mobile = scenes.nextPerson().mobile
            val details =
                mapOf(
                    "fullName" to "Test Patient",
                    "sex" to "female",
                    "birth" to mapOf("birthYear" to BIRTH_YEAR),
                    "contacts" to listOf(mapOf("mobile" to mobile, "relationship" to "self")),
                )
            val created =
                mvc
                    .post("/api/v1/identity/patients") { scenes.sendJson(this, desk, details, UUID.randomUUID()) }
                    .andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            val scene = ConsentScene(lab.tenant, admin, desk, UUID.fromString(JsonPath.read(created, "$.id")), mobile)
            scenes.consent(scene, listOf("testing-and-reporting", "report-by-whatsapp"), "en")
            return scene to lab
        }

        private fun showResultsOnPage(scene: ConsentScene) {
            val settings = mapOf("automatic" to true, "linkDays" to LINK_DAYS, "resultsOnPage" to true)
            mvc
                .put("/api/v1/reporting/delivery-settings") {
                    scenes.sendJson(this, scene.admin, settings, UUID.randomUUID())
                    header("If-Match", "\"0\"")
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.resultsOnPage") { value(true) }
                }
        }

        /** Passes the check at [link] with the code sent to [mobile]; returns what the open page carries. */
        private fun open(
            link: String,
            mobile: String,
        ): String {
            val asked = checkNotNull(form("$link/code").andReturn().response.getHeader("Location"))
            val code = awaitMessage(mobile, "reporting.report-code").parameters.getValue("code")
            val sent = asked.substringAfter("sent=").substringBefore('#')
            val opened = form("$link/open", "sent" to sent, "code" to code).andExpect { status { isOk() } }
            return OPENING.find(opened.andReturn().response.contentAsString)!!.groupValues[1]
        }

        private fun page(
            link: String,
            opening: String,
        ): String =
            form("$link/report", "opening" to opening)
                .andExpect { status { isOk() } }
                .andReturn()
                .response
                .getContentAsString(Charsets.UTF_8)

        private fun form(
            path: String,
            vararg fields: Pair<String, String>,
        ) = mvc.post(path) {
            contentType = MediaType.APPLICATION_FORM_URLENCODED
            param("lang", "en")
            fields.forEach { (name, value) -> param(name, value) }
        }

        private fun RenderedMessage.link(): String = parameters.getValue("link").removePrefix("https://patient.example.invalid")

        private fun awaitMessage(
            mobile: String,
            template: String,
        ): RenderedMessage {
            var found: RenderedMessage? = null
            await().atMost(WAIT).until {
                found = messages.sentTo(mobile).firstOrNull { it.template == template }
                found != null
            }
            return checkNotNull(found)
        }

        private companion object {
            const val READY = "reporting.report-ready"
            const val RESULTS = "Your results"
            const val BIRTH_YEAR = 1985
            const val LINK_DAYS = 30
            val OPENING = Regex("""name="opening" value="([A-Za-z0-9_-]{22})"""")
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
