package com.labos.billing.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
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
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Visits' discounts, their approval, and the bills that take them (ADR-053). */
@IntegrationTest
internal class DiscountApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-BILL-008", "REQ-BILL-009")
        fun `a discount within the desk's limit is approved at once, and the bill shows it`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            setLimit(admin, "front_desk", 15)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.abo, lab.cbc)
            val key = UUID.randomUUID()

            val discount =
                ask(desk, visit, percent = 15, key = key).andExpect {
                    status { isCreated() }
                    header { string("ETag", "\"1\"") }
                    jsonPath("$.status") { value("approved") }
                    jsonPath("$.visit.id") { value(visit.toString()) }
                    jsonPath("$.visit.number") { exists() }
                    // 15% of ₹600.50 is ₹90.075; the total is rounded up to the rupee, ₹511, so ₹89.50 comes off.
                    jsonPath("$.subtotalPaise") { value(60_050) }
                    jsonPath("$.amountPaise") { value(8_950) }
                    jsonPath("$.percent") { value(15) }
                    jsonPath("$.reason") { value("Senior citizen") }
                    jsonPath("$.requestedBy") { exists() }
                    jsonPath("$.decidedBy") { exists() }
                    jsonPath("$.approvable") { value(false) }
                }.id()
            ask(desk, visit, percent = 15, key = key).andExpect { status { isCreated() } }.id() shouldBe discount

            createBill(desk, visit).andExpect {
                status { isCreated() }
                jsonPath("$.subtotalPaise") { value(60_050) }
                jsonPath("$.discount.amountPaise") { value(8_950) }
                jsonPath("$.discount.reason") { value("Senior citizen") }
                jsonPath("$.totalPaise") { value(51_100) }
                jsonPath("$.duePaise") { value(51_100) }
            }
            withdraw(desk, discount, 1).andExpect { refused("BILLING_VISIT_BILLED") }
            ask(desk, visit, amountPaise = 100).andExpect { refused("BILLING_VISIT_BILLED") }

            createBill(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)).andExpect {
                jsonPath("$.subtotalPaise") { value(45_000) }
                jsonPath("$.discount") { doesNotExist() }
                jsonPath("$.totalPaise") { value(45_000) }
            }
            labs.audited(lab.tenant, "billing.discount") shouldContainExactly listOf("billing.discount.requested")
        }

        @Test
        @Verifies("REQ-BILL-008", "REQ-BILL-009")
        fun `a discount above the limit waits, unbilled, until someone whose limit covers it approves it`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.abo, lab.cbc)

            val discount =
                ask(desk, visit, amountPaise = 10_000).andExpect {
                    status { isCreated() }
                    jsonPath("$.status") { value("pending") }
                    jsonPath("$.percent") { doesNotExist() }
                    jsonPath("$.decidedAt") { doesNotExist() }
                }.id()
            createBill(desk, visit).andExpect { refused("BILLING_DISCOUNT_PENDING") }

            mvc.get(PENDING) { with(accounts) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].id") { value(contains(discount.toString())) }
                jsonPath("$.items[0].approvable") { value(false) }
            }
            mvc.get(PENDING) { with(admin) }.andExpect { jsonPath("$.items[0].approvable") { value(true) } }
            approve(accounts, discount, 1).andExpect { refused("BILLING_DISCOUNT_OVER_LIMIT") }

            setLimit(admin, "accounts", 20)
            approve(accounts, discount, 2).andExpect { status { isPreconditionFailed() } }
            approve(accounts, discount, 1).andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.status") { value("approved") }
                jsonPath("$.decidedAt") { exists() }
                jsonPath("$.decidedBy") { exists() }
            }
            approve(admin, discount, 2).andExpect { refused("BILLING_DISCOUNT_DECIDED") }
            mvc.get(PENDING) { with(admin) }.andExpect { jsonPath("$.items.length()") { value(0) } }

            createBill(desk, visit).andExpect {
                status { isCreated() }
                jsonPath("$.discount.amountPaise") { value(10_000) }
                jsonPath("$.totalPaise") { value(50_050) }
            }
            labs.audited(lab.tenant, "billing.discount") shouldContainExactly
                listOf("billing.discount.requested", "billing.discount.approved")
        }

        @Test
        @Verifies("REQ-BILL-008")
        fun `a discount given before a test was cancelled no longer bills the visit, until the desk asks for it again`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val visit = labs.visit(admin, labs.patient(admin), lab.tenant.siteId, lab.abo, lab.cbc)
            setLimit(admin, "lab_admin", 15)
            val discount = ask(admin, visit, percent = 10).andExpect { status { isCreated() } }.id()
            val body = mvc.get("$VISITS/$visit") { with(admin) }.andReturn().response.contentAsString
            mvc
                .post("$VISITS/$visit/test-cancellations") {
                    with(admin)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        json.writeValueAsString(
                            mapOf(
                                "orderItemIds" to listOf(JsonPath.read<String>(body, "$.items[0].id")),
                                "reason" to "Asked for by mistake",
                            ),
                        )
                }.andExpect { status { is2xxSuccessful() } }

            createBill(admin, visit).andExpect { refused("BILLING_DISCOUNT_OUTDATED") }
            withdraw(admin, discount, 1).andExpect { status { isOk() } }
            ask(admin, visit, percent = 10).andExpect { status { isCreated() } }
            createBill(admin, visit).andExpect {
                status { isCreated() }
                jsonPath("$.lines.length()") { value(1) }
            }
        }

        @Test
        @Verifies("REQ-BILL-008")
        fun `nobody approves their own discount, and the desk asks again once one is refused or withdrawn`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val accounts = labs.staff(lab.tenant, StandardRole.ACCOUNTS)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)

            val own = ask(accounts, visit, percent = 5).andExpect { jsonPath("$.status") { value("pending") } }.id()
            approve(accounts, own, 1).andExpect { refused("BILLING_DISCOUNT_OWN") }
            mvc.get(PENDING) { with(accounts) }.andExpect { jsonPath("$.items[0].approvable") { value(false) } }
            refuse(admin, own, 1, "  ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("BILLING_DISCOUNT_INVALID") }
                jsonPath("$.errors[0].field") { value("note") }
                jsonPath("$.errors[0].code") { value("Required") }
            }
            refuse(admin, own, 1, "Not a scheme patient").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("refused") }
                jsonPath("$.note") { value("Not a scheme patient") }
            }
            refuse(admin, own, 2, "Again").andExpect { refused("BILLING_DISCOUNT_DECIDED") }

            val second = ask(desk, visit, percent = 5).andExpect { jsonPath("$.status") { value("pending") } }.id()
            ask(desk, visit, percent = 3).andExpect { refused("BILLING_DISCOUNT_EXISTS") }
            withdraw(desk, second, 1).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("withdrawn") }
            }
            withdraw(desk, second, 2).andExpect { refused("BILLING_DISCOUNT_DECIDED") }
            ask(desk, visit, percent = 3).andExpect { status { isCreated() } }

            mvc.get("$DISCOUNTS?visitId=$visit") { with(desk) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].status") { value(contains("pending", "withdrawn", "refused")) }
            }
            labs.audited(lab.tenant, "billing.discount") shouldContainExactly
                listOf(
                    "billing.discount.requested",
                    "billing.discount.refused",
                    "billing.discount.requested",
                    "billing.discount.withdrawn",
                    "billing.discount.requested",
                )
        }

        @Test
        @Verifies("REQ-BILL-008")
        fun `a discount is a percent or an amount up to the visit's total, with a reason`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)

            ask(desk, visit).andExpect { fieldRefused("percent", "Required") }
            ask(desk, visit, percent = 10, amountPaise = 100).andExpect { fieldRefused("amountPaise", "NotAllowed") }
            ask(desk, visit, amountPaise = 45_001).andExpect { fieldRefused("amountPaise", "MoreThanTotal") }
            ask(desk, visit, percent = 10, reason = " ").andExpect { fieldRefused("reason", "Required") }
            ask(desk, visit, percent = 101).andExpect { status { isBadRequest() } }
            ask(desk, visit, amountPaise = 45_000).andExpect {
                status { isCreated() }
                jsonPath("$.amountPaise") { value(45_000) }
            }
        }

        @Test
        @Verifies("REQ-PRIC-007", "REQ-BILL-008")
        fun `a user's limit is the highest of their roles' at the site, and a discount elsewhere is none of theirs`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            setLimit(admin, "front_desk", 5)
            setLimit(admin, "accounts", 20)
            val both = labs.signIn.asStaff(lab.tenant, labs.tenants.addStaff(lab.tenant, StandardRole.FRONT_DESK, StandardRole.ACCOUNTS))
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            ask(both, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc), percent = 20).andExpect {
                jsonPath("$.status") { value("approved") }
            }

            val kothrud = labs.addSite(lab.tenant, "KOTH")
            val elsewhere = labs.visit(desk, patient, kothrud, lab.cbc)
            val atMain = labs.staff(lab.tenant, StandardRole.FRONT_DESK, site = lab.tenant.siteId)
            val approverAtMain = labs.staff(lab.tenant, StandardRole.LAB_ADMIN, site = lab.tenant.siteId)
            ask(atMain, elsewhere, percent = 10).andExpect { status { isNotFound() } }
            val discount = ask(desk, elsewhere, percent = 10).andExpect { jsonPath("$.status") { value("pending") } }.id()
            mvc.get(PENDING) { with(approverAtMain) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            approve(approverAtMain, discount, 1).andExpect { status { isNotFound() } }
            withdraw(atMain, discount, 1).andExpect { status { isNotFound() } }
            mvc.get("$DISCOUNTS?visitId=$elsewhere") { with(atMain) }.andExpect { jsonPath("$.items.length()") { value(0) } }

            mvc.get(PENDING) { with(desk) }.andExpect { status { isForbidden() } }
            ask(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), elsewhere, percent = 10).andExpect { status { isForbidden() } }
            approve(desk, discount, 1).andExpect { status { isForbidden() } }
        }

        private fun ask(
            staff: RequestPostProcessor,
            visit: UUID,
            percent: Int? = null,
            amountPaise: Long? = null,
            reason: String = "Senior citizen",
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(DISCOUNTS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        buildMap {
                            put("visitId", visit)
                            put("reason", reason)
                            if (percent != null) put("percent", percent)
                            if (amountPaise != null) put("amountPaise", amountPaise)
                        },
                    )
            }

        private fun approve(
            staff: RequestPostProcessor,
            discount: UUID,
            version: Int,
        ): ResultActionsDsl =
            mvc.post("$DISCOUNTS/$discount/approval") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
            }

        private fun refuse(
            staff: RequestPostProcessor,
            discount: UUID,
            version: Int,
            note: String,
        ): ResultActionsDsl =
            mvc.post("$DISCOUNTS/$discount/refusal") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("note" to note))
            }

        private fun withdraw(
            staff: RequestPostProcessor,
            discount: UUID,
            version: Int,
        ): ResultActionsDsl =
            mvc.post("$DISCOUNTS/$discount/withdrawal") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
            }

        private fun createBill(
            staff: RequestPostProcessor,
            visit: UUID,
        ): ResultActionsDsl =
            mvc.post(BILLS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("visitId" to visit))
            }

        private fun setLimit(
            admin: RequestPostProcessor,
            role: String,
            limitPercent: Int,
        ) {
            mvc
                .put("/api/v1/pricing/discount-rules/$role") {
                    with(admin)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(mapOf("limitPercent" to limitPercent))
                }.andExpect { status { isOk() } }
        }

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private fun MockMvcResultMatchersDsl.fieldRefused(
            field: String,
            code: String,
        ) {
            status { isBadRequest() }
            jsonPath("$.code") { value("BILLING_DISCOUNT_INVALID") }
            jsonPath("$.errors[0].field") { value(field) }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val BILLS = "/api/v1/billing/bills"
            const val DISCOUNTS = "/api/v1/billing/discounts"
            const val VISITS = "/api/v1/orders/visits"
            const val PENDING = "/api/v1/billing/pending-discounts"
        }
    }
