package com.labos.identity.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.identity.events.PatientContactRemoved
import com.labos.identity.events.PatientCorrected
import com.labos.identity.internal.db.jooq.Tables.PATIENT_CONTACT_CHANGE
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.asSystem
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.jooq.DSLContext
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
import org.springframework.transaction.support.TransactionTemplate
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
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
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

        @Test
        @Verifies("REQ-IDEN-017")
        fun `the desk adds, corrects and removes mobile numbers with a reason, and the record keeps what they were`() {
            val tenant = labs.withPricedTests().tenant
            val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val own = contact(FIRST_MOBILE, "self")
            val sons = contact(SECOND_MOBILE, "child")

            changeContacts(labs.staff(tenant, StandardRole.TECHNOLOGIST), patient, listOf(own)).andExpect { status { isForbidden() } }
            changeContacts(desk, patient, listOf(own), reason = " ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("IDENTITY_CORRECTION_INVALID") }
            }
            changeContacts(desk, patient, listOf(contact("1234567890", "self"))).andExpect { status { isBadRequest() } }
            changeContacts(desk, patient, listOf(own, own)).andExpect { jsonPath("$.code") { value("IDENTITY_CONTACT_DUPLICATE") } }
            changeContacts(desk, patient, listOf(own), version = 7).andExpect { status { isPreconditionFailed() } }

            changeContacts(desk, patient, listOf(own, sons)).andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.contacts.length()") { value(2) }
                jsonPath("$.contacts[0].mobile") { value(FIRST_MOBILE) }
                jsonPath("$.contacts[1].relationship") { value("child") }
            }
            search(desk, SECOND_MOBILE).andExpect { jsonPath("$.items[0].id") { value(patient.toString()) } }
            // Saying what the record already says changes nothing; the order is part of what it says.
            changeContacts(desk, patient, listOf(own, sons), version = 2).andExpect { jsonPath("$.version") { value(2) } }
            changeContacts(desk, patient, listOf(sons, own), version = 2).andExpect {
                jsonPath("$.contacts[0].mobile") { value(SECOND_MOBILE) }
            }
            changeContacts(desk, patient, emptyList(), version = 3).andExpect { jsonPath("$.contacts.length()") { value(0) } }

            val kept =
                tenant.asSystem {
                    transactions.execute {
                        dsl
                            .select(PATIENT_CONTACT_CHANGE.PREVIOUS_MOBILES)
                            .from(PATIENT_CONTACT_CHANGE)
                            .where(PATIENT_CONTACT_CHANGE.PATIENT_ID.eq(patient))
                            .orderBy(PATIENT_CONTACT_CHANGE.CHANGED_AT)
                            .fetch { it.value1().toList() }
                    }
                }
            kept shouldBe listOf(emptyList(), listOf(FIRST_MOBILE, SECOND_MOBILE), listOf(SECOND_MOBILE, FIRST_MOBILE))
            labs.audited(tenant, "identity").filter { it == "identity.patient.contacts-changed" } shouldHaveSize 3
            // Only a change that takes a number off is announced: what was sent to it must stop opening.
            events.stream(PatientContactRemoved::class.java).filter { it.patientId.value == patient }.count() shouldBe 1L
        }

        private fun contact(
            mobile: String,
            relationship: String,
        ) = mapOf("mobile" to mobile, "relationship" to relationship)

        private fun changeContacts(
            staff: RequestPostProcessor,
            patient: UUID,
            contacts: List<Map<String, String>>,
            reason: String = "A digit was wrong",
            version: Int = 1,
        ): ResultActionsDsl =
            mvc.put("$PATIENTS/$patient/contacts") {
                send(staff, mapOf("contacts" to contacts, "reason" to reason))
                header("If-Match", "\"$version\"")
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
            const val FIRST_MOBILE = "9000000101"
            const val SECOND_MOBILE = "9000000102"
            const val YEAR_DIGITS = 4
            val NAMED: Map<String, Any> = mapOf("fullName" to "Renamed Person", "sex" to "female", "reason" to "Name misspelt at the desk")
        }
    }
