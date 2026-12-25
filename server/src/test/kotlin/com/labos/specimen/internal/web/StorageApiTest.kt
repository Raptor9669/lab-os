package com.labos.specimen.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.TestReports
import com.labos.test.TestResults
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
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
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.sql.SQLException
import java.util.UUID

/** Each site's racks, the samples stored in them, how long they are kept, and their disposal (ADR-064). */
@IntegrationTest
internal class StorageApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val results: TestResults,
        private val reports: TestReports,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-SPEC-009")
        fun `the lab admin adds a site's racks, each name once among those in use, and retires an empty one`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val site = lab.tenant.siteId.value

            addRack(admin, site, name = " ", rows = 27, columns = 0).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("SPECIMEN_RACK_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("name", "rows", "columns")) }
            }
            addRack(admin, UUID.randomUUID()).andExpect { jsonPath("$.errors[*].field") { value(contains("siteId")) } }
            addRack(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), site).andExpect { status { isForbidden() } }
            val rack =
                addRack(admin, site, name = " Fridge 1 ").andExpect {
                    status { isCreated() }
                    jsonPath("$.name") { value("Fridge 1") }
                    jsonPath("$.rows") { value(2) }
                    jsonPath("$.columns") { value(3) }
                    jsonPath("$.temperature") { value("fridge") }
                    jsonPath("$.occupied") { value(0) }
                    jsonPath("$.siteName") { exists() }
                }.id()
            addRack(admin, site, name = "fridge 1").andExpect { jsonPath("$.errors[0].code") { value("Taken") } }
            mvc.get(RACKS) { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) }.andExpect {
                jsonPath("$.items[*].name") { value(contains("Fridge 1")) }
            }

            retire(admin, rack).andExpect { jsonPath("$.retiredAt") { exists() } }
            retire(admin, rack).andExpect { status { isOk() } }
            mvc.get(RACKS) { with(admin) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            addRack(admin, site, name = "Fridge 1").andExpect { status { isCreated() } }
            val full = addRack(admin, site, name = "Room rack").id()
            store(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), accepted(lab), full).andExpect { status { isOk() } }
            retire(admin, full).andExpect { refused("SPECIMEN_RACK_NOT_EMPTY") }
            labs.audited(lab.tenant, "specimen.rack") shouldContainExactly
                listOf("specimen.rack.added", "specimen.rack.retired", "specimen.rack.added", "specimen.rack.added")
        }

        @Test
        @Verifies("REQ-SPEC-010")
        fun `the bench stores accepted samples at free positions of their site's racks, where staff find them`() {
            val lab = labs.withPricedTests()
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val rack = addRack(admin, lab.tenant.siteId.value).id()
            val first = accepted(lab)
            val second = accepted(lab)

            store(bench, labelled(lab), rack).andExpect { refused("SPECIMEN_NOT_ACCEPTED") }
            store(labs.staff(lab.tenant, StandardRole.FRONT_DESK), first, rack).andExpect { status { isForbidden() } }
            store(bench, first, UUID.randomUUID()).andExpect { storageRefused("rackId", "Unknown") }
            store(bench, first, rack, "Z9").andExpect { storageRefused("position", "OutOfRack") }
            store(bench, first, rack, "9Z").andExpect { storageRefused("position", "Format") }
            store(bench, first, rack).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("stored") }
                jsonPath("$.storage.rack.name") { value("Fridge 1") }
                jsonPath("$.storage.position") { value("A1") }
                jsonPath("$.storage.by") { exists() }
                jsonPath("$.accepted") { exists() }
            }
            store(bench, second, rack, "a1").andExpect { refused("SPECIMEN_POSITION_TAKEN") }
            store(bench, second, rack).andExpect { jsonPath("$.storage.position") { value("A2") } }
            store(bench, first, rack, "B3").andExpect { jsonPath("$.storage.position") { value("B3") } }
            store(bench, first, rack, "B3").andExpect { jsonPath("$.storage.position") { value("B3") } }
            mvc.put("$SPECIMENS/$first/acceptance") {
                with(bench)
                with(csrfToken())
            }.andExpect { jsonPath("$.status") { value("stored") } }

            mvc.get("$RACKS/$rack") { with(labs.staff(lab.tenant, StandardRole.FRONT_DESK)) }.andExpect {
                status { isOk() }
                jsonPath("$.rack.occupied") { value(2) }
                jsonPath("$.placements[*].position") { value(contains("A2", "B3")) }
                jsonPath("$.placements[1].specimenId") { value(first.toString()) }
                jsonPath("$.placements[1].tube") { value("edta") }
            }
            val one = addRack(admin, lab.tenant.siteId.value, name = "Single", rows = 1, columns = 1).id()
            store(bench, accepted(lab), one).andExpect { status { isOk() } }
            store(bench, accepted(lab), one).andExpect { refused("SPECIMEN_RACK_FULL") }
            val elsewhere = addRack(admin, labs.addSite(lab.tenant, "KOTH").value, name = "Kothrud rack").id()
            store(bench, second, elsewhere).andExpect { refused("SPECIMEN_RACK_ELSEWHERE") }
            labs.audited(lab.tenant, "specimen.sample").filter { it.startsWith("specimen.sample.stored") || it.endsWith("moved") } shouldBe
                listOf("specimen.sample.stored", "specimen.sample.stored", "specimen.sample.moved", "specimen.sample.stored")

            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner(
                    "update specimen.storage set position = 'A2' where specimen_id = '$first'",
                )
            }.sqlState shouldBe UNIQUE_VIOLATION
        }

        @Test
        @Verifies("REQ-SPEC-011")
        fun `samples kept their tube type's days are due, and disposed of by waste category, freeing their positions`() {
            val signing = reports.lab()
            val lab = PricedLab(signing.tenant, signing.cbc, signing.abo)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val rack = addRack(admin, lab.tenant.siteId.value).id()
            val stored = accepted(lab)
            val storedSampleId = stored(bench, stored, rack)

            refusesWrongRetention(admin, bench)
            retention(admin, listOf(mapOf("tube" to "edta", "days" to 2), mapOf("tube" to "serum", "days" to null))).andExpect {
                status { isOk() }
                jsonPath("$.items.length()") { value(8) }
                jsonPath("$.items[?(@.tube == 'edta')].days") { value(contains(2)) }
            }
            due(bench).andExpect { jsonPath("$.items.length()") { value(0) } }
            TestDatabase.executeAsOwner(
                "update specimen.storage set stored_at = stored_at - interval '3 days' where specimen_id = '$stored'",
            )
            due(bench).andExpect { jsonPath("$.items[*].id") { value(contains(stored.toString())) } }

            refusesUndisposable(lab, bench, stored)
            val rejected = rejected(lab)
            // A sample with a test still to validate is kept; a rejected one has none.
            val count = results.await(bench, storedSampleId, count = 1).getValue("CBC")
            dispose(bench, listOf(rejected, stored), "yellow").andExpect {
                refused("SPECIMEN_TESTS_PENDING")
                named("specimenIds[1]", "test-unfinished")
            }
            results.enter(bench, count, "HB", version = 1, value = "13.0").andExpect { status { isOk() } }
            results.enter(bench, count, "TLC", version = 2, value = "7.50").andExpect { status { isOk() } }
            results.validate(bench, count, version = 3).andExpect { status { isOk() } }
            // Its values are in, but a signatory may still ask for a repeat until the report is signed.
            val report = reports.awaitReady(signing)
            dispose(bench, listOf(stored, rejected), "yellow").andExpect {
                refused("SPECIMEN_REPORT_UNSIGNED")
                named("specimenIds[0]", "report-unsigned")
            }
            due(bench).andExpect { jsonPath("$.items[0].keptFor") { value("report-unsigned") } }
            reports.sign(signing, report.id)
            due(bench).andExpect {
                jsonPath("$.items[0].keptFor") { doesNotExist() }
                jsonPath("$.more") { value(false) }
            }
            val key = UUID.randomUUID()
            dispose(bench, listOf(stored, rejected), "yellow", key).andExpect {
                status { isCreated() }
                jsonPath("$.items[*].status") { value(contains("disposed", "disposed")) }
                jsonPath("$.items[0].disposal.category") { value("yellow") }
                jsonPath("$.items[0].storage") { doesNotExist() }
            }
            dispose(bench, listOf(stored, rejected), "yellow", key).andExpect { status { isCreated() } }
            dispose(bench, listOf(stored), "red").andExpect { jsonPath("$.items[0].disposal.category") { value("yellow") } }
            due(bench).andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$RACKS/$rack") { with(bench) }.andExpect { jsonPath("$.rack.occupied") { value(0) } }
            store(bench, stored, rack).andExpect { refused("SPECIMEN_DISPOSED") }
            labs.audited(lab.tenant, "specimen.sample").filter { it.endsWith("disposed") } shouldBe
                listOf("specimen.sample.disposed", "specimen.sample.disposed")
            shouldThrow<SQLException> {
                TestDatabase.executeAsOwner("update specimen.storage set freed_at = null where specimen_id = '$stored'")
            }.sqlState shouldBe CHECK_VIOLATION
        }

        @Test
        @Verifies("REQ-SPEC-016")
        fun `a stored sample whose test is still at the bench is rejected, and keeps its position until disposed of`() {
            val lab = labs.withPricedTests()
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val rack = addRack(labs.staff(lab.tenant, StandardRole.LAB_ADMIN), lab.tenant.siteId.value).id()
            val sample = accepted(lab)
            store(bench, sample, rack).andExpect { status { isOk() } }

            send(bench, "$SPECIMENS/$sample/rejection", mapOf("reason" to "clotted")).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("rejected") }
                jsonPath("$.storage.position") { value("A1") }
                jsonPath("$.rejection.recollection.status") { value("open") }
            }
            dispose(bench, listOf(sample), "yellow").andExpect { status { isCreated() } }
            mvc.get("$RACKS/$rack") { with(bench) }.andExpect { jsonPath("$.rack.occupied") { value(0) } }
            send(bench, "$SPECIMENS/$sample/rejection", mapOf("reason" to "clotted")).andExpect { status { isOk() } }
        }

        private fun labelled(lab: PricedLab): UUID {
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)
            val made =
                mvc
                    .post(SPECIMENS) {
                        with(desk)
                        with(csrfToken())
                        header("Idempotency-Key", UUID.randomUUID())
                        contentType = MediaType.APPLICATION_JSON
                        content = json.writeValueAsString(mapOf("visitId" to visit))
                    }.andExpect { status { isCreated() } }
                    .andReturn()
                    .response.contentAsString
            return UUID.fromString(JsonPath.read<List<String>>(made, "$.items[*].id").single())
        }

        /** A new sample, collected and received, ready to accept or reject. */
        private fun received(lab: PricedLab): UUID {
            val sample = labelled(lab)
            step(labs.staff(lab.tenant, StandardRole.FRONT_DESK), sample, "collection")
            step(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), sample, "receipt")
            return sample
        }

        private fun accepted(lab: PricedLab): UUID =
            received(lab).also {
                step(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), it, "acceptance")
            }

        private fun rejected(lab: PricedLab): UUID =
            received(lab).also {
                send(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), "$SPECIMENS/$it/rejection", mapOf("reason" to "clotted"))
                    .andExpect { status { isOk() } }
            }

        private fun step(
            staff: RequestPostProcessor,
            sample: UUID,
            step: String,
        ) {
            mvc
                .put("$SPECIMENS/$sample/$step") {
                    with(staff)
                    with(csrfToken())
                }.andExpect { status { isOk() } }
        }

        private fun addRack(
            admin: RequestPostProcessor,
            site: UUID,
            name: String = "Fridge 1",
            rows: Int = 2,
            columns: Int = 3,
        ): ResultActionsDsl =
            mvc.post(RACKS) {
                with(admin)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf("siteId" to site, "name" to name, "rows" to rows, "columns" to columns, "temperature" to "fridge"),
                    )
            }

        private fun retire(
            admin: RequestPostProcessor,
            rack: UUID,
        ): ResultActionsDsl =
            mvc.put("$RACKS/$rack/retirement") {
                with(admin)
                with(csrfToken())
            }

        private fun store(
            bench: RequestPostProcessor,
            sample: UUID,
            rack: UUID,
            position: String? = null,
        ): ResultActionsDsl = send(bench, "$SPECIMENS/$sample/storage", mapOf("rackId" to rack, "position" to position))

        private fun refusesWrongRetention(
            admin: RequestPostProcessor,
            bench: RequestPostProcessor,
        ) {
            retention(admin, listOf(mapOf("tube" to "edta", "days" to 0))).andExpect { retentionRefused("items[0].days", "Range") }
            retention(admin, listOf(mapOf("tube" to "edta", "days" to 2), mapOf("tube" to "edta", "days" to 3))).andExpect {
                retentionRefused("items[1].tube", "Duplicate")
            }
            retention(bench, listOf(mapOf("tube" to "edta", "days" to 2))).andExpect { status { isForbidden() } }
        }

        private fun retention(
            staff: RequestPostProcessor,
            items: List<Map<String, Any?>>,
        ): ResultActionsDsl = send(staff, "/api/v1/specimen/retention", mapOf("items" to items))

        private fun due(staff: RequestPostProcessor): ResultActionsDsl = mvc.get("/api/v1/specimen/disposals-due") { with(staff) }

        /** Stores [sample] in [rack], and gives its sample ID. */
        private fun stored(
            bench: RequestPostProcessor,
            sample: UUID,
            rack: UUID,
        ): String =
            JsonPath.read(store(bench, sample, rack).andExpect { status { isOk() } }.andReturn().response.contentAsString, "$.sampleId")

        /** Neither a sample still at the desk nor another lab's can go with [stored], which stays. */
        private fun refusesUndisposable(
            lab: PricedLab,
            bench: RequestPostProcessor,
            stored: UUID,
        ) {
            dispose(bench, listOf(stored, labelled(lab)), "red").andExpect {
                refused("SPECIMEN_NOT_DISPOSABLE")
                named("specimenIds[1]", "not-disposable")
            }
            dispose(bench, listOf(stored, UUID.randomUUID()), "red").andExpect { status { isNotFound() } }
        }

        private fun dispose(
            bench: RequestPostProcessor,
            samples: List<UUID>,
            category: String,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl =
            mvc.post("/api/v1/specimen/disposals") {
                with(bench)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("specimenIds" to samples, "category" to category))
            }

        private fun send(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, Any?>,
        ): ResultActionsDsl =
            mvc.put(path) {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body.filterValues { it != null })
            }

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        /** The one item of the request the problem is about, and why. */
        private fun MockMvcResultMatchersDsl.named(
            item: String,
            reason: String,
        ) {
            jsonPath("$.errors[*].field") { value(contains(item)) }
            jsonPath("$.errors[*].code") { value(contains(reason)) }
        }

        private fun MockMvcResultMatchersDsl.storageRefused(
            field: String,
            code: String,
        ) = invalid("SPECIMEN_STORAGE_INVALID", field, code)

        private fun MockMvcResultMatchersDsl.retentionRefused(
            field: String,
            code: String,
        ) = invalid("SPECIMEN_RETENTION_INVALID", field, code)

        private fun MockMvcResultMatchersDsl.invalid(
            problem: String,
            field: String,
            code: String,
        ) {
            status { isBadRequest() }
            jsonPath("$.code") { value(problem) }
            jsonPath("$.errors[0].field") { value(field) }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val SPECIMENS = "/api/v1/specimen/specimens"
            const val RACKS = "/api/v1/specimen/racks"
            const val UNIQUE_VIOLATION = "23505"
            const val CHECK_VIOLATION = "23514"
        }
    }
