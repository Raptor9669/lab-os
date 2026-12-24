package com.labos.connect.internal.web

import com.labos.connect.internal.app.CheckDevice
import com.labos.connect.internal.app.DeviceWatch
import com.labos.platform.StandardRole
import com.labos.platform.nowMicros
import com.labos.test.IntegrationTest
import com.labos.test.TestAgent
import com.labos.test.TestDatabase
import com.labos.test.TestDevices
import com.labos.test.TestLabs
import com.labos.test.TestMessages
import com.labos.test.TestTenant
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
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
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Who hears that a Lab Connect PC stays offline (ADR-121): made-up names and addresses. */
@IntegrationTest
@Verifies("REQ-CONN-012")
internal class OfflineAlertApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val messages: TestMessages,
        private val check: CheckDevice,
        private val dsl: DSLContext,
        private val clock: Clock,
        private val json: JsonMapper,
    ) {
        @Test
        fun `the lab admin says who hears for each site, and in which hours, or turns it off`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val site = tenant.siteId.value

            mvc.get(ALERTS) { with(admin) }.andExpect {
                status { isOk() }
                jsonPath("$.items.length()") { value(1) }
                jsonPath("$.items[0].alert") { doesNotExist() }
            }
            set(admin, site, alert(email = "not an address")).andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("CONNECT_OFFLINE_ALERTS_INVALID") }
                jsonPath("$.errors[0].field") { value("alert.email") }
            }
            val weekdays = alert(email = "It.Desk@Lab.example", days = listOf("sat", "mon"), opens = "08:00", closes = "20:30")
            set(admin, site, weekdays).andExpect {
                status { isOk() }
                jsonPath("$.alert.email") { value("It.Desk@lab.example") }
                jsonPath("$.alert.days") { value(org.hamcrest.Matchers.contains("mon", "sat")) }
                jsonPath("$.alert.opensAt") { value("08:00") }
                jsonPath("$.alert.closesAt") { value("20:30") }
            }
            set(admin, site, null).andExpect { jsonPath("$.alert") { doesNotExist() } }
            labs.audited(tenant, "connect.offline-alerts") shouldContainExactly
                listOf("connect.offline-alerts.changed", "connect.offline-alerts.changed")

            set(labs.staff(tenant, StandardRole.FRONT_DESK), site, null).andExpect { status { isForbidden() } }
            set(labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN), site, null).andExpect { status { isNotFound() } }
        }

        @Test
        fun `a PC offline for 10 minutes while its site is open sends one email each time it goes quiet`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val agent = connected(tenant, admin)
            val address = "it-${UUID.randomUUID()}@lab.example"
            set(admin, tenant.siteId.value, alert(address)).andExpect { status { isOk() } }

            // Seen a moment ago: it is looked at again once it could have been away long enough.
            minutesUntil(checked(tenant, agent)) shouldBeInRange 8L..10L
            messages.emailsTo(address).shouldBeEmpty()

            quietFor(agent, "11 minutes")
            checked(tenant, agent)
            checked(tenant, agent)
            val email = messages.emailsTo(address).single()
            email.template shouldBe "connect.device-offline"
            email.text shouldContain "Front desk PC"
            mvc.get(DEVICES) { with(admin) }.andExpect {
                jsonPath("$.items[0].status") { value("offline") }
                jsonPath("$.items[0].offlineAlertedAt") { exists() }
            }

            // It came back and went quiet again.
            quietFor(agent, "12 minutes")
            checked(tenant, agent)
            messages.emailsTo(address).size shouldBe 2
            labs.audited(tenant, "connect").count { it == "connect.device.offline-alerted" } shouldBe 2
        }

        @Test
        fun `nobody is told of a site without an address, and a revoked PC is watched no more`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val agent = connected(tenant, admin)
            quietFor(agent, "1 day")
            checked(tenant, agent) shouldNotBe null
            mvc.get(DEVICES) { with(admin) }.andExpect { jsonPath("$.items[0].offlineAlertedAt") { doesNotExist() } }

            mvc.put("$DEVICES/${agent.deviceId}/revocation") {
                with(admin)
                with(csrfToken())
            }.andExpect { status { isOk() } }
            checked(tenant, agent) shouldBe null
        }

        /** A PC that said hello, and so is watched. */
        private fun connected(
            tenant: TestTenant,
            admin: RequestPostProcessor,
        ): TestAgent {
            val agent = devices.agent(tenant, admin)
            agent.connect().use {
                it.hello()
                watched(tenant, agent) shouldBe true
            }
            return agent
        }

        private fun watched(
            tenant: TestTenant,
            agent: TestAgent,
        ): Boolean =
            dsl.fetchExists(
                DSL.table("framework.scheduled_tasks"),
                DSL.field("task_name", String::class.java).eq(DeviceWatch.TASK_NAME),
                DSL.field("task_instance", String::class.java).eq("${tenant.tenantId}:${agent.deviceId}"),
            )

        private fun checked(
            tenant: TestTenant,
            agent: TestAgent,
        ): Instant? = DeviceWatch.parse("${tenant.tenantId}:${agent.deviceId}").let { (lab, device) -> check.check(lab, device) }

        private fun minutesUntil(at: Instant?): Long = Duration.between(clock.nowMicros(), checkNotNull(at)).toMinutes()

        private fun quietFor(
            agent: TestAgent,
            interval: String,
        ) = TestDatabase.executeAsOwner(
            "update connect.device set last_seen_at = now() - interval '$interval' where id = '${agent.deviceId}'",
        )

        private fun alert(
            email: String,
            days: List<String> = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun"),
            opens: String = "00:00",
            closes: String = "00:00",
        ): Map<String, Any> = mapOf("email" to email, "days" to days, "opensAt" to opens, "closesAt" to closes)

        private fun set(
            staff: RequestPostProcessor,
            site: UUID,
            alert: Map<String, Any>?,
        ): ResultActionsDsl =
            mvc.put("$ALERTS/$site") {
                with(staff)
                with(csrfToken())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(if (alert == null) emptyMap() else mapOf("alert" to alert))
            }

        private companion object {
            const val DEVICES = "/api/v1/connect/devices"
            const val ALERTS = "/api/v1/connect/offline-alerts"
        }
    }
