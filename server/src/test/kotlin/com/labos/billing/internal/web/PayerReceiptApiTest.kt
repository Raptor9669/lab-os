package com.labos.billing.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.platform.todayInIst
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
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
import java.sql.SQLException
import java.time.Clock
import java.util.UUID

/** A payer's transfer or cheque for one bill or many, with the tax it deducted (ADR-136). Invented payers and references. */
@IntegrationTest
internal class PayerReceiptApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val clock: Clock,
    ) {
        @Test
        @Verifies("REQ-BILL-020")
        fun `a company's transfer pays its bills at once, with the tax it deducted`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val card = labs.rateCard(lab.tenant, "Acme Steel", mapOf(lab.cbc to 40_000L), kind = "corporate")
            val (first, second) = List(2) { bill(lab, card) }
            val key = UUID.randomUUID()
            payers(accounts).andExpect {
                jsonPath("$.items[*].rateCard") { value(contains("Acme Steel")) }
                jsonPath("$.items[0].count") { value(2) }
                jsonPath("$.items[0].duePaise") { value(80_000) }
            }

            val transfer = transfer(line(first, 36_000, 4_000), line(second, 10_000), reference = " testn52026122201 ")
            val receipt =
                record(accounts, transfer, key).andExpect {
                    status { isCreated() }
                    header { string("ETag", "\"1\"") }
                    jsonPath("$.status") { value("recorded") }
                    jsonPath("$.payerName") { value("Acme Steel Limited") }
                    jsonPath("$.reference") { value("TESTN52026122201") }
                    jsonPath("$.moneyPaise") { value(46_000) }
                    jsonPath("$.taxPaise") { value(4_000) }
                    jsonPath("$.lines.length()") { value(2) }
                    jsonPath("$.settledAt") { exists() }
                }.id()
            record(accounts, transfer, key).andExpect { status { isCreated() } }.id() shouldBe receipt

            getBill(accounts, first).andExpect {
                jsonPath("$.paidPaise") { value(40_000) }
                jsonPath("$.duePaise") { value(0) }
                jsonPath("$.payments[*].method") { value(contains("bank-transfer", "tax-deducted")) }
                jsonPath("$.payments[*].amountPaise") { value(contains(36_000, 4_000)) }
                jsonPath("$.payments[*].reference") { value(contains("TESTN52026122201", "TESTN52026122201")) }
                jsonPath("$.payments[0].payerReceiptId") { value(receipt.toString()) }
            }
            getBill(accounts, second).andExpect { jsonPath("$.duePaise") { value(30_000) } }
            mvc.get("/api/v1/billing/dues?rateCard=Acme Steel") { with(accounts) }.andExpect {
                jsonPath("$.items[*].billId") { value(contains(second.toString())) }
                jsonPath("$.items[0].rateCard") { value("Acme Steel") }
                jsonPath("$.totalDuePaise") { value(30_000) }
            }
            mvc.get("/api/v1/billing/dues?rateCard=Another") { with(accounts) }.andExpect { jsonPath("$.count") { value(0) } }

            // The one transfer is recorded once, by accounts or at the desk.
            record(accounts, transfer(line(second, 100), reference = "TESTN52026122201")).andExpect { invalid("reference", "Used") }
            pay(accounts, second, mapOf("method" to "bank-transfer", "amountPaise" to 100, "reference" to "TESTN52026122201")).andExpect {
                jsonPath("$.errors[0].code") { value("Used") }
            }
            // Tax deducted brought no money, so MIS doesn't count it.
            collections(lab) shouldContainExactly listOf("bank-transfer" to 46_000L)
            labs.audited(lab.tenant, "billing.payer-receipt") shouldContainExactly listOf("billing.payer-receipt.recorded")
        }

        @Test
        @Verifies("REQ-BILL-020")
        fun `a cheque pays nothing until the bank clears it, and its bill takes nothing else meanwhile`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val bill = bill(lab)
            val receipt =
                record(accounts, cheque(line(bill, 45_000))).andExpect {
                    status { isCreated() }
                    jsonPath("$.status") { value("waiting") }
                    jsonPath("$.bankName") { value("Fixture Bank") }
                    jsonPath("$.settledAt") { doesNotExist() }
                }.id()

            getBill(accounts, bill).andExpect {
                jsonPath("$.duePaise") { value(45_000) }
                jsonPath("$.chequeWaiting") { value(true) }
                jsonPath("$.payments.length()") { value(0) }
            }
            pay(accounts, bill, mapOf("method" to "cash", "amountPaise" to 100)).andExpect { refused("BILLING_CHEQUE_WAITING") }
            post(accounts, REFUNDS, mapOf("billId" to bill, "kind" to "cancellation", "reason" to "Wrong test"))
                .andExpect { refused("BILLING_CHEQUE_WAITING") }
            record(accounts, cheque(line(bill, 100), number = "000124")).andExpect { invalid("lines[0].billId", "ChequeWaiting") }
            record(accounts, cheque(line(bill(lab), 100), bank = "FIXTURE  bank")).andExpect { invalid("reference", "Used") }
            listed(accounts, "cheques-waiting").andExpect { jsonPath("$.items[*].id") { value(contains(receipt.toString())) } }

            settle(accounts, receipt, "clearance").andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.status") { value("recorded") }
                jsonPath("$.settledAt") { exists() }
            }
            settle(accounts, receipt, "clearance").andExpect { status { isPreconditionFailed() } }
            settle(accounts, receipt, "clearance", version = 2).andExpect { refused("BILLING_PAYER_RECEIPT_SETTLED") }
            getBill(accounts, bill).andExpect {
                jsonPath("$.duePaise") { value(0) }
                jsonPath("$.chequeWaiting") { doesNotExist() }
                jsonPath("$.payments[*].method") { value(contains("cheque")) }
                jsonPath("$.payments[0].reference") { value("000123") }
            }
            listed(accounts, "cheques-waiting").andExpect { jsonPath("$.items.length()") { value(0) } }
            // The day's close shows it with the money that went to the bank.
            mvc.get("/api/v1/billing/day-close?siteId=${lab.tenant.siteId.value}&date=${clock.todayInIst()}") { with(accounts) }
                .andExpect { jsonPath("$.takings.bankInPaise") { value(45_000) } }
            labs.audited(lab.tenant, "billing.payer-receipt") shouldContainExactly
                listOf("billing.payer-receipt.recorded", "billing.payer-receipt.cleared")
        }

        @Test
        @Verifies("REQ-BILL-020")
        fun `a cheque the bank returned leaves its bill due, and may be presented again`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val bill = bill(lab)
            val receipt = record(accounts, cheque(line(bill, 45_000))).id()

            settle(accounts, receipt, "return", mapOf("reason" to "  ")).andExpect { invalid("reason", "Required") }
            settle(accounts, receipt, "return", mapOf("reason" to " Funds insufficient ")).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("returned") }
                jsonPath("$.returnReason") { value("Funds insufficient") }
            }
            settle(accounts, receipt, "clearance", version = 2).andExpect { refused("BILLING_PAYER_RECEIPT_SETTLED") }
            getBill(accounts, bill).andExpect {
                jsonPath("$.duePaise") { value(45_000) }
                jsonPath("$.chequeWaiting") { doesNotExist() }
            }
            record(accounts, cheque(line(bill, 40_000))).andExpect { status { isCreated() } }
            labs.audited(lab.tenant, "billing.payment") shouldContainExactly emptyList()
        }

        @Test
        @Verifies("REQ-BILL-020")
        fun `tax a payer deducted is never given back, and its certificate is recorded when it comes`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val bill = bill(lab)
            val receipt = record(accounts, transfer(line(bill, 40_500, 4_500))).id()
            listed(accounts, "certificates-waiting").andExpect { jsonPath("$.items[*].id") { value(contains(receipt.toString())) } }

            settle(accounts, receipt, "tax-certificate", mapOf("number" to " ")).andExpect { invalid("number", "Required") }
            settle(accounts, receipt, "tax-certificate", mapOf("number" to " TDS/0001 ")).andExpect {
                status { isOk() }
                jsonPath("$.taxCertificate.number") { value("TDS/0001") }
                jsonPath("$.version") { value(2) }
            }
            settle(accounts, receipt, "tax-certificate", mapOf("number" to "TDS/0002")).andExpect { status { isPreconditionFailed() } }
            listed(accounts, "certificates-waiting").andExpect { jsonPath("$.items.length()") { value(0) } }
            val untaxed = record(accounts, transfer(line(bill(lab), 45_000), reference = "TESTN52026122209")).id()
            settle(accounts, untaxed, "tax-certificate", mapOf("number" to "TDS/0003")).andExpect {
                refused("BILLING_PAYER_RECEIPT_SETTLED")
            }

            val refund = mapOf("billId" to bill, "method" to "bank-transfer", "reason" to "Test not done")
            post(accounts, REFUNDS, refund + ("amountPaise" to 40_501)).andExpect {
                jsonPath("$.errors[0].code") { value("MoreThanRefundable") }
            }
            post(accounts, REFUNDS, refund + ("kind" to "cancellation")).andExpect {
                status { isCreated() }
                jsonPath("$.amountPaise") { value(40_500) }
            }
        }

        @Test
        @Verifies("REQ-BILL-020")
        fun `a receipt names each thing it can't accept`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val due = bill(lab)
            val cancelled = bill(lab)
            post(accounts, REFUNDS, mapOf("billId" to cancelled, "kind" to "cancellation", "reason" to "Wrong test"))
                .andExpect { status { isCreated() } }

            record(accounts, cheque(payer = " ", number = "12345", bank = null, on = clock.todayInIst().plusDays(1).toString())).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("BILLING_PAYER_RECEIPT_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("payerName", "reference", "bankName", "datedOn", "lines")) }
                jsonPath("$.errors[*].code") { value(contains("Required", "Format", "Required", "Future", "Required")) }
            }
            record(accounts, transfer(line(due, 0, 4_500)) + ("bankName" to "Fixture Bank")).andExpect {
                jsonPath("$.errors[*].field") { value(contains("bankName", "lines")) }
                jsonPath("$.errors[*].code") { value(contains("NotAllowed", "NoMoney")) }
            }
            record(
                accounts,
                transfer(line(due, 100), line(due, 100), line(cancelled, 100), line(UUID.randomUUID(), 100), line(bill(lab), 45_000, 1)),
            ).andExpect {
                jsonPath("$.errors[*].field") {
                    value(contains("lines[1].billId", "lines[2].billId", "lines[3].billId", "lines[4].amountPaise"))
                }
                jsonPath("$.errors[*].code") { value(contains("Duplicate", "Cancelled", "Unknown", "MoreThanDue")) }
            }
            record(accounts, transfer(line(due, -1, 2), line(bill(lab), 100, -1))).andExpect {
                jsonPath("$.errors[*].field") { value(containsInAnyOrder("lines[0].amountPaise", "lines[1].taxPaise")) }
            }
            getBill(accounts, due).andExpect { jsonPath("$.paidPaise") { value(0) } }
        }

        @Test
        @Verifies("REQ-BILL-020")
        fun `only accounts and the lab admin record payers' money, for bills at every site they work at`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val atMain = labs.staff(lab.tenant, StandardRole.ACCOUNTS, site = lab.tenant.siteId)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val here = bill(lab)
            val kothrud = labs.addSite(lab.tenant, "KOTH")
            val there = createBill(desk, labs.visit(desk, labs.patient(desk), kothrud, lab.cbc))

            record(desk, transfer(line(here, 100))).andExpect { status { isForbidden() } }
            record(atMain, transfer(line(here, 100), line(there, 100))).andExpect { invalid("lines[1].billId", "Unknown") }
            val both = record(accounts, cheque(line(here, 100), line(there, 100))).andExpect { status { isCreated() } }.id()
            listed(atMain, "all").andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$RECEIPTS/$both") { with(atMain) }.andExpect { status { isNotFound() } }
            settle(atMain, both, "clearance").andExpect { status { isNotFound() } }
            val stranger = labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN)
            mvc.get("$RECEIPTS/$both") { with(stranger) }.andExpect { status { isNotFound() } }
            settle(stranger, both, "clearance").andExpect { status { isNotFound() } }
            settle(stranger, both, "return", mapOf("reason" to "Funds insufficient")).andExpect { status { isNotFound() } }
            settle(stranger, both, "tax-certificate", mapOf("number" to "TDS/0001")).andExpect { status { isNotFound() } }
            record(stranger, transfer(line(here, 100))).andExpect { invalid("lines[0].billId", "Unknown") }
            mvc.get("$RECEIPTS/$both") { with(accounts) }.andExpect {
                status { isOk() }
                header { string("ETag", "\"1\"") }
            }
        }

        @Test
        @Verifies("REQ-BILL-020")
        fun `the database refuses to change what a receipt says, or to delete one`() {
            listOf(
                "update billing.payer_receipt set money_paise = 1",
                "update billing.payer_receipt_line set amount_paise = 1",
                "delete from billing.payer_receipt",
                "delete from billing.payer_receipt_line",
            ).forEach { sql ->
                shouldThrow<SQLException> { TestDatabase.appConnection().use { it.createStatement().use { s -> s.executeUpdate(sql) } } }
                    .sqlState shouldBe INSUFFICIENT_PRIVILEGE
            }
        }

        /** What MIS counts as taken at [lab]'s site today, by method. */
        private fun collections(lab: PricedLab): List<Pair<String, Long>> {
            val today = clock.todayInIst()
            val body =
                mvc
                    .get("/api/v1/analytics/mis?siteId=${lab.tenant.siteId.value}&from=$today&until=$today") {
                        with(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
                    }.andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString
            return JsonPath.read<List<Map<String, Any>>>(body, "$.collections").map {
                it["method"].toString() to
                    (it["takenPaise"] as Number).toLong()
            }
        }

        /** A bill for a CBC of a new patient at [lab]'s first site, at the walk-in rate or on [rateCard]. */
        private fun bill(
            lab: PricedLab,
            rateCard: UUID? = null,
        ): UUID {
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            return createBill(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, rateCard = rateCard))
        }

        private fun createBill(
            staff: RequestPostProcessor,
            visit: UUID,
        ): UUID = post(staff, BILLS, mapOf("visitId" to visit)).andExpect { status { isCreated() } }.id()

        private fun getBill(
            staff: RequestPostProcessor,
            bill: UUID,
        ): ResultActionsDsl = mvc.get("$BILLS/$bill") { with(staff) }.andExpect { status { isOk() } }

        private fun payers(staff: RequestPostProcessor): ResultActionsDsl = mvc.get("/api/v1/billing/payer-dues") { with(staff) }

        private fun listed(
            staff: RequestPostProcessor,
            view: String,
        ): ResultActionsDsl = mvc.get("$RECEIPTS?view=$view") { with(staff) }.andExpect { status { isOk() } }

        private fun line(
            bill: UUID,
            amountPaise: Long,
            taxPaise: Long? = null,
        ): Map<String, Any> =
            buildMap {
                put("billId", bill)
                put("amountPaise", amountPaise)
                taxPaise?.let { put("taxPaise", it) }
            }

        private fun transfer(
            vararg lines: Map<String, Any>,
            reference: String = "TESTN52026122202",
        ): Map<String, Any> =
            mapOf(
                "payerName" to " Acme  Steel Limited ",
                "method" to "bank-transfer",
                "reference" to reference,
                "datedOn" to clock.todayInIst().toString(),
                "lines" to lines.toList(),
            )

        private fun cheque(
            vararg lines: Map<String, Any>,
            payer: String = "Acme Steel Limited",
            number: String = "000123",
            bank: String? = "Fixture Bank",
            on: String = clock.todayInIst().toString(),
        ): Map<String, Any> =
            buildMap {
                put("payerName", payer)
                put("method", "cheque")
                put("reference", number)
                bank?.let { put("bankName", it) }
                put("datedOn", on)
                put("lines", lines.toList())
            }

        private fun record(
            staff: RequestPostProcessor,
            receipt: Map<String, Any>,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl = post(staff, RECEIPTS, receipt, key)

        /** Sends [step] of [receipt], `clearance`, `return` or `tax-certificate`, at [version]. */
        private fun settle(
            staff: RequestPostProcessor,
            receipt: UUID,
            step: String,
            body: Map<String, Any>? = null,
            version: Int = 1,
        ): ResultActionsDsl =
            mvc.post("$RECEIPTS/$receipt/$step") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                if (body != null) {
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(body)
                }
            }

        private fun pay(
            staff: RequestPostProcessor,
            bill: UUID,
            body: Map<String, Any>,
        ): ResultActionsDsl = post(staff, "$BILLS/$bill/payments", body)

        private fun post(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, Any>,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(path) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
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
            jsonPath("$.code") { value("BILLING_PAYER_RECEIPT_INVALID") }
            jsonPath("$.errors[*].field") { value(contains(field)) }
            jsonPath("$.errors[*].code") { value(contains(code)) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val BILLS = "/api/v1/billing/bills"
            const val REFUNDS = "/api/v1/billing/refunds"
            const val RECEIPTS = "/api/v1/billing/payer-receipts"
            const val INSUFFICIENT_PRIVILEGE = "42501"
        }
    }
