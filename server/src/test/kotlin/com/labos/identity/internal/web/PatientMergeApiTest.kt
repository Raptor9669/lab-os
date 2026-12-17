package com.labos.identity.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.identity.events.PatientsMerged
import com.labos.identity.events.PatientsUnmerged
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.PricedLab
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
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
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Duplicate records merged into the one kept, and undone exactly (ADR-059). */
@IntegrationTest
@RecordApplicationEvents
internal class PatientMergeApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-IDEN-012")
        fun `the lab admin merges a duplicate into the record kept, which then has its visits, and undoes it exactly`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val kept = labs.patient(desk)
            val duplicate = labs.patient(desk)
            val theirs = labs.visit(desk, duplicate, lab.tenant.siteId, lab.cbc)
            val ours = labs.visit(desk, kept, lab.tenant.siteId, lab.abo)
            val duplicateNumber = number(desk, duplicate)

            val merge =
                merge(admin, kept, duplicate, "  Same mobile and birth year, confirmed with her  ").andExpect {
                    status { isCreated() }
                    jsonPath("$.kept.patientId") { value(kept.toString()) }
                    jsonPath("$.merged.patientId") { value(duplicate.toString()) }
                    jsonPath("$.merged.patientNumber") { value(duplicateNumber) }
                    jsonPath("$.reason") { value("Same mobile and birth year, confirmed with her") }
                    jsonPath("$.mergedByName") { exists() }
                    jsonPath("$.undoneAt") { doesNotExist() }
                }.id()

            mvc.get("$PATIENTS/$duplicate") { with(desk) }.andExpect {
                status { isOk() }
                jsonPath("$.mergedInto.mergeId") { value(merge.toString()) }
                jsonPath("$.mergedInto.patientId") { value(kept.toString()) }
                jsonPath("$.mergedInto.patientNumber") { value(number(desk, kept)) }
            }
            mvc.get("$PATIENTS/$kept") { with(desk) }.andExpect { jsonPath("$.mergedInto") { doesNotExist() } }
            mvc.get("$PATIENTS/$kept/merges") { with(desk) }.andExpect {
                jsonPath("$.items[*].id") { value(contains(merge.toString())) }
            }
            mvc.get("$VISITS?patientId=$kept") { with(desk) }.andExpect {
                jsonPath("$.items[*].id") { value(contains(ours.toString(), theirs.toString())) }
            }
            search(desk, "Test Patient").andExpect { jsonPath("$.items[*].id") { value(contains(kept.toString())) } }
            search(desk, duplicateNumber).andExpect {
                jsonPath("$.items[0].id") { value(duplicate.toString()) }
                jsonPath("$.items[0].mergedIntoNumber") { value(number(desk, kept)) }
            }
            makeVisit(desk, duplicate, lab).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("ORDERS_VISIT_INVALID") }
                jsonPath("$.errors[0].field") { value("patientId") }
                jsonPath("$.errors[0].code") { value("Merged") }
            }
            labs.audited(lab.tenant, "identity.patient").last() shouldBe "identity.patient.merged"
            events.stream(PatientsMerged::class.java).toList() shouldHaveSize 1
        }

        @Test
        @Verifies("REQ-IDEN-012")
        fun `an undone merge leaves each record its own again, with its own visits`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val kept = labs.patient(desk)
            val duplicate = labs.patient(desk)
            val theirs = labs.visit(desk, duplicate, lab.tenant.siteId, lab.cbc)
            val ours = labs.visit(desk, kept, lab.tenant.siteId, lab.abo)
            val merge = labs.merge(admin, kept, duplicate)

            undo(admin, merge, "Different people: the mother and her daughter").andExpect {
                status { isOk() }
                jsonPath("$.undoneAt") { exists() }
                jsonPath("$.undoneByName") { exists() }
                jsonPath("$.undoReason") { value("Different people: the mother and her daughter") }
            }
            mvc.get("$PATIENTS/$duplicate") { with(desk) }.andExpect { jsonPath("$.mergedInto") { doesNotExist() } }
            mvc.get("$VISITS?patientId=$kept") { with(desk) }.andExpect { jsonPath("$.items[*].id") { value(contains(ours.toString())) } }
            mvc.get("$VISITS?patientId=$duplicate") {
                with(desk)
            }.andExpect { jsonPath("$.items[*].id") { value(contains(theirs.toString())) } }
            search(desk, "Test Patient").andExpect { jsonPath("$.items.length()") { value(2) } }
            makeVisit(desk, duplicate, lab).andExpect { status { isCreated() } }
            mvc.get("$PATIENTS/$kept/merges") { with(desk) }.andExpect { jsonPath("$.items[0].undoneAt") { exists() } }
            undo(admin, merge, "Again").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("IDENTITY_MERGE_UNDONE") }
            }

            labs.audited(lab.tenant, "identity.patient") shouldContainExactly
                listOf("identity.patient.registered", "identity.patient.registered", "identity.patient.merged", "identity.patient.unmerged")
            events.stream(PatientsUnmerged::class.java).toList() shouldHaveSize 1
        }

        @Test
        @Verifies("REQ-IDEN-012")
        fun `a merge is refused into itself, of a record already merged or with merges of its own, and without a reason`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(lab.tenant, StandardRole.LAB_ADMIN)
            val first = labs.patient(desk)
            val second = labs.patient(desk)
            val third = labs.patient(desk)

            merge(admin, first, first).andExpect { refused("mergedPatientId", "Same") }
            merge(admin, first, UUID.randomUUID()).andExpect { refused("mergedPatientId", "Unknown") }
            merge(admin, first, second, "  ").andExpect { refused("reason", "Required") }
            merge(admin, first, second, "x".repeat(501)).andExpect { refused("reason", "Size") }
            labs.merge(admin, first, second)
            merge(admin, third, second).andExpect { refused("mergedPatientId", "Merged") }
            merge(admin, second, third).andExpect { refused("keptPatientId", "Merged") }
            merge(admin, third, first).andExpect { refused("mergedPatientId", "HasMerges") }

            val other = labs.withPricedTests()
            val stranger = labs.patient(labs.staff(other.tenant, StandardRole.FRONT_DESK))
            merge(admin, third, stranger).andExpect { refused("mergedPatientId", "Unknown") }
            merge(desk, third, first).andExpect {
                status { isForbidden() }
                jsonPath("$.code") { value("PLATFORM_PERMISSION_DENIED") }
            }
            labs.audited(lab.tenant, "identity.patient").filter { it == "identity.patient.merged" } shouldHaveSize 1
        }

        private fun merge(
            staff: RequestPostProcessor,
            kept: UUID,
            merged: UUID,
            reason: String = "Same mobile and birth year",
        ): ResultActionsDsl =
            mvc.post(MERGES) {
                sendJson(staff, mapOf("keptPatientId" to kept, "mergedPatientId" to merged, "reason" to reason))
            }

        private fun undo(
            staff: RequestPostProcessor,
            merge: UUID,
            reason: String,
        ): ResultActionsDsl = mvc.post("$MERGES/$merge/undo") { sendJson(staff, mapOf("reason" to reason)) }

        private fun search(
            staff: RequestPostProcessor,
            query: String,
        ): ResultActionsDsl = mvc.post("/api/v1/identity/patient-searches") { sendJson(staff, mapOf("query" to query)) }

        private fun makeVisit(
            desk: RequestPostProcessor,
            patient: UUID,
            lab: PricedLab,
        ): ResultActionsDsl =
            mvc.post(VISITS) {
                sendJson(
                    desk,
                    mapOf(
                        "siteId" to lab.tenant.siteId.value,
                        "patientId" to patient,
                        "priority" to "routine",
                        "testIds" to listOf(lab.cbc),
                    ),
                )
            }

        private fun number(
            staff: RequestPostProcessor,
            patient: UUID,
        ): String = JsonPath.read(mvc.get("$PATIENTS/$patient") { with(staff) }.andReturn().response.contentAsString, "$.patientNumber")

        private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.sendJson(
            staff: RequestPostProcessor,
            body: Map<String, Any?>,
        ) {
            with(staff)
            with(csrfToken())
            header("Idempotency-Key", UUID.randomUUID())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }

        private fun MockMvcResultMatchersDsl.refused(
            field: String,
            code: String,
        ) {
            status { isBadRequest() }
            jsonPath("$.code") { value("IDENTITY_MERGE_INVALID") }
            jsonPath("$.errors[0].field") { value(field) }
            jsonPath("$.errors[0].code") { value(code) }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val PATIENTS = "/api/v1/identity/patients"
            const val MERGES = "/api/v1/identity/patient-merges"
            const val VISITS = "/api/v1/orders/visits"
        }
    }
