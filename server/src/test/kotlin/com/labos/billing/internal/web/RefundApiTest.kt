package com.labos.billing.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.billing.internal.domain.FinancialYear
import com.labos.platform.StandardRole
import com.labos.platform.todayInIst
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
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
import java.time.Clock
import java.util.UUID

/** Refunds for bills and advances, and cancellations of bills, with approval (ADR-055). */
@IntegrationTest
internal class RefundApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val clock: Clock,
    ) {
        @Test
        @Verifies("REQ-BILL-012")
        fun `the desk asks to cancel a paid bill, someone else approves it, the money comes back, and the bill owes nothing`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val patient = labs.patient(desk)
            val bill = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))
            pay(desk, bill, "cash", 10_000).andExpect { status { isCreated() } }

            val key = UUID.randomUUID()
            val asked =
                refund(desk, mapOf("billId" to bill, "kind" to "cancellation", "method" to "cash", "reason" to " Visit called off "), key)
                    .andExpect {
                        status { isCreated() }
                        header { string("ETag", "\"1\"") }
                        jsonPath("$.status") { value("pending") }
                        jsonPath("$.kind") { value("cancellation") }
                        jsonPath("$.amountPaise") { value(10_000) }
                        jsonPath("$.reason") { value("Visit called off") }
                        jsonPath("$.bill.id") { value(bill.toString()) }
                        jsonPath("$.patient.fullName") { value("Test Patient") }
                        jsonPath("$.number") { doesNotExist() }
                        jsonPath("$.approvable") { value(false) }
                    }.id()
            refund(desk, mapOf("billId" to bill, "kind" to "cancellation", "method" to "cash", "reason" to " Visit called off "), key)
                .andExpect { status { isCreated() } }
                .id() shouldBe asked
            pay(desk, bill, "cash", 100).andExpect { refused("BILLING_REFUND_PENDING") }
            refund(desk, mapOf("billId" to bill, "kind" to "cancellation", "method" to "cash", "reason" to "Again")).andExpect {
                refused("BILLING_REFUND_PENDING")
            }
            decide(desk, asked, "approval", 1).andExpect { status { isForbidden() } }
            mvc.get(PENDING) { with(accounts) }.andExpect {
                jsonPath("$.items[*].id") { value(contains(asked.toString())) }
                jsonPath("$.items[0].approvable") { value(true) }
            }

            decide(accounts, asked, "approval", 1).andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.status") { value("issued") }
                jsonPath("$.number") { value("MAIN/${year()}/R00001") }
                jsonPath("$.decidedBy") { exists() }
            }
            mvc.get("$BILLS/$bill") { with(desk) }.andExpect {
                jsonPath("$.status") { value("cancelled") }
                jsonPath("$.number") { exists() }
                jsonPath("$.paidPaise") { value(10_000) }
                jsonPath("$.refundedPaise") { value(10_000) }
                jsonPath("$.duePaise") { value(0) }
            }
            pay(desk, bill, "cash", 100).andExpect { refused("BILLING_BILL_CANCELLED") }
            mvc.get("$DUES?patientId=$patient") { with(desk) }.andExpect { jsonPath("$.count") { value(0) } }
            mvc.get("$REFUNDS?billId=$bill") { with(desk) }.andExpect { jsonPath("$.items[0].status") { value("issued") } }
            labs.audited(lab.tenant, "billing.refund") shouldContainExactly listOf("billing.refund.requested", "billing.refund.issued")
        }

        @Test
        @Verifies("REQ-BILL-012")
        fun `those who approve refunds issue their own at once, and a bill with nothing paid is cancelled with nothing to give back`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val patient = labs.patient(admin)
            val unpaid = createBill(admin, labs.visit(admin, patient, lab.tenant.siteId, lab.cbc))

            refund(admin, mapOf("billId" to unpaid, "kind" to "cancellation", "method" to "cash", "reason" to "Wrong test")).andExpect {
                invalid("method", "NotAllowed")
            }
            refund(admin, mapOf("billId" to unpaid, "kind" to "cancellation", "reason" to "Wrong test")).andExpect {
                status { isCreated() }
                jsonPath("$.status") { value("issued") }
                jsonPath("$.amountPaise") { value(0) }
                jsonPath("$.number") { doesNotExist() }
                jsonPath("$.method") { doesNotExist() }
            }
            mvc.get("$BILLS/$unpaid") { with(admin) }.andExpect {
                jsonPath("$.status") { value("cancelled") }
                jsonPath("$.duePaise") { value(0) }
            }
            refund(admin, mapOf("billId" to unpaid, "kind" to "cancellation", "reason" to "Again")).andExpect {
                refused("BILLING_BILL_CANCELLED")
            }

            val paid = createBill(admin, labs.visit(admin, patient, lab.tenant.siteId, lab.abo))
            refund(admin, mapOf("billId" to paid, "amountPaise" to 100, "method" to "cash", "reason" to "Test not done")).andExpect {
                refused("BILLING_BILL_DUE")
            }
            pay(admin, paid, "cash", 15_050).andExpect { status { isCreated() } }
            refund(admin, mapOf("billId" to paid, "amountPaise" to 15_051, "method" to "cash", "reason" to "Too much")).andExpect {
                invalid("amountPaise", "MoreThanRefundable")
            }
            refund(admin, mapOf("billId" to paid, "amountPaise" to 5_000, "method" to "upi", "reason" to "Test not done")).andExpect {
                status { isCreated() }
                jsonPath("$.status") { value("issued") }
                jsonPath("$.number") { value("MAIN/${year()}/R00001") }
            }
            mvc.get("$BILLS/$paid") { with(admin) }.andExpect {
                jsonPath("$.status") { value("issued") }
                jsonPath("$.refundedPaise") { value(5_000) }
                jsonPath("$.duePaise") { value(0) }
            }
            refund(admin, mapOf("billId" to paid, "amountPaise" to 10_051, "method" to "cash", "reason" to "Too much")).andExpect {
                invalid("amountPaise", "MoreThanRefundable")
            }
        }

        @Test
        @Verifies("REQ-BILL-012")
        fun `what is left of an advance is given back, and what waits to be is not spent`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val patient = labs.patient(desk)
            val advance = takeAdvance(desk, patient, lab.tenant.siteId.value, 50_000)

            refund(desk, mapOf("advanceId" to advance, "kind" to "cancellation", "reason" to "No")).andExpect {
                invalid("kind", "NotAllowed")
            }
            refund(desk, mapOf("advanceId" to advance, "amountPaise" to 50_001, "method" to "cash", "reason" to "Leaving")).andExpect {
                invalid("amountPaise", "MoreThanRefundable")
            }
            val asked =
                refund(desk, mapOf("advanceId" to advance, "amountPaise" to 30_000, "method" to "cash", "reason" to "Leaving"))
                    .andExpect {
                        jsonPath("$.status") { value("pending") }
                        jsonPath("$.advance.id") { value(advance.toString()) }
                    }.id()
            mvc.get("$ADVANCES/$advance") { with(desk) }.andExpect {
                jsonPath("$.refundedPaise") { value(30_000) }
                jsonPath("$.leftPaise") { value(20_000) }
            }
            val bill = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))
            pay(desk, bill, "advance", 20_001, advance = advance).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].code") { value("MoreThanLeft") }
            }

            decide(accounts, asked, "refusal", 1, mapOf("note" to " Spend it on the bill ")).andExpect {
                jsonPath("$.status") { value("refused") }
                jsonPath("$.note") { value("Spend it on the bill") }
            }
            decide(accounts, asked, "approval", 1).andExpect { status { isPreconditionFailed() } }
            mvc.get("$ADVANCES/$advance") { with(desk) }.andExpect { jsonPath("$.leftPaise") { value(50_000) } }

            val again =
                refund(desk, mapOf("advanceId" to advance, "amountPaise" to 50_000, "method" to "upi", "reason" to "Leaving")).id()
            decide(desk, again, "withdrawal", 1).andExpect { jsonPath("$.status") { value("withdrawn") } }
            decide(accounts, again, "approval", 2).andExpect { refused("BILLING_REFUND_DECIDED") }
        }

        @Test
        @Verifies("REQ-BILL-012")
        fun `an approver can't approve their own, a refund elsewhere is none to staff, and a refund names one thing`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val patient = labs.patient(desk)
            val bill = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))
            val kothrud = labs.addSite(lab.tenant, "KOTH")
            val elsewhere = labs.staff(lab.tenant, StandardRole.ACCOUNTS, site = kothrud)

            refund(elsewhere, mapOf("billId" to bill, "kind" to "cancellation", "reason" to "No")).andExpect { status { isNotFound() } }
            val asked = refund(desk, mapOf("billId" to bill, "kind" to "cancellation", "reason" to "No")).id()
            decide(elsewhere, asked, "approval", 1).andExpect { status { isNotFound() } }
            mvc.get(PENDING) { with(elsewhere) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$REFUNDS/$asked") { with(elsewhere) }.andExpect { status { isNotFound() } }
            refund(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), mapOf("billId" to bill, "reason" to "No")).andExpect {
                status { isForbidden() }
            }

            refund(desk, mapOf("reason" to "No", "amountPaise" to 1, "method" to "cash")).andExpect { invalid("billId", "Required") }
            refund(
                desk,
                mapOf("billId" to bill, "advanceId" to UUID.randomUUID(), "amountPaise" to 1, "method" to "cash", "reason" to "No"),
            )
                .andExpect { invalid("advanceId", "NotAllowed") }
            refund(desk, mapOf("billId" to bill, "kind" to "cancellation", "amountPaise" to 1, "reason" to " ")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].field") { value(contains("amountPaise", "reason")) }
            }
            refund(desk, mapOf("billId" to bill, "amountPaise" to 1, "reason" to "No")).andExpect { invalid("method", "Required") }
            mvc.get(REFUNDS) { with(desk) }.andExpect { status { isBadRequest() } }

            val mine =
                refund(
                    accounts,
                    mapOf(
                        "advanceId" to takeAdvance(desk, patient, lab.tenant.siteId.value, 100),
                        "amountPaise" to 100,
                        "method" to "cash",
                        "reason" to "Mine",
                    ),
                )
            mine.andExpect { jsonPath("$.status") { value("issued") } }
        }

        private fun refund(
            staff: RequestPostProcessor,
            body: Map<String, Any>,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(REFUNDS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun decide(
            staff: RequestPostProcessor,
            refund: UUID,
            decision: String,
            version: Int,
            body: Map<String, Any>? = null,
        ): ResultActionsDsl =
            mvc.post("$REFUNDS/$refund/$decision") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                if (body != null) {
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(body)
                }
            }

        private fun takeAdvance(
            staff: RequestPostProcessor,
            patient: UUID,
            site: UUID,
            amountPaise: Long,
        ): UUID =
            mvc
                .post(ADVANCES) {
                    with(staff)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        json.writeValueAsString(
                            mapOf("patientId" to patient, "siteId" to site, "method" to "cash", "amountPaise" to amountPaise),
                        )
                }.andExpect { status { isCreated() } }
                .id()

        private fun pay(
            staff: RequestPostProcessor,
            bill: UUID,
            method: String,
            amountPaise: Long,
            advance: UUID? = null,
        ): ResultActionsDsl =
            mvc.post("$BILLS/$bill/payments") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf("method" to method, "amountPaise" to amountPaise, "advanceId" to advance).filterValues { it != null },
                    )
            }

        private fun createBill(
            staff: RequestPostProcessor,
            visit: UUID,
        ): UUID =
            mvc
                .post(BILLS) {
                    with(staff)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(mapOf("visitId" to visit))
                }.andExpect { status { isCreated() } }
                .id()

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private fun MockMvcResultMatchersDsl.invalid(
            field: String,
            code: String,
        ) {
            status { isBadRequest() }
            jsonPath("$.code") { value("BILLING_REFUND_INVALID") }
            jsonPath("$.errors[0].field") { value(field) }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private fun year(): String = FinancialYear.of(clock.todayInIst()).code

        private companion object {
            const val BILLS = "/api/v1/billing/bills"
            const val ADVANCES = "/api/v1/billing/advances"
            const val DUES = "/api/v1/billing/dues"
            const val REFUNDS = "/api/v1/billing/refunds"
            const val PENDING = "/api/v1/billing/pending-refunds"
        }
    }
