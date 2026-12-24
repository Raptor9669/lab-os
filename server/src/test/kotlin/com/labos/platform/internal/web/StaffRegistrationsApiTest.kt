package com.labos.platform.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.platform.internal.app.RegistrationStanding
import com.labos.platform.todayInIst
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
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.request
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** Technologist registrations and training (ADR-117): invented numbers, courses and providers. */
@IntegrationTest
internal class StaffRegistrationsApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val json: JsonMapper,
        private val clock: Clock,
    ) {
        private val today: LocalDate = clock.todayInIst()

        @Test
        @Verifies("REQ-PLAT-029")
        fun `a registration is recorded against the account's version, and the list says how each stands`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val technologist = labs.tenants.addStaff(tenant, StandardRole.TECHNOLOGIST).userId.value

            register(admin, technologist, 1, " FIX/2027  14 ", today.plusDays(90)).andExpect {
                status { isOk() }
                header { string("ETag", "\"2\"") }
                jsonPath("$.ncahpRegistration.number") { value("FIX/2027 14") }
            }
            standing(admin, technologist) shouldBe "expiring"
            // The same again changes nothing; one made on an older version is refused.
            register(admin, technologist, 2, "FIX/2027 14", today.plusDays(90)).andExpect { header { string("ETag", "\"2\"") } }
            register(admin, technologist, 1, "FIX/2027 15", today).andExpect { status { isPreconditionFailed() } }
            register(admin, technologist, 2, "FIX/2027 14", today.minusDays(1)).andExpect { status { isOk() } }
            standing(admin, technologist) shouldBe "expired"
            register(admin, technologist, 3, "#14", today).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("PLATFORM_STAFF_REGISTRATION_INVALID") }
                jsonPath("$.errors[0].field") { value("number") }
            }
            labs.audited(tenant, "platform.user") shouldContainExactly
                listOf("platform.user.created", "platform.user.ncahp-registration-changed", "platform.user.ncahp-registration-changed")
        }

        @Test
        @Verifies("REQ-PLAT-029")
        fun `a registration warns from 90 days before its last day, which is still valid`() {
            RegistrationStanding.of(null, today) shouldBe RegistrationStanding.VALID
            RegistrationStanding.of(today.plusDays(91), today) shouldBe RegistrationStanding.VALID
            RegistrationStanding.of(today.plusDays(90), today) shouldBe RegistrationStanding.EXPIRING
            RegistrationStanding.of(today, today) shouldBe RegistrationStanding.EXPIRING
            RegistrationStanding.of(today.minusDays(1), today) shouldBe RegistrationStanding.EXPIRED
        }

        @Test
        @Verifies("REQ-PLAT-030")
        fun `training of the last twelve months counts, once however often it is sent, until it is struck out`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val technologist = labs.tenants.addStaff(tenant, StandardRole.TECHNOLOGIST).userId.value
            val key = UUID.randomUUID()

            val first = train(admin, technologist, today, 90, key).andExpect { status { isCreated() } }.id()
            train(admin, technologist, today, 90, key).id() shouldBe first
            train(admin, technologist, today.minusYears(1).plusDays(1), 60).andExpect { status { isCreated() } }
            train(admin, technologist, today.minusYears(1), 600).andExpect { status { isCreated() } }
            minutes(admin, technologist) shouldBe 150
            train(admin, technologist, today.plusDays(1), 60).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("completedOn") }
            }

            strikeOut(admin, technologist, first).andExpect {
                status { isOk() }
                jsonPath("$.struckOutReason") { value("Someone else's certificate") }
            }
            minutes(admin, technologist) shouldBe 60
            strikeOut(admin, technologist, first).andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("PLATFORM_TRAINING_STRUCK_OUT") }
            }
            mvc.get("$STAFF/$technologist/training") { with(admin) }.andExpect { jsonPath("$.items.length()") { value(3) } }
            labs.audited(tenant, "platform.staff-training") shouldContainExactly
                List(3) { "platform.staff-training.recorded" } + "platform.staff-training.struck-out"
        }

        @Test
        @Verifies("REQ-PLAT-029", "REQ-PLAT-030")
        fun `only the lab admin records them, and only for their own lab's staff`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val technologist = labs.tenants.addStaff(tenant, StandardRole.TECHNOLOGIST).userId.value
            val training = train(admin, technologist, today, 60).id()
            val own = labs.staff(tenant, StandardRole.TECHNOLOGIST)
            val elsewhere = labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN)

            register(own, technologist, 1, "FIX/1", today).andExpect { status { isForbidden() } }
            train(own, technologist, today, 60).andExpect { status { isForbidden() } }
            strikeOut(own, technologist, training).andExpect { status { isForbidden() } }
            register(elsewhere, technologist, 1, "FIX/1", today).andExpect { status { isNotFound() } }
            train(elsewhere, technologist, today, 60).andExpect { status { isNotFound() } }
            strikeOut(elsewhere, technologist, training).andExpect { status { isNotFound() } }
            mvc.get("$STAFF/$technologist/training") { with(elsewhere) }.andExpect { status { isNotFound() } }
        }

        private fun register(
            staff: RequestPostProcessor,
            user: UUID,
            version: Int,
            number: String,
            validUntil: LocalDate,
        ): ResultActionsDsl =
            send(
                HttpMethod.PUT,
                "$STAFF/$user/ncahp-registration",
                staff,
                mapOf("number" to number, "validUntil" to validUntil.toString()),
                "If-Match" to "\"$version\"",
            )

        private fun train(
            staff: RequestPostProcessor,
            user: UUID,
            on: LocalDate,
            minutes: Int,
            key: UUID = UUID.randomUUID(),
        ): ResultActionsDsl {
            val body =
                mapOf("title" to "Fixture course", "provider" to "Fixture Institute", "completedOn" to on.toString(), "minutes" to minutes)
            return send(HttpMethod.POST, "$STAFF/$user/training", staff, body, "Idempotency-Key" to key.toString())
        }

        private fun strikeOut(
            staff: RequestPostProcessor,
            user: UUID,
            training: UUID,
        ): ResultActionsDsl =
            send(HttpMethod.POST, "$STAFF/$user/training/$training/strike-out", staff, mapOf("reason" to "Someone else's certificate"))

        private fun send(
            method: HttpMethod,
            path: String,
            staff: RequestPostProcessor,
            body: Map<String, Any>,
            header: Pair<String, String>? = null,
        ): ResultActionsDsl =
            mvc.request(method, path) {
                with(staff)
                with(csrfToken())
                header?.let { (name, value) -> header(name, value) }
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(body)
            }

        private fun standing(
            staff: RequestPostProcessor,
            user: UUID,
        ): String {
            val list = mvc.get("/api/v1/platform/staff-registrations") { with(staff) }.andReturn().response.contentAsString
            return JsonPath.read<List<String>>(list, "$.items[?(@.userId == '$user')].ncahp.standing").single()
        }

        private fun minutes(
            staff: RequestPostProcessor,
            user: UUID,
        ): Int =
            JsonPath.read(mvc.get("$STAFF/$user/training") { with(staff) }.andReturn().response.contentAsString, "$.minutesInYear")

        private fun ResultActionsDsl.id(): UUID = UUID.fromString(JsonPath.read(andReturn().response.contentAsString, "$.id"))

        private companion object {
            const val STAFF = "/api/v1/platform/staff"
        }
    }
