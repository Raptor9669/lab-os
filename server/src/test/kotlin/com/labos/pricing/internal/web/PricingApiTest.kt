package com.labos.pricing.internal.web

import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.platform.internal.db.jooq.Tables.AUDIT_EVENT
import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestDatabase
import com.labos.test.TestSignIn
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.sql.SQLException
import java.time.LocalDate
import java.util.UUID

/** The walk-in rate card and quotes (ADR-038). */
@IntegrationTest
internal class PricingApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        private val catalog: TestCatalog,
        private val json: JsonMapper,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        @Verifies("REQ-PRIC-001", "REQ-PRIC-003")
        fun `the admin prices a test from now, and everyone on staff sees it on the card`() {
            val lab = tenants.create()
            val cbc = catalog.orderable(lab, "CBC", "Complete blood count")
            catalog.orderable(lab, "ABO", "Blood group")
            catalog.draft(lab, "ESR")
            val admin = staff(lab, StandardRole.LAB_ADMIN)

            setPrice(admin, cbc, 45_000).andExpect {
                status { isCreated() }
                jsonPath("$.code") { value("CBC") }
                jsonPath("$.current.amountPaise") { value(45_000) }
                jsonPath("$.next") { doesNotExist() }
            }
            setPrice(admin, cbc, 47_500).andExpect { jsonPath("$.current.amountPaise") { value(47_500) } }

            // Only orderable tests are on the card; a test with only a draft isn't.
            mvc.get(RATES) { with(staff(lab, StandardRole.TECHNOLOGIST)) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].code") { value(contains("ABO", "CBC")) }
                jsonPath("$.items[0].current") { doesNotExist() }
                jsonPath("$.items[1].name") { value("Complete blood count") }
                jsonPath("$.items[1].current.amountPaise") { value(47_500) }
            }
            audited(lab) shouldContainExactly listOf("pricing.price.set", "pricing.price.set")
        }

        @Test
        @Verifies("REQ-PRIC-001")
        fun `a price set for a later day waits for it, and a later one set for the same day replaces it`() {
            val lab = tenants.create()
            val cbc = catalog.orderable(lab, "CBC")
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val tomorrow = LocalDate.now(IST).plusDays(1)

            setPrice(admin, cbc, 45_000)
            setPrice(admin, cbc, 50_000, effectiveOn = tomorrow).andExpect {
                jsonPath("$.current.amountPaise") { value(45_000) }
                jsonPath("$.next.amountPaise") { value(50_000) }
                jsonPath("$.next.effectiveFrom") { value(tomorrow.atStartOfDay(IST).toInstant().toString()) }
            }
            setPrice(admin, cbc, 52_000, effectiveOn = tomorrow).andExpect { jsonPath("$.next.amountPaise") { value(52_000) } }
            setPrice(admin, cbc, 1, effectiveOn = LocalDate.now(IST).minusDays(1)).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PRICING_PRICE_INVALID") }
                jsonPath("$.errors[0].field") { value("effectiveOn") }
                jsonPath("$.errors[0].code") { value("Past") }
            }
            setPrice(admin, cbc, 1, effectiveOn = LocalDate.now(IST).plusYears(2)).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].code") { value("Range") }
            }
        }

        @Test
        @Verifies("REQ-PRIC-001")
        fun `a scheduled price is in effect once its day has started`() {
            val lab = tenants.create()
            val cbc = catalog.orderable(lab, "CBC")
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            setPrice(admin, cbc, 45_000)
            // As if the price was set three days ago, and the next, set two days ago, started a minute ago.
            TestDatabase.executeAsOwner(
                """
                update pricing.rate_card_item set effective_from = effective_from - interval '3 days',
                  set_at = set_at - interval '3 days' where tenant_id = '${lab.tenantId}';
                insert into pricing.rate_card_item (id, tenant_id, rate_card_id, test_id, amount_paise, effective_from, set_at)
                select '${UUID.randomUUID()}', tenant_id, id, '$cbc', 48000, now() - interval '1 minute', now() - interval '2 days'
                from pricing.rate_card where tenant_id = '${lab.tenantId}'
                """.trimIndent(),
            )

            mvc.get(RATES) { with(admin) }.andExpect {
                jsonPath("$.items[0].current.amountPaise") { value(48_000) }
                jsonPath("$.items[0].next") { doesNotExist() }
            }
        }

        @Test
        @Verifies("REQ-PRIC-001")
        fun `only an orderable test is priced, within limits, once for a retry, and only by the admin`() {
            val lab = tenants.create()
            val cbc = catalog.orderable(lab, "CBC")
            val draftOnly = catalog.draft(lab, "ESR")
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val key = UUID.randomUUID()

            repeat(2) { setPrice(admin, cbc, 45_000, key = key).andExpect { status { isCreated() } } }
            setPrice(admin, draftOnly, 10_000).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PRICING_TEST_NOT_ORDERABLE") }
            }
            setPrice(admin, UUID.randomUUID(), 10_000).andExpect { jsonPath("$.code") { value("PRICING_TEST_NOT_ORDERABLE") } }
            setPrice(admin, cbc, 100_000_001).andExpect { status { isBadRequest() } }
            setPrice(staff(lab, StandardRole.FRONT_DESK), cbc, 1).andExpect { status { isForbidden() } }
            audited(lab) shouldContainExactly listOf("pricing.price.set")

            val other = tenants.create()
            mvc.get(RATES) { with(staff(other, StandardRole.LAB_ADMIN)) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            val privacyKitOnly = tenants.create(plan = "comply")
            mvc.get(RATES) { with(staff(privacyKitOnly, StandardRole.LAB_ADMIN)) }.andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_FEATURE_NOT_INCLUDED") }
            }
        }

        @Test
        @Verifies("REQ-PRIC-001")
        fun `the database refuses to change or delete a price`() {
            val lab = tenants.create()
            setPrice(staff(lab, StandardRole.LAB_ADMIN), catalog.orderable(lab, "CBC"), 45_000)

            listOf("update pricing.rate_card_item set amount_paise = 1", "delete from pricing.rate_card_item").forEach { sql ->
                shouldThrow<SQLException> { TestDatabase.appConnection().use { it.createStatement().use { s -> s.executeUpdate(sql) } } }
                    .sqlState shouldBe INSUFFICIENT_PRIVILEGE
            }
        }

        @Test
        @Verifies("REQ-PRIC-002")
        fun `a quote prices each test now, and names each test it can't price`() {
            val lab = tenants.create()
            val cbc = catalog.orderable(lab, "CBC", "Complete blood count")
            val abo = catalog.orderable(lab, "ABO", "Blood group")
            val unpriced = catalog.orderable(lab, "TSH")
            val draftOnly = catalog.draft(lab, "ESR")
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            setPrice(admin, cbc, 45_000)
            setPrice(admin, abo, 15_050)
            val desk = staff(lab, StandardRole.FRONT_DESK)

            quote(desk, abo, cbc).andExpect {
                status { isOk() }
                jsonPath("$.lines[*].code") { value(contains("ABO", "CBC")) }
                jsonPath("$.lines[1].name") { value("Complete blood count") }
                jsonPath("$.lines[*].amountPaise") { value(contains(15_050, 45_000)) }
                jsonPath("$.totalPaise") { value(60_050) }
                jsonPath("$.pricedAt") { exists() }
            }
            quote(desk, cbc, unpriced, draftOnly, cbc).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PRICING_QUOTE_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("testId[1]", "testId[2]", "testId[3]")) }
                jsonPath("$.errors[*].code") { value(contains("NotPriced", "NotOrderable", "Duplicate")) }
            }
            quote(staff(lab, StandardRole.TECHNOLOGIST), cbc).andExpect { status { isForbidden() } }
        }

        private fun staff(
            lab: TestTenant,
            role: StandardRole,
        ): RequestPostProcessor = signIn.asStaff(lab, tenants.addStaff(lab, role))

        private fun setPrice(
            staff: RequestPostProcessor,
            test: UUID,
            amountPaise: Long,
            effectiveOn: LocalDate? = null,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("$RATES/prices") {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf("testId" to test, "amountPaise" to amountPaise, "effectiveOn" to effectiveOn?.toString())
                            .filterValues { it != null },
                    )
            }

        private fun quote(
            staff: RequestPostProcessor,
            vararg tests: UUID,
        ): ResultActionsDsl = mvc.get("/api/v1/pricing/quote?" + tests.joinToString("&") { "testId=$it" }) { with(staff) }

        private fun audited(lab: TestTenant): List<String> =
            lab.asSystem {
                checkNotNull(
                    transactions.execute {
                        dsl
                            .select(AUDIT_EVENT.ACTION)
                            .from(AUDIT_EVENT)
                            .where(AUDIT_EVENT.ACTION.startsWith("pricing."))
                            .orderBy(AUDIT_EVENT.ID)
                            .fetch(AUDIT_EVENT.ACTION)
                    },
                ).filterNotNull()
            }

        private companion object {
            const val RATES = "/api/v1/pricing/walk-in-rates"
            const val INSUFFICIENT_PRIVILEGE = "42501"
        }
    }
