package com.labos.billing.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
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
import java.util.UUID

/** What a bill says of the lab: its site's details, and the wording the lab's accountant advises (ADR-135). */
@IntegrationTest
internal class BillWordingApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-BILL-019")
        fun `a bill names its site's address, GSTIN and registration as they were when it was issued`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val site = lab.tenant.siteId
            val before = createBill(admin, labs.visit(admin, labs.patient(admin), site, lab.cbc))
            supplier(admin, before).andExpect {
                jsonPath("$.supplier.legalName") { exists() }
                jsonPath("$.supplier.address") { doesNotExist() }
                jsonPath("$.supplier.gstin") { doesNotExist() }
                jsonPath("$.supplier.registration") { doesNotExist() }
                jsonPath("$.supplier.sacCode") { doesNotExist() }
                jsonPath("$.supplier.statement") { doesNotExist() }
            }

            details(admin, site, 1, ADDRESS)
            setWording(admin, site, " 999316 ", " Exempt  supply \n\n Authorised signatory ").andExpect {
                status { isOk() }
                jsonPath("$.siteCode") { value("MAIN") }
                jsonPath("$.address") { value(ADDRESS) }
                jsonPath("$.gstin") { value(GSTIN) }
                jsonPath("$.sacCode") { value("999316") }
                jsonPath("$.statement") { value("Exempt supply\nAuthorised signatory") }
            }
            val bill = createBill(admin, labs.visit(admin, labs.patient(admin), site, lab.cbc))
            details(admin, site, 2, "Moved Lane\nGurugram 122002")
            setWording(admin, site, null, null).andExpect { jsonPath("$.sacCode") { doesNotExist() } }

            supplier(admin, bill).andExpect {
                jsonPath("$.supplier.address") { value(ADDRESS) }
                jsonPath("$.supplier.gstin") { value(GSTIN) }
                jsonPath("$.supplier.registration.label") { value("CE Registration No.") }
                jsonPath("$.supplier.registration.number") { value("HR/GGN/2026/0142") }
                jsonPath("$.supplier.sacCode") { value("999316") }
                jsonPath("$.supplier.statement") { value("Exempt supply\nAuthorised signatory") }
            }
            supplier(admin, before).andExpect { jsonPath("$.supplier.address") { doesNotExist() } }
            labs.audited(lab.tenant, "billing.wording") shouldContainExactly listOf("billing.wording.set", "billing.wording.set")
        }

        @Test
        @Verifies("REQ-BILL-019")
        fun `only the lab admin sets the wording, of their own lab's sites, in the form bills print`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val site = lab.tenant.siteId
            setWording(admin, site, "123456", List(5) { "Line $it" }.joinToString("\n")).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("BILLING_WORDING_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("sacCode", "statement")) }
                jsonPath("$.errors[*].code") { value(contains("Format", "Size")) }
            }
            setWording(labs.staff(lab.tenant, StandardRole.ACCOUNTS), site, "999316", null).andExpect { status { isForbidden() } }
            val stranger = labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN)
            setWording(stranger, site, "999316", null).andExpect {
                status { isNotFound() }
                jsonPath("$.code") { value("PLATFORM_NOT_FOUND") }
            }
            mvc.get(WORDINGS) { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].siteCode") { value(contains("MAIN")) }
                jsonPath("$.items[0].sacCode") { doesNotExist() }
            }
        }

        private fun supplier(
            staff: RequestPostProcessor,
            bill: UUID,
        ): ResultActionsDsl = mvc.get("$BILLS/$bill") { with(staff) }.andExpect { status { isOk() } }

        private fun details(
            admin: RequestPostProcessor,
            site: SiteId,
            version: Int,
            address: String,
        ) {
            mvc
                .put("/api/v1/platform/sites/${site.value}/details") {
                    with(admin)
                    with(csrfToken())
                    header("If-Match", "\"$version\"")
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        json.writeValueAsString(mapOf("address" to address, "registrationNumber" to "HR/GGN/2026/0142", "gstin" to GSTIN))
                }.andExpect { status { isOk() } }
        }

        private fun setWording(
            staff: RequestPostProcessor,
            site: SiteId,
            sacCode: String?,
            statement: String?,
        ): ResultActionsDsl =
            mvc.put("$WORDINGS/${site.value}") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("sacCode" to sacCode, "statement" to statement).filterValues { it != null })
            }

        private fun createBill(
            staff: RequestPostProcessor,
            visit: UUID,
        ): UUID {
            val made =
                mvc
                    .post(BILLS) {
                        with(staff)
                        with(csrfToken())
                        header("Idempotency-Key", UUID.randomUUID())
                        contentType = MediaType.APPLICATION_JSON
                        content = json.writeValueAsString(mapOf("visitId" to visit))
                    }.andExpect { status { isCreated() } }
            return UUID.fromString(JsonPath.read(made.andReturn().response.contentAsString, "$.id"))
        }

        private companion object {
            const val BILLS = "/api/v1/billing/bills"
            const val WORDINGS = "/api/v1/billing/bill-wordings"
            const val ADDRESS = "12 Fixture Road, Sector 14\nGurugram 122001"

            /** An invented registration in Haryana, with its true check character. */
            const val GSTIN = "06AAAAA0000A1Z6"
        }
    }
