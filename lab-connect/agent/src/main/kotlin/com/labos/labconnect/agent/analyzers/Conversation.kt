package com.labos.labconnect.agent.analyzers

import com.labos.astm.Line
import com.labos.astm.Received
import com.labos.astm.ResultLine
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.HostQuery
import com.labos.connect.protocol.Message
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolVersions
import java.net.InetSocketAddress
import java.time.Clock
import java.time.Duration
import java.time.ZoneId
import java.util.UUID

/** One connection's worth of talking to an analyzer, in the protocol it speaks. */
internal fun interface Conversation {
    /** Talks until the analyzer closes the line, or [running] says to stop; keeps what came of a message cut short. */
    fun run(running: () -> Boolean)

    companion object {
        /** How long a read waits, so a conversation notices timeouts and the link closing. */
        val POLL: Duration = Duration.ofMillis(200)

        /** The conversation over [line] in the protocol of [analyzer]'s dialect. */
        fun with(
            line: Line,
            analyzer: AnalyzerSetup,
            cache: OrderCacheStore,
            journal: AnalyzerJournal,
            clock: Clock,
            zone: ZoneId,
        ): Conversation =
            if (analyzer.hl7 == null) {
                AstmConversation(line, analyzer, cache, journal, clock, zone)
            } else {
                Hl7Conversation(line, analyzer, cache, journal, clock, zone, orderLine(analyzer, journal, clock))
            }

        private fun orderLine(
            analyzer: AnalyzerSetup,
            journal: AnalyzerJournal,
            clock: Clock,
        ): OrderLine? =
            analyzer.link.ordersPort?.let { port ->
                val host = checkNotNull(analyzer.link.host) { "A network link has a host" }
                OrderLine(analyzer.name, InetSocketAddress.createUnresolved(host, port), MessageKeeper(analyzer, journal, clock), clock)
            }
    }
}

/** Keeps in the [journal] what [analyzer] sent, before anything is made of it. */
internal class MessageKeeper(
    private val analyzer: AnalyzerSetup,
    private val journal: AnalyzerJournal,
    private val clock: Clock,
) {
    private val codec = ProtocolCodec()

    /** Keeps [received], what was read from it, and the [problems] it has. */
    fun keep(
        received: Received,
        results: List<ResultLine>,
        queries: List<HostQuery>,
        problems: List<String>,
    ) {
        val problem = problems.joinToString("; ").ifEmpty { null }
        journal.append(fitting(AnalyzerMessage.of(analyzer.id, clock.instant(), received.frames, results, queries, problem)))
    }

    /**
     * [message], or, when what was read from it would make it too large for the channel, the
     * message with its frames only: they hold every value, for the cloud to read again.
     */
    private fun fitting(message: AnalyzerMessage): AnalyzerMessage {
        val size = codec.encode(Message(UUID.randomUUID(), ProtocolVersions.CURRENT, message.receivedAt, message)).length
        if (size <= Channel.MAX_MESSAGE_BYTES - HEADROOM) return message
        val problem = "Too large to send what was read from it, so only its frames were sent"
        return message.copy(
            results = emptyList(),
            queries = emptyList(),
            problem = listOfNotNull(message.problem, problem).joinToString("; "),
        )
    }

    companion object {
        const val CUT_SHORT = "The analyzer stopped before ending the message"
        const val KIB = 1024
        private const val HEADROOM = 16 * 1024
    }
}
