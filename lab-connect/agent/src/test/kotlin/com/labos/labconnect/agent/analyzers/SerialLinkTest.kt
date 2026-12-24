package com.labos.labconnect.agent.analyzers

import com.labos.astm.ControlText
import com.labos.astm.Frame
import com.labos.connect.protocol.AnalyzerLink
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.FlowControl
import com.labos.connect.protocol.LinkMode
import com.labos.connect.protocol.Parity
import com.labos.connect.protocol.SerialSettings
import com.labos.testkit.Verifies
import com.sun.jna.Function
import com.sun.jna.NativeLibrary
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** An analyzer on a serial port, played over a pseudo-terminal, which the port's library opens as it would any port. */
@Verifies("REQ-INST-014")
@DisabledOnOs(OS.WINDOWS, disabledReason = "Windows has no pseudo-terminal that is a serial port")
internal class SerialLinkTest {
    @TempDir
    lateinit var directory: Path

    private fun setup(port: String) =
        AnalyzerSetup.of(
            UUID.randomUUID(),
            "Chemistry",
            AnalyzerLink(LinkMode.SERIAL, serial = SerialSettings(port, 9600, 8, Parity.NONE, 1, FlowControl.NONE)),
            "lis02-a2",
        )

    @Test
    fun `an analyzer on a serial port sends its results, and the link closes though the port stays`() {
        PseudoTerminal().use { terminal ->
            val analyzer = setup(terminal.port)
            val buffer = OfflineBuffer.open(BufferFiles(directory), OwnerOnlyProtection, Clock.systemUTC())
            val journal = AnalyzerJournal(buffer)
            val opened = CountDownLatch(1)
            val link =
                AnalyzerLink(analyzer, { line ->
                    opened.countDown()
                    AstmConversation(line, analyzer, OrderCacheStore(buffer, Clock.systemUTC()), journal, Clock.systemUTC())
                })
            link.start()
            opened.await(WAIT.toSeconds(), TimeUnit.SECONDS) shouldBe true

            terminal.write("<ENQ>")
            terminal.read() shouldBe "<ACK>"
            val frames = Frame.of(listOf("H|\\^&", "O|1|2612150001", "R|1|^^^GLU|5.4|mmol/L", "L|1|N"))
            frames.forEach { frame ->
                terminal.write(ControlText.write(frame.bytes()))
                terminal.read() shouldBe "<ACK>"
            }
            terminal.write("<EOT>")
            val until = System.nanoTime() + WAIT.toNanos()
            while (journal.pending().isEmpty() && System.nanoTime() < until) Thread.sleep(POLL_MILLIS)
            journal.pending().flatMap { it.message.results }.map { it.value } shouldContainExactly listOf("5.4")

            val closing = System.nanoTime()
            link.close()
            (Duration.ofNanos(System.nanoTime() - closing) < WAIT) shouldBe true
            buffer.close()
        }
    }

    @Test
    fun `a port the PC doesn't have is a failure the link tries again after, naming the port`() {
        shouldThrow<IOException> { Transport.of(setup("/dev/ttyNONE0")).open { true } }.message.orEmpty() shouldContain "/dev/ttyNONE0"
    }

    /** A pseudo-terminal of the operating system: the test holds the analyzer's end, and [port] is the PC's. */
    private class PseudoTerminal : AutoCloseable {
        private val library = NativeLibrary.getInstance("c")
        private val master = call("posix_openpt", READ_WRITE)

        init {
            check(master >= 0 && call("grantpt", master) == 0 && call("unlockpt", master) == 0) { "No pseudo-terminal" }
        }

        val port: String = library.getFunction("ptsname").invokeString(arrayOf(master), false)

        fun write(text: String) {
            val bytes = ControlText.read(text)
            check(call("write", master, bytes, bytes.size.toLong()) == bytes.size) { "The terminal took fewer bytes" }
        }

        /** The next byte the PC sent. */
        fun read(): String {
            val byte = ByteArray(1)
            check(call("read", master, byte, 1L) == 1) { "The terminal closed" }
            return ControlText.write(byte)
        }

        override fun close() {
            call("close", master)
        }

        private fun call(
            name: String,
            vararg arguments: Any,
        ): Int {
            val function: Function = library.getFunction(name)
            return function.invokeInt(arguments)
        }

        private companion object {
            const val READ_WRITE = 2
        }
    }

    private companion object {
        val WAIT: Duration = Duration.ofSeconds(5)
        const val POLL_MILLIS = 20L
    }
}
