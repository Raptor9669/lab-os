package com.labos.statutory.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.IST
import com.labos.platform.SiteId
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.TestTenant
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockHttpServletRequestDsl
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.util.UUID

/** The biomedical-waste register (ADR-109). Invented bags, vehicles and facilities. */
@IntegrationTest
internal class WasteApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-STAT-001")
        fun `a bag goes on the register once, with its category, weight and treatment, and a retry records it once`() {
            val lab = labs.tenants.create()
            val bench = labs.staff(lab, StandardRole.TECHNOLOGIST)
            val key = UUID.randomUUID()

            val bag =
                record(bench, lab, " BMW-0001 ", "yellow", key = key)
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.barcode") { value("BMW-0001") }
                        jsonPath("$.category") { value("yellow") }
                        jsonPath("$.weightGrams") { value(GRAMS) }
                        jsonPath("$.pretreatment") { value("autoclave") }
                        jsonPath("$.closedByName") { exists() }
                        jsonPath("$.handoverId") { doesNotExist() }
                    }.id()
            record(bench, lab, " BMW-0001 ", "yellow", key = key).id() shouldBe bag
            record(bench, lab, "BMW-0001", "red").andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("STATUTORY_WASTE_BAG_EXISTS") }
            }
            record(bench, lab, "#1", "red", grams = 0).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("STATUTORY_WASTE_BAG_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("barcode", "weightGrams")) }
                jsonPath("$.errors[*].code") { value(contains("Format", "Range")) }
            }
            record(labs.staff(lab, StandardRole.FRONT_DESK), lab, "BMW-0002", "red").andExpect { status { isForbidden() } }

            // Another lab may use the same bar code, and sees nothing of this one.
            val other = labs.tenants.create()
            val elsewhere = labs.staff(other, StandardRole.TECHNOLOGIST)
            record(elsewhere, other, "BMW-0001", "yellow").andExpect { status { isCreated() } }
            record(elsewhere, lab, "BMW-0003", "yellow").andExpect { status { isNotFound() } }
            waiting(elsewhere, lab).andExpect { status { isNotFound() } }
            waiting(bench, lab).andExpect { jsonPath("$.items[*].id") { value(contains(bag.toString())) } }
        }

        @Test
        @Verifies("REQ-STAT-002")
        fun `bags waiting at a site leave together in one handover, which is final`() {
            val lab = labs.tenants.create()
            val bench = labs.staff(lab, StandardRole.PHLEBOTOMIST)
            val keeper = labs.staff(lab, StandardRole.QUALITY_MANAGER)
            val first = record(bench, lab, "BMW-0001", "yellow").id()
            val second = record(bench, lab, "BMW-0002", "red").id()
            val wrong = record(bench, lab, "BMW-0003", "blue").id()
            strikeOut(keeper, wrong).andExpect { status { isOk() } }

            handOver(bench, lab, listOf(first, first), mapOf("facility" to " ")).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("STATUTORY_HANDOVER_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("facility", "bagIds")) }
            }
            handOver(bench, lab, listOf(first, wrong)).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("STATUTORY_WASTE_BAG_NOT_WAITING") }
            }
            waitingIds(bench, lab) shouldContainExactly listOf(first, second)

            val key = UUID.randomUUID()
            val handover =
                handOver(bench, lab, listOf(first, second), key = key)
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.vehicleNumber") { value("HR55AB1234") }
                        jsonPath("$.receiptNumber") { doesNotExist() }
                    }.id()
            handOver(bench, lab, listOf(first, second), key = key).id() shouldBe handover
            waitingIds(bench, lab) shouldBe emptyList()
            handOver(bench, lab, listOf(first)).andExpect { status { isUnprocessableContent() } }
            strikeOut(keeper, first, version = 2).andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("STATUTORY_WASTE_BAG_HANDED_OVER") }
            }
            labs.audited(lab, "statutory") shouldContainExactly
                List(3) { "statutory.waste-bag.closed" } + listOf("statutory.waste-bag.struck-out", "statutory.waste.handed-over")
        }

        @Test
        @Verifies("REQ-STAT-001")
        fun `a wrong entry is struck out with a reason by those who keep the register, and its bar code recorded again`() {
            val lab = labs.tenants.create()
            val bench = labs.staff(lab, StandardRole.TECHNOLOGIST)
            val keeper = labs.staff(lab, StandardRole.LAB_ADMIN)
            val bag = record(bench, lab, "BMW-0001", "yellow").id()

            strikeOut(bench, bag).andExpect { status { isForbidden() } }
            strikeOut(labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN), bag).andExpect { status { isNotFound() } }
            strikeOut(keeper, bag, reason = " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("STATUTORY_STRIKE_OUT_INVALID") }
            }
            strikeOut(keeper, bag, version = 2).andExpect { status { isPreconditionFailed() } }
            strikeOut(keeper, bag).andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.struckOut.reason") { value(REASON) }
            }
            strikeOut(keeper, bag, version = 2).andExpect { jsonPath("$.code") { value("STATUTORY_WASTE_BAG_STRUCK_OUT") } }
            record(bench, lab, "BMW-0001", "red").andExpect { status { isCreated() } }
        }

        @Test
        @Verifies("REQ-STAT-003")
        fun `the register counts each day's bags by category in India, lists those struck out, and shows each handover`() {
            val lab = labs.tenants.create()
            val bench = labs.staff(lab, StandardRole.TECHNOLOGIST)
            val keeper = labs.staff(lab, StandardRole.QUALITY_MANAGER)
            val today = LocalDate.now(IST)
            val old = record(bench, lab, "BMW-0001", "yellow").id()
            // Closed at half past midnight in India yesterday, which is the day before in UTC.
            val yesterday = today.minusDays(1).atTime(0, 30).atZone(IST).toOffsetDateTime()
            TestDatabase.executeAsOwner("update statutory.waste_bag set closed_at = '$yesterday' where id = '$old'")
            record(bench, lab, "BMW-0002", "red")
            record(bench, lab, "BMW-0003", "yellow", grams = 150)
            val left = record(bench, lab, "BMW-0004", "yellow", grams = 50).id()
            strikeOut(keeper, record(bench, lab, "BMW-0005", "yellow").id())
            val handover = handOver(bench, lab, listOf(left)).id()

            register(bench, lab, today.minusDays(1), today).andExpect {
                status { isOk() }
                jsonPath("$.totals[*].day") { value(contains("${today.minusDays(1)}", "$today", "$today")) }
                jsonPath("$.totals[*].category") { value(contains("yellow", "yellow", "red")) }
                jsonPath("$.totals[*].bags") { value(contains(1, 2, 1)) }
                jsonPath("$.totals[*].weightGrams") { value(contains(GRAMS, 200, GRAMS)) }
                jsonPath("$.bags.length()") { value(5) }
                jsonPath("$.bags[4].struckOut.reason") { value(REASON) }
                jsonPath("$.bags[3].handoverId") { value(handover.toString()) }
                jsonPath("$.handovers[*].id") { value(contains(handover.toString())) }
            }
            // A bag's handover shows with it, though it left after the period.
            register(bench, lab, today.minusDays(1), today.minusDays(1)).andExpect { jsonPath("$.bags.length()") { value(1) } }
            mapOf(
                (today to today.minusDays(1)) to "Order",
                (today to today.plusDays(1)) to "Future",
                (today.minusDays(31) to today) to "Size",
            ).forEach { (period, code) ->
                register(bench, lab, period.first, period.second).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("STATUTORY_PERIOD_INVALID") }
                    jsonPath("$.errors[0].code") { value(code) }
                }
            }
            register(labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN), lab, today, today).andExpect { status { isNotFound() } }
        }

        @Test
        @Verifies("REQ-STAT-002")
        fun `staff of one site neither see nor hand over another site's bags`() {
            val lab = labs.tenants.create()
            val branch = labs.addSite(lab, "BRANCH")
            val atBranch = labs.staff(lab, StandardRole.TECHNOLOGIST, site = branch)
            val bag = record(labs.staff(lab, StandardRole.TECHNOLOGIST), lab, "BMW-0001", "yellow").id()

            waiting(atBranch, lab).andExpect { status { isNotFound() } }
            handOver(atBranch, lab, listOf(bag)).andExpect { status { isNotFound() } }
            handOver(atBranch, lab, listOf(bag), site = branch).andExpect { status { isUnprocessableContent() } }
        }

        private fun record(
            staff: RequestPostProcessor,
            lab: TestTenant,
            barcode: String,
            category: String,
            grams: Int = GRAMS,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post(BAGS) {
                val body =
                    mapOf(
                        "siteId" to lab.siteId.value,
                        "barcode" to barcode,
                        "category" to category,
                        "weightGrams" to grams,
                        "pretreatment" to "autoclave",
                    )
                send(staff, body, key)
            }

        private fun handOver(
            staff: RequestPostProcessor,
            lab: TestTenant,
            bags: List<UUID>,
            changes: Map<String, Any> = emptyMap(),
            site: SiteId = lab.siteId,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("/api/v1/statutory/waste-handovers") {
                val body =
                    mapOf(
                        "siteId" to site.value,
                        "bagIds" to bags,
                        "facility" to "Fixture Treatment Facility",
                        "vehicleNumber" to "hr55ab1234",
                        "collectorName" to "Fixture Driver",
                    )
                send(staff, body + changes, key)
            }

        private fun strikeOut(
            staff: RequestPostProcessor,
            bag: UUID,
            version: Int = 1,
            reason: String = REASON,
        ): ResultActionsDsl =
            mvc.post("$BAGS/$bag/strike-out") {
                send(staff, mapOf("reason" to reason))
                header("If-Match", "\"$version\"")
            }

        private fun waiting(
            staff: RequestPostProcessor,
            lab: TestTenant,
        ): ResultActionsDsl = mvc.get("$BAGS?siteId=${lab.siteId.value}") { with(staff) }

        private fun waitingIds(
            staff: RequestPostProcessor,
            lab: TestTenant,
        ): List<UUID> =
            JsonPath.read<List<String>>(waiting(staff, lab).andReturn().response.contentAsString, "$.items[*].id").map(UUID::fromString)

        private fun register(
            staff: RequestPostProcessor,
            lab: TestTenant,
            from: LocalDate,
            until: LocalDate,
        ): ResultActionsDsl =
            mvc.get("/api/v1/statutory/waste-register?siteId=${lab.siteId.value}&from=$from&until=$until") { with(staff) }

        private fun MockHttpServletRequestDsl.send(
            staff: RequestPostProcessor,
            body: Any,
            key: UUID = UUID.randomUUID(),
        ) {
            with(staff)
            with(csrfToken())
            header("Idempotency-Key", key)
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val BAGS = "/api/v1/statutory/waste-bags"
            const val REASON = "Weighed with its bin"
            const val GRAMS = 2350
        }
    }
