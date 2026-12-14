package com.labos.identity.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.identity.internal.domain.Verhoeff
import com.labos.platform.StandardRole
import com.labos.platform.todayInIst
import com.labos.test.IntegrationTest
import com.labos.test.TestSignIn
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import com.labos.testkit.synthetic.SyntheticPeople
import com.labos.testkit.synthetic.SyntheticPerson
import org.hamcrest.Matchers.empty
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.util.UUID

/** The lab's own patient IDs, the part of identity the privacy kit needs on every plan (ADR-036). */
@IntegrationTest
@Verifies("REQ-IDEN-009")
internal class LabReferenceApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val tenants: TestTenants,
        private val signIn: TestSignIn,
        private val clock: Clock,
    ) {
        private val people = SyntheticPeople().people().take(3).toList()

        @Test
        fun `a Comply lab's desk registers a patient with the ID its LIS gave them, opens them, and finds them by it`() {
            val lab = tenants.create(plan = "comply")
            val desk = staffOf(lab, StandardRole.FRONT_DESK)

            val response =
                register(desk, people[0].registration(labReference = "lab/2027/0451"))
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.labReference") { value("LAB/2027/0451") }
                    }.andReturn()
                    .response
            val id = JsonPath.read<String>(response.contentAsString, "$.id")

            mvc.get("$PATIENTS/$id") { with(desk) }.andExpect {
                status { isOk() }
                jsonPath("$.labReference") { value("LAB/2027/0451") }
            }
            lookUp(desk, "Lab/2027/0451").andExpect {
                status { isOk() }
                jsonPath("$.items[0].id") { value(id) }
                jsonPath("$.items[0].labReference") { value("LAB/2027/0451") }
            }
            lookUp(desk, "LAB/2027/0452").andExpect {
                status { isOk() }
                jsonPath("$.items") { value(empty<Any>()) }
            }
        }

        @Test
        fun `no two of a lab's patients have the same lab reference, though another lab's may`() {
            val lab = tenants.create(plan = "comply")
            val desk = staffOf(lab, StandardRole.FRONT_DESK)
            val otherLab = tenants.create(plan = "comply")
            val otherDesk = staffOf(otherLab, StandardRole.FRONT_DESK)

            register(desk, people[0].registration(labReference = "OP-77")).andExpect { status { isCreated() } }
            register(desk, people[1].registration(labReference = "op-77")).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("IDENTITY_LAB_REFERENCE_TAKEN") }
            }
            // Another lab doesn't see the first lab's patient, and its own OP-77 is a patient of its own.
            lookUp(otherDesk, "OP-77").andExpect { jsonPath("$.items") { value(empty<Any>()) } }
            register(otherDesk, people[2].registration(labReference = "OP-77")).andExpect { status { isCreated() } }
        }

        @Test
        fun `a lab reference has its own form, and is never an Aadhaar number`() {
            val lab = tenants.create(plan = "comply")
            val desk = staffOf(lab, StandardRole.FRONT_DESK)

            listOf("LAB 12", "-12", "A".repeat(41)).forEach { reference ->
                register(desk, people[0].registration(labReference = reference)).andExpect { status { isBadRequest() } }
                lookUp(desk, reference).andExpect { status { isBadRequest() } }
            }
            val aadhaar = "23456789012".let { it + Verhoeff.checkDigit(it) }
            register(desk, people[0].registration(labReference = "UID-$aadhaar")).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("IDENTITY_AADHAAR_NOT_ALLOWED") }
            }
        }

        @Test
        fun `a lab on an LIS plan registers with a lab reference too, for the patients it brings from its old system`() {
            val lab = tenants.create()
            val desk = staffOf(lab, StandardRole.FRONT_DESK)

            register(desk, people[0].registration(labReference = "OLD-1")).andExpect {
                status { isCreated() }
                jsonPath("$.labReference") { value("OLD-1") }
            }
            register(desk, people[1].registration()).andExpect {
                status { isCreated() }
                jsonPath("$.labReference") { doesNotExist() }
            }
        }

        private fun staffOf(
            tenant: TestTenant,
            role: StandardRole,
        ): RequestPostProcessor = signIn.asStaff(tenant, tenants.addStaff(tenant, role))

        private fun register(
            staff: RequestPostProcessor,
            body: Map<String, Any?>,
        ): ResultActionsDsl =
            mvc.post(PATIENTS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = JSON.writeValueAsString(body)
            }

        private fun lookUp(
            staff: RequestPostProcessor,
            reference: String,
        ): ResultActionsDsl =
            mvc.post("/api/v1/identity/patient-lookups") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = JSON.writeValueAsString(mapOf("labReference" to reference))
            }

        private fun SyntheticPerson.registration(labReference: String? = null): Map<String, Any?> =
            mapOf(
                "fullName" to latinName.full,
                "sex" to sex.name.lowercase(),
                "birth" to mapOf("birthYear" to clock.todayInIst().year - ageYears),
                "contacts" to listOf(mapOf("mobile" to mobile, "relationship" to "self")),
                "labReference" to labReference,
            ).filterValues { it != null }

        private companion object {
            const val PATIENTS = "/api/v1/identity/patients"
            val JSON: JsonMapper = JsonMapper.builder().build()
        }
    }
