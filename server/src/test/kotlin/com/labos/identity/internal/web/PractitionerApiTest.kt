package com.labos.identity.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** The lab's practitioner index (ADR-018, ADR-057): invented doctors and registrations. */
@IntegrationTest
internal class PractitionerApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-IDEN-011")
        fun `the desk adds a practitioner by their registration, and can't add the same registration or HPR ID twice`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)

            register(desk, mehta(registration = "2004 / 03-1234", hprId = "7130-1654-9864-12")).andExpect {
                status { isCreated() }
                jsonPath("$.fullName") { value("Anil Fixturemehta") }
                jsonPath("$.qualification") { value("MBBS, MD") }
                jsonPath("$.registerKind") { value("medical") }
                jsonPath("$.registerState") { value("IN-MH") }
                jsonPath("$.registrationNumber") { value("2004/03-1234") }
                jsonPath("$.hprId") { value("71301654986412") }
            }
            register(desk, mehta(registration = "2004/03-1234")).andExpect { refused() }
            register(desk, mehta(registration = "9999", hprId = "71301654986412")).andExpect { refused() }
            // The same number on another state's register is another registration.
            register(desk, mehta(registration = "2004/03-1234") + ("registerState" to "IN-KA")).andExpect { status { isCreated() } }
            labs.audited(lab.tenant, "identity.practitioner") shouldContainExactly
                listOf("identity.practitioner.registered", "identity.practitioner.registered")
        }

        @Test
        @Verifies("REQ-IDEN-011")
        fun `a practitioner is refused for each malformed field`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)

            register(
                desk,
                mapOf(
                    "fullName" to "Dr. 123",
                    "qualification" to "x".repeat(61),
                    "registerKind" to "medical",
                    "registerState" to "IN-XX",
                    "registrationNumber" to "#1",
                    "hprId" to "12345",
                ),
            ).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("IDENTITY_PRACTITIONER_INVALID") }
                jsonPath("$.errors[*].field") {
                    value(contains("fullName", "qualification", "registerState", "registrationNumber", "hprId"))
                }
                jsonPath("$.errors[*].code") { value(contains("Format", "Size", "Unknown", "Format", "Format")) }
            }
            register(desk, mehta(registration = "1") + ("registerState" to "IN") + ("registerKind" to "dental")).andExpect {
                status { isCreated() }
            }
        }

        @Test
        @Verifies("REQ-IDEN-011")
        fun `practitioners are found by name in any script, or by the start of their registration number`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            register(desk, mehta(registration = "MMC-4321")).andExpect { status { isCreated() } }
            register(desk, mehta(registration = "MMC-9876") + ("fullName" to "Sunita Fixturerao")).andExpect { status { isCreated() } }

            search(desk, "Dr anil").andExpect {
                status { isOk() }
                jsonPath("$.items[*].fullName") { value(contains("Anil Fixturemehta")) }
            }
            search(desk, "अनिल").andExpect { jsonPath("$.items[*].fullName") { value(contains("Anil Fixturemehta")) } }
            search(desk, "mmc-98").andExpect { jsonPath("$.items[*].registrationNumber") { value(contains("MMC-9876")) } }
            search(desk, "zzz").andExpect { jsonPath("$.items.length()") { value(0) } }
            search(desk, "  ").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("IDENTITY_PRACTITIONER_INVALID") }
            }
            search(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), "anil").andExpect { status { isForbidden() } }
            // Another lab's index is its own.
            search(labs.staff(labs.withPricedTests().tenant, StandardRole.FRONT_DESK), "anil").andExpect {
                jsonPath("$.items.length()") { value(0) }
            }
        }

        @Test
        @Verifies("REQ-IDEN-018")
        fun `the desk corrects a doctor's details, who is then found by the right name`() {
            val lab = labs.withPricedTests()
            val desk = labs.staff(lab.tenant, StandardRole.FRONT_DESK)
            val doctor = register(desk, mehta(registration = "1111") + ("mobile" to "9999900001")).id()
            register(desk, mehta(registration = "2222")).andExpect { status { isCreated() } }
            val right = mehta(registration = "3333") + ("fullName" to "Dr. Anita Fixturemehta")

            correct(desk, doctor, right).andExpect {
                status { isOk() }
                jsonPath("$.fullName") { value("Anita Fixturemehta") }
                jsonPath("$.registrationNumber") { value("3333") }
                jsonPath("$.mobile") { value("9999900001") }
            }
            search(desk, "anita").andExpect { jsonPath("$.items[*].id") { value(contains(doctor)) } }
            // Old paperwork still leads to the doctor, under the right name.
            search(desk, "anil").andExpect { jsonPath("$.items[*].registrationNumber") { value(containsInAnyOrder("2222", "3333")) } }

            // Saved again as they are, nothing is recorded; another doctor's registration is refused.
            correct(desk, doctor, right).andExpect { status { isOk() } }
            correct(desk, doctor, mehta(registration = "2222")).andExpect { refused() }
            correct(desk, doctor, right + ("fullName" to "Dr. 1")).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("fullName") }
            }
            correct(labs.staff(lab.tenant, StandardRole.TECHNOLOGIST), doctor, right).andExpect { status { isForbidden() } }
            labs.audited(lab.tenant, "identity.practitioner").count { it == "identity.practitioner.corrected" } shouldBe 1
        }

        @Test
        @Verifies("REQ-IDEN-011")
        fun `a phlebotomist names the doctor of a visit made on a round`() {
            val phlebotomist = labs.staff(labs.withPricedTests().tenant, StandardRole.PHLEBOTOMIST)

            register(phlebotomist, mehta(registration = "4444")).andExpect { status { isCreated() } }
            search(phlebotomist, "anil").andExpect { jsonPath("$.items.length()") { value(1) } }
        }

        private fun ResultActionsDsl.id(): String = JsonPath.read(andReturn().response.contentAsString, "$.id")

        private fun correct(
            staff: RequestPostProcessor,
            id: String,
            body: Map<String, String>,
        ): ResultActionsDsl =
            mvc.put("$PRACTITIONERS/$id") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun mehta(
            registration: String,
            hprId: String? = null,
        ): Map<String, String> =
            mapOf(
                "fullName" to "Dr. Anil Fixturemehta",
                "qualification" to " MBBS,  MD ",
                "registerKind" to "medical",
                "registerState" to "IN-MH",
                "registrationNumber" to registration,
                "hprId" to hprId,
            ).filterValues { it != null }.mapValues { it.value!! }

        private fun register(
            staff: RequestPostProcessor,
            body: Map<String, String>,
        ): ResultActionsDsl =
            mvc.post(PRACTITIONERS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun search(
            staff: RequestPostProcessor,
            query: String,
        ): ResultActionsDsl =
            mvc.get(PRACTITIONERS) {
                with(staff)
                param("query", query)
            }

        private fun org.springframework.test.web.servlet.MockMvcResultMatchersDsl.refused() {
            status { isUnprocessableContent() }
            jsonPath("$.code") { value("IDENTITY_PRACTITIONER_REGISTERED") }
        }

        private companion object {
            const val PRACTITIONERS = "/api/v1/identity/practitioners"
        }
    }
