package com.labos.specimen.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.web.ConsentScene
import com.labos.consent.internal.web.ConsentScenes
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestLabs
import com.labos.test.TestMessages
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** The message that asks a patient back for a new sample (ADR-087). */
@IntegrationTest
internal class RecollectionMessageTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val scenes: ConsentScenes,
        private val messages: TestMessages,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-SPEC-013")
        fun `the desk asks the patient back once, by WhatsApp when they agreed to it, naming no test`() {
            val (lab, scene) = patient(listOf("report-by-sms", "report-by-whatsapp"), language = "hi")
            val sample = rejected(lab, scene)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)

            message(bench, sample).andExpect { status { isForbidden() } }
            message(scene.desk, UUID.randomUUID()).andExpect { status { isNotFound() } }
            message(scene.desk, sample).andExpect {
                status { isOk() }
                jsonPath("$.rejection.recollection.status") { value("open") }
                jsonPath("$.rejection.recollection.message.channel") { value("whatsapp") }
                jsonPath("$.rejection.recollection.message.at") { exists() }
                jsonPath("$.rejection.recollection.message.by") { exists() }
            }
            message(scene.desk, sample).andExpect {
                status { isOk() }
                jsonPath("$.rejection.recollection.message.channel") { value("whatsapp") }
            }

            val sent = messages.sentTo(scene.mobile).filter { it.template == TEMPLATE }
            sent.map { it.channel.code } shouldContainExactly listOf("whatsapp")
            val only = sent.single()
            only.language shouldBe "hi"
            only.parameters.keys shouldBe setOf("labName", "date", "siteName", "privacy")
            only.text shouldNotContain "CBC"
            only.text shouldContain only.parameters.getValue("siteName")
            labs.audited(lab.tenant, "specimen.recollection") shouldContainExactly listOf("specimen.recollection.messaged")
        }

        @Test
        @Verifies("REQ-SPEC-013")
        fun `without consent to either channel, or once the task is settled, nothing is sent`() {
            val (lab, scene) = patient(emptyList())
            val sample = rejected(lab, scene)
            message(scene.desk, sample).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("SPECIMEN_PATIENT_NOT_REACHABLE") }
            }

            close(scene.desk, sample)
            message(scene.desk, sample).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("SPECIMEN_RECOLLECTION_CLOSED") }
            }
            messages.sentTo(scene.mobile).filter { it.template == TEMPLATE }.shouldBeEmpty()
        }

        @Test
        @Verifies("REQ-SPEC-013")
        fun `by SMS when the patient agreed to SMS only`() {
            val (lab, scene) = patient(listOf("report-by-sms"))
            val sample = rejected(lab, scene)
            message(scene.desk, sample).andExpect {
                status { isOk() }
                jsonPath("$.rejection.recollection.message.channel") { value("sms") }
            }
            messages.sentTo(scene.mobile).filter { it.template == TEMPLATE }.map { it.channel.code } shouldContainExactly listOf("sms")
        }

        /** A lab with a published notice, and a patient with their own mobile who consented to [purposes]. */
        private fun patient(
            purposes: List<String>,
            language: String = "en",
        ): Pair<PricedLab, ConsentScene> {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            scenes.publishNotice(admin, ifMatch = 0)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val mobile = scenes.nextPerson().mobile
            val created =
                mvc
                    .post("/api/v1/identity/patients") {
                        with(desk)
                        with(csrfToken())
                        header("Idempotency-Key", UUID.randomUUID())
                        contentType = MediaType.APPLICATION_JSON
                        content =
                            json.writeValueAsString(
                                mapOf(
                                    "fullName" to "Test Patient",
                                    "sex" to "female",
                                    "birth" to mapOf("birthYear" to BIRTH_YEAR),
                                    "contacts" to listOf(mapOf("mobile" to mobile, "relationship" to "self")),
                                ),
                            )
                    }.andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            val scene = ConsentScene(lab.tenant, admin, desk, UUID.fromString(JsonPath.read(created, "$.id")), mobile)
            scenes.consent(scene, listOf("testing-and-reporting") + purposes, language)
            return lab to scene
        }

        /** A sample of a new visit for [scene]'s patient, collected, received and rejected. */
        private fun rejected(
            lab: PricedLab,
            scene: ConsentScene,
        ): UUID {
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val visit = labs.visit(scene.desk, scene.patient, lab.tenant.siteId, lab.cbc)
            val made =
                mvc
                    .post(SPECIMENS) {
                        with(scene.desk)
                        with(csrfToken())
                        header("Idempotency-Key", UUID.randomUUID())
                        contentType = MediaType.APPLICATION_JSON
                        content = json.writeValueAsString(mapOf("visitId" to visit))
                    }.andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            val sample = UUID.fromString(JsonPath.read<List<String>>(made, "$.items[*].id").single())
            put(scene.desk, "$SPECIMENS/$sample/collection").andExpect { status { isOk() } }
            put(bench, "$SPECIMENS/$sample/receipt").andExpect { status { isOk() } }
            put(bench, "$SPECIMENS/$sample/rejection", mapOf("reason" to "haemolysed")).andExpect { status { isOk() } }
            return sample
        }

        private fun message(
            staff: RequestPostProcessor,
            sample: UUID,
        ): ResultActionsDsl = put(staff, "$SPECIMENS/$sample/recollection-message")

        private fun close(
            staff: RequestPostProcessor,
            sample: UUID,
        ) {
            put(staff, "$SPECIMENS/$sample/recollection-closure", mapOf("note" to "Patient won't come back")).andExpect {
                status { isOk() }
            }
        }

        private fun put(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, String>? = null,
        ): ResultActionsDsl =
            mvc.put(path) {
                with(staff)
                with(csrfToken())
                if (body != null) {
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(body)
                }
            }

        private companion object {
            const val SPECIMENS = "/api/v1/specimen/specimens"
            const val TEMPLATE = "specimen.recollection-needed"
            const val BIRTH_YEAR = 1990
        }
    }
