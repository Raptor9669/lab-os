package com.labos.billing.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.billing.events.PaymentReceived
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.hasSize
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Payments against bills: cash at the desk and UPI recorded by hand, with cash capped by law (ADR-040). */
@IntegrationTest
@RecordApplicationEvents
internal class PaymentApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-BILL-003")
        fun `the desk takes cash and records UPI until the bill is paid, each payment once`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bill = bill(desk, lab.tenant.siteId, labs.patient(desk), lab.abo, lab.cbc)
            val key = UUID.randomUUID()

            pay(desk, bill, "cash", 50_000, key = key).andExpect {
                status { isCreated() }
                jsonPath("$.paidPaise") { value(50_000) }
                jsonPath("$.duePaise") { value(10_050) }
                jsonPath("$.payments[0].method") { value("cash") }
                jsonPath("$.payments[0].reference") { doesNotExist() }
                jsonPath("$.payments[0].receivedBy") { exists() }
            }
            pay(desk, bill, "cash", 50_000, key = key).andExpect { jsonPath("$.payments.length()") { value(1) } }
            pay(labs.staff(lab.tenant, StandardRole.ACCOUNTS), bill, "upi", 10_050, reference = " 61234567890a ").andExpect {
                status { isCreated() }
                jsonPath("$.paidPaise") { value(60_050) }
                jsonPath("$.duePaise") { value(0) }
                jsonPath("$.payments[*].method") { value(contains("cash", "upi")) }
                jsonPath("$.payments[1].reference") { value("61234567890A") }
            }
            pay(desk, bill, "cash", 1).andExpect { refused("amountPaise", "MoreThanDue") }

            labs.audited(lab.tenant, "billing.payment") shouldContainExactly listOf("billing.payment.received", "billing.payment.received")
            val received = events.stream(PaymentReceived::class.java).toList().filter { it.tenantId == lab.tenant.tenantId }
            received.map { it.amount.value to it.due.value } shouldContainExactly listOf(50_000L to 10_050L, 10_050L to 0L)
        }

        @Test
        @Verifies("REQ-BILL-003")
        fun `a payment names each thing it can't accept`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val bill = bill(desk, lab.tenant.siteId, patient, lab.cbc)
            pay(desk, bill(desk, lab.tenant.siteId, patient, lab.abo), "upi", 100, reference = "612345678901").andExpect {
                status { isCreated() }
            }

            pay(desk, bill, "cash", 45_001).andExpect { refused("amountPaise", "MoreThanDue") }
            pay(desk, bill, "upi", 100).andExpect { refused("reference", "Required") }
            pay(desk, bill, "upi", 100, reference = "61-23-45").andExpect { refused("reference", "Format") }
            pay(desk, bill, "upi", 100, reference = "612345678901").andExpect { refused("reference", "Used") }
            pay(desk, bill, "cash", 100, reference = "612345678902").andExpect { refused("reference", "NotAllowed") }
            pay(desk, bill, "cash", 0).andExpect { status { isBadRequest() } }
            pay(desk, UUID.randomUUID(), "cash", 100).andExpect { status { isNotFound() } }
            labs.audited(lab.tenant, "billing.payment") shouldContainExactly listOf("billing.payment.received")
        }

        @Test
        @Verifies("REQ-BILL-018")
        fun `a card and a bank transfer are recorded with their references, and a card's number is not`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bill = bill(desk, lab.tenant.siteId, labs.patient(desk), lab.abo, lab.cbc)

            pay(desk, bill, "card", 100).andExpect { refused("reference", "Required") }
            listOf("4111111111111111", "61234567890A", "123456").forEach {
                pay(desk, bill, "card", 100, reference = it).andExpect { refused("reference", "Format") }
            }
            pay(desk, bill, "card", 40_000, reference = "700000000001").andExpect { status { isCreated() } }
            listOf("4111111111111111", "SBIN1").forEach {
                pay(desk, bill, "bank-transfer", 100, reference = it).andExpect { refused("reference", "Format") }
            }
            pay(desk, bill, "bank-transfer", 20_050, reference = "testn52026122200").andExpect {
                status { isCreated() }
                jsonPath("$.duePaise") { value(0) }
                jsonPath("$.payments[*].method") { value(contains("card", "bank-transfer")) }
                jsonPath("$.payments[*].reference") { value(contains("700000000001", "TESTN52026122200")) }
            }
            val next = bill(desk, lab.tenant.siteId, labs.patient(desk), lab.abo)
            pay(desk, next, "card", 100, reference = "700000000001").andExpect { refused("reference", "Used") }
        }

        @Test
        @Verifies("REQ-BILL-004")
        fun `cash reaching ₹2 lakh is refused, for a bill and from a patient in a day`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val scan = labs.pricedTest(lab.tenant, "SCAN", 25_000_000)
            val bill = bill(desk, lab.tenant.siteId, labs.patient(desk), scan)

            pay(desk, bill, "cash", TWO_LAKH).andExpect { cashLimit() }
            pay(desk, bill, "cash", TWO_LAKH - 100).andExpect { status { isCreated() } }
            pay(desk, bill, "cash", 100).andExpect { cashLimit() }
            pay(desk, bill, "upi", 5_000_100, reference = "612345678901").andExpect {
                status { isCreated() }
                jsonPath("$.duePaise") { value(0) }
            }

            val panel = labs.pricedTest(lab.tenant, "PANEL", 15_000_000)
            val patient = labs.patient(desk)
            val morning = bill(desk, lab.tenant.siteId, patient, panel)
            val evening = bill(desk, lab.tenant.siteId, patient, panel)
            pay(desk, morning, "cash", 10_000_000).andExpect { status { isCreated() } }
            pay(desk, evening, "cash", 10_000_000).andExpect { cashLimit() }
            pay(desk, evening, "cash", 9_999_900).andExpect { status { isCreated() } }
            pay(desk, evening, "upi", 5_000_100, reference = "612345678902").andExpect { status { isCreated() } }
        }

        @Test
        @Verifies("REQ-BILL-014")
        fun `a bill has what each payment's receipt shows - who took it, how, and what is due after it`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bill = bill(desk, lab.tenant.siteId, labs.patient(desk), lab.cbc)
            pay(desk, bill, "cash", 20_000).andExpect { status { isCreated() } }
            pay(desk, bill, "upi", 10_000, "612345678901").andExpect { status { isCreated() } }

            mvc.get("$BILLS/$bill") { with(desk) }.andExpect {
                status { isOk() }
                jsonPath("$.supplier.legalName") { isNotEmpty() }
                jsonPath("$.site.name") { isNotEmpty() }
                jsonPath("$.number") { isNotEmpty() }
                jsonPath("$.patient.fullName") { isNotEmpty() }
                jsonPath("$.totalPaise") { value(45_000) }
                jsonPath("$.duePaise") { value(15_000) }
                jsonPath("$.payments[*].amountPaise") { value(containsInAnyOrder(20_000, 10_000)) }
                jsonPath("$.payments[*].method") { value(containsInAnyOrder("cash", "upi")) }
                jsonPath("$.payments[*].reference") { value(contains("612345678901")) }
                jsonPath("$.payments[*].receivedBy") { value(hasSize<String>(2)) }
                jsonPath("$.payments[*].receivedAt") { value(hasSize<String>(2)) }
            }
        }

        @Test
        @Verifies("REQ-BILL-003")
        fun `staff take payments only where they work`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bill = bill(desk, labs.addSite(lab.tenant, "KOTH"), labs.patient(desk), lab.cbc)

            pay(labs.staff(lab.tenant, StandardRole.FRONT_DESK, site = lab.tenant.siteId), bill, "cash", 100).andExpect {
                status { isNotFound() }
            }
            pay(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), bill, "cash", 100).andExpect { status { isForbidden() } }
            pay(desk, bill, "cash", 100).andExpect { status { isCreated() } }
        }

        /** A bill [desk] issued for a visit of [patient] at [site] with [tests]. */
        private fun bill(
            desk: RequestPostProcessor,
            site: SiteId,
            patient: UUID,
            vararg tests: UUID,
        ): UUID {
            val visit = labs.visit(desk, patient, site, *tests)
            val result =
                mvc
                    .post(BILLS) {
                        with(desk)
                        with(csrfToken())
                        header("Idempotency-Key", UUID.randomUUID())
                        contentType = MediaType.APPLICATION_JSON
                        content = json.writeValueAsString(mapOf("visitId" to visit))
                    }.andExpect { status { isCreated() } }
            return UUID.fromString(JsonPath.read(result.andReturn().response.contentAsString, "$.id"))
        }

        private fun pay(
            staff: RequestPostProcessor,
            bill: UUID,
            method: String,
            amountPaise: Long,
            reference: String? = null,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("$BILLS/$bill/payments") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf("method" to method, "amountPaise" to amountPaise, "reference" to reference).filterValues { it != null },
                    )
            }

        private fun MockMvcResultMatchersDsl.refused(
            field: String,
            code: String,
        ) {
            status { isBadRequest() }
            jsonPath("$.code") { value("BILLING_PAYMENT_INVALID") }
            jsonPath("$.errors[*].field") { value(contains(field)) }
            jsonPath("$.errors[*].code") { value(contains(code)) }
        }

        private fun MockMvcResultMatchersDsl.cashLimit() {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value("BILLING_CASH_LIMIT") }
        }

        private companion object {
            const val BILLS = "/api/v1/billing/bills"

            /** ₹2,00,000, the default cash limit, in paise. */
            const val TWO_LAKH = 20_000_000L
        }
    }
