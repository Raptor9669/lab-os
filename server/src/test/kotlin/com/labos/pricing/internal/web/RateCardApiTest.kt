package com.labos.pricing.internal.web

import com.jayway.jsonpath.JsonPath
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
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.sql.SQLException
import java.time.LocalDate
import java.util.UUID

/** Rate cards for schemes, companies, B2B clients and camps, and quotes on them (ADR-051). */
@IntegrationTest
internal class RateCardApiTest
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
        @Verifies("REQ-PRIC-004")
        fun `the admin makes a card for a scheme and prices a test on it, and everyone on staff sees it`() {
            val lab = tenants.create()
            val cbc = catalog.orderable(lab, "CBC", "Complete blood count")
            catalog.orderable(lab, "ABO", "Blood group")
            val admin = staff(lab, StandardRole.LAB_ADMIN)

            val card =
                create(admin, "scheme", " CGHS Delhi ", label = "CGHS card number").andExpect {
                    status { isCreated() }
                    header { string("ETag", "\"0\"") }
                    header { exists("Location") }
                    jsonPath("$.kind") { value("scheme") }
                    jsonPath("$.name") { value("CGHS Delhi") }
                    jsonPath("$.status") { value("active") }
                    jsonPath("$.referenceLabel") { value("CGHS card number") }
                    jsonPath("$.unlistedTests") { value("refused") }
                    jsonPath("$.items[*].code") { value(contains("ABO", "CBC")) }
                    jsonPath("$.items[1].current") { doesNotExist() }
                }.id()
            setPrice(admin, card, cbc, 30_000).andExpect {
                status { isCreated() }
                jsonPath("$.current.amountPaise") { value(30_000) }
            }

            val desk = staff(lab, StandardRole.FRONT_DESK)
            mvc.get(CARDS) { with(desk) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].name") { value(contains("CGHS Delhi")) }
                jsonPath("$.items[0].version") { value(0) }
            }
            mvc.get("$CARDS/$card") { with(desk) }.andExpect {
                status { isOk() }
                header { string("ETag", "\"0\"") }
                jsonPath("$.items[1].current.amountPaise") { value(30_000) }
            }
            // The walk-in card is not changed by another card's prices.
            mvc.get("/api/v1/pricing/walk-in-rates") { with(desk) }.andExpect { jsonPath("$.items[1].current") { doesNotExist() } }
            audited(lab) shouldContainExactly listOf("pricing.rate-card.created", "pricing.price.set")
        }

        @Test
        @Verifies("REQ-PRIC-009")
        fun `a card says whom its bills are made out to, with a GSTIN that can be right`() {
            val admin = staff(tenants.create(), StandardRole.LAB_ADMIN)
            val base = mapOf("kind" to "b2b", "name" to "Fixture Hospital", "unlistedTests" to "refused")

            fun make(client: Map<String, String>): ResultActionsDsl = post(admin, CARDS, base + ("client" to client))
            make(mapOf("legalName" to " ", "gstin" to GSTIN)).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("client.legalName") }
                jsonPath("$.errors[0].code") { value("Required") }
            }
            make(mapOf("legalName" to "Fixture Hospitals Limited", "gstin" to "06AAAAA0001A1Z6")).andExpect {
                jsonPath("$.errors[0].field") { value("client.gstin") }
            }
            val card =
                make(mapOf("legalName" to " Fixture Hospitals Limited ", "address" to "Plot 1\n\n Sector 2 ", "gstin" to GSTIN.lowercase()))
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.client.legalName") { value("Fixture Hospitals Limited") }
                        jsonPath("$.client.address") { value("Plot 1\nSector 2") }
                        jsonPath("$.client.gstin") { value(GSTIN) }
                    }.id()

            mvc
                .put("$CARDS/$card") {
                    with(admin)
                    with(csrfToken())
                    header("If-Match", "\"0\"")
                    contentType = MediaType.APPLICATION_JSON
                    content =
                        json.writeValueAsString(mapOf("name" to "Fixture Hospital", "unlistedTests" to "refused", "status" to "active"))
                }.andExpect {
                    status { isOk() }
                    jsonPath("$.client") { doesNotExist() }
                }
        }

        @Test
        @Verifies("REQ-PRIC-004")
        fun `a card's name is its own in the lab, its kind is one of four, and only the admin makes one`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val key = UUID.randomUUID()
            repeat(2) { create(admin, "corporate", "Acme Steel", key = key).andExpect { status { isCreated() } } }

            create(admin, "camp", "ACME STEEL").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PRICING_RATE_CARD_INVALID") }
                jsonPath("$.errors[0].field") { value("name") }
                jsonPath("$.errors[0].code") { value("Taken") }
            }
            create(admin, "camp", "   ").andExpect { jsonPath("$.errors[0].code") { value("Required") } }
            create(admin, "walk_in", "Walk-in").andExpect { status { isBadRequest() } }
            create(staff(lab, StandardRole.FRONT_DESK), "camp", "Village camp").andExpect { status { isForbidden() } }
            mvc.get(CARDS) { with(admin) }.andExpect { jsonPath("$.items.length()") { value(1) } }
            // Another lab may have a card of the same name, and sees none of this lab's.
            val other = tenants.create()
            val otherAdmin = staff(other, StandardRole.LAB_ADMIN)
            mvc.get(CARDS) { with(otherAdmin) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            create(otherAdmin, "corporate", "Acme Steel").andExpect { status { isCreated() } }
        }

        @Test
        @Verifies("REQ-PRIC-004")
        fun `the admin changes and retires a card at its version, and takes a test off it from a moment`() {
            val lab = tenants.create()
            val cbc = catalog.orderable(lab, "CBC")
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val card = create(admin, "camp", "Village camp").id()
            setPrice(admin, card, cbc, 20_000)

            change(admin, card, "\"0\"", "Village camp, March", status = "retired", unlisted = "walk_in", label = "Camp code").andExpect {
                status { isOk() }
                header { string("ETag", "\"1\"") }
                jsonPath("$.name") { value("Village camp, March") }
                jsonPath("$.status") { value("retired") }
                jsonPath("$.unlistedTests") { value("walk_in") }
                jsonPath("$.referenceLabel") { value("Camp code") }
            }
            change(admin, card, "\"0\"", "Stale").andExpect { status { isPreconditionFailed() } }
            change(staff(lab, StandardRole.FRONT_DESK), card, "\"1\"", "Desk").andExpect { status { isForbidden() } }
            mvc.get("$CARDS?status=active") { with(admin) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$CARDS?status=retired") { with(admin) }.andExpect { jsonPath("$.items.length()") { value(1) } }

            val tomorrow = LocalDate.now(IST).plusDays(1)
            withdraw(admin, card, cbc, effectiveOn = tomorrow).andExpect {
                status { isCreated() }
                jsonPath("$.current.amountPaise") { value(20_000) }
                jsonPath("$.next.effectiveFrom") { value(tomorrow.atStartOfDay(IST).toInstant().toString()) }
                jsonPath("$.next.amountPaise") { doesNotExist() }
            }
            withdraw(admin, card, cbc).andExpect {
                jsonPath("$.current") { doesNotExist() }
                jsonPath("$.next.amountPaise") { doesNotExist() }
            }
            setPrice(admin, card, cbc, 21_000).andExpect { jsonPath("$.current.amountPaise") { value(21_000) } }
            mvc.get("$CARDS/${UUID.randomUUID()}") { with(admin) }.andExpect { status { isNotFound() } }
            audited(lab) shouldContainExactly
                listOf(
                    "pricing.rate-card.created",
                    "pricing.price.set",
                    "pricing.rate-card.retired",
                    "pricing.price.withdrawn",
                    "pricing.price.withdrawn",
                    "pricing.price.set",
                )
        }

        @Test
        @Verifies("REQ-PRIC-005")
        fun `a quote on a card uses its prices, the walk-in price only where the card allows, and nothing on a retired card`() {
            val lab = tenants.create()
            val cbc = catalog.orderable(lab, "CBC")
            val abo = catalog.orderable(lab, "ABO")
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            setWalkInPrice(admin, cbc, 45_000)
            setWalkInPrice(admin, abo, 15_000)
            val strict = create(admin, "scheme", "ECHS").id()
            setPrice(admin, strict, cbc, 30_000)
            val lenient = create(admin, "corporate", "Acme Steel", unlisted = "walk_in").id()
            setPrice(admin, lenient, cbc, 35_000)
            val desk = staff(lab, StandardRole.FRONT_DESK)

            quote(desk, strict, cbc).andExpect {
                status { isOk() }
                jsonPath("$.lines[0].amountPaise") { value(30_000) }
                jsonPath("$.lines[0].atWalkInRate") { value(false) }
                jsonPath("$.rateCard.name") { value("ECHS") }
                jsonPath("$.rateCard.kind") { value("scheme") }
            }
            quote(desk, strict, cbc, abo).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("testId[1]") }
                jsonPath("$.errors[0].code") { value("NotPriced") }
            }
            quote(desk, lenient, cbc, abo).andExpect {
                jsonPath("$.lines[*].amountPaise") { value(contains(35_000, 15_000)) }
                jsonPath("$.lines[*].atWalkInRate") { value(contains(false, true)) }
                jsonPath("$.totalPaise") { value(50_000) }
            }
            quote(desk, null, cbc).andExpect {
                jsonPath("$.lines[0].amountPaise") { value(45_000) }
                jsonPath("$.rateCard") { doesNotExist() }
            }

            change(admin, strict, "\"0\"", "ECHS", status = "retired")
            val otherCard = create(staff(tenants.create(), StandardRole.LAB_ADMIN), "scheme", "Elsewhere").id()
            listOf(strict, otherCard, UUID.randomUUID()).forEach { card ->
                quote(desk, card, cbc).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.errors[0].field") { value("rateCardId") }
                    jsonPath("$.errors[0].code") { value("Unavailable") }
                }
            }
        }

        @Test
        @Verifies("REQ-PRIC-008")
        fun `the admin says whether a card's payer settles later, and a card made without it doesn't`() {
            val lab = tenants.create()
            val admin = staff(lab, StandardRole.LAB_ADMIN)
            val card = create(admin, "corporate", "Acme Steel").andExpect { jsonPath("$.onCredit") { value(false) } }.id()

            change(admin, card, "\"0\"", "Acme Steel", onCredit = true).andExpect {
                status { isOk() }
                jsonPath("$.onCredit") { value(true) }
            }
            mvc.get(CARDS) { with(staff(lab, StandardRole.FRONT_DESK)) }.andExpect { jsonPath("$.items[0].onCredit") { value(true) } }
            change(admin, card, "\"1\"", "Acme Steel").andExpect { jsonPath("$.onCredit") { value(false) } }
            setWalkInPrice(admin, catalog.orderable(lab, "CBC"), 45_000).andExpect { status { isCreated() } }
            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner("update pricing.rate_card set on_credit = true where kind = 'walk_in'")
            }.sqlState shouldBe CHECK_VIOLATION
        }

        @Test
        @Verifies("REQ-PRIC-004")
        fun `the database keeps a card's kind, and refuses to delete one`() {
            val lab = tenants.create()
            create(staff(lab, StandardRole.LAB_ADMIN), "camp", "Village camp")

            listOf("update pricing.rate_card set kind = 'scheme'", "delete from pricing.rate_card").forEach { sql ->
                shouldThrow<SQLException> { TestDatabase.appConnection().use { it.createStatement().use { s -> s.executeUpdate(sql) } } }
                    .sqlState shouldBe INSUFFICIENT_PRIVILEGE
            }
        }

        private fun staff(
            lab: TestTenant,
            role: StandardRole,
        ): RequestPostProcessor = signIn.asStaff(lab, tenants.addStaff(lab, role))

        private fun create(
            staff: RequestPostProcessor,
            kind: String,
            name: String,
            label: String? = null,
            unlisted: String = "refused",
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(CARDS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf("kind" to kind, "name" to name, "referenceLabel" to label, "unlistedTests" to unlisted).filterValues {
                            it !=
                                null
                        },
                    )
            }

        private fun change(
            staff: RequestPostProcessor,
            card: UUID,
            ifMatch: String,
            name: String,
            status: String = "active",
            unlisted: String = "refused",
            label: String? = null,
            onCredit: Boolean? = null,
        ): ResultActionsDsl =
            mvc.put("$CARDS/$card") {
                with(staff)
                with(csrfToken())
                header("If-Match", ifMatch)
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf(
                            "name" to name,
                            "status" to status,
                            "unlistedTests" to unlisted,
                            "referenceLabel" to label,
                            "onCredit" to onCredit,
                        ).filterValues { it != null },
                    )
            }

        private fun setPrice(
            staff: RequestPostProcessor,
            card: UUID,
            test: UUID,
            amountPaise: Long,
        ): ResultActionsDsl = post(staff, "$CARDS/$card/prices", mapOf("testId" to test, "amountPaise" to amountPaise))

        private fun setWalkInPrice(
            staff: RequestPostProcessor,
            test: UUID,
            amountPaise: Long,
        ): ResultActionsDsl = post(staff, "/api/v1/pricing/walk-in-rates/prices", mapOf("testId" to test, "amountPaise" to amountPaise))

        private fun withdraw(
            staff: RequestPostProcessor,
            card: UUID,
            test: UUID,
            effectiveOn: LocalDate? = null,
        ): ResultActionsDsl =
            post(
                staff,
                "$CARDS/$card/withdrawals",
                mapOf("testId" to test, "effectiveOn" to effectiveOn?.toString()).filterValues {
                    it !=
                        null
                },
            )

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
            card: UUID?,
            vararg tests: UUID,
        ): ResultActionsDsl {
            val query = tests.map { "testId=$it" } + listOfNotNull(card?.let { "rateCardId=$it" })
            return mvc.get("/api/v1/pricing/quote?" + query.joinToString("&")) { with(staff) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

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
            const val CARDS = "/api/v1/pricing/rate-cards"

            /** Invented, with a true check character. */
            const val GSTIN = "06AAAAA0000A1Z6"
            const val INSUFFICIENT_PRIVILEGE = "42501"
            const val CHECK_VIOLATION = "23514"
        }
    }
