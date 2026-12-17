package com.labos.billing.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.billing.events.BillIssued
import com.labos.billing.internal.domain.FinancialYear
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.platform.todayInIst
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.sql.SQLException
import java.time.Clock
import java.util.UUID

/** Visits' Bills of Supply, their numbers and each site's prefix (ADR-040). */
@IntegrationTest
@RecordApplicationEvents
internal class BillApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val clock: Clock,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-BILL-001")
        fun `the desk bills a visit once, numbered for the site and financial year`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val visit = labs.visit(desk, patient, lab.tenant.siteId, lab.abo, lab.cbc)
            val key = UUID.randomUUID()

            val bill =
                createBill(desk, visit, key).andExpect {
                    status { isCreated() }
                    header { string("Location", startsWith("$BILLS/")) }
                    jsonPath("$.number") { value("MAIN/${year()}/000001") }
                    jsonPath("$.supplier.legalName") { exists() }
                    jsonPath("$.site.code") { value("MAIN") }
                    jsonPath("$.visit.id") { value(visit.toString()) }
                    jsonPath("$.visit.number") { exists() }
                    jsonPath("$.patient.id") { value(patient.toString()) }
                    jsonPath("$.patient.fullName") { value("Test Patient") }
                    jsonPath("$.lines[*].testCode") { value(contains("ABO", "CBC")) }
                    jsonPath("$.lines[*].amountPaise") { value(contains(15_050, 45_000)) }
                    jsonPath("$.totalPaise") { value(60_050) }
                    jsonPath("$.paidPaise") { value(0) }
                    jsonPath("$.duePaise") { value(60_050) }
                    jsonPath("$.payments.length()") { value(0) }
                    jsonPath("$.issuedBy") { exists() }
                }.id()
            createBill(desk, visit, key).andExpect { status { isCreated() } }.id() shouldBe bill
            createBill(desk, visit).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("BILLING_VISIT_BILLED") }
            }
            createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc)).andExpect {
                jsonPath("$.number") { value("MAIN/${year()}/000002") }
                jsonPath("$.totalPaise") { value(45_000) }
            }

            mvc.get("$BILLS/$bill") { with(labs.staff(lab.tenant, StandardRole.ACCOUNTS)) }.andExpect {
                status { isOk() }
                jsonPath("$.number") { value("MAIN/${year()}/000001") }
            }
            mvc.get("$BILLS?visitId=$visit") { with(desk) }.andExpect { jsonPath("$.items[*].id") { value(contains(bill.toString())) } }
            labs.audited(lab.tenant, "billing") shouldContainExactly listOf("billing.bill.issued", "billing.bill.issued")
            val issued = events.stream(BillIssued::class.java).toList().filter { it.tenantId == lab.tenant.tenantId }
            issued.map { it.total.value } shouldContainExactly listOf(60_050L, 45_000L)
            issued.first().visitId.value shouldBe visit
        }

        @Test
        @Verifies("REQ-BILL-001", "REQ-BILL-005")
        fun `each site numbers its own bills, and a site with a long code bills once the admin sets its prefix`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val patient = labs.patient(desk)
            val kothrud = labs.addSite(lab.tenant, "KOTH")
            val longCode = labs.addSite(lab.tenant, "KOTHR1")
            createBill(desk, labs.visit(desk, patient, kothrud, lab.cbc)).andExpect {
                jsonPath("$.number") { value("KOTH/${year()}/000001") }
            }
            createBill(desk, labs.visit(desk, patient, longCode, lab.cbc)).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("BILLING_PREFIX_REQUIRED") }
            }

            mvc.get(PREFIXES) { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].siteCode") { value(contains("KOTH", "KOTHR1", "MAIN")) }
                jsonPath("$.items[*].fixed") { value(contains(true, false, false)) }
                jsonPath("$.items[0].nextNumber") { value("KOTH/${year()}/000002") }
                jsonPath("$.items[1].prefix") { doesNotExist() }
                jsonPath("$.items[1].nextNumber") { doesNotExist() }
                jsonPath("$.items[2].prefix") { value("MAIN") }
                jsonPath("$.items[2].nextNumber") { value("MAIN/${year()}/000001") }
            }
            setPrefix(admin, longCode, "1KT").andExpect { prefixRefused("Format") }
            setPrefix(admin, longCode, "MAIN").andExpect { prefixRefused("Taken") }
            setPrefix(admin, longCode, "KOTH").andExpect { prefixRefused("Taken") }
            setPrefix(admin, longCode, " kt1 ").andExpect {
                status { isOk() }
                jsonPath("$.prefix") { value("KT1") }
                jsonPath("$.fixed") { value(false) }
                jsonPath("$.nextNumber") { value("KT1/${year()}/000001") }
            }
            setPrefix(admin, lab.tenant.siteId, "KT1").andExpect { prefixRefused("Taken") }
            createBill(desk, labs.visit(desk, patient, longCode, lab.cbc)).andExpect {
                jsonPath("$.number") { value("KT1/${year()}/000001") }
            }
            setPrefix(admin, longCode, "KT2").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("BILLING_PREFIX_FIXED") }
            }
            setPrefix(admin, SiteId(UUID.randomUUID()), "KT2").andExpect { status { isNotFound() } }
            mvc.get(PREFIXES) { with(desk) }.andExpect { status { isForbidden() } }
            labs.audited(lab.tenant, "billing.prefix") shouldContainExactly listOf("billing.prefix.set")
        }

        @Test
        @Verifies("REQ-BILL-001")
        fun `a bill refused after its number is drawn leaves no gap`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc)).andExpect { status { isCreated() } }
            val ofLab = "where tenant_id = '${lab.tenant.tenantId}'"

            TestDatabase.executeAsOwner("update billing.bill_series set last_value = 999999 $ofLab")
            val visit = labs.visit(desk, patient, lab.tenant.siteId, lab.cbc)
            createBill(desk, visit).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("BILLING_SERIES_FULL") }
            }
            TestDatabase.executeAsOwner("update billing.bill_series set last_value = 1 $ofLab")
            createBill(desk, visit).andExpect { jsonPath("$.number") { value("MAIN/${year()}/000002") } }
        }

        @Test
        @Verifies("REQ-BILL-001")
        fun `staff bill and see bills only where they work, and only on a plan with bills`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val kothrud = labs.addSite(lab.tenant, "KOTH")
            val elsewhere = labs.visit(desk, patient, kothrud, lab.cbc)
            val atMain = labs.staff(lab.tenant, StandardRole.FRONT_DESK, site = lab.tenant.siteId)

            createBill(atMain, elsewhere).andExpect { status { isNotFound() } }
            val bill = createBill(desk, elsewhere).andExpect { status { isCreated() } }.id()
            mvc.get("$BILLS/$bill") { with(atMain) }.andExpect { status { isNotFound() } }
            mvc.get("$BILLS?visitId=$elsewhere") { with(atMain) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            createBill(desk, UUID.randomUUID()).andExpect { status { isNotFound() } }
            mvc.get("$BILLS/$bill") { with(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)) }.andExpect { status { isForbidden() } }

            val privacyKitOnly = labs.tenants.create(plan = "comply")
            mvc.get("$BILLS?visitId=$elsewhere") { with(labs.staff(privacyKitOnly, StandardRole.LAB_ADMIN)) }.andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_FEATURE_NOT_INCLUDED") }
            }
        }

        @Test
        @Verifies("REQ-BILL-002")
        fun `the database refuses to change or delete a bill, its lines or its payments`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bill = createBill(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)).id()
            mvc
                .post("$BILLS/$bill/payments") {
                    with(desk)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"method":"cash","amountPaise":100}"""
                }.andExpect { status { isCreated() } }

            listOf(
                "update billing.bill set total_paise = 1",
                "update billing.bill_line set amount_paise = 1",
                "update billing.payment set amount_paise = 1",
                "delete from billing.payment",
                "delete from billing.bill_line",
                "delete from billing.bill",
            ).forEach { sql ->
                shouldThrow<SQLException> { TestDatabase.appConnection().use { it.createStatement().use { s -> s.executeUpdate(sql) } } }
                    .sqlState shouldBe INSUFFICIENT_PRIVILEGE
            }
        }

        @Test
        @Verifies("REQ-BILL-006")
        fun `a bill shows the rate card its visit was priced on, and the card's reference`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val card = labs.rateCard(lab.tenant, "CGHS Delhi", mapOf(lab.cbc to 30_000), referenceLabel = "CGHS card number")

            createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc, rateCard = card, reference = "DL-123")).andExpect {
                status { isCreated() }
                jsonPath("$.totalPaise") { value(30_000) }
                jsonPath("$.rateCard.kind") { value("scheme") }
                jsonPath("$.rateCard.name") { value("CGHS Delhi") }
                jsonPath("$.rateCard.referenceLabel") { value("CGHS card number") }
                jsonPath("$.rateCard.reference") { value("DL-123") }
            }
            createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc)).andExpect {
                jsonPath("$.totalPaise") { value(TestLabs.CBC_PAISE) }
                jsonPath("$.rateCard") { doesNotExist() }
            }
        }

        @Test
        @Verifies("REQ-BILL-007")
        fun `a bill shows each package at its price, with its tests beneath, and totals both`() {
            val lab = labs.withPricedTests()
            val tsh = labs.pricedTest(lab.tenant, "TSH", 30_000)
            val pkg = labs.pricedPackage(lab.tenant, "HC", listOf(lab.cbc, lab.abo), amountPaise = 50_000)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, tsh, packages = listOf(pkg))

            createBill(desk, visit).andExpect {
                status { isCreated() }
                jsonPath("$.lines[*].testCode") { value(contains("TSH", "CBC", "ABO")) }
                jsonPath("$.lines[0].amountPaise") { value(30_000) }
                jsonPath("$.lines[1].amountPaise") { doesNotExist() }
                jsonPath("$.lines[*].packageLine") { value(contains(1, 1)) }
                jsonPath("$.packages[0].code") { value("HC") }
                jsonPath("$.packages[0].name") { value("Package HC") }
                jsonPath("$.packages[0].amountPaise") { value(50_000) }
                jsonPath("$.totalPaise") { value(80_000) }
                jsonPath("$.duePaise") { value(80_000) }
            }
        }

        private fun createBill(
            staff: RequestPostProcessor,
            visit: UUID,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(BILLS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("visitId" to visit))
            }

        private fun setPrefix(
            admin: RequestPostProcessor,
            site: SiteId,
            prefix: String,
        ): ResultActionsDsl =
            mvc.put("$PREFIXES/${site.value}") {
                with(admin)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("prefix" to prefix))
            }

        private fun org.springframework.test.web.servlet.MockMvcResultMatchersDsl.prefixRefused(code: String) {
            status { isBadRequest() }
            jsonPath("$.code") { value("BILLING_PREFIX_INVALID") }
            jsonPath("$.errors[0].field") { value("prefix") }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private fun year(): String = FinancialYear.of(clock.todayInIst()).code

        private companion object {
            const val BILLS = "/api/v1/billing/bills"
            const val PREFIXES = "/api/v1/billing/bill-prefixes"
            const val INSUFFICIENT_PRIVILEGE = "42501"
        }
    }
