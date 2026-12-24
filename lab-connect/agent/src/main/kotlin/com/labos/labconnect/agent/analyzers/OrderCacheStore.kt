package com.labos.labconnect.agent.analyzers

import com.labos.connect.protocol.OrderEntry
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import org.slf4j.LoggerFactory
import java.time.Clock
import java.util.UUID

/**
 * The order cache (guide §11.4, ADR-043): for each analyzer, the codes of the tests to run on each
 * sample the cloud sent, until the entry expires. It is kept in the encrypted buffer (ADR-122), so host query works while
 * the internet is down and after a restart.
 */
internal class OrderCacheStore(
    private val buffer: OfflineBuffer,
    private val clock: Clock,
) {
    private val codec = ProtocolCodec()
    private val entries = HashMap<Key, OrderEntry>()

    init {
        buffer.value(NAME)?.let { kept ->
            try {
                codec.read(kept.decodeToString(), Stored::class.java).entries.forEach { entries[it.key()] = it }
            } catch (violation: ProtocolViolation) {
                log.warn("The order cache couldn't be read; it starts empty: {}", violation.message)
            }
        }
    }

    /** Keeps [update], each entry replacing the one for the same analyzer and sample, and drops expired entries. */
    @Synchronized
    fun update(update: List<OrderEntry>) {
        update.forEach { entries[it.key()] = it }
        val now = clock.instant()
        entries.values.removeIf { it.expiresAt <= now }
        buffer.keep(NAME, codec.write(Stored(entries.values.sortedBy { it.expiresAt })).toByteArray())
    }

    /** The codes of the tests [analyzer] is to run on [sampleId]; null when the cache has no entry, or it has expired. */
    @Synchronized
    fun tests(
        analyzer: UUID,
        sampleId: String,
    ): List<String>? = entries[Key(analyzer, sampleId)]?.takeIf { it.expiresAt > clock.instant() }?.tests

    /** Empties the cache, as when the PC is enrolled as another device. */
    @Synchronized
    fun clear() {
        entries.clear()
        buffer.keep(NAME, null)
    }

    private data class Key(
        val analyzer: UUID,
        val sampleId: String,
    )

    private fun OrderEntry.key() = Key(analyzer, sampleId)

    private data class Stored(
        val entries: List<OrderEntry>,
    )

    private companion object {
        const val NAME = "order-cache"
        val log = LoggerFactory.getLogger(OrderCacheStore::class.java)
    }
}
