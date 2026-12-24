package com.labos.results.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.consent.internal.web.ConsentScenes
import com.labos.platform.StandardRole
import com.labos.results.internal.app.CriticalAlertEscalations
import com.labos.results.internal.app.EscalateCriticalAlert
import com.labos.results.internal.domain.CriticalAlertId
import com.labos.test.IntegrationTest
import com.labos.test.TestCatalog
import com.labos.test.TestDatabase
import com.labos.test.TestInstruments
import com.labos.test.TestLabs
import com.labos.test.TestMessages
import com.labos.test.TestResults
import com.labos.test.TestTenant
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.awaitility.Awaitility.await
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

/**
 * An overdue critical alert sent to the lab's escalation contact (ADR-088). Placeholder critical
 * limits, invented patients, made-up names and synthetic numbers.
 */
@IntegrationTest
internal class CriticalAlertEscalationTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val instruments: TestInstruments,
        private val results: TestResults,
        private val scenes: ConsentScenes,
        private val messages: TestMessages,
        private val escalate: EscalateCriticalAlert,
        private val dsl: DSLContext,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-RSLT-016")
        fun `the lab admin names an escalation contact, both a name and an Indian mobile, or none`() {
            val lab = criticalLab()
            val mobile = scenes.nextPerson().mobile
            setPolicy(lab, 20, mapOf("name" to " ", "mobile" to "12345")).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("RESULTS_CRITICAL_POLICY_INVALID") }
                jsonPath("$.errors[*].field") { value(org.hamcrest.Matchers.contains("escalation.name", "escalation.mobile")) }
            }
            setPolicy(lab, 20, mapOf("name" to "Dr On Call", "mobile" to mobile)).andExpect {
                status { isOk() }
                jsonPath("$.callWithinMinutes") { value(20) }
                jsonPath("$.escalation.name") { value("Dr On Call") }
                jsonPath("$.escalation.mobile") { value(mobile) }
            }
            mvc.get(POLICY) { with(lab.bench) }.andExpect { jsonPath("$.escalation.name") { value("Dr On Call") } }
            setPolicy(lab, 20, null).andExpect {
                status { isOk() }
                jsonPath("$.escalation") { doesNotExist() }
            }
            labs.audited(lab.tenant, "results.critical-policy") shouldContainExactly
                listOf("results.critical-policy.changed", "results.critical-policy.changed")
        }

        @Test
        @Verifies("REQ-RSLT-016")
        fun `an alert still open at its due time sends the contact one SMS, naming the visit but never the patient or value`() {
            val lab = criticalLab()
            val mobile = scenes.nextPerson().mobile
            setPolicy(lab, 15, mapOf("name" to "Dr On Call", "mobile" to mobile)).andExpect { status { isOk() } }
            val id = lab.testResult()
            results.enter(lab.bench, id, "HB", version = 1, value = "6.2").andExpect { status { isOk() } }
            val board = openBoard(lab.bench)
            val alert = CriticalAlertId(UUID.fromString(JsonPath.read(board, "$.items[0].id")))
            scheduledAt(lab.tenant, alert) shouldBe OffsetDateTime.parse(JsonPath.read(board, "$.items[0].dueAt")).toInstant()

            escalate.escalate(lab.tenant.tenantId, alert)
            messages.sentTo(mobile).filter { it.template == TEMPLATE }.shouldBeEmpty()

            makeOverdue(alert)
            escalate.escalate(lab.tenant.tenantId, alert)
            escalate.escalate(lab.tenant.tenantId, alert)

            val sent = messages.sentTo(mobile).filter { it.template == TEMPLATE }
            sent.map { it.channel.code } shouldContainExactly listOf("sms")
            val message = sent.single()
            message.parameters.keys shouldBe setOf("labName", "visit", "siteName", "minutes")
            message.parameters.getValue("minutes") shouldBe "15"
            message.text shouldNotContain "6.2"
            message.text shouldNotContain "Test Patient"
            labs.audited(lab.tenant, "results.critical-alert") shouldContainExactly
                listOf("results.critical-alert.opened", "results.critical-alert.escalated")
        }

        @Test
        @Verifies("REQ-RSLT-016")
        fun `an alert closed in time, or a lab without a contact, sends nothing`() {
            val lab = criticalLab()
            val id = lab.testResult()
            results.enter(lab.bench, id, "HB", version = 1, value = "6.2").andExpect { status { isOk() } }
            val unnamed = CriticalAlertId(UUID.fromString(JsonPath.read(openBoard(lab.bench), "$.items[0].id")))
            makeOverdue(unnamed)
            escalate.escalate(lab.tenant.tenantId, unnamed)

            val mobile = scenes.nextPerson().mobile
            setPolicy(lab, 15, mapOf("name" to "Dr On Call", "mobile" to mobile)).andExpect { status { isOk() } }
            results.enter(lab.bench, id, "HB", version = 2, value = "12.6", reason = "Wrong sample run").andExpect { status { isOk() } }
            escalate.escalate(lab.tenant.tenantId, unnamed)

            messages.sentTo(mobile).filter { it.template == TEMPLATE }.shouldBeEmpty()
            labs.audited(lab.tenant, "results.critical-alert").filter { it.endsWith("escalated") }.shouldBeEmpty()
        }

        @Test
        @Verifies("REQ-RSLT-036")
        fun `when the contact's SMS fails the second contact is sent it once, and the board shows what became of each`() {
            val lab = criticalLab()
            val first = scenes.nextPerson().mobile
            val second = scenes.nextPerson().mobile
            setPolicy(lab, 15, null, contact("Dr Second", second)).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].field") { value("escalation.name") }
            }
            setPolicy(lab, 15, contact("Dr First", first), contact("Dr Second", first)).andExpect {
                status { isBadRequest() }
                jsonPath("$.errors[0].code") { value("Duplicate") }
            }
            setPolicy(lab, 15, contact("Dr First", first), contact("Dr Second", second)).andExpect {
                status { isOk() }
                jsonPath("$.secondEscalation.name") { value("Dr Second") }
            }
            val id = lab.testResult()
            results.enter(lab.bench, id, "HB", version = 1, value = "6.2").andExpect { status { isOk() } }
            val alert = CriticalAlertId(UUID.fromString(JsonPath.read(openBoard(lab.bench), "$.items[0].id")))
            makeOverdue(alert)

            messages.deliverQueued()
            escalate.escalate(lab.tenant.tenantId, alert)
            messages.failQueued()
            await().atMost(WAIT).until { escalations(lab.bench).size == 2 }
            escalations(lab.bench).map { it["contact"] to it.containsKey("failedAt") } shouldContainExactly
                listOf("first" to true, "second" to false)
            messages.sentTo(first).filter { it.template == TEMPLATE }.shouldBeEmpty()
            messages.sentTo(second).filter { it.template == TEMPLATE }.size shouldBe 1

            labs.audited(lab.tenant, "results.critical-alert") shouldContainExactly
                listOf(
                    "results.critical-alert.opened",
                    "results.critical-alert.escalated",
                    "results.critical-alert.escalation-failed",
                    "results.critical-alert.escalated",
                )
        }

        private fun contact(
            name: String,
            mobile: String,
        ) = mapOf("name" to name, "mobile" to mobile)

        private fun escalations(staff: RequestPostProcessor): List<Map<String, Any>> =
            JsonPath.read(openBoard(staff), "$.items[0].escalations")

        private fun criticalLab(): CriticalLab {
            val lab = results.lab()
            val test = labs.pricedTest(lab.tenant, "CRIT", CRIT_PAISE, parameters = TestCatalog.CRITICAL_HAEMOGLOBIN)
            return CriticalLab(lab.tenant, test, lab.bench)
        }

        private fun CriticalLab.testResult(): UUID {
            val tube = instruments.acceptedSample(tenant, test)
            return results.await(bench, tube.sampleId, count = 1).getValue("CRIT")
        }

        private fun setPolicy(
            lab: CriticalLab,
            minutes: Int,
            escalation: Map<String, String>?,
            second: Map<String, String>? = null,
        ): ResultActionsDsl =
            mvc.put(POLICY) {
                with(labs.staff(lab.tenant, StandardRole.LAB_ADMIN))
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content =
                    json.writeValueAsString(
                        mapOf("callWithinMinutes" to minutes, "escalation" to escalation, "secondEscalation" to second)
                            .filterValues { it != null },
                    )
            }

        private fun openBoard(staff: RequestPostProcessor): String = mvc.get(ALERTS) { with(staff) }.andReturn().response.contentAsString

        /** Moves [alert] an hour back, so its due time has passed, as only the database owner may. */
        private fun makeOverdue(alert: CriticalAlertId) {
            TestDatabase.ownerConnection().use { connection ->
                connection
                    .prepareStatement(
                        "update results.critical_alert " +
                            "set opened_at = opened_at - interval '1 hour', due_at = due_at - interval '1 hour' where id = ?",
                    ).use { statement ->
                        statement.setObject(1, alert.value)
                        statement.executeUpdate() shouldBe 1
                    }
            }
        }

        private fun scheduledAt(
            tenant: TestTenant,
            alert: CriticalAlertId,
        ) = dsl
            .select(EXECUTION_TIME)
            .from(SCHEDULED_TASKS)
            .where(TASK.eq(CriticalAlertEscalations.TASK_NAME), INSTANCE.eq(CriticalAlertEscalations.instanceId(tenant.tenantId, alert)))
            .fetchSingle(EXECUTION_TIME)
            ?.toInstant()

        private data class CriticalLab(
            val tenant: TestTenant,
            val test: UUID,
            val bench: RequestPostProcessor,
        )

        private companion object {
            const val ALERTS = "/api/v1/results/critical-alerts"
            const val POLICY = "/api/v1/results/critical-policy"
            const val TEMPLATE = "results.critical-overdue"
            const val CRIT_PAISE = 25_000L
            val WAIT: Duration = Duration.ofSeconds(20)
            val SCHEDULED_TASKS = DSL.table("framework.scheduled_tasks")
            val TASK = DSL.field("task_name", String::class.java)
            val INSTANCE = DSL.field("task_instance", String::class.java)
            val EXECUTION_TIME = DSL.field("execution_time", OffsetDateTime::class.java)
        }
    }
