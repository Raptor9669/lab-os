package com.labos.labconnect.agent.analyzers

import com.labos.astm.Ascii
import com.labos.astm.ControlText
import com.labos.astm.Dialects
import com.labos.astm.Frame
import com.labos.astm.SampleOrder
import com.labos.astm.answer
import com.labos.connect.protocol.AnalyzerLink
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.LinkMode
import com.labos.connect.protocol.OrderEntry
import com.labos.testkit.Verifies
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** A clock that moves only when a test moves it. */
private class TestClock(
    var now: Instant,
) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = now
}

@Verifies("REQ-INST-003", "REQ-INST-004")
internal class ConversationTest {
    @TempDir
    lateinit var directory: Path

    private val start = Instant.parse("2026-12-15T04:00:00Z")
    private val clock = TestClock(start)
    private val analyzer =
        AnalyzerSetup(
            UUID.randomUUID(),
            "Haematology 1",
            AnalyzerLink(LinkMode.LISTEN, "127.0.0.1", 1),
            checkNotNull(Dialects.find("lis02-a2")),
        )
    private val buffer by lazy { OfflineBuffer.open(BufferFiles(directory), OwnerOnlyProtection, clock) }
    private val cache by lazy { OrderCacheStore(buffer, clock) }
    private val journal by lazy { AnalyzerJournal(buffer) }

    @AfterEach
    fun closeBuffer() = buffer.close()

    private fun byte(who: Boolean, code: Int) = Step(who, byteArrayOf(code.toByte()))

    /** The analyzer sends [records] as one message: ENQ, each frame ACKed, and EOT unless [ended] is false. */
    private fun analyzerSends(
        records: List<String>,
        ended: Boolean = true,
        start: Boolean = true,
    ): List<Step> =
        (if (start) listOf(byte(ANALYZER, Ascii.ENQ), byte(HOST, Ascii.ACK)) else emptyList()) +
            Frame.of(records).flatMap { listOf(Step(ANALYZER, it.bytes()), byte(HOST, Ascii.ACK)) } +
            (if (ended) listOf(byte(ANALYZER, Ascii.EOT)) else emptyList())

    /** The host sends [records] as one message, each frame ACKed by the analyzer. */
    private fun hostSends(records: List<String>): List<Step> =
        listOf(byte(HOST, Ascii.ENQ), byte(ANALYZER, Ascii.ACK)) +
            Frame.of(records).flatMap { listOf(Step(HOST, it.bytes()), byte(ANALYZER, Ascii.ACK)) } +
            byte(HOST, Ascii.EOT)

    private fun talk(steps: List<Step>): ReplayLine {
        val line = ReplayLine(steps) { clock.now += Duration.ofSeconds(1) }
        AstmConversation(line, analyzer, cache, journal, clock, ZoneOffset.UTC).run { true }
        line.sent shouldBe Recording.host(steps)
        return line
    }

    private fun answer(vararg orders: SampleOrder) =
        checkNotNull(analyzer.dialect).answer(
            orders.toList(),
            LocalDateTime.ofInstant(start, ZoneOffset.UTC),
        )

    @Test
    fun `a message cut short by a closed line is kept, saying so`() {
        talk(analyzerSends(listOf("H|\\^&", "P|1", "O|1|2612150001", "R|1|^^^WBC|7.50|10*3/uL"), ended = false))

        val kept = journal.pending().single().message
        kept.problem shouldBe "The analyzer stopped before ending the message"
        kept.results.single().value shouldBe "7.50"
        ControlText.write(kept.frameBytes()) shouldStartWith "<STX>1H|"
    }

    @Test
    fun `a message that can't be read is kept with its frames, and nothing read from it`() {
        talk(analyzerSends(listOf("P|1", "R|1|^^^WBC|7.50")))

        val kept = journal.pending().single().message
        kept.problem.orEmpty() shouldContain "couldn't be read"
        kept.results shouldBe emptyList()
        ControlText.write(kept.frameBytes()) shouldContain "R|1|^^^WBC|7.50"
    }

    @Test
    fun `the host yields when the analyzer wants the line too, and answers its query once the line is neutral again`() {
        cache.update(listOf(OrderEntry(analyzer.id, "2612150001", listOf("WBC"), start.plusSeconds(60))))

        talk(
            analyzerSends(listOf("H|\\^&", "Q|1|^2612150001||ALL", "L|1|N")) +
                listOf(byte(HOST, Ascii.ENQ), byte(ANALYZER, Ascii.ENQ), byte(HOST, Ascii.ACK)) +
                analyzerSends(listOf("H|\\^&", "P|1", "O|1|2612150002", "R|1|^^^HGB|13.1|g/dL", "L|1|N"), start = false) +
                hostSends(answer(SampleOrder("2612150001", listOf("WBC")))),
        )

        journal.pending().map {
            it.message.queries.map { query -> query.tests } to it.message.results.map { result -> result.value }
        } shouldBe
            listOf(listOf(listOf("WBC")) to emptyList(), emptyList<List<String>>() to listOf("13.1"))
    }

    @Test
    fun `a busy analyzer is asked again after the wait the standard sets`() {
        cache.update(listOf(OrderEntry(analyzer.id, "2612150001", listOf("WBC"), start.plusSeconds(600))))

        talk(
            analyzerSends(listOf("H|\\^&", "Q|1|^2612150001||ALL", "L|1|N")) +
                listOf(byte(HOST, Ascii.ENQ), byte(ANALYZER, Ascii.NAK)) +
                hostSends(answer(SampleOrder("2612150001", listOf("WBC")))),
        )

        clock.now shouldBe start.plusSeconds(10)
    }

    @Test
    fun `a link that connects reaches the analyzer, and one that listens accepts the analyzer's own address only`() {
        val heard = LinkedBlockingQueue<Int>()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val setup = analyzer.copy(link = AnalyzerLink(LinkMode.CONNECT, "127.0.0.1", server.localPort))
            val link = AnalyzerLink(setup, { line -> AstmConversation(line, setup, cache, journal, clock) }, retry = Duration.ofMillis(100))
            link.start()
            server.accept().use { socket ->
                socket.getOutputStream().write(Ascii.ENQ)
                heard.add(socket.getInputStream().read())
            }
            link.close()
        }
        heard.poll(5, TimeUnit.SECONDS) shouldBe Ascii.ACK

        val port = ServerSocket(0).use { it.localPort }
        val stranger = analyzer.copy(link = AnalyzerLink(LinkMode.LISTEN, "192.0.2.10", port))
        val listening = AnalyzerLink(stranger, { line -> AstmConversation(line, stranger, cache, journal, clock) })
        listening.start()
        connectWhenListening(port).use { it.getInputStream().read() shouldBe -1 }
        listening.close()
    }

    private fun connectWhenListening(port: Int): Socket {
        val until = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (true) {
            try {
                return Socket(InetAddress.getLoopbackAddress(), port)
            } catch (exception: ConnectException) {
                check(System.nanoTime() < until) { "Nothing listened on $port: ${exception.message}" }
                Thread.sleep(POLL_MS)
            }
        }
    }

    private companion object {
        const val ANALYZER = true
        const val HOST = false
        const val POLL_MS = 20L
    }
}
