package com.labos.connect.internal.channel

import com.labos.connect.PresenceEvidence
import com.labos.connect.SigningHelpers
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.EnrolmentResponse
import com.labos.connect.protocol.ProtocolCodec
import com.labos.platform.DeviceId
import com.labos.platform.StandardRole
import com.labos.platform.TenantContext
import com.labos.test.IntegrationTest
import com.labos.test.TestAgent
import com.labos.test.TestDevices
import com.labos.test.TestLabs
import com.labos.test.TestTenant
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.TestPropertySource
import java.net.URI
import java.net.URLEncoder
import java.net.http.WebSocketHandshakeException
import java.nio.charset.StandardCharsets

/**
 * The channel behind the mutual-TLS load balancer (guide §11.2, ADR-042): plain HTTP on its own
 * port, with the device's certificate in the balancer's header, which is read on that port only.
 */
@IntegrationTest
@TestPropertySource(
    properties = [
        "labos.connect.channel.client-certificate=header",
        "labos.connect.channel.public-url=$PUBLIC_URL",
    ],
)
internal class HeaderChannelTest
    @Autowired
    constructor(
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val connector: ChannelConnector,
        private val signingHelpers: SigningHelpers,
        @param:LocalServerPort private val serverPort: Int,
    ) {
        private val codec = ProtocolCodec()

        @Test
        @Verifies("REQ-CONN-002")
        fun `a device connects with the certificate the load balancer passes on, on the channel's port only`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val keys = TestAgent.newKeys()
            val enrolled =
                codec.read(
                    devices
                        .enrol(tenant.slug, devices.enrolmentCode(admin, tenant.siteId), keys)
                        .andExpect { status { isCreated() } }
                        .andReturn()
                        .response.contentAsString,
                    EnrolmentResponse::class.java,
                )
            enrolled.channelUrl shouldBe PUBLIC_URL
            enrolled.channelTrust shouldBe null
            val agent = TestAgent(enrolled.deviceId, keys, TestAgent.certificates(enrolled.certificate), null, URI(PUBLIC_URL))
            val channel = URI("ws://localhost:${connector.port()}${Channel.PATH}")

            agent.connectWithHeader(channel).use { it.hello().deviceId shouldBe agent.deviceId }

            refused(FORBIDDEN) { agent.connectWithHeader(channel, certificate = "") }
            refused(FORBIDDEN) { agent.connectWithHeader(channel, certificate = "%zz-not-pem") }
            refused(FORBIDDEN) {
                agent.connectWithHeader(channel, certificate = URLEncoder.encode(TestAgent.pem(agent.chain.last()), StandardCharsets.UTF_8))
            }
            // The header means nothing on the main port, where anyone could send it.
            refused(NOT_FOUND) { agent.connectWithHeader(URI("ws://localhost:$serverPort${Channel.PATH}")) }
        }

        @Test
        @Verifies("REQ-REPT-011")
        fun `a helper is at a site when it connects from the address one of the site's online PCs connects from`() {
            val tenant = labs.tenants.create()
            val admin = labs.staff(tenant, StandardRole.LAB_ADMIN)
            val signatory = labs.signIn.asStaff(tenant, labs.tenants.addStaff(tenant, StandardRole.SIGNATORY))
            val channel = URI("ws://localhost:${connector.port()}${Channel.PATH}")
            val sitePc = devices.agent(tenant, admin)
            val helper = devices.signingHelper(tenant, signatory)

            sitePc.connectWithHeader(channel, forwardedFor = "198.51.100.7, $SITE_ADDRESS").use { pc ->
                pc.hello()
                helper.connectWithHeader(channel, forwardedFor = "203.0.113.99").use { it.hello() }
                presence(tenant, helper) shouldBe null
                // Only the load balancer's own entry, the last, is believed: the rest the device could have sent.
                helper.connectWithHeader(channel, forwardedFor = "$SITE_ADDRESS, not-an-address").use { it.hello() }
                presence(tenant, helper) shouldBe null
                helper.connectWithHeader(channel, forwardedFor = "10.0.0.5, $SITE_ADDRESS").use { it.hello() }
                val evidence = checkNotNull(presence(tenant, helper))
                evidence.agentId shouldBe DeviceId(sitePc.deviceId)
                evidence.address shouldBe SITE_ADDRESS
            }
        }

        private fun presence(
            tenant: TestTenant,
            helper: TestAgent,
        ): PresenceEvidence? = TenantContext.runAs(tenant.tenantId) { signingHelpers.presence(DeviceId(helper.deviceId), tenant.siteId) }

        private fun refused(
            status: Int,
            connect: () -> AutoCloseable,
        ) {
            shouldThrow<WebSocketHandshakeException> { connect().close() }.response.statusCode() shouldBe status
        }

        private companion object {
            const val FORBIDDEN = 403
            const val NOT_FOUND = 404
            const val SITE_ADDRESS = "203.0.113.20"
        }
    }

private const val PUBLIC_URL = "wss://connect.example.invalid/connect/v1/channel"
