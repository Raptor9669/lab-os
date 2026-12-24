package com.labos.billing.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.platform.todayInIst
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestLabs
import com.labos.test.TestSignIn
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.endsWith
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
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

/** Putting a bill or a payment right, and the lists that catch what was missed (ADR-139). */
@IntegrationTest
internal class BillCorrectionApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        private val json: JsonMapper,
        private val clock: Clock,
    ) {
        @Test
        @Verifies("REQ-BILL-023")
        fun `a payment typed wrong is reversed once approved, so the bill is due again and the till holds what it should`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val bill = createBill(desk, visit(lab, desk))
            val payment = pay(desk, bill, "cash", CBC).paymentId()
            getBill(desk, bill).andExpect { jsonPath("$.payments[0].reversible") { value(true) } }

            val asked =
                refund(desk, mapOf("billId" to bill, "kind" to "reversal", "paymentId" to payment, "reason" to "Paid 50, typed 450"))
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.status") { value("pending") }
                        jsonPath("$.amountPaise") { value(CBC) }
                        jsonPath("$.method") { value("cash") }
                    }.id()
            getBill(desk, bill).andExpect { jsonPath("$.duePaise") { value(0) } }
            approve(accounts, asked).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("issued") }
                jsonPath("$.number") { doesNotExist() }
            }

            getBill(desk, bill).andExpect {
                jsonPath("$.paidPaise") { value(0) }
                jsonPath("$.duePaise") { value(CBC) }
                jsonPath("$.refundedPaise") { value(0) }
                jsonPath("$.payments[0].reversedAt") { exists() }
                jsonPath("$.payments[0].reversible") { doesNotExist() }
            }
            refund(desk, mapOf("billId" to bill, "kind" to "reversal", "paymentId" to payment, "reason" to "Again"))
                .andExpect { invalid("paymentId", "Unknown") }
            pay(desk, bill, "cash", 5_000).andExpect {
                status { isCreated() }
                jsonPath("$.duePaise") { value(CBC - 5_000) }
            }
            // Who took it, not who noticed, has it out of their day.
            day(desk, lab).andExpect {
                jsonPath("$.takings.cashInPaise") { value(CBC + 5_000) }
                jsonPath("$.takings.cashOutPaise") { value(CBC) }
                jsonPath("$.takings.expectedCashPaise") { value(5_000) }
            }
            day(accounts, lab).andExpect { jsonPath("$.takings.cashOutPaise") { value(0) } }
        }

        @Test
        @Verifies("REQ-BILL-023")
        fun `a reversed UPI payment frees its reference, and one an advance made goes back to the advance`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val patient = labs.patient(admin)
            val wrong = createBill(admin, labs.visit(admin, patient, lab.tenant.siteId, lab.cbc))
            val right = createBill(admin, labs.visit(admin, patient, lab.tenant.siteId, lab.abo))
            val utr = "UPI${UUID.randomUUID().toString().take(8).uppercase()}"
            val payment = pay(admin, wrong, "upi", ABO, utr).paymentId()
            pay(admin, right, "upi", ABO, utr).andExpect { status { isBadRequest() } }

            reverse(admin, wrong, payment).andExpect { jsonPath("$.status") { value("issued") } }
            pay(admin, right, "upi", ABO, utr).andExpect {
                status { isCreated() }
                jsonPath("$.duePaise") { value(0) }
            }

            val advance = takeAdvance(admin, patient, lab, 10_000)
            val fromAdvance = pay(admin, wrong, "advance", 10_000, advance = advance).paymentId()
            getAdvance(admin, advance).andExpect { jsonPath("$.leftPaise") { value(0) } }
            reverse(admin, wrong, fromAdvance).andExpect { status { isCreated() } }
            getAdvance(admin, advance).andExpect { jsonPath("$.leftPaise") { value(10_000) } }
        }

        @Test
        @Verifies("REQ-BILL-023")
        fun `money already given back is not taken off its bill as well`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val bill = createBill(admin, visit(lab, admin))
            val payment = pay(admin, bill, "cash", CBC).paymentId()
            refund(admin, mapOf("billId" to bill, "amountPaise" to 1_000, "method" to "cash", "reason" to "Test not done"))
                .andExpect { status { isCreated() } }

            reverse(admin, bill, payment).andExpect { invalid("paymentId", "Refunded") }
        }

        @Test
        @Verifies("REQ-ORDR-026", "REQ-BILL-030")
        fun `a visit priced on the wrong card is priced again once its bill is cancelled, and its bill names the client`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val client = mapOf("legalName" to "Acme Steel Limited", "address" to "Plot 1\nSector 2", "gstin" to "06AAAAA0000A1Z6")
            val card =
                labs.rateCard(
                    lab.tenant,
                    "Acme Steel",
                    mapOf(lab.cbc to 40_000L),
                    "corporate",
                    referenceLabel = "Employee ID",
                    client = client,
                )
            val visit = visit(lab, admin)
            val first = createBill(admin, visit)

            fun correct(
                card: UUID?,
                reference: String? = null,
                reason: String = "Company card shown late",
                staff: RequestPostProcessor = admin,
            ) = post(
                staff,
                "/api/v1/orders/visits/$visit/rate-card-corrections",
                listOfNotNull(card?.let { "rateCardId" to it }, reference?.let { "rateCardReference" to it }, "reason" to reason).toMap(),
            )
            correct(card, "EMP-0042").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("BILLING_BILL_STANDS") }
            }
            refund(admin, mapOf("billId" to first, "kind" to "rebill", "reason" to "Wrong rate card"))
            correct(card).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("rateCardReference") }
            }
            correct(null).andExpect { jsonPath("$.errors[0].code") { value("Unchanged") } }
            val unpriced = labs.rateCard(lab.tenant, "Fixture Scheme", emptyMap())
            correct(unpriced).andExpect {
                jsonPath("$.errors[0].field") { value("tests[1]") }
                jsonPath("$.errors[0].code") { value("NotPriced") }
            }
            correct(card, "EMP-0042", staff = labs.staff(labs.withPricedTests().tenant, StandardRole.LAB_ADMIN)).andExpect {
                status { isNotFound() }
            }

            correct(card, "EMP-0042").andExpect {
                status { isCreated() }
                jsonPath("$.totalPaise") { value(40_000) }
                jsonPath("$.rateCard.reference") { value("EMP-0042") }
                jsonPath("$.items[0].status") { value("ordered") }
                jsonPath("$.rateCardCorrections.length()") { value(1) }
                jsonPath("$.rateCardCorrections[0].previousCard") { doesNotExist() }
                jsonPath("$.rateCardCorrections[0].previousTotalPaise") { value(CBC) }
                jsonPath("$.rateCardCorrections[0].card") { value("Acme Steel") }
                jsonPath("$.rateCardCorrections[0].correctedBy") { exists() }
            }
            getBill(admin, createBill(admin, visit)).andExpect {
                jsonPath("$.totalPaise") { value(40_000) }
                jsonPath("$.rateCard.client.legalName") { value("Acme Steel Limited") }
                jsonPath("$.rateCard.client.address") { value("Plot 1\nSector 2") }
                jsonPath("$.rateCard.client.gstin") { value("06AAAAA0000A1Z6") }
            }
            getBill(admin, first).andExpect { jsonPath("$.totalPaise") { value(CBC) } }
            labs.audited(lab.tenant, "orders").count { it == "orders.visit.rate-card-corrected" } shouldBe 1
        }

        @Test
        @Verifies("REQ-BILL-024")
        fun `a bill cancelled to be billed again keeps its tests, and what was paid pays the new one`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val visit = visit(lab, admin)
            post(admin, "/api/v1/billing/discounts", mapOf("visitId" to visit, "amountPaise" to 5_000, "reason" to "Staff family"))
            val first = createBill(admin, visit)
            pay(admin, first, "cash", 30_000)

            val cancelled =
                refund(admin, mapOf("billId" to first, "kind" to "rebill", "reason" to "Wrong discount")).andExpect {
                    status { isCreated() }
                    jsonPath("$.amountPaise") { value(0) }
                    jsonPath("$.tests.length()") { value(1) }
                    jsonPath("$.movedTo.number") { exists() }
                }
            labs.itemStatuses(admin, visit) shouldContainExactly listOf("ordered")
            getBill(admin, first).andExpect {
                jsonPath("$.status") { value("cancelled") }
                jsonPath("$.toBillAgain") { value(true) }
            }
            unbilled(admin, lab).andExpect { jsonPath("$.items[*].visitId") { value(contains(visit.toString())) } }

            val second = createBill(admin, visit)
            getBill(admin, second).andExpect {
                jsonPath("$.totalPaise") { value(CBC) }
                jsonPath("$.discount") { doesNotExist() }
                jsonPath("$.supplementary") { doesNotExist() }
                jsonPath("$.replaces") { value(endsWith("/000001")) }
            }
            unbilled(admin, lab).andExpect { jsonPath("$.items.length()") { value(0) } }
            val advance = UUID.fromString(JsonPath.read(cancelled.body(), "$.movedTo.id"))
            getAdvance(admin, advance).andExpect {
                jsonPath("$.method") { value("moved") }
                jsonPath("$.fromBill.id") { value(first.toString()) }
                jsonPath("$.leftPaise") { value(30_000) }
            }
            pay(admin, second, "advance", 30_000, advance = advance).andExpect { jsonPath("$.duePaise") { value(CBC - 30_000) } }
            // The money came once, so the day and the register hold it once.
            day(admin, lab).andExpect { jsonPath("$.takings.expectedCashPaise") { value(30_000) } }
            money(admin, lab).andExpect { jsonPath("$.items[*].amountPaise") { value(contains(30_000)) } }
        }

        @Test
        @Verifies("REQ-ORDR-022", "REQ-BILL-029")
        fun `a visit on the wrong patient moves once its bill is cancelled to bill again, and what was paid follows it`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = visit(lab, admin)
            val right = labs.patient(admin)
            val first = createBill(admin, visit)
            pay(admin, first, "cash", CBC)
            val moves = "/api/v1/orders/visits/$visit/patient-moves"
            val move = mapOf("patientId" to right, "reason" to "Registered on a patient of the same name")

            post(desk, moves, move).andExpect { status { isForbidden() } }
            post(admin, moves, move).andExpect { refused("BILLING_VISIT_STILL_BILLED") }
            val cancelled = refund(admin, mapOf("billId" to first, "kind" to "rebill", "reason" to "Wrong patient"))
            post(admin, moves, mapOf("patientId" to UUID.randomUUID(), "reason" to " ")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].field") { value(contains("reason", "patientId")) }
            }
            post(admin, moves, move).andExpect {
                status { isCreated() }
                jsonPath("$.patient.id") { value(right.toString()) }
                jsonPath("$.patientMoves.length()") { value(1) }
            }
            post(admin, moves, move).andExpect { jsonPath("$.errors[0].code") { value("Unchanged") } }

            val advance = UUID.fromString(JsonPath.read(cancelled.body(), "$.movedTo.id"))
            await().atMost(WAIT).untilAsserted {
                getAdvance(admin, advance).andExpect { jsonPath("$.patient.id") { value(right.toString()) } }
            }
            val second = createBill(admin, visit)
            pay(admin, second, "advance", CBC, advance = advance).andExpect { jsonPath("$.duePaise") { value(0) } }
            getBill(admin, first).andExpect { jsonPath("$.status") { value("cancelled") } }
        }

        @Test
        @Verifies("REQ-BILL-025")
        fun `a credit lowers what is due without money, and may settle the bill`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val bill = createBill(desk, visit(lab, desk))
            pay(desk, bill, "cash", 40_000)

            refund(desk, mapOf("billId" to bill, "kind" to "credit", "amountPaise" to 5_001, "reason" to "Won't be paid"))
                .andExpect { invalid("amountPaise", "MoreThanDue") }
            val asked = refund(desk, mapOf("billId" to bill, "kind" to "credit", "amountPaise" to 5_000, "reason" to "Won't be paid")).id()
            pay(desk, bill, "cash", 100).andExpect { status { isCreated() } }
            approve(accounts, asked).andExpect { invalid("amountPaise", "MoreThanDue") }
            post(desk, "$REFUNDS/$asked/withdrawal", version = 1).andExpect { status { isOk() } }

            refund(accounts, mapOf("billId" to bill, "kind" to "credit", "amountPaise" to 4_900, "reason" to "Won't be paid")).andExpect {
                jsonPath("$.status") { value("issued") }
                jsonPath("$.number") { value(endsWith("/R00001")) }
                jsonPath("$.method") { doesNotExist() }
            }
            getBill(desk, bill).andExpect {
                jsonPath("$.duePaise") { value(0) }
                jsonPath("$.creditedPaise") { value(4_900) }
                jsonPath("$.paidPaise") { value(40_100) }
            }
            day(accounts, lab).andExpect { jsonPath("$.takings.cashOutPaise") { value(0) } }
        }

        @Test
        @Verifies("REQ-BILL-026")
        fun `one UPI payment pays a couple's two bills, and is taken off both when it was put on the wrong ones`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val hers = createBill(desk, visit(lab, desk))
            val his = createBill(desk, visit(lab, desk))
            val utr = "UPI${UUID.randomUUID().toString().take(8).uppercase()}"
            val lines = listOf(mapOf("billId" to hers, "amountPaise" to CBC), mapOf("billId" to his, "amountPaise" to 20_000))
            val shared = mapOf("payerName" to "Test Payer", "method" to "upi", "reference" to utr, "lines" to lines)

            val receipt =
                post(desk, "/api/v1/billing/shared-payments", shared)
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.status") { value("recorded") }
                        jsonPath("$.moneyPaise") { value(CBC + 20_000) }
                    }.id()
            getBill(desk, hers).andExpect {
                jsonPath("$.duePaise") { value(0) }
                jsonPath("$.payments[0].reference") { value(utr) }
            }
            getBill(desk, his).andExpect { jsonPath("$.duePaise") { value(CBC - 20_000) } }
            day(desk, lab).andExpect { jsonPath("$.takings.upiInPaise") { value(CBC + 20_000) } }
            pay(desk, his, "upi", 100, utr).andExpect { status { isBadRequest() } }
            post(desk, "/api/v1/billing/shared-payments", shared + ("lines" to lines.take(1))).andExpect { status { isBadRequest() } }

            refund(accounts, mapOf("billId" to hers, "kind" to "rebill", "reason" to "Wrong card")).andExpect {
                refused("BILLING_PAID_BY_PAYER")
            }
            post(desk, "$RECEIPTS/$receipt/reversal", mapOf("reason" to "Wrong bills"), version = 1).andExpect { status { isForbidden() } }
            post(accounts, "$RECEIPTS/$receipt/reversal", mapOf("reason" to "Wrong bills"), version = 1).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("reversed") }
            }
            getBill(desk, hers).andExpect { jsonPath("$.duePaise") { value(CBC) } }
            day(desk, lab).andExpect { jsonPath("$.takings.expectedUpiPaise") { value(0) } }
            pay(desk, his, "upi", 100, utr).andExpect { status { isCreated() } }
        }

        @Test
        @Verifies("REQ-BILL-020")
        fun `tax a payer deducted is recorded alone when it is learned of after the money`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val bill = createBill(admin, visit(lab, admin))
            pay(accounts, bill, "cash", CBC - 4_500)
            val tax =
                mapOf(
                    "payerName" to "Test Payer",
                    "method" to "tax-deducted",
                    "datedOn" to today().toString(),
                    "lines" to listOf(mapOf("billId" to bill, "amountPaise" to 0, "taxPaise" to 4_500)),
                )

            post(accounts, RECEIPTS, tax + ("reference" to "ABC123")).andExpect { status { isBadRequest() } }
            post(accounts, RECEIPTS, tax).andExpect {
                status { isCreated() }
                jsonPath("$.moneyPaise") { value(0) }
                jsonPath("$.taxPaise") { value(4_500) }
                jsonPath("$.reference") { doesNotExist() }
            }
            getBill(accounts, bill).andExpect { jsonPath("$.duePaise") { value(0) } }
            money(accounts, lab).andExpect { jsonPath("$.items.length()") { value(1) } }
        }

        @Test
        @Verifies("REQ-BILL-027")
        fun `the visits nobody billed are listed, those on credit too, with only the tests on no bill`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val card = labs.rateCard(lab.tenant, "Acme Steel", mapOf(lab.cbc to 40_000L), kind = "corporate", onCredit = true)
            val onCredit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, rateCard = card)
            val billed = visit(lab, desk)
            createBill(desk, billed)
            val calledOff = visit(lab, desk)
            labs.cancelTests(desk, calledOff)

            unbilled(desk, lab).andExpect {
                status { isOk() }
                jsonPath("$.items[*].visitId") { value(contains(onCredit.toString())) }
                jsonPath("$.items[0].rateCard") { value("Acme Steel") }
                jsonPath("$.items[0].unbilledPaise") { value(40_000) }
                jsonPath("$.items[0].tests.length()") { value(1) }
            }
            mvc
                .get("$UNBILLED?siteId=${lab.tenant.siteId.value}&from=${today().minusDays(31)}&until=${today()}") { with(desk) }
                .andExpect { status { isBadRequest() } }
        }

        @Test
        @Verifies("REQ-BILL-022")
        fun `the money register holds every movement with its reference, so it ties to the bank by method`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val patient = labs.patient(admin)
            val bill = createBill(admin, labs.visit(admin, patient, lab.tenant.siteId, lab.cbc))
            val utr = "UPI${UUID.randomUUID().toString().take(8).uppercase()}"
            val typo = pay(admin, bill, "cash", 1_000).paymentId()
            reverse(admin, bill, typo)
            pay(admin, bill, "upi", CBC, utr)
            takeAdvance(admin, patient, lab, 7_000)
            refund(admin, mapOf("billId" to bill, "amountPaise" to 500, "method" to "upi", "reason" to "Test not done"))

            money(admin, lab).andExpect {
                status { isOk() }
                jsonPath("$.items[*].kind") { value(contains("payment", "reversal", "payment", "advance", "refund")) }
                jsonPath("$.items[*].amountPaise") { value(contains(1_000, -1_000, CBC.toInt(), 7_000, -500)) }
                jsonPath("$.items[2].reference") { value(utr) }
                jsonPath("$.items[2].by") { exists() }
            }
            labs.audited(lab.tenant, "billing.register") shouldContain "billing.register.viewed"
        }

        @Test
        @Verifies("REQ-BILL-021")
        fun `a bill cancelled later says when, so an earlier month's register explains itself`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val bill = createBill(admin, visit(lab, admin))
            refund(admin, mapOf("billId" to bill, "kind" to "cancellation", "reason" to "Called off")).andExpect { status { isCreated() } }

            mvc.get("$REGISTERS/bills?${period(lab)}") { with(admin) }.andExpect {
                jsonPath("$.items[0].status") { value("cancelled") }
                jsonPath("$.items[0].cancelledAt") { exists() }
            }
        }

        @Test
        @Verifies("REQ-BILL-028")
        fun `a till starts with a float, and its cash is banked, handed over or left for the next day`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bill = createBill(desk, visit(lab, desk))
            pay(desk, bill, "cash", 10_000)
            val close =
                mapOf(
                    "siteId" to lab.tenant.siteId.value,
                    "date" to today().toString(),
                    "countedCashPaise" to 60_000,
                    "countedUpiPaise" to 0,
                    "openingFloatPaise" to 50_000,
                )

            post(desk, CLOSES, close + ("bankedCashPaise" to 60_001)).andExpect { invalidClose("bankedCashPaise", "MoreThanCounted") }
            post(desk, CLOSES, close + ("handedOverPaise" to 100)).andExpect { invalidClose("handedOverTo", "Required") }
            post(desk, CLOSES, close + ("bankedCashPaise" to 45_000)).andExpect {
                status { isCreated() }
                jsonPath("$.cashDifferencePaise") { value(0) }
                jsonPath("$.reason") { doesNotExist() }
                jsonPath("$.cashLeftPaise") { value(15_000) }
            }
        }

        @Test
        @Verifies("REQ-BILL-028")
        fun `a supervisor closes the day of someone who can't, and says why`() {
            val lab = labs.withPricedTests()
            val left = tenants.addStaff(lab.tenant, StandardRole.FRONT_DESK)
            val desk = signIn.asStaff(lab.tenant, left)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            pay(desk, createBill(desk, visit(lab, desk)), "cash", 10_000)
            val close =
                mapOf(
                    "siteId" to lab.tenant.siteId.value,
                    "date" to today().toString(),
                    "userId" to left.userId.value,
                    "countedCashPaise" to 10_000,
                    "countedUpiPaise" to 0,
                )

            post(desk, "$CLOSES/for-others", close + ("reason" to "x")).andExpect { status { isForbidden() } }
            post(accounts, "$CLOSES/for-others", close).andExpect { invalidClose("reason", "Required") }
            post(accounts, "$CLOSES/for-others", close + ("reason" to "Left the lab")).andExpect {
                status { isCreated() }
                jsonPath("$.closedForThemBy") { exists() }
                jsonPath("$.reason") { value("Left the lab") }
            }
            mvc.get("$CLOSES?date=${today()}") { with(accounts) }.andExpect { jsonPath("$.unclosed.length()") { value(0) } }
            pay(desk, createBill(desk, visit(lab, desk)), "cash", 100).andExpect { refused("BILLING_DAY_CLOSED") }
        }

        @Test
        @Verifies("REQ-BILL-012")
        fun `a refund counts in the approver's day when they hand the money back`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val bill = createBill(desk, visit(lab, desk))
            pay(desk, bill, "cash", CBC)
            val asked =
                refund(desk, mapOf("billId" to bill, "amountPaise" to 1_000, "method" to "cash", "reason" to "Test not done")).id()

            post(accounts, "$REFUNDS/$asked/approval?handedBackByMe=true", version = 1).andExpect { status { isOk() } }
            day(desk, lab).andExpect { jsonPath("$.takings.cashOutPaise") { value(0) } }
            day(accounts, lab).andExpect { jsonPath("$.takings.cashOutPaise") { value(1_000) } }
        }

        private fun today(): LocalDate = clock.todayInIst()

        private fun visit(
            lab: PricedLab,
            staff: RequestPostProcessor,
        ): UUID = labs.visit(staff, labs.patient(staff), lab.tenant.siteId, lab.cbc)

        private fun period(lab: PricedLab): String = "siteId=${lab.tenant.siteId.value}&from=${today()}&until=${today()}"

        private fun day(
            staff: RequestPostProcessor,
            lab: PricedLab,
        ): ResultActionsDsl = mvc.get("/api/v1/billing/day-close?siteId=${lab.tenant.siteId.value}&date=${today()}") { with(staff) }

        private fun unbilled(
            staff: RequestPostProcessor,
            lab: PricedLab,
        ): ResultActionsDsl = mvc.get("$UNBILLED?${period(lab)}") { with(staff) }

        private fun money(
            staff: RequestPostProcessor,
            lab: PricedLab,
        ): ResultActionsDsl = mvc.get("$REGISTERS/money?${period(lab)}") { with(staff) }

        private fun createBill(
            staff: RequestPostProcessor,
            visit: UUID,
        ): UUID = post(staff, BILLS, mapOf("visitId" to visit)).andExpect { status { isCreated() } }.id()

        private fun getBill(
            staff: RequestPostProcessor,
            bill: UUID,
        ): ResultActionsDsl = mvc.get("$BILLS/$bill") { with(staff) }

        private fun getAdvance(
            staff: RequestPostProcessor,
            advance: UUID,
        ): ResultActionsDsl = mvc.get("$ADVANCES/$advance") { with(staff) }

        private fun takeAdvance(
            staff: RequestPostProcessor,
            patient: UUID,
            lab: PricedLab,
            amountPaise: Long,
        ): UUID =
            post(
                staff,
                ADVANCES,
                mapOf("patientId" to patient, "siteId" to lab.tenant.siteId.value, "method" to "cash", "amountPaise" to amountPaise),
            ).andExpect { status { isCreated() } }.id()

        private fun pay(
            staff: RequestPostProcessor,
            bill: UUID,
            method: String,
            amountPaise: Long,
            reference: String? = null,
            advance: UUID? = null,
        ): ResultActionsDsl =
            post(
                staff,
                "$BILLS/$bill/payments",
                buildMap {
                    put("method", method)
                    put("amountPaise", amountPaise)
                    reference?.let { put("reference", it) }
                    advance?.let { put("advanceId", it) }
                },
            )

        private fun reverse(
            staff: RequestPostProcessor,
            bill: UUID,
            payment: UUID,
        ): ResultActionsDsl =
            refund(staff, mapOf("billId" to bill, "kind" to "reversal", "paymentId" to payment, "reason" to "Typed wrong"))

        private fun refund(
            staff: RequestPostProcessor,
            body: Map<String, Any>,
        ): ResultActionsDsl = post(staff, REFUNDS, body)

        private fun approve(
            staff: RequestPostProcessor,
            refund: UUID,
        ): ResultActionsDsl = post(staff, "$REFUNDS/$refund/approval", version = 1)

        private fun post(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, Any>? = null,
            version: Int? = null,
        ): ResultActionsDsl =
            mvc.post(path) {
                with(staff)
                with(csrfToken())
                if (version == null) header("Idempotency-Key", UUID.randomUUID()) else header("If-Match", "\"$version\"")
                if (body != null) {
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(body)
                }
            }

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private fun MockMvcResultMatchersDsl.invalid(
            field: String,
            code: String,
        ) {
            status { isBadRequest() }
            jsonPath("$.errors[0].field") { value(field) }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun MockMvcResultMatchersDsl.invalidClose(
            field: String,
            code: String,
        ) {
            jsonPath("$.code") { value("BILLING_DAY_CLOSE_INVALID") }
            invalid(field, code)
        }

        private fun ResultActionsDsl.body(): String = andReturn().response.contentAsString

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(body(), "$.id"))

        /** The newest payment of the bill this answered with. */
        private fun ResultActionsDsl.paymentId(): UUID {
            andExpect { status { isCreated() } }
            return UUID.fromString(JsonPath.read<List<String>>(body(), "$.payments[*].id").last())
        }

        private companion object {
            const val BILLS = "/api/v1/billing/bills"
            const val ADVANCES = "/api/v1/billing/advances"
            const val REFUNDS = "/api/v1/billing/refunds"
            const val RECEIPTS = "/api/v1/billing/payer-receipts"
            const val REGISTERS = "/api/v1/billing/registers"
            const val UNBILLED = "/api/v1/billing/unbilled-visits"
            val WAIT: Duration = Duration.ofSeconds(10)
            const val CLOSES = "/api/v1/billing/day-closes"
            const val CBC = 45_000L
            const val ABO = 15_050L
        }
    }
