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
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** Clients' accounts and their statements (ADR-156). Invented clients, patients and references. */
@IntegrationTest
internal class ClientAccountApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val clock: Clock,
    ) {
        @Test
        @Verifies("REQ-BILL-031")
        fun `a statement brings the balance forward, lists every movement and ends at what is due now`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val card = card(lab)
            bill(lab, card).also(::issuedLastMonth)
            val (paid, credited, cancelled) = List(3) { bill(lab, card) }
            bill(lab, card = null)
            val transfer =
                mapOf(
                    "payerName" to "Acme Steel Limited",
                    "method" to "bank-transfer",
                    "reference" to "TESTN52026122301",
                    "datedOn" to clock.todayInIst().toString(),
                    "lines" to listOf(mapOf("billId" to paid, "amountPaise" to 36_000, "taxPaise" to 4_000)),
                )
            post(accounts, "/api/v1/billing/payer-receipts", transfer)
            post(accounts, REFUNDS, mapOf("billId" to credited, "kind" to "credit", "amountPaise" to 10_000, "reason" to "Agreed discount"))
            post(accounts, REFUNDS, mapOf("billId" to cancelled, "kind" to "cancellation", "reason" to "Wrong test"))

            statement(accounts, lab, card).andExpect {
                status { isOk() }
                jsonPath("$.rateCard") { value("Acme Steel") }
                jsonPath("$.client.legalName") { value("Acme Steel Limited") }
                jsonPath("$.supplier.legalName") { exists() }
                jsonPath("$.openingPaise") { value(40_000) }
                jsonPath("$.items[*].kind") {
                    value(contains("bill", "bill", "bill", "payment", "payment", "credit", "cancellation"))
                }
                jsonPath("$.items[*].amountPaise") { value(contains(40_000, 40_000, 40_000, -4_000, -36_000, -10_000, -40_000)) }
                jsonPath("$.items[4].reference") { value("TESTN52026122301") }
                jsonPath("$.items[3].method") { value("tax-deducted") }
                jsonPath("$.items[0].test") { doesNotExist() }
                jsonPath("$.closingPaise") { value(70_000) }
            }
            // The statement closes at what the bills themselves say is due.
            accounts(accounts).andExpect {
                jsonPath("$.items[*].rateCard") { value(contains("Acme Steel")) }
                jsonPath("$.items[0].count") { value(2) }
                jsonPath("$.items[0].duePaise") { value(70_000) }
            }
            labs.audited(lab.tenant, "billing.client-statement") shouldContain "billing.client-statement.viewed"
        }

        @Test
        @Verifies("REQ-BILL-031")
        fun `a payment taken off its bill is owed again, and a renamed card keeps its account`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val card = card(lab)
            val bill = bill(lab, card)
            val payment = mapOf("method" to "upi", "amountPaise" to 40_000, "reference" to "TESTUPI0001")
            val paid = post(accounts, "/api/v1/billing/bills/$bill/payments", payment)
            val paymentId = JsonPath.read<String>(paid, "$.payments[0].id")
            post(accounts, REFUNDS, mapOf("billId" to bill, "kind" to "reversal", "paymentId" to paymentId, "reason" to "Never came"))
            rename(admin, card, "Acme Metals")

            statement(accounts, lab, card).andExpect {
                jsonPath("$.rateCard") { value("Acme Metals") }
                jsonPath("$.items[*].amountPaise") { value(contains(40_000, -40_000, 40_000)) }
                jsonPath("$.closingPaise") { value(40_000) }
            }
            accounts(accounts).andExpect { jsonPath("$.items[0].duePaise") { value(40_000) } }
        }

        @Test
        @Verifies("REQ-BILL-031", "REQ-PRIC-010")
        fun `a client that owes more than its limit is shown, and nothing is refused it`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val card = card(lab, limit = 50_000)
            bill(lab, card)
            accounts(accounts).andExpect {
                jsonPath("$.items[0].creditLimitPaise") { value(50_000) }
                jsonPath("$.items[0].overLimit") { value(false) }
            }
            attention(accounts) shouldNotContain "client-over-limit"

            bill(lab, card)

            accounts(accounts).andExpect { jsonPath("$.items[0].overLimit") { value(true) } }
            attention(accounts) shouldContain "client-over-limit"
            attention(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) shouldNotContain "client-over-limit"
        }

        @Test
        @Verifies("REQ-BILL-031")
        fun `only those who read the registers see an account, over at most 31 days, of their own lab's cards`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val card = card(lab)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            accounts(desk).andExpect { status { isForbidden() } }
            statement(desk, lab, card).andExpect { status { isForbidden() } }
            statement(accounts, lab, card, from = clock.todayInIst().minusDays(31)).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("from") }
            }
            val other = labs.withPricedTests()
            statement(accounts, lab, card(other)).andExpect { status { isNotFound() } }
            statement(accounts, other, card).andExpect { status { isNotFound() } }
        }

        private fun card(
            lab: PricedLab,
            limit: Long? = null,
        ): UUID =
            labs.rateCard(
                lab.tenant,
                "Acme Steel",
                mapOf(lab.cbc to 40_000L),
                kind = "b2b",
                onCredit = true,
                client = mapOf("legalName" to "Acme Steel Limited"),
                creditLimitPaise = limit,
            )

        private fun bill(
            lab: PricedLab,
            card: UUID?,
        ): UUID {
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, rateCard = card)
            return UUID.fromString(JsonPath.read(post(desk, "/api/v1/billing/bills", mapOf("visitId" to visit)), "$.id"))
        }

        /** Stands in for a bill issued before the statement's first day. */
        private fun issuedLastMonth(bill: UUID) {
            TestDatabase.executeAsOwner("update billing.bill set issued_at = issued_at - interval '40 days' where id = '$bill'")
        }

        private fun statement(
            staff: RequestPostProcessor,
            lab: PricedLab,
            card: UUID,
            from: LocalDate = clock.todayInIst().minusDays(6),
        ): ResultActionsDsl =
            mvc.get("$ACCOUNTS/$card/statement?siteId=${lab.tenant.siteId.value}&from=$from&until=${clock.todayInIst()}") { with(staff) }

        private fun accounts(staff: RequestPostProcessor): ResultActionsDsl = mvc.get(ACCOUNTS) { with(staff) }

        private fun attention(staff: RequestPostProcessor): List<String> =
            JsonPath.read(
                mvc
                    .get("/api/v1/platform/attention") { with(staff) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
                "$.items[*].kind",
            )

        private fun rename(
            admin: RequestPostProcessor,
            card: UUID,
            name: String,
        ) {
            val path = "/api/v1/pricing/rate-cards/$card"
            val version =
                mvc
                    .get(path) { with(admin) }
                    .andReturn()
                    .response
                    .getHeader("ETag")
            val settings = mapOf("name" to name, "unlistedTests" to "refused", "onCredit" to true, "status" to "active")
            mvc
                .put(path) {
                    with(admin)
                    with(csrfToken())
                    header("If-Match", checkNotNull(version))
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(settings)
                }.andExpect { status { isOk() } }
        }

        private fun post(
            staff: RequestPostProcessor,
            path: String,
            body: Any,
        ): String =
            mvc
                .post(path) {
                    with(staff)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(body)
                }.andExpect { status { is2xxSuccessful() } }
                .andReturn()
                .response.contentAsString

        private companion object {
            const val ACCOUNTS = "/api/v1/billing/client-accounts"
            const val REFUNDS = "/api/v1/billing/refunds"
        }
    }
