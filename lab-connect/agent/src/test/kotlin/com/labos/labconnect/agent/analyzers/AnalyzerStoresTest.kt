package com.labos.labconnect.agent.analyzers

import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.OrderEntry
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.io.path.listDirectoryEntries

@Verifies("REQ-INST-004")
internal class AnalyzerJournalTest {
    @TempDir
    lateinit var directory: Path

    private val analyzer = UUID.randomUUID()
    private val at = Instant.parse("2026-12-15T04:00:00Z")

    private fun journal() = AnalyzerJournal(directory.resolve("journal"), directory.resolve("refused"))

    private fun message(seconds: Long) =
        AnalyzerMessage.of(
            analyzer,
            at.plusSeconds(seconds),
            "frames".toByteArray(),
            emptyList(),
            emptyList(),
        )

    @Test
    fun `a message is on disk before the listener hears of it, and survives a restart in the order it came`() {
        val journal = journal()
        var onDisk = 0
        journal.listener = { onDisk = directory.resolve("journal").listDirectoryEntries("*.json").size }

        val first = journal.append(message(2))
        val second = journal.append(message(1))

        onDisk shouldBe 2
        journal().pending().map { it.id } shouldBe listOf(second, first)
        journal.pending().map { it.id } shouldBe listOf(first, second)
    }

    @Test
    fun `a stored message is deleted, and a refused one is moved aside with the reason, never deleted`() {
        val journal = journal()
        val stored = journal.append(message(1))
        val refused = journal.append(message(2))

        journal.stored(stored)
        journal.refused(refused, "Analyzer X isn't this device's")

        journal.pending().shouldBeEmpty()
        journal().pending().shouldBeEmpty()
        Files.readString(directory.resolve("refused/$refused.reason.txt")) shouldBe "Analyzer X isn't this device's"
        Files.exists(directory.resolve("refused/$refused.json")) shouldBe true
        directory.resolve("journal").listDirectoryEntries().shouldBeEmpty()
    }

    @Test
    fun `a file that can't be read is moved aside at start, not lost`() {
        val journal = journal()
        journal.append(message(1))
        Files.writeString(directory.resolve("journal/${UUID.randomUUID()}.json"), "{\"cut\":")
        Files.writeString(directory.resolve("journal/not-a-message.json"), "{}")

        journal().pending().size shouldBe 1
        directory.resolve("refused").listDirectoryEntries("*.json").size shouldBe 2
        directory.resolve("refused").listDirectoryEntries("*.reason.txt").map { Files.readString(it) }.sorted().let { reasons ->
            reasons[0] shouldContain "couldn't be read"
            reasons[1] shouldContain "isn't named for a message"
        }
    }
}

@Verifies("REQ-INST-003")
internal class OrderCacheStoreTest {
    @TempDir
    lateinit var directory: Path

    private val analyzer = UUID.randomUUID()
    private val now = Instant.parse("2026-12-15T04:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    @Test
    fun `entries are kept across a restart, a newer one replaces the older, and an expired one is gone`() {
        val file = directory.resolve("order-cache.json")
        val cache = OrderCacheStore(file, clock)

        cache.update(
            listOf(
                OrderEntry(analyzer, "2612150001", listOf("WBC"), now.plusSeconds(60)),
                OrderEntry(analyzer, "2612150002", listOf("HGB"), now.minusSeconds(1)),
            ),
        )
        cache.update(listOf(OrderEntry(analyzer, "2612150001", listOf("WBC", "RBC"), now.plusSeconds(60))))

        val restarted = OrderCacheStore(file, clock)
        restarted.tests(analyzer, "2612150001") shouldBe listOf("WBC", "RBC")
        restarted.tests(analyzer, "2612150002") shouldBe null
        restarted.tests(UUID.randomUUID(), "2612150001") shouldBe null
        OrderCacheStore(file, Clock.fixed(now.plusSeconds(60), ZoneOffset.UTC)).tests(analyzer, "2612150001") shouldBe null
        Files.readString(file) shouldContain "2612150001"
    }

    @Test
    fun `a cache file that can't be read starts the cache empty`() {
        val file = directory.resolve("order-cache.json")
        Files.writeString(file, "not json")

        OrderCacheStore(file, clock).tests(analyzer, "2612150001") shouldBe null
    }
}
