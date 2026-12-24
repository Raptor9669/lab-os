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
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.Duration
import java.util.UUID

/**
 * The desk's list of who still has to get a signed report (REQ-REPT-030, ADR-142): each entry says why, and
 * closes however the person gets it. Invented patients and values, placeholder ranges: not a medical report.
 */
@IntegrationTest
internal class HandoversTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val reports: TestReports,
        private val scenes: ConsentScenes,
        private val labs: TestLabs,
        private val messages: TestMessages,
    ) {
        @Test
        @Verifies("REQ-REPT-030")
        fun `a report no one agreed to get by message is listed, and goes on its own once they do`() {
            val (scene, lab) = patient()
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)

            await().atMost(WAIT).until { waiting(scene.desk) == listOf("signed/no-consent") }
            mvc.get(HANDOVERS) { with(scene.desk) }.andExpect {
                jsonPath("$.items[0].visitId") { value(report.visitId.toString()) }
                jsonPath("$.items[0].patientName") { value("Test Patient") }
                jsonPath("$.items[0].versionNumber") { value(1) }
            }
            mvc.get(HANDOVERS) { with(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)) }.andExpect { status { isForbidden() } }

            scenes.consent(scene, listOf("testing-and-reporting", "report-by-whatsapp"), "en")
            await().atMost(WAIT).until {
                messages.deliverQueued()
                messages.sentTo(scene.mobile).any { it.template == READY } && ofVisit(scene.desk, report).isEmpty()
            }
            waiting(scene.desk) shouldBe emptyList()
        }

        @Test
        @Verifies("REQ-REPT-030", "REQ-REPT-014")
        fun `a report held for dues goes on its own once the lab stops holding them`() {
            val (scene, lab) = patient("report-by-whatsapp")
            settings(scene.admin, version = 0, holdForDues = true)
            reports.sign(lab, reports.ready(lab, scene.patient).id)
            await().atMost(WAIT).until { waiting(scene.desk) == listOf("signed/held-for-dues") }

            settings(scene.admin, version = 1, holdForDues = false)

            await().atMost(WAIT).until { messages.sentTo(scene.mobile).any { it.template == READY } }
            waiting(scene.desk) shouldBe emptyList()
        }

        @Test
        @Verifies("REQ-REPT-030")
        fun `a message that fails, or a link withdrawn, leaves the report still to give`() {
            val (scene, lab) = patient("report-by-whatsapp")
            val report = reports.ready(lab, scene.patient)
            reports.sign(lab, report.id)
            await().atMost(WAIT).until { ofVisit(scene.desk, report) == listOf("signed/sending") }
            // One on its way isn't late yet, so the day's list leaves it out.
            waiting(scene.desk) shouldBe emptyList()
            await().atMost(WAIT).until {
                messages.failQueued()
                waiting(scene.desk) == listOf("signed/failed")
            }

            mvc
                .post("$VISITS/${report.visitId}/deliveries") {
                    scenes.sendJson(this, scene.desk, mapOf("channel" to "whatsapp", "mobile" to 0, "language" to "en"), UUID.randomUUID())
                }.andExpect { status { isCreated() } }
            await().atMost(WAIT).until {
                messages.deliverQueued()
                ofVisit(scene.desk, report).isEmpty()
            }
            val link = JsonPath.read<String>(deliveries(scene.desk, report), "$.items[1].id")
            mvc.put("$VISITS/${report.visitId}/deliveries/$link/withdrawal") {
                scenes.sendJson(this, scene.desk, emptyMap<String, Any>(), UUID.randomUUID())
            }.andExpect { status { isOk() } }
            // Another link to the same number failed, and this one no longer opens.
            waiting(scene.desk) shouldBe listOf("signed/failed")
        }

        @Test
        @Verifies("REQ-REPT-030", "REQ-REPT-015", "REQ-REPT-038")
        fun `a patient who took the report on paper is listed for its amendment, and told when it is voided`() {
            val (scene, lab) = patient()
            val report = reports.ready(lab, scene.patient)
            val signatory = labs.staff(lab.tenant, StandardRole.SIGNATORY)
            reports.sign(lab, report.id)
            await().atMost(WAIT).until { waiting(scene.desk) == listOf("signed/no-consent") }
            val first = onlyId(scene.desk)
            record(scene.desk, first, "told", " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("note") }
            }
            record(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), first, "handed-over").andExpect { status { isForbidden() } }
            record(scene.desk, first, "handed-over").andExpect { status { isNoContent() } }
            record(scene.desk, first, "handed-over").andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("REPORTING_HANDOVER_CLOSED") }
            }
            waiting(scene.desk) shouldBe emptyList()

            send(
                signatory,
                "$REPORTS/${report.id}/amendment",
                mapOf(
                    "reason" to "Referring doctor corrected",
                    "testResultIds" to emptyList<UUID>(),
                ),
            )
                .andExpect { status { isOk() } }
            reports.sign(lab, report.id)
            await().atMost(WAIT).until { waiting(scene.desk) == listOf("amended/no-consent") }

            // Voided before anyone gave it: what is owed now is telling them.
            send(signatory, "$REPORTS/${report.id}/voiding", mapOf("reason" to "Wrong patient")).andExpect { status { isOk() } }
            waiting(scene.desk) shouldBe listOf("voided/voided")
            val voided = onlyId(scene.desk)
            record(scene.desk, voided, "handed-over").andExpect { jsonPath("$.errors[0].field") { value("how") } }
            record(scene.desk, voided, "told", "Told the patient by phone").andExpect { status { isNoContent() } }
            waiting(scene.desk) shouldBe emptyList()
            labs.audited(lab.tenant, "reporting") shouldContain "reporting.handover.recorded"
        }

        /** A patient of a lab whose reports sign, who agreed to be sent them for [purposes], if any. */
        private fun patient(vararg purposes: String): Pair<ConsentScene, ResultsLab> {
            val lab = reports.lab()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            scenes.publishNotice(admin, ifMatch = 0)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val mobile = scenes.nextPerson().mobile
            val patient =
                mapOf(
                    "fullName" to "Test Patient",
                    "sex" to "female",
                    "birth" to mapOf("birthYear" to BIRTH_YEAR),
                    "contacts" to listOf(mapOf("mobile" to mobile, "relationship" to "self")),
                )
            val created =
                send(desk, "/api/v1/identity/patients", patient)
                    .andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            val scene = ConsentScene(lab.tenant, admin, desk, UUID.fromString(JsonPath.read(created, "$.id")), mobile)
            scenes.consent(scene, listOf("testing-and-reporting") + purposes, "en")
            return scene to lab
        }

        private fun settings(
            admin: RequestPostProcessor,
            version: Int,
            holdForDues: Boolean,
        ) {
            mvc.put("/api/v1/reporting/delivery-settings") {
                scenes.sendJson(
                    this,
                    admin,
                    mapOf("automatic" to true, "linkDays" to LINK_DAYS, "holdForDues" to holdForDues),
                    UUID.randomUUID(),
                )
                header("If-Match", "\"$version\"")
            }.andExpect { status { isOk() } }
        }

        /** What the desk's list says of each entry: why the person gets it, and why they haven't. */
        private fun waiting(desk: RequestPostProcessor): List<String> = entries(list(desk), "$.items[*]")

        private fun ofVisit(
            desk: RequestPostProcessor,
            report: ReadyReport,
        ): List<String> = entries(deliveries(desk, report), "$.handovers[*]")

        private fun entries(
            body: String,
            path: String,
        ): List<String> = JsonPath.read<List<Map<String, Any>>>(body, path).map { "${it["cause"]}/${it["waitingFor"]}" }

        private fun onlyId(desk: RequestPostProcessor): UUID =
            UUID.fromString(JsonPath.read<List<String>>(list(desk), "$.items[*].id").single())

        private fun list(desk: RequestPostProcessor): String =
            mvc
                .get(HANDOVERS) { with(desk) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private fun deliveries(
            desk: RequestPostProcessor,
            report: ReadyReport,
        ): String =
            mvc
                .get("$VISITS/${report.visitId}/deliveries") { with(desk) }
                .andExpect { status { isOk() } }
                .andReturn()
                .response.contentAsString

        private fun record(
            staff: RequestPostProcessor,
            handover: UUID,
            how: String,
            note: String? = null,
        ): ResultActionsDsl = send(staff, "$HANDOVERS/$handover/record", mapOf("how" to how) + listOfNotNull(note?.let { "note" to it }))

        private fun send(
            staff: RequestPostProcessor,
            path: String,
            body: Any,
        ): ResultActionsDsl = mvc.post(path) { scenes.sendJson(this, staff, body, UUID.randomUUID()) }

        private companion object {
            const val REPORTS = "/api/v1/reporting/reports"
            const val HANDOVERS = "/api/v1/reporting/handovers"
            const val VISITS = "/api/v1/reporting/visits"
            const val READY = "reporting.report-ready"
            const val BIRTH_YEAR = 1985
            const val LINK_DAYS = 30
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
