package com.labos.identity.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.identity.events.PatientCorrected
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Correcting a record taken down wrong, and the merge that waits for it (ADR-103). Invented patients. */
@IntegrationTest
@RecordApplicationEvents
internal class PatientCorrectionApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-IDEN-014")
        fun `the desk corrects a name, sex or birth date with a reason, once, and the record is found by either name`() {
            val tenant = labs.withPricedTests().tenant
            val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val before = mvc.get("$PATIENTS/$patient") { with(desk) }.andReturn().response.contentAsString

            correct(labs.staff(tenant, StandardRole.TECHNOLOGIST), patient, NAMED).andExpect { status { isForbidden() } }
            correct(desk, patient, NAMED + ("reason" to " ")).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("IDENTITY_CORRECTION_INVALID") }
                jsonPath("$.errors[0].field") { value("reason") }
                jsonPath("$.errors[0].code") { value("Required") }
            }
            correct(desk, patient, NAMED + ("fullName" to "1234")).andExpect { jsonPath("$.code") { value("IDENTITY_NAME_INVALID") } }
            correct(desk, UUID.randomUUID(), NAMED).andExpect { status { isNotFound() } }

            // A name alone: the birth date, which only the patient's year gave, stays as it was.
            correct(desk, patient, NAMED).andExpect {
                status { isOk() }
                jsonPath("$.fullName") { value("Renamed Person") }
                jsonPath("$.sex") { value("female") }
                jsonPath("$.birthDate.date") { value(JsonPath.read<String>(before, "$.birthDate.date")) }
                jsonPath("$.birthDate.precision") { value("year") }
                jsonPath("$.version") { value(2) }
            }
            search(desk, "Renamed").andExpect { jsonPath("$.items[0].id") { value(patient.toString()) } }
            // Old paperwork carries the earlier name: the record is still found by it, and shows the corrected one.
            search(desk, "Test").andExpect { jsonPath("$.items[0].fullName") { value("Renamed Person") } }
            // Saying what the record already says changes nothing.
            correct(desk, patient, NAMED).andExpect { jsonPath("$.version") { value(2) } }

            correct(desk, patient, NAMED + mapOf("sex" to "male", "birth" to mapOf("dateOfBirth" to "1984-03-09"))).andExpect {
                status { isOk() }
                jsonPath("$.sex") { value("male") }
                jsonPath("$.birthDate.date") { value("1984-03-09") }
                jsonPath("$.birthDate.precision") { value("exact") }
                jsonPath("$.version") { value(3) }
            }
            labs.audited(tenant, "identity").filter { it == "identity.patient.corrected" } shouldHaveSize 2
            val heard = events.stream(PatientCorrected::class.java).filter { it.patientId.value == patient }.toList()
            // Only the second changed what reference ranges go by.
            heard.map { it.clinical } shouldBe listOf(false, true)
        }

        @Test
        @Verifies("REQ-IDEN-015")
        fun `records that differ in sex or birth date aren't merged until one is corrected, and a merged record isn't corrected`() {
            val tenant = labs.withPricedTests().tenant
            val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val kept = labs.patient(desk)
            val duplicate = labs.patient(desk)
            correct(desk, duplicate, NAMED + ("sex" to "male")).andExpect { status { isOk() } }

            merge(admin, kept, duplicate).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("IDENTITY_MERGE_DETAILS_DIFFER") }
            }
            // A year of birth more than one from the other's is another person's too.
            correct(desk, duplicate, NAMED + mapOf("sex" to "female", "birth" to mapOf("birthYear" to FAR_YEAR)))
                .andExpect { status { isOk() } }
            merge(admin, kept, duplicate).andExpect { jsonPath("$.code") { value("IDENTITY_MERGE_DETAILS_DIFFER") } }

            val keptRecord = mvc.get("$PATIENTS/$kept") { with(desk) }.andReturn().response.contentAsString
            val year = JsonPath.read<String>(keptRecord, "$.birthDate.date").take(YEAR_DIGITS).toInt()
            correct(desk, duplicate, NAMED + ("birth" to mapOf("birthYear" to year))).andExpect { status { isOk() } }
            merge(admin, kept, duplicate).andExpect { status { isCreated() } }
            correct(desk, duplicate, NAMED + ("fullName" to "Another Name")).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("IDENTITY_PATIENT_MERGED") }
            }
        }

        private fun correct(
            staff: RequestPostProcessor,
            patient: UUID,
            correction: Map<String, Any>,
        ): ResultActionsDsl = mvc.put("$PATIENTS/$patient/identity") { send(staff, correction) }

        private fun merge(
            staff: RequestPostProcessor,
            kept: UUID,
            merged: UUID,
        ): ResultActionsDsl =
            mvc.post("/api/v1/identity/patient-merges") {
                send(staff, mapOf("keptPatientId" to kept, "mergedPatientId" to merged, "reason" to "Same mobile, confirmed with her"))
                header("Idempotency-Key", UUID.randomUUID())
            }

        private fun search(
            staff: RequestPostProcessor,
            query: String,
        ): ResultActionsDsl = mvc.post("/api/v1/identity/patient-searches") { send(staff, mapOf("query" to query)) }

        private fun org.springframework.test.web.servlet.MockHttpServletRequestDsl.send(
            staff: RequestPostProcessor,
            body: Map<String, Any>,
        ) {
            with(staff)
            with(csrfToken())
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }

        private companion object {
            const val PATIENTS = "/api/v1/identity/patients"
            const val FAR_YEAR = 1950
            const val YEAR_DIGITS = 4
            val NAMED: Map<String, Any> = mapOf("fullName" to "Renamed Person", "sex" to "female", "reason" to "Name misspelt at the desk")
        }
    }
