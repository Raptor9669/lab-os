package com.labos.astm

import com.labos.testkit.Verifies
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.time.Duration
import java.time.Instant

/** A line that hands out [replies], a null for a reply that never comes, and keeps what is written. */
private class ScriptedLine(
    vararg replies: Int?,
) : Line {
    private val replies = ArrayDeque(replies.toList())
    private val written = ByteArrayOutputStream()

    val sent: String get() = ControlText.write(written.toByteArray())

    override fun read(timeout: Duration): Int? = if (replies.isEmpty()) throw EOFException() else replies.removeFirst()

    override fun write(bytes: ByteArray) = written.write(bytes)
}

@Verifies("REQ-INST-001")
class Lis01ReceiverTest {
    private val line = ScriptedLine()
    private val receiver = Lis01Receiver(line)
    private var now = Instant.parse("2026-12-15T04:00:00Z")

    private fun feed(text: String): Received? {
        var received: Received? = null
        ControlText.read(text).forEach { byte -> receiver.accept(byte.toInt() and 0xFF, now)?.let { received = it } }
        return received
    }

    private fun frame(
        number: Int,
        text: String,
        last: Boolean = true,
    ) = ControlText.write(Frame(number, text, last).bytes())

    @Test
    fun `it answers ENQ and each good frame with ACK, and gives the message back at EOT`() {
        feed("<ENQ>") shouldBe null
        feed(frame(1, "H|\\^&\r") + frame(2, "R|1|^^^WBC|7.5\r") + frame(3, "L|1|N\r"))
        val received = feed("<EOT>").shouldNotBeNull()

        line.sent shouldBe "<ACK><ACK><ACK><ACK>"
        received.text shouldBe "H|\\^&\rR|1|^^^WBC|7.5\rL|1|N\r"
        received.complete shouldBe true
        ControlText.write(received.frames) shouldBe frame(1, "H|\\^&\r") + frame(2, "R|1|^^^WBC|7.5\r") + frame(3, "L|1|N\r")
        receiver.idle shouldBe true
    }

    @Test
    fun `a frame with a bad checksum or out of turn gets NAK, and one sent again after a lost ACK is kept once`() {
        feed("<ENQ>")
        feed("<STX>1H|\\^&<CR><ETX>00<CR><LF>")
        feed(frame(2, "H|\\^&\r"))
        feed(frame(1, "H|\\^&\r"))
        feed(frame(1, "H|\\^&\r"))
        val received = feed(frame(2, "L|1|N\r") + "<EOT>").shouldNotBeNull()

        line.sent shouldBe "<ACK><NAK><NAK><ACK><ACK><ACK>"
        received.text shouldBe "H|\\^&\rL|1|N\r"
    }

    @Test
    fun `a record over several frames is joined, and one whose last frame lacks CR still ends`() {
        feed("<ENQ>")
        feed(frame(1, "H|\\^&\r") + frame(2, "R|1|^^^WBC|", last = false) + frame(3, "7.5", last = true) + frame(4, "L|1|N\r"))

        feed("<EOT>").shouldNotBeNull().text shouldBe "H|\\^&\rR|1|^^^WBC|7.5\rL|1|N\r"
    }

    @Test
    fun `noise on a neutral line is ignored, and a message ending in silence is given back incomplete`() {
        feed("x<ACK>y").shouldBeNull()
        line.sent shouldBe ""

        feed("<ENQ>" + frame(1, "H|\\^&\r") + frame(2, "R|1|^^^WBC|7.5\r"))
        receiver.checkTimeout(now.plusSeconds(29)).shouldBeNull()
        now = now.plusSeconds(30)
        val partial = receiver.checkTimeout(now).shouldNotBeNull()

        partial.complete shouldBe false
        partial.text shouldBe "H|\\^&\rR|1|^^^WBC|7.5\r"
        receiver.idle shouldBe true
    }

    @Test
    fun `a message larger than the receiver keeps is kept up to its limit and marked truncated`() {
        val small = Lis01Receiver(line, maxBytes = 30)
        ControlText.read("<ENQ>" + frame(1, "H|\\^&\r") + frame(2, "R|1|^^^WBC|7.5|10*3/uL\r") + "<EOT>").forEach { byte ->
            small.accept(byte.toInt() and 0xFF, now)?.let { received ->
                received.truncated shouldBe true
                received.text shouldBe "H|\\^&\r"
            }
        }
    }
}

@Verifies("REQ-INST-001")
class Lis01SenderTest {
    private val records = listOf("H|\\^&", "L|1|N")
    private val frames = Frame.of(records).joinToString("") { ControlText.write(it.bytes()) }

    @Test
    fun `it sends ENQ, each frame once it is ACKed, and EOT`() {
        val line = ScriptedLine(Ascii.ACK, Ascii.ACK, Ascii.ACK)

        Lis01Sender(line).send(records) shouldBe SendOutcome.Sent
        line.sent shouldBe "<ENQ>$frames<EOT>"
    }

    @Test
    fun `a NAKed frame is sent again, and after six refusals the sender ends with EOT`() {
        val again = ScriptedLine(Ascii.ACK, Ascii.NAK, Ascii.ACK, Ascii.ACK)
        Lis01Sender(again).send(records) shouldBe SendOutcome.Sent
        again.sent shouldBe "<ENQ>" + ControlText.write(Frame.of(records)[0].bytes()) + frames + "<EOT>"

        val refused = ScriptedLine(Ascii.ACK, *Array(Lis01Sender.MAX_TRIES) { Ascii.NAK })
        Lis01Sender(refused).send(records).shouldBeInstanceOf<SendOutcome.Failed>()
        refused.sent.endsWith("<EOT>") shouldBe true
    }

    @Test
    fun `the host yields to an instrument's ENQ, waits when it is busy, and gives up when it is silent`() {
        Lis01Sender(ScriptedLine(Ascii.ENQ)).send(records) shouldBe SendOutcome.Contended
        Lis01Sender(ScriptedLine(Ascii.NAK)).send(records) shouldBe SendOutcome.Busy

        val silent = ScriptedLine(null)
        Lis01Sender(silent).send(records).shouldBeInstanceOf<SendOutcome.Failed>()
        silent.sent shouldBe "<ENQ><EOT>"

        val noise = ScriptedLine('x'.code, Ascii.ACK, Ascii.ACK, Ascii.ACK)
        Lis01Sender(noise).send(records) shouldBe SendOutcome.Sent
    }

    @Test
    fun `a receiver's EOT in place of ACK lets the host finish its short message`() {
        val line = ScriptedLine(Ascii.ACK, Ascii.EOT, Ascii.ACK)

        Lis01Sender(line).send(records) shouldBe SendOutcome.Sent
        line.sent shouldBe "<ENQ>$frames<EOT>"
    }

    @Test
    fun `a reply that never comes within the timeout fails the send`() {
        var clock = 0L
        val line =
            object : Line {
                override fun read(timeout: Duration): Int? {
                    clock += timeout.toNanos()
                    return 'x'.code
                }

                override fun write(bytes: ByteArray) = Unit
            }

        Lis01Sender(line, nanoTime = { clock }).send(records).shouldBeInstanceOf<SendOutcome.Failed>()
    }
}
