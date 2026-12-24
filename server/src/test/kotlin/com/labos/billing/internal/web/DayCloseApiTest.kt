package com.labos.billing.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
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
import java.time.LocalDate
import java.util.UUID

/** Each staff member's close of their day at a site (ADR-056). */
@IntegrationTest
internal class DayCloseApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val clock: Clock,
    ) {
        @Test
        @Verifies("REQ-BILL-013")
        fun `the desk closes its day against what it took, with a reason for a shortfall, and then takes no more money`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val site = lab.tenant.siteId.value
            val bill = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))
            pay(desk, bill, mapOf("method" to "cash", "amountPaise" to 10_000)).andExpect { status { isCreated() } }
            pay(desk, bill, mapOf("method" to "upi", "amountPaise" to 5_050, "reference" to "UPI${UUID.randomUUID().toString().take(8)}"))
                .andExpect { status { isCreated() } }
            takeAdvance(desk, patient, site, 20_000).andExpect { status { isCreated() } }

            mvc.get("$SUMMARY?siteId=$site&date=${today()}") { with(desk) }.andExpect {
                status { isOk() }
                jsonPath("$.site.code") { value("MAIN") }
                jsonPath("$.takings.cashInPaise") { value(30_000) }
                jsonPath("$.takings.upiInPaise") { value(5_050) }
                jsonPath("$.takings.expectedCashPaise") { value(30_000) }
                jsonPath("$.takings.billsCount") { value(1) }
                jsonPath("$.takings.billedPaise") { value(45_000) }
                jsonPath("$.takings.duesPaise") { value(29_950) }
                jsonPath("$.close") { doesNotExist() }
            }

            close(desk, site, today(), 29_000, 5_050).andExpect { invalid("reason", "Required") }
            close(desk, site, today(), 29_000, 5_050, " Change given short ").andExpect {
                status { isCreated() }
                jsonPath("$.cashDifferencePaise") { value(-1_000) }
                jsonPath("$.upiDifferencePaise") { value(0) }
                jsonPath("$.reason") { value("Change given short") }
                jsonPath("$.takings.cashInPaise") { value(30_000) }
            }
            close(desk, site, today(), 30_000, 5_050).andExpect { refused("BILLING_DAY_CLOSED") }
            mvc.get("$SUMMARY?siteId=$site&date=${today()}") { with(desk) }.andExpect {
                jsonPath("$.close.countedCashPaise") { value(29_000) }
            }

            pay(desk, bill, mapOf("method" to "cash", "amountPaise" to 100)).andExpect { refused("BILLING_DAY_CLOSED") }
            takeAdvance(desk, patient, site, 100).andExpect { refused("BILLING_DAY_CLOSED") }
            // Someone else's day at the site is still open.
            val other = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            pay(other, bill, mapOf("method" to "cash", "amountPaise" to 100)).andExpect { status { isCreated() } }
            labs.audited(lab.tenant, "billing.day-close") shouldContainExactly listOf("billing.day-close.closed")
        }

        @Test
        @Verifies("REQ-BILL-013")
        fun `a count that matches needs no reason, and a refund counts for the desk that asked for it`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val patient = labs.patient(desk)
            val site = lab.tenant.siteId.value
            val bill = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.abo))
            pay(desk, bill, mapOf("method" to "cash", "amountPaise" to 15_050)).andExpect { status { isCreated() } }
            val refund = askRefund(desk, bill, 5_000)
            approve(accounts, refund).andExpect { status { isOk() } }

            mvc.get("$SUMMARY?siteId=$site&date=${today()}") { with(desk) }.andExpect {
                jsonPath("$.takings.cashOutPaise") { value(5_000) }
                jsonPath("$.takings.expectedCashPaise") { value(10_050) }
                jsonPath("$.takings.refundsCount") { value(1) }
            }
            mvc.get("$SUMMARY?siteId=$site&date=${today()}") { with(accounts) }.andExpect {
                jsonPath("$.takings.cashOutPaise") { value(0) }
            }
            close(desk, site, today(), 10_050, 0, "Not needed").andExpect {
                status { isCreated() }
                jsonPath("$.reason") { doesNotExist() }
            }

            val later = askRefund(desk, bill, 1_000)
            approve(accounts, later).andExpect { refused("BILLING_DAY_CLOSED") }
        }

        @Test
        @Verifies("REQ-BILL-013", "REQ-BILL-018")
        fun `card money is counted at the close, and bank transfers are only shown`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val patient = labs.patient(desk)
            val site = lab.tenant.siteId.value
            val bill = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.abo))
            pay(desk, bill, mapOf("method" to "card", "amountPaise" to 15_050, "reference" to "700000000002"))
                .andExpect { status { isCreated() } }
            takeAdvance(desk, patient, site, 7_000, "bank-transfer", "TESTN52026122201").andExpect { status { isCreated() } }
            approve(accounts, askRefund(desk, bill, 5_000, "card")).andExpect { status { isOk() } }

            close(desk, site, today(), 0, 0).andExpect { invalid("reason", "Required") }
            close(desk, site, today(), 0, 0, card = 10_050).andExpect {
                status { isCreated() }
                jsonPath("$.reason") { doesNotExist() }
                jsonPath("$.cardDifferencePaise") { value(0) }
                jsonPath("$.takings.cardInPaise") { value(15_050) }
                jsonPath("$.takings.cardOutPaise") { value(5_000) }
                jsonPath("$.takings.bankInPaise") { value(7_000) }
            }
        }

        @Test
        @Verifies("REQ-BILL-013")
        fun `supervisors see each close, and who took money without closing`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val late = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val patient = labs.patient(desk)
            val site = lab.tenant.siteId.value
            takeAdvance(desk, patient, site, 1_000).andExpect { status { isCreated() } }
            takeAdvance(late, patient, site, 2_000).andExpect { status { isCreated() } }
            close(desk, site, today(), 1_000, 0).andExpect { status { isCreated() } }

            mvc.get("$CLOSES?date=${today()}") { with(accounts) }.andExpect {
                status { isOk() }
                jsonPath("$.closes.length()") { value(1) }
                jsonPath("$.closes[0].closedBy") { exists() }
                jsonPath("$.closes[0].countedCashPaise") { value(1_000) }
                jsonPath("$.unclosed.length()") { value(1) }
                jsonPath("$.unclosed[0].takings.cashInPaise") { value(2_000) }
                jsonPath("$.unclosed[0].site.code") { value("MAIN") }
            }
            mvc.get("$CLOSES?date=${today()}") { with(desk) }.andExpect { status { isForbidden() } }
            val kothrud = labs.addSite(lab.tenant, "KOTH")
            mvc.get("$CLOSES?date=${today()}&siteId=${kothrud.value}") { with(accounts) }.andExpect {
                jsonPath("$.closes.length()") { value(0) }
                jsonPath("$.unclosed.length()") { value(0) }
            }
        }

        @Test
        @Verifies("REQ-BILL-013")
        fun `a day is closed only at a site where the staff member takes payments, and not ahead of today`() {
            val lab = labs.withPricedTests()
            val kothrud = labs.addSite(lab.tenant, "KOTH")
            val atMain = labs.staff(lab.tenant, StandardRole.FRONT_DESK, site = lab.tenant.siteId)

            mvc.get("$SUMMARY?siteId=${kothrud.value}&date=${today()}") { with(atMain) }.andExpect { status { isNotFound() } }
            close(atMain, kothrud.value, today(), 0, 0).andExpect { status { isNotFound() } }
            close(atMain, lab.tenant.siteId.value, today().plusDays(1), 0, 0).andExpect { invalid("date", "Future") }
            close(atMain, lab.tenant.siteId.value, today().minusDays(1), 0, 0).andExpect {
                status { isCreated() }
                jsonPath("$.takings.billsCount") { value(0) }
            }
            mvc.get("$SUMMARY?siteId=${lab.tenant.siteId.value}&date=${today()}") {
                with(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST))
            }.andExpect { status { isForbidden() } }
        }

        private fun close(
            staff: RequestPostProcessor,
            site: UUID,
            date: LocalDate,
            cash: Long,
            upi: Long,
            reason: String? = null,
            card: Long? = null,
        ): ResultActionsDsl =
            mvc.post(CLOSES) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf(
                            "siteId" to site,
                            "date" to date.toString(),
                            "countedCashPaise" to cash,
                            "countedUpiPaise" to upi,
                            "countedCardPaise" to card,
                            "reason" to reason,
                        ).filterValues { it != null },
                    )
            }

        private fun askRefund(
            staff: RequestPostProcessor,
            bill: UUID,
            amountPaise: Long,
            method: String = "cash",
        ): UUID =
            post(staff, REFUNDS, mapOf("billId" to bill, "amountPaise" to amountPaise, "method" to method, "reason" to "Test not done"))
                .andExpect { status { isCreated() } }
                .id()

        private fun approve(
            staff: RequestPostProcessor,
            refund: UUID,
        ): ResultActionsDsl =
            mvc.post("$REFUNDS/$refund/approval") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"1\"")
            }

        private fun takeAdvance(
            staff: RequestPostProcessor,
            patient: UUID,
            site: UUID,
            amountPaise: Long,
            method: String = "cash",
            reference: String? = null,
        ): ResultActionsDsl {
            val advance = mapOf("patientId" to patient, "siteId" to site, "method" to method, "amountPaise" to amountPaise)
            return post(staff, ADVANCES, if (reference == null) advance else advance + ("reference" to reference))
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

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private fun MockMvcResultMatchersDsl.invalid(
            field: String,
            code: String,
        ) {
            status { isBadRequest() }
            jsonPath("$.code") { value("BILLING_DAY_CLOSE_INVALID") }
            jsonPath("$.errors[0].field") { value(field) }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private fun today(): LocalDate = clock.instant().atZone(IST).toLocalDate()

        private companion object {
            const val BILLS = "/api/v1/billing/bills"
            const val ADVANCES = "/api/v1/billing/advances"
            const val REFUNDS = "/api/v1/billing/refunds"
            const val SUMMARY = "/api/v1/billing/day-close"
            const val CLOSES = "/api/v1/billing/day-closes"
        }
    }
