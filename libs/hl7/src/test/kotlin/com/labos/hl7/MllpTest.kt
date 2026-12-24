package com.labos.hl7

import com.labos.astm.Ascii
import com.labos.astm.ControlText
import com.labos.astm.Received
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

/** MLLP's framing, and what becomes of a message that is cut short. */
@Verifies("REQ-INST-015")
internal class MllpTest {
    private val now = Instant.parse("2026-12-15T04:00:00Z")

    private fun MllpReceiver.feed(text: String): List<Received> =
        ControlText.read(text).toList().mapNotNull { accept(it.toInt() and BYTE, now) }

    @Test
    fun `a message is given back whole at its end, and noise between messages is skipped`() {
        val received = MllpReceiver().feed("x<CR><VT>MSH|1<CR><FS><CR><LF><VT>MSH|2<CR><FS><CR>")
        received.map { it.text } shouldContainExactly listOf("MSH|1\r", "MSH|2\r")
        received.all { it.complete && !it.truncated } shouldBe true
        ControlText.write(received.first().frames) shouldBe "<VT>MSH|1<CR><FS>"
        ControlText.write(Mllp.frame("MSH|1\r")) shouldBe "<VT>MSH|1<CR><FS><CR>"
    }

    @Test
    fun `a message cut short by another, by silence or by the line closing is given back as incomplete`() {
        val receiver = MllpReceiver()
        receiver.feed("<VT>MSH|1<CR>OBX|12<VT>MSH|2").single().let {
            it.text shouldBe "MSH|1\rOBX|12"
            it.complete shouldBe false
        }
        receiver.checkTimeout(now + MllpReceiver.RECEIVE_TIMEOUT.minusSeconds(1)) shouldBe null
        receiver.checkTimeout(now + MllpReceiver.RECEIVE_TIMEOUT)?.complete shouldBe false
        receiver.interrupt() shouldBe null
        receiver.accept(Ascii.VT, now) shouldBe null
        receiver.interrupt() shouldBe null
    }

    @Test
    fun `a message longer than the receiver keeps says it was truncated`() {
        val received = MllpReceiver(maxBytes = 5).feed("<VT>MSH|12345<FS>").single()
        received.text shouldBe "MSH|"
        received.truncated shouldBe true
    }

    private companion object {
        const val BYTE = 0xFF
    }
}
