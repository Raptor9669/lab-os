package com.labos.platform.internal.web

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
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** What a site's documents print about it, and the rule-pack that decides it (ADR-045). Invented addresses. */
@IntegrationTest
internal class SitesApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-PLAT-021", "REQ-PLAT-022")
        fun `the lab admin gives a site's address, and its registration number where its rule-pack names a law`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
            val site = tenant.siteId.value

            mvc.get("$SITES/$site") { with(desk) }.andExpect {
                status { isOk() }
                header { string("ETag", "\"1\"") }
                jsonPath("$.version") { value(1) }
                jsonPath("$.stateCode") { value("IN-HR") }
                jsonPath("$.address") { doesNotExist() }
                jsonPath("$.rules.id") { value("in-hr") }
                jsonPath("$.rules.version") { value("2027.3") }
                jsonPath("$.rules.establishmentRegistration.label") { value("CE Registration No.") }
                jsonPath("$.rules.establishmentRegistration.showOn") { value(contains("report", "bill")) }
            }

            change(desk, site, 1, ADDRESS, "HR/GGN/2026/0142").andExpect { status { isForbidden() } }
            change(admin, site, 1, "  \n", null).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PLATFORM_SITE_DETAILS_INVALID") }
                jsonPath("$.errors[0].field") { value("address") }
            }
            change(admin, site, 1, ADDRESS, "HR/GGN/<2026>").andExpect { jsonPath("$.errors[0].field") { value("registrationNumber") } }
            change(admin, site, 1, " 12 Fixture  Road, Sector 14 \n\n Gurugram 122001 ", " HR/GGN/2026/0142 ").andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.version") { value(2) }
                jsonPath("$.address") { value(ADDRESS) }
                jsonPath("$.registrationNumber") { value("HR/GGN/2026/0142") }
            }
            change(admin, site, 2, ADDRESS, "HR/GGN/2026/0142").andExpect { header { string("ETag", "\"2\"") } }
            change(admin, site, 1, ADDRESS, null).andExpect { status { isPreconditionFailed() } }
            change(admin, site, 2, ADDRESS, null).andExpect {
                header { string("ETag", "\"3\"") }
                jsonPath("$.registrationNumber") { doesNotExist() }
            }
            mvc.get("$SITES/${UUID.randomUUID()}") { with(admin) }.andExpect { status { isNotFound() } }
            mvc.get("$SITES/$site") {
                with(labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN))
            }.andExpect { status { isNotFound() } }

            labs.audited(tenant, "platform.site") shouldContainExactly
                listOf("platform.site.created", "platform.site.details-changed", "platform.site.details-changed")
        }

        @Test
        @Verifies("REQ-PLAT-021", "REQ-PLAT-022")
        fun `a site whose state has no registration law takes no registration number`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val delhi = labs.addSite(tenant, "DEL", stateCode = "IN-DL").value
            val elsewhere = labs.addSite(tenant, "OTH", stateCode = "IN-MH").value

            mvc.get("$SITES/$delhi") { with(admin) }.andExpect {
                jsonPath("$.rules.id") { value("in-dl") }
                jsonPath("$.rules.establishmentRegistration") { doesNotExist() }
            }
            mvc.get("$SITES/$elsewhere") { with(admin) }.andExpect { jsonPath("$.rules.id") { value("in-national") } }
            change(admin, delhi, 1, ADDRESS, "DL/0001").andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("registrationNumber") }
                jsonPath("$.errors[0].code") { value("NotApplicable") }
            }
            change(admin, delhi, 1, ADDRESS, null).andExpect { status { isOk() } }
        }

        @Test
        @Verifies("REQ-PLAT-022")
        fun `a site has a GSTIN once the lab admin gives one with its true check character`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val site = tenant.siteId.value

            change(admin, site, 1, ADDRESS, null, "06AAAAA0000A1Z7").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PLATFORM_SITE_DETAILS_INVALID") }
                jsonPath("$.errors[0].field") { value("gstin") }
                jsonPath("$.errors[0].code") { value("Pattern") }
            }
            change(admin, site, 1, ADDRESS, null, " 06aaaaa0000a1z6 ").andExpect {
                status { isOk() }
                jsonPath("$.gstin") { value("06AAAAA0000A1Z6") }
            }
            mvc.get("$SITES/$site") { with(admin) }.andExpect { jsonPath("$.gstin") { value("06AAAAA0000A1Z6") } }
            change(admin, site, 2, ADDRESS, null).andExpect { jsonPath("$.gstin") { doesNotExist() } }
        }

        private fun change(
            staff: RequestPostProcessor,
            site: UUID,
            version: Int,
            address: String,
            registrationNumber: String?,
            gstin: String? = null,
        ): ResultActionsDsl =
            mvc.put("$SITES/$site/details") {
                with(staff)
                with(csrfToken())
                header("If-Match", "\"$version\"")
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        buildMap {
                            put("address", address)
                            registrationNumber?.let { put("registrationNumber", it) }
                            gstin?.let { put("gstin", it) }
                        },
                    )
            }

        private companion object {
            const val SITES = "/api/v1/platform/sites"
            const val ADDRESS = "12 Fixture Road, Sector 14\nGurugram 122001"
        }
    }
