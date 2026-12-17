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

/** Advances, their receipts, payments by advance, and the bills due (ADR-054). */
@IntegrationTest
internal class AdvanceApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val clock: Clock,
    ) {
        @Test
        @Verifies("REQ-BILL-010")
        fun `the desk takes an advance with a receipt number, and spends it on the patient's bills`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val key = UUID.randomUUID()

            val advance =
                takeAdvance(desk, patient, lab.tenant.siteId.value, "cash", 50_000, key = key).andExpect {
                    status { isCreated() }
                    jsonPath("$.number") { value("MAIN/${year()}/A00001") }
                    jsonPath("$.patient.id") { value(patient.toString()) }
                    jsonPath("$.patient.fullName") { value("Test Patient") }
                    jsonPath("$.site.code") { value("MAIN") }
                    jsonPath("$.supplier.legalName") { exists() }
                    jsonPath("$.amountPaise") { value(50_000) }
                    jsonPath("$.leftPaise") { value(50_000) }
                    jsonPath("$.receivedBy") { exists() }
                }.id()
            takeAdvance(desk, patient, lab.tenant.siteId.value, "cash", 50_000, key = key).andExpect {
                status { isCreated() }
            }.id() shouldBe
                advance
            takeAdvance(desk, patient, lab.tenant.siteId.value, "upi", 10_000, reference = "upi123456").andExpect {
                jsonPath("$.number") { value("MAIN/${year()}/A00002") }
                jsonPath("$.reference") { value("UPI123456") }
            }

            val bill = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.abo, lab.cbc))
            pay(desk, bill, "advance", 60_050, advance = advance).andExpect {
                payRefused("amountPaise", "MoreThanLeft")
            }
            pay(desk, bill, "advance", 45_000, advance = advance).andExpect {
                status { isCreated() }
                jsonPath("$.paidPaise") { value(45_000) }
                jsonPath("$.duePaise") { value(15_050) }
                jsonPath("$.payments[0].method") { value("advance") }
                jsonPath("$.payments[0].advance") { value("MAIN/${year()}/A00001") }
                jsonPath("$.payments[0].reference") { doesNotExist() }
            }
            mvc.get("$ADVANCES/$advance") { with(desk) }.andExpect {
                jsonPath("$.spentPaise") { value(45_000) }
                jsonPath("$.leftPaise") { value(5_000) }
            }
            mvc.get("$ADVANCES?patientId=$patient") { with(desk) }.andExpect {
                jsonPath("$.items[*].number") { value(contains("MAIN/${year()}/A00002", "MAIN/${year()}/A00001")) }
                jsonPath("$.leftPaise") { value(15_000) }
            }
            labs.audited(lab.tenant, "billing.advance") shouldContainExactly List(2) { "billing.advance.received" }
        }

        @Test
        @Verifies("REQ-BILL-010")
        fun `a payment by advance names one of the patient's advances, and nothing else does`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val someoneElse = labs.patient(desk)
            val theirs = takeAdvance(desk, someoneElse, lab.tenant.siteId.value, "cash", 50_000).id()
            val bill = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))

            pay(desk, bill, "advance", 100).andExpect { payRefused("advanceId", "Required") }
            pay(desk, bill, "advance", 100, advance = theirs).andExpect { payRefused("advanceId", "Unknown") }
            pay(desk, bill, "advance", 100, advance = UUID.randomUUID()).andExpect { payRefused("advanceId", "Unknown") }
            pay(desk, bill, "cash", 100, advance = theirs).andExpect { payRefused("advanceId", "NotAllowed") }
            pay(desk, bill, "advance", 100, advance = theirs, reference = "UPI123456").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[*].field") { value(contains("reference", "advanceId")) }
            }
        }

        @Test
        @Verifies("REQ-IDEN-012", "REQ-BILL-010")
        fun `merged records pay as one person - an advance on either pays the other's bill, and their cash counts together`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val kept = labs.patient(desk)
            val duplicate = labs.patient(desk)
            val site = lab.tenant.siteId.value
            val onDuplicate = takeAdvance(desk, duplicate, site, "cash", LIMIT - 10_000).andExpect { status { isCreated() } }.id()
            val bill = createBill(desk, labs.visit(desk, kept, lab.tenant.siteId, lab.cbc))
            createBill(desk, labs.visit(desk, duplicate, lab.tenant.siteId, lab.abo))
            pay(desk, bill, "advance", 100, advance = onDuplicate).andExpect { payRefused("advanceId", "Unknown") }
            pay(desk, bill, "cash", 10_000).andExpect { status { isCreated() } }

            labs.merge(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), kept, duplicate)
            pay(desk, bill, "advance", 100, advance = onDuplicate).andExpect { status { isCreated() } }
            pay(desk, bill, "cash", 100).andExpect { refused("BILLING_CASH_LIMIT") }
            mvc.get("$ADVANCES?patientId=$kept") { with(desk) }.andExpect {
                jsonPath("$.items[*].id") { value(contains(onDuplicate.toString())) }
            }
            mvc.get("$DUES?patientId=$kept") { with(desk) }.andExpect {
                jsonPath("$.count") { value(2) }
                jsonPath("$.totalDuePaise") { value(TestLabs.CBC_PAISE - 10_100 + TestLabs.ABO_PAISE) }
            }
            takeAdvance(desk, duplicate, site, "upi", 100, reference = "UPI555555").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("patientId") }
                jsonPath("$.errors[0].code") { value("Merged") }
            }
        }

        @Test
        @Verifies("REQ-BILL-010")
        fun `cash in advances counts toward the patient's cash of the day, and a UPI reference is recorded once`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val site = lab.tenant.siteId.value

            takeAdvance(desk, patient, site, "cash", LIMIT).andExpect { refused("BILLING_CASH_LIMIT") }
            takeAdvance(desk, patient, site, "cash", LIMIT - 10_000).andExpect { status { isCreated() } }
            takeAdvance(desk, patient, site, "cash", 10_000).andExpect { refused("BILLING_CASH_LIMIT") }
            val bill = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))
            pay(desk, bill, "cash", 10_000).andExpect { refused("BILLING_CASH_LIMIT") }
            takeAdvance(desk, patient, site, "upi", 10_000, reference = "UPI777777").andExpect { status { isCreated() } }

            pay(desk, bill, "upi", 100, reference = "UPI777777").andExpect { payRefused("reference", "Used") }
            takeAdvance(desk, patient, site, "upi", 100, reference = "UPI777777").andExpect { advanceRefused("Used") }
            takeAdvance(desk, patient, site, "upi", 100).andExpect { advanceRefused("Required") }
            takeAdvance(desk, patient, site, "cash", 100, reference = "UPI888888").andExpect { advanceRefused("NotAllowed") }
            takeAdvance(desk, patient, site, "cash", 0).andExpect { status { isBadRequest() } }
        }

        @Test
        @Verifies("REQ-BILL-010")
        fun `an advance is taken only at a site where the staff member takes payments, for a patient of the lab`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val kothrud = labs.addSite(lab.tenant, "KOTH")
            val atMain = labs.staff(lab.tenant, StandardRole.FRONT_DESK, site = lab.tenant.siteId)

            takeAdvance(atMain, patient, kothrud.value, "cash", 100).andExpect { status { isNotFound() } }
            takeAdvance(desk, UUID.randomUUID(), lab.tenant.siteId.value, "cash", 100).andExpect { status { isNotFound() } }
            val elsewhere = takeAdvance(desk, patient, kothrud.value, "cash", 100).andExpect { status { isCreated() } }.id()
            mvc.get("$ADVANCES/$elsewhere") { with(atMain) }.andExpect { status { isNotFound() } }
            mvc.get("$ADVANCES?patientId=$patient") { with(atMain) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            takeAdvance(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), patient, lab.tenant.siteId.value, "cash", 100).andExpect {
                status { isForbidden() }
            }

            val longCode = labs.addSite(lab.tenant, "KOTHR1")
            takeAdvance(desk, patient, longCode.value, "cash", 100).andExpect { refused("BILLING_PREFIX_REQUIRED") }
        }

        @Test
        @Verifies("REQ-BILL-011")
        fun `staff see the bills due at their sites, oldest first, with the count and total due`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val other = labs.patient(desk)
            val first = createBill(desk, labs.visit(desk, patient, lab.tenant.siteId, lab.cbc))
            val second = createBill(desk, labs.visit(desk, other, lab.tenant.siteId, lab.abo))
            val paid = createBill(desk, labs.visit(desk, other, lab.tenant.siteId, lab.abo))
            pay(desk, paid, "cash", 15_050).andExpect { status { isCreated() } }
            pay(desk, first, "cash", 5_000).andExpect { status { isCreated() } }
            val kothrud = labs.addSite(lab.tenant, "KOTH")
            createBill(desk, labs.visit(desk, patient, kothrud, lab.cbc))

            mvc.get("$DUES?siteId=${lab.tenant.siteId.value}") { with(desk) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].billId") { value(contains(first.toString(), second.toString())) }
                jsonPath("$.items[0].duePaise") { value(40_000) }
                jsonPath("$.items[0].paidPaise") { value(5_000) }
                jsonPath("$.items[0].patient.id") { value(patient.toString()) }
                jsonPath("$.items[0].site.code") { value("MAIN") }
                jsonPath("$.count") { value(2) }
                jsonPath("$.totalDuePaise") { value(55_050) }
            }
            mvc.get(DUES) { with(desk) }.andExpect {
                jsonPath("$.count") { value(3) }
                jsonPath("$.totalDuePaise") { value(100_050) }
            }
            mvc.get("$DUES?patientId=$patient") { with(desk) }.andExpect {
                jsonPath("$.count") { value(2) }
                jsonPath("$.totalDuePaise") { value(85_000) }
            }
            mvc.get(DUES) { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK, site = kothrud)) }.andExpect {
                jsonPath("$.count") { value(1) }
            }
            mvc.get(DUES) { with(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)) }.andExpect { status { isForbidden() } }
        }

        private fun takeAdvance(
            staff: RequestPostProcessor,
            patient: UUID,
            site: UUID,
            method: String,
            amountPaise: Long,
            reference: String? = null,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(ADVANCES) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf(
                            "patientId" to patient,
                            "siteId" to site,
                            "method" to method,
                            "amountPaise" to amountPaise,
                            "reference" to reference,
                        ).filterValues { it != null },
                    )
            }

        private fun pay(
            staff: RequestPostProcessor,
            bill: UUID,
            method: String,
            amountPaise: Long,
            reference: String? = null,
            advance: UUID? = null,
        ): ResultActionsDsl =
            mvc.post("$BILLS/$bill/payments") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf("method" to method, "amountPaise" to amountPaise, "reference" to reference, "advanceId" to advance)
                            .filterValues { it != null },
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

        private fun MockMvcResultMatchersDsl.payRefused(
            field: String,
            code: String,
        ) {
            status { isBadRequest() }
            jsonPath("$.code") { value("BILLING_PAYMENT_INVALID") }
            jsonPath("$.errors[0].field") { value(field) }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun MockMvcResultMatchersDsl.advanceRefused(code: String) {
            status { isBadRequest() }
            jsonPath("$.code") { value("BILLING_ADVANCE_INVALID") }
            jsonPath("$.errors[0].field") { value("reference") }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private fun year(): String = FinancialYear.of(clock.todayInIst()).code

        private companion object {
            const val BILLS = "/api/v1/billing/bills"
            const val ADVANCES = "/api/v1/billing/advances"
            const val DUES = "/api/v1/billing/dues"

            /** ₹2 lakh, the cash limit (plan §4.5). */
            const val LIMIT = 20_000_000L
        }
    }
