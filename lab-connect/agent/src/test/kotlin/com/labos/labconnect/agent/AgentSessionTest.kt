package com.labos.labconnect.agent

import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.CertificateIssued
import com.labos.connect.protocol.CertificateRequest
import com.labos.connect.protocol.Hello
import com.labos.connect.protocol.Message
import com.labos.connect.protocol.Outcome
import com.labos.connect.protocol.Payload
import com.labos.connect.protocol.Print
import com.labos.connect.protocol.PrinterAddress
import com.labos.connect.protocol.ProtocolVersions
import com.labos.connect.protocol.UnknownMessage
import com.labos.connect.protocol.Welcome
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.ConnectException
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** The agent's end of the protocol, apart from the socket (ADR-042). */
internal class AgentSessionTest {
    @TempDir
    lateinit var directory: Path

    private val clock = Clock.systemUTC()
    private val ca = TestCa()

    @Test
    fun `the agent says hello first, in every version it speaks`() {
        val (session, outbox) = session(TcpPrinters())
        session.opened()
        outbox.sent.single().second shouldBe Hello("test", ProtocolVersions.SUPPORTED)
    }

    @Test
    @Verifies("REQ-CONN-006")
    fun `a job's commands go to its printer unchanged, and a job sent again is acknowledged without printing it again`() {
        FakePrinter().use { printer ->
            val (session, outbox) = session(TcpPrinters())
            session.received(welcome())
            val job = UUID.randomUUID()
            val commands = "^XA^FDTEST^FS^XZ".toByteArray()

            session.received(message(Print.of(printer.address, commands), job))
            session.received(message(Print.of(printer.address, commands), job))
            printer.awaitJobs(1).single() shouldBe commands
            outbox.payloads() shouldContainExactly listOf(Ack.done(job), Ack.done(job))

            // Nor after a restart.
            val (restarted, after) = session(TcpPrinters())
            restarted.received(welcome())
            restarted.received(message(Print.of(printer.address, commands), job))
            after.payloads() shouldContainExactly listOf(Ack.done(job))
            Thread.sleep(QUIET_MS)
            printer.jobs.size shouldBe 1
        }
    }

    @Test
    @Verifies("REQ-CONN-006")
    fun `a printer that can't be reached fails the job with the reason, once`() {
        val (session, outbox) = session(PrinterPort { _, _ -> throw ConnectException("Connection refused") })
        session.received(welcome())
        val job = UUID.randomUUID()
        val unreachable = PrinterAddress("192.168.1.50", 9100)

        session.received(message(Print.of(unreachable, byteArrayOf(1)), job))
        session.received(message(Print.of(unreachable, byteArrayOf(1)), job))
        val (first, again) = outbox.payloads().map { it as Ack }
        first.outcome shouldBe Outcome.FAILED
        first.reason.orEmpty() shouldContain "192.168.1.50:9100"
        again shouldBe first
    }

    @Test
    fun `nothing prints before the welcome, and a type the agent doesn't know is acknowledged as failed`() {
        var printed = 0
        val (session, outbox) = session(PrinterPort { _, _ -> printed++ })
        session.received(message(Print.of(PrinterAddress("127.0.0.1", 9100), byteArrayOf(1))))
        printed shouldBe 0
        outbox.sent.shouldBeEmpty()

        val unknown = UUID.randomUUID()
        session.received(UnknownMessage(unknown, "analyzer.order", 1))
        (outbox.payloads().single() as Ack).let {
            it.messageId shouldBe unknown
            it.outcome shouldBe Outcome.FAILED
        }
    }

    @Test
    @Verifies("REQ-CONN-005")
    fun `a certificate with less than 30 days left is renewed, and the next connection uses the new one`() {
        val home = home(lifetime = Duration.ofDays(29))
        val (session, outbox) = session(TcpPrinters(), home)
        session.received(welcome())
        val (request, payload) = outbox.sent.single()
        payload.shouldBeInstanceOf<CertificateRequest>()
        outbox.welcomedWith shouldBe Duration.ofSeconds(HEARTBEAT)

        val renewedKey = TestCa.publicKeyOf(payload.csr)
        session.received(message(CertificateIssued(request, ca.chain(renewedKey))))
        outbox.renewed shouldBe true
        home.credentials().keys.public shouldBe renewedKey
        home.credentials().expiresAt.isAfter(Instant.now() + Duration.ofDays(89)) shouldBe true

        session.beat()
        outbox.payloads().filterIsInstance<CertificateRequest>().size shouldBe 1
    }

    @Test
    @Verifies("REQ-CONN-005")
    fun `a certificate with time left isn't renewed, and one for another request is ignored`() {
        val home = home()
        val before = home.credentials().certificate
        val (session, outbox) = session(TcpPrinters(), home)
        session.received(welcome())
        session.beat()
        outbox.payloads().filterIsInstance<CertificateRequest>().shouldBeEmpty()

        session.received(message(CertificateIssued(UUID.randomUUID(), ca.chain(DeviceKeys.newKeyPair().public))))
        outbox.renewed shouldBe false
        home.credentials().certificate shouldBe before
    }

    private fun home(lifetime: Duration = Duration.ofDays(90)): AgentHome {
        val keys = DeviceKeys.newKeyPair()
        return AgentHome(directory.resolve("home")).also {
            it.save(DeviceCredentials(keys, DeviceKeys.certificates(ca.chain(keys.public, lifetime))))
        }
    }

    private fun session(
        printers: PrinterPort,
        home: AgentHome = home(),
    ): Pair<AgentSession, RecordingOutbox> {
        val outbox = RecordingOutbox()
        val handled = HandledJobs(directory.resolve("handled-jobs.jsonl"), clock)
        return AgentSession(outbox, home, home.credentials(), printers, handled, clock, "test") to outbox
    }

    private fun welcome() = message(Welcome(ProtocolVersions.CURRENT, UUID.randomUUID(), Instant.now(), HEARTBEAT.toInt()))

    private fun message(
        payload: Payload,
        id: UUID = UUID.randomUUID(),
    ) = Message(id, ProtocolVersions.CURRENT, Instant.now(), payload)

    private class RecordingOutbox : Outbox {
        val sent = mutableListOf<Pair<UUID, Payload>>()
        var welcomedWith: Duration? = null
        var renewed = false

        fun payloads(): List<Payload> = sent.map { it.second }

        override fun send(
            payload: Payload,
            id: UUID,
        ) {
            sent.add(id to payload)
        }

        override fun welcomed(heartbeat: Duration) {
            welcomedWith = heartbeat
        }

        override fun renewed() {
            renewed = true
        }
    }

    private companion object {
        const val HEARTBEAT = 30L
        const val QUIET_MS = 300L
    }
}
