package com.labos.connect.internal.channel

import com.labos.connect.DeviceMessages
import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.Analyzers
import com.labos.connect.protocol.OrderCache
import com.labos.connect.protocol.OrderEntry
import com.labos.connect.protocol.Payload
import com.labos.platform.DeviceId
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestDatabase
import com.labos.test.TestDevices
import com.labos.test.TestLabs
import com.labos.test.TestTenant
import com.labos.test.asAdmin
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.put
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Messages other modules queue for a device (ADR-043): sent after commit, resent until acknowledged, the latest of a key only. */
@IntegrationTest
internal class DeviceMessagesTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val deviceMessages: DeviceMessages,
        private val sessions: DeviceSessions,
        private val transactions: TransactionTemplate,
    ) {
        @Test
        @Verifies("REQ-CONN-007")
        fun `a message goes once its transaction commits, again until acknowledged, and not after`() {
            val tenant = labs.tenants.create()
            val agent = devices.agent(tenant, labs.staff(tenant, StandardRole.LAB_ADMIN))
            val device = DeviceId(agent.deviceId)

            agent.connect().use { channel ->
                channel.hello()
                tenant.asAdmin {
                    transactions.executeWithoutResult { status ->
                        deviceMessages.queue(device, cache("2612150001"), later())
                        status.setRollbackOnly()
                    }
                }
                channel.messageWithin(QUIET) shouldBe null

                queue(tenant, device, cache("2612150002"))
                val (sent, entries) = channel.next<OrderCache>()
                entries.entries.single().sampleId shouldBe "2612150002"
                status(sent.id) shouldBe "waiting"

                sentAMinuteAgo(sent.id)
                sessions.wake(device)
                channel.next<OrderCache>().first.id shouldBe sent.id

                channel.send(Ack.done(sent.id))
                await().atMost(WAIT).until { status(sent.id) == "done" }
                sentAMinuteAgo(sent.id)
                sessions.wake(device)
                channel.messageWithin(QUIET) shouldBe null
            }
        }

        @Test
        @Verifies("REQ-CONN-007")
        fun `a newer message of a key replaces the waiting one, and one not taken in time is never sent`() {
            val tenant = labs.tenants.create()
            val agent = devices.agent(tenant, labs.staff(tenant, StandardRole.LAB_ADMIN))
            val device = DeviceId(agent.deviceId)
            queue(tenant, device, Analyzers(emptyList()), key = "analyzers")
            queue(tenant, device, cache("2612150003"), expiresAt = Instant.now() - Duration.ofSeconds(1))
            queue(tenant, device, Analyzers(emptyList()), key = "analyzers")

            agent.connect().use { channel ->
                channel.hello()
                val (latest) = channel.next<Analyzers>()
                channel.messageWithin(QUIET) shouldBe null
                channel.send(Ack.failed(latest.id, "No analyzers here"))
                await().atMost(WAIT).until { status(latest.id) == "failed" }
            }
            statuses(device) shouldBe mapOf("superseded" to 1, "expired" to 1, "failed" to 1)
        }

        @Test
        @Verifies("REQ-CONN-007")
        fun `revoking a device expires what waits for it, and nothing more is queued for it`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val agent = devices.agent(tenant, admin)
            val device = DeviceId(agent.deviceId)
            queue(tenant, device, cache("2612150004"))

            mvc.put("/api/v1/connect/devices/${agent.deviceId}/revocation") {
                with(admin)
                with(csrfToken())
            }.andExpect { status { isOk() } }
            queue(tenant, device, cache("2612150005"))

            statuses(device) shouldBe mapOf("expired" to 1)
            tenant.asAdmin { transactions.execute { deviceMessages.device(device) } }?.active shouldBe false
        }

        private fun queue(
            tenant: TestTenant,
            device: DeviceId,
            payload: Payload,
            expiresAt: Instant = later(),
            key: String? = null,
        ) {
            tenant.asAdmin { transactions.executeWithoutResult { deviceMessages.queue(device, payload, expiresAt, key) } }
        }

        private fun cache(sampleId: String): OrderCache = OrderCache(listOf(OrderEntry(ANALYZER, sampleId, listOf("WBC"), later())))

        private fun later(): Instant = Instant.now() + Duration.ofHours(1)

        private fun sentAMinuteAgo(message: UUID) {
            TestDatabase.executeAsOwner("update connect.device_message set sent_at = sent_at - interval '1 minute' where id = '$message'")
        }

        private fun status(message: UUID): String? =
            TestDatabase.ownerConnection().use { connection ->
                connection.prepareStatement("select status from connect.device_message where id = ?").use { statement ->
                    statement.setObject(1, message)
                    statement.executeQuery().use { rows -> if (rows.next()) rows.getString(1) else null }
                }
            }

        private fun statuses(device: DeviceId): Map<String, Int> =
            TestDatabase.ownerConnection().use { connection ->
                connection
                    .prepareStatement("select status, count(*) from connect.device_message where device_id = ? group by status")
                    .use { statement ->
                        statement.setObject(1, device.value)
                        statement.executeQuery().use { rows ->
                            buildMap { while (rows.next()) put(rows.getString(1), rows.getInt(2)) }
                        }
                    }
            }

        private companion object {
            val ANALYZER: UUID = UUID.fromString("01972b4e-0000-7000-8000-0000000000a1")
            val QUIET: Duration = Duration.ofSeconds(1)
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
