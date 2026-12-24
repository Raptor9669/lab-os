package com.labos.labconnect.agent.analyzers

import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.OrderEntry
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@Verifies("REQ-INST-004")
internal class AnalyzerJournalTest {
    @TempDir
    lateinit var directory: Path

    private val analyzer = UUID.randomUUID()
    private val at = Instant.parse("2026-12-15T04:00:00Z")

    private val files by lazy { BufferFiles(directory) }

    /** The journal as a run of the agent finds it. */
    private fun <T> journal(use: (AnalyzerJournal, OfflineBuffer) -> T): T =
        OfflineBuffer.open(files, OwnerOnlyProtection, Clock.systemUTC()).use { use(AnalyzerJournal(it), it) }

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
        val kept =
            journal { journal, buffer ->
                var onDisk = 0
                journal.listener = { onDisk = buffer.pending().size }
                val first = journal.append(message(2))
                val second = journal.append(message(1))
                onDisk shouldBe 2
                listOf(first, second)
            }

        journal { journal, _ -> journal.pending().map { it.id } shouldBe kept }
    }

    @Test
    fun `a stored message is deleted, and a refused one is set aside with the reason, never deleted`() {
        val refused =
            journal { journal, _ ->
                val stored = journal.append(message(1))
                val refused = journal.append(message(2))
                journal.stored(stored)
                journal.refused(refused, "Analyzer X isn't this device's")
                journal.pending().shouldBeEmpty()
                refused
            }

        journal { journal, buffer ->
            journal.pending().shouldBeEmpty()
            buffer.refused().map { it.id to it.reason } shouldBe listOf(refused to "Analyzer X isn't this device's")
        }
    }

    @Test
    fun `a message that can't be read is set aside at start, not lost`() {
        journal { journal, buffer ->
            journal.append(message(1))
            buffer.add(UUID.randomUUID(), "{\"cut\":".toByteArray())
        }

        journal { journal, buffer ->
            journal.pending().size shouldBe 1
            buffer.refused().single().reason shouldContain "couldn't be read"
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
        cached {
            it.update(
                listOf(
                    OrderEntry(analyzer, "2612150001", listOf("WBC"), now.plusSeconds(60)),
                    OrderEntry(analyzer, "2612150002", listOf("HGB"), now.minusSeconds(1)),
                ),
            )
            it.update(listOf(OrderEntry(analyzer, "2612150001", listOf("WBC", "RBC"), now.plusSeconds(60))))
        }

        cached { restarted ->
            restarted.tests(analyzer, "2612150001") shouldBe listOf("WBC", "RBC")
            restarted.tests(analyzer, "2612150002") shouldBe null
            restarted.tests(UUID.randomUUID(), "2612150001") shouldBe null
        }
        cached(Clock.fixed(now.plusSeconds(60), ZoneOffset.UTC)) { it.tests(analyzer, "2612150001") shouldBe null }
    }

    @Test
    fun `a cache that can't be read starts empty`() {
        buffer().use { it.keep("order-cache", "not json".toByteArray()) }

        cached { it.tests(analyzer, "2612150001") shouldBe null }
    }

    private fun buffer() = OfflineBuffer.open(BufferFiles(directory), OwnerOnlyProtection, clock)

    /** The cache as a run of the agent finds it. */
    private fun cached(
        at: Clock = clock,
        use: (OrderCacheStore) -> Unit,
    ) = buffer().use { use(OrderCacheStore(it, at)) }
}
