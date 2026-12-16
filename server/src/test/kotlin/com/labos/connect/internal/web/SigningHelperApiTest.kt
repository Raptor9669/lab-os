package com.labos.connect.internal.web

import com.jayway.jsonpath.JsonPath
import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.Outcome
import com.labos.connect.protocol.PairingStatus
import com.labos.connect.protocol.SignRequest
import com.labos.connect.protocol.SigningCertificate
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestAgent
import com.labos.test.TestDevices
import com.labos.test.TestLabs
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldMatch
import org.awaitility.Awaitility.await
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
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Pairing signatories' signing helpers, what they may send on the channel, and revoking them (ADR-049). */
@IntegrationTest
internal class SigningHelperApiTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val json: JsonMapper,
    ) {
        @Test
        @Verifies("REQ-CONN-008")
        fun `a helper shows a one-time code, a signatory enters it, and the helper collects its certificate`() {
            val tenant = labs.tenants.create()
            val signatory = labs.signIn.asStaff(tenant, labs.tenants.addStaff(tenant, StandardRole.SIGNATORY))
            val started = devices.startPairing(tenant.slug)
            started.code shouldMatch Regex("^[0-9A-Z]{4}-[0-9A-Z]{4}-[0-9A-Z]{4}$")
            val left = Duration.between(Instant.now(), started.expiresAt)
            (left > Duration.ofMinutes(9) && left <= Duration.ofMinutes(10)) shouldBe true
            devices.pairingResult(tenant.slug, started.pairingId).status shouldBe PairingStatus.WAITING

            // Only a signatory pairs a helper, and only with the code it shows.
            pair(labs.staff(tenant, StandardRole.FRONT_DESK), started.code).andExpect { status { isForbidden() } }
            pair(signatory, "AAAA-AAAA-AAAA").andExpect { jsonPath("$.code") { value("CONNECT_PAIRING_REFUSED") } }
            pair(signatory, started.code, name = " ").andExpect { jsonPath("$.code") { value("CONNECT_SIGNING_HELPER_NAME_INVALID") } }
            pair(signatory, started.code.lowercase().replace("-", " ")).andExpect {
                status { isCreated() }
                jsonPath("$.name") { value("Pathology room PC") }
                jsonPath("$.status") { value("offline") }
            }
            pair(signatory, started.code).andExpect { jsonPath("$.code") { value("CONNECT_PAIRING_REFUSED") } }

            val paired = devices.pairingResult(tenant.slug, started.pairingId)
            paired.status shouldBe PairingStatus.PAIRED
            paired.certificate shouldNotBe null
            paired.channelUrl shouldNotBe null
            // Another lab has no such pairing, and a lab that doesn't exist pairs nothing.
            mvc.get("${Channel.PAIRING_PATH}/${labs.tenants.create().slug}/${started.pairingId}").andExpect { status { isNotFound() } }
            val unknownLab = mapOf("lab" to "no-such-lab", "csr" to TestAgent.certificateRequest(TestAgent.newKeys()))
            mvc
                .post(Channel.PAIRING_PATH) {
                    contentType = MediaType.APPLICATION_JSON
                    content = json.writeValueAsString(unknownLab)
                }.andExpect { jsonPath("$.code") { value("CONNECT_PAIRING_REFUSED") } }
            mvc
                .post(Channel.PAIRING_PATH) {
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"lab": "${tenant.slug}"}"""
                }.andExpect { jsonPath("$.code") { value("CONNECT_PAIRING_INVALID") } }
            labs.audited(tenant, "connect") shouldContainAll listOf("connect.signing-helper.paired")
        }

        @Test
        @Verifies("REQ-CONN-009")
        fun `a helper takes only signing messages on the channel, and an agent none of them`() {
            val tenant = labs.tenants.create()
            val signatory = labs.signIn.asStaff(tenant, labs.tenants.addStaff(tenant, StandardRole.SIGNATORY))
            val helper = devices.signingHelper(tenant, signatory)
            helper.connect().use { channel ->
                channel.hello()
                mvc.get(MINE) { with(signatory) }.andExpect { jsonPath("$.items[0].status") { value("online") } }
                val analyzer = channel.send(AnalyzerMessage.of(UUID.randomUUID(), Instant.now(), byteArrayOf(1), emptyList(), emptyList()))
                channel.next<Ack>().second shouldBe Ack.failed(analyzer, "A signing_helper doesn't send analyzer.message messages")
                val toSign = listOf(SignRequest.ToSign.of(UUID.randomUUID(), byteArrayOf(1)))
                channel.send(SignRequest(UUID.randomUUID(), "Dr Fixture", "00", Instant.now(), toSign))
                channel.closeCode() shouldBe Channel.CLOSE_PROTOCOL_VIOLATION
            }
            devices.agent(tenant, labs.staff(tenant, StandardRole.LAB_ADMIN)).connect().use { channel ->
                channel.hello()
                val offered = channel.send(SigningCertificate("-----BEGIN CERTIFICATE-----"))
                val (_, ack) = channel.next<Ack>()
                ack.messageId shouldBe offered
                ack.outcome shouldBe Outcome.FAILED
            }
        }

        @Test
        @Verifies("REQ-CONN-008")
        fun `a signatory revokes their own helpers, the lab admin anyone's, and a deactivated account's go with it`() {
            val tenant = labs.tenants.create()
            val member = labs.tenants.addStaff(tenant, StandardRole.SIGNATORY)
            val signatory = labs.signIn.asStaff(tenant, member)
            val other = labs.signIn.asStaff(tenant, labs.tenants.addStaff(tenant, StandardRole.SIGNATORY))
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val first = devices.signingHelper(tenant, signatory, name = "Pathology room PC")
            val second = devices.signingHelper(tenant, signatory, name = "Home office laptop")
            val theirs = devices.signingHelper(tenant, other, name = "Their PC")

            mvc.get(MINE) { with(signatory) }.andExpect {
                jsonPath("$.lab") { value(tenant.slug) }
                jsonPath("$.items.length()") { value(2) }
            }
            mvc.get(HELPERS) { with(admin) }.andExpect { jsonPath("$.items.length()") { value(3) } }
            mvc.get(HELPERS) { with(signatory) }.andExpect { status { isForbidden() } }

            first.connect().use { channel ->
                channel.hello()
                revoke("$MINE/${theirs.deviceId}/revocation", signatory).andExpect { status { isNotFound() } }
                revoke("$MINE/${first.deviceId}/revocation", signatory).andExpect {
                    status { isOk() }
                    jsonPath("$.status") { value("revoked") }
                }
                channel.closeCode() shouldBe Channel.CLOSE_REVOKED
            }
            shouldThrowAny { first.connect().use { it.hello() } }
            revoke("$HELPERS/${theirs.deviceId}/revocation", admin).andExpect { jsonPath("$.status") { value("revoked") } }

            deactivate(labs.signIn.asAdmin(tenant), member.userId.value)
            await().atMost(WAIT).until {
                JsonPath.read<List<String>>(
                    mvc.get(HELPERS) { with(admin) }.andReturn().response.contentAsString,
                    "$.items[?(@.id == '${second.deviceId}')].status",
                ) == listOf("revoked")
            }
            labs.audited(tenant, "connect") shouldContainAll
                listOf("connect.signing-helper.revoked", "connect.signing-helper.revoked-with-account")
        }

        private fun pair(
            staff: RequestPostProcessor,
            code: String,
            name: String = "Pathology room PC",
        ): ResultActionsDsl =
            mvc.post(HELPERS) {
                with(staff)
                with(csrfToken())
                header("Idempotency-Key", UUID.randomUUID())
                contentType = MediaType.APPLICATION_JSON
                content = json.writeValueAsString(mapOf("code" to code, "name" to name))
            }

        private fun revoke(
            path: String,
            staff: RequestPostProcessor,
        ): ResultActionsDsl =
            mvc.put(path) {
                with(staff)
                with(csrfToken())
            }

        private fun deactivate(
            admin: RequestPostProcessor,
            user: UUID,
        ) {
            mvc
                .put("/api/v1/platform/staff/$user/status") {
                    with(admin)
                    with(csrfToken())
                    header("If-Match", "\"1\"")
                    contentType = MediaType.APPLICATION_JSON
                    content = """{"status": "deactivated"}"""
                }.andExpect { status { isOk() } }
        }

        private companion object {
            const val HELPERS = "/api/v1/connect/signing-helpers"
            const val MINE = "$HELPERS/mine"
            val WAIT: Duration = Duration.ofSeconds(10)
        }
    }
