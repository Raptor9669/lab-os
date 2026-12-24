package com.labos.labconnect.agent.analyzers

import com.labos.astm.ControlText
import com.labos.connect.protocol.AnalyzerLink
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.LinkMode
import com.labos.connect.protocol.OrderEntry
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * An analyzer of IHE's LAW profile (ADR-134) asks on one connection and is told its samples' tests on
 * another, which it listens for. Synthetic messages, of no analyzer model.
 */
@Verifies("REQ-INST-017")
internal class OrderLineTest {
    @TempDir
    lateinit var directory: Path

    private val clock = Clock.fixed(Instant.parse("2026-12-15T04:00:00Z"), ZoneOffset.UTC)
    private val analyzer = OrdersAnalyzer()
    private val setup =
        AnalyzerSetup.of(
            UUID.randomUUID(),
            "Chemistry 1",
            AnalyzerLink(LinkMode.LISTEN, "127.0.0.1", 1, ordersPort = analyzer.port),
            "ihe-law",
        )
    private val buffer by lazy { OfflineBuffer.open(BufferFiles(directory), OwnerOnlyProtection, clock) }
    private val journal by lazy { AnalyzerJournal(buffer) }
    private val cache by lazy {
        OrderCacheStore(buffer, clock).apply {
            update(listOf(OrderEntry(setup.id, "2612150001", listOf("GLU", "K&NA"), clock.instant().plusSeconds(60))))
        }
    }

    @AfterEach
    fun close() {
        analyzer.close()
        buffer.close()
    }

    /** What the host answered on the analyzer's own connection to [messages]. */
    private fun talk(vararg messages: String): String {
        val line = ReplayLine(messages.map { Step(true, ControlText.read(it)) })
        Conversation.with(line, setup, cache, journal, clock, ZoneOffset.UTC).run { true }
        return line.sent
    }

    private fun query(
        id: Int,
        sample: String,
        name: String = "WOS^Work Order Step^IHELAW",
    ) = "<VT>MSH|^~\\&|SYN|LAB|LIS|HOST|20261215093000||QBP^Q11^QBP_Q11|$id|P|2.5.1|||NE|AL||UNICODE UTF-8|||LAB-27^IHE<CR>" +
        "QPD|$name|TAG-$id|$sample<CR>RCP|I||R^Real Time^HL70394<CR><FS><CR>"

    @Test
    fun `the analyzer is answered where it asked, then told each test as an order of its own`() {
        analyzer.answers("MSA|AA|x<CR>SPM|1|||<CR>SAC|||2612150001<CR>ORC|OK|1<CR>ORC|OK|2<CR>")

        talk(query(7, "2612150001")) shouldBe
            "<VT>MSH|^~\\&|LIS|HOST|SYN|LAB|20261215040000||RSP^K11^RSP_K11|1797307200000-1|P|2.5.1||||||UNICODE UTF-8|||LAB-27^IHE<CR>" +
            "MSA|AA|7<CR>QAK|TAG-7|OK|WOS^Work Order Step^IHELAW<CR>" +
            "QPD|WOS^Work Order Step^IHELAW|TAG-7|2612150001<CR><FS><CR>"

        val orders = analyzer.told()
        val segments = orders.removePrefix("<VT>").removeSuffix("<CR><FS><CR>").split("<CR>")
        segments.take(3) shouldContainExactly
            listOf(
                "MSH|^~\\&|LIS|HOST|SYN|LAB|20261215040000||OML^O33^OML_O33|1797307200000-2|P|2.5.1|||NE|AL||UNICODE UTF-8|||LAB-28^IHE",
                "SPM|1|||\"\"|||||||P",
                "SAC|||2612150001",
            )
        val ids = segments.filter { it.startsWith("OBR") }.map { it.split('|')[2] }
        ids.map(UUID::fromString).toSet().size shouldBe 2
        segments.drop(3) shouldContainExactly
            listOf(
                "ORC|NW||||||||20261215040000",
                "OBR||${ids[0]}||GLU^GLU^99LAB",
                "ORC|NW||||||||20261215040000",
                """OBR||${ids[1]}||K\T\NA^K\T\NA^99LAB""",
            )
        // What it was told is kept, and so is what it said to that.
        waitForKept(2)
        journal.pending().first().message.queries.single().let {
            it.record shouldBe 2
            it.sampleId shouldBe "2612150001"
            it.tests shouldContainExactly listOf("GLU", "K&NA")
        }
        journal.pending().last().message.problem shouldBe null
    }

    @Test
    fun `a sample with no tests here is answered with no work, and a query sent again brings no second order`() {
        analyzer.answers("MSA|AA|x<CR>")
        val question = query(8, "2612159999").replace("2612159999<CR>", "2612159999|R1|3<CR>")

        talk(question, question).split("MSA|AA|8").size - 1 shouldBe 2

        analyzer.told() shouldContain
            "SPM|1|||\"\"|||||||U<CR>SAC|||2612159999|||||||R1|3<CR>ORC|DC||||||||20261215040000<CR><FS>"
        waitForKept(2)
        analyzer.toldNothingMore()
        journal.pending().first().message.queries.single().tests shouldBe emptyList()
    }

    @Test
    fun `a query for more than one sample is refused, and a refused test is kept as a problem`() {
        val answer = talk(query(9, "", name = "WOS_ALL^Work Order Step All^IHELAW"))
        answer shouldContain "MSA|AR|9<CR>ERR|||103^Table value not found^HL70357|E||||Lab Connect answers a query for one sample"
        answer shouldContain "QAK|TAG-9|AR|WOS_ALL^Work Order Step All^IHELAW"
        analyzer.toldNothingMore()

        analyzer.answers("MSA|AA|x<CR>SPM|1<CR>SAC|||2612150001<CR>ORC|OK|1<CR>ORC|UA|2<CR>")
        talk(query(10, "2612150001"))
        analyzer.told() shouldNotContain "PID"
        waitForKept(3)
        journal.pending().map { it.message.problem } shouldContainExactly
            listOf(
                "Lab Connect answers a query for one sample by its ID, not WOS_ALL",
                null,
                "The analyzer refused 1 of the tests it was told",
            )
    }

    private fun waitForKept(count: Int) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS)
        while (journal.pending().size < count && System.nanoTime() < until) Thread.sleep(20)
        journal.pending().size shouldBe count
    }

    /** An analyzer's port for its orders: it keeps each message, and answers it as told to. */
    private class OrdersAnalyzer : AutoCloseable {
        private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        private val messages = LinkedBlockingQueue<String>()

        @Volatile
        private var answer = ""
        val port: Int get() = server.localPort

        private val listening =
            Thread.ofVirtual().start {
                while (!server.isClosed) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    socket.use {
                        val input = it.getInputStream()
                        val bytes = ByteArrayOutputStream()
                        while (!bytes.toString(Charsets.ISO_8859_1).endsWith("\u001c\r")) bytes.write(input.read())
                        messages.put(ControlText.write(bytes.toByteArray()))
                        val header =
                            "MSH|^~\\&|SYN|LAB|LIS|HOST|20261215093001||ORL^O34^ORL_O42|A1|P|2.5.1||||||UNICODE UTF-8|||LAB-28^IHE<CR>"
                        it.getOutputStream().write(ControlText.read("<VT>$header$answer<FS><CR>"))
                        it.getOutputStream().flush()
                    }
                }
            }

        fun answers(segments: String) {
            answer = segments
        }

        fun told(): String = checkNotNull(messages.poll(WAIT_SECONDS, TimeUnit.SECONDS)) { "The analyzer was told nothing" }

        fun toldNothingMore() {
            messages.poll(QUIET_MILLIS, TimeUnit.MILLISECONDS) shouldBe null
        }

        override fun close() {
            server.close()
            listening.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS))
        }
    }

    private companion object {
        const val WAIT_SECONDS = 10L
        const val QUIET_MILLIS = 300L
    }
}
