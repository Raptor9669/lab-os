package com.labos.billing.internal.web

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
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** The message that tells a patient what their bill came to (ADR-159). Invented patients, numbers and prices. */
@IntegrationTest
internal class BillMessageTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val scenes: ConsentScenes,
        private val messages: TestMessages,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-BILL-032")
        fun `a patient who agreed is told the amounts and no test, each time the desk asks`() {
            val (lab, scene) = patient(listOf("bill-by-sms", "bill-by-whatsapp"), language = "hi")
            val bill = bill(lab, scene)

            message(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), bill).andExpect { status { isForbidden() } }
            message(scene.desk, UUID.randomUUID()).andExpect { status { isNotFound() } }
            val key = UUID.randomUUID()
            repeat(2) {
                message(scene.desk, bill, key).andExpect {
                    status { isCreated() }
                    jsonPath("$.message.channel") { value("whatsapp") }
                    jsonPath("$.message.sentAt") { exists() }
                }
            }
            val first = sent(scene).single()
            first.channel.code shouldBe "whatsapp"
            first.language shouldBe "hi"
            first.parameters.keys shouldBe setOf("labName", "number", "total", "paid", "due", "privacy")
            first.parameters.getValue("paid") shouldBe "0.00"
            first.text shouldNotContain "CBC"

            post(
                scene.desk,
                "$BILLS/$bill/payments",
                mapOf("method" to "cash", "amountPaise" to 10_050),
            ).andExpect { status { isCreated() } }
            message(scene.desk, bill).andExpect { status { isCreated() } }
            val again = sent(scene).first().parameters
            again.getValue("paid") shouldBe "100.50"
            again.getValue("total").toBigDecimal() - again.getValue("paid").toBigDecimal() shouldBe again.getValue("due").toBigDecimal()
            mvc.get("$BILLS/$bill") { with(scene.desk) }.andExpect { jsonPath("$.message.channel") { value("whatsapp") } }
            labs.audited(lab.tenant, "billing.bill") shouldContain "billing.bill.messaged"
        }

        @Test
        @Verifies("REQ-BILL-032")
        fun `nothing is sent on consent given for reports, for a cancelled bill, or for one a client pays`() {
            val (lab, scene) = patient(listOf("report-by-sms", "report-by-whatsapp"))
            message(scene.desk, bill(lab, scene)).andExpect { refused("BILLING_PATIENT_NOT_REACHABLE") }

            val (other, agreed) = patient(listOf("bill-by-sms"))
            val cancelled = bill(other, agreed)
            post(agreed.admin, "/api/v1/billing/refunds", mapOf("billId" to cancelled, "kind" to "cancellation", "reason" to "Wrong test"))
                .andExpect { status { isCreated() } }
            message(agreed.desk, cancelled).andExpect { refused("BILLING_BILL_CANCELLED") }
            val card = labs.rateCard(other.tenant, "Acme Steel", mapOf(other.cbc to 40_000L), kind = "corporate", onCredit = true)
            message(agreed.desk, bill(other, agreed, card)).andExpect { refused("BILLING_BILL_OF_CLIENT") }

            (sent(scene) + sent(agreed)).shouldBeEmpty()
            message(agreed.desk, bill(other, agreed)).andExpect { jsonPath("$.message.channel") { value("sms") } }
        }

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private fun sent(scene: ConsentScene) = messages.sentTo(scene.mobile).filter { it.template == TEMPLATE }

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
            val details =
                mapOf(
                    "fullName" to "Test Patient",
                    "sex" to "female",
                    "birth" to mapOf("birthYear" to BIRTH_YEAR),
                    "contacts" to listOf(mapOf("mobile" to mobile, "relationship" to "self")),
                )
            val created =
                post(desk, "/api/v1/identity/patients", details).andExpect { status { isCreated() } }.andReturn().response.contentAsString
            val scene = ConsentScene(lab.tenant, admin, desk, UUID.fromString(JsonPath.read(created, "$.id")), mobile)
            scenes.consent(scene, listOf("testing-and-reporting") + purposes, language)
            return lab to scene
        }

        private fun bill(
            lab: PricedLab,
            scene: ConsentScene,
            rateCard: UUID? = null,
        ): UUID {
            val visit = labs.visit(scene.desk, scene.patient, lab.tenant.siteId, lab.cbc, rateCard = rateCard)
            val body = post(scene.desk, BILLS, mapOf("visitId" to visit)).andExpect { status { isCreated() } }
            return UUID.fromString(JsonPath.read(body.andReturn().response.contentAsString, "$.id"))
        }

        private fun message(
            staff: RequestPostProcessor,
            bill: UUID,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("$BILLS/$bill/messages") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
            }

        private fun post(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, Any>,
        ): ResultActionsDsl =
            mvc.post(path) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private companion object {
            const val BILLS = "/api/v1/billing/bills"
            const val TEMPLATE = "billing.bill-summary"
            const val BIRTH_YEAR = 1985
        }
    }
