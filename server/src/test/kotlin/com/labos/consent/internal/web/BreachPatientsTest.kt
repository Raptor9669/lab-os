package com.labos.consent.internal.web

import com.labos.consent.internal.app.SendBreachMessages
import com.labos.consent.internal.web.BreachScenes.Companion.PERSONAL
import com.labos.integration.internal.adapters.RenderedMessage
import com.labos.platform.IST
import com.labos.test.IntegrationTest
import com.labos.test.TestMessages
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.request.RequestPostProcessor
import java.time.LocalDate
import java.util.UUID

/** Telling an incident's affected patients, by SMS with a link to the notice on their privacy page; a drill tells none (ADR-034). */
@IntegrationTest
@Verifies("REQ-CONS-009")
internal class BreachPatientsTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val breaches: BreachScenes,
        private val messages: TestMessages,
        private val send: SendBreachMessages,
    ) {
        @Test
        fun `each patient chosen is told once, by SMS in the language they consented in`() {
            val scene = scenes.scene()
            scenes.consent(scene, listOf("testing-and-reporting"), language = "hi")
            val otherMobile = scenes.nextPerson().mobile
            val other = scenes.register(scene.desk, otherMobile)
            val noMobile = scenes.register(scene.desk, null)
            val numbers = listOf(scene.patient, other, noMobile).map { numberOf(scene.desk, it) }
            val id = breaches.assessed(scene.admin)

            val key = UUID.randomUUID()
            val selection = mapOf("method" to "numbers", "numbers" to numbers + "P99999999")
            breaches.tell(scene.admin, id, selection, key).andExpect {
                status { isOk() }
                jsonPath("$.added") { value(3) }
                jsonPath("$.alreadyIncluded") { value(0) }
                jsonPath("$.unknownNumbers") { value(contains("P99999999")) }
                jsonPath("$.breach.patients.waiting") { value(3) }
                jsonPath("$.breach.obligations[2].status") { value("done") }
            }
            breaches.tell(scene.admin, id, selection, key).andExpect {
                status { isOk() }
                header { string("Idempotent-Replayed", "true") }
                jsonPath("$.added") { value(3) }
            }
            breaches.scheduledSends(id) shouldHaveSize 1
            breaches.scheduledSends(id).single() shouldStartWith "${scene.lab.tenantId}:$id:"

            send.send(scene.lab.tenantId, id)
            val hindi = notices(scene.mobile).single()
            hindi.language shouldBe "hi"
            hindi.parameters.keys shouldBe setOf("labName", "link")
            notices(otherMobile).single().language shouldBe "en"
            breaches.get(scene.admin, id).andExpect {
                jsonPath("$.patients.told") { value(2) }
                jsonPath("$.patients.unreachable") { value(1) }
                jsonPath("$.patients.waiting") { value(0) }
                jsonPath("$.timeline[*].kind") { value(contains("reported", "assessed", "patients_added")) }
            }

            // Adding them again adds nobody, and nobody is told twice.
            breaches.tell(scene.admin, id, selection).andExpect {
                jsonPath("$.added") { value(0) }
                jsonPath("$.alreadyIncluded") { value(3) }
            }
            send.send(scene.lab.tenantId, id)
            notices(scene.mobile) shouldHaveSize 1
            scenes.audited(scene.lab).filter { it.first.startsWith("consent.breach.patient") }.groupingBy { it }.eachCount() shouldBe
                mapOf(
                    ("consent.breach.patients-added" to "user") to 2,
                    ("consent.breach.patient-told" to "system") to 2,
                    ("consent.breach.patient-unreachable" to "system") to 1,
                )
        }

        @Test
        fun `the message links to the notice as sent, on the patient's privacy page in their language`() {
            val scene = scenes.scene()
            scenes.consent(scene, listOf("testing-and-reporting"), language = "hi")
            val otherMobile = scenes.nextPerson().mobile
            val other = scenes.register(scene.desk, otherMobile)
            val id = breaches.assessed(scene.admin)
            val numbers = listOf(scene.patient, other).map { numberOf(scene.desk, it) }
            breaches.tell(scene.admin, id, mapOf("method" to "numbers", "numbers" to numbers)).andExpect { status { isOk() } }
            send.send(scene.lab.tenantId, id)

            breaches.notice(scene.admin, id, "patients", language = "hi").andExpect {
                status { isOk() }
                jsonPath("$.sent") { value(true) }
                jsonPath("$.language") { value("hi") }
                jsonPath("$.languages") { value(contains("en", "hi")) }
            }
            mvc.get(linkIn(notices(scene.mobile).single())) { param("lang", "hi") }.andExpect {
                status { isOk() }
                content { string(containsString("डेटा उल्लंघन की सूचनाएँ")) }
                content { string(containsString("व्यक्तिगत डेटा उल्लंघन की सूचना")) }
                content { string(containsString("पैसे, कोड या व्यक्तिगत जानकारी माँगने वाले कॉल")) }
            }
            mvc.get(linkIn(notices(otherMobile).single())).andExpect {
                content { string(containsString("Data breach notices")) }
                content { string(containsString("Notice of a personal data breach")) }
                content { string(containsString("Your name, age and sex")) }
            }
        }

        @Test
        fun `a drill counts the patients chosen and tells none, and their privacy pages never show it`() {
            val scene = scenes.scene()
            scenes.consent(scene, listOf("testing-and-reporting"))
            val id = breaches.assessed(scene.admin, drill = true)

            breaches.notice(scene.admin, id, "patients").andExpect {
                jsonPath("$.drill") { value(true) }
                jsonPath("$.sections[0].paragraphs[0]") { value(containsString("This is a drill")) }
            }
            breaches.notice(scene.admin, id, "board_intimation").andExpect {
                jsonPath("$.sections[0].paragraphs[0]") { value(containsString("It is not to be sent to the Board.")) }
            }
            breaches.tell(
                scene.admin,
                id,
                mapOf("method" to "numbers", "numbers" to listOf(numberOf(scene.desk, scene.patient))),
            ).andExpect {
                status { isOk() }
                jsonPath("$.added") { value(1) }
                jsonPath("$.breach.patients.held") { value(1) }
                jsonPath("$.breach.patients.waiting") { value(0) }
            }

            breaches.scheduledSends(id).shouldBeEmpty()
            send.send(scene.lab.tenantId, id)
            notices(scene.mobile).shouldBeEmpty()
            mvc.get(messages.latestLink(scene.mobile, "consent.receipt").removePrefix(BASE_URL)).andExpect {
                status { isOk() }
                content { string(not(containsString("Data breach notices"))) }
            }
        }

        @Test
        fun `patients are chosen by the days they registered on, or by number, only from the lab's own`() {
            val scene = scenes.scene()
            val elsewhere = scenes.scene()
            val id = breaches.assessed(scene.admin)
            val today = LocalDate.now(IST).toString()

            breaches.tell(
                scene.admin,
                id,
                mapOf("method" to "registered", "registeredFrom" to today, "registeredUntil" to "2026-01-01"),
            ).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("registeredUntil") }
                jsonPath("$.errors[0].code") { value("BeforeStart") }
            }
            // Each lab numbers its own patients, so another lab's numbers may repeat this one's: only those that don't are given.
            val ours = numberOf(scene.desk, scene.patient)
            val theirs =
                listOf(elsewhere.patient, scenes.register(elsewhere.desk, null)).map { numberOf(elsewhere.desk, it) }.filter { it != ours }
            breaches.tell(scene.admin, id, mapOf("method" to "numbers", "numbers" to theirs)).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("numbers") }
                jsonPath("$.errors[0].code") { value("NoPatients") }
            }
            breaches.tell(
                scene.admin,
                id,
                mapOf("method" to "registered", "registeredFrom" to today, "registeredUntil" to today),
            ).andExpect {
                status { isOk() }
                jsonPath("$.added") { value(1) }
            }
        }

        @Test
        fun `patients are told only of an assessed personal data breach`() {
            val scene = scenes.scene()
            val selection = mapOf("method" to "registered")

            breaches.tell(scene.admin, breaches.reported(scene.admin), selection).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_BREACH_NOT_ASSESSED") }
            }
            breaches.tell(scene.admin, breaches.assessed(scene.admin, PERSONAL + ("personalData" to false)), selection).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("CONSENT_BREACH_NOT_REQUIRED") }
            }
            breaches.tell(scene.desk, breaches.assessed(scene.admin), selection).andExpect { status { isForbidden() } }
        }

        private fun notices(mobile: String) = messages.sentTo(mobile).filter { it.template == "consent.breach-notice" }

        private fun linkIn(message: RenderedMessage) = message.parameters.getValue("link").removePrefix(BASE_URL)

        private fun numberOf(
            desk: RequestPostProcessor,
            patient: UUID,
        ): String = mvc.get("/api/v1/identity/patients/$patient") { with(desk) }.andExpect { status { isOk() } }.string("$.patientNumber")

        private companion object {
            const val BASE_URL = "https://patient.example.invalid"
        }
    }
