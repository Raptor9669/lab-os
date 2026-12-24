package com.labos.saas.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.platform.StandardRole
import com.labos.saas.events.SupportSessionEnded
import com.labos.saas.events.SupportSessionStarted
import com.labos.saas.internal.app.ExpireSupportSession
import com.labos.saas.internal.app.SupportEndScheduler
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestLabs
import com.labos.test.TestSignIn
import com.labos.test.TestTenant
import com.labos.test.TestTenants
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import jakarta.servlet.http.Cookie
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
import org.springframework.web.util.UriComponentsBuilder
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/** Support sessions: our team asks, the lab admin decides, and we see the lab read-only until the session ends (ADR-089). */
@IntegrationTest
@RecordApplicationEvents
internal class SupportSessionApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val signIn: TestSignIn,
        private val tenants: TestTenants,
        private val labs: TestLabs,
        private val expire: ExpireSupportSession,
        private val json: JsonMapper,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        @Verifies("REQ-SAAS-007", "REQ-SAAS-008")
        fun `an operator asks, and only the lab admin lets them in, for the minutes asked`() {
            val lab = tenants.create()
            val operator = signIn.asOperator()
            request(operator, lab, reason = " ", minutes = 10).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("SAAS_SUPPORT_REQUEST_INVALID") }
                jsonPath("$.errors[*].field") { value(org.hamcrest.Matchers.contains("reason", "minutes")) }
            }
            request(operator, tenants.create().copy(tenantId = com.labos.platform.TenantId(UUID.randomUUID())))
                .andExpect { status { isNotFound() } }
            val session = id(request(operator, lab).andExpect { status { isCreated() } })
            mvc.get(opsSessions(lab)) { with(operator) }.andExpect {
                jsonPath("$.items[0].id") { value(session.toString()) }
                jsonPath("$.items[0].state") { value("requested") }
                jsonPath("$.items[0].operatorName") { value("Omkar Operator") }
                jsonPath("$.items[0].reason") { value("Printing fails at the front desk") }
            }

            val admin = signIn.asAdmin(lab)
            val desk = labs.staff(lab, StandardRole.FRONT_DESK)
            mvc.get(SESSIONS) { with(desk) }.andExpect { status { isForbidden() } }
            decide(desk, session, "approval").andExpect { status { isForbidden() } }
            mvc.get(SESSIONS) { with(admin) }.andExpect { jsonPath("$.items[0].state") { value("requested") } }
            val approved =
                decide(admin, session, "approval")
                    .andExpect {
                        status { isOk() }
                        jsonPath("$.state") { value("active") }
                    }.andReturn()
                    .response.contentAsString
            decide(admin, session, "approval").andExpect { jsonPath("$.state") { value("active") } }
            decide(admin, session, "refusal").andExpect {
                status { isConflict() }
                jsonPath("$.code") { value("SAAS_SUPPORT_SESSION_SETTLED") }
            }
            val decidedAt = OffsetDateTime.parse(JsonPath.read(approved, "$.decidedAt"))
            val endsAt = OffsetDateTime.parse(JsonPath.read(approved, "$.endsAt"))
            Duration.between(decidedAt, endsAt) shouldBe Duration.ofMinutes(MINUTES.toLong())
            scheduledEnd(lab, session) shouldBe endsAt.toInstant()
            events.stream(SupportSessionStarted::class.java).filter { it.sessionId == session }.count() shouldBe 1L

            decide(admin, session, "end").andExpect {
                jsonPath("$.state") { value("ended") }
                jsonPath("$.endedBy") { value("user") }
            }
            events.stream(SupportSessionEnded::class.java).filter {
                it.sessionId == session
            }.map { it.endedBy }.toList() shouldContainExactly
                listOf("user")
            labs.audited(lab, "saas.support-session") shouldContainExactly
                listOf("saas.support-session.requested", "saas.support-session.approved", "saas.support-session.ended")
        }

        @Test
        @Verifies("REQ-SAAS-007", "REQ-SAAS-008")
        fun `a request is withdrawn or refused once, lapses after 24 hours, and a session ends at its time`() {
            val lab = tenants.create()
            val operator = signIn.asOperator()
            val admin = signIn.asAdmin(lab)

            val withdrawn = id(request(operator, lab))
            mvc.put("${opsSessions(lab)}/$withdrawn/withdrawal") {
                with(operator)
                with(csrfToken())
            }
                .andExpect { jsonPath("$.state") { value("withdrawn") } }
            decide(admin, withdrawn, "approval").andExpect { status { isConflict() } }

            val refused = id(request(operator, lab))
            decide(admin, refused, "refusal").andExpect { jsonPath("$.state") { value("refused") } }
            mvc.put("${opsSessions(lab)}/$refused/entry") {
                with(operator)
                with(csrfToken())
            }
                .andExpect { jsonPath("$.code") { value("SAAS_SUPPORT_SESSION_NOT_ACTIVE") } }

            val lapsed = requestedAgo(lab, Duration.ofHours(25))
            decide(admin, lapsed, "approval").andExpect {
                status { isUnprocessableContent() }
                jsonPath("$.code") { value("SAAS_SUPPORT_REQUEST_LAPSED") }
            }
            val listed = mvc.get(SESSIONS) { with(admin) }.andReturn().response.contentAsString
            JsonPath.read<List<String>>(listed, "$.items[?(@.id == '$lapsed')].state") shouldContainExactly listOf("lapsed")

            val timed = id(request(operator, lab))
            decide(admin, timed, "approval").andExpect { status { isOk() } }
            expire.expire(lab.tenantId, timed)
            expire.expire(lab.tenantId, timed)
            mvc.get(opsSessions(lab)) { with(operator) }.andExpect {
                jsonPath("$.items[0].state") { value("ended") }
                jsonPath("$.items[0].endedBy") { value("system") }
            }
            events.stream(SupportSessionEnded::class.java).filter { it.sessionId == timed }.map { it.endedBy }.toList() shouldContainExactly
                listOf("system")
        }

        @Test
        @Verifies("REQ-SAAS-009")
        fun `the operator enters once, sees the lab read-only as support, and is signed out when the session ends`() {
            val lab = tenants.create()
            val operatorId = UUID.randomUUID()
            val operator = signIn.asOperator(operatorId)
            val admin = signIn.asAdmin(lab)
            val session = id(request(operator, lab))
            decide(admin, session, "approval").andExpect { status { isOk() } }

            mvc.put("${opsSessions(lab)}/$session/entry") {
                with(signIn.asOperator())
                with(csrfToken())
            }.andExpect { status { isNotFound() } }
            val entry = entryPath(operator, lab, session)

            // The ops console's host never takes an entry link: it sends the browser to sign in as an operator.
            mvc.get(entry) { with(signIn.onOpsHost()) }.andExpect { status { isFound() } }
            val entered = enter(entry)
            mvc.get(entry).andExpect { header { string("Location", "/support-entry-failed") } }

            expectSupportSession(entered, lab, session)
            expectReadOnly(entered, lab)
            actorTypeOf(lab, "saas.support-session.entered") shouldBe "support"

            decide(admin, session, "end").andExpect { status { isOk() } }
            mvc.get("/api/v1/platform/sites") { cookie(entered) }.andExpect {
                status { isUnauthorized() }
                jsonPath("$.code") { value("PLATFORM_SESSION_EXPIRED") }
            }
        }

        @Test
        @Verifies("REQ-SAAS-009")
        fun `each thing support asks to see is in the lab's audit trail by its ID, and never what was searched for`() {
            val lab = tenants.create()
            val operator = signIn.asOperator()
            val admin = signIn.asAdmin(lab)
            val patient = labs.patient(labs.staff(lab, StandardRole.FRONT_DESK))
            val session = id(request(operator, lab))
            decide(admin, session, "approval").andExpect { status { isOk() } }
            val entered = enter(entryPath(operator, lab, session))

            mvc.get("/api/v1/identity/patients/$patient") { cookie(entered) }.andExpect { status { isOk() } }
            mvc
                .post("/api/v1/identity/patient-searches") {
                    cookie(entered)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(mapOf("query" to "Test Patient"))
                }.andExpect { status { isOk() } }
            // What support may not see is refused before it is shown, so no view is recorded.
            mvc.get(SESSIONS) { cookie(entered) }.andExpect { status { isForbidden() } }

            val viewed = viewsOf(lab)
            viewed.map { it.operation } shouldContainExactly listOf("getPatient", "searchPatients")
            viewed.map { it.entityId } shouldContainExactly listOf(patient, null)
            viewed.map { it.actorType }.distinct() shouldContainExactly listOf("support")
            viewed.none { "Test Patient" in it.detail } shouldBe true

            // The lab's own staff are not recorded this way.
            mvc.get("/api/v1/identity/patients/$patient") { with(admin) }.andExpect { status { isOk() } }
            viewsOf(lab).size shouldBe 2
        }

        private data class View(
            val operation: String,
            val entityId: UUID?,
            val actorType: String,
            val detail: String,
        )

        /** What [lab]'s audit trail says support saw, oldest first. */
        private fun viewsOf(lab: TestTenant): List<View> =
            TestDatabase.ownerConnection().use { connection ->
                connection
                    .prepareStatement(
                        "select detail ->> 'operation', entity_id, actor_type, detail::text from platform.audit_event " +
                            "where tenant_id = ? and action = 'platform.support.viewed' order by id",
                    ).use { statement ->
                        statement.setObject(1, lab.tenantId.value)
                        statement.executeQuery().use { rows ->
                            buildList {
                                while (rows.next()) {
                                    add(View(rows.getString(1), rows.getObject(2, UUID::class.java), rows.getString(3), rows.getString(4)))
                                }
                            }
                        }
                    }
            }

        /** The entry link the operator gets for an active [session], as a path on the staff web's host. */
        private fun entryPath(
            operator: RequestPostProcessor,
            lab: TestTenant,
            session: UUID,
        ): String {
            val response =
                mvc
                    .put("${opsSessions(lab)}/$session/entry") {
                        with(operator)
                        with(csrfToken())
                    }.andExpect {
                        status { isOk() }
                        header { string("Cache-Control", "no-store") }
                    }.andReturn()
                    .response.contentAsString
            val link = JsonPath.read<String>(response, "$.url")
            link shouldStartWith "https://app.example.invalid/support/enter?"
            val query = UriComponentsBuilder.fromUriString(link).build().queryParams
            return "/support/enter?tenant=${query.getFirst("tenant")}&session=${query.getFirst("session")}&code=${query.getFirst("code")}"
        }

        /** Follows the entry link once: the session cookie it sets. */
        private fun enter(entry: String): Cookie =
            checkNotNull(
                mvc
                    .get(entry)
                    .andExpect {
                        status { isSeeOther() }
                        header { string("Location", "/") }
                        header { string("Referrer-Policy", "no-referrer") }
                    }.andReturn()
                    .response
                    .getCookie(SESSION_COOKIE),
            ) { "Entering sets the session cookie" }

        /** The session shows the operator, in [lab] alone, holding only the view permissions marked for support. */
        private fun expectSupportSession(
            entered: Cookie,
            lab: TestTenant,
            session: UUID,
        ) {
            val sessionView =
                mvc
                    .get("/api/v1/platform/session") { cookie(entered) }
                    .andExpect {
                        status { isOk() }
                        jsonPath("$.displayName") { value("Omkar Operator") }
                        jsonPath("$.current.tenantId") { value(lab.tenantId.value.toString()) }
                        jsonPath("$.current.userId") { doesNotExist() }
                        jsonPath("$.support.scope") { value("read-only") }
                        jsonPath("$.support.sessionId") { value(session.toString()) }
                    }.andReturn()
                    .response.contentAsString
            val permissions = JsonPath.read<List<String>>(sessionView, "$.permissions")
            permissions shouldContain "results.result.view"
            permissions shouldContain "identity.patient.view"
            permissions shouldNotContain "results.result.view-sensitive"
            permissions shouldNotContain "identity.patient.register"
            permissions shouldNotContain "saas.support-session.approve"
        }

        /** Support sees, and changes nothing: no registering, no deciding sessions, no other lab. */
        private fun expectReadOnly(
            entered: Cookie,
            lab: TestTenant,
        ) {
            mvc.get("/api/v1/platform/sites") { cookie(entered) }.andExpect { status { isOk() } }
            mvc
                .post("/api/v1/identity/patients") {
                    cookie(entered)
                    with(csrfToken())
                    header("Idempotency-Key", UUID.randomUUID())
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"fullName": "Test Patient", "sex": "female", "birth": {"birthYear": 1990}}"""
                }.andExpect { status { isForbidden() } }
            mvc.get(SESSIONS) { cookie(entered) }.andExpect { status { isForbidden() } }
            mvc
                .put("/api/v1/platform/session/tenant") {
                    cookie(entered)
                    with(csrfToken())
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(mapOf("tenantId" to lab.tenantId.value))
                }.andExpect { jsonPath("$.code") { value("PLATFORM_NOT_IN_SUPPORT_SESSION") } }
        }

        private fun request(
            operator: RequestPostProcessor,
            lab: TestTenant,
            reason: String = "Printing fails at the front desk",
            minutes: Int = MINUTES,
        ): ResultActionsDsl =
            mvc.post(opsSessions(lab)) {
                with(operator)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("scope" to "read-only", "reason" to reason, "minutes" to minutes))
            }

        private fun decide(
            staff: RequestPostProcessor,
            session: UUID,
            step: String,
        ): ResultActionsDsl =
            mvc.put("$SESSIONS/$session/$step") {
                with(staff)
                with(csrfToken())
            }

        private fun id(result: ResultActionsDsl): UUID = UUID.fromString(JsonPath.read(result.andReturn().response.contentAsString, "$.id"))

        private fun opsSessions(lab: TestTenant): String = "/ops/v1/saas/labs/${lab.tenantId.value}/support-sessions"

        /** A request to [lab] made [ago], as only the database owner may record one in the past. */
        private fun requestedAgo(
            lab: TestTenant,
            ago: Duration,
        ): UUID {
            val id = UUID.randomUUID()
            TestDatabase.ownerConnection().use { connection ->
                connection
                    .prepareStatement(
                        "insert into saas.support_session " +
                            "(id, tenant_id, operator_id, operator_name, scope, reason, minutes, requested_at, status) " +
                            "values (?, ?, ?, 'Omkar Operator', 'read-only', 'Printing fails', 30, " +
                            "now() - make_interval(secs => ?), 'requested')",
                    ).use { statement ->
                        statement.setObject(1, id)
                        statement.setObject(2, lab.tenantId.value)
                        statement.setObject(3, UUID.randomUUID())
                        statement.setLong(4, ago.seconds)
                        statement.executeUpdate() shouldBe 1
                    }
            }
            return id
        }

        private fun scheduledEnd(
            lab: TestTenant,
            session: UUID,
        ) = TestDatabase.ownerConnection().use { connection ->
            connection
                .prepareStatement("select execution_time from framework.scheduled_tasks where task_name = ? and task_instance = ?")
                .use { statement ->
                    statement.setString(1, SupportEndScheduler.TASK_NAME)
                    statement.setString(2, SupportEndScheduler.instanceId(lab.tenantId, session))
                    statement.executeQuery().use { rows ->
                        rows.next() shouldBe true
                        rows.getObject(1, OffsetDateTime::class.java).toInstant()
                    }
                }
        }

        private fun actorTypeOf(
            lab: TestTenant,
            action: String,
        ): String =
            TestDatabase.ownerConnection().use { connection ->
                connection
                    .prepareStatement("select actor_type from platform.audit_event where tenant_id = ? and action = ?")
                    .use { statement ->
                        statement.setObject(1, lab.tenantId.value)
                        statement.setString(2, action)
                        statement.executeQuery().use { rows ->
                            rows.next() shouldBe true
                            rows.getString(1)
                        }
                    }
            }

        private companion object {
            const val SESSIONS = "/api/v1/saas/support-sessions"
            const val MINUTES = 30
            const val SESSION_COOKIE = "LABOS_SESSION"
        }
    }
