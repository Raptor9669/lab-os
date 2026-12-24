package com.labos.consent.internal.web

import com.labos.consent.events.RightsRequestEscalated
import com.labos.consent.internal.app.EscalateRightsRequest
import com.labos.consent.internal.app.RightsRequestEscalations
import com.labos.consent.internal.app.RightsRequestProperties
import com.labos.consent.internal.db.EscalationStage
import com.labos.consent.internal.db.jooq.Tables.RIGHTS_REQUEST
import com.labos.consent.internal.domain.RightsRequestType
import com.labos.consent.internal.web.ConsentScenes.Companion.PATIENTS
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestTenants
import com.labos.test.asSystem
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.not
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

/** Each rights request's deadline, the admin's queue by it, and the escalations before and at it (ADR-033). */
@IntegrationTest
@RecordApplicationEvents
@Verifies("REQ-CONS-007")
internal class RightsRequestDeadlineTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val scenes: ConsentScenes,
        private val tenants: TestTenants,
        private val escalate: EscalateRightsRequest,
        private val dsl: DSLContext,
        private val transactions: TransactionTemplate,
    ) {
        @Autowired
        private lateinit var events: ApplicationEvents

        @Test
        fun `a request is due its type's period after it is received, with both escalations scheduled for its own lab`() {
            val scene = scenes.scene()
            val id = open(scene, "grievance")

            val (received, due) = times(scene, id)
            Duration.between(received, due) shouldBe Duration.ofDays(DAYS)
            val tenant = scene.lab.tenantId
            scheduled(id) shouldContainExactly
                mapOf(
                    "$tenant:$id:due_soon" to due - Duration.ofDays(LEAD_DAYS),
                    "$tenant:$id:overdue" to due,
                )
        }

        @Test
        fun `the queue shows the open requests soonest due first, each on time, due soon or overdue`() {
            val scene = scenes.scene()
            val onTime = open(scene, "access")
            val dueSoon = open(scene, "erasure")
            val overdue = open(scene, "grievance")
            receivedEarlier(dueSoon, days = 25)
            receivedEarlier(overdue, days = 31)

            mvc.get(REQUESTS) { with(scene.admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items[*].id") { value(contains(overdue.toString(), dueSoon.toString(), onTime.toString())) }
                jsonPath("$.items[*].timer") { value(contains("overdue", "due_soon", "on_time")) }
            }

            close(scene, onTime)
            mvc.get(REQUESTS) { with(scene.admin) }.andExpect { jsonPath("$.items[*].id") { value(not(hasItem(onTime.toString()))) } }
            mvc.get("$REQUESTS?state=closed") { with(scene.admin) }.andExpect {
                jsonPath("$.items[*].id") { value(contains(onTime.toString())) }
                jsonPath("$.items[0].status") { value("closed") }
            }
        }

        @Test
        @Verifies("REQ-PLAT-032")
        fun `the admin is told on every screen of the requests near their limit or past it, and of no others`() {
            val scene = scenes.scene()
            open(scene, "access")
            val near = "$.items[?(@.kind == 'rights-request-due')].count"
            mvc.get(ATTENTION) { with(scene.admin) }.andExpect { jsonPath(near) { value(empty<Int>()) } }

            receivedEarlier(open(scene, "erasure"), days = 25)
            receivedEarlier(open(scene, "grievance"), days = 31)

            mvc.get(ATTENTION) { with(scene.admin) }.andExpect { jsonPath(near) { value(contains(2)) } }
            mvc.get(ATTENTION) { with(scene.desk) }.andExpect { jsonPath(near) { value(empty<Int>()) } }
        }

        @Test
        fun `each escalation is recorded once, as the system, and a closed request or another lab's is never escalated`() {
            val scene = scenes.scene()
            val id = open(scene, "correction")
            val tenant = scene.lab.tenantId

            escalate.escalate(tenant, id, EscalationStage.DUE_SOON)
            escalate.escalate(tenant, id, EscalationStage.DUE_SOON)
            escalate.escalate(tenants.create().tenantId, id, EscalationStage.OVERDUE)
            escalated(scene, id).let { (dueSoon, overdue) ->
                dueSoon.shouldNotBeNull()
                overdue.shouldBeNull()
            }
            escalate.escalate(tenant, id, EscalationStage.OVERDUE)
            escalated(scene, id).second.shouldNotBeNull()

            val closed = open(scene, "access")
            close(scene, closed)
            escalate.escalate(tenant, closed, EscalationStage.OVERDUE)
            escalated(scene, closed) shouldBe (null to null)

            events
                .stream(RightsRequestEscalated::class.java)
                .filter { it.tenantId == tenant }
                .map { it.requestId to it.stage }
                .toList() shouldContainExactly listOf(id to "due_soon", id to "overdue")
            scenes.audited(scene.lab).filter { it.first == "consent.rights-request.escalated" } shouldContainExactly
                listOf("consent.rights-request.escalated" to "system", "consent.rights-request.escalated" to "system")
        }

        @Test
        fun `a deployment's periods are checked when the server starts`() {
            shouldThrow<IllegalArgumentException> { RightsRequestProperties(responsePeriods = mapOf("grievance" to Duration.ofDays(91))) }
            shouldThrow<IllegalArgumentException> { RightsRequestProperties(responsePeriods = mapOf("refund" to Duration.ofDays(DAYS))) }
            shouldThrow<IllegalArgumentException> { RightsRequestProperties(defaultPeriod = Duration.ofDays(LEAD_DAYS)) }

            val properties = RightsRequestProperties(responsePeriods = mapOf("grievance" to Duration.ofDays(90)))
            properties.periodFor(RightsRequestType.GRIEVANCE) shouldBe Duration.ofDays(90)
            properties.periodFor(RightsRequestType.ERASURE) shouldBe Duration.ofDays(DAYS)
            RightsRequestEscalations.parse(
                RightsRequestEscalations.instanceId(scenes.scene().lab.tenantId, UUID(0, 1), EscalationStage.OVERDUE),
            )
                .third shouldBe EscalationStage.OVERDUE
        }

        /** Records a request of [type], other than a nomination, its identity checked by a document. */
        private fun open(
            scene: ConsentScene,
            type: String,
        ): UUID {
            val body =
                buildMap {
                    put("type", type)
                    put("channel", "desk")
                    put("language", "en")
                    put("details", "Please act on my data.")
                    put("identity", mapOf("method" to "document", "document" to "aadhaar"))
                }
            return mvc
                .post("$PATIENTS/${scene.patient}/rights-requests") { scenes.sendJson(this, scene.desk, body) }
                .andExpect { status { isCreated() } }
                .id()
        }

        private fun close(
            scene: ConsentScene,
            id: UUID,
        ) {
            mvc
                .post("$REQUESTS/$id/closure") {
                    scenes.sendJson(
                        this,
                        scenes.staff(scene.lab, StandardRole.LAB_ADMIN),
                        mapOf("outcome" to "refused", "response" to "No."),
                    )
                }.andExpect { status { isOk() } }
        }

        /** Moves request [id] back [days], as if received then. */
        private fun receivedEarlier(
            id: UUID,
            days: Int,
        ) {
            TestDatabase.executeAsOwner(
                "update consent.rights_request set received_at = received_at - interval '$days days', " +
                    "due_at = due_at - interval '$days days' where id = '$id'",
            )
        }

        private fun times(
            scene: ConsentScene,
            id: UUID,
        ): Pair<Instant, Instant> =
            checkNotNull(
                scene.lab.asSystem {
                    transactions.execute {
                        dsl
                            .select(RIGHTS_REQUEST.RECEIVED_AT, RIGHTS_REQUEST.DUE_AT)
                            .from(RIGHTS_REQUEST)
                            .where(RIGHTS_REQUEST.ID.eq(id))
                            .fetchSingle { (received, due) -> received.toInstant() to due.toInstant() }
                    }
                },
            )

        /** When request [id] was escalated as due soon, and as overdue, if it was. */
        private fun escalated(
            scene: ConsentScene,
            id: UUID,
        ): Pair<Instant?, Instant?> =
            checkNotNull(
                scene.lab.asSystem {
                    transactions.execute {
                        dsl
                            .select(RIGHTS_REQUEST.DUE_SOON_ESCALATED_AT, RIGHTS_REQUEST.OVERDUE_ESCALATED_AT)
                            .from(RIGHTS_REQUEST)
                            .where(RIGHTS_REQUEST.ID.eq(id))
                            .fetchSingle { (dueSoon, overdue) -> dueSoon?.toInstant() to overdue?.toInstant() }
                    }
                },
            )

        /** The escalations scheduled for request [id], by instance, with when each runs. */
        private fun scheduled(id: UUID): Map<String, Instant> =
            dsl
                .select(INSTANCE, EXECUTION_TIME)
                .from(SCHEDULED_TASKS)
                .where(TASK.eq(RightsRequestEscalations.TASK_NAME), INSTANCE.contains(id.toString()))
                .fetchMap({ it.value1() }, { it.value2().toInstant() })

        private companion object {
            const val REQUESTS = "/api/v1/consent/rights-requests"
            const val ATTENTION = "/api/v1/platform/attention"
            const val DAYS = 30L
            const val LEAD_DAYS = 7L
            val SCHEDULED_TASKS = DSL.table("framework.scheduled_tasks")
            val TASK = DSL.field("task_name", String::class.java)
            val INSTANCE = DSL.field("task_instance", String::class.java)
            val EXECUTION_TIME = DSL.field("execution_time", OffsetDateTime::class.java)
        }
    }
