package com.labos.connect.protocol

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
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
}
