package com.labos.labconnect.agent.analyzers

import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import com.labos.labconnect.common.OwnerOnly
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlin.io.path.extension
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension

/** A message the journal keeps, by the ID it is sent to the cloud with. */
internal data class Journaled(
    val id: UUID,
    val message: AnalyzerMessage,
)

/**
 * Every analyzer message the agent has received and the cloud hasn't yet stored (REQ-INST-004,
 * ADR-043), one file each in [directory], written before anything else happens to the message.
 * A message is deleted once the cloud says it is stored; one the cloud refuses is moved to
 * [rejected] with the reason, and never deleted.
 */
internal class AnalyzerJournal(
    private val directory: Path,
    private val rejected: Path,
) {
    private val codec = ProtocolCodec()

    /** In the order the messages came. */
    private val pending = LinkedHashMap<UUID, AnalyzerMessage>()

    /** Called after each message is kept; the agent sends it on, if it is connected. */
    @Volatile
    var listener: () -> Unit = {}

    init {
        if (Files.isDirectory(directory)) {
            directory.listDirectoryEntries("*.json").mapNotNull(::load).sortedBy { it.message.receivedAt }.forEach {
                pending[it.id] =
                    it.message
            }
        }
        if (pending.isNotEmpty()) log.info("{} analyzer messages are still to go to the cloud", pending.size)
    }

    /** Keeps [message] on disk, then tells the listener; returns the ID it goes to the cloud with. */
    fun append(message: AnalyzerMessage): UUID {
        val id = UUID.randomUUID()
        synchronized(this) {
            OwnerOnly.directory(directory)
            OwnerOnly.write(file(id), codec.write(message).toByteArray())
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
        if (pending.remove(id) != null) Files.deleteIfExists(file(id))
    }

    /** The cloud refused message [id] for [reason]: it is moved aside, with the reason, for support to look at. */
    @Synchronized
    fun refused(
        id: UUID,
        reason: String,
    ) {
        if (pending.remove(id) == null) return
        moveAside(file(id), reason)
        log.error("The cloud refused analyzer message {}, kept in {}: {}", id, rejected, reason)
    }

    /** The message in [file]; one that can't be read is moved aside. */
    private fun load(file: Path): Journaled? {
        val id = runCatching { UUID.fromString(file.nameWithoutExtension) }.getOrNull()
        return try {
            checkNotNull(id) { "The file isn't named for a message" }
            Journaled(id, codec.read(Files.readString(file), AnalyzerMessage::class.java))
        } catch (problem: ProtocolViolation) {
            moveAside(file, "It couldn't be read: ${problem.message}")
            null
        } catch (problem: IllegalStateException) {
            moveAside(file, problem.message.orEmpty())
            null
        }
    }

    private fun moveAside(
        file: Path,
        reason: String,
    ) {
        OwnerOnly.directory(rejected)
        val name = file.fileName.toString()
        Files.move(file, rejected.resolve(name), StandardCopyOption.REPLACE_EXISTING)
        OwnerOnly.write(rejected.resolve("${name.removeSuffix(".${file.extension}")}.reason.txt"), reason.toByteArray())
    }

    private fun file(id: UUID): Path = directory.resolve("$id.json")

    private companion object {
        val log = LoggerFactory.getLogger(AnalyzerJournal::class.java)
    }
}
