package com.labos.platform.internal.web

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
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Legal holds and the retention schedule over HTTP (ADR-115). Invented cases. */
@IntegrationTest
internal class RetentionApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-PLAT-027")
        fun `the lab admin places a hold once, and releases it once, each with a reason`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val desk = labs.staff(tenant, StandardRole.FRONT_DESK)
            val patient = labs.patient(desk)
            val key = UUID.randomUUID()
            val body = mapOf("patientId" to patient, "reason" to " Court notice ", "reference" to "MLC-12")

            val hold =
                place(admin, body, key)
                    .andExpect {
                        status { isCreated() }
                        jsonPath("$.patientNumber") { exists() }
                        jsonPath("$.reason") { value("Court notice") }
                        jsonPath("$.placedByName") { exists() }
                        jsonPath("$.releasedAt") { doesNotExist() }
                    }.id()
            place(admin, body, key).id() shouldBe hold

            release(admin, hold, " ").andExpect { status { isBadRequest() } }
            release(admin, hold, "The case ended").andExpect {
                status { isOk() }
                jsonPath("$.releaseReason") { value("The case ended") }
                jsonPath("$.releasedByName") { exists() }
            }
            release(admin, hold, "Again").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_LEGAL_HOLD_RELEASED") }
            }
            mvc.get(HOLDS) { with(admin) }.andExpect { jsonPath("$.items.length()") { value(1) } }
            labs.audited(tenant, "platform.legal-hold") shouldContainExactly
                listOf("platform.legal-hold.placed", "platform.legal-hold.released")

            // Neither the desk nor another lab's admin sees or changes it.
            place(desk, body).andExpect { status { isForbidden() } }
            val elsewhere = labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN)
            place(elsewhere, body).andExpect { status { isNotFound() } }
            release(elsewhere, hold, "Not theirs").andExpect { status { isNotFound() } }
            mvc.get(HOLDS) { with(elsewhere) }.andExpect { jsonPath("$.items.length()") { value(0) } }
        }

        @Test
        @Verifies("REQ-PLAT-027")
        fun `a hold names a patient or a kind of record in the schedule, never both or neither`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val both = mapOf("patientId" to UUID.randomUUID(), "scheduleKey" to "reports", "reason" to "Order")

            listOf(both, mapOf("reason" to "Order"), mapOf("scheduleKey" to "letters", "reason" to "Order")).forEach { body ->
                place(admin, body).andExpect {
                    status { isBadRequest() }
                    jsonPath("$.code") { value("PLATFORM_LEGAL_HOLD_INVALID") }
                    jsonPath("$.errors[0].field") { value("scheduleKey") }
                }
            }
            place(admin, mapOf("scheduleKey" to "reports", "reason" to "Order")).andExpect {
                status { isCreated() }
                jsonPath("$.scheduleKey") { value("reports") }
                jsonPath("$.patientId") { doesNotExist() }
            }
        }

        @Test
        @Verifies("REQ-PLAT-026")
        fun `the lab admin sees each period, that counsel hasn't confirmed it, and that nothing is deleted`() {
            val tenant = labs.tenants.create()
            mvc.get("/api/v1/platform/retention") { with(labs.staff(tenant, StandardRole.LAB_ADMIN)) }.andExpect {
                status { isOk() }
                jsonPath("$.deleting") { value(false) }
                jsonPath("$.schedule[0].key") { value("reports") }
                jsonPath("$.schedule[0].confirmed") { value(false) }
                jsonPath("$.latestRun") { doesNotExist() }
            }
            mvc.get("/api/v1/platform/retention") {
                with(labs.staff(tenant, StandardRole.FRONT_DESK))
            }.andExpect { status { isForbidden() } }
        }

        private fun place(
            staff: RequestPostProcessor,
            body: Map<String, Any>,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl = send(staff, HOLDS, body, key)

        private fun release(
            staff: RequestPostProcessor,
            hold: UUID,
            reason: String,
        ): ResultActionsDsl = send(staff, "$HOLDS/$hold/release", mapOf("reason" to reason), UUID.randomUUID())

        private fun send(
            staff: RequestPostProcessor,
            path: String,
            body: Map<String, Any>,
            key: UUID,
        ): ResultActionsDsl =
            mvc.post(path) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", key)
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val HOLDS = "/api/v1/platform/legal-holds"
        }
    }
