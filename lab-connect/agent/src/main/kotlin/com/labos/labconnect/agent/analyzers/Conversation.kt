package com.labos.labconnect.agent.analyzers

import com.labos.astm.Ascii
import com.labos.astm.AstmMessage
import com.labos.astm.Line
import com.labos.astm.Lis01Receiver
import com.labos.astm.Lis01Sender
import com.labos.astm.MessageError
import com.labos.astm.Reading
import com.labos.astm.Received
import com.labos.astm.SampleOrder
import com.labos.astm.SendOutcome
import com.labos.astm.answer
import com.labos.astm.read
import com.labos.connect.protocol.AnalyzerMessage
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.Channel
import com.labos.connect.protocol.HostQuery
import com.labos.connect.protocol.Message
import com.labos.connect.protocol.ProtocolCodec
import com.labos.connect.protocol.ProtocolVersions
import org.slf4j.LoggerFactory
import java.io.EOFException
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/**
 * One connection's worth of talking to an analyzer over CLSI LIS01-A2 (ADR-043). Every message the
 * analyzer sends is kept in the [journal] first; a host query in it is then answered from the
 * [cache], once the line is neutral. The host yields the line whenever the analyzer wants it.
 */
internal class Conversation(
    private val line: Line,
    private val analyzer: AnalyzerSetup,
    private val cache: OrderCacheStore,
    private val journal: AnalyzerJournal,
    private val clock: Clock,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val receiver = Lis01Receiver(line)
    private val sender = Lis01Sender(line)
    private val codec = ProtocolCodec()
    private val answers = ArrayDeque<Answer>()

    /** Talks until the analyzer closes the line, or [running] says to stop; keeps what came of a message cut short. */
    fun run(running: () -> Boolean) {
        try {
            while (running()) step()
        } catch (_: EOFException) {
            log.info("Analyzer {} closed the connection", analyzer.name)
        } finally {
            receiver.interrupt()?.let(::keep)
        }
    }

    private fun step() {
        val next = answers.firstOrNull()
        if (receiver.idle && next != null && clock.instant() >= next.notBefore) {
            send(next)
            return
        }
        val byte = line.read(POLL)
        val now = clock.instant()
        val received = if (byte == null) receiver.checkTimeout(now) else receiver.accept(byte, now)
        received?.let(::keep)
    }

    private fun send(answer: Answer) {
        when (val outcome = sender.send(answer.records)) {
            SendOutcome.Sent -> {
                answers.removeFirst()
            }

            // The analyzer's ENQ was read in place of a reply: it starts its message now.
            SendOutcome.Contended -> {
                receiver.accept(Ascii.ENQ, clock.instant())
            }

            SendOutcome.Busy -> {
                answers.removeFirst()
                if (answer.tries < Lis01Sender.MAX_TRIES) {
                    answers.addFirst(answer.copy(tries = answer.tries + 1, notBefore = clock.instant() + Lis01Sender.BUSY_WAIT))
                } else {
                    log.warn("Analyzer {} stayed busy; its host query went unanswered", analyzer.name)
                }
            }

            is SendOutcome.Failed -> {
                answers.removeFirst()
                log.warn("Couldn't answer analyzer {}'s host query: {}", analyzer.name, outcome.reason)
            }
        }
    }

    /** Keeps [received] in the journal, then queues the answer to any host query in it. */
    private fun keep(received: Received) {
        val problems = mutableListOf<String>()
        if (!received.complete) problems += "The analyzer stopped before ending the message"
        if (received.truncated) {
            problems +=
                "The message was over ${Lis01Receiver.DEFAULT_MAX_BYTES / KIB} KiB; only its first frames were kept"
        }
        val reading =
            try {
                analyzer.dialect.read(AstmMessage.parse(received.text))
            } catch (error: MessageError) {
                problems += "The message couldn't be read: ${error.message}"
                Reading(emptyList(), emptyList())
            }
        val queries = reading.queries.map { HostQuery(it.record, it.sampleId, cache.tests(analyzer.id, it.sampleId).orEmpty()) }
        val problem = problems.joinToString("; ").ifEmpty { null }
        journal.append(fitting(AnalyzerMessage.of(analyzer.id, clock.instant(), received.frames, reading.results, queries, problem)))
        if (queries.isNotEmpty() && received.complete) {
            val orders = queries.filter { it.tests.isNotEmpty() }.map { SampleOrder(it.sampleId, it.tests) }
            answers.addLast(Answer(analyzer.dialect.answer(orders, LocalDateTime.ofInstant(clock.instant(), zone)), clock.instant()))
        }
        log.info("Analyzer {} sent {} results and {} host queries", analyzer.name, reading.results.size, queries.size)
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

    /** The host's answer to a host query, and when it may next be tried. */
    private data class Answer(
        val records: List<String>,
        val notBefore: Instant,
        val tries: Int = 1,
    )

    private companion object {
        /** How long a read waits, so the conversation notices answers to send and timeouts. */
        val POLL: Duration = Duration.ofMillis(200)
        const val KIB = 1024
        const val HEADROOM = 16 * 1024
        val log = LoggerFactory.getLogger(Conversation::class.java)
    }
}
