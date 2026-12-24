package com.labos.identity.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.request
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** ABHA numbers and addresses on patients' records (ADR-119): invented patients, numbers and addresses. */
@IntegrationTest
@Verifies("REQ-IDEN-016")
internal class PatientAbhaApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        fun `a patient registers with an ABHA, which finds them, and nobody else in the lab can have it`() {
            val tenant = labs.tenants.create()
            val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
            val patient =
                register(desk, "abhaNumber" to "12-3456-7890-1234", "abhaAddress" to "Invented.One@ABDM")
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.abhaNumber") { value("12345678901234") }
                        jsonPath("$.abhaAddress") { value("invented.one@abdm") }
                    }.id()

            search(desk, "12 3456 7890 1234") shouldContainExactly listOf(patient)
            search(desk, "INVENTED.ONE@abdm") shouldContainExactly listOf(patient)
            register(desk, "abhaNumber" to "12345678901234").refused("IDENTITY_ABHA_TAKEN")
            val other = labs.patient(desk)
            change(desk, other, mapOf("abhaAddress" to "invented.one@abdm")).refused("IDENTITY_ABHA_TAKEN")

            // Another lab's patients are never compared with these.
            val elsewhere = labs.staff(labs.tenants.create(), StandardRole.FRONT_DESK)
            register(elsewhere, "abhaNumber" to "12345678901234").andExpect { status { isCreated() } }
        }

        @Test
        fun `the ABHA is added, changed and taken away, each audited without it, and a merged record keeps its own`() {
            val tenant = labs.tenants.create()
            val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)

            val given = mapOf("abhaNumber" to "12345678901234", "abhaAddress" to "invented.two@abdm")
            change(desk, patient, given).andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
            }
            // The same again changes nothing.
            change(desk, patient, given).andExpect { header { string("ETag", "\"2\"") } }
            change(desk, patient, mapOf("abhaAddress" to "invented.two@abdm")).andExpect { jsonPath("$.abhaNumber") { doesNotExist() } }
            search(desk, "12345678901234") shouldBe emptyList()
            labs.audited(tenant, "identity.patient.abha") shouldBe emptyList()
            labs.audited(tenant, "identity.patient") shouldContainExactly
                listOf("identity.patient.registered", "identity.patient.abha-changed", "identity.patient.abha-changed")

            change(desk, patient, mapOf("abhaNumber" to "1234")).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("IDENTITY_ABHA_NUMBER_INVALID") }
            }

            // Once merged, the record kept may take the number the duplicate had.
            val kept = labs.patient(desk)
            labs.merge(labs.staff(tenant, StandardRole.LAB_ADMIN), kept, patient)
            change(desk, patient, given).refused("IDENTITY_PATIENT_MERGED")
            change(desk, kept, mapOf("abhaAddress" to "invented.two@abdm")).andExpect { status { isOk() } }
            search(desk, "invented.two@abdm") shouldContainExactly listOf(kept)
        }

        private fun register(
            desk: RequestPostProcessor,
            vararg abha: Pair<String, String>,
        ): ResultActionsDsl {
            val form = mapOf("fullName" to "Test Patient", "sex" to "female", "birth" to mapOf("birthYear" to 1990)) + abha
            return send(HttpMethod.POST, PATIENTS, desk, form)
        }

        private fun change(
            desk: RequestPostProcessor,
            patient: UUID,
            abha: Map<String, String>,
        ): ResultActionsDsl = send(HttpMethod.PUT, "$PATIENTS/$patient/abha", desk, abha)

        private fun search(
            desk: RequestPostProcessor,
            query: String,
        ): List<UUID> =
            JsonPath
                .read<List<String>>(
                    send(HttpMethod.POST, "/api/v1/identity/patient-searches", desk, mapOf("query" to query))
                        .andReturn()
                        .response.contentAsString,
                    "$.items[*].id",
                ).map(UUID::fromString)

        private fun send(
            method: HttpMethod,
            path: String,
            staff: RequestPostProcessor,
            body: Map<String, Any>,
        ): ResultActionsDsl =
            mvc.request(method, path) {
                with(staff)
                with(csrfToken())
                if (method == HttpMethod.POST) header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun ResultActionsDsl.refused(code: String) {
            andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value(code) }
            }
        }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val PATIENTS = "/api/v1/identity/patients"
        }
    }
