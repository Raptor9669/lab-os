package com.labos.pricing.internal.web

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

/** Each billing role's discount limit (ADR-053). */
@IntegrationTest
internal class DiscountRuleApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-PRIC-007")
        fun `the desk and accounts may give nothing and the admin everything, until the admin sets the limits`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)

            mvc.get(RULES) { with(desk) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].role") { value(contains("front_desk", "accounts", "lab_admin")) }
                jsonPath("$.items[*].limitPercent") { value(contains(0, 0, 100)) }
                jsonPath("$.items[0].setAt") { doesNotExist() }
                jsonPath("$.items[0].setBy") { doesNotExist() }
            }

            set(admin, "front_desk", 10).andExpect {
                status { isOk() }
                jsonPath("$.role") { value("front_desk") }
                jsonPath("$.limitPercent") { value(10) }
                jsonPath("$.setAt") { exists() }
                jsonPath("$.setBy") { exists() }
            }
            set(admin, "front_desk", 15).andExpect { jsonPath("$.limitPercent") { value(15) } }
            set(admin, "lab_admin", 50).andExpect { status { isOk() } }
            mvc.get(RULES) { with(admin) }.andExpect {
                jsonPath("$.items[*].limitPercent") { value(contains(15, 0, 50)) }
                jsonPath("$.items[0].setBy") { exists() }
            }
            labs.audited(lab.tenant, "pricing.discount-rule") shouldContainExactly List(3) { "pricing.discount-rule.set" }
        }

        @Test
        @Verifies("REQ-PRIC-007")
        fun `only the admin sets a limit, a percent from 0 to 100, for a role that bills`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)

            set(labs.staff(lab.tenant, StandardRole.FRONT_DESK), "front_desk", 100).andExpect { status { isForbidden() } }
            set(labs.staff(lab.tenant, StandardRole.ACCOUNTS), "accounts", 100).andExpect { status { isForbidden() } }
            set(admin, "front_desk", 101).andExpect { status { isBadRequest() } }
            set(admin, "front_desk", -1).andExpect { status { isBadRequest() } }
            set(admin, "signatory", 10).andExpect { status { isBadRequest() } }
            mvc.get(RULES) { with(admin) }.andExpect { jsonPath("$.items[*].limitPercent") { value(contains(0, 0, 100)) } }
        }

        private fun set(
            staff: RequestPostProcessor,
            role: String,
            limitPercent: Int,
        ): ResultActionsDsl =
            mvc.put("$RULES/$role") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("limitPercent" to limitPercent))
            }

        private companion object {
            const val RULES = "/api/v1/pricing/discount-rules"
        }
    }
