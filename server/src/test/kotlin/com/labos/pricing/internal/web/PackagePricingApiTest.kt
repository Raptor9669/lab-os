package com.labos.pricing.internal.web

import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.util.UUID

/** Package prices on each rate card, and quotes with packages (ADR-052). */
@IntegrationTest
internal class PackagePricingApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-PRIC-006")
        fun `the admin prices a package on the walk-in card and on another card, and takes it off the other`() {
            val lab = labs.withPricedTests()
            val pkg = labs.pricedPackage(lab.tenant, "HC", listOf(lab.cbc, lab.abo), amountPaise = null)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)

            post(admin, "$RATES/package-prices", mapOf("packageId" to pkg, "amountPaise" to 50_000)).andExpect {
                status { isCreated() }
                jsonPath("$.code") { value("HC") }
                jsonPath("$.tests[*].code") { value(contains("CBC", "ABO")) }
                jsonPath("$.current.amountPaise") { value(50_000) }
            }
            mvc.get(RATES) { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) }.andExpect {
                jsonPath("$.packages[0].name") { value("Package HC") }
                jsonPath("$.packages[0].current.amountPaise") { value(50_000) }
            }
            post(admin, "$RATES/package-prices", mapOf("packageId" to UUID.randomUUID(), "amountPaise" to 1)).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PRICING_PACKAGE_NOT_ORDERABLE") }
            }

            val card = labs.rateCard(lab.tenant, "Acme Steel", emptyMap(), kind = "corporate")
            post(admin, "$CARDS/$card/package-prices", mapOf("packageId" to pkg, "amountPaise" to 40_000)).andExpect {
                jsonPath("$.current.amountPaise") { value(40_000) }
            }
            val tomorrow = LocalDate.now(IST).plusDays(1)
            post(admin, "$CARDS/$card/package-withdrawals", mapOf("packageId" to pkg, "effectiveOn" to tomorrow.toString())).andExpect {
                status { isCreated() }
                jsonPath("$.current.amountPaise") { value(40_000) }
                jsonPath("$.next.effectiveFrom") { value(tomorrow.atStartOfDay(IST).toInstant().toString()) }
                jsonPath("$.next.amountPaise") { doesNotExist() }
            }
            mvc.get("$CARDS/$card") { with(admin) }.andExpect { jsonPath("$.packages[0].current.amountPaise") { value(40_000) } }
            post(labs.staff(lab.tenant, StandardRole.FRONT_DESK), "$RATES/package-prices", mapOf("packageId" to pkg, "amountPaise" to 1))
                .andExpect { status { isForbidden() } }
        }

        @Test
        @Verifies("REQ-PRIC-006")
        fun `a quote gives each package one line at its price, and never charges a test twice`() {
            val lab = labs.withPricedTests()
            val tsh = labs.pricedTest(lab.tenant, "TSH", 30_000)
            val basic = labs.pricedPackage(lab.tenant, "HC", listOf(lab.cbc, lab.abo), amountPaise = 50_000)
            val thyroid = labs.pricedPackage(lab.tenant, "THY", listOf(tsh, lab.cbc), amountPaise = 60_000)
            val within = labs.pricedPackage(lab.tenant, "IN", listOf(lab.abo, lab.cbc), amountPaise = 45_000)
            val unpriced =
                labs.pricedPackage(
                    lab.tenant,
                    "NP",
                    listOf(labs.pricedTest(lab.tenant, "ESR", 100), labs.pricedTest(lab.tenant, "CRP", 100)),
                    null,
                )
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)

            quote(desk, tests = listOf(tsh), packages = listOf(basic)).andExpect {
                status { isOk() }
                jsonPath("$.lines[*].code") { value(contains("TSH")) }
                jsonPath("$.packages[0].code") { value("HC") }
                jsonPath("$.packages[0].amountPaise") { value(50_000) }
                jsonPath("$.packages[0].atWalkInRate") { value(false) }
                jsonPath("$.packages[0].tests[*].code") { value(contains("CBC", "ABO")) }
                jsonPath("$.totalPaise") { value(80_000) }
            }
            quote(desk, packages = listOf(basic)).andExpect { jsonPath("$.totalPaise") { value(50_000) } }
            // A test two packages share is done once, under the first; each package keeps its price (ADR-148).
            quote(desk, packages = listOf(basic, thyroid)).andExpect {
                status { isOk() }
                jsonPath("$.packages[0].tests[*].code") { value(contains("CBC", "ABO")) }
                jsonPath("$.packages[1].tests[*].code") { value(contains("TSH")) }
                jsonPath("$.totalPaise") { value(110_000) }
            }
            quote(desk, tests = listOf(lab.cbc), packages = listOf(basic, within, unpriced, UUID.randomUUID())).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PRICING_QUOTE_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("testId[0]", "packageId[1]", "packageId[2]", "packageId[3]")) }
                jsonPath("$.errors[*].code") { value(contains("Duplicate", "Duplicate", "NotPriced", "NotOrderable")) }
            }
            mvc.get("/api/v1/pricing/quote") { with(desk) }.andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("testId") }
                jsonPath("$.errors[0].code") { value("Size") }
            }
        }

        @Test
        @Verifies("REQ-PRIC-006")
        fun `a package not on a card is at its walk-in price where the card allows, and refused where it doesn't`() {
            val lab = labs.withPricedTests()
            val pkg = labs.pricedPackage(lab.tenant, "HC", listOf(lab.cbc, lab.abo), amountPaise = 50_000)
            val lenient = labs.rateCard(lab.tenant, "Acme Steel", emptyMap(), kind = "corporate", unlisted = "walk_in")
            val strict = labs.rateCard(lab.tenant, "ECHS", emptyMap())
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)

            quote(desk, packages = listOf(pkg), card = lenient).andExpect {
                jsonPath("$.packages[0].amountPaise") { value(50_000) }
                jsonPath("$.packages[0].atWalkInRate") { value(true) }
            }
            quote(desk, packages = listOf(pkg), card = strict).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("packageId[0]") }
                jsonPath("$.errors[0].code") { value("NotPriced") }
            }
        }

        @Test
        @Verifies("REQ-PRIC-006")
        fun `a quote prices at most 50 tests, counting each package's`() {
            val lab = labs.tenants.create()
            val tests = (1..26).map { labs.pricedTest(lab, "T$it", 100) }
            val more = (27..52).map { labs.pricedTest(lab, "T$it", 100) }
            val first = labs.pricedPackage(lab, "P1", tests, amountPaise = 1_000)
            val second = labs.pricedPackage(lab, "P2", more, amountPaise = 1_000)

            quote(labs.staff(lab, StandardRole.FRONT_DESK), packages = listOf(first, second)).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("testId") }
                jsonPath("$.errors[0].code") { value("Size") }
            }
        }

        private fun post(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, Any?>,
        ): ResultActionsDsl =
            mvc.post(path) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun quote(
            staff: RequestPostProcessor,
            tests: List<UUID> = emptyList(),
            packages: List<UUID> = emptyList(),
            card: UUID? = null,
        ): ResultActionsDsl {
            val query = tests.map { "testId=$it" } + packages.map { "packageId=$it" } + listOfNotNull(card?.let { "rateCardId=$it" })
            return mvc.get("/api/v1/pricing/quote?" + query.joinToString("&")) { with(staff) }
        }

        private companion object {
            const val RATES = "/api/v1/pricing/walk-in-rates"
            const val CARDS = "/api/v1/pricing/rate-cards"
        }
    }
