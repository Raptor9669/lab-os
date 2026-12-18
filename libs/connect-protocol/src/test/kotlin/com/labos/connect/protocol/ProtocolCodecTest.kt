package com.labos.connect.protocol

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import java.util.UUID

class ProtocolCodecTest {
    private val codec = ProtocolCodec()

    @Test
    fun `every type of message reads back as it was written`() {
        Examples.messages.forEach { message ->
            codec.decode(codec.encode(message)) shouldBe message
        }
        MessageType.entries.toSet() shouldBe Examples.messages.map { it.type }.toSet()
    }

    @Test
    fun `a payload kept as JSON reads back as the payload it was`() {
        Examples.payloads.filter { it != Heartbeat }.forEach { payload ->
            codec.payload(MessageType.of(payload), codec.write(payload)) shouldBe payload
        }
        shouldThrow<ProtocolViolation> { codec.payload(MessageType.ORDER_CACHE, "[]") }
    }

    @Test
    fun `the envelope carries the type, the version and the sender's time, and a print job its commands in base64`() {
        val print = Examples.messages.single { it.payload is Print }

        val text = codec.encode(print)

        text shouldContain """"type":"print""""
        text shouldContain """"v":1"""
        text shouldContain """"sentAt":"2026-12-15T05:30:00Z""""
        text shouldContain """"data":"XlhBXkZETGFiZWxeRlNeWFo=""""
        (codec.decode(text) as Message).payload.shouldBeInstanceOf<Print>().bytes().decodeToString() shouldBe "^XA^FDLabel^FS^XZ"
    }

    @Test
    @Verifies("REQ-CONN-004")
    fun `a newer peer's fields are ignored, and its new types are read as unknown rather than refused`() {
        val id = UUID.fromString("01972b4e-6b1d-7c4e-9a10-3f2b1c0d9e8a")

        val newer =
            codec.decode(
                """{"id":"$id","type":"ack","v":2,"sentAt":"2026-12-15T05:30:00Z","flags":["x"],
                   "payload":{"messageId":"$id","outcome":"done","printedAt":"2026-12-15T05:30:01Z"}}""",
            )
        val unknown = codec.decode("""{"id":"$id","type":"analyzer.result","v":2,"sentAt":"2026-12-15T05:30:00Z","payload":{}}""")

        newer shouldBe Message(id, 2, Examples.sentAt, Ack.done(id))
        unknown shouldBe UnknownMessage(id, "analyzer.result", 2)
    }

    @Test
    @Verifies("REQ-CONN-004")
    fun `the newest version both sides speak is agreed, and none when they share none`() {
        ProtocolVersions.agree(listOf(1, 2, 3)) shouldBe ProtocolVersions.CURRENT
        ProtocolVersions.agree(listOf(ProtocolVersions.CURRENT)) shouldBe ProtocolVersions.CURRENT
        ProtocolVersions.agree(listOf(0, 99)) shouldBe null
        ProtocolVersions.agree(emptyList()) shouldBe null
    }

    @Test
    fun `text that isn't a message is refused as a protocol violation`() {
        val id = "01972b4e-6b1d-7c4e-9a10-3f2b1c0d9e8a"
        val at = "2026-12-15T05:30:00Z"

        listOf(
            "not json" to "Not JSON",
            "[]" to "a JSON object",
            """{"type":"heartbeat","v":1,"sentAt":"$at","payload":{}}""" to "id is missing",
            """{"id":"x","type":"heartbeat","v":1,"sentAt":"$at","payload":{}}""" to "id is not a UUID",
            """{"id":"$id","type":"heartbeat","v":"1","sentAt":"$at","payload":{}}""" to "v is not a version",
            """{"id":"$id","type":"heartbeat","v":1,"sentAt":"yesterday","payload":{}}""" to "sentAt is not a time",
            """{"id":"$id","type":"heartbeat","v":1,"sentAt":"$at","payload":[]}""" to "payload is not an object",
            """{"id":"$id","type":"ack","v":1,"sentAt":"$at","payload":{"outcome":"done"}}""" to "Not a ack payload",
            """{"id":"$id","type":"ack","v":1,"sentAt":"$at","payload":{"messageId":"$id","outcome":"maybe"}}""" to "Not a ack payload",
            """{"id":"$id","type":"print","v":1,"sentAt":"$at","payload":{"printer":{"host":"p","port":0},"data":"eA=="}}""" to
                "Not a print payload",
            """{"id":"$id","type":"print.document","v":1,"sentAt":"$at","payload":{"queue":"q","copies":9,"data":"eA=="}}""" to
                "Not a print.document payload",
        ).forEach { (text, reason) ->
            shouldThrow<ProtocolViolation> { codec.decode(text) }.message shouldContain reason
        }
    }

    @Test
    fun `an enrolment request and its response read back as they were written`() {
        codec.read(codec.write(Examples.enrolmentRequest), EnrolmentRequest::class.java) shouldBe Examples.enrolmentRequest
        Examples.enrolmentResponses.forEach { response ->
            codec.read(codec.write(response), EnrolmentResponse::class.java) shouldBe response
        }
        shouldThrow<ProtocolViolation> { codec.read("""{"lab":"demo"}""", EnrolmentRequest::class.java) }
    }

    @Test
    fun `a failure's reason is cut to its limit, and only a failure has one`() {
        val id = UUID.fromString("01972b4e-6b1d-7c4e-9a10-3f2b1c0d9e8a")

        Ack.failed(id, "x".repeat(Ack.MAX_REASON_LENGTH + 1)).reason?.length shouldBe Ack.MAX_REASON_LENGTH
        shouldThrow<IllegalArgumentException> { Ack(id, Outcome.DONE, "but why") }
    }

    @Test
    @Verifies("REQ-REPT-010")
    fun `a batch's checksum is worked out from what it signs, in order, and shown as four groups of hex`() {
        val first = byteArrayOf(1, 2, 3)
        val second = byteArrayOf(4, 5)
        val sha256 = { bytes: ByteArray -> java.security.MessageDigest.getInstance("SHA-256").digest(bytes) }
        val expected = sha256(sha256(first) + sha256(second))

        val shown = SignChecksum.of(listOf(first, second))

        shown shouldBe SignChecksum.shown(expected)
        shown shouldBe java.util.HexFormat.of().withUpperCase().formatHex(expected, 0, 8).chunked(4).joinToString("-")
        shown.matches(Regex("^[0-9A-F]{4}(-[0-9A-F]{4}){3}$")) shouldBe true
        SignChecksum.of(listOf(second, first)) shouldNotBe shown
        Examples.payloads.filterIsInstance<SignRequest>().single().checksum() shouldBe
            SignChecksum.of(listOf(byteArrayOf(1, 2, 3), byteArrayOf(4, 5)))
    }

    @Test
    @Verifies("REQ-CONN-009")
    fun `signing messages pass only between the cloud and signing helpers, and printing and analyzers only agents`() {
        val helperOnly = MessageType.entries.filter { it.devices == setOf(DeviceKind.SIGNING_HELPER) }.toSet()
        val agentOnly = MessageType.entries.filter { it.devices == setOf(DeviceKind.AGENT) }.toSet()

        helperOnly shouldBe
            setOf(MessageType.SIGNING_CERTIFICATE, MessageType.SIGN_REQUEST, MessageType.SIGN_RESPONSE, MessageType.SIGN_DECLINED)
        agentOnly shouldBe
            setOf(
                MessageType.PRINT,
                MessageType.PRINT_DOCUMENT,
                MessageType.ANALYZERS,
                MessageType.ORDER_CACHE,
                MessageType.ANALYZER_MESSAGE,
            )
        (MessageType.entries.toSet() - helperOnly - agentOnly).forEach { it.devices shouldBe DeviceKind.entries.toSet() }
    }

    @Test
    fun `a sign request signs each report once, and a decline's detail is kept short`() {
        val report = UUID.fromString("01972b4e-0000-7000-8000-0000000000a1")

        shouldThrow<IllegalArgumentException> {
            SignRequest(report, "Dr Asha Verma", "0f".repeat(32), Examples.sentAt, emptyList())
        }
        shouldThrow<IllegalArgumentException> {
            val twice = listOf(SignRequest.ToSign.of(report, byteArrayOf(1)), SignRequest.ToSign.of(report, byteArrayOf(2)))
            SignRequest(report, "Dr Asha Verma", "0f".repeat(32), Examples.sentAt, twice)
        }
        shouldThrow<IllegalArgumentException> { SignDeclined(report, DeclineReason.TOKEN_FAILED, "x".repeat(501)) }
    }
}
