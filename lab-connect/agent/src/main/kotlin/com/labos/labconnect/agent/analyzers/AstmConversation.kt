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
import com.labos.connect.protocol.AnalyzerSetup
import com.labos.connect.protocol.HostQuery
import org.slf4j.LoggerFactory
import java.io.EOFException
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * One connection's worth of talking to an analyzer over CLSI LIS01-A2 (ADR-043). Every message the
 * analyzer sends is kept in the journal first; a host query in it is then answered from the
 * [cache], once the line is neutral. The host yields the line whenever the analyzer wants it.
 */
internal class AstmConversation(
    private val line: Line,
    private val analyzer: AnalyzerSetup,
    private val cache: OrderCacheStore,
    journal: AnalyzerJournal,
    private val clock: Clock,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : Conversation {
    private val dialect = checkNotNull(analyzer.dialect) { "Analyzer ${analyzer.id} doesn't speak ASTM" }
    private val keeper = MessageKeeper(analyzer, journal, clock)
    private val receiver = Lis01Receiver(line)
    private val sender = Lis01Sender(line)
    private val answers = ArrayDeque<Answer>()

    override fun run(running: () -> Boolean) {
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
        val byte = line.read(Conversation.POLL)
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
        if (!received.complete) problems += MessageKeeper.CUT_SHORT
        if (received.truncated) {
            problems +=
                "The message was over ${Lis01Receiver.DEFAULT_MAX_BYTES / MessageKeeper.KIB} KiB; only its first frames were kept"
        }
        val reading =
            try {
                dialect.read(AstmMessage.parse(received.text))
            } catch (error: MessageError) {
                problems += "The message couldn't be read: ${error.message}"
                Reading(emptyList(), emptyList())
            }
        val queries = reading.queries.map { HostQuery(it.record, it.sampleId, cache.tests(analyzer.id, it.sampleId).orEmpty()) }
        keeper.keep(received, reading.results, queries, problems)
        if (queries.isNotEmpty() && received.complete) {
            val orders = queries.filter { it.tests.isNotEmpty() }.map { SampleOrder(it.sampleId, it.tests) }
            answers.addLast(Answer(dialect.answer(orders, LocalDateTime.ofInstant(clock.instant(), zone)), clock.instant()))
        }
        log.info("Analyzer {} sent {} results and {} host queries", analyzer.name, reading.results.size, queries.size)
    }

    /** The host's answer to a host query, and when it may next be tried. */
    private data class Answer(
        val records: List<String>,
        val notBefore: Instant,
        val tries: Int = 1,
    )

    private companion object {
        val log = LoggerFactory.getLogger(AstmConversation::class.java)
    }
}
