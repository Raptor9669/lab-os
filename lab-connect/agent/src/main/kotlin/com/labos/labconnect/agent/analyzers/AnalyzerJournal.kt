package com.labos.labconnect.agent.analyzers

import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import org.slf4j.LoggerFactory
import java.util.UUID

/** A message the journal keeps, by the ID it is sent to the cloud with. */
internal data class Journaled(
    val id: UUID,
    val message: AnalyzerMessage,
)

/**
 * Every analyzer message the agent has received and the cloud hasn't yet stored (REQ-INST-004,
 * ADR-043), in the encrypted [buffer] before anything else happens to the message (ADR-122). A
 * message is deleted once the cloud says it is stored; one the cloud refuses is set aside with the
 * reason, and never deleted.
 */
internal class AnalyzerJournal(
    private val buffer: OfflineBuffer,
) {
    private val codec = ProtocolCodec()

    /** In the order the messages came. */
    private val pending = LinkedHashMap<UUID, AnalyzerMessage>()

    /** Called after each message is kept; the agent sends it on, if it is connected. */
    @Volatile
    var listener: () -> Unit = {}

    init {
        buffer.pending().forEach { kept ->
            try {
                pending[kept.id] = codec.read(kept.content.decodeToString(), AnalyzerMessage::class.java)
            } catch (problem: ProtocolViolation) {
                buffer.refuse(kept.id, "It couldn't be read: ${problem.message}")
            }
        }
        if (pending.isNotEmpty()) log.info("{} analyzer messages are still to go to the cloud", pending.size)
    }

    /** Keeps [message] on disk, then tells the listener; returns the ID it goes to the cloud with. */
    fun append(message: AnalyzerMessage): UUID {
        val id = UUID.randomUUID()
        synchronized(this) {
            buffer.add(id, codec.write(message).toByteArray())
            pending[id] = message
        }
        listener()
        return id
    }

    /** The messages the cloud hasn't stored yet, in the order they came. */
    @Synchronized
    fun pending(): List<Journaled> = pending.entries.map { Journaled(it.key, it.value) }

    @Synchronized
    fun contains(id: UUID): Boolean = id in pending

    /** The cloud stored message [id]: it is deleted. */
    @Synchronized
    fun stored(id: UUID) {
        if (pending.remove(id) != null) buffer.remove(id)
    }

    /** The cloud refused message [id] for [reason]: it is set aside, with the reason, for support to look at. */
    @Synchronized
    fun refused(
        id: UUID,
        reason: String,
    ) {
        if (pending.remove(id) == null) return
        buffer.refuse(id, reason)
        log.error("The cloud refused analyzer message {}, which is kept aside: {}", id, reason)
    }

    private companion object {
        val log = LoggerFactory.getLogger(AnalyzerJournal::class.java)
    }
}
