package com.labos.labconnect.agent

import com.labos.connect.protocol.Ack
import com.labos.connect.protocol.Outcome
import com.labos.connect.protocol.PrinterAddress
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolViolation
import com.labos.labconnect.common.OwnerOnly
import org.slf4j.LoggerFactory
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Where the agent sends a job's printer commands. */
internal fun interface PrinterPort {
    /** Sends [commands] to [printer] as they are; throws [java.io.IOException] when it can't. */
    fun send(
        printer: PrinterAddress,
        commands: ByteArray,
    )
}

/** Label printers that take raw ZPL or TSPL on a TCP port, usually 9100 (guide §11.7). */
internal class TcpPrinters(
    private val connectTimeout: Duration = Duration.ofSeconds(DEFAULT_TIMEOUT_SECONDS),
) : PrinterPort {
    override fun send(
        printer: PrinterAddress,
        commands: ByteArray,
    ) {
        // Label printers take raw commands on the lab's own network and speak no TLS (guide §11.7).
        // nosemgrep: kotlin.lang.security.unencrypted-socket.unencrypted-socket
        Socket().use { socket ->
            socket.connect(InetSocketAddress(printer.host, printer.port), connectTimeout.toMillis().toInt())
            socket.soTimeout = connectTimeout.toMillis().toInt()
            socket.getOutputStream().apply {
                write(commands)
                flush()
            }
            socket.shutdownOutput()
        }
    }

    private companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 5L
    }
}

/**
 * The jobs the agent has handled and how each went (REQ-CONN-006): the cloud sends a job again
 * until it is acknowledged, and a job handled already is acknowledged again without printing it
 * twice. Kept on disk for [keepFor], so a restart doesn't print a job again either; a job is
 * recorded before its acknowledgement goes, so at worst a crash between printing and recording
 * prints it twice.
 */
internal class HandledJobs(
    private val file: Path,
    private val clock: Clock,
    private val keepFor: Duration = Duration.ofDays(DEFAULT_KEEP_DAYS),
) {
    private val codec = ProtocolCodec()
    private val handled = LinkedHashMap<UUID, Handled>()

    init {
        val since = clock.instant() - keepFor
        if (Files.exists(file)) {
            Files.readAllLines(file).mapNotNull(::parse).filter { it.at > since }.forEach { handled[it.id] = it }
        }
        OwnerOnly.write(file, handled.values.joinToString("") { codec.write(it) + "\n" }.toByteArray())
    }

    /** How job [id] went, when the agent has handled it already. */
    @Synchronized
    fun outcomeOf(id: UUID): Ack? = handled[id]?.let { Ack(it.id, it.outcome, it.reason) }

    /** Records how the job [ack] acknowledges went. */
    @Synchronized
    fun record(ack: Ack) {
        val entry = Handled(ack.messageId, ack.outcome, ack.reason, clock.instant())
        Files.writeString(file, codec.write(entry) + "\n", StandardOpenOption.APPEND)
        handled[entry.id] = entry
    }

    private fun parse(line: String): Handled? =
        try {
            line.takeIf { it.isNotBlank() }?.let { codec.read(it, Handled::class.java) }
        } catch (violation: ProtocolViolation) {
            // A line cut short when the machine went down: that job may print again.
            log.warn("Skipped an unreadable line of {}: {}", file.fileName, violation.message)
            null
        }

    private data class Handled(
        val id: UUID,
        val outcome: Outcome,
        val reason: String?,
        val at: Instant,
    )

    private companion object {
        const val DEFAULT_KEEP_DAYS = 7L
        val log = LoggerFactory.getLogger(HandledJobs::class.java)
    }
}
