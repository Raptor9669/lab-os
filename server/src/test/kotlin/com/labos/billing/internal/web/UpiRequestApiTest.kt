package com.labos.billing.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.integration.internal.adapters.simulator.SimulatorGateway
import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.platform.todayInIst
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Duration
import java.util.UUID

/** A bill's UPI QR for the exact amount, paid through the lab's own gateway (ADR-062). */
@IntegrationTest
@Verifies("REQ-BILL-015")
internal class UpiRequestApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val clock: Clock,
    ) {
        @Test
        fun `the desk shows a QR for what is due, and the gateway's notice records it as the desk's payment`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val bill = createBill(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc))

            mvc.get("$BILLS/$bill") { with(desk) }.andExpect { jsonPath("$.upiQrAvailable") { value(false) } }
            makeQr(desk, bill, 45_000).andExpect { refused("INTEGRATION_PAYMENT_GATEWAY_NOT_CONNECTED") }
            val webhook = connect(admin)
            mvc.get("$BILLS/$bill") { with(desk) }.andExpect { jsonPath("$.upiQrAvailable") { value(true) } }
            makeQr(desk, bill, 45_001).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("BILLING_UPI_REQUEST_INVALID") }
                jsonPath("$.errors[0].field") { value("amountPaise") }
                jsonPath("$.errors[0].code") { value("MoreThanDue") }
            }
            val first =
                makeQr(desk, bill, 20_000).andExpect {
                    status { isCreated() }
                    jsonPath("$.status") { value("waiting") }
                    jsonPath("$.amountPaise") { value(20_000) }
                    jsonPath("$.payeeVpa") { value("citylab@okaxis") }
                    jsonPath("$.upiUri") { value(containsString("&am=200.00&cu=INR")) }
                    jsonPath("$.qrCode") { value(startsWith("data:image/svg+xml;base64,")) }
                }.id()
            val second = makeQr(desk, bill, 45_000).andExpect { status { isCreated() } }.id()
            getQr(desk, bill, first).andExpect { jsonPath("$.status") { value("cancelled") } }
            mvc.get("$BILLS/$bill") { with(desk) }.andExpect { jsonPath("$.upiWaiting.id") { value(second.toString()) } }

            // While it waits, the bill is paid no other way and refunded not at all.
            pay(desk, bill, mapOf("method" to "cash", "amountPaise" to 45_000)).andExpect { refused("BILLING_UPI_WAITING") }
            post(desk, REFUNDS, mapOf("billId" to bill, "kind" to "cancellation", "reason" to "Patient left"))
                .andExpect { refused("BILLING_UPI_WAITING") }

            receivePaid(webhook, orderOf(desk, bill, second), 45_000).andExpect { status { isNoContent() } }
            await().atMost(WAIT).until { paidOf(desk, bill) == 45_000 }
            mvc.get("$BILLS/$bill") { with(desk) }.andExpect {
                jsonPath("$.duePaise") { value(0) }
                jsonPath("$.payments.length()") { value(1) }
                jsonPath("$.payments[0].method") { value("upi-gateway") }
                jsonPath("$.payments[0].reference") { value("UTR4500001234") }
                jsonPath("$.payments[0].receivedBy") { exists() }
                jsonPath("$.upiWaiting") { doesNotExist() }
            }
            getQr(desk, bill, second).andExpect {
                jsonPath("$.status") { value("paid") }
                jsonPath("$.paymentId") { exists() }
            }
            // The gateway's money goes to the lab's bank account, not the desk's till.
            mvc.get("/api/v1/billing/day-close?siteId=${lab.tenant.siteId.value}&date=${clock.instant().atZone(IST).toLocalDate()}") {
                with(desk)
            }.andExpect {
                jsonPath("$.takings.cashInPaise") { value(0) }
                jsonPath("$.takings.upiInPaise") { value(0) }
            }
            labs.audited(lab.tenant, "billing") shouldContainExactly
                listOf(
                    "billing.bill.issued",
                    "billing.upi-request.made",
                    "billing.upi-request.cancelled",
                    "billing.upi-request.made",
                    "billing.payment.received",
                )
        }

        @Test
        fun `money that can no longer be applied is recorded nowhere, and its QR is marked for refunding`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val webhook = connect(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
            val bill = createBill(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc))
            val qr = makeQr(desk, bill, 45_000).id()
            val order = orderOf(desk, bill, qr)

            cancel(desk, bill, qr).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("cancelled") }
            }
            cancel(desk, bill, qr).andExpect { refused("BILLING_UPI_REQUEST_CLOSED") }
            pay(desk, bill, mapOf("method" to "cash", "amountPaise" to 45_000)).andExpect { status { isCreated() } }

            // The gateway took the money before it heard of the cancellation.
            receivePaid(webhook, order, 45_000).andExpect { status { isNoContent() } }
            await().atMost(WAIT).until { statusOf(desk, bill, qr) == "unmatched" }
            mvc.get("$BILLS/$bill") { with(desk) }.andExpect {
                jsonPath("$.paidPaise") { value(45_000) }
                jsonPath("$.payments.length()") { value(1) }
                jsonPath("$.payments[0].method") { value("cash") }
            }
            labs.audited(lab.tenant, "billing.upi-request") shouldContainExactly
                listOf("billing.upi-request.made", "billing.upi-request.cancelled", "billing.upi-request.unmatched")
        }

        @Test
        @Verifies("REQ-BILL-016")
        fun `a payment the desk recorded by its UTR while the gateway was slow is the QR's payment, not money to give back`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val webhook = connect(admin)
            val patient = labs.patient(desk)
            val bill = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))
            val qr = makeQr(desk, bill, 45_000).id()
            val order = orderOf(desk, bill, qr)
            cancel(desk, bill, qr).andExpect { status { isOk() } }
            pay(desk, bill, mapOf("method" to "upi", "amountPaise" to 45_000, "reference" to "450000123456"))
                .andExpect { status { isCreated() } }

            receivePaid(webhook, order, 45_000, "450000123456")
            await().atMost(WAIT).until { statusOf(desk, bill, qr) == "paid" }
            paidOf(desk, bill) shouldBe 45_000
            unmatched(admin).andExpect { jsonPath("$.items.length()") { value(0) } }

            // The same UTR for money of another amount, or on another bill, is for a person to look at.
            val other = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))
            val second = makeQr(desk, other, 45_000).id()
            receivePaid(webhook, orderOf(desk, other, second), 45_000, "450000123456")
            await().atMost(WAIT).until { statusOf(desk, other, second) == "unmatched" }
            unmatched(admin).andExpect { jsonPath("$.items[0].reason") { value("reference-used") } }
        }

        @Test
        @Verifies("REQ-BILL-016")
        fun `money no bill could take waits for an approver at its site, who records the gateway's refund once`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val webhook = connect(admin)
            val patient = labs.patient(desk)
            val paidByCash = paidTwice(desk, webhook, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc), "UTR4500000001")
            val cancelled = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))
            val late = makeQr(desk, cancelled, 45_000).id()
            val order = orderOf(desk, cancelled, late)
            cancel(desk, cancelled, late)
            post(admin, REFUNDS, mapOf("billId" to cancelled, "kind" to "cancellation", "reason" to "Patient left"))
                .andExpect { status { isCreated() } }
            receivePaid(webhook, order, 45_000, "UTR4500000002")
            await().atMost(WAIT).until { statusOf(desk, cancelled, late) == "unmatched" }

            // Only approvers of refunds see them, and only at their own sites.
            unmatched(desk).andExpect { status { isForbidden() } }
            val elsewhere = labs.staff(lab.tenant, StandardRole.ACCOUNTS, site = labs.addSite(lab.tenant, "KOTH"))
            unmatched(elsewhere).andExpect { jsonPath("$.items.length()") { value(0) } }
            recordRefund(elsewhere, paidByCash, "rfnd_1").andExpect { status { isNotFound() } }
            val otherLab = labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN)
            unmatched(otherLab).andExpect { jsonPath("$.items.length()") { value(0) } }
            recordRefund(otherLab, paidByCash, "rfnd_1").andExpect { status { isNotFound() } }

            unmatched(admin).andExpect {
                jsonPath("$.items.length()") { value(2) }
                jsonPath("$.items[0].id") { value(paidByCash.toString()) }
                jsonPath("$.items[0].amountPaise") { value(45_000) }
                jsonPath("$.items[0].upiReference") { value("UTR4500000001") }
                jsonPath("$.items[0].reason") { value("more-than-due") }
                jsonPath("$.items[0].patient.id") { value(patient.toString()) }
                jsonPath("$.items[1].bill.id") { value(cancelled.toString()) }
                jsonPath("$.items[1].reason") { value("bill-cancelled") }
            }

            recordRefund(admin, paidByCash, "  ").andExpect { invalidReference("Required") }
            recordRefund(admin, paidByCash, " rfnd_1 ").andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.refundReference") { value("rfnd_1") }
                jsonPath("$.refundedAt") { exists() }
            }
            recordRefund(admin, paidByCash, "rfnd_2").andExpect { status { isPreconditionFailed() } }
            recordRefund(admin, paidByCash, "rfnd_2", version = 2).andExpect { refused("BILLING_UNMATCHED_PAYMENT_REFUNDED") }
            recordRefund(admin, late, "rfnd_1").andExpect { invalidReference("Used") }
            unmatched(admin).andExpect {
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].id") { value(late.toString()) }
            }
            labs.audited(lab.tenant, "billing.unmatched-payment") shouldContainExactly listOf("billing.unmatched-payment.refunded")
        }

        @Test
        @Verifies("REQ-BILL-016", "REQ-BILL-020")
        fun `a bill with a cheque at the bank takes no UPI, even money the gateway took before`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val webhook = connect(admin)
            val bill = createBill(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc))
            val qr = makeQr(desk, bill, 45_000).id()
            val order = orderOf(desk, bill, qr)
            val cheque =
                mapOf(
                    "payerName" to "Acme Steel Limited",
                    "method" to "cheque",
                    "reference" to "000123",
                    "bankName" to "Fixture Bank",
                    "datedOn" to clock.todayInIst().toString(),
                    "lines" to listOf(mapOf("billId" to bill, "amountPaise" to 45_000)),
                )
            post(admin, "/api/v1/billing/payer-receipts", cheque).andExpect { jsonPath("$.errors[0].code") { value("UpiWaiting") } }
            cancel(desk, bill, qr)
            post(admin, "/api/v1/billing/payer-receipts", cheque).andExpect { status { isCreated() } }

            makeQr(desk, bill, 45_000).andExpect { refused("BILLING_CHEQUE_WAITING") }
            receivePaid(webhook, order, 45_000, "UTR4500000009")
            await().atMost(WAIT).until { statusOf(desk, bill, qr) == "unmatched" }
            unmatched(admin).andExpect { jsonPath("$.items[0].reason") { value("cheque-waiting") } }
        }

        @Test
        fun `a QR is the bill's site's, and only billers make one`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            connect(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
            val bill = createBill(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc))
            val qr = makeQr(desk, bill, 45_000).id()
            val kothrud = labs.addSite(lab.tenant, "KOTH")
            val elsewhere = labs.staff(lab.tenant, StandardRole.FRONT_DESK, site = kothrud)

            makeQr(elsewhere, bill, 45_000).andExpect { status { isNotFound() } }
            getQr(elsewhere, bill, qr).andExpect { status { isNotFound() } }
            makeQr(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), bill, 45_000).andExpect { status { isForbidden() } }
            getQr(desk, UUID.randomUUID(), qr).andExpect { status { isNotFound() } }
        }

        private fun connect(admin: RequestPostProcessor): String {
            val body =
                mapOf(
                    "provider" to "simulator",
                    "payeeVpa" to "citylab@okaxis",
                    "payeeName" to "City Lab",
                    "secrets" to mapOf("webhookSecret" to SECRET),
                )
            val response =
                mvc
                    .put("/api/v1/integration/payment-gateway") {
                        with(admin)
                        with(csrfToken())
                        contentType = MediaType.APPLICATION_JSON
                        content = json.writeValueAsString(body)
                    }.andExpect { status { isOk() } }
                    .andReturn()
            return JsonPath.read(response.response.contentAsString, "$.connected.webhookPath")
        }

        /** The gateway's order for [qr], which its QR's link names. */
        private fun orderOf(
            staff: RequestPostProcessor,
            bill: UUID,
            qr: UUID,
        ): String {
            val uri: String = JsonPath.read(getQr(staff, bill, qr).andReturn().response.contentAsString, "$.upiUri")
            return uri.substringAfter("&tr=").substringBefore("&")
        }

        /** A QR of [visit]'s bill whose money came in after the desk had cancelled it and taken cash. */
        private fun paidTwice(
            desk: RequestPostProcessor,
            webhook: String,
            visit: UUID,
            utr: String,
        ): UUID {
            val bill = createBill(desk, visit)
            val qr = makeQr(desk, bill, 45_000).id()
            val order = orderOf(desk, bill, qr)
            cancel(desk, bill, qr)
            pay(desk, bill, mapOf("method" to "cash", "amountPaise" to 45_000)).andExpect { status { isCreated() } }
            receivePaid(webhook, order, 45_000, utr)
            await().atMost(WAIT).until { statusOf(desk, bill, qr) == "unmatched" }
            return qr
        }

        private fun unmatched(staff: RequestPostProcessor): ResultActionsDsl = mvc.get(UNMATCHED) { with(staff) }

        private fun recordRefund(
            staff: RequestPostProcessor,
            payment: UUID,
            reference: String,
            version: Int = 1,
        ): ResultActionsDsl =
            mvc.post("$UNMATCHED/$payment/refund") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("refundReference" to reference))
            }

        private fun MockMvcResultMatchersDsl.invalidReference(code: String) {
            status { isBadRequest() }
            jsonPath("$.code") { value("BILLING_REFUND_INVALID") }
            jsonPath("$.errors[0].field") { value("refundReference") }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun receivePaid(
            webhook: String,
            order: String,
            amountPaise: Long,
            utr: String = "UTR4500001234",
        ): ResultActionsDsl {
            val body =
                json.writeValueAsString(
                    mapOf(
                        "eventId" to "evt-$order",
                        "orderId" to order,
                        "status" to "paid",
                        "amountPaise" to amountPaise,
                        "utr" to utr,
                        "paidAt" to clock.instant().toString(),
                    ),
                )
            return mvc.post(webhook) {
                contentType = MediaType.APPLICATION_JSON
                content = body
                header(SimulatorGateway.SIGNATURE_HEADER, "sha256=" + SimulatorGateway.signature(SECRET, body.toByteArray()))
            }
        }

        private fun paidOf(
            staff: RequestPostProcessor,
            bill: UUID,
        ): Int = JsonPath.read(mvc.get("$BILLS/$bill") { with(staff) }.andReturn().response.contentAsString, "$.paidPaise")

        private fun statusOf(
            staff: RequestPostProcessor,
            bill: UUID,
            qr: UUID,
        ): String = JsonPath.read(getQr(staff, bill, qr).andReturn().response.contentAsString, "$.status")

        private fun makeQr(
            staff: RequestPostProcessor,
            bill: UUID,
            amountPaise: Long,
        ): ResultActionsDsl = post(staff, "$BILLS/$bill/upi-requests", mapOf("amountPaise" to amountPaise))

        private fun getQr(
            staff: RequestPostProcessor,
            bill: UUID,
            qr: UUID,
        ): ResultActionsDsl = mvc.get("$BILLS/$bill/upi-requests/$qr") { with(staff) }

        private fun cancel(
            staff: RequestPostProcessor,
            bill: UUID,
            qr: UUID,
        ): ResultActionsDsl =
            mvc.post("$BILLS/$bill/upi-requests/$qr/cancellation") {
                with(staff)
                with(csrfToken())
            }

        private fun pay(
            staff: RequestPostProcessor,
            bill: UUID,
            body: Map<String, Any>,
        ): ResultActionsDsl = post(staff, "$BILLS/$bill/payments", body)

        private fun createBill(
            staff: RequestPostProcessor,
            visit: UUID,
        ): UUID = post(staff, BILLS, mapOf("visitId" to visit)).andExpect { status { isCreated() } }.id()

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

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private companion object {
            const val BILLS = "/api/v1/billing/bills"
            const val REFUNDS = "/api/v1/billing/refunds"
            const val UNMATCHED = "/api/v1/billing/unmatched-payments"
            const val SECRET = "webhook-secret-for-tests-only"
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
