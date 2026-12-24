package com.labos.labconnect.signer

import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.DeclineReason
import com.labos.connect.protocol.Heartbeat
import com.labos.connect.protocol.Hello
import com.labos.connect.protocol.Message
import com.labos.connect.protocol.Payload
import com.labos.connect.protocol.ProtocolVersions
import com.labos.connect.protocol.SignDeclined
import com.labos.connect.protocol.SignRequest
import com.labos.connect.protocol.SignResponse
import com.labos.connect.protocol.SigningCertificate
import com.labos.connect.protocol.TestReports
import com.labos.connect.protocol.Welcome
import com.labos.labconnect.common.DeviceCredentials
import com.labos.labconnect.common.DeviceKeys
import com.labos.labconnect.common.Outbox
import com.labos.labconnect.common.TestCa
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.security.Signature
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The signing helper's end of the channel, with a PKCS #12 file standing in for the DSC token (ADR-049). */
internal class SignerSessionTest {
    @TempDir
    lateinit var directory: Path

    private val clock = Clock.systemUTC()
    private val keys = TestTokens.newRsaKeys()
    private val ca = TestTokens.ca()
    private val certificate = TestTokens.signatory("FIXTURE SIGNATORY", keys.public, ca.first, ca.second)
    private val approver = ScriptedApprover()
    private val token by lazy {
        KeyStoreToken.file(TestTokens.write(directory.resolve("token.p12"), keys, listOf(certificate, ca.second), PIN), PIN, clock)
    }
    private val signer by lazy { Signer(token, approver, clock) }
    private val outbox = RecordingOutbox()

    @AfterEach
    fun close() = signer.close()

    @Test
    @Verifies("REQ-REPT-007")
    fun `it says hello, then offers the token's certificate once the cloud welcomes it, and again only for another`() {
        val session = session()
        session.opened()
        outbox.next().shouldBeInstanceOf<Hello>()
        session.received(message(welcome()))
        val offer = outbox.nextMessage()
        val offered = offer.payload.shouldBeInstanceOf<SigningCertificate>()
        DeviceKeys.certificates(offered.chain) shouldBe listOf(certificate, ca.second)
        session.received(message(Ack.done(offer.id)))
        approver.notices.last().text shouldBe "Your token's certificate is registered in Lab OS"

        session.beat()
        outbox.next() shouldBe Heartbeat
        outbox.nothingMore()
    }

    @Test
    @Verifies("REQ-REPT-010")
    fun `a batch is signed only with the PIN the signatory types, after showing the checksum Lab OS shows`() {
        val session = welcomed()
        val request = request()
        val sent = message(request)
        approver.answers.add(Approval.Approved("wrong".toCharArray()))
        approver.answers.add(Approval.Approved(PIN.copyOf()))
        session.received(sent)

        outbox.next() shouldBe Ack.done(sent.id)
        val response = outbox.next().shouldBeInstanceOf<SignResponse>()
        response.batchId shouldBe request.batchId
        DeviceKeys.certificates(response.certificate).single() shouldBe certificate
        response.signatures.zip(request.items).forEach { (signed, item) ->
            signed.reportId shouldBe item.reportId
            Signature.getInstance("SHA256withRSA").run {
                initVerify(certificate.publicKey)
                update(item.bytes())
                verify(signed.bytes())
            } shouldBe true
        }
        val (first, second) = approver.prompts
        first.checksum shouldBe request.checksum()
        first.reports shouldBe 2
        first.retry shouldBe null
        second.retry shouldBe "The token refused the PIN. Type it again."

        // Sent again, as after a reconnect, it isn't signed again.
        session.received(message(request))
        outbox.next().shouldBeInstanceOf<Ack>()
        outbox.nothingMore()
        approver.prompts.size shouldBe 2
    }

    @Test
    @Verifies("REQ-REPT-010")
    fun `a batch the signatory declines, one for another token, and one expired are declined with the reason`() {
        val session = welcomed()
        approver.answers.add(Approval.Declined)
        session.received(message(request()))
        outbox.next().shouldBeInstanceOf<Ack>()
        outbox.next().shouldBeInstanceOf<SignDeclined>().reason shouldBe DeclineReason.DECLINED

        session.received(message(request(fingerprint = "00".repeat(32))))
        outbox.next().shouldBeInstanceOf<Ack>()
        outbox.next().shouldBeInstanceOf<SignDeclined>().reason shouldBe DeclineReason.CERTIFICATE_NOT_FOUND

        session.received(message(request(expiresAt = Instant.now().minusSeconds(1))))
        outbox.next().shouldBeInstanceOf<Ack>()
        outbox.next().shouldBeInstanceOf<SignDeclined>().reason shouldBe DeclineReason.EXPIRED
        approver.prompts.size shouldBe 1
    }

    @Test
    @Verifies("REQ-REPT-010")
    fun `a batch with anything in it but reports for the token's certificate is declined whole, without asking for the PIN`() {
        val session = welcomed()
        val report = TestReports.toBeSigned(certificate)
        val another = TestTokens.signatory("ANOTHER SIGNATORY", keys.public, ca.first, ca.second)

        listOf("a document to sign".toByteArray(), TestReports.toBeSigned(another)).forEach { other ->
            session.received(message(request(data = listOf(report, other))))
            outbox.next().shouldBeInstanceOf<Ack>()
            outbox.next().shouldBeInstanceOf<SignDeclined>().reason shouldBe DeclineReason.NOT_A_REPORT
        }

        approver.prompts.shouldBeEmpty()
        approver.notices.last().text shouldBe "Lab OS sent something that isn't a report to sign, so nothing was signed"
    }

    @Test
    @Verifies("REQ-CONN-009")
    fun `an answer the cloud hasn't acknowledged goes again on the next connection, and not once it has`() {
        val session = welcomed()
        approver.answers.add(Approval.Declined)
        session.received(message(request()))
        outbox.next().shouldBeInstanceOf<Ack>()
        val answer = outbox.nextMessage()

        val next = RecordingOutbox()
        signer.connected(next)
        next.nextMessage().id shouldBe answer.id
        session.received(message(Ack.done(answer.id)))
        val after = RecordingOutbox()
        signer.connected(after)
        after.sent.shouldBeEmpty()
    }

    private fun session(): SignerSession {
        val device = DeviceKeys.newKeyPair()
        val deviceCa = TestCa()
        val credentials = DeviceCredentials(device, DeviceKeys.certificates(deviceCa.chain(device.public)))
        return SignerSession(outbox, signer, token, approver, credentials, {}, clock, "0.1.0-test")
    }

    private fun welcomed(): SignerSession =
        session().also { session ->
            session.opened()
            session.received(message(welcome()))
            outbox.next()
            val offer = outbox.nextMessage()
            session.received(message(Ack.done(offer.id)))
        }

    private fun welcome() = Welcome(ProtocolVersions.CURRENT, UUID.randomUUID(), Instant.now(), HEARTBEAT_SECONDS)

    private fun request(
        fingerprint: String = Signer.fingerprint(certificate),
        expiresAt: Instant = Instant.now().plusSeconds(300),
        data: List<ByteArray> = listOf(TestReports.toBeSigned(certificate), TestReports.toBeSigned(certificate)),
    ) = SignRequest(
        batchId = UUID.randomUUID(),
        signatory = "Dr Fixture Signatory",
        certificate = fingerprint,
        expiresAt = expiresAt,
        items = data.map { SignRequest.ToSign.of(UUID.randomUUID(), it) },
    )

    private fun message(payload: Payload) = Message(UUID.randomUUID(), ProtocolVersions.CURRENT, Instant.now(), payload)

    /** Answers prompts in order, and keeps what it was asked and told. */
    private class ScriptedApprover : Approver {
        val answers = LinkedBlockingQueue<Approval>()
        val prompts = mutableListOf<SignPrompt>()
        val notices = mutableListOf<Notice>()

        override fun approve(prompt: SignPrompt): Approval {
            prompts.add(prompt)
            return answers.poll(WAIT_SECONDS, TimeUnit.SECONDS) ?: Approval.TimedOut
        }

        override fun tell(notice: Notice) {
            notices.add(notice)
        }
    }

    /** What the helper sent, as the signing desk sends from its own thread. */
    private class RecordingOutbox : Outbox {
        val sent = LinkedBlockingQueue<Message>()

        fun nextMessage(): Message = checkNotNull(sent.poll(WAIT_SECONDS, TimeUnit.SECONDS)) { "Nothing was sent" }

        fun next(): Payload = nextMessage().payload

        fun nothingMore() {
            sent.poll(QUIET_MILLIS, TimeUnit.MILLISECONDS) shouldBe null
        }

        override fun send(
            payload: Payload,
            id: UUID,
        ) {
            sent.add(Message(id, ProtocolVersions.CURRENT, Instant.now(), payload))
        }

        override fun welcomed(heartbeat: Duration) = Unit

        override fun renewed() = Unit
    }

    private companion object {
        val PIN = "123456".toCharArray()
        const val HEARTBEAT_SECONDS = 30
        const val WAIT_SECONDS = 5L
        const val QUIET_MILLIS = 300L
    }
}
