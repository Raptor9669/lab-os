package com.labos.labconnect.agent.analyzers

import com.labos.astm.Line
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.Analyzers
import com.labos.connect.protocol.OrderEntry
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import com.labos.labconnect.common.OwnerOnly
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.ZoneId
import java.util.UUID

/** Where the agent keeps its analyzers, their order cache and the messages still to go to the cloud. */
internal class AnalyzerFiles(
    directory: Path,
) {
    val analyzers: Path = directory.resolve("analyzers.json")
    val orderCache: Path = directory.resolve("order-cache.json")
    val journal: Path = directory.resolve("analyzer-messages")
    val rejected: Path = directory.resolve("analyzer-messages-refused")
}

/**
 * The agent's analyzers (ADR-043), for as long as it runs, whether or not the cloud is connected:
 * the analyzers the cloud last sent, kept on disk, one [AnalyzerLink] for each, the order cache
 * and the journal of messages still to go to the cloud.
 */
internal class AnalyzerHub(
    private val files: AnalyzerFiles,
    clock: Clock,
    zone: ZoneId = ZoneId.systemDefault(),
    private val link: (AnalyzerSetup, (Line) -> Conversation) -> AnalyzerLink = { setup, talk -> AnalyzerLink(setup, talk) },
) : AutoCloseable {
    private val codec = ProtocolCodec()
    private val links = HashMap<UUID, AnalyzerLink>()

    val cache = OrderCacheStore(files.orderCache, clock)
    val journal = AnalyzerJournal(files.journal, files.rejected)

    private val conversation = { setup: AnalyzerSetup ->
        { line: Line -> Conversation(line, setup, cache, journal, clock, zone) }
    }

    /** Links to the analyzers the cloud last sent. */
    fun start() = apply(saved())

    /** Keeps [setups] as the device's analyzers, and links to them: a link whose analyzer changed or went is closed. */
    fun configure(setups: List<AnalyzerSetup>) {
        OwnerOnly.write(files.analyzers, codec.write(Analyzers(setups)).toByteArray())
        apply(setups)
    }

    /** Keeps [entries] in the order cache. */
    fun cache(entries: List<OrderEntry>) = cache.update(entries)

    @Synchronized
    override fun close() {
        links.values.forEach(AnalyzerLink::close)
        links.clear()
    }

    @Synchronized
    private fun apply(setups: List<AnalyzerSetup>) {
        val wanted = setups.associateBy { it.id }
        links.entries.filter { (id, current) -> wanted[id] != current.setup }.forEach { (id, current) ->
            current.close()
            links.remove(id)
        }
        wanted.filterKeys { it !in links }.forEach { (id, setup) ->
            links[id] = link(setup, conversation(setup)).also(AnalyzerLink::start)
        }
    }

    private fun saved(): List<AnalyzerSetup> {
        if (!Files.exists(files.analyzers)) return emptyList()
        return try {
            codec.read(Files.readString(files.analyzers), Analyzers::class.java).analyzers
        } catch (violation: ProtocolViolation) {
            log.warn(
                "The analyzers in {} couldn't be read; none are linked until the cloud sends them again: {}",
                files.analyzers,
                violation.message,
            )
            emptyList()
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(AnalyzerHub::class.java)
    }
}
