package com.labos.connect.internal.channel

import com.jayway.jsonpath.JsonPath
import com.labos.connect.DocumentTooLarge
import com.labos.connect.PrintJobId
import com.labos.connect.PrinterId
import com.labos.connect.Printing
import com.labos.connect.internal.app.ExpirePrintJob
import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.CertificateIssued
import com.labos.connect.protocol.CertificateRequest
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.Heartbeat
import com.labos.connect.protocol.Hello
import com.labos.connect.protocol.Print
import com.labos.connect.protocol.PrintDocument
import com.labos.connect.protocol.ProtocolVersions
import com.labos.platform.DeviceId
import com.labos.platform.ResourceNotFound
import com.labos.platform.StandardRole
import com.labos.test.IntegrationTest
import com.labos.test.TestAgent
import com.labos.test.TestChannel
import com.labos.test.TestDatabase
import com.labos.test.TestDevices
import com.labos.test.TestLabs
import com.labos.test.TestTenant
import com.labos.test.asAdmin
import com.labos.test.csrfToken
import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.awaitility.Awaitility.await
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import org.springframework.test.web.servlet.request.RequestPostProcessor
import org.springframework.transaction.support.TransactionTemplate
import java.io.IOException
import java.math.BigInteger
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocketHandshakeException
import java.nio.charset.StandardCharsets
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.UUID

/** The channel, as an agent sees it: mutual TLS on its own port, hello, jobs, acknowledgements and renewal (ADR-042). */
@IntegrationTest
internal class ChannelTest
    @Autowired
    constructor(
        private val mvc: MockMvc,
        private val labs: TestLabs,
        private val devices: TestDevices,
        private val printing: Printing,
        private val sessions: DeviceSessions,
        private val connector: ChannelConnector,
        private val expirePrintJob: ExpirePrintJob,
        private val transactions: TransactionTemplate,
        @param:LocalServerPort private val serverPort: Int,
    ) {
        @Test
        @Verifies("REQ-CONN-002", "REQ-CONN-005")
        fun `an enrolled device connects with its certificate, says hello, and is online`() {
            val (tenant, admin) = lab()
            val agent = devices.agent(tenant, admin)

            agent.connect().use { channel ->
                val welcome = channel.hello(sentAt = Instant.now() - Duration.ofMinutes(2))
                welcome.protocolVersion shouldBe ProtocolVersions.CURRENT
                welcome.deviceId shouldBe agent.deviceId
                welcome.heartbeatSeconds shouldBe HEARTBEAT_SECONDS
                channel.send(Heartbeat)

                mvc.get(DEVICES) { with(admin) }.andExpect {
                    jsonPath("$.items[0].status") { value("online") }
                    jsonPath("$.items[0].agentVersion") { value("0.1.0-test") }
                    jsonPath("$.items[0].lastSeenAt") { exists() }
                }
                val offset =
                    JsonPath.read<Int>(
                        mvc.get(DEVICES) {
                            with(admin)
                        }.andReturn().response.contentAsString,
                        "$.items[0].clockOffsetSeconds",
                    )
                (offset in CLOCK_OFFSET_SECONDS - 2..CLOCK_OFFSET_SECONDS + 2) shouldBe true
            }
        }

        @Test
        @Verifies("REQ-CONN-003")
        fun `a job goes to its device once its transaction commits, and the acknowledgement says how it went`() {
            val (tenant, admin) = lab()
            val agent = devices.agent(tenant, admin)
            val printer = devices.printer(admin, agent.deviceId)

            agent.connect().use { channel ->
                channel.hello()
                tenant.asAdmin {
                    transactions.executeWithoutResult { status ->
                        printing.print(PrinterId(printer), COMMANDS)
                        status.setRollbackOnly()
                    }
                }
                channel.messageWithin(QUIET) shouldBe null

                val printed = print(tenant, printer)
                val (message, job) = channel.next<Print>()
                message.id shouldBe printed.value
                job.printer.toString() shouldBe "192.168.1.50:9100"
                job.bytes() shouldBe COMMANDS
                jobStatus(admin, printed) shouldBe "waiting"

                channel.send(Ack.done(message.id))
                eventuallyStatus(admin, printed, "printed")
                channel.send(Ack.failed(message.id, "Paper out"))

                val failed = print(tenant, printer)
                channel.next<Print>().first.id shouldBe failed.value
                channel.send(Ack.failed(failed.value, "Paper out"))
                eventuallyStatus(admin, failed, "failed")
                mvc.get("$PRINT_JOBS/${failed.value}") { with(admin) }.andExpect {
                    jsonPath("$.reason") { value("Paper out") }
                    jsonPath("$.printer.name") { value("Desk label printer") }
                    jsonPath("$.completedAt") { exists() }
                }
                jobStatus(admin, printed) shouldBe "printed"
            }
        }

        @Test
        @Verifies("REQ-CONN-003", "REQ-CONN-010")
        fun `a document job goes to its device with its queue, tray and copies, and only a report printer takes one`() {
            val (tenant, admin) = lab()
            val agent = devices.agent(tenant, admin)
            val label = devices.printer(admin, agent.deviceId)
            val report = devices.reportPrinter(admin, agent.deviceId)

            agent.connect().use { channel ->
                channel.hello()
                val printed = tenant.asAdmin { checkNotNull(transactions.execute { printing.printDocument(PrinterId(report), PDF, 2) }) }
                val (message, job) = channel.next<PrintDocument>()
                message.id shouldBe printed.value
                job.queue shouldBe "Reception laser"
                job.tray shouldBe "Tray 2"
                job.copies shouldBe 2
                job.bytes() shouldBe PDF
                channel.send(Ack.done(message.id))
                eventuallyStatus(admin, printed, "printed")
            }

            // Refusals mark the transaction to roll back, so it never commits.
            tenant.asAdmin {
                transactions.executeWithoutResult { status ->
                    status.setRollbackOnly()
                    printing.reportPrinter(PrinterId(report))?.name shouldBe "Reception laser"
                    printing.reportPrinter(PrinterId(label)) shouldBe null
                    printing.printer(PrinterId(report)) shouldBe null
                    shouldThrow<ResourceNotFound> { printing.printDocument(PrinterId(label), PDF, 1) }
                    shouldThrow<ResourceNotFound> { printing.print(PrinterId(report), COMMANDS) }
                    shouldThrow<DocumentTooLarge> {
                        printing.printDocument(PrinterId(report), ByteArray(PrintDocument.MAX_PDF_BYTES + 1), 1)
                    }
                }
            }
        }

        @Test
        @Verifies("REQ-CONN-003")
        fun `a job not acknowledged is sent again, one waits for its device to say hello, and one not taken in time expires`() {
            val (tenant, admin) = lab()
            val agent = devices.agent(tenant, admin)
            val printer = devices.printer(admin, agent.deviceId)
            val waiting = print(tenant, printer)

            agent.connect().use { channel ->
                channel.hello()
                channel.next<Print>().first.id shouldBe waiting.value
                TestDatabase.executeAsOwner(
                    "update connect.print_job set sent_at = sent_at - interval '1 minute' where id = '${waiting.value}'",
                )
                sessions.wake(DeviceId(agent.deviceId))
                channel.next<Print>().first.id shouldBe waiting.value
            }

            val late = print(tenant, printer)
            expirePrintJob.expire(tenant.tenantId, PrintJobId(late.value)) shouldBe false
            TestDatabase.executeAsOwner("update connect.print_job set expires_at = now() - interval '1 second' where id = '${late.value}'")
            expirePrintJob.expire(tenant.tenantId, PrintJobId(late.value)) shouldBe true
            expirePrintJob.expire(tenant.tenantId, PrintJobId(late.value)) shouldBe false
            mvc.get("$PRINT_JOBS/${late.value}") { with(admin) }.andExpect {
                jsonPath("$.status") { value("expired") }
                jsonPath("$.reason") { value("The device didn't take the job in time") }
            }
            mvc.get("$PRINT_JOBS/${late.value}") { with(labs.staff(labs.tenants.create(), StandardRole.LAB_ADMIN)) }.andExpect {
                status { isNotFound() }
            }
        }

        @Test
        @Verifies("REQ-CONN-004", "REQ-CONN-005")
        fun `a certificate request sent twice is answered once, and the renewed certificate replaces the old one`() {
            val (tenant, admin) = lab()
            val agent = devices.agent(tenant, admin)
            val keys = TestAgent.newKeys()

            val renewed =
                agent.connect().use { channel ->
                    channel.hello()
                    val request = channel.send(CertificateRequest(TestAgent.certificateRequest(keys)))
                    val (_, issued) = channel.next<CertificateIssued>()
                    issued.requestId shouldBe request
                    channel.next<Ack>().second shouldBe Ack.done(request)
                    channel.send(CertificateRequest(TestAgent.certificateRequest(keys)), id = request)
                    channel.next<Ack>().second shouldBe Ack.done(request)
                    channel.send(CertificateRequest("not a request")).let { bad ->
                        val (_, ack) = channel.next<Ack>()
                        ack.messageId shouldBe bad
                        ack.reason shouldNotBe null
                    }
                    agent.renewed(keys, TestAgent.certificates(issued.certificate))
                }
            renewed.chain.first().serialNumber shouldNotBe agent.chain.first().serialNumber

            renewed.connect().use { it.hello().deviceId shouldBe agent.deviceId }
            refused { agent.connect() }
            renewed.connect().use { it.hello() }
            labs.audited(tenant, "connect.device").count { it == "connect.device.certificate-issued" } shouldBe 1
        }

        @Test
        @Verifies("REQ-CONN-004")
        fun `a device that speaks no common version, or breaks the protocol, is closed`() {
            val (tenant, admin) = lab()
            val agent = devices.agent(tenant, admin)

            agent.connect().use { channel ->
                channel.send(Hello("9.0.0", listOf(NEWER_VERSION)), version = NEWER_VERSION)
                channel.closeCode() shouldBe Channel.CLOSE_NO_COMMON_VERSION
            }
            agent.connect().use { channel ->
                channel.send(Heartbeat)
                channel.closeCode() shouldBe Channel.CLOSE_PROTOCOL_VIOLATION
            }
            agent.connect().use { channel ->
                channel.sendText("not json")
                channel.closeCode() shouldBe Channel.CLOSE_PROTOCOL_VIOLATION
            }
            agent.connect().use { channel ->
                channel.hello()
                val unknown = UUID.randomUUID()
                channel.sendText("""{"id":"$unknown","type":"analyzer.result","v":1,"sentAt":"${Instant.now()}","payload":{}}""")
                val (_, ack) = channel.next<Ack>()
                ack.messageId shouldBe unknown
                ack.reason.orEmpty() shouldContain "analyzer.result"
                agent.connect().use { second ->
                    second.hello()
                    channel.closeCode() shouldBe Channel.CLOSE_REPLACED
                }
            }
        }

        @Test
        @Verifies("REQ-CONN-002", "REQ-CONN-003")
        fun `revoking a device closes its channel, expires its jobs and refuses it from then on`() {
            val (tenant, admin) = lab()
            val agent = devices.agent(tenant, admin)
            val printer = devices.printer(admin, agent.deviceId)

            agent.connect().use { channel ->
                channel.hello()
                val job = print(tenant, printer)
                channel.next<Print>()
                mvc.put("$DEVICES/${agent.deviceId}/revocation") {
                    with(admin)
                    with(csrfToken())
                }.andExpect { status { isOk() } }
                channel.closeCode() shouldBe Channel.CLOSE_REVOKED
                mvc.get("$PRINT_JOBS/${job.value}") { with(admin) }.andExpect {
                    jsonPath("$.status") { value("expired") }
                    jsonPath("$.reason") { value("The device was revoked") }
                }
            }
            refused { agent.connect() }
        }

        @Test
        @Verifies("REQ-CONN-002")
        fun `the channel's port serves only the channel, and the channel is on no other port`() {
            val (tenant, admin) = lab()
            val agent = devices.agent(tenant, admin)
            val channelPort = checkNotNull(connector.port())
            agent.channelUrl.port shouldBe channelPort

            agent.client().use { client ->
                client.send(
                    get("https://localhost:$channelPort/api/v1/platform/session"),
                    HttpResponse.BodyHandlers.discarding(),
                ).statusCode() shouldBe
                    NOT_FOUND
                client.send(
                    get("https://localhost:$channelPort/actuator/health"),
                    HttpResponse.BodyHandlers.discarding(),
                ).statusCode() shouldNotBe
                    NOT_FOUND
            }
            refused(NOT_FOUND) { agent.connect(URI("ws://localhost:$serverPort${Channel.PATH}")) }
            mvc.get(Channel.PATH).andExpect { status { isNotFound() } }

            // A device with no certificate, or one the device CA didn't sign, gets no further than TLS.
            shouldThrow<IOException> { stranger(agent).connect() }
        }

        private fun lab(): Pair<TestTenant, RequestPostProcessor> {
            val tenant = labs.tenants.create()
            return tenant to labs.staff(tenant, StandardRole.LAB_ADMIN)
        }

        private fun print(
            tenant: TestTenant,
            printer: UUID,
        ): PrintJobId = tenant.asAdmin { checkNotNull(transactions.execute { printing.print(PrinterId(printer), COMMANDS) }) }

        private fun jobStatus(
            staff: RequestPostProcessor,
            job: PrintJobId,
        ): String = JsonPath.read(mvc.get("$PRINT_JOBS/${job.value}") { with(staff) }.andReturn().response.contentAsString, "$.status")

        private fun eventuallyStatus(
            staff: RequestPostProcessor,
            job: PrintJobId,
            status: String,
        ) {
            await().atMost(WAIT).until { jobStatus(staff, job) == status }
        }

        /** Says the server refused the channel [connect] opens, with [status]. */
        private fun refused(
            status: Int = FORBIDDEN,
            connect: () -> TestChannel,
        ) {
            shouldThrow<WebSocketHandshakeException> { connect().close() }.response.statusCode() shouldBe status
        }

        private fun get(url: String): HttpRequest = HttpRequest.newBuilder(URI(url)).GET().build()

        /** A device of no lab's: a key and a certificate it signed itself. */
        private fun stranger(agent: TestAgent): TestAgent {
            val keys = TestAgent.newKeys()
            val name = X500Name("CN=${agent.deviceId}")
            val now = Instant.now()
            val builder =
                JcaX509v3CertificateBuilder(name, BigInteger.ONE, Date.from(now), Date.from(now + Duration.ofDays(1)), name, keys.public)
            val certificate: X509Certificate =
                JcaX509CertificateConverter().getCertificate(builder.build(JcaContentSignerBuilder("SHA256withECDSA").build(keys.private)))
            return TestAgent(agent.deviceId, keys, listOf(certificate), agent.trust, agent.channelUrl)
        }

        private companion object {
            const val DEVICES = "/api/v1/connect/devices"
            const val PRINT_JOBS = "/api/v1/connect/print-jobs"
            const val HEARTBEAT_SECONDS = 30
            const val CLOCK_OFFSET_SECONDS = 120
            const val NEWER_VERSION = 9
            const val NOT_FOUND = 404
            const val FORBIDDEN = 403
            val QUIET: Duration = Duration.ofSeconds(1)
            val WAIT: Duration = Duration.ofSeconds(10)
            val COMMANDS = "^XA^FDTEST^FS^XZ".toByteArray(StandardCharsets.US_ASCII)
            val PDF = "%PDF-1.7 report".toByteArray(StandardCharsets.US_ASCII)
        }
    }
