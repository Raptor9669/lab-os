package com.labos.specimen.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.IST
import com.labos.platform.StandardRole
import com.labos.platform.TenantEvent
import com.labos.specimen.events.SpecimenRejected
import com.labos.specimen.internal.domain.SampleId
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.hamcrest.Matchers.contains
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MockMvcResultMatchersDsl
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.sql.SQLException
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

/** Rejected samples, their recollection task and the rejection rate (ADR-063). */
@IntegrationTest
@RecordApplicationEvents
internal class RejectionApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-SPEC-006")
        fun `the bench rejects a received sample for a coded reason, and it is never accepted after`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)
            val sample = labelled(desk, visit)

            reject(bench, sample, "haemolysed").andExpect { refused("SPECIMEN_NOT_RECEIVED") }
            step(desk, sample, "collection")
            step(bench, sample, "receipt")
            reject(desk, sample, "haemolysed").andExpect { status { isForbidden() } }
            reject(bench, sample, "haemolysed", note = "   ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("SPECIMEN_REJECTION_INVALID") }
                jsonPath("$.errors[*].field") { value(contains("note")) }
            }
            reject(bench, sample, "unknown").andExpect { status { isBadRequest() } }
            reject(bench, sample, "haemolysed", note = " Pink serum after spinning ").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("rejected") }
                jsonPath("$.rejection.reason") { value("haemolysed") }
                jsonPath("$.rejection.note") { value("Pink serum after spinning") }
                jsonPath("$.rejection.by") { exists() }
                jsonPath("$.rejection.recollection.status") { value("open") }
                jsonPath("$.rejection.recollection.sample") { doesNotExist() }
            }
            reject(bench, sample, "clotted").andExpect { jsonPath("$.rejection.reason") { value("haemolysed") } }
            step(bench, sample, "acceptance").andExpect { refused("SPECIMEN_REJECTED") }
            step(bench, sample, "receipt").andExpect { jsonPath("$.status") { value("rejected") } }
            mvc.get("/api/v1/orders/visits/$visit") {
                with(desk)
            }.andExpect { jsonPath("$.items[*].status") { value(contains("ordered")) } }

            labs.audited(lab.tenant, "specimen.sample").filter { it == "specimen.sample.rejected" } shouldContainExactly
                listOf("specimen.sample.rejected")
            val ofLab = { event: TenantEvent -> event.tenantId == lab.tenant.tenantId }
            val rejected = events.stream(SpecimenRejected::class.java).filter(ofLab).toList().single()
            rejected.specimenId.value shouldBe sample
            rejected.visitId.value shouldBe visit
            rejected.reason shouldBe "haemolysed"
        }

        @Test
        @Verifies("REQ-SPEC-023")
        fun `a sample lost on its way is rejected as that without a receipt, and recollected`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)
            val sample = labelled(desk, visit)

            // One never collected isn't lost: there is nothing to recollect.
            reject(bench, sample, "lost").andExpect { refused("SPECIMEN_NOT_RECEIVED") }
            step(desk, sample, "collection")
            reject(bench, sample, "leaked").andExpect { refused("SPECIMEN_NOT_RECEIVED") }
            reject(bench, sample, "lost", note = "Dropped at the counter").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("rejected") }
                jsonPath("$.received") { doesNotExist() }
                jsonPath("$.rejection.reason") { value("lost") }
                jsonPath("$.rejection.recollection.status") { value("open") }
            }
            recollect(desk, sample).andExpect {
                status { isOk() }
                jsonPath("$.status") { value("labelled") }
                jsonPath("$.tests[*].code") { value(contains("CBC")) }
            }
        }

        @Test
        @Verifies("REQ-SPEC-007")
        fun `the desk recollects a rejected sample under a new sample ID, which goes through its steps`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, lab.abo)
            val sample = rejected(lab, visit, "clotted")
            mvc.get(RECOLLECTIONS) { with(desk) }.andExpect { jsonPath("$.items[*].id") { value(contains(sample.toString())) } }

            recollect(bench, sample).andExpect { status { isForbidden() } }
            recollect(desk, UUID.randomUUID()).andExpect { status { isNotFound() } }
            val again =
                recollect(desk, sample)
                    .andExpect {
                        status { isOk() }
                        jsonPath("$.sampleId") { value(SampleId.of(2).value) }
                        jsonPath("$.status") { value("labelled") }
                        jsonPath("$.tube") { value("edta") }
                        jsonPath("$.tests[*].code") { value(contains("CBC", "ABO")) }
                        jsonPath("$.recollectionOf.specimenId") { value(sample.toString()) }
                        jsonPath("$.recollectionOf.sampleId") { value(SampleId.of(1).value) }
                    }.id()
            recollect(desk, sample).andExpect { jsonPath("$.id") { value(again.toString()) } }
            close(desk, sample, "Patient won't come back").andExpect { refused("SPECIMEN_RECOLLECTION_CLOSED") }
            mvc.get(RECOLLECTIONS) { with(desk) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            mvc.get("$SPECIMENS?visitId=$visit") { with(desk) }.andExpect {
                jsonPath("$.items[*].status") { value(contains("rejected", "labelled")) }
                jsonPath("$.items[0].rejection.recollection.status") { value("recollected") }
                jsonPath("$.items[0].rejection.recollection.sample.sampleId") { value(SampleId.of(2).value) }
                jsonPath("$.items[0].rejection.recollection.by") { exists() }
            }

            step(desk, again, "collection")
            step(bench, again, "receipt")
            step(bench, again, "acceptance").andExpect { jsonPath("$.status") { value("accepted") } }
            mvc.get("/api/v1/orders/visits/$visit") { with(desk) }.andExpect {
                jsonPath("$.items[*].status") { value(contains("in_process", "in_process")) }
            }
            labs.audited(lab.tenant, "specimen.recollection") shouldContainExactly listOf("specimen.recollection.made")
        }

        @Test
        @Verifies("REQ-SPEC-007")
        fun `a task is closed with a note instead, settled once, and only at the staff member's sites`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)
            val sample = rejected(lab, visit, "insufficient")

            close(desk, sample, " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("SPECIMEN_REJECTION_INVALID") }
                jsonPath("$.errors[0].code") { value("Required") }
            }
            val elsewhere = labs.staff(lab.tenant, StandardRole.FRONT_DESK, site = labs.addSite(lab.tenant, "KOTH"))
            close(elsewhere, sample, "Patient won't come back").andExpect { status { isNotFound() } }
            mvc.get(RECOLLECTIONS) { with(elsewhere) }.andExpect { jsonPath("$.items.length()") { value(0) } }
            close(desk, sample, " Patient won't come back ").andExpect {
                status { isOk() }
                jsonPath("$.rejection.recollection.status") { value("closed") }
                jsonPath("$.rejection.recollection.note") { value("Patient won't come back") }
            }
            close(desk, sample, "Another reason").andExpect {
                jsonPath("$.rejection.recollection.note") { value("Patient won't come back") }
            }
            recollect(desk, sample).andExpect { refused("SPECIMEN_RECOLLECTION_CLOSED") }
            recollect(desk, labelled(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.abo))).andExpect {
                status { isNotFound() }
            }

            listOf(
                "update specimen.rejection set task_status = 'open', closing_note = null, settled_at = null",
                "update specimen.rejection set reason = 'leaked'",
            ).forEach { sql ->
                shouldThrow<SQLException> { TestDatabase.executeAsOwner("$sql where specimen_id = '$sample'") }.sqlState shouldBe
                    CHECK_VIOLATION
            }
            labs.audited(lab.tenant, "specimen.recollection") shouldContainExactly listOf("specimen.recollection.closed")
        }

        @Test
        @Verifies("REQ-SPEC-008")
        fun `the rejection rate counts the samples received in the period, and the rejections among them by reason`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            listOf("clotted", "haemolysed", "clotted").forEach {
                rejected(lab, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc), it)
            }
            val received = labelled(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.abo))
            step(desk, received, "collection")
            step(bench, received, "receipt")
            labelled(desk, labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.abo))
            val today = LocalDate.now(IST)

            summary(bench, today, today).andExpect {
                status { isOk() }
                jsonPath("$.received") { value(4) }
                jsonPath("$.rejected") { value(3) }
                jsonPath("$.reasons[*].reason") { value(contains("clotted", "haemolysed")) }
                jsonPath("$.reasons[*].count") { value(contains(2, 1)) }
            }
            summary(bench, today.minusDays(7), today.minusDays(1)).andExpect { jsonPath("$.received") { value(0) } }
            summary(bench, today, today.minusDays(1)).andExpect { periodRefused("BeforeFrom") }
            summary(bench, today.minusDays(366), today).andExpect { periodRefused("TooLong") }
            val elsewhere = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST, site = labs.addSite(lab.tenant, "KOTH"))
            summary(elsewhere, today, today).andExpect { jsonPath("$.received") { value(0) } }
            summary(labs.staff(lab.tenant, StandardRole.ACCOUNTS), today, today).andExpect { status { isForbidden() } }
        }

        /** A new sample of [visit], received and then rejected for [reason]. */
        @Test
        @Verifies("REQ-SPEC-003", "REQ-ORDR-015")
        fun `a tube whose test was cancelled is accepted for the others, and one with none left is accepted and disposed of`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, lab.abo)
            val sample = labelled(desk, visit)
            step(desk, sample, "collection").andExpect { status { isOk() } }
            labs.cancelTests(desk, visit, "ABO")
            step(bench, sample, "receipt").andExpect { status { isOk() } }
            step(bench, sample, "acceptance").andExpect { status { isOk() } }
            labs.itemStatuses(desk, visit) shouldBe listOf("in_process", "cancelled")

            val called = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)
            val dead = labelled(desk, called)
            step(desk, dead, "collection").andExpect { status { isOk() } }
            step(bench, dead, "receipt").andExpect { status { isOk() } }
            labs.cancelTests(desk, called, "CBC")
            step(bench, dead, "acceptance").andExpect { status { isOk() } }
            mvc
                .post("/api/v1/specimen/disposals") {
                    with(bench)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(mapOf("specimenIds" to listOf(dead), "category" to "red"))
                }.andExpect { status { is2xxSuccessful() } }
        }

        @Test
        @Verifies("REQ-SPEC-007", "REQ-ORDR-015")
        fun `a recollection takes only the tests still to be done, and closes by itself once none are`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val visit = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc, lab.abo)
            val first = rejected(lab, visit, "clotted")
            labs.cancelTests(desk, visit, "ABO")
            val second = recollect(desk, first).andExpect { status { isOk() } }.andReturn().response.contentAsString
            JsonPath.read<List<String>>(second, "$.tests[*].code") shouldBe listOf("CBC")

            val called = labs.visit(desk, labs.patient(desk), lab.tenant.siteId, lab.cbc)
            val dead = rejected(lab, called, "clotted")
            labs.cancelTests(desk, called, "CBC")
            await().atMost(WAIT).until { labs.audited(lab.tenant, "specimen.recollection").contains("specimen.recollection.closed") }
            recollect(desk, dead).andExpect { refused("SPECIMEN_RECOLLECTION_CLOSED") }
        }

        private fun rejected(
            lab: PricedLab,
            visit: UUID,
            reason: String,
        ): UUID {
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val bench = labs.staff(lab.tenant, StandardRole.TECHNOLOGIST)
            val sample = labelled(desk, visit)
            step(desk, sample, "collection")
            step(bench, sample, "receipt")
            reject(bench, sample, reason).andExpect { status { isOk() } }
            return sample
        }

        private fun labelled(
            desk: RequestPostProcessor,
            visit: UUID,
        ): UUID {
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

        private fun step(
            staff: RequestPostProcessor,
            sample: UUID,
            step: String,
        ): ResultActionsDsl =
            mvc.put("$SPECIMENS/$sample/$step") {
                with(staff)
                with(csrfToken())
            }

        private fun reject(
            staff: RequestPostProcessor,
            sample: UUID,
            reason: String,
            note: String? = null,
        ): ResultActionsDsl = send(staff, "$SPECIMENS/$sample/rejection", mapOf("reason" to reason, "note" to note))

        private fun recollect(
            staff: RequestPostProcessor,
            sample: UUID,
        ): ResultActionsDsl = step(staff, sample, "recollection")

        private fun close(
            staff: RequestPostProcessor,
            sample: UUID,
            note: String,
        ): ResultActionsDsl = send(staff, "$SPECIMENS/$sample/recollection-closure", mapOf("note" to note))

        private fun send(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, String?>,
        ): ResultActionsDsl =
            mvc.put(path) {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body.filterValues { it != null })
            }

        private fun summary(
            staff: RequestPostProcessor,
            from: LocalDate,
            until: LocalDate,
        ): ResultActionsDsl =
            mvc.get("/api/v1/specimen/rejection-summary") {
                with(staff)
                param("from", from.toString())
                param("until", until.toString())
            }

        private fun MockMvcResultMatchersDsl.refused(code: String) {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value(code) }
        }

        private fun MockMvcResultMatchersDsl.periodRefused(code: String) {
            status { isBadRequest() }
            jsonPath("$.code") { value("SPECIMEN_PERIOD_INVALID") }
            jsonPath("$.errors[0].field") { value("until") }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val SPECIMENS = "/api/v1/specimen/specimens"
            const val RECOLLECTIONS = "/api/v1/specimen/recollections"
            const val CHECK_VIOLATION = "23514"
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
