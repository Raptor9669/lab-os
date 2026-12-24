package com.labos.platform.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.TestTenant
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper

/** What waits for each member of staff, and what a new lab still has to set up (ADR-150). */
@IntegrationTest
@Verifies("REQ-PLAT-032")
internal class AttentionApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        fun `a new lab's admin sees what is left to set up, each until it is done, and the desk sees none of it`() {
            val lab = labs.tenants.create()
            val admin = labs.staff(lab, StandardRole.LAB_ADMIN)

            kinds(admin) shouldContainExactly
                listOf("set-up-site", "set-up-notice", "set-up-tests", "set-up-prices", "set-up-signing", "set-up-escalation")
            kinds(labs.staff(lab, StandardRole.FRONT_DESK)).shouldBeEmpty()

            labs.pricedTest(lab, "CBC", amountPaise = 45_000)
            details(lab, admin, version = 1, registration = null)
            kinds(admin) shouldContain "set-up-site"
            details(lab, admin, version = 2, registration = "HR/GGN/2026/0142")

            kinds(admin) shouldContainExactly listOf("set-up-notice", "set-up-signing", "set-up-escalation")
        }

        @Test
        fun `a site in a state with no registration law needs only its address`() {
            val lab = labs.tenants.create()
            val admin = labs.staff(lab, StandardRole.LAB_ADMIN)
            details(lab, admin, version = 1, registration = "HR/GGN/2026/0142")
            val delhi = labs.addSite(lab, "DEL", stateCode = "IN-DL").value.toString()
            kinds(admin) shouldContain "set-up-site"

            details(lab, admin, version = 1, registration = null, site = delhi)

            kinds(admin) shouldNotContain "set-up-site"
        }

        private fun kinds(staff: RequestPostProcessor): List<String> =
            JsonPath.read(
                mvc
                    .get("/api/v1/platform/attention") { with(staff) }
                    .andExpect { status { isOk() } }
                    .andReturn()
                    .response.contentAsString,
                "$.items[*].kind",
            )

        private fun details(
            lab: TestTenant,
            admin: RequestPostProcessor,
            version: Int,
            registration: String?,
            site: String = lab.siteId.value.toString(),
        ) {
            mvc
                .put("/api/v1/platform/sites/$site/details") {
                    with(admin)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    header("If-Match", "\"$version\"")
                    content =
                        json.writeValueAsString(
                            listOfNotNull(
                                "address" to "12 Fixture Road, Sector 14\nGurugram 122001",
                                registration?.let { "registrationNumber" to it },
                            ).toMap(),
                        )
                }.andExpect { status { isOk() } }
        }
    }
