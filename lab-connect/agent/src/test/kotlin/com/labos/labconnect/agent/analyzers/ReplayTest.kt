package com.labos.labconnect.agent.analyzers

import com.labos.astm.ResultLine
import com.labos.connect.protocol.AnalyzerLink
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.HostQuery
import com.labos.connect.protocol.LinkMode
import com.labos.connect.protocol.OrderEntry
import com.labos.testkit.Verifies
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * Every recording in tools/replay/corpus, replayed through the agent's analyzer conversation
 * (guide §11.6, ADR-043): the agent sends back what the recording says, byte for byte and in
 * order, and keeps for the cloud what the golden output says.
 */
@Verifies("REQ-INST-010", "REQ-INST-001", "REQ-INST-002", "REQ-INST-003", "REQ-INST-015", "REQ-INST-017")
internal class ReplayTest {
    @TempDir
    lateinit var directory: Path

    private val corpus = Path.of(checkNotNull(System.getProperty("labos.replay.corpus")) { "Run tests through Gradle" })
    private val mapper =
        JsonMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()

    @TestFactory
    fun `every recording gives its golden output`(): List<DynamicTest> =
        folders().flatMap { folder ->
            val manifest = manifest(folder)
            manifest.sessions.map { session ->
                DynamicTest.dynamicTest("${folder.name}/${session.recording}") { replay(folder, manifest, session) }
            }
        }

    @Test
    fun `the corpus has recordings, and each that wasn't captured from an analyzer says it is synthetic`() {
        folders().shouldNotBeEmpty()
        folders().filter { manifest(it).synthetic }.forEach { folder ->
            folder.name shouldContain "synthetic"
            Files.readString(folder.resolve("README.md")) shouldContain "not captured from any analyzer"
            folder.listDirectoryEntries("*.{astm,hl7}").forEach { recording ->
                Files.readAllLines(recording, Charsets.ISO_8859_1).first() shouldContain "Synthetic"
            }
        }
    }

    private fun replay(
        folder: Path,
        manifest: Manifest,
        session: Session,
    ) {
        val clock = Clock.fixed(manifest.clock, ZoneId.of("UTC"))
        val home = directory.resolve(UUID.randomUUID().toString())
        // The tests an analyzer is told go to a port of its own, where nothing listens here: OrderLineTest has them.
        val ordersPort = 1.takeIf { AnalyzerSetup.takesOrders(manifest.dialect) }
        val link = AnalyzerLink(LinkMode.LISTEN, "127.0.0.1", 1, ordersPort = ordersPort)
        val analyzer = AnalyzerSetup.of(ANALYZER, "Replay", link, manifest.dialect)
        val buffer = OfflineBuffer.open(BufferFiles(home), OwnerOnlyProtection, clock)
        val cache = OrderCacheStore(buffer, clock)
        cache.update(session.orderCache.map { OrderEntry(ANALYZER, it.sampleId, it.tests, manifest.clock.plusSeconds(DAY)) })
        val journal = AnalyzerJournal(buffer)
        val steps = Recording.read(folder.resolve(session.recording))
        val line = ReplayLine(steps)

        Conversation.with(line, analyzer, cache, journal, clock, ZoneId.of(manifest.zone)).run { true }

        line.sent shouldBe Recording.host(steps)
        val golden = mapper.readValue<Golden>(folder.resolve(session.golden).toFile())
        journal.pending().map { Kept(it.message.results, it.message.queries, it.message.problem) } shouldBe golden.messages
        buffer.close()
    }

    private fun folders(): List<Path> = corpus.listDirectoryEntries().filter { it.isDirectory() }.sorted()

    private fun manifest(folder: Path): Manifest = mapper.readValue(folder.resolve("manifest.json").toFile())

    private data class Manifest(
        val synthetic: Boolean,
        val dialect: String,
        val clock: Instant,
        val zone: String,
        val sessions: List<Session>,
    )

    private data class Session(
        val recording: String,
        val golden: String,
        val orderCache: List<CachedOrder>,
    )

    private data class CachedOrder(
        val sampleId: String,
        val tests: List<String>,
    )

    private data class Golden(
        val messages: List<Kept>,
    )

    private data class Kept(
        val results: List<ResultLine>,
        val queries: List<HostQuery>,
        val problem: String? = null,
    )

    private companion object {
        val ANALYZER: UUID = UUID.fromString("01972b4e-0000-7000-8000-0000000000a1")
        const val DAY = 86_400L
    }
}
