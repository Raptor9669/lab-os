package com.labos.astm

import com.labos.testkit.Verifies
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test

@Verifies("REQ-INST-001")
class FrameTest {
    @Test
    fun `a frame is STX, its number and text, ETX, the checksum of all that, and CR LF`() {
        val frame = Frame(2, "L|1|N\r", last = true)

        ControlText.write(frame.bytes()) shouldBe "<STX>2L|1|N<CR><ETX>05<CR><LF>"
        Frame.read(frame.bytes()) shouldBe frame
    }

    @Test
    fun `the checksum sums every byte from the frame number to ETX, modulo 256`() {
        val bytes = ControlText.read("<STX>1R|1|^^^WBC|7.5|10*3/uL<CR><ETX>F2<CR><LF>")

        Frame.read(bytes) shouldBe Frame(1, "R|1|^^^WBC|7.5|10*3/uL\r", last = true)
    }

    @Test
    fun `a record longer than a frame goes in intermediate frames first, and numbers run 1 to 7 then 0`() {
        val long = "R|1|" + "x".repeat(500)

        val frames = Frame.of(listOf("H|\\^&", long, "P|1", "O|1", "R|1", "L|1|N"))

        frames.map { it.number } shouldBe listOf(1, 2, 3, 4, 5, 6, 7, 0)
        frames.map { it.last } shouldBe listOf(true, false, false, true, true, true, true, true)
        frames.drop(1).take(3).joinToString("") { it.text } shouldBe "$long\r"
        frames.all { it.text.length <= Frame.MAX_TEXT } shouldBe true
        Frame.of(listOf("R|1"), first = 7).single().number shouldBe 7
    }

    @Test
    fun `a frame with a wrong checksum, no STX, no CR LF or no end is refused`() {
        shouldThrow<FrameError> { Frame.read(ControlText.read("<STX>2L|1|N<CR><ETX>06<CR><LF>")) }
        shouldThrow<FrameError> { Frame.read(ControlText.read("2L|1|N<CR><ETX>05<CR><LF>")) }
        shouldThrow<FrameError> { Frame.read(ControlText.read("<STX>2L|1|N<CR><ETX>05<CR>")) }
        shouldThrow<FrameError> { Frame.read(ControlText.read("<STX>2L|1|N<CR>05<CR><LF>")) }
        shouldThrow<FrameError> { Frame.read(ControlText.read("<STX>")) }
    }

    @Test
    fun `the checksum's letters may come in either case, and an intermediate frame ends in ETB`() {
        val lower = ControlText.read("<STX>1R|1|^^^WBC|7.5|10*3/uL<CR><ETX>f2<CR><LF>")
        val intermediate = Frame(3, "R|1|^^^HGB|13.9", last = false)

        Frame.read(lower).text shouldBe "R|1|^^^WBC|7.5|10*3/uL\r"
        ControlText.write(intermediate.bytes()) shouldStartWith "<STX>3R|1|^^^HGB|13.9<ETB>"
        Frame.read(intermediate.bytes()) shouldBe intermediate
    }

    @Test
    fun `bytes beyond ASCII travel unchanged`() {
        val frame = Frame(1, "C|1|I|Probe échouée|G\r", last = true)

        Frame.read(frame.bytes()) shouldBe frame
        Frame.of(listOf("x".repeat(Frame.MAX_TEXT - 1))) shouldHaveSize 1
        Frame.of(listOf("x".repeat(Frame.MAX_TEXT))) shouldHaveSize 2
    }
}
