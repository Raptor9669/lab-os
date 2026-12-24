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
import io.kotest.matchers.collections.shouldContainExactly
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.endsWith
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** The registers a lab's accountant works from (ADR-137). */
@IntegrationTest
internal class RegisterApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val clock: Clock,
    ) {
        @Test
        @Verifies("REQ-BILL-021")
        fun `the registers list a site's bills, discounts and refunds of the days asked for`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val visit = visit(lab)
            post(admin, "/api/v1/billing/discounts", mapOf("visitId" to visit, "amountPaise" to 5_000, "reason" to "Staff family"))
            val discounted = createBill(admin, visit)
            pay(admin, discounted, 40_000)
            val cancelled = createBill(admin, visit(lab))
            pay(admin, cancelled, 45_000)
            post(admin, REFUNDS, mapOf("billId" to cancelled, "kind" to "cancellation", "method" to "cash", "reason" to "Wrong test"))
            val client = mapOf("legalName" to "Acme Steel Limited", "gstin" to "06AAAAA0000A1Z6")
            val card = labs.rateCard(lab.tenant, "Acme Steel", mapOf(lab.cbc to 40_000L), kind = "corporate", client = client)
            createBill(admin, visit(lab, card))

            register(accounts, lab, "bills").andExpect {
                status { isOk() }
                jsonPath("$.items[*].status") { value(contains("issued", "cancelled", "issued")) }
                jsonPath("$.items[*].discountPaise") { value(contains(5_000, 0, 0)) }
                jsonPath("$.items[*].totalPaise") { value(contains(40_000, 45_000, 40_000)) }
                jsonPath("$.items[*].duePaise") { value(contains(0, 0, 40_000)) }
                jsonPath("$.items[0].number") { value(endsWith("/000001")) }
                jsonPath("$.items[0].patient.fullName") { value("Test Patient") }
                jsonPath("$.items[0].rateCard") { doesNotExist() }
                jsonPath("$.items[2].rateCard") { value("Acme Steel") }
                jsonPath("$.items[0].clientGstin") { doesNotExist() }
                jsonPath("$.items[2].clientGstin") { value("06AAAAA0000A1Z6") }
            }
            register(accounts, lab, "discounts").andExpect {
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].amountPaise") { value(5_000) }
                jsonPath("$.items[0].reason") { value("Staff family") }
                jsonPath("$.items[0].billNumber") { value(endsWith("/000001")) }
                jsonPath("$.items[0].requestedBy") { exists() }
                jsonPath("$.items[0].approvedBy") { exists() }
            }
            register(accounts, lab, "refunds").andExpect {
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].of") { value(endsWith("/000002")) }
                jsonPath("$.items[0].amountPaise") { value(45_000) }
                jsonPath("$.items[0].method") { value("cash") }
                jsonPath("$.items[0].kind") { value("cancellation") }
                jsonPath("$.items[0].approvedBy") { exists() }
            }
            // Each reading is audited, since a register names every patient billed.
            labs.audited(lab.tenant, "billing.register") shouldContainExactly List(3) { "billing.register.viewed" }
            // Nothing was billed the day before.
            val yesterday = clock.todayInIst().minusDays(1)
            listOf("bills", "discounts", "refunds").forEach {
                register(accounts, lab, it, yesterday, yesterday).andExpect { jsonPath("$.items.length()") { value(0) } }
            }
        }

        @Test
        @Verifies("REQ-BILL-021")
        fun `dues are aged by payer, from the day each bill was issued`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val card = labs.rateCard(lab.tenant, "Acme Steel", mapOf(lab.cbc to 40_000L), kind = "corporate")
            createBill(desk, visit(lab))
            listOf(30, 31, 60, 61, 90, 91).forEach { days -> issuedAgo(createBill(desk, visit(lab, card)), days) }

            ageing(accounts, lab.tenant.siteId.value).andExpect {
                status { isOk() }
                jsonPath("$.asOf") { value(clock.todayInIst().toString()) }
                jsonPath("$.items.length()") { value(2) }
                jsonPath("$.items[0].rateCard") { doesNotExist() }
                jsonPath("$.items[0].upTo30Paise") { value(45_000) }
                jsonPath("$.items[0].totalPaise") { value(45_000) }
                jsonPath("$.items[1].rateCard") { value("Acme Steel") }
                jsonPath("$.items[1].count") { value(6) }
                jsonPath("$.items[1].upTo30Paise") { value(40_000) }
                jsonPath("$.items[1].upTo60Paise") { value(80_000) }
                jsonPath("$.items[1].upTo90Paise") { value(80_000) }
                jsonPath("$.items[1].over90Paise") { value(40_000) }
                jsonPath("$.items[1].totalPaise") { value(240_000) }
            }
            ageing(accounts, null).andExpect { jsonPath("$.items.length()") { value(2) } }
            ageing(accounts, labs.addSite(lab.tenant, "KOTH").value).andExpect { jsonPath("$.items.length()") { value(0) } }
        }

        @Test
        @Verifies("REQ-BILL-021")
        fun `a register covers up to 31 days until today, at a site its reader works at`() {
            val lab = labs.withPricedTests()
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val today = clock.todayInIst()

            register(accounts, lab, "bills", today, today.minusDays(1)).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("BILLING_PERIOD_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("until")) }
                jsonPath("$.errors[*].code") { value(contains("Order")) }
            }
            register(accounts, lab, "discounts", today, today.plusDays(1)).andExpect {
                jsonPath("$.errors[*].code") { value(contains("Future")) }
            }
            register(accounts, lab, "refunds", today.minusDays(31), today).andExpect {
                jsonPath("$.errors[*].field") { value(contains("from")) }
            }
            register(accounts, lab, "refunds", today.minusDays(30), today).andExpect { status { isOk() } }

            val kothrud = labs.addSite(lab.tenant, "KOTH")
            val elsewhere = labs.staff(lab.tenant, StandardRole.ACCOUNTS, site = kothrud)
            val stranger = labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            listOf("bills", "discounts", "refunds").forEach {
                register(elsewhere, lab, it).andExpect { status { isNotFound() } }
                register(stranger, lab, it).andExpect { status { isNotFound() } }
                register(desk, lab, it).andExpect { status { isForbidden() } }
            }
            ageing(elsewhere, lab.tenant.siteId.value).andExpect { status { isNotFound() } }
            ageing(desk, null).andExpect { status { isForbidden() } }
        }

        private fun visit(
            lab: PricedLab,
            rateCard: UUID? = null,
        ): UUID {
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            return labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, rateCard = rateCard)
        }

        /** Moves the day due [bill] was issued [days] back. */
        private fun issuedAgo(
            bill: UUID,
            days: Int,
        ) = TestDatabase.executeAsOwner(
            """
            update billing.bill_due set issued_at = issued_at - interval '$days days' where bill_id = '$bill';
            update billing.bill set issued_at = issued_at - interval '$days days' where id = '$bill';
            """.trimIndent(),
        )

        private fun register(
            staff: RequestPostProcessor,
            lab: PricedLab,
            name: String,
            from: LocalDate = clock.todayInIst(),
            until: LocalDate = clock.todayInIst(),
        ): ResultActionsDsl =
            mvc.get("$REGISTERS/$name?siteId=${lab.tenant.siteId.value}&from=$from&until=$until") { with(staff) }

        private fun ageing(
            staff: RequestPostProcessor,
            site: UUID?,
        ): ResultActionsDsl = mvc.get("$REGISTERS/dues-ageing" + (site?.let { "?siteId=$it" } ?: "")) { with(staff) }

        private fun pay(
            staff: RequestPostProcessor,
            bill: UUID,
            amountPaise: Long,
        ) = post(staff, "$BILLS/$bill/payments", mapOf("method" to "cash", "amountPaise" to amountPaise))

        private fun createBill(
            staff: RequestPostProcessor,
            visit: UUID,
        ): UUID = UUID.fromString(JsonPath.read(post(staff, BILLS, mapOf("visitId" to visit)).andReturn().response.contentAsString, "$.id"))

        /** Sends [body] to [path], which makes something. */
        private fun post(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, Any>,
        ): ResultActionsDsl =
            mvc
                .post(path) {
                    with(staff)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(body)
                }.andExpect { status { isCreated() } }

        private companion object {
            const val BILLS = "/api/v1/billing/bills"
            const val REFUNDS = "/api/v1/billing/refunds"
            const val REGISTERS = "/api/v1/billing/registers"
        }
    }
