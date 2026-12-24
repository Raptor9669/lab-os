package com.labos.labconnect.agent.analyzers

import com.labos.astm.ControlText
import com.labos.connect.protocol.AnalyzerLink
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.LinkMode
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** An HL7 analyzer's messages: kept before they are answered, and never half-read. Synthetic messages. */
@Verifies("REQ-INST-015")
internal class Hl7ConversationTest {
    @TempDir
    lateinit var directory: Path

    private val clock = Clock.fixed(Instant.parse("2026-12-15T04:00:00Z"), ZoneOffset.UTC)
    private val analyzer = AnalyzerSetup.of(UUID.randomUUID(), "Haematology 1", AnalyzerLink(LinkMode.LISTEN, "127.0.0.1", 1), "hl7-v2-obr")
    private val buffer by lazy { OfflineBuffer.open(BufferFiles(directory), OwnerOnlyProtection, clock) }
    private val journal by lazy { AnalyzerJournal(buffer) }
    private val cache by lazy { OrderCacheStore(buffer, clock) }

    @AfterEach
    fun closeBuffer() = buffer.close()

    /** What the host sent back when the analyzer sent [messages]. */
    private fun talk(vararg messages: String): List<String> {
        val line = ReplayLine(messages.map { Step(true, ControlText.read(it)) })
        Hl7Conversation(line, analyzer, cache, journal, clock, ZoneOffset.UTC).run { true }
        return Regex("MSA\\|([^<]*)").findAll(line.sent).map { it.groupValues[1] }.toList()
    }

    private fun results(
        id: Int,
        value: String,
    ) = "<VT>${header("ORU^R01", id)}<CR>OBR|1||2612150001<CR>OBX|1|NM|HGB||$value|g/dL<CR>"

    private fun header(
        type: String,
        id: Int,
    ) = "MSH|^~\\&|SYN|LAB|||20261215093000||$type|$id|P|2.3.1"

    @Test
    fun `a message sent again because its answer was lost is answered again and kept once`() {
        val message = results(1, "13.1") + "<FS><CR>"
        talk(message, message, results(2, "13.2") + "<FS><CR>") shouldContainExactly listOf("AA|1", "AA|1", "AA|2")
        journal.pending().flatMap { it.message.results }.map { it.value } shouldContainExactly listOf("13.1", "13.2")
    }

    @Test
    fun `a message cut short is kept but not read or answered, since its last value may have lost its end`() {
        talk(results(1, "13").removeSuffix("|g/dL<CR>")) shouldContainExactly emptyList()
        journal.pending().single().message.let {
            it.problem shouldBe "The analyzer stopped before ending the message"
            it.results shouldBe emptyList()
            ControlText.write(it.frameBytes()) shouldContain "OBX|1|NM|HGB||13"
        }
    }

    @Test
    fun `a message that isn't results is kept and rejected, one that can't be read is an error, and an acknowledgement gets none`() {
        talk(
            "<VT>${header("QRY^Q02", 1)}<CR><FS><CR>",
            "<VT>${header("ORU^R01", 2)}<CR>stray<CR><FS><CR>",
            "<VT>not HL7<FS><CR>",
            "<VT>${header("ACK^R01", 3)}<CR><FS><CR>",
        ).map { it.substringBeforeLast('|') } shouldContainExactly listOf("AR|1", "AE|2")
        journal.pending().map { it.message.problem } shouldContainExactly
            listOf(
                "Lab Connect takes only results over HL7, not QRY^Q02",
                "The message couldn't be read: segment 2 isn't one",
                "The message couldn't be read: it doesn't start with an MSH segment",
            )
    }
}
